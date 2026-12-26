package local.aygobridge;

import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.net.*;
import java.util.concurrent.*;
import javax.swing.*;

/**
 * A window that plays the car's touch screen. Click it to touch. Without options it shows a virtual
 * phone inside this program. With "usb" it looks for a real phone that runs AygoBridge and is
 * plugged into this computer. This is a simulation, not Pioneer's software.
 */
public final class CarScreen {
    private static final BufferedImage image = new BufferedImage(800, 480, BufferedImage.TYPE_INT_RGB);
    private static final BlockingQueue<Point> touches = new LinkedBlockingQueue<>();
    private static final JTextArea log = new JTextArea(7, 60);
    private static JPanel screen;

    static void say(String s) {
        SwingUtilities.invokeLater(() -> { log.append(s + "\n"); log.setCaretPosition(log.getDocument().getLength()); });
    }

    public static void main(String[] args) {
        boolean usb = args.length > 0 && args[0].equals("usb");
        SwingUtilities.invokeLater(() -> window(usb));
        while (true) {
            try { if (usb) realPhone(); else virtualPhone(); } catch (Exception e) {
                say(e.getMessage() == null ? e.toString() : e.getMessage());
            }
            try { Thread.sleep(3000); } catch (InterruptedException e) { return; }
        }
    }

    private static void window(boolean usb) {
        JFrame frame = new JFrame("Virtual car screen - " + (usb ? "phone on USB" : "virtual phone"));
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        screen = new JPanel() {
            @Override protected void paintComponent(Graphics g) { synchronized (image) { g.drawImage(image, 0, 0, null); } }
        };
        screen.setPreferredSize(new Dimension(800, 480));
        screen.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { touches.add(e.getPoint()); }
        });
        JPanel bezel = new JPanel(new FlowLayout(FlowLayout.CENTER, 24, 24));
        bezel.setBackground(new Color(0x15181b));
        bezel.add(screen);
        log.setEditable(false);
        frame.add(bezel, BorderLayout.CENTER);
        frame.add(new JScrollPane(log), BorderLayout.SOUTH);
        frame.pack();
        frame.setResizable(false);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
    }

    private static void virtualPhone() throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        VirtualPhone.prepareIcon();
        try (Link link = new Link(local, 32, s -> say("phone: " + s), new VirtualPhone(s -> say("phone: " + s)))) {
            int port = link.start(null, false);
            show(local, URI.create("http://127.0.0.1:" + port + "/TmApplicationServer"));
        }
    }

    private static void realPhone() throws Exception {
        for (NetworkInterface n : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InterfaceAddress a : n.getInterfaceAddresses()) {
                if (!a.getAddress().getHostAddress().equals(NcmShare.CAR)) continue;
                HeadUnit.net = n;
                HeadUnit.car = a.getAddress();
                say("car: USB network found, looking for AygoBridge");
                URI device = HeadUnit.discover();
                say("car: found the phone at " + device.getHost());
                show(HeadUnit.car, device.resolve("/TmApplicationServer"));
                return;
            }
        }
        say("car: no USB network with address " + NcmShare.CAR + " yet. Start the NCM helper on the phone.");
    }

    private static void show(InetAddress car, URI control) throws Exception {
        HeadUnit.car = car;
        URI vnc = HeadUnit.launch(control);
        say("car: opened the dashboard at " + vnc);
        try (CarSession session = new CarSession(car, vnc, 4)) {
            while (true) {
                session.refresh();
                synchronized (image) { image.setRGB(0, 0, 800, 480, session.picture, 0, 800); }
                if (screen != null) screen.repaint();
                for (Point p; (p = touches.poll()) != null; ) session.touch(p.x, p.y);
            }
        }
    }
}
