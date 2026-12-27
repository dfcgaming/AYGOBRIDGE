import java.io.*;
import java.net.*;

/**
 * Joins the virtual phone's network card to the head unit VM. Run by VirtualPhone.ps1:
 *   java LinkBridge.java TCP_PORT PHONE_UDP_PORT BRIDGE_UDP_PORT PHONE_PROCESS_ID
 *
 * The Windows emulator stops when a TCP link to its network card drops, so the phone uses UDP.
 * The head unit VM needs TCP to notice plugging in and out. The bridge lives as long as the phone.
 * TCP carries QEMU's framing: a 4-byte big-endian length, then the Ethernet frame.
 */
public final class LinkBridge {
    private static volatile Socket car;

    public static void main(String[] args) throws Exception {
        int phonePort = Integer.parseInt(args[1]);
        InetAddress local = InetAddress.getByName("127.0.0.1");
        DatagramSocket phone = new DatagramSocket(Integer.parseInt(args[2]), local);
        ServerSocket server = new ServerSocket();
        // Without this, Windows would let a second bridge share the port.
        server.setReuseAddress(false);
        server.bind(new InetSocketAddress(local, Integer.parseInt(args[0])));
        ProcessHandle.of(Long.parseLong(args[3])).orElseThrow(() -> new IOException("The phone is not running"))
            .onExit().thenRun(() -> System.exit(0));
        Thread toCar = new Thread(() -> toCar(phone, phonePort));
        toCar.setDaemon(true);
        toCar.start();
        while (true) {
            Socket next = server.accept();
            Socket old = car;
            car = next;
            if (old != null) old.close();
            next.setTcpNoDelay(true);
            Thread toPhone = new Thread(() -> toPhone(next, phone, local, phonePort));
            toPhone.setDaemon(true);
            toPhone.start();
        }
    }

    private static void toPhone(Socket from, DatagramSocket phone, InetAddress local, int phonePort) {
        System.out.println("Head unit connected");
        try (Socket s = from) {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            byte[] frame = new byte[65507];
            while (true) {
                int length = in.readInt();
                if (length < 0 || length > frame.length) throw new IOException("Bad frame length " + length);
                in.readFully(frame, 0, length);
                try {
                    phone.send(new DatagramPacket(frame, length, local, phonePort));
                } catch (IOException e) {
                    // The phone is not listening yet. Networks lose frames, so go on.
                }
            }
        } catch (IOException e) {
            System.out.println("Head unit disconnected");
        }
    }

    private static void toCar(DatagramSocket phone, int phonePort) {
        byte[] data = new byte[65536];
        while (true) {
            DatagramPacket packet = new DatagramPacket(data, 4, data.length - 4);
            try {
                phone.receive(packet);
            } catch (IOException e) {
                continue; // Windows reports an earlier send that nobody received.
            }
            Socket to = car;
            if (to == null || to.isClosed() || packet.getPort() != phonePort) continue;
            int length = packet.getLength();
            for (int i = 0; i < 4; i++) data[i] = (byte) (length >>> (24 - 8 * i));
            try {
                to.getOutputStream().write(data, 0, length + 4);
            } catch (IOException e) {
                try { to.close(); } catch (IOException ignored) { }
            }
        }
    }
}
