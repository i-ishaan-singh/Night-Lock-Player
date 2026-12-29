package com.nightlock.player;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.PowerManager;
import android.util.Log;

/** Plays one built-in sound in an endless, gapless loop on its own thread. */
final class TonePlayer {
    private static final String TAG = "NightLock";
    private static final int BUFFER_SECONDS = 2;
    private static final int FADE_IN_SECONDS = 3;

    private final Tone tone;
    private final AudioAttributes attributes;
    private final int sampleRate;
    private final PowerManager.WakeLock wakeLock;
    private final Object lock = new Object();
    private AudioTrack track; // guarded by lock
    private boolean playing;  // guarded by lock
    private boolean released; // guarded by lock

    TonePlayer(Context c, Tone tone, AudioAttributes attributes) {
        this.tone = tone;
        this.attributes = attributes;
        sampleRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        wakeLock = c.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nightlock:tone");
        wakeLock.setReferenceCounted(false);
        new Thread(this::run, "tone").start();
    }

    boolean isPlaying() {
        synchronized (lock) {
            return playing;
        }
    }

    void start() {
        synchronized (lock) {
            if (released || playing) return;
            playing = true;
            wakeLock.acquire();
            if (track != null) track.play();
            lock.notifyAll();
        }
    }

    void pause() {
        synchronized (lock) {
            if (!playing) return;
            playing = false;
            if (track != null) track.pause();
            wakeLock.release();
        }
    }

    void release() {
        synchronized (lock) {
            released = true;
            playing = false;
            // Unblocks a write in progress; the thread then frees the track.
            if (track != null) track.pause();
            if (wakeLock.isHeld()) wakeLock.release();
            lock.notifyAll();
        }
    }

    private void run() {
        short[] loop = tone.render(sampleRate);
        short[] chunk = new short[sampleRate / 2]; // a quarter second of stereo
        long fadeSamples = 2L * FADE_IN_SECONDS * sampleRate;
        long faded = 0;
        int pos = 0;
        while (true) {
            AudioTrack t;
            synchronized (lock) {
                while (!playing && !released) waitQuietly(0);
                if (released) break;
                if (track == null) {
                    track = open();
                    if (track == null) {
                        waitQuietly(1000);
                        continue;
                    }
                    track.play();
                }
                t = track;
            }
            for (int i = 0; i < chunk.length; i++) {
                float gain = faded + i < fadeSamples ? (float) (faded + i) / fadeSamples : 1f;
                chunk[i] = (short) (loop[(pos + i) % loop.length] * gain);
            }
            int written = t.write(chunk, 0, chunk.length);
            if (written > 0) {
                pos = (pos + written) % loop.length;
                faded += written;
            } else if (written < 0) {
                // The output went away, for example when Bluetooth restarted. Open a new one.
                Log.w(TAG, "Audio output lost: " + written);
                synchronized (lock) {
                    track.release();
                    track = null;
                    if (!released) waitQuietly(500);
                }
            } else {
                synchronized (lock) {
                    if (!released) waitQuietly(50);
                }
            }
        }
        synchronized (lock) {
            if (track != null) track.release();
            track = null;
        }
    }

    private AudioTrack open() {
        try {
            return new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build())
                    .setBufferSizeInBytes(BUFFER_SECONDS * sampleRate * 4)
                    .build();
        } catch (RuntimeException e) {
            Log.w(TAG, "Cannot open audio output", e);
            return null;
        }
    }

    /** Call with the lock held. Zero waits until notified. */
    private void waitQuietly(long ms) {
        try {
            lock.wait(ms);
        } catch (InterruptedException ignored) {
            // Nothing interrupts this thread; the caller's loop checks the state again.
        }
    }
}
