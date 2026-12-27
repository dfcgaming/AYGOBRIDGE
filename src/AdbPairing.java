package local.aygobridge;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.net.ssl.SSLSocket;

/**
 * Pairs AygoBridge with the phone's own Wireless debugging, using the six-digit code that Android
 * shows. It is what `adb pair` does on a computer (AOSP pairing_connection.cpp): TLS, then a
 * password exchange with the code, then each side sends its key encrypted with the result.
 */
final class AdbPairing {
    static final int MESSAGE = 0, PEER = 1, PEER_SIZE = 8192;

    /** Android showed another code, or the code window was closed. */
    static final class WrongCode extends IOException {
        WrongCode() { super("Android did not accept the code"); }
    }

    /** Gives 64 bytes that only the two ends of this TLS connection know. */
    interface Exporter { byte[] export(SSLSocket s) throws IOException; }

    static void pair(AdbKey key, int port, String code, Exporter exporter) throws IOException, GeneralSecurityException {
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            plain.setSoTimeout(15000);
            plain.setTcpNoDelay(true);
            try (SSLSocket tls = key.secure(plain)) {
                byte[] digits = code.getBytes(StandardCharsets.US_ASCII), tied = exporter.export(tls);
                byte[] password = Arrays.copyOf(digits, digits.length + tied.length);
                System.arraycopy(tied, 0, password, digits.length, tied.length);
                exchange(new DataInputStream(tls.getInputStream()), tls.getOutputStream(), new Spake2(true, password), key.line());
            }
        }
    }

    static void exchange(DataInputStream in, OutputStream out, Spake2 spake, byte[] keyLine) throws IOException, GeneralSecurityException {
        send(out, MESSAGE, spake.message());
        byte[] secret = secret(spake.key(receive(in, MESSAGE)));
        byte[] peer = new byte[PEER_SIZE]; // First byte 0: an adb public key.
        System.arraycopy(keyLine, 0, peer, 1, keyLine.length);
        send(out, PEER, crypt(Cipher.ENCRYPT_MODE, secret, peer));
        try {
            // adbd hangs up when it cannot read our part, which happens when the code is wrong.
            crypt(Cipher.DECRYPT_MODE, secret, receive(in, PEER));
        } catch (EOFException | AEADBadTagException | SocketException wrong) {
            throw new WrongCode();
        }
    }

    static void send(OutputStream out, int type, byte[] data) throws IOException {
        out.write(ByteBuffer.allocate(6 + data.length).put((byte) 1).put((byte) type).putInt(data.length).put(data).array());
        out.flush();
    }

    static byte[] receive(DataInputStream in, int type) throws IOException {
        int version = in.readUnsignedByte(), got = in.readUnsignedByte(), length = in.readInt();
        if (version != 1 || got != type || length < 1 || length > 2 * PEER_SIZE) throw new IOException("Unexpected answer while pairing");
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }

    /** HKDF-SHA256 without salt, for a single block. */
    static byte[] secret(byte[] material) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(new byte[32], "HmacSHA256"));
        mac.init(new SecretKeySpec(mac.doFinal(material), "HmacSHA256"));
        mac.update("adb pairing_auth aes-128-gcm key".getBytes(StandardCharsets.US_ASCII));
        mac.update((byte) 1);
        return Arrays.copyOf(mac.doFinal(), 16);
    }

    /** Each side sends one message only, so the counter in the nonce is always zero. */
    static byte[] crypt(int mode, byte[] secret, byte[] data) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(secret, "AES"), new GCMParameterSpec(128, new byte[12]));
        return c.doFinal(data);
    }

    private AdbPairing() { }
}
