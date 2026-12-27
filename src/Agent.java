package local.aygobridge;

import java.io.RandomAccessFile;
import java.lang.reflect.InvocationTargetException;
import java.nio.channels.FileLock;

/**
 * One shell-user process that runs both the USB NCM link and the car screen, so that after it is
 * started once (per boot, over adb or wireless debugging) the app needs no computer during use:
 * plug into the car, press Start USB link, and the phone brings up the address and DHCP itself and
 * shows the car screen. setsid and nohup (see agent.sh / Agent.ps1) keep it alive when the cable
 * moves from the computer to the car and when wireless debugging drops. It ends on reboot or on stop.
 *
 * It needs the adb shell user because an ordinary app may neither start tethering nor open other
 * apps on a display it makes. Same reason as NcmShare and AppScreen, which it runs together here.
 */
public final class Agent {
    public static void main(String[] args) {
        try (RandomAccessFile lockFile = new RandomAccessFile(NcmShare.DIR + "aygobridge-agent.lock", "rw");
             FileLock lock = lockFile.getChannel().tryLock()) {
            if (lock == null) { AppScreen.log("Agent already running"); return; }
            boolean internet = false;
            long minutes = 480;
            boolean keepUsb = false;
            for (int i = 0; i < args.length; i++) {
                if (args[i].equals("--allow-internet")) internet = true;
                else if (args[i].equals("--keep-usb")) keepUsb = true;
                else if (args[i].equals("--minutes") && i + 1 < args.length) minutes = Long.parseLong(args[++i]);
                else throw new IllegalArgumentException("Unknown option " + args[i]);
            }
            if (minutes < 1 || minutes > 480) throw new IllegalArgumentException("--minutes must be 1 to 480");
            NcmShare share = new NcmShare(new NcmShare.Device(), internet);
            share.keepUsb = keepUsb;
            final long ms = minutes * 60000L;
            // The USB link runs on its own thread and idles until a cable is present.
            Thread ncm = new Thread(() -> {
                try { share.serve(ms); }
                catch (Throwable e) { AppScreen.log("USB link stopped: " + message(e)); }
            }, "ncm-link");
            ncm.setDaemon(true);
            ncm.start();
            AppScreen.log("Agent started: USB link and car screen");
            // The car screen takes the main looper and blocks here until the process ends.
            AppScreen.serveForever();
        } catch (Throwable e) {
            AppScreen.log("Agent failed: " + message(e));
            System.out.flush();
            System.exit(1); // Binder threads would otherwise keep the process alive.
        }
    }

    private static String message(Throwable e) {
        Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        return cause.getMessage() == null ? cause.toString() : cause.getMessage();
    }
}
