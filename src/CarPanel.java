package local.aygobridge;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.media.*;
import android.os.*;
import android.view.*;
import java.nio.IntBuffer;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * What the car shows and what its touches do: a page of app icons, or the app that was opened with
 * a strip of buttons beside it. That app runs on the phone's own screen, which Cast shows and
 * CarTouch touches. With the AppScreen helper it runs on a separate screen instead.
 */
final class CarPanel implements Rfb.Panel {
    static final int W = Rfb.W, H = Rfb.H, STRIP = 80, DENSITY = 160;
    static final int COLUMNS = 4, TILES = 8;
    private static final int DARK = 0xff09131f, TILE = 0xff1a2a3b, MINT = 0xff75e3cc;
    private static final String[] FIRST = {"nl.flitsmeister", "com.google.android.apps.maps", "com.spotify.music"};
    /** Apps the owner allows on the car screen while the car reports it is moving (the Android Auto driving apps). */
    private static final java.util.Set<String> DRIVE_APPS = new java.util.HashSet<>(Arrays.asList(
        "nl.flitsmeister", "com.google.android.apps.maps", "com.spotify.music"));

    private static String packageOf(String component) { return component.substring(0, component.indexOf('/')); }

    static final class App {
        final String name, component;
        final Drawable icon;
        App(String name, String component, Drawable icon) {
            this.name = name;
            this.component = component;
            this.icon = icon;
        }
    }

    private final Context context;
    private final Consumer<String> log;
    /** Opens an app on the phone itself, for when the helper is not running. */
    private final Consumer<App> onPhone;
    private final ExecutorService commands = Executors.newSingleThreadExecutor();
    private final HandlerThread frames = new HandlerThread("Car frames");
    private final Handler handler;
    private List<App> apps = new ArrayList<>();
    private int page;
    private boolean showingApp, pressed, inApp;
    /** The opened app is on the phone's own screen. */
    private boolean mirroring;
    /** The car says it is moving. Then only DRIVE_APPS may open, like Android Auto. */
    private volatile boolean driving;
    private String openPackage = "";
    private String notice = "";
    private int[] strip;
    private volatile int[] shown = new int[W * H];
    /** The app display's last picture. It sends a new one only when something on it changes. */
    private int[] latest;
    private ImageReader reader;
    private IBinder openedOn;

    CarPanel(Context context, Consumer<String> log, Consumer<App> onPhone) {
        this.context = context;
        this.log = log;
        this.onPhone = onPhone;
        frames.start();
        handler = new Handler(frames.getLooper());
        reload();
    }

    @Override public int[] pixels() { return shown; }

    /** The phone's picture, its front app, or one of the permissions behind them changed. */
    synchronized void phoneChanged() {
        if (!mirroring) {
            if (!showingApp) refreshStatus();
            return;
        }
        if (!Cast.sharing) {
            notice = "Phone screen not shared";
            home();
        } else if (!mirrorAllowed(CarTouch.front)) {
            notice = "Parked only";
            home();
        } else {
            int[] picture = Cast.frame;
            if (picture == null || strip == null) return;
            int width = W - STRIP;
            int[] next = new int[W * H];
            for (int y = 0; y < H; y++) {
                System.arraycopy(strip, y * STRIP, next, y * W, STRIP);
                System.arraycopy(picture, y * width, next, y * W + STRIP, width);
            }
            shown = next;
        }
    }

    /** While the car moves, the front app must be known, and be a driving app. */
    private boolean mirrorAllowed(String front) { return !driving || CarTouch.running != null && DRIVE_APPS.contains(front); }

    private String status = "";
    private void refreshStatus() { if (!status.equals(phoneStatus())) home(); }
    private static String phoneStatus() {
        return ScreenProvider.helper != null ? "" : !Cast.sharing ? "Share the phone's screen first"
            : CarTouch.running == null ? "View only: touch is off" : "";
    }

    /** A touch on the car's picture, as a place on the phone. Android centres the phone's screen in it. */
    static float[] onPhone(int x, int y, int phoneW, int phoneH) {
        float scale = Math.min((W - STRIP) / (float) phoneW, H / (float) phoneH);
        return new float[]{Math.max(0, Math.min(phoneW - 1, (x - (W - STRIP - phoneW * scale) / 2) / scale)),
            Math.max(0, Math.min(phoneH - 1, (y - (H - phoneH * scale) / 2) / scale))};
    }

    /** Reads the installed apps again. The three driving apps come first when they are installed. */
    synchronized void reload() {
        PackageManager pm = context.getPackageManager();
        List<App> found = new ArrayList<>();
        Map<App, Integer> rank = new HashMap<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            if (r.activityInfo.packageName.equals(context.getPackageName())) continue;
            App app = new App(r.loadLabel(pm).toString(), r.activityInfo.packageName + "/" + r.activityInfo.name, r.loadIcon(pm));
            int first = Arrays.asList(FIRST).indexOf(r.activityInfo.packageName);
            rank.put(app, first < 0 ? FIRST.length : first);
            found.add(app);
        }
        found.sort(Comparator.<App>comparingInt(rank::get).thenComparing(a -> a.name, String.CASE_INSENSITIVE_ORDER));
        apps = found;
        page = Math.min(page, pages() - 1);
        if (!showingApp) home();
    }

    private int pages() { return Math.max(1, (apps.size() + TILES - 1) / TILES); }

    static RectF tile(int i) {
        float x = 12 + (i % COLUMNS) * 188, y = 52 + (i / COLUMNS) * 139;
        return new RectF(x, y, x + 180, y + 132);
    }

    static RectF bottom(int i) { return new RectF(12 + i * 150, H - 82, 12 + i * 150 + 142, H - 12); }

    /** The head unit's driving status. Mode 3 means the car reports it is moving. */
    @Override public synchronized void driveMode(int mode) {
        boolean moving = mode == 3;
        if (moving == driving) return;
        driving = moving;
        // Send an app that is no longer allowed back to the icons the moment the car starts moving.
        if (driving && showingApp && (mirroring ? !mirrorAllowed(CarTouch.front) : !DRIVE_APPS.contains(openPackage))) {
            notice = "Parked only";
            home();
        } else if (!showingApp) {
            home();
        }
    }

    private boolean allowed(String pkg) { return !driving || DRIVE_APPS.contains(pkg); }

    synchronized void home() {
        showingApp = false;
        if (mirroring) {
            mirroring = false;
            CarTouch service = CarTouch.running;
            if (service != null) service.landscape(false);
        }
        status = phoneStatus();
        Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(DARK);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        text(c, p, "AygoBridge", 16, 40, 28, MINT, Paint.Align.LEFT);
        String right = !notice.isEmpty() ? notice : driving ? "Driving: only Flitsmeister, Maps, Spotify"
            : !status.isEmpty() ? status
            : (page + 1) + " / " + pages();
        text(c, p, right, W - 16, 38, 20, driving && notice.isEmpty() ? 0xffe3b775 : 0xffc7d7e7, Paint.Align.RIGHT);
        for (int i = 0; i < TILES && page * TILES + i < apps.size(); i++) {
            App app = apps.get(page * TILES + i);
            boolean on = allowed(packageOf(app.component));
            RectF r = tile(i);
            p.setColor(on ? TILE : 0xff141d28);
            c.drawRoundRect(r, 20, 20, p);
            int mid = (int) r.centerX();
            app.icon.setBounds(mid - 42, (int) r.top + 10, mid + 42, (int) r.top + 94);
            app.icon.setAlpha(on ? 255 : 70);
            app.icon.draw(c);
            app.icon.setAlpha(255);
            p.setTextSize(22);
            String name = app.name;
            int fits = p.breakText(name, true, r.width() - 20, null);
            if (fits < name.length()) name = name.substring(0, Math.max(1, fits - 1)).trim() + "…";
            text(c, p, name, mid, (int) r.bottom - 12, 22, on ? Color.WHITE : 0xff5a6b7b, Paint.Align.CENTER);
        }
        String[] names = {"Previous", "Play / pause", "Next", "Page back", "More apps"};
        for (int i = 0; i < names.length; i++) {
            if (i >= 3 && pages() == 1) break;
            RectF r = bottom(i);
            p.setColor(i == 1 ? MINT : TILE);
            c.drawRoundRect(r, 18, 18, p);
            text(c, p, names[i], (int) r.centerX(), (int) r.centerY() + 8, 21, i == 1 ? 0xff082129 : Color.WHITE, Paint.Align.CENTER);
        }
        shown = colours(bmp);
    }

    private static void text(Canvas c, Paint p, String s, int x, int y, int size, int color, Paint.Align align) {
        p.setTextSize(size);
        p.setColor(color);
        p.setTextAlign(align);
        c.drawText(s, x, y, p);
    }

    private static int[] colours(Bitmap bmp) {
        int[] rgb = new int[bmp.getWidth() * bmp.getHeight()];
        bmp.getPixels(rgb, 0, bmp.getWidth(), 0, 0, bmp.getWidth(), bmp.getHeight());
        return rgb;
    }

    private void waiting(String name) {
        Bitmap bmp = Bitmap.createBitmap(STRIP, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(DARK);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        String[] names = {"Home", "Back", "Play"};
        for (int i = 0; i < 3; i++) {
            p.setColor(TILE);
            c.drawRoundRect(new RectF(4, i * H / 3 + 4, STRIP - 4, (i + 1) * H / 3 - 4), 16, 16, p);
            text(c, p, names[i], STRIP / 2, i * H / 3 + H / 6 + 8, 22, i == 0 ? MINT : Color.WHITE, Paint.Align.CENTER);
        }
        strip = colours(bmp);
        Bitmap all = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        c = new Canvas(all);
        c.drawColor(DARK);
        c.drawBitmap(bmp, 0, 0, null);
        text(c, p, "Opening " + name + "…", (W + STRIP) / 2, H / 2, 28, Color.WHITE, Paint.Align.CENTER);
        shown = colours(all);
    }

    /** Pointer events from the car, in car screen pixels. */
    @Override public void touch(int action, int x, int y) {
        synchronized (this) {
            if (action == MotionEvent.ACTION_DOWN) {
                pressed = true;
                inApp = showingApp && x >= STRIP;
            } else if (!pressed) return;
            if (action == MotionEvent.ACTION_UP) pressed = false;
            if (inApp) {
                // A finger that slides onto the strip stays with the app it started in.
                int ax = Math.max(0, Math.min(W - STRIP - 1, x - STRIP)), ay = Math.max(0, Math.min(H - 1, y));
                if (!mirroring) commands.execute(() -> ScreenProvider.touch(action, ax, ay));
                else {
                    CarTouch service = CarTouch.running;
                    if (service == null) return;
                    Point size = service.size();
                    float[] at = onPhone(ax, ay, size.x, size.y);
                    service.touch(action, at[0], at[1]);
                }
                return;
            }
            if (action != MotionEvent.ACTION_DOWN) return;
            if (showingApp) {
                if (y < H / 3) home();
                else if (y < 2 * H / 3) back();
                else media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
                return;
            }
            notice = "";
            for (int i = 0; i < TILES && page * TILES + i < apps.size(); i++)
                if (tile(i).contains(x, y)) {
                    open(apps.get(page * TILES + i));
                    return;
                }
            int[] keys = {KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT};
            for (int i = 0; i < 5; i++) {
                if (!bottom(i).contains(x, y)) continue;
                if (i < 3) media(keys[i]);
                else {
                    page = Math.floorMod(page + (i == 3 ? -1 : 1), pages());
                    home();
                }
            }
        }
    }

    @Override public void press(int x, int y) {
        touch(MotionEvent.ACTION_DOWN, x, y);
        touch(MotionEvent.ACTION_UP, x, y);
    }

    private void back() {
        if (mirroring) {
            CarTouch service = CarTouch.running;
            if (service != null) service.back();
            return;
        }
        commands.execute(() -> ScreenProvider.key(KeyEvent.KEYCODE_BACK));
        checkEmpty(700);
    }

    /** Goes back to the icons when no app is left on the screen, after Back on its first page or a crash. */
    private void checkEmpty(int delay) {
        handler.removeCallbacks(emptyCheck);
        handler.postDelayed(emptyCheck, delay);
    }

    private final Runnable emptyCheck = () -> {
        int[] strip;
        synchronized (this) {
            if (!showingApp) return;
            strip = this.strip;
        }
        if (!ScreenProvider.empty()) return;
        synchronized (this) { if (showingApp && strip == this.strip) home(); }
    };

    private void media(int code) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) audio.dispatchMediaKeyEvent(new KeyEvent(action, code));
    }

    private void open(App app) {
        String pkg = packageOf(app.component);
        if (!allowed(pkg)) {
            synchronized (this) { notice = app.name + " is parked only"; home(); }
            return;
        }
        if (ScreenProvider.helper == null) {
            openMirrored(app, pkg);
            return;
        }
        openPackage = pkg;
        waiting(app.name);
        int[] wait = shown;
        showingApp = true;
        commands.execute(() -> {
            String error = ready();
            if (error.isEmpty()) error = ScreenProvider.launch(app.component);
            if (error.isEmpty()) {
                log.accept("Opened " + app.name + " on the car screen");
                // An app that was still open there may have nothing new to draw.
                handler.postDelayed(() -> {
                    synchronized (this) { if (showingApp && shown == wait && latest != null) shown = latest; }
                }, 1000);
                return;
            }
            log.accept("Cannot open " + app.name + ": " + error);
            synchronized (this) {
                notice = "Cannot open " + app.name;
                home();
            }
        });
    }

    private void openMirrored(App app, String pkg) {
        CarTouch service = CarTouch.running;
        if (!Cast.sharing || driving && service == null) {
            notice = Cast.sharing ? "Turn on touch on the phone first" : "";
            home();
            if (!Cast.sharing) onPhone.accept(app);
            return;
        }
        waiting(app.name);
        showingApp = mirroring = true;
        openPackage = pkg;
        CarTouch.front = pkg; // Until Android reports it, the app before it would count.
        if (service == null) {
            onPhone.accept(app);
            return;
        }
        service.landscape(true);
        try {
            CarTouch.open(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName.unflattenFromString(app.component)));
            log.accept("Opened " + app.name + " on the phone, shown in the car");
        } catch (RuntimeException e) {
            log.accept("Cannot open " + app.name + ": " + e);
            notice = "Cannot open " + app.name;
            home();
        }
    }

    /** Opens the second display once for each helper. */
    private String ready() {
        IBinder helper = ScreenProvider.helper;
        if (helper != null && helper == openedOn) return "";
        if (reader != null) reader.close();
        synchronized (this) { latest = null; }
        reader = ImageReader.newInstance(W - STRIP, H, PixelFormat.RGBA_8888, 3);
        reader.setOnImageAvailableListener(this::frame, handler);
        String error = ScreenProvider.open(reader.getSurface(), W - STRIP, H, DENSITY);
        openedOn = error.isEmpty() ? helper : null;
        return error;
    }

    private void frame(ImageReader from) {
        try (Image image = from.acquireLatestImage()) {
            if (image == null) return;
            Image.Plane plane = image.getPlanes()[0];
            IntBuffer pixels = plane.getBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            int width = W - STRIP, stride = plane.getRowStride() / 4;
            int[] row = new int[width], next = new int[W * H];
            int[] side;
            synchronized (this) { side = strip; }
            for (int y = 0; y < H; y++) {
                if (side != null) System.arraycopy(side, y * STRIP, next, y * W, STRIP);
                pixels.position(y * stride);
                pixels.get(row);
                for (int x = 0, to = y * W + STRIP; x < width; x++) {
                    int c = row[x];
                    next[to++] = (c & 0xff) << 16 | c & 0xff00 | c >> 16 & 0xff;
                }
            }
            synchronized (this) {
                latest = next;
                if (showingApp) shown = next;
            }
            // A screen that has gone still may have lost its app.
            checkEmpty(1500);
        } catch (IllegalStateException closed) {
            // The reader was replaced while this frame was on its way.
        }
    }

    /** The helper came or went. */
    synchronized void helperChanged() {
        if (ScreenProvider.helper == null ? !mirroring : mirroring || !showingApp) home();
    }

    synchronized void close() {
        if (mirroring) home();
        commands.execute(ScreenProvider::close);
        commands.shutdown();
        frames.quitSafely();
    }
}
