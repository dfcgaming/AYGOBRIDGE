package local.aygobridge;

import android.content.AttributionSource;
import android.content.Context;
import android.media.*;
import android.os.*;
import java.io.*;

/**
 * Records everything the phone plays, for the car. Only the adb shell user may do this without
 * root, so it runs in the AppScreen helper. Android sends the sound here instead of to the phone's
 * speaker while it records. Other than with screen recording, apps such as Spotify cannot opt out.
 */
final class SoundTap {
    private static final int CHUNK = Sound.FRAMES * Sound.FRAME_BYTES;
    private static SoundTap current;

    private final AudioRecord record;
    private final ParcelFileDescriptor out;
    private volatile boolean stopped;
    private Thread worker;

    private SoundTap(AudioRecord record, ParcelFileDescriptor out) {
        this.record = record;
        this.out = out;
    }

    /** The recorder checks that the package name belongs to the shell user. */
    private static final class RecorderContext extends AppScreen.ShellContext {
        RecorderContext(Context base) { super(base); }
        @Override public AttributionSource getAttributionSource() {
            return new AttributionSource.Builder(android.os.Process.myUid()).setPackageName(getPackageName()).build();
        }
    }

    /** Returns the end to read from. Closing that end stops the recording. */
    static synchronized ParcelFileDescriptor start(Context context) throws IOException {
        if (current != null) current.stop();
        current = null;
        int mask = AudioFormat.CHANNEL_IN_STEREO, encoding = AudioFormat.ENCODING_PCM_16BIT;
        int least = AudioRecord.getMinBufferSize(Sound.RATE, mask, encoding);
        AudioRecord.Builder builder = new AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(Sound.RATE).setChannelMask(mask).setEncoding(encoding).build())
            .setBufferSizeInBytes(Math.max(least, CHUNK) * 4);
        if (Build.VERSION.SDK_INT >= 31) builder.setContext(new RecorderContext(context));
        AudioRecord record = builder.build();
        try {
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("Android refused to record the phone's sound");
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            SoundTap tap = new SoundTap(record, pipe[1]);
            tap.worker = new Thread(tap::copy, "Phone sound");
            tap.worker.start();
            current = tap;
            return pipe[0];
        } catch (IOException | RuntimeException e) {
            record.release();
            throw e;
        }
    }

    private void copy() {
        AppScreen.log("Recording the phone's sound for the car");
        byte[] buf = new byte[CHUNK];
        try (OutputStream to = new ParcelFileDescriptor.AutoCloseOutputStream(out)) {
            while (!stopped) {
                int n = record.read(buf, 0, buf.length);
                if (n < 0) throw new IOException("AudioRecord error " + n);
                to.write(buf, 0, n);
            }
        } catch (IOException e) {
            // The app closed its end, or Android ended the recording.
            AppScreen.log("Sound recording ended: " + e.getMessage());
        } finally {
            record.release();
        }
    }

    private void stop() {
        stopped = true;
        try {
            worker.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
