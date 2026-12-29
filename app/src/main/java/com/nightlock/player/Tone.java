package com.nightlock.player;

import java.util.Arrays;
import java.util.Random;

/**
 * The built-in sounds. Each is synthesised here rather than shipped as a recording, so there is
 * nothing to license. Every frequency must be a multiple of 1 / LOOP_SECONDS (0.05 Hz), which makes
 * each wave end exactly where it began and the loop seamless.
 *
 * The constant names are saved as the user's choice, so change the titles rather than the names.
 */
enum Tone {
    DEEP_SLEEP("Deep Sleep", "Binaural beat · 3 Hz",
            "The beat used in a small 2018 sleep study", 0.30, chord(250, 3)),
    DEEP_SLEEP_PULSE("Deep Sleep Pulse", "Isochronic · 2 Hz",
            "Slow, soft pulses. Works with one earbud", 0.35, pulse(136, 2)),
    REM_SLEEP("REM Sleep", "Binaural beat · 6 Hz",
            "In the theta range seen in dreaming sleep", 0.28, chord(200, 6)),
    LUCID_DREAMING("Lucid Dreaming", "Binaural beat · 6 Hz + 40 Hz",
            "Theta with a light gamma layer. Experimental", 0.28,
            with(chord(180, 6), new Layer(300, 40, 0, 0.25, 0.3, 0.5))),
    ASTRAL_PROJECTION("Astral Projection", "Binaural beat · 4 Hz",
            "Low, drifting tones traditionally used for this", 0.30, chord(144, 4)),
    FULL_HEALING("Rife Tones", "Steady tones · 727, 787, 880 Hz",
            "Three tones that slowly take turns", 0.45,
            new Layer(727, 0, 0, 0.5, 1, 0), new Layer(787, 0, 0, 0.45, 1, 1 / 3.0),
            new Layer(880, 0, 0, 0.4, 1, 2 / 3.0)),
    WEIGHT_LOSS("Evening Calm", "Binaural beat · 5 Hz",
            "Calm theta tones for winding down", 0.28, chord(220, 5)),
    DEEP_RELAXATION("Deep Relaxation", "Isochronic · 8 Hz",
            "Gentle flutter for winding down", 0.35, pulse(160, 8));

    static final int LOOP_SECONDS = 20;
    private static final double PEAK = 0.6;

    final String title, kind, note;
    private final double noise;
    private final Layer[] layers;

    Tone(String title, String kind, String note, double noise, Layer... layers) {
        this.title = title;
        this.kind = kind;
        this.note = note;
        this.noise = noise;
        this.layers = layers;
    }

    /** One sine wave: `beat` is added to the right ear only, `pulse` switches it on and off. */
    private static final class Layer {
        final double hz, beat, pulse, gain, swell, swellPhase;

        Layer(double hz, double beat, double pulse, double gain, double swell, double swellPhase) {
            this.hz = hz;
            this.beat = beat;
            this.pulse = pulse;
            this.gain = gain;
            this.swell = swell;
            this.swellPhase = swellPhase;
        }
    }

    /** A root, an octave below and a fifth above, swelling in turn, all with the same beat. */
    private static Layer[] chord(double hz, double beat) {
        return new Layer[]{
                new Layer(hz, beat, 0, 0.5, 0.2, 0),
                new Layer(hz / 2, beat, 0, 0.35, 0.5, 0.33),
                new Layer(hz * 1.5, beat, 0, 0.15, 0.8, 0.66)};
    }

    private static Layer[] with(Layer[] layers, Layer extra) {
        Layer[] all = Arrays.copyOf(layers, layers.length + 1);
        all[layers.length] = extra;
        return all;
    }

    private static Layer[] pulse(double hz, double rate) {
        return new Layer[]{
                new Layer(hz, 0, rate, 0.55, 0.15, 0),
                new Layer(hz * 1.5, 0, rate, 0.2, 0.6, 0.5),
                new Layer(hz / 2, 0, 0, 0.2, 0.4, 0.25)};
    }

    /** Renders one loop of interleaved left/right 16-bit samples. */
    short[] render(int sampleRate) {
        int n = sampleRate * LOOP_SECONDS;
        float[] left = new float[n];
        float[] right = new float[n];
        for (Layer l : layers) {
            double w = 2 * Math.PI / sampleRate;
            for (int i = 0; i < n; i++) {
                double swell = 1 - l.swell
                        * (0.5 - 0.5 * Math.cos(2 * Math.PI * ((double) i / n + l.swellPhase)));
                double a = l.gain * swell;
                if (l.pulse > 0) a *= 0.5 - 0.5 * Math.cos(w * l.pulse * i);
                double s = Math.sin(w * l.hz * i);
                left[i] += (float) (a * s);
                right[i] += (float) (a * (l.beat == 0 ? s : Math.sin(w * (l.hz + l.beat) * i)));
            }
        }
        float[] bed = brownNoise(n, sampleRate);
        double max = 0;
        for (int i = 0; i < n; i++) {
            left[i] += (float) (noise * bed[i]);
            right[i] += (float) (noise * bed[i]);
            max = Math.max(max, Math.max(Math.abs(left[i]), Math.abs(right[i])));
        }
        double scale = PEAK * Short.MAX_VALUE / max;
        short[] out = new short[2 * n];
        for (int i = 0; i < n; i++) {
            out[2 * i] = (short) Math.round(left[i] * scale);
            out[2 * i + 1] = (short) Math.round(right[i] * scale);
        }
        return out;
    }

    /** A two-note chime in one ear. The other ear's samples are all zero, so nothing can bleed. */
    static short[] chime(int sampleRate, boolean left) {
        double lead = 0.3; // Silence first, while the night playback pauses.
        double root = left ? 440 : 554.37;
        short[] out = new short[2 * (int) (1.7 * sampleRate)];
        for (int i = 0; i < out.length / 2; i++) {
            double t = (double) i / sampleRate - lead;
            double v = note(t, root) + note(t - 0.35, root * 1.5);
            out[2 * i + (left ? 0 : 1)] = (short) Math.round(0.3 * Short.MAX_VALUE * v);
        }
        return out;
    }

    private static double note(double t, double hz) {
        if (t < 0) return 0;
        return Math.min(1, t / 0.01) * Math.exp(-4.5 * t) * Math.sin(2 * Math.PI * hz * t);
    }

    /** A soft rumble whose end is crossfaded into its start, so it loops without a click. */
    private static float[] brownNoise(int n, int sampleRate) {
        int fade = 2 * sampleRate;
        float[] raw = new float[n + fade];
        Random random = new Random(7);
        double v = 0, max = 0;
        for (int i = 0; i < raw.length; i++) {
            v = 0.995 * v + random.nextGaussian();
            raw[i] = (float) v;
            max = Math.max(max, Math.abs(v));
        }
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            double s = raw[i];
            if (i < fade) {
                double t = Math.PI / 2 * i / fade;
                s = s * Math.sin(t) + raw[n + i] * Math.cos(t);
            }
            out[i] = (float) (s / max);
        }
        return out;
    }
}
