package local.aygobridge;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/**
 * A pretend MirrorLink car screen. It is NOT Pioneer's software. Steps 1 to 6 repeat what the 2017
 * Aygo was seen doing (AGENTS.md). The car never got past step 6, so the later steps follow
 * ETSI TS 103 544 parts 2 and 9. Passing means that the protocol works, not that the car accepts it.
 */
public final class HeadUnit {
    static final String SERVICE = "urn:schemas-upnp-org:service:";
    static final InetSocketAddress SSDP = new InetSocketAddress("239.255.255.250", 1900);
    static final List<String> gaps = new ArrayList<>();
    static NetworkInterface net;
    static InetAddress car;
    static int steps;
    static String saveTo;

    static void ok(String what) { System.out.println("car: " + ++steps + " ok  " + what); }
    static void need(boolean ok, String what) { if (!ok) throw new IllegalStateException("car: FAILED  " + what); }

    static Document xml(String s) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder().parse(new ByteArrayInputStream(s.trim().getBytes(StandardCharsets.UTF_8)));
    }
    static String text(Node in, String tag) {
        NodeList l = in instanceof Document ? ((Document) in).getElementsByTagNameNS("*", tag)
            : ((Element) in).getElementsByTagNameNS("*", tag);
        return l.getLength() == 0 ? null : l.item(0).getTextContent().trim();
    }

    /** Returns headers, an empty line and the body, byte for byte. */
    static String http(String method, URI to, String headers, String body) throws IOException {
        try (Socket s = new Socket()) {
            s.bind(new InetSocketAddress(car, 0));
            s.connect(new InetSocketAddress(to.getHost(), to.getPort()), 3000);
            s.setSoTimeout(5000);
            byte[] data = body.getBytes(StandardCharsets.UTF_8);
            s.getOutputStream().write((method + " " + to.getPath() + " HTTP/1.1\r\nHOST: " + to.getAuthority() + "\r\n" + headers
                + (data.length > 0 ? "CONTENT-LENGTH: " + data.length + "\r\n" : "") + "\r\n").getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().write(data);
            String reply = new String(s.getInputStream().readAllBytes(), StandardCharsets.ISO_8859_1);
            need(reply.startsWith("HTTP/1.1 200"), method + " " + to + " answered " + reply.split("\r\n")[0]);
            return reply;
        }
    }
    static String body(String reply) {
        return new String(reply.substring(reply.indexOf("\r\n\r\n") + 4).getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
    }

    /** Calls a UPnP action. The answer must sit in the named output argument, as UPnP requires. */
    static Element soap(URI control, String service, String action, String args, String out) throws Exception {
        String request = "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
            + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action + " xmlns:u=\"" + SERVICE + service
            + ":1\">" + args + "</u:" + action + "></s:Body></s:Envelope>";
        Document reply = xml(body(http("POST", control, "CONTENT-TYPE: text/xml; charset=\"utf-8\"\r\nSOAPACTION: \"" + SERVICE
            + service + ":1#" + action + "\"\r\n", request)));
        NodeList wrapper = reply.getElementsByTagNameNS(SERVICE + service + ":1", action + "Response");
        need(wrapper.getLength() == 1, action + "Response is present");
        for (Node n = wrapper.item(0).getFirstChild(); n != null; n = n.getNextSibling())
            if (out.equals(n.getLocalName())) return (Element) n;
        throw new IllegalStateException("car: FAILED  " + action + " has no <" + out + "> output argument");
    }
    /** An XML answer may be nested directly or, as plain UPnP says, escaped into text. */
    static Element inner(Element argument) throws Exception {
        for (Node n = argument.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element) return (Element) n;
        return xml(argument.getTextContent()).getDocumentElement();
    }

    static void save(int[] picture) throws IOException {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(Rfb.W, Rfb.H, java.awt.image.BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, Rfb.W, Rfb.H, picture, 0, Rfb.W);
        javax.imageio.ImageIO.write(image, "png", new File(saveTo));
    }

    static URI discover() throws Exception {
        try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(car, 0))) {
            s.setOption(StandardSocketOptions.IP_MULTICAST_IF, net);
            s.setSoTimeout(2000);
            byte[] q = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: "
                + "urn:schemas-upnp-org:device:TmServerDevice:1\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
            for (int i = 0; i < 10; i++) {
                s.send(new DatagramPacket(q, q.length, SSDP));
                DatagramPacket p = new DatagramPacket(new byte[4096], 4096);
                try { s.receive(p); } catch (SocketTimeoutException e) { continue; }
                for (String line : new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII).split("\r\n"))
                    if (line.toUpperCase(Locale.ROOT).startsWith("LOCATION:")) return URI.create(line.substring(9).trim());
            }
        }
        throw new IllegalStateException("car: FAILED  no MirrorLink phone found");
    }
    static void hearAdvertisement() throws Exception {
        try (MulticastSocket s = new MulticastSocket(null)) {
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress(1900));
            s.joinGroup(SSDP, net);
            s.setSoTimeout(10000);
            while (true) {
                DatagramPacket p = new DatagramPacket(new byte[4096], 4096);
                s.receive(p);
                String m = new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII);
                if (m.startsWith("NOTIFY") && m.contains("ssdp:alive") && m.contains("TmServerDevice:1")) return;
            }
        }
    }

    static int rgb565(int c) { return c >> 8 & 0xf800 | c >> 5 & 0x7e0 | c >> 3 & 31; }

    static void same(int[] got, int[] want, int bytes) {
        for (int i = 0; i < want.length; i++)
            need(got[i] == (bytes == 2 ? rgb565(want[i]) : want[i] & 0xffffff), "pixel " + i % Rfb.W + "," + i / Rfb.W);
    }

    public static void main(String[] args) throws Exception {
        net = NetworkInterface.getByName(args[0]);
        saveTo = args.length > 1 ? args[1] : null;
        car = net.getInterfaceAddresses().stream().map(InterfaceAddress::getAddress)
            .filter(a -> a instanceof Inet4Address).findFirst().get();
        try { run(); } catch (Exception e) {
            System.out.println(e instanceof IllegalStateException ? e.getMessage() : "car: FAILED  " + e);
            System.exit(1);
        }
        System.out.println("car: PASS");
        for (String g : gaps) System.out.println("car: differs from the standard: " + g);
        System.exit(0);
    }

    static URI launch(URI control) throws Exception {
        return URI.create(soap(control, "TmApplicationServer", "LaunchApplication",
            "<AppID>0x00000002</AppID><ProfileID>0</ProfileID>", "AppURI").getTextContent());
    }

    static void run() throws Exception {
        hearAdvertisement();
        URI device = discover();
        InetAddress phone = InetAddress.getByName(device.getHost());
        byte[] ip = phone.getAddress();
        need((ip[0] & 255) == 192 && (ip[1] & 255) == 168 && ip[2] >= 2, "phone address is in 192.168.2-127.x");
        ok("found the phone at " + phone.getHostAddress() + " from car address " + car.getHostAddress());

        Document d = xml(body(http("GET", device, "", "")));
        need("urn:schemas-upnp-org:device:TmServerDevice:1".equals(text(d, "deviceType")), "MirrorLink device type");
        if (text(d, "X_mirrorLinkVersion") == null) gaps.add("no X_mirrorLinkVersion, so a car assumes MirrorLink 1.0");
        if (text(d, "modelNumber") == null) gaps.add("no modelNumber (older phones may leave it out)");
        if (text(d, "X_Signature") == null) gaps.add("device description is not signed (needs MirrorLink certification)");
        Map<String, URI[]> services = new HashMap<>();
        NodeList list = d.getElementsByTagNameNS("*", "service");
        for (int i = 0; i < list.getLength(); i++) {
            Element e = (Element) list.item(i);
            services.put(text(e, "serviceType"), new URI[]{device.resolve(text(e, "SCPDURL")),
                device.resolve(text(e, "controlURL")), device.resolve(text(e, "eventSubURL"))});
        }
        URI[] apps = services.get(SERVICE + "TmApplicationServer:1"), profile = services.get(SERVICE + "TmClientProfile:1");
        need(apps != null && profile != null, "both required services are listed");
        String actions = xml(body(http("GET", apps[0], "", ""))).getDocumentElement().getTextContent()
            + xml(body(http("GET", profile[0], "", ""))).getDocumentElement().getTextContent();
        for (String a : "GetApplicationList LaunchApplication TerminateApplication GetApplicationStatus SetClientProfile".split(" "))
            need(actions.contains(a), a + " is described");
        ok("read the device and service descriptions");

        try (ServerSocket events = new ServerSocket(0, 5, car)) {
            events.setSoTimeout(5000);
            for (URI[] service : List.of(apps, profile)) {
                String reply = http("SUBSCRIBE", service[2], "CALLBACK: <http://" + car.getHostAddress() + ":" + events.getLocalPort()
                    + "/event>\r\nNT: upnp:event\r\nTIMEOUT: Second-300\r\n", "");
                need(reply.contains("SID: uuid:"), "subscription ID");
                try (Socket s = events.accept()) {
                    s.setSoTimeout(3000);
                    String event = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    need(event.startsWith("NOTIFY /event ") && event.contains("SEQ: 0"), "first event");
                    xml(body(event));
                }
            }
        }
        ok("subscribed and received the first events");

        soap(profile[1], "TmClientProfile", "SetClientProfile", "<ProfileID>0</ProfileID><ClientProfile>&lt;clientProfile&gt;"
            + "&lt;clientID&gt;1&lt;/clientID&gt;&lt;iconPreference&gt;&lt;mimetype&gt;image/png&lt;/mimetype&gt;&lt;width&gt;128"
            + "&lt;/width&gt;&lt;height&gt;128&lt;/height&gt;&lt;depth&gt;24&lt;/depth&gt;&lt;/iconPreference&gt;&lt;/clientProfile&gt;"
            + "</ClientProfile>", "ResultProfile");
        ok("sent the car's profile");

        Element answer = inner(soap(apps[1], "TmApplicationServer", "GetApplicationList",
            "<AppListingFilter>*</AppListingFilter><ProfileID>0</ProfileID>", "AppListing"));
        need("appList".equals(answer.getLocalName()), "an appList is returned");
        NodeList found = answer.getElementsByTagNameNS("*", "app");
        Map<Long, String> icons = new LinkedHashMap<>();
        for (int i = 0; i < found.getLength(); i++) {
            Element app = (Element) found.item(i);
            need(text(app, "name") != null && "VNC".equals(text(app, "protocolID")), "app has a name and uses VNC");
            icons.put(Long.decode(text(app, "appID")), text(app, "url"));
        }
        need(icons.keySet().equals(Set.of(1L, 2L)), "apps 1 and 2 are listed, got " + icons.keySet());
        if (text(answer, "Signature") == null) gaps.add("app list is not signed (needs MirrorLink certification)");
        ok("listed " + icons.size() + " apps");

        for (long id : icons.keySet()) {
            Element status = inner(soap(apps[1], "TmApplicationServer", "GetApplicationStatus", "<AppID>" + id + "</AppID>", "AppStatus"));
            need(Long.decode(text(status, "appID")) == id && "Notrunning".equals(text(status, "statusType")), "status of app " + id);
        }
        ok("read both app states (the real Aygo stopped here)");

        need(http("GET", device.resolve(icons.get(2L)), "", "").contains("image/png"), "icon is a PNG");
        ok("fetched the icon");

        for (int bytes : new int[]{4, 2}) {
            URI vnc = launch(apps[1]);
            need("VNC".equalsIgnoreCase(vnc.getScheme()) && vnc.getHost().equals(phone.getHostAddress()) && vnc.getPort() > 0, "VNC address " + vnc);
            try (CarSession session = new CarSession(car, vnc, bytes)) {
                for (int tile = 0; tile < 3; tile++) {
                    session.touch(100 + tile * 256, 200);
                    session.refresh(); // Android redraws at its own pace, so give the touch one picture.
                    session.refresh();
                    same(session.picture, VirtualPhone.draw(tile), bytes);
                }
                if (bytes == 4 && saveTo != null) save(session.picture);
            }
            need("1".equals(soap(apps[1], "TmApplicationServer", "TerminateApplication",
                "<AppID>0x00000002</AppID><ProfileID>0</ProfileID>", "TerminationResult").getTextContent()), "app closed");
            ok("every pixel of the whole screen is right in " + bytes * 8 + "-bit colour, three touches worked, closed the app");
        }
    }
}
