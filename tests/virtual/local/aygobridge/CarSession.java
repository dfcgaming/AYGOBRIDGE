package local.aygobridge;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

/** The car's side of a MirrorLink VNC session (ETSI TS 103 544-2). */
final class CarSession implements Closeable {
    static final int WIDTH = Rfb.W, HEIGHT = Rfb.H;
    final int[] picture = new int[WIDTH * HEIGHT];
    private final Socket socket = new Socket();
    private final DataInputStream in;
    private final DataOutputStream out;
    private final int bytes;

    static void need(boolean ok, String what) { if (!ok) throw new IllegalStateException("car: FAILED  " + what); }

    /** Logs in and sets up a picture with 2 or 4 bytes per pixel. */
    CarSession(InetAddress car, URI vnc, int bytes) throws IOException {
        this.bytes = bytes;
        socket.bind(new InetSocketAddress(car, 0));
        socket.connect(new InetSocketAddress(vnc.getHost(), vnc.getPort()), 3000);
        socket.setSoTimeout(5000);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream(), 65536));
        out = new DataOutputStream(socket.getOutputStream());
        byte[] version = in.readNBytes(12);
        need(new String(version, StandardCharsets.US_ASCII).equals("RFB 003.008\n"), "RFB 3.8");
        out.write(version);
        need(in.readUnsignedByte() == 1 && in.readUnsignedByte() == 1, "no-password security is offered");
        out.writeByte(1);
        need(in.readInt() == 0, "security accepted");
        out.writeByte(1);
        need(in.readUnsignedShort() == WIDTH && in.readUnsignedShort() == HEIGHT, "screen size");
        in.readNBytes(16);
        in.readNBytes(in.readInt());
        // Encodings: raw, MirrorLink (-523), context information (-524).
        out.write(new byte[]{2, 0, 0, 3});
        for (int e : new int[]{0, -523, -524}) out.writeInt(e);
        need(in.readInt() == 0x8001000c, "server display configuration follows");
        in.readNBytes(12);
        need(in.readInt() == 0x8003001c, "server event configuration follows");
        in.readNBytes(28);
        out.writeInt(0x80020016);
        out.write(new byte[22]);
        out.writeInt(0x8004001c);
        out.write(new byte[28]);
        out.write(bytes == 2 ? new byte[]{0, 0, 0, 0, 16, 16, 0, 1, 0, 31, 0, 63, 0, 31, 11, 5, 0, 0, 0, 0}
            : new byte[]{0, 0, 0, 0, 32, 24, 0, 1, 0, -1, 0, -1, 0, -1, 16, 8, 0, 0, 0, 0});
        // Report that the car is parked. The bridge stops on purpose when driving is restricted.
        out.writeInt(0x800c0004);
        out.writeInt(2 << 16);
        need(in.readInt() == 0x800b0004, "device status answer");
        in.readInt();
    }

    /** Fetches the whole screen. The values are RGB 888, or RGB 565 when bytes is 2. */
    void refresh() throws IOException {
        out.write(new byte[]{3, 0, 0, 0, 0, 0, (byte) (WIDTH >> 8), (byte) WIDTH, (byte) (HEIGHT >> 8), (byte) HEIGHT});
        need(in.readUnsignedByte() == 0, "framebuffer update");
        in.readByte();
        int seen = 0;
        for (int rects = in.readUnsignedShort(); rects > 0; rects--) {
            int x = in.readUnsignedShort(), y = in.readUnsignedShort(), w = in.readUnsignedShort(), h = in.readUnsignedShort();
            int encoding = in.readInt();
            if (encoding == -524) { in.readNBytes(20); continue; }
            need(x + w <= WIDTH && y + h <= HEIGHT, "picture inside the screen");
            if (encoding == -525 && bytes == 2) {
                // Not in the list above, like the real Aygo, whose firmware decodes it all the same.
                for (int row = y; row < y + h; row++) {
                    int to = row * WIDTH + x, end = to + w;
                    for (int runs = in.readUnsignedShort(); runs > 0; runs--) {
                        int colour = in.readUnsignedByte() | in.readUnsignedByte() << 8, length = in.readUnsignedByte() + 1;
                        need(to + length <= end, "run inside its row");
                        while (length-- > 0) picture[to++] = colour;
                    }
                    need(to == end, "complete row");
                }
                seen += w * h;
                continue;
            }
            need(encoding == 0, "raw picture");
            byte[] raw = in.readNBytes(w * h * bytes);
            need(raw.length == w * h * bytes, "complete picture");
            for (int i = 0, p = 0; i < w * h; i++, p += bytes)
                picture[(y + i / w) * WIDTH + x + i % w] = raw[p] & 255 | (raw[p + 1] & 255) << 8 | (bytes == 4 ? (raw[p + 2] & 255) << 16 : 0);
            seen += w * h;
        }
        need(seen == WIDTH * HEIGHT, "whole screen received");
    }

    void touch(int x, int y) throws IOException {
        ByteArrayOutputStream both = new ByteArrayOutputStream();
        for (int down = 1; down >= 0; down--) both.write(new byte[]{5, (byte) down, (byte) (x >> 8), (byte) x, (byte) (y >> 8), (byte) y});
        out.write(both.toByteArray());
    }

    public void close() throws IOException { socket.close(); }
}
