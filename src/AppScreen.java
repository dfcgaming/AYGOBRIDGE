package local.aygobridge;

import android.content.Context;
import android.content.ContextWrapper;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.*;
import android.view.*;
import java.io.*;
import java.lang.reflect.*;
import java.nio.channels.FileLock;
import java.util.Locale;

/**
 * A second phone screen for the car, on which other apps can run. Android does not let an app open
 * other apps on a screen it made, or touch them, so this runs as the adb shell user through
 * app_process, like NcmShare. VirtualPhone.ps1, Ncm.ps1 and ncm.sh start it.
 *
 * AygoBridge supplies the surface and gets the pictures directly. Only its UID may give commands.
 */
public final class AppScreen extends Binder {
    static final String AUTHORITY = "local.aygobridge.screen";
    static final int OPEN = 1, LAUNCH = 2, TOUCH = 3, KEY = 4, CLOSE = 5, EMPTY = 6, SOUND = 7;

    // DisplayManager flags that are not in the public SDK, with the Android version that added them.
    private static final int SUPPORTS_TOUCH = 1 << 6, DESTROY_CONTENT = 1 << 8;
    private static final int TRUSTED = 1 << 10, OWN_DISPLAY_GROUP = 1 << 11, ALWAYS_UNLOCKED = 1 << 12; // 33
    private static final int OWN_FOCUS = 1 << 14; // 34

    /** The display service checks that the package name belongs to the calling UID. */
    static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) { super(base); }
        @Override public String getOpPackageName() { return "com.android.shell"; }
        @Override public String getPackageName() { return "com.android.shell"; }
        @Override public String getAttributionTag() { return null; }
        @Override public Context getApplicationContext() { return this; }
    }

    private final Context context;
    private final int owner;
    private VirtualDisplay display;
    private long downTime;

    AppScreen(Context context, int owner) {
        this.context = context;
        this.owner = owner;
    }

    static int displayFlags(int sdk) {
        int flags = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC | DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY | SUPPORTS_TOUCH | DESTROY_CONTENT;
        // A group of its own keeps the car screen on while the phone itself is locked.
        if (sdk >= 33) flags |= TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED;
        if (sdk >= 34) flags |= OWN_FOCUS;
        return flags;
    }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code < OPEN || code > SOUND) return super.onTransact(code, data, reply, flags);
        if (Binder.getCallingUid() != owner) throw new SecurityException("Only AygoBridge may use this");
        long caller = Binder.clearCallingIdentity();
        try {
            String error = "";
            if (code == SOUND) {
                // A failure is answered below, like for the other commands.
                try (ParcelFileDescriptor sound = SoundTap.start(context)) {
                    reply.writeString("");
                    sound.writeToParcel(reply, 0);
                }
                return true;
            }
            switch (code) {
            case OPEN: open(Surface.CREATOR.createFromParcel(data), data.readInt(), data.readInt(), data.readInt()); break;
            case LAUNCH: error = launch(data.readString()); break;
            case TOUCH: touch(data.readInt(), data.readInt(), data.readInt()); break;
            case KEY: key(data.readInt()); break;
            case CLOSE: close(); break;
            case EMPTY: error = empty() ? "empty" : ""; break;
            }
            if (reply != null) reply.writeString(error);
        } catch (Exception e) {
            Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            log("Command " + code + " failed: " + cause);
            if (reply != null) reply.writeString(cause.toString());
        } finally {
            Binder.restoreCallingIdentity(caller);
        }
        return true;
    }

    private synchronized void open(Surface surface, int width, int height, int density) throws Exception {
        close();
        Constructor<DisplayManager> make = DisplayManager.class.getDeclaredConstructor(Context.class);
        make.setAccessible(true);
        display = make.newInstance(context).createVirtualDisplay("AygoBridge car screen", width, height, density,
            surface, displayFlags(Build.VERSION.SDK_INT));
        if (display == null) throw new IOException("Android made no display");
        log("Car screen is display " + display.getDisplay().getDisplayId());
        keyboardHere();
    }

    /** Shows the keyboard on the car screen. Android would otherwise put it on the phone's own screen. */
    private void keyboardHere() {
        try {
            Object windows = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
            Class<?> api = Class.forName("android.view.IWindowManager");
            if (Build.VERSION.SDK_INT >= 31) api.getMethod("setDisplayImePolicy", int.class, int.class).invoke(windows, id(), 0);
            else api.getMethod("setShouldShowIme", int.class, boolean.class).invoke(windows, id(), true);
        } catch (Exception e) {
            Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            log("The keyboard stays on the phone's own screen: " + cause);
        }
    }

    synchronized void close() {
        if (display == null) return;
        display.release();
        display = null;
        log("Car screen closed");
    }

    private synchronized int id() throws IOException {
        if (display == null) throw new IOException("The car screen is not open");
        return display.getDisplay().getDisplayId();
    }

    /** Takes a component name such as com.spotify.music/.MainActivity. Moves the app if it is open on the phone. */
    private String launch(String component) throws Exception {
        if (!component.matches("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")) throw new IOException("Not a component name");
        String out = run("cmd", "activity", "start-activity", "--display", String.valueOf(id()),
            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", component);
        log("Open " + component);
        return out.contains("Error") || out.contains("Exception") ? out.trim() : "";
    }

    /** Whether no app is visible on the car screen any more, such as after Back on an app's first page. */
    private boolean empty() throws IOException {
        String on = "displayId=" + id() + " ";
        boolean here = false, listed = false;
        for (String line : run("am", "stack", "list").split("\n")) {
            if (line.contains("displayId=")) here = (line + " ").contains(on);
            else if (line.contains("taskId=")) {
                listed = true;
                if (here && line.contains("visible=true")) return false;
            }
        }
        return listed;
    }

    private synchronized void touch(int action, int x, int y) throws Exception {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent.PointerProperties finger = new MotionEvent.PointerProperties();
        finger.id = 0; // The default is invalid, and Android then refuses the touch.
        finger.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords at = new MotionEvent.PointerCoords();
        at.x = x;
        at.y = y;
        at.size = 1;
        at.pressure = action == MotionEvent.ACTION_UP ? 0 : 1;
        MotionEvent event = MotionEvent.obtain(downTime, now, action, 1, new MotionEvent.PointerProperties[]{finger},
            new MotionEvent.PointerCoords[]{at}, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        inject(event);
        event.recycle();
    }

    private synchronized void key(int code) throws Exception {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            inject(new KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD));
    }

    private void inject(InputEvent event) throws Exception {
        InputEvent.class.getMethod("setDisplayId", int.class).invoke(event, id());
        Class<?> manager;
        try {
            manager = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException older) {
            manager = Class.forName("android.hardware.input.InputManager");
        }
        Object input = manager.getMethod("getInstance").invoke(null);
        manager.getMethod("injectInputEvent", InputEvent.class, int.class).invoke(input, event, 0);
    }

    static String run(String... command) throws IOException {
        java.lang.Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        p.getOutputStream().close();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        for (int n; (n = p.getInputStream().read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toString("UTF-8");
    }

    static void log(String line) {
        System.out.println(new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date()) + "  " + line);
    }

    private static Context systemContext() throws Exception {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Constructor<?> make = type.getDeclaredConstructor();
        make.setAccessible(true);
        Object thread = make.newInstance();
        Field current = type.getDeclaredField("sCurrentActivityThread");
        current.setAccessible(true);
        current.set(null, thread);
        Field system = type.getDeclaredField("mSystemThread");
        system.setAccessible(true);
        system.setBoolean(thread, true);
        // Samsung reads the configuration while it makes the context, and only a normal app start sets this.
        try {
            Field config = type.getDeclaredField("mConfigurationController");
            config.setAccessible(true);
            if (config.get(thread) == null) {
                Constructor<?> controller = Class.forName("android.app.ConfigurationController")
                    .getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
                controller.setAccessible(true);
                config.set(thread, controller.newInstance(thread));
            }
        } catch (ClassNotFoundException | NoSuchFieldException | NoSuchMethodException older) {
            // Android 11 has no such class and does not need it.
        }
        return new ShellContext((Context) type.getMethod("getSystemContext").invoke(thread));
    }

    /** Hands this helper to the running app through its provider. Returns the app's own binder. */
    private IBinder offer() throws Exception {
        Object activity = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class<?> api = Class.forName("android.app.IActivityManager");
        IBinder token = new Binder();
        Object holder = api.getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class)
            .invoke(activity, AUTHORITY, 0, token, "AygoBridge");
        if (holder == null) return null;
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            if (provider == null) return null;
            Bundle extras = new Bundle();
            extras.putBinder("helper", this);
            Class<?> type = Class.forName("android.content.IContentProvider");
            Bundle answer;
            if (Build.VERSION.SDK_INT >= 31) {
                Class<?> source = Class.forName("android.content.AttributionSource");
                Object maker = Class.forName("android.content.AttributionSource$Builder").getConstructor(int.class).newInstance(android.os.Process.myUid());
                maker.getClass().getMethod("setPackageName", String.class).invoke(maker, "com.android.shell");
                answer = (Bundle) type.getMethod("call", source, String.class, String.class, String.class, Bundle.class)
                    .invoke(provider, maker.getClass().getMethod("build").invoke(maker), AUTHORITY, "helper", null, extras);
            } else {
                answer = (Bundle) type.getMethod("call", String.class, String.class, String.class, String.class, String.class, Bundle.class)
                    .invoke(provider, "com.android.shell", null, AUTHORITY, "helper", null, extras);
            }
            return answer == null ? null : answer.getBinder("app");
        } finally {
            api.getMethod("removeContentProviderExternalAsUser", String.class, IBinder.class, int.class).invoke(activity, AUTHORITY, token, 0);
        }
    }

    private void serve() throws Exception {
        String said = "";
        for (IBinder app = null; ; Thread.sleep(2000)) {
            if (app != null && app.isBinderAlive()) continue;
            if (app != null) {
                close();
                app = null;
                said = "";
            }
            String now = "Waiting for AygoBridge to be opened";
            // Asking the provider would start the app, so only do that when it runs already.
            if (!run("pidof", "local.aygobridge").trim().isEmpty()) {
                app = offer();
                if (app != null) {
                    // Without this, isBinderAlive never notices that the app has gone.
                    app.linkToDeath(() -> {}, 0);
                    now = "Ready";
                }
            }
            if (!now.equals(said)) log(said = now);
        }
    }

    public static void main(String[] args) {
        try (RandomAccessFile lockFile = new RandomAccessFile(NcmShare.DIR + "aygobridge-screen.lock", "rw");
             FileLock lock = lockFile.getChannel().tryLock()) {
            if (lock == null) throw new IOException("Already running");
            serveForever();
        } catch (Throwable e) {
            fail(e);
        }
    }

    /** Sets up the car screen and runs its looper until the process ends. Used by AppScreen's own
     *  main and by Agent, which runs the car screen alongside the USB link in one process. */
    static void serveForever() throws Exception {
        Looper.prepareMainLooper();
        Context context = systemContext();
        int uid = Integer.parseInt(run("cmd", "package", "list", "packages", "-U", "local.aygobridge")
            .replaceAll("(?s).*package:local\\.aygobridge uid:([0-9]+).*", "$1").trim());
        AppScreen screen = new AppScreen(context, uid);
        Thread worker = new Thread(() -> {
            try {
                screen.serve();
            } catch (Throwable e) {
                fail(e);
            }
        });
        worker.start();
        Looper.loop();
    }

    private static void fail(Throwable e) {
        Throwable cause = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
        log("Failed: " + cause);
        System.out.flush();
        System.exit(1); // Binder threads would keep the process alive.
    }
}
