package local.aygobridge;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.concurrent.TimeUnit;

/**
 * A small adb client that talks to this phone's own adbd over loopback, so that AygoBridge can
 * start its helper without a computer. Runs one command at a time. See AOSP adb/protocol.txt.
 */
final class AdbClient implements Closeable {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, STLS = 0x534c5453;
    private static final int OPEN = 0x4e45504f, OKAY = 0x59414b4f, WRTE = 0x45545257, CLSE = 0x45534c43;
    private static final int VERSION = 0x01000001, STLS_VERSION = 0x01000000, MAX = 256 * 1024;
    private static final int TOKEN = 1, SIGNATURE = 2, PUBLIC_KEY = 3;

    /** The phone does not know AygoBridge's key (any more), so the pairing code is needed again. */
    static final class NotPaired extends IOException {
        NotPaired() { super("The phone does not know AygoBridge yet. Pair it first"); }
    }

    private static final class Packet {
        int command, a, b;
        byte[] data;
    }

    private Socket socket;
    private DataInputStream in;
    private OutputStream out;
    private int streams;

    private AdbClient() { }

    static AdbClient connect(AdbKey key, int port) throws IOException, GeneralSecurityException {
        AdbClient c = new AdbClient();
        try {
            c.open(key, port);
            return c;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    private void open(AdbKey key, int port) throws IOException, GeneralSecurityException {
        socket = new Socket();
        socket.connect(new InetSocketAddress("127.0.0.1", port), 3000);
        socket.setSoTimeout(10000);
        socket.setTcpNoDelay(true);
        streams();
        send(CNXN, VERSION, MAX, "host::features=cmd\0".getBytes(StandardCharsets.US_ASCII));
        boolean signed = false, secure = false;
        for (;;) {
            Packet p;
            try {
                p = read();
            } catch (EOFException | SocketException | javax.net.ssl.SSLException refused) {
                // In TLS 1.3 a refused key only shows at the first read after the handshake.
                if (secure) throw new NotPaired();
                throw refused;
            }
            if (p.command == CNXN) return;
            if (p.command == STLS && !secure) {
                send(STLS, STLS_VERSION, 0, new byte[0]);
                socket = key.secure(socket);
                streams();
                secure = true;
            } else if (p.command == AUTH && p.a == TOKEN) {
                // A second token means that the signature was refused. adb would now offer its public
                // key and have Android ask on screen, but pairing is the one way in for AygoBridge.
                if (signed) throw new NotPaired();
                send(AUTH, SIGNATURE, 0, key.sign(p.data));
                signed = true;
            } else {
                throw new IOException("Unexpected answer from adbd: " + Integer.toHexString(p.command));
            }
        }
    }

    private void streams() throws IOException {
        in = new DataInputStream(socket.getInputStream());
        out = socket.getOutputStream();
    }

    /** Runs a shell command as the adb shell user and returns what it prints. */
    String shell(String command) throws IOException { return service("shell:" + command, 30); }

    /**
     * Makes adbd listen on a port that stays until the phone restarts, also without Wi-Fi. adbd
     * restarts for this, so the connection is gone afterwards.
     */
    void listen(int port) throws IOException {
        String answer = service("tcpip:" + port, 10);
        if (!answer.contains("restarting in TCP mode")) throw new IOException("adbd did not open port " + port + ": " + answer.trim());
    }

    private String service(String name, int seconds) throws IOException {
        int mine = ++streams, theirs = 0;
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        ByteArrayOutputStream text = new ByteArrayOutputStream();
        send(OPEN, mine, 0, (name + "\0").getBytes(StandardCharsets.UTF_8));
        while (System.nanoTime() < end) {
            Packet p;
            try {
                p = read();
            } catch (EOFException | SocketException gone) {
                if (name.startsWith("tcpip:") && text.size() > 0) break; // It restarted before saying goodbye.
                throw gone;
            }
            if (p.b != mine) continue; // Left over from an earlier command.
            if (p.command == OKAY) theirs = p.a;
            else if (p.command == WRTE) {
                text.write(p.data, 0, p.data.length);
                send(OKAY, mine, p.a, new byte[0]);
            } else if (p.command == CLSE) {
                if (theirs == 0 && text.size() == 0) throw new IOException("adbd refused " + name);
                send(CLSE, mine, p.a, new byte[0]);
                break;
            }
        }
        return text.toString("UTF-8");
    }

    private void send(int command, int a, int b, byte[] data) throws IOException {
        int sum = 0;
        for (byte x : data) sum += x & 0xff;
        out.write(ByteBuffer.allocate(24 + data.length).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(a).putInt(b).putInt(data.length).putInt(sum).putInt(~command).put(data).array());
        out.flush();
    }

    private Packet read() throws IOException {
        byte[] head = new byte[24];
        in.readFully(head);
        ByteBuffer h = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        Packet p = new Packet();
        p.command = h.getInt();
        p.a = h.getInt();
        p.b = h.getInt();
        int length = h.getInt();
        h.getInt();
        if (h.getInt() != ~p.command || length < 0 || length > MAX) throw new IOException("This is not adbd");
        p.data = new byte[length];
        in.readFully(p.data);
        return p;
    }

    @Override public void close() {
        try { if (socket != null) socket.close(); } catch (IOException ignored) { }
    }
}
