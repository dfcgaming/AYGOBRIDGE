package local.aygobridge;

import android.content.Context;
import android.media.AudioManager;
import android.view.KeyEvent;
import java.io.IOException;
import java.io.InputStream;

/** The phone's own sound, recorded by the AppScreen helper. */
final class PhoneSound implements Sound.Source {
    private final AudioManager audio;

    PhoneSound(Context context) { audio = context.getSystemService(AudioManager.class); }

    @Override public InputStream open() throws IOException { return ScreenProvider.sound(); }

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
