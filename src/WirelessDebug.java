package local.aygobridge;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.provider.Settings;
import java.io.IOException;
import java.net.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The phone's own Wireless debugging: its switch, and the ports it listens on. Android picks new
 * ports each time and announces them over mDNS, so they are looked up and never remembered.
 *
 * Android only allows Wireless debugging while the phone is connected to a Wi-Fi network. Mobile
 * data or the phone's own hotspot do not count (AdbDebuggingManager.getCurrentWifiApInfo).
 */
final class WirelessDebug {
    static final String CONNECT = "_adb-tls-connect._tcp", PAIR = "_adb-tls-pairing._tcp";
    // Settings.Global.ADB_WIFI_ENABLED, which is not in the public SDK.
    private static final String SWITCH = "adb_wifi_enabled";

    static boolean isEnabled(Context c) { return Settings.Global.getInt(c.getContentResolver(), SWITCH, 0) == 1; }

    /** Needs WRITE_SECURE_SETTINGS, which SelfStart gives the app after pairing. */
    static boolean setEnabled(Context c, boolean on) {
        try {
            return Settings.Global.putInt(c.getContentResolver(), SWITCH, on ? 1 : 0);
        } catch (SecurityException notGranted) {
            return false;
        }
    }

    /** The port of the given service on this phone, or -1 when Android announces none in time. */
    static int findPort(Context c, String service, long timeoutMs) throws InterruptedException {
        NsdManager nsd = c.getSystemService(NsdManager.class);
        CompletableFuture<Integer> port = new CompletableFuture<>();
        NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            public void onServiceFound(NsdServiceInfo s) { resolve(nsd, s, port, 5); }
            public void onServiceLost(NsdServiceInfo s) { }
            public void onDiscoveryStarted(String t) { }
            public void onDiscoveryStopped(String t) { }
            public void onStartDiscoveryFailed(String t, int e) { port.complete(-1); }
            public void onStopDiscoveryFailed(String t, int e) { }
        };
        nsd.discoverServices(service, NsdManager.PROTOCOL_DNS_SD, discovery);
        try {
            return port.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException none) {
            return -1;
        } finally {
            try { nsd.stopServiceDiscovery(discovery); } catch (IllegalArgumentException neverStarted) { }
        }
    }

    private static void resolve(NsdManager nsd, NsdServiceInfo s, CompletableFuture<Integer> port, int tries) {
        if (port.isDone()) return;
        nsd.resolveService(s, new NsdManager.ResolveListener() {
            public void onServiceResolved(NsdServiceInfo r) { if (here(r.getHost()) && inUse(r.getPort())) port.complete(r.getPort()); }
            public void onResolveFailed(NsdServiceInfo r, int error) {
                // Older versions resolve one service at a time.
                if (error == NsdManager.FAILURE_ALREADY_ACTIVE && tries > 0) {
                    try { Thread.sleep(200); } catch (InterruptedException e) { return; }
                    resolve(nsd, s, port, tries - 1);
                }
            }
        });
    }

    /** Other phones and computers on the network announce the same services. */
    private static boolean here(InetAddress host) {
        try {
            return host != null && NetworkInterface.getByInetAddress(host) != null;
        } catch (SocketException e) {
            return false;
        }
    }

    /** An old announcement can outlive its port. Connecting would use up a pairing attempt. */
    private static boolean inUse(int port) {
        try (ServerSocket s = new ServerSocket()) {
            s.bind(new InetSocketAddress("127.0.0.1", port));
            return false;
        } catch (IOException taken) {
            return true;
        }
    }

    private WirelessDebug() { }
}
