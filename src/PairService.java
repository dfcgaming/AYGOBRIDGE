package local.aygobridge;

import android.app.*;
import android.content.*;
import android.os.*;
import android.provider.Settings;
import android.util.Log;

/**
 * Takes Android's pairing code in a notification. Android closes the code window as soon as you
 * leave the Settings app, so the code can't be typed in AygoBridge's own page.
 */
public class PairService extends Service {
    private static final int ID = 25;
    private static final String CHANNEL = "pair", CODE = "code", FOUND = "port";
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Thread worker;
    private volatile int port = -1;

    static void begin(Context c) {
        c.startForegroundService(new Intent(c, PairService.class));
        // Opens Developer options at the Wireless debugging row, where Settings supports that.
        Bundle row = new Bundle();
        row.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        c.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(":settings:fragment_args_key", "toggle_adb_wireless").putExtra(":settings:show_fragment_args", row));
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        getSystemService(NotificationManager.class)
            .createNotificationChannel(new NotificationChannel(CHANNEL, "Pairing code", NotificationManager.IMPORTANCE_HIGH));
        Bundle typed = intent == null ? null : RemoteInput.getResultsFromIntent(intent);
        if (typed != null) {
            startForeground(ID, note("Pairing with this phone", "One moment", false));
            String code = String.valueOf(typed.getCharSequence(CODE)).replaceAll("\\s", "");
            // The tapped notification knows its port, also when Android restarted this service.
            work(() -> pair(intent.getIntExtra(FOUND, port), code));
        } else {
            startForeground(ID, note("Waiting for the pairing code window", "Turn on Wireless debugging, open it and tap \"Pair device with pairing code\"", false));
            work(this::search);
        }
        return START_NOT_STICKY;
    }

    private interface Work { void run() throws Exception; }

    private void work(Work w) {
        if (worker != null) worker.interrupt();
        worker = new Thread(() -> {
            try {
                w.run();
            } catch (InterruptedException replaced) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                Log.w("AygoCheck", "Pairing", e);
                if (!Thread.currentThread().isInterrupted()) finish("Pairing did not work", e.getMessage() == null ? e.toString() : e.getMessage());
            }
        }, "Pairing");
        worker.start();
    }

    private void search() throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + 10 * 60000;
        while (SystemClock.elapsedRealtime() < end) {
            int found = WirelessDebug.findPort(this, WirelessDebug.PAIR, 20000);
            if (found < 0) continue;
            port = found;
            show(note("Type the pairing code here", "Keep the code window open. Pull this down and tap Enter code", true));
            return;
        }
        finish("No pairing code window seen", "Tap \"Set up without a computer\" in AygoBridge to try again");
    }

    private void pair(int port, String code) throws Exception {
        if (!code.matches("[0-9]{6}")) {
            this.port = port;
            show(note("The code has 6 digits", "Tap Enter code and try again", true));
            return;
        }
        try {
            SelfStart.pair(this, port, code);
        } catch (AdbPairing.WrongCode | java.net.ConnectException wrong) {
            Log.i("AygoCheck", "Pairing: " + wrong);
            show(note("Android did not accept that code", "Tap \"Pair device with pairing code\" again for a new one", false));
            search();
            return;
        }
        Log.i("AygoCheck", "Paired with this phone");
        show(note("Paired", "Preparing the car link", false));
        SelfStart.arm(this, line -> { Log.i("AygoCheck", line); show(note("Paired", line, false)); });
        finish("AygoBridge is ready", "You can go back to AygoBridge. No computer is needed");
    }

    private Notification note(String title, String text, boolean ask) {
        PendingIntent open = PendingIntent.getActivity(this, 3, new Intent(this, UsbCheck.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(open);
        if (ask) {
            // Android fills in the typed text, so this one must be mutable. It names its own target.
            int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent answer = PendingIntent.getForegroundService(this, 4, new Intent(this, PairService.class).putExtra(FOUND, port), PendingIntent.FLAG_UPDATE_CURRENT | mutable);
            b.addAction(new Notification.Action.Builder(null, "Enter code", answer)
                .addRemoteInput(new RemoteInput.Builder(CODE).setLabel("6-digit code").build()).build());
        }
        return b.build();
    }

    private void show(Notification n) { getSystemService(NotificationManager.class).notify(ID, n); }

    private void finish(String title, String text) {
        ui.post(() -> {
            show(note(title, text, false));
            stopForeground(STOP_FOREGROUND_DETACH);
            stopSelf();
        });
    }

    @Override public void onDestroy() {
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }
}
