package com.gathin.tvhome;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

/**
 * Keeps a privileged local ADB shell alive.
 *
 * The shell supervises the button and Cast watchers.
 * Unlike a short-lived ADB shell command, this connection stays
 * open until the service stops or the ADB transport disconnects.
 */
public final class ButtonKeeperService extends Service {
    private static final String TAG = "ButtonKeeper";
    private static final String CHANNEL = "button_keeper";

    private static final String SUPERVISOR =
            "while true; do " +
            "sh /data/local/tmp/tv-buttons.sh start; " +
            "sh /data/local/tmp/cast-local-watch.sh start; " +
            "echo .; " +
            "sleep 15; " +
            "done";

    private volatile boolean running;
    private Thread worker;
    private LocalAdb adb;
    private final Object retryLock = new Object();
    private boolean retryNow;
    static final String ACTION_AUTHORIZE = "com.gathin.tvhome.AUTHORIZE_LOCAL_ADB";

    @Override
    public void onCreate() {
        super.onCreate();

        NotificationManager nm =
                getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Fernbedienungs-Tasten",
                NotificationManager.IMPORTANCE_LOW));

        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("CleanYourTV Fernbedienung")
                .setContentText("Tasten- und Cast-Wächter aktiv")
                .setOngoing(true)
                .build();

        startForeground(1211, notification);

        running = true;
        adb = new LocalAdb(getApplicationContext());

        worker = new Thread(() -> {
            int retrySeconds = 5;
            awaitRetry(10); // let adbd finish starting after boot
            while (running) {
                try {
                    Log.i(TAG, "Starting persistent local ADB supervisor");

                    adb.runShellPersistent(RemoteButtonSettings.initialConfigCommand(this) + SUPERVISOR);

                    Log.w(TAG, "Persistent ADB supervisor exited");
                } catch (LocalAdb.AuthorizationRequired e) {
                    Log.i(TAG, e.getMessage());
                    retrySeconds = 60;
                } catch (Exception e) {
                    Log.w(TAG, "ADB supervisor disconnected", e);
                    retrySeconds = Math.min(60, retrySeconds * 2);
                }

                if (!running) break;

                awaitRetry(retrySeconds);
            }
        }, "CleanYourTV-AdbSupervisor");

        worker.start();
    }

    private void awaitRetry(int seconds) {
        synchronized (retryLock) {
            if (!retryNow && running) {
                try { retryLock.wait(seconds * 1000L); }
                catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
            retryNow = false;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_AUTHORIZE.equals(intent.getAction())) {
            LocalAdb.requestAuthorization(this);
            synchronized (retryLock) {
                retryNow = true;
                retryLock.notifyAll();
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (adb != null) adb.close();
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
