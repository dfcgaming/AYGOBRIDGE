package local.aygobridge;

import android.app.*;
import android.content.Intent;
import android.os.IBinder;

/** Keeps the link alive while you use other apps on the phone. */
public class LinkService extends Service {
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        getSystemService(NotificationManager.class)
            .createNotificationChannel(new NotificationChannel("link", "Car link", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, UsbCheck.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE);
        startForeground(24, new Notification.Builder(this, "link").setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("AygoBridge car link").setContentText("Tap to open").setContentIntent(open).setOngoing(true).build());
        return START_NOT_STICKY;
    }
}
