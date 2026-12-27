package local.aygobridge;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.IBinder;
import java.io.*;
import java.lang.reflect.*;
import java.lang.reflect.Proxy;
import java.net.*;
import java.nio.channels.FileLock;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * Gives the phone's USB NCM network the addressing MirrorLink needs. Apps may not do this, so it
 * runs as the adb shell user through app_process. Ncm.ps1 and ncm.sh start it.
 *
 * MirrorLink (ETSI TS 103 544-1, 5.4.1) makes the USB device run a DHCP server that hands out an
 * address in 192.168.2-127.x. Android's tethering service supplies that server.
 */
public final class NcmShare {
    static final String PHONE = "192.168.7.2", CAR = "192.168.7.44";
    static final int PREFIX = 24;
    static final String DIR = "/data/local/tmp/";
    static final int TETHERING_NCM = 4, TETHERING_VIRTUAL = 7;

    /** Everything that touches the device, so that the logic can run off the phone. */
    interface Phone {
        String run(String... command) throws IOException;
        /** Name and IPv4 address (or null) of the USB network, or null when there is none. */
        String[] network() throws IOException;
        IBinder tethering();
        void pause(long ms) throws InterruptedException;
        boolean stopRequested();
        void log(String line);
    }

    /** The tethering service checks that the package name belongs to the calling UID. */
    static final class ShellContext extends ContextWrapper {
        ShellContext() { super(null); }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getAttributionTag() { return null; }
        @Override public Context getApplicationContext() { return this; }
    }

    private final Phone phone;
    private final boolean allowInternet;
    /** Leave USB on NCM at the end, for a phone that has NCM as its own default. */
    boolean keepUsb;
    private Object manager, request;
    private int type;

    NcmShare(Phone phone, boolean allowInternet) {
        this.phone = phone;
        this.allowInternet = allowInternet;
    }

    /**
     * Android's own NCM tethering only accepts interfaces called ncmN, and shares no internet.
     * Samsung calls the interface usb0. Only virtual tethering accepts a chosen interface name, and
     * Android does not allow local-only scope for it, so the car could then use mobile data.
     */
    static int tetheringType(String iface) {
        return iface.matches("ncm[0-9]+") ? TETHERING_NCM : TETHERING_VIRTUAL;
    }

    /** Old and vendor builds may print something else. Assume a cable then. */
    static boolean connected(String dumpsys) {
        return !dumpsys.matches("(?s).*\\bconnected=false\\b.*");
    }

    static boolean hasNcm(String functions) {
        return Arrays.asList(functions.trim().toLowerCase(Locale.ROOT).split("[,\\s]+")).contains("ncm");
    }

    /** What to give back afterwards: the earlier function, or file transfer when there was none. */
    static String restoreTo(String functions) {
        for (String f : functions.trim().toLowerCase(Locale.ROOT).split("[,\\s]+"))
            if (f.matches("mtp|ptp|rndis|midi")) return f;
        return "mtp";
    }

    void serve(long millis) throws Exception {
        String before = phone.run("svc", "usb", "getFunctions");
        long end = System.nanoTime() + millis * 1000000L;
        String serving = null, said = "";
        int failures = 0;
        try {
            while (System.nanoTime() < end && !phone.stopRequested()) {
                String[] net = phone.network();
                String now;
                if (serving != null && net != null && net[0].equals(serving) && PHONE.equals(net[1])) {
                    now = "Ready on " + serving + ": phone " + PHONE + ", car " + CAR;
                    failures = 0;
                } else if (serving != null) {
                    now = "USB network lost";
                    stopTethering();
                    serving = null;
                } else if (!connected(phone.run("dumpsys", "usb"))) {
                    now = "Waiting for a USB cable";
                } else if (!hasNcm(phone.run("svc", "usb", "getFunctions"))) {
                    now = "Switching USB to NCM";
                    phone.run("svc", "usb", "setFunctions", "ncm");
                    phone.pause(2000);
                } else if (net == null) {
                    now = "Waiting for the USB network";
                } else if (net[1] != null) {
                    now = net[0] + " already has " + net[1] + ", leaving it alone";
                } else if (tetheringType(net[0]) == TETHERING_VIRTUAL && !allowInternet) {
                    throw new IOException("This phone names its USB network " + net[0] + ". Android can only"
                        + " serve that name in a mode that also lets the car use mobile data."
                        + " Add --allow-internet to accept that.");
                } else {
                    startTethering(net[0]);
                    if (waitForAddress(net[0])) {
                        serving = net[0];
                        continue;
                    }
                    stopTethering();
                    now = "Android accepted the request but did not set " + PHONE;
                    if (++failures == 3) throw new IOException(now);
                }
                if (!now.equals(said)) phone.log(said = now);
                phone.pause(1000);
            }
        } finally {
            if (request != null) try { stopTethering(); } catch (Exception e) { phone.log("Stop failed: " + e); }
            if (keepUsb) phone.log("Stopped");
            else {
                String back = restoreTo(before);
                phone.run("svc", "usb", "setFunctions", back);
                phone.log("Stopped, USB set back to " + back);
            }
        }
    }

    private boolean waitForAddress(String iface) throws Exception {
        for (int i = 0; i < 20; i++) {
            String[] net = phone.network();
            if (net != null && net[0].equals(iface) && PHONE.equals(net[1])) return true;
            phone.pause(500);
        }
        return false;
    }

    // The calls below are system APIs that the public SDK does not contain.

    private static final String TM = "android.net.TetheringManager";

    private void startTethering(String iface) throws Exception {
        if (manager == null) {
            Supplier<IBinder> service = phone::tethering;
            manager = Class.forName(TM).getConstructor(Context.class, Supplier.class)
                .newInstance(new ShellContext(), service);
        }
        type = tetheringType(iface);
        Class<?> builderType = Class.forName(TM + "$TetheringRequest$Builder");
        Class<?> address = Class.forName("android.net.LinkAddress");
        Constructor<?> with = address.getConstructor(InetAddress.class, int.class);
        Object builder = builderType.getConstructor(int.class).newInstance(type);
        builderType.getMethod("setStaticIpv4Addresses", address, address)
            .invoke(builder, with.newInstance(InetAddress.getByName(PHONE), PREFIX), with.newInstance(InetAddress.getByName(CAR), PREFIX));
        builderType.getMethod("setShouldShowEntitlementUi", boolean.class).invoke(builder, false);
        if (type == TETHERING_VIRTUAL) try {
            builderType.getMethod("setInterfaceName", String.class).invoke(builder, iface);
        } catch (NoSuchMethodException e) {
            throw new IOException("This Android version cannot serve a USB network called " + iface);
        }
        request = builderType.getMethod("build").invoke(builder);
        int error = call("startTethering", "StartTetheringCallback", "onTetheringFailed");
        if (error != 0) {
            request = null;
            throw new IOException("Android refused USB sharing, tethering error " + error);
        }
    }

    private void stopTethering() throws Exception {
        if (request == null) return;
        try {
            int error = call("stopTethering", "StopTetheringCallback", "onStopTetheringFailed");
            if (error != 0) phone.log("Stopping the old network returned error " + error);
        } catch (ClassNotFoundException | NoSuchMethodException older) {
            Class.forName(TM).getMethod("stopTethering", int.class).invoke(manager, type);
        } finally {
            request = null;
        }
    }

    /** Calls method(request, executor, callback) and waits. Returns 0 or the tethering error. */
    private int call(String method, String callbackName, String failure) throws Exception {
        CompletableFuture<Integer> result = new CompletableFuture<>();
        Class<?> callback = Class.forName(TM + "$" + callbackName);
        Object listener = Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback}, (self, m, args) -> {
            if (m.getDeclaringClass() == Object.class) {
                if (m.getName().equals("equals")) return self == args[0];
                return m.getName().equals("hashCode") ? (Object) System.identityHashCode(self) : callbackName;
            }
            result.complete(m.getName().equals(failure) ? (Integer) args[0] : 0);
            return null;
        });
        Executor direct = Runnable::run;
        Class.forName(TM).getMethod(method, Class.forName(TM + "$TetheringRequest"), Executor.class, callback)
            .invoke(manager, request, direct, listener);
        try {
            return result.get(20, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IOException("Android did not answer " + method);
        }
    }

    static final class Device implements Phone {
        final File stop = new File(DIR + "aygobridge-ncm.stop");
        public String run(String... command) throws IOException {
            Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
            p.getOutputStream().close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = p.getInputStream().read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
        public String[] network() throws IOException {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.getName().matches("(usb|ncm)[0-9]+")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses()))
                    if (a instanceof Inet4Address) return new String[]{n.getName(), a.getHostAddress()};
                return new String[]{n.getName(), null};
            }
            return null;
        }
        public IBinder tethering() {
            try {
                return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "tethering");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        public void pause(long ms) throws InterruptedException { Thread.sleep(ms); }
        public boolean stopRequested() { return stop.exists(); }
        public void log(String line) {
            System.out.println(new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new Date()) + "  " + line);
        }
    }

    public static void main(String[] args) {
        int status = 1;
        Device device = new Device();
        try (RandomAccessFile lockFile = new RandomAccessFile(DIR + "aygobridge-ncm.lock", "rw");
             FileLock lock = lockFile.getChannel().tryLock()) {
            int minutes = 60;
            boolean internet = false;
            for (int i = 0; i < args.length; i++) {
                if (args[i].equals("--allow-internet")) internet = true;
                else if (args[i].equals("--minutes") && i + 1 < args.length) minutes = Integer.parseInt(args[++i]);
                else throw new IllegalArgumentException("Unknown option " + args[i]);
            }
            if (minutes < 1 || minutes > 480) throw new IllegalArgumentException("--minutes must be 1 to 480");
            if (lock == null) throw new IOException("Already running. Stop it first.");
            device.stop.delete();
            new NcmShare(device, internet).serve(minutes * 60000L);
            status = 0;
        } catch (Throwable e) {
            Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            device.log("Failed: " + (cause.getMessage() == null ? cause : cause.getMessage()));
        }
        System.out.flush();
        System.exit(status); // Binder threads would keep the process alive.
    }
}
