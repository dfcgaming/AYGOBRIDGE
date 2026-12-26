package local.aygobridge;

import android.net.*;
import android.os.IBinder;
import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.*;

/**
 * Runs the NCM helper against Android's real TetheringManager client classes, with a pretend phone
 * and a pretend tethering service behind them. It proves that the calls exist and carry the right
 * values. It does not prove that a phone accepts them.
 */
public final class NcmShareCheck {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static class FakePhone implements NcmShare.Phone {
        final String iface;
        final List<String> log = new ArrayList<>();
        final List<TetheringRequestParcel> started = new ArrayList<>();
        String functions = "mtp", address;
        boolean plugged = true, answers = true;
        int refuse, stops, ticks, end = 40;
        FakePhone(String iface) { this.iface = iface; }

        public String run(String... c) {
            String line = String.join(" ", c);
            if (line.equals("dumpsys usb")) return "handler={\n  connected=" + plugged + "\n}";
            if (line.equals("svc usb getFunctions")) return functions + "\n";
            check(line.startsWith("svc usb setFunctions "), line);
            functions = c[3];
            return "";
        }
        public String[] network() {
            return plugged && functions.equals("ncm") ? new String[]{iface, address} : null;
        }
        public void pause(long ms) { tick(++ticks); }
        void tick(int n) {}
        public boolean stopRequested() { return ticks >= end; }
        public void log(String line) { log.add(line); }

        public IBinder tethering() {
            InvocationHandler service = (self, m, a) -> {
                IIntResultListener reply = a != null && a[a.length - 1] instanceof IIntResultListener
                    ? (IIntResultListener) a[a.length - 1] : null;
                if (m.getName().equals("startTethering")) {
                    check(a[1].equals("com.android.shell"), "caller is the shell package");
                    started.add((TetheringRequestParcel) a[0]);
                    if (refuse == 0 && answers) address = started.get(started.size() - 1).localIPv4Address
                        .getAddress().getHostAddress();
                    reply.onResult(refuse);
                } else if (m.getName().startsWith("stopTethering")) {
                    stops++;
                    address = null;
                    reply.onResult(0);
                }
                return null;
            };
            Object connector = Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ITetheringConnector.class}, service);
            return (IBinder) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{IBinder.class}, (self, m, a) ->
                m.getName().equals("queryLocalInterface") ? connector : m.getName().equals("isBinderAlive") ? (Object) true : null);
        }
    }

    static String fails(FakePhone p, boolean internet) throws Exception {
        try { new NcmShare(p, internet).serve(60000); } catch (IOException e) { return e.getMessage(); }
        throw new AssertionError("expected a failure");
    }

    public static void main(String[] args) throws Exception {
        System.loadLibrary("framework-connectivity-jni"); // Built from native.c.
        FakePhone samsung = new FakePhone("usb0");
        new NcmShare(samsung, true).serve(60000);
        TetheringRequestParcel r = samsung.started.get(0);
        check(samsung.started.size() == 1 && r.tetheringType == TetheringManager.TETHERING_VIRTUAL, "usb0 uses virtual tethering");
        check(r.interfaceName.equals("usb0"), "usb0 is named in the request");
        check(r.localIPv4Address.toString().equals("192.168.7.2/24"), "phone address");
        check(r.staticClientAddress.toString().equals("192.168.7.44/24"), "car address");
        check(samsung.stops == 1 && samsung.functions.equals("mtp"), "stopped and set back to file transfer");

        FakePhone pixel = new FakePhone("ncm0");
        new NcmShare(pixel, false).serve(60000);
        r = pixel.started.get(0);
        check(r.tetheringType == TetheringManager.TETHERING_NCM, "ncm0 uses NCM tethering");
        check(r.connectivityScope == TetheringManager.CONNECTIVITY_SCOPE_LOCAL, "ncm0 shares no internet");

        FakePhone noConsent = new FakePhone("usb0");
        check(fails(noConsent, false).contains("--allow-internet"), "mobile data needs consent");
        check(noConsent.started.isEmpty() && noConsent.functions.equals("mtp"), "nothing shared without consent");

        FakePhone moved = new FakePhone("usb0") {
            void tick(int n) {
                if (n == 8) { plugged = false; functions = ""; address = null; }
                if (n == 14) plugged = true;
            }
        };
        new NcmShare(moved, true).serve(60000);
        check(moved.started.size() == 2 && moved.log.contains("Waiting for a USB cable"), "serves again after moving the cable");

        FakePhone refused = new FakePhone("usb0");
        refused.refuse = TetheringManager.TETHER_ERROR_NO_CHANGE_TETHERING_PERMISSION;
        // Android's client turns this error into an exception on some versions.
        try { fails(refused, true); } catch (Exception e) { /* also a failure */ }
        check(refused.functions.equals("mtp"), "set back after a refusal");

        FakePhone silent = new FakePhone("usb0");
        silent.answers = false;
        silent.end = 1000;
        check(fails(silent, true).contains("did not set"), "gives up when no address appears");
        check(silent.stops == 3, "cleans up each attempt");

        check(NcmShare.hasNcm("ncm,adb\n") && !NcmShare.hasNcm("mtp"), "function list");
        check(NcmShare.restoreTo("").equals("mtp") && NcmShare.restoreTo("ptp,adb").equals("ptp"), "restore");
        check(Discovery.carRange(java.net.InetAddress.getByName(NcmShare.PHONE)), "address is in MirrorLink's range");
        check(!Discovery.carRange(java.net.InetAddress.getByName("192.168.200.1")), "x above 127 is out of range");
        System.out.println("PASS: NCM helper against Android's TetheringManager classes");
        System.exit(0);
    }
}
