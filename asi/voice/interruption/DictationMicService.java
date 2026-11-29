package local.gboard.asi;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

public final class DictationMicService extends Service {
    private static final String CHANNEL = "dictation_interruptions";
    private static final int NOTICE = 17283;
    static DictationMicService running;
    private int promotedSession;

    static boolean prepare(Context c, int session) {
        try {
            NotificationManager manager = c.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Voice typing", NotificationManager.IMPORTANCE_LOW));
            if (!allowed(c)) return false;
            c.startForegroundService(new Intent(c, DictationMicService.class).putExtra("session", session));
            return true;
        } catch (RuntimeException denied) { return false; }
    }

    static boolean allowed(Context c) {
        NotificationManager manager = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private Notification notice(int session, boolean away) {
        Intent stop = new Intent(this, DictationMicService.class)
                .setAction("stop").putExtra("session", session);
        PendingIntent button = PendingIntent.getService(this, session, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(away ? "Still listening" : "Voice typing")
                .setContentText(away ? "Return to your draft to continue." : "Dictation is active.")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
                .setOngoing(true).addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                        "Stop", button).build());
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return b.build();
    }

    void update(int id, boolean away) {
        getSystemService(NotificationManager.class).notify(NOTICE, notice(id, away));
    }

    void remove() {
        if (running == this) running = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        int id = intent == null ? 0 : intent.getIntExtra("session", 0);
        if (intent != null && "stop".equals(intent.getAction())) {
            FocusGrace.stop(id);
            if (FocusGrace.id() == 0) stopSelf(startId);
            return START_NOT_STICKY;
        }
        // Always promote a requested start, even if the user released the mic before delivery.
        int active = FocusGrace.id();
        try {
            startForeground(NOTICE, notice(active, FocusGrace.away()),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            promotedSession = active;
            running = this;
        } catch (RuntimeException e) {
            FocusGrace.serviceLost();
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (active == 0) remove();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        if (running == this) {
            running = null;
            if (promotedSession == FocusGrace.id()) FocusGrace.serviceLost();
        }
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }
}
