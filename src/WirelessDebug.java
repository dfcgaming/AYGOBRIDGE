package local.aygobridge;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.provider.Settings;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Turns the phone's own Wireless debugging on and finds its TLS port, so AygoBridge can open an adb
 * connection to itself over loopback and start the shell-user Agent with no computer in the loop.
 *
 * Enabling the setting needs WRITE_SECURE_SETTINGS, granted once over adb during setup; that grant
 * and the paired adb key both survive reboot, so after the one-time setup no computer is needed.
 * Android 11+ randomises the port on each enable/reboot/sleep, so the port is found fresh over mDNS
 * (_adb-tls-connect._tcp), not remembered. Wireless debugging needs a network interface with an IP;
 * in the car, with no Wi-Fi, a local-only hotspot is brought up first (see SelfStart).
 */
public final class WirelessDebug {
    // AOSP Settings.Global.ADB_WIFI_ENABLED (hidden), the toggle behind Developer options.
    private static final String ADB_WIFI_ENABLED = "adb_wifi_enabled";
    private static final String TLS_CONNECT = "_adb-tls-connect._tcp";

    public static boolean isEnabled(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), ADB_WIFI_ENABLED, 0) == 1;
    }

    /** Needs WRITE_SECURE_SETTINGS. Returns false if the write is refused (grant missing). */
    public static boolean setEnabled(Context c, boolean on) {
        try {
            return Settings.Global.putInt(c.getContentResolver(), ADB_WIFI_ENABLED, on ? 1 : 0);
        } catch (SecurityException notGranted) {
            return false;
        }
    }

    /**
     * Finds the loopback TLS-connect port adbd is listening on, over mDNS. The service is advertised
     * on the device itself, so the caller connects to 127.0.0.1 with this port. Returns -1 on timeout.
     */
    public static int findPort(Context c, long timeoutMs) {
        NsdManager nsd = (NsdManager) c.getSystemService(Context.NSD_SERVICE);
        final CompletableFuture<Integer> port = new CompletableFuture<>();
        NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            public void onServiceFound(NsdServiceInfo s) {
                nsd.resolveService(s, new NsdManager.ResolveListener() {
                    public void onServiceResolved(NsdServiceInfo r) { port.complete(r.getPort()); }
                    public void onResolveFailed(NsdServiceInfo r, int e) { }
                });
            }
            public void onServiceLost(NsdServiceInfo s) { }
            public void onDiscoveryStarted(String t) { }
            public void onDiscoveryStopped(String t) { }
            public void onStartDiscoveryFailed(String t, int e) {
                port.completeExceptionally(new RuntimeException("mDNS discovery failed to start: " + e));
            }
            public void onStopDiscoveryFailed(String t, int e) { }
        };
        try {
            nsd.discoverServices(TLS_CONNECT, NsdManager.PROTOCOL_DNS_SD, discovery);
            return port.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (Exception noPort) {
            return -1;
        } finally {
            try { nsd.stopServiceDiscovery(discovery); } catch (Exception ignore) { }
        }
    }

    private WirelessDebug() { }
}
