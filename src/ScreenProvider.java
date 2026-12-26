package local.aygobridge;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.view.Surface;

/** Where the AppScreen helper hands itself to the app, and the app's side of its commands. */
public class ScreenProvider extends ContentProvider {
    private static final int SHELL_UID = 2000;
    private static final Binder self = new Binder();
    static volatile IBinder helper;
    static volatile Runnable changed = () -> {};

    @Override public Bundle call(String method, String arg, Bundle extras) {
        // The provider is exported, but only the adb shell may hand over a helper.
        int uid = Binder.getCallingUid();
        if (uid != SHELL_UID && uid != android.os.Process.ROOT_UID) throw new SecurityException("Only the AygoBridge helper may call this");
        IBinder offered = extras == null ? null : extras.getBinder("helper");
        if (!"helper".equals(method) || offered == null) return null;
        try {
            offered.linkToDeath(() -> {
                if (helper == offered) helper = null;
                changed.run();
            }, 0);
        } catch (RemoteException gone) {
            return null;
        }
        helper = offered;
        changed.run();
        Bundle answer = new Bundle();
        answer.putBinder("app", self);
        return answer;
    }

    private interface Writer { void write(Parcel data); }

    /** Returns an empty string, or what went wrong. */
    private static String send(int code, boolean wait, Writer arguments) {
        IBinder target = helper;
        if (target == null) return "The app screen helper is not running";
        Parcel data = Parcel.obtain(), reply = wait ? Parcel.obtain() : null;
        try {
            arguments.write(data);
            target.transact(code, data, reply, wait ? 0 : IBinder.FLAG_ONEWAY);
            String error = wait ? reply.readString() : "";
            return error == null ? "" : error;
        } catch (RemoteException | RuntimeException e) {
            return e.toString();
        } finally {
            data.recycle();
            if (reply != null) reply.recycle();
        }
    }

    static String open(Surface surface, int width, int height, int density) {
        return send(AppScreen.OPEN, true, d -> {
            surface.writeToParcel(d, 0);
            d.writeInt(width);
            d.writeInt(height);
            d.writeInt(density);
        });
    }
    static String launch(String component) { return send(AppScreen.LAUNCH, true, d -> d.writeString(component)); }
    static void touch(int action, int x, int y) {
        send(AppScreen.TOUCH, false, d -> {
            d.writeInt(action);
            d.writeInt(x);
            d.writeInt(y);
        });
    }
    static void key(int code) { send(AppScreen.KEY, false, d -> d.writeInt(code)); }
    static boolean empty() { return "empty".equals(send(AppScreen.EMPTY, true, d -> {})); }
    static void close() { send(AppScreen.CLOSE, false, d -> {}); }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
