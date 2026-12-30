package com.flipos.launcher.smoke.fixture;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Synthetic test notices only; never part of the production APK. */
public final class FixtureReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        int id = intent.getIntExtra("id", 1);
        if (intent.getBooleanExtra("remove", false)) {
            manager.cancel(id);
            return;
        }
        final String channel = "smoke";
        manager.createNotificationChannel(new NotificationChannel(channel, "Smoke fixture", NotificationManager.IMPORTANCE_LOW));
        manager.notify(id, new Notification.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(intent.getStringExtra("title"))
            .setContentText(intent.getStringExtra("body"))
            .setOngoing(intent.getBooleanExtra("ongoing", false))
            .build());
    }
}
