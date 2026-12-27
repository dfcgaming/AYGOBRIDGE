package local.aygobridge;

import java.io.*;
import java.net.*;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Sends the phone's sound to the car over RTP. The Aygo's firmware (QTmRtpClient) opens UDP port
 * 5004, sends one byte to the port from the LaunchApplication answer, and repeats it every half
 * second while nothing arrives. It plays 16-bit big-endian stereo at 48 kHz, payload type 99, after
 * collecting 0.6 seconds of it. It sends no message when it stops: its port just closes.
 */
final class Sound implements Closeable {
    static final int RATE = 48000, PAYLOAD_TYPE = 99, HEADER = 12, FRAMES = 300, FRAME_BYTES = 4;
    /** How long the car's port may stay closed before the phone gets its sound back. */
    private static final long GONE_MS = 2500;

    /** Where the sound comes from. */
    interface Source {
        /** 16-bit little-endian stereo at 48 kHz, in real time. Closing it gives the phone its sound back. */
        InputStream open() throws IOException;
        /** The car stopped playing: pause the music, so that it does not go on from the phone's speaker. */
        void stopped();
    }

    private final Link link;
    private final Source source;
    private final DatagramSocket socket;
    private volatile boolean closed;
    volatile boolean playing;

    Sound(Link link, Source source) throws IOException {
        this.link = link;
        this.source = source;
        // Linux forgets a port that the system picked once the socket disconnects, and the car would
        // then get no sound the second time. A port that is asked for by number stays.
        int free;
        try (DatagramSocket pick = new DatagramSocket(new InetSocketAddress(link.ip, 0))) { free = pick.getLocalPort(); }
        socket = new DatagramSocket(new InetSocketAddress(link.ip, free));
        Thread worker = new Thread(this::serve, "Car sound");
        worker.setDaemon(true);
        worker.start();
    }

    int port() { return socket.getLocalPort(); }

    private void serve() {
        Consumer<String> log = link.log;
        while (!closed) {
            try {
                DatagramPacket hello = new DatagramPacket(new byte[64], 64);
                socket.setSoTimeout(0);
                socket.receive(hello);
                // Only the car that launched the app gets the phone's sound.
                if (link.owner == null || !link.allowed(hello.getAddress())) continue;
                try {
                    play((InetSocketAddress) hello.getSocketAddress());
                } catch (IOException e) {
                    if (!closed) log.accept("No sound for the car: " + e.getMessage());
                }
                if (closed) return;
                Thread.sleep(500);
                discardWaiting();
            } catch (IOException e) {
                if (!closed) log.accept("Car sound: " + e.getMessage());
                return;
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    /** Old requests from the car would otherwise start the sound again right after it stopped. */
    private void discardWaiting() throws IOException {
        socket.setSoTimeout(1);
        try {
            while (true) socket.receive(new DatagramPacket(new byte[64], 64));
        } catch (SocketTimeoutException none) {
            // Nothing is waiting any more.
        }
    }

    private void play(InetSocketAddress car) throws IOException {
        try (InputStream pcm = source.open()) {
            // Android reports a closed port only to a connected socket.
            socket.connect(car);
            playing = true;
            link.log.accept("Phone sound goes to the car");
            try {
                stream(new DataInputStream(pcm));
            } finally {
                playing = false;
                source.stopped();
                socket.disconnect();
                link.log.accept("Phone sound stopped");
            }
        }
    }

    private void stream(DataInputStream pcm) throws IOException {
        Random random = new Random();
        int sequence = random.nextInt(0x10000), time = random.nextInt(), id = random.nextInt();
        byte[] sound = new byte[FRAMES * FRAME_BYTES];
        long firstRefused = 0, lastRefused = 0;
        for (; !closed; sequence++, time += FRAMES) {
            try {
                pcm.readFully(sound);
            } catch (EOFException e) {
                throw new IOException("the helper stopped");
            }
            byte[] data = packet(sequence, time, id, sound);
            long now = System.nanoTime() / 1000000;
            try {
                socket.send(new DatagramPacket(data, data.length));
                // The car reports a closed port about once a second, not for every packet.
                if (firstRefused != 0 && now - lastRefused > 3000) firstRefused = 0;
            } catch (IOException refused) {
                if (firstRefused == 0) firstRefused = now;
                lastRefused = now;
                if (now - firstRefused > GONE_MS) return;
            }
        }
    }

    static byte[] packet(int sequence, int time, int id, byte[] littleEndian) {
        byte[] p = new byte[HEADER + littleEndian.length];
        p[0] = (byte) 0x80;
        p[1] = PAYLOAD_TYPE;
        p[2] = (byte) (sequence >> 8);
        p[3] = (byte) sequence;
        for (int i = 0; i < 4; i++) {
            p[4 + i] = (byte) (time >> 24 - 8 * i);
            p[8 + i] = (byte) (id >> 24 - 8 * i);
        }
        for (int i = 0; i + 1 < littleEndian.length; i += 2) {
            p[HEADER + i] = littleEndian[i + 1];
            p[HEADER + i + 1] = littleEndian[i];
        }
        return p;
    }

    @Override public void close() {
        closed = true;
        socket.close();
    }
}
