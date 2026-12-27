package local.aygobridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;

/**
 * Passes touches from the car on to the phone's own screen. Android gives this right to an
 * accessibility service that the user turns on in Settings, so no computer or helper is needed.
 * It does not read what is on the screen: it only learns which app is in front, because the car
 * may show just the driving apps while it moves.
 */
public class CarTouch extends AccessibilityService {
    static volatile CarTouch running;
    /** The app in front on the phone. */
    static volatile String front = "";
    static volatile Runnable frontChanged = () -> {};

    private static final int HOLD_MS = 40;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private View turner;
    // One finger, sent as a chain of short strokes. Only the main thread uses these.
    private GestureDescription.StrokeDescription stroke;
    private float x, y, nextX, nextY;
    private boolean down, busy, pendingDown;

    @Override protected void onServiceConnected() { running = this; frontChanged.run(); }
    @Override public void onInterrupt() { }
    @Override public boolean onUnbind(Intent intent) { stop(); return false; }
    @Override public void onDestroy() { stop(); super.onDestroy(); }

    private void stop() {
        if (running == this) running = null;
        landscape(false);
        frontChanged.run();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null || e.getClassName() == null) return;
        // Dialogs, keyboards and the notification shade also report a window. Only a page counts.
        ComponentName page = new ComponentName(e.getPackageName().toString(), e.getClassName().toString());
        try {
            getPackageManager().getActivityInfo(page, 0);
        } catch (android.content.pm.PackageManager.NameNotFoundException notAPage) {
            return;
        }
        front = page.getPackageName();
        frontChanged.run();
    }

    static boolean open(Intent intent) {
        CarTouch service = running;
        if (service == null) return false;
        // Android lets an accessibility service open an app while another one is in front.
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        return true;
    }

    void back() { performGlobalAction(GLOBAL_ACTION_BACK); }

    /** Turns the phone's picture to fit the car, and keeps its screen on, while the car shows it. */
    void landscape(boolean on) {
        ui.post(() -> {
            WindowManager windows = getSystemService(WindowManager.class);
            if (!on) {
                if (turner != null) windows.removeView(turner);
                turner = null;
            } else if (turner == null) {
                WindowManager.LayoutParams p = new WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, PixelFormat.TRANSLUCENT);
                p.gravity = Gravity.TOP | Gravity.START;
                p.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE;
                turner = new View(this);
                windows.addView(turner, p);
            }
        });
    }

    /** The phone's screen as it is turned now. */
    Point size() {
        Point p = new Point();
        getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        return p;
    }

    /** One pointer event, in the phone's own pixels. */
    void touch(int action, float toX, float toY) {
        ui.post(() -> {
            nextX = Math.max(0, toX);
            nextY = Math.max(0, toY);
            if (action == MotionEvent.ACTION_DOWN) { down = true; pendingDown = true; }
            else if (action == MotionEvent.ACTION_UP) down = false;
            if (!busy) step();
        });
    }

    /** Sends the next piece. Android takes the finger off when a piece says that none follows. */
    private void step() {
        if (stroke == null && !pendingDown) return;
        Path path = new Path();
        if (stroke == null) {
            pendingDown = false;
            path.moveTo(nextX, nextY);
            stroke = new GestureDescription.StrokeDescription(path, 0, HOLD_MS, down);
        } else {
            path.moveTo(x, y);
            if (pendingDown) {
                // A new finger is already waiting. Lift this one first, where it is.
                send(stroke.continueStroke(path, 0, HOLD_MS, false));
                return;
            }
            if (x != nextX || y != nextY) path.lineTo(nextX, nextY);
            stroke = stroke.continueStroke(path, 0, HOLD_MS, down);
        }
        x = nextX;
        y = nextY;
        send(stroke);
    }

    private void send(GestureDescription.StrokeDescription piece) {
        stroke = piece;
        busy = true;
        boolean sent = dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(), new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { after(!piece.willContinue()); }
            @Override public void onCancelled(GestureDescription g) { down = false; after(true); }
        }, ui);
        if (!sent) after(true);
    }

    private void after(boolean lifted) {
        busy = false;
        if (lifted) stroke = null;
        if (stroke != null || pendingDown) step();
    }
}
