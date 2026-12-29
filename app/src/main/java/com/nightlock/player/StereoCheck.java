package com.nightlock.player;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;

/**
 * Plays a short chime in one ear with digital silence in the other. It borrows audio focus while
 * it plays, which pauses the night playback so nothing else reaches the silent ear.
 */
final class StereoCheck {
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable onEnd;
    private final AudioAttributes attributes = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();
    private final AudioFocusRequest focus =
            new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(change -> { })
                    .build();
    private AudioTrack track;

    StereoCheck(Context c, Runnable onEnd) {
        audio = c.getSystemService(AudioManager.class);
        this.onEnd = onEnd;
    }

    boolean isPlaying() {
        return track != null;
    }

    void play(boolean left) {
        releaseTrack();
        audio.requestAudioFocus(focus);
        int rate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
        short[] chime = Tone.chime(rate, left);
        track = new AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build())
                .setBufferSizeInBytes(chime.length * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build();
        track.write(chime, 0, chime.length);
        track.play();
        // The extra time lets the end of the chime get through Bluetooth.
        handler.postDelayed(this::stop, chime.length / 2 * 1000L / rate + 300);
    }

    void stop() {
        if (track == null) return;
        releaseTrack();
        audio.abandonAudioFocusRequest(focus);
        onEnd.run();
    }

    private void releaseTrack() {
        handler.removeCallbacksAndMessages(null);
        if (track != null) track.release();
        track = null;
    }
}
