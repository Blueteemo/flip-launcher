package com.flipos.launcher.smoke.fixture;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.SystemClock;

/** Disposable no-audio session. Exercises Android session metadata and action callbacks,
 * not a real player or network source. Never included in production. */
public final class MediaFixtureService extends Service {
    private MediaSession session;
    private int track = 1;
    private boolean playing = true;
    private long position = 83000, updated;
    private Bitmap art;

    @Override public void onCreate() {
        super.onCreate();
        session = new MediaSession(this, "F21 smoke audio session");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        art = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(art);
        canvas.drawColor(0xff78442c);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xffe5b891);
        canvas.drawCircle(64, 64, 41, paint);
        paint.setColor(0xff2f262d);
        canvas.drawCircle(64, 64, 13, paint);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { position = currentPosition(); playing = true; publish(); }
            @Override public void onPause() { position = currentPosition(); playing = false; publish(); }
            @Override public void onSkipToNext() { track++; position = 0; metadata(); publish(); }
            @Override public void onSkipToPrevious() { track = Math.max(1, track-1); position = 0; metadata(); publish(); }
        });
        metadata();
        publish();
        session.setActive(true);
    }

    private void metadata() {
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Smoke Track " + track)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Fixture Artist")
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 213000)
                .build());
    }

    private long currentPosition() {
        return Math.min(213000, position + (playing && updated > 0 ? SystemClock.elapsedRealtime() - updated : 0));
    }

    private void publish() {
        updated = SystemClock.elapsedRealtime();
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                        PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_PREVIOUS |
                        PlaybackState.ACTION_SKIP_TO_NEXT)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        position, playing ? 1 : 0, updated)
                .build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("fixture-media", "Fixture media", NotificationManager.IMPORTANCE_LOW));
        startForeground(42, new Notification.Builder(this, "fixture-media")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Synthetic media session")
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()))
                .setOngoing(true).build());
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onDestroy() {
        session.setActive(false);
        session.release();
        stopForeground(true);
        super.onDestroy();
    }
}
