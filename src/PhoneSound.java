package local.aygobridge;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.util.Log;
import android.view.KeyEvent;
import java.io.IOException;
import java.io.InputStream;

/** The phone's own sound, recorded by the AppScreen helper, or else by Cast. */
final class PhoneSound implements Sound.Source {
    private static final String TAG = "AygoBridge";
    private final AudioManager audio;

    PhoneSound(Context context) { audio = context.getSystemService(AudioManager.class); }

    @Override public InputStream open() throws IOException {
        if (ScreenProvider.helper == null) return Cast.sound();
        InputStream sound = ScreenProvider.sound();
        Thread volume = new Thread(this::fullVolume, "Car volume");
        volume.setDaemon(true);
        volume.start();
        return sound;
    }

    /**
     * Android keeps a media volume of its own for the recording. Full volume leaves the sound as it
     * is, so the car's knob sets the level. Never do this while the sound still goes to the speaker.
     */
    private void fullVolume() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            for (int i = 0; i < 20 && !recorded(); i++) Thread.sleep(100);
            if (!recorded()) {
                Log.w(TAG, "The phone's sound is not going to the car. Volume left alone");
                return;
            }
            int full = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, full, 0);
            Log.i(TAG, "Car volume " + audio.getStreamVolume(AudioManager.STREAM_MUSIC) + " of " + full);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.w(TAG, "Android refused to set the car volume", e);
        }
    }

    private boolean recorded() {
        AudioAttributes media = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build();
        for (AudioDeviceInfo device : audio.getAudioDevicesForAttributes(media))
            if (device.getType() == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) return true;
        return false;
    }

    @Override public void stopped() {
        if (!audio.isMusicActive()) return;
        for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
            audio.dispatchMediaKeyEvent(new KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PAUSE));
        try {
            Thread.sleep(300); // Let the player stop before the speaker comes back.
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
