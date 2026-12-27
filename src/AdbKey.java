package local.aygobridge;

import java.io.*;
import java.math.BigInteger;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.*;
import java.security.cert.*;
import java.security.interfaces.*;
import java.security.spec.*;
import java.util.Base64;
import javax.net.ssl.*;

/**
 * AygoBridge's own debugging key. The phone trusts it after the pairing code was typed in once.
 * It lives in the app's private storage and never leaves the phone. Removing AygoBridge from the
 * list of paired devices under Wireless debugging makes it useless.
 */
final class AdbKey {
    private static final int WORDS = 64, BYTES = 256;
    // DigestInfo of a SHA-1 hash: adbd's 20-byte token takes the place of the hash.
    private static final byte[] SHA1 = Spake2.hex("3021300906052b0e03021a05000414");

    final RSAPrivateCrtKey secret;
    final RSAPublicKey open;

    private AdbKey(PrivateKey key) throws GeneralSecurityException {
        secret = (RSAPrivateCrtKey) key;
        open = (RSAPublicKey) KeyFactory.getInstance("RSA")
            .generatePublic(new RSAPublicKeySpec(secret.getModulus(), secret.getPublicExponent()));
    }

    static AdbKey load(File file) throws IOException, GeneralSecurityException {
        if (!file.exists()) {
            KeyPairGenerator maker = KeyPairGenerator.getInstance("RSA");
            maker.initialize(2048);
            // Never leave half a key behind: a new one would need pairing again.
            File part = new File(file.getPath() + ".new");
            Files.write(part.toPath(), maker.generateKeyPair().getPrivate().getEncoded());
            Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE);
        }
        return new AdbKey(KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(file.toPath()))));
    }

    /** The public key as adb writes it in adb_keys, with the name Android shows for it. */
    byte[] line() {
        BigInteger n = open.getModulus(), word = BigInteger.ONE.shiftLeft(32);
        ByteBuffer b = ByteBuffer.allocate(4 + 4 + BYTES + BYTES + 4).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(WORDS);
        b.putInt(word.subtract(n.modInverse(word)).intValue());
        b.put(Spake2.littleEndian(n, BYTES));
        b.put(Spake2.littleEndian(BigInteger.ONE.shiftLeft(2 * 8 * BYTES).mod(n), BYTES));
        b.putInt(open.getPublicExponent().intValue());
        return (Base64.getEncoder().encodeToString(b.array()) + " AygoBridge\0").getBytes(StandardCharsets.US_ASCII);
    }

    byte[] sign(byte[] token) throws GeneralSecurityException {
        Signature s = Signature.getInstance("NONEwithRSA");
        s.initSign(secret);
        s.update(SHA1);
        s.update(token);
        return s.sign();
    }

    /** adbd reads only the public key from the certificate, so it can be the bare minimum. */
    X509Certificate certificate() throws GeneralSecurityException {
        byte[] algorithm = der(0x30, Spake2.hex("06092a864886f70d01010b0500")); // sha256WithRSAEncryption
        byte[] name = der(0x30, der(0x31, der(0x30, Spake2.hex("0603550403"), der(0x0c, "AygoBridge".getBytes(StandardCharsets.US_ASCII)))));
        byte[] body = der(0x30, der(0x02, new byte[]{1}), algorithm, name,
            der(0x30, der(0x17, "200101000000Z".getBytes(StandardCharsets.US_ASCII)), der(0x17, "491231235959Z".getBytes(StandardCharsets.US_ASCII))),
            name, open.getEncoded());
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(secret);
        s.update(body);
        byte[] whole = der(0x30, body, algorithm, der(0x03, new byte[]{0}, s.sign()));
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(whole));
    }

    private static byte[] der(int tag, byte[]... parts) {
        ByteArrayOutputStream content = new ByteArrayOutputStream(), out = new ByteArrayOutputStream();
        for (byte[] p : parts) content.write(p, 0, p.length);
        int n = content.size();
        out.write(tag);
        if (n >= 256) { out.write(0x82); out.write(n >> 8); }
        else if (n >= 128) out.write(0x81);
        out.write(n);
        out.write(content.toByteArray(), 0, n);
        return out.toByteArray();
    }

    /**
     * TLS on top of an open connection to this phone's own adbd. adbd's certificate is made fresh and
     * signed by nobody, so there is nothing to check it against; adb on a computer skips it as well.
     */
    SSLSocket secure(Socket plain) throws IOException, GeneralSecurityException {
        X509Certificate[] chain = {certificate()};
        X509ExtendedKeyManager mine = new X509ExtendedKeyManager() {
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket s) { return "adb"; }
            public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine e) { return "adb"; }
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{"adb"}; }
            public X509Certificate[] getCertificateChain(String alias) { return chain; }
            public PrivateKey getPrivateKey(String alias) { return secret; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket s) { return null; }
            public String[] getServerAliases(String type, Principal[] issuers) { return null; }
        };
        X509ExtendedTrustManager any = new X509ExtendedTrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String t) { }
            public void checkClientTrusted(X509Certificate[] c, String t, Socket s) { }
            public void checkClientTrusted(X509Certificate[] c, String t, SSLEngine e) { }
            public void checkServerTrusted(X509Certificate[] c, String t) { }
            public void checkServerTrusted(X509Certificate[] c, String t, Socket s) { }
            public void checkServerTrusted(X509Certificate[] c, String t, SSLEngine e) { }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext tls = SSLContext.getInstance("TLSv1.3");
        tls.init(new KeyManager[]{mine}, new TrustManager[]{any}, null);
        SSLSocket s = (SSLSocket) tls.getSocketFactory().createSocket(plain, "127.0.0.1", plain.getPort(), true);
        s.setEnabledProtocols(new String[]{"TLSv1.3"});
        s.startHandshake();
        return s;
    }
}
