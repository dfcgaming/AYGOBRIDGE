package local.aygobridge;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.util.function.Consumer;

/**
 * AygoBridge's real server without a phone. The dashboard is drawn again here to look like the one
 * in UsbCheck, because Android's drawing code does not run on a PC.
 */
public final class VirtualPhone implements Rfb.Panel {
    static final String[] TILES = {"Google Maps", "Flitsmeister", "Spotify", "Previous", "Play / pause", "Next"};
    static final int[] COLORS = {0x203d42, 0x1d385c, 0x183c32, 0x1a2a3b, 0x75e3cc, 0x1a2a3b};
    final Consumer<String> log;
    volatile int[] picture = draw(-1);

    VirtualPhone(Consumer<String> log) { this.log = log; }

    static int[] draw(int pressed) {
        BufferedImage image = new BufferedImage(Rfb.W, Rfb.H, BufferedImage.TYPE_INT_RGB);
        // A different colour almost everywhere, so that the check notices shifted pixels.
        for (int y = 0; y < Rfb.H; y++) for (int x = 0; x < Rfb.W; x++) image.setRGB(x, y, 9 + y / 12 << 16 | 19 + x / 32 << 8 | 31 + (x + y) / 40);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x75e3cc));
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 28));
        g.drawString("AygoBridge", 24, 47);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 20));
        String right = pressed < 0 ? "USB   /   Virtual phone" : "Touched: " + TILES[pressed];
        g.drawString(right, Rfb.W - 24 - g.getFontMetrics().stringWidth(right), 44);
        for (int i = 0; i < 6; i++) {
            int x = 20 + i % 3 * 256, top = i < 3 ? 74 : 348, height = i < 3 ? 260 : 108;
            g.setColor(new Color(COLORS[i]));
            g.fillRoundRect(x, top, 248, height, 44, 44);
            if (i == pressed) {
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(5));
                g.drawRoundRect(x + 3, top + 3, 242, height - 6, 40, 40);
            }
            g.setColor(i == 4 ? new Color(0x082129) : Color.WHITE);
            if (i < 3) {
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 80));
                String letter = TILES[i].substring(0, 1);
                g.drawString(letter, x + 124 - g.getFontMetrics().stringWidth(letter) / 2, 205);
            }
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, i < 3 ? 26 : 23));
            g.drawString(TILES[i], x + 124 - g.getFontMetrics().stringWidth(TILES[i]) / 2, i < 3 ? 283 : 409);
        }
        g.dispose();
        return image.getRGB(0, 0, Rfb.W, Rfb.H, null, 0, Rfb.W);
    }

    public int[] pixels() { return picture; }
    public void press(int x, int y) {
        if (x < 20 || x >= 780 || (x - 20) % 256 >= 248) return;
        int tile = (x - 20) / 256 + (y >= 74 && y < 334 ? 0 : y >= 348 && y < 456 ? 3 : 6);
        if (tile > 5) return;
        log.accept("touched " + TILES[tile]);
        picture = draw(tile);
    }

    static void prepareIcon() throws IOException {
        BufferedImage image = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", png);
        Link.icon = png.toByteArray();
    }

    /** Runs the bridge on the network interface args[0]. */
    public static void main(String[] args) throws Exception {
        NetworkInterface net = NetworkInterface.getByName(args[0]);
        InterfaceAddress address = net.getInterfaceAddresses().stream()
            .filter(a -> a.getAddress() instanceof Inet4Address).findFirst().get();
        Consumer<String> log = s -> System.out.println("phone: " + s);
        prepareIcon();
        new Link(address.getAddress(), address.getNetworkPrefixLength(), log, new VirtualPhone(log)).start(net, true);
        System.out.println("phone: listening on " + net.getName() + " " + address.getAddress().getHostAddress());
        Thread.sleep(Long.MAX_VALUE);
    }
}
