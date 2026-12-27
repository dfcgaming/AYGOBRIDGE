package local.aygobridge;

import android.app.job.*;
import android.content.*;
import android.net.*;
import android.util.Log;

/** Prepares the helper's port once after each restart of the phone, as soon as there is Wi-Fi. */
public class StartJob extends JobService {
    private static final int ID = 7;
    private Thread worker;

    /** Runs after a restart, and after an update because that drops the planned job. */
    public static class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) plan(c);
        }
    }

    static void plan(Context c) {
        if (!SelfStart.paired(c)) return;
        c.getSystemService(JobScheduler.class).schedule(new JobInfo.Builder(ID, new ComponentName(c, StartJob.class))
            .setRequiredNetwork(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build())
            .setBackoffCriteria(30000, JobInfo.BACKOFF_POLICY_LINEAR).build());
    }

    @Override public boolean onStartJob(JobParameters job) {
        worker = new Thread(() -> {
            boolean again = false;
            try {
                SelfStart.arm(this, line -> Log.i("AygoCheck", line));
            } catch (AdbClient.NotPaired unknown) {
                Log.i("AygoCheck", unknown.getMessage());
            } catch (InterruptedException stopped) {
                return;
            } catch (Exception e) {
                Log.i("AygoCheck", "Not ready after the restart yet: " + e.getMessage());
                again = true;
            }
            jobFinished(job, again);
        }, "Self start");
        worker.start();
        return true;
    }

    @Override public boolean onStopJob(JobParameters job) {
        worker.interrupt();
        return true;
    }
}
