package com.nightlock.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Date;
import java.util.List;

/**
 * Loops the chosen tracks with the screen off. It holds the active media session, so Android sends
 * earphone play/pause/next commands here, where they are counted and dropped. Volume changes from
 * anywhere except this app's slider are reverted.
 */
public class PlayerService extends Service {
    static final String ACTION_START = "start";
    static final String ACTION_STOP = "stop";
    static final String ACTION_APPLY_VOLUME = "volume";

    private static final String TAG = "NightLock";
    private static final String CHANNEL = "playback";
    // Not in the public SDK, but broadcast by every Android version.
    private static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final long VOLUME_DELAY_MS = 150;
    private static final long FOCUS_RETRY_MS = 15_000;
    private static final int MAX_FIXES_PER_WINDOW = 10;
    private static final long FIX_WINDOW_MS = 10_000;

    /** Read by MainActivity, which runs in the same process on the same thread. */
    static final String STOPPED = "Stopped";
    static String status = STOPPED;
    static boolean running;
    static boolean playing;
    static int trackNumber;
    static long startedAt;
    static int blockedTaps;
    static int volumeFixes;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Store store;
    private AudioManager audio;
    private MediaSession session;
    private AudioFocusRequest focusRequest;
    // One of these is used at a time: files play through player, built-in sounds through tone.
    private MediaPlayer player;
    private TonePlayer tone;
    private boolean prepared;
    private List<Uri> tracks;
    private int index;
    private int failures;
    private boolean hasFocus;
    private boolean waitingForEarphones;
    private long fixWindowStart;
    private int fixesInWindow;

    private final AudioAttributes attributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) {
                // Earphones disconnected: wait for them rather than playing from the speaker.
                waitingForEarphones = true;
                update();
            } else {
                scheduleVolumeCheck(VOLUME_DELAY_MS);
            }
        }
    };

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            if (!waitingForEarphones) return;
            for (AudioDeviceInfo d : added) {
                if (isEarphone(d)) {
                    waitingForEarphones = false;
                    // Give Android a moment to move audio to the reconnected earphones.
                    handler.postDelayed(PlayerService.this::update, 1000);
                    return;
                }
            }
        }
    };

    private final Runnable volumeCheck = this::enforceVolume;

    private final Runnable timeLimit = this::checkTimeLimit;

    private final Runnable focusRetry = new Runnable() {
        @Override
        public void run() {
            if (hasFocus) return;
            if (!audio.isMusicActive()) requestFocus();
            if (!hasFocus) handler.postDelayed(this, FOCUS_RETRY_MS);
            update();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        store = new Store(this);
        audio = getSystemService(AudioManager.class);
        blockedTaps = 0;
        volumeFixes = 0;

        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);

        session = new MediaSession(this, TAG);
        // Transport callbacks (onPause, onSkipToNext...) are deliberately not overridden: the
        // defaults do nothing.
        session.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent intent) {
                KeyEvent e = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e != null && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    blockedTaps++;
                    Log.i(TAG, "Blocked " + KeyEvent.keyCodeToString(e.getKeyCode()));
                }
                return true;
            }
        }, handler);

        focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(this::onFocusChange, handler)
                .build();

        IntentFilter f = new IntentFilter(VOLUME_CHANGED);
        f.addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        // Both are system broadcasts, so the receiver does not need to be exported.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(receiver, f);
        }
        audio.registerAudioDeviceCallback(devices, handler);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // A null intent means Android restarted the service after killing it.
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action) || (intent == null && !store.shouldPlay())) {
            stopPlayback(STOPPED);
            return START_NOT_STICKY;
        }
        if (ACTION_APPLY_VOLUME.equals(action)) {
            if (running) applyVolume();
            else stopSelf();
            return running ? START_STICKY : START_NOT_STICKY;
        }

        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, notification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(1, notification());
            }
        } catch (RuntimeException e) {
            // Android 12+ can refuse a background restart unless battery use is unrestricted.
            Log.e(TAG, "Could not start in foreground", e);
            stopPlayback("Android blocked the restart. Press Start again.");
            return START_NOT_STICKY;
        }

        if (checkTimeLimit()) return START_NOT_STICKY;
        tracks = store.tracks();
        if (!running) startedAt = SystemClock.elapsedRealtime();
        running = true;
        store.setShouldPlay(true);
        if (store.volume() < 0) {
            store.setVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        }
        index = 0;
        failures = 0;
        waitingForEarphones = false;
        session.setActive(true);
        requestFocus();
        if (!hasFocus) retryFocusLater();
        openTrack();
        return START_STICKY;
    }

    /** Stops playback once the free time is over. Returns true if it did. */
    private boolean checkTimeLimit() {
        handler.removeCallbacks(timeLimit);
        long stopAt = store.stopAt();
        if (stopAt == 0) return false;
        long left = stopAt - System.currentTimeMillis();
        if (left <= 0) {
            stopPlayback(getString(R.string.time_up));
            return true;
        }
        handler.postDelayed(timeLimit, left);
        return false;
    }

    private void openTrack() {
        releasePlayer();
        Tone builtIn = Store.tone(tracks.get(index));
        if (builtIn != null) {
            tone = new TonePlayer(this, builtIn, attributes);
            update();
            return;
        }
        MediaPlayer p = new MediaPlayer();
        player = p;
        p.setAudioAttributes(attributes);
        // Keeps the CPU running while playing with the screen off.
        p.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        p.setLooping(tracks.size() == 1);
        p.setOnPreparedListener(mp -> {
            prepared = true;
            failures = 0;
            update();
        });
        p.setOnCompletionListener(mp -> nextTrack());
        p.setOnErrorListener((mp, what, extra) -> {
            Log.e(TAG, "Player error " + what + "/" + extra);
            trackFailed();
            return true;
        });
        try {
            p.setDataSource(this, tracks.get(index));
            p.prepareAsync();
        } catch (Exception e) {
            Log.e(TAG, "Cannot open track", e);
            trackFailed();
        }
        update();
    }

    private void nextTrack() {
        index = (index + 1) % tracks.size();
        openTrack();
    }

    private void trackFailed() {
        releasePlayer();
        if (++failures > tracks.size()) {
            stopPlayback("Could not play the chosen audio. Choose it again.");
        } else {
            // Posted so that repeated failures do not nest calls.
            handler.postDelayed(this::nextTrack, 500);
        }
    }

    /** Plays or pauses to match the current state, then refreshes the status and session. */
    private void update() {
        if (!running) return;
        boolean play = hasFocus && !waitingForEarphones;
        playing = play;
        trackNumber = index + 1;
        if (tone != null) {
            if (play && !tone.isPlaying()) {
                applyVolume();
                tone.start();
            } else if (!play) {
                tone.pause();
            }
        }
        if (player != null && prepared) {
            if (play && !player.isPlaying()) {
                applyVolume();
                player.start();
            } else if (!play && player.isPlaying()) {
                player.pause();
            }
        }
        String next = waitingForEarphones ? "Waiting for earphones to reconnect"
                : !hasFocus ? "Paused by a call or another app"
                : store.stopAt() > 0 ? getString(R.string.playing_until, DateFormat.getTimeFormat(this)
                        .format(new Date(store.stopAt())))
                : tracks.size() == 1 ? "Playing all night"
                : "Playing track " + trackNumber + " of " + tracks.size();
        if (!next.equals(status)) {
            status = next;
            getSystemService(NotificationManager.class).notify(1, notification());
        }
        // Always reported as playing, with no actions: this keeps earphone commands coming here
        // instead of going to another music app.
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                .build());
    }

    private void scheduleVolumeCheck(long delay) {
        handler.removeCallbacks(volumeCheck);
        handler.postDelayed(volumeCheck, delay);
    }

    /** Undoes a volume change that did not come from this app. */
    private void enforceVolume() {
        int want = store.volume();
        if (!running || waitingForEarphones || want < 0
                || audio.getStreamVolume(AudioManager.STREAM_MUSIC) == want) return;

        // Some earphones round the volume and report it back, which could loop forever.
        long now = SystemClock.elapsedRealtime();
        if (now - fixWindowStart > FIX_WINDOW_MS) {
            fixWindowStart = now;
            fixesInWindow = 0;
        }
        if (fixesInWindow >= MAX_FIXES_PER_WINDOW) {
            scheduleVolumeCheck(FIX_WINDOW_MS);
            return;
        }
        fixesInWindow++;
        volumeFixes++;
        applyVolume();
    }

    private void applyVolume() {
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, store.volume(), 0);
        } catch (SecurityException e) {
            Log.w(TAG, "Volume change refused", e);
        }
    }

    private void requestFocus() {
        hasFocus = audio.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void retryFocusLater() {
        handler.removeCallbacks(focusRetry);
        handler.postDelayed(focusRetry, FOCUS_RETRY_MS);
    }

    private void onFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            hasFocus = true;
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            hasFocus = false; // Android returns focus when the call or prompt ends.
        } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
            hasFocus = false; // Never returned, so ask again once the other app is quiet.
            retryFocusLater();
        }
        update();
    }

    static boolean isEarphone(AudioDeviceInfo d) {
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
                return true;
            default:
                return false;
        }
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, PlayerService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_moon)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(running ? status : "Starting")
                .setContentIntent(open)
                .setColor(getColor(R.color.amber))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_moon), "Stop", stop).build())
                .build();
    }

    private void releasePlayer() {
        prepared = false;
        if (tone != null) {
            tone.release();
            tone = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void stopPlayback(String why) {
        running = false;
        status = why;
        store.setShouldPlay(false);
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        audio.abandonAudioFocusRequest(focusRequest);
        hasFocus = false;
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        // Not stopPlayback(): shouldPlay must survive if Android is the one ending the service.
        if (running) status = "Stopped by Android";
        running = false;
        handler.removeCallbacksAndMessages(null);
        releasePlayer();
        unregisterReceiver(receiver);
        audio.unregisterAudioDeviceCallback(devices);
        audio.abandonAudioFocusRequest(focusRequest);
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
