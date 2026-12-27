package local.aygobridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ssl.SSLSockets;
import android.os.SystemClock;
import android.provider.Settings;
import java.io.*;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.function.Consumer;

/**
 * Starts the Agent helper from the phone itself, through the phone's own debugging service.
 *
 * pair() is needed once: the user types Android's pairing code into AygoBridge. From then on:
 * - arm() turns Wireless debugging on, asks adbd to listen on a fixed port, and turns it off again.
 *   This needs a Wi-Fi network, once after each restart of the phone. StartJob does it by itself.
 * - start() starts the helper through that port. This works without Wi-Fi, so also in the car.
 *   Plugging in the cable restarts adbd and ends the helper, but the port stays, so keep() starts
 *   the helper again.
 *
 * The port can be reached from the Wi-Fi network too. adbd only lets in keys that the phone trusts.
 */
final class SelfStart {
    private static final Object LOCK = new Object();
    private static final String PAIRED = "paired", PORT = "port", APK = "agentApk";

    /** What the user has to do, in words for the screen. */
    static final class NeedsUser extends IOException {
        NeedsUser(String what) { super(what); }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("selfstart", Context.MODE_PRIVATE); }
    static boolean paired(Context c) { return prefs(c).getBoolean(PAIRED, false); }

    private static AdbKey key(Context c) throws IOException, GeneralSecurityException {
        return AdbKey.load(new File(c.getNoBackupFilesDir(), "adbkey"));
    }

    private static int port(Context c) {
        int port = prefs(c).getInt(PORT, 0);
        if (port == 0) {
            // Not adb's usual 5555, which is what others on a network look for.
            port = 30000 + new SecureRandom().nextInt(20000);
            prefs(c).edit().putInt(PORT, port).commit();
        }
        return port;
    }

    /** Uses the code and port of the "Pair device with pairing code" window, which must stay open. */
    static void pair(Context c, int port, String code) throws IOException, GeneralSecurityException {
        synchronized (LOCK) {
            AdbPairing.pair(key(c), port, code, s -> SSLSockets.exportKeyingMaterial(s, "adb-label\0", null, 64));
            prefs(c).edit().putBoolean(PAIRED, true).commit();
        }
    }

    /** Opens the port that lasts until the phone restarts. Does nothing when it is open already. */
    static void arm(Context c, Consumer<String> log) throws IOException, GeneralSecurityException, InterruptedException {
        synchronized (LOCK) {
            if (!paired(c)) throw new NeedsUser("Pair AygoBridge with this phone first (button below)");
            AdbClient open = reach(c);
            if (open != null) { open.close(); return; }
            boolean wasOn = WirelessDebug.isEnabled(c);
            if (!wasOn) {
                log.accept("Turning Wireless debugging on for a moment");
                WirelessDebug.setEnabled(c, true);
                // Android turns it back off within moments when it does not allow it here.
                Thread.sleep(2000);
                if (!WirelessDebug.isEnabled(c))
                    throw new NeedsUser("After a restart the phone needs Wi-Fi once. Connect to Wi-Fi, and if Android asks, always allow Wireless debugging on that network");
            }
            try (AdbClient adb = viaWireless(c)) {
                prepare(c, adb, log);
                adb.listen(port(c));
            }
            for (int i = 0; ; i++) {
                Thread.sleep(1000);
                open = reach(c);
                if (open != null) { open.close(); break; }
                if (i == 15) throw new IOException("The phone's debugging service did not come back");
            }
            log.accept("Ready until the phone restarts, also without Wi-Fi");
            if (!wasOn) WirelessDebug.setEnabled(c, false);
        }
    }

    private static AdbClient viaWireless(Context c) throws IOException, GeneralSecurityException, InterruptedException {
        int port = WirelessDebug.findPort(c, WirelessDebug.CONNECT, 15000);
        if (port < 0) throw new IOException("Wireless debugging is on, but Android does not announce its port");
        try {
            return AdbClient.connect(key(c), port);
        } catch (AdbClient.NotPaired e) {
            forget(c);
            throw e;
        }
    }

    /** One-time settings that make later starts possible. */
    private static void prepare(Context c, AdbClient adb, Consumer<String> log) throws IOException {
        String said = adb.shell("pm grant " + c.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS").trim();
        if (!said.isEmpty()) log.accept("Android refused the settings permission: " + said);
        // Without this, adbd stops as soon as Wireless debugging goes off.
        if (Settings.Global.getInt(c.getContentResolver(), Settings.Global.ADB_ENABLED, 0) != 1) {
            log.accept("Turning USB debugging on, which the car link needs");
            adb.shell("settings put global adb_enabled 1");
        }
        // The car only accepts NCM. This makes it the phone's own choice for each cable.
        said = adb.shell("svc usb setScreenUnlockedFunctions ncm").trim();
        if (!said.isEmpty()) log.accept("USB mode: " + said);
    }

    /** A connection through the lasting port, or null when that is not open. */
    private static AdbClient reach(Context c) throws IOException, GeneralSecurityException {
        try {
            return AdbClient.connect(key(c), port(c));
        } catch (SocketException | SocketTimeoutException | EOFException closed) {
            return null;
        } catch (AdbClient.NotPaired e) {
            forget(c);
            throw e;
        }
    }

    private static void forget(Context c) { prefs(c).edit().putBoolean(PAIRED, false).commit(); }

    /** Starts the helper, and ends an earlier one first. */
    static void start(Context c, Consumer<String> log) throws IOException, GeneralSecurityException, InterruptedException {
        synchronized (LOCK) {
            arm(c, log);
            AdbClient adb = reach(c);
            if (adb == null) throw new IOException("The phone's debugging service is restarting");
            try {
                String apk = c.getPackageCodePath(), dir = NcmShare.DIR;
                adb.shell("pkill -f 'local.aygobridge.[AN]'; rm -f " + dir + "aygobridge-ncm.stop; sleep 1");
                adb.shell("CLASSPATH='" + apk + "' setsid nohup app_process / local.aygobridge.Agent --allow-internet --keep-usb >"
                    + dir + "aygobridge-agent.log 2>&1 </dev/null &");
                prefs(c).edit().putString(APK, apk).apply();
                log.accept("Helper started from the phone");
            } finally {
                adb.close();
            }
        }
    }

    /** Keeps the helper running until the thread is interrupted. */
    static void keep(Context c, Consumer<String> log) {
        try {
            // After an update an old helper would go on with the old code.
            boolean stale = !c.getPackageCodePath().equals(prefs(c).getString(APK, c.getPackageCodePath()));
            long missing = SystemClock.elapsedRealtime();
            for (;; Thread.sleep(500)) {
                long now = SystemClock.elapsedRealtime();
                if (ScreenProvider.helper != null && !stale) missing = now;
                // A helper that is still alive reports to the app within two seconds.
                if (now - missing < 3500) continue;
                try {
                    start(c, log);
                    stale = false;
                    Thread.sleep(6000);
                } catch (NeedsUser | AdbClient.NotPaired e) {
                    log.accept(e.getMessage());
                    Thread.sleep(10000);
                } catch (IOException | GeneralSecurityException | RuntimeException e) {
                    log.accept("Helper not started: " + (e.getMessage() == null ? e : e.getMessage()));
                    Thread.sleep(5000);
                }
                missing = SystemClock.elapsedRealtime();
            }
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
        }
    }

    private SelfStart() { }
}
