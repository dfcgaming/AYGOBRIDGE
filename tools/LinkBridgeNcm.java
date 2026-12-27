import java.io.*;
import java.net.*;
import org.pcap4j.core.*;

/**
 * Bridges the head unit VM to the REAL phone's USB-NCM network adapter at layer 2, so the virtual
 * unit talks to AygoBridge on the physical S25 instead of the emulator. Replaces LinkBridge's
 * emulator-UDP source with raw Ethernet capture + inject through Npcap (pcap4j).
 *
 *   java -cp "tools\lib\*;tools" LinkBridgeNcm TCP_PORT ADAPTER_MATCH
 *
 * TCP_PORT  the port the unit VM's usb-ncm-phone connects to (e.g. 7044). The VM uses QEMU stream
 *           framing: a 4-byte big-endian length, then the Ethernet frame.
 * ADAPTER_MATCH  a case-insensitive substring of the phone's pcap device description or name
 *           (e.g. "NCM", "Samsung", "Remote NDIS"). The phone's NCM adapter must be up first
 *           (start the Agent/NcmShare on the phone). Disable Windows' own IPv4/IPv6 on that
 *           adapter before running, so the VM is the sole endpoint of the phone's DHCP.
 */
public final class LinkBridgeNcm {
    private static volatile Socket car;
    private static volatile PcapHandle pcap;
    private static volatile byte[] vmMac; // learned from the unit VM's own frames, to not echo them back

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: java LinkBridgeNcm TCP_PORT ADAPTER_MATCH");
            System.exit(2);
        }
        int tcpPort = Integer.parseInt(args[0]);
        PcapNetworkInterface nif = find(args[1]);
        System.out.println("Bridging adapter: " + nif.getName() + "  " + nif.getDescription());
        pcap = nif.openLive(65536, PcapNetworkInterface.PromiscuousMode.PROMISCUOUS, 10);

        InetAddress local = InetAddress.getByName("127.0.0.1");
        ServerSocket server = new ServerSocket();
        server.setReuseAddress(false);
        server.bind(new InetSocketAddress(local, tcpPort));

        Thread toCar = new Thread(LinkBridgeNcm::captureToCar, "nic-to-car");
        toCar.setDaemon(true);
        toCar.start();

        System.out.println("Waiting for the head unit on 127.0.0.1:" + tcpPort);
        while (true) {
            Socket next = server.accept();
            Socket old = car;
            car = next;
            if (old != null) old.close();
            next.setTcpNoDelay(true);
            Thread toNic = new Thread(() -> carToNic(next), "car-to-nic");
            toNic.setDaemon(true);
            toNic.start();
        }
    }

    private static PcapNetworkInterface find(String match) throws PcapNativeException {
        StringBuilder seen = new StringBuilder();
        for (PcapNetworkInterface nif : Pcaps.findAllDevs()) {
            String desc = (nif.getDescription() == null ? "" : nif.getDescription()) + " " + nif.getName();
            seen.append("\n  ").append(desc);
            if (desc.toLowerCase().contains(match.toLowerCase())) return nif;
        }
        throw new IllegalArgumentException("No adapter matches \"" + match + "\". Devices:" + seen);
    }

    /** Frames from the unit VM -> inject onto the phone's NCM adapter. */
    private static void carToNic(Socket from) {
        System.out.println("Head unit connected");
        try (Socket s = from) {
            DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
            byte[] frame = new byte[65536];
            while (true) {
                int length = in.readInt();
                if (length < 0 || length > frame.length) throw new IOException("Bad frame length " + length);
                in.readFully(frame, 0, length);
                if (vmMac == null && length >= 12) {
                    byte[] src = new byte[6];
                    System.arraycopy(frame, 6, src, 0, 6); // Ethernet source = the unit VM's MAC
                    vmMac = src;
                }
                byte[] packet = new byte[length];
                System.arraycopy(frame, 0, packet, 0, length);
                try {
                    pcap.sendPacket(packet);
                } catch (Exception e) {
                    // Transient (handle busy, oversized); networks lose frames, so carry on.
                }
            }
        } catch (IOException e) {
            System.out.println("Head unit disconnected");
        }
    }

    private static boolean srcMacEquals(byte[] frame, byte[] mac) {
        for (int i = 0; i < 6; i++) if (frame[6 + i] != mac[i]) return false;
        return true;
    }

    /** Frames captured from the phone's NCM adapter -> framed and sent to the unit VM. */
    private static void captureToCar() {
        byte[] prefix = new byte[4];
        while (true) {
            byte[] raw;
            try {
                raw = pcap.getNextRawPacketEx(); // blocks up to the 10 ms timeout, then throws
            } catch (Exception timeoutOrEof) {
                continue;
            }
            Socket to = car;
            if (to == null || to.isClosed() || raw == null || raw.length == 0) continue;
            // Don't echo the VM's own injected frames back to it (Npcap can hand them to us),
            // which would look like an address conflict.
            byte[] mac = vmMac;
            if (mac != null && raw.length >= 12 && srcMacEquals(raw, mac)) continue;
            int length = raw.length;
            for (int i = 0; i < 4; i++) prefix[i] = (byte) (length >>> (24 - 8 * i));
            try {
                OutputStream out = to.getOutputStream();
                out.write(prefix);
                out.write(raw);
                out.flush();
            } catch (IOException e) {
                try { to.close(); } catch (IOException ignored) { }
            }
        }
    }
}
