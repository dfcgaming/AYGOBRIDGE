package local.aygobridge;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import java.io.*;
import java.nio.IntBuffer;

/**
 * The phone's own screen and sound for the car, after the user's yes in Android's sharing dialog.
 * It runs until the user stops it, also while the cable is out, because Android asks again for
 * each new start. Android itself ends it when the phone is locked.
 */
public class Cast extends Service {
    static final int WIDTH = Rfb.W - CarPanel.STRIP, HEIGHT = Rfb.H;
    /** The phone's picture, WIDTH x HEIGHT, or null. A changed picture is a new array. */
    static volatile int[] frame;
    static volatile boolean sharing;
    static volatile String event = "";
    static volatile Runnable changed = () -> {};
    private static volatile Cast running;

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread thread;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || "stop".equals(intent.getAction()) || sharing) {
            if (intent == null || !sharing || "stop".equals(intent.getAction())) stopSelf();
            return START_NOT_STICKY;
        }
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("stream", "Phone screen in the car", NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, Cast.class).setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
            startForeground(23, new Notification.Builder(this, "stream").setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("The car can show this phone").setContentText("Tap to stop").setContentIntent(stop).setOngoing(true).build(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, intent.getParcelableExtra("grant"));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, new Handler(Looper.getMainLooper()));
            thread = new HandlerThread("Phone picture");
            thread.start();
            reader = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 3);
            reader.setOnImageAvailableListener(this::picture, new Handler(thread.getLooper()));
            display = projection.createVirtualDisplay("AygoBridge", WIDTH, HEIGHT, 160, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, null);
            running = this;
            sharing = true;
            event = "The car can show this phone's screen";
            changed.run();
        } catch (RuntimeException e) {
            event = "Phone screen not available: " + e;
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void picture(ImageReader from) {
        try (Image image = from.acquireLatestImage()) {
            if (image == null) return;
            Image.Plane plane = image.getPlanes()[0];
            IntBuffer pixels = plane.getBuffer().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            int stride = plane.getRowStride() / 4;
            int[] row = new int[WIDTH], next = new int[WIDTH * HEIGHT];
            for (int y = 0, to = 0; y < HEIGHT; y++) {
                pixels.position(y * stride);
                pixels.get(row);
                for (int c : row) next[to++] = (c & 0xff) << 16 | c & 0xff00 | c >> 16 & 0xff;
            }
            if (!sharing) return;
            frame = next;
            changed.run();
        } catch (IllegalStateException closed) {
            // The reader closed while this picture was on its way.
        }
    }

    /**
     * What the phone plays, as Sound.Source describes it. Apps can refuse this, and then stay
     * silent here. The phone's speaker goes on, unlike with the helper.
     */
    static InputStream sound() throws IOException {
        Cast cast = running;
        if (cast == null) throw new IOException("share the phone's screen first, its sound comes along");
        if (cast.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            throw new IOException("AygoBridge has no permission to record sound");
        AudioRecord record;
        try {
            record = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(cast.projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(Sound.RATE).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .setBufferSizeInBytes(Sound.RATE * Sound.FRAME_BYTES / 5).build();
            record.startRecording();
        } catch (RuntimeException e) {
            throw new IOException("Android refused the sound: " + e.getMessage());
        }
        return new InputStream() {
            private boolean loud;
            @Override public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
            }
            @Override public int read(byte[] to, int at, int length) throws IOException {
                int n = record.read(to, at, length);
                if (n < 0) return -1;
                if (!loud) for (int i = at; i < at + n; i++) if (to[i] != 0) {
                    loud = true;
                    android.util.Log.i("AygoCheck", "Sound captured from the phone");
                    break;
                }
                return n;
            }
            @Override public void close() { record.release(); }
        };
    }

    @Override public void onDestroy() {
        if (running == this) running = null;
        if (sharing) event = "The car no longer shows this phone's screen";
        sharing = false;
        frame = null;
        if (display != null) display.release();
        if (reader != null) reader.close();
        if (projection != null) projection.stop();
        if (thread != null) thread.quitSafely();
        changed.run();
        super.onDestroy();
    }
}
