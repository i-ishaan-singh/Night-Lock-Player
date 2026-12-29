package com.nightlock.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Saved settings shared by the screen and the playback service. */
final class Store {
    private static final String TONE = "tone";

    private final SharedPreferences prefs;

    Store(Context c) {
        prefs = c.getSharedPreferences("player", Context.MODE_PRIVATE);
    }

    /** What to play: either one built-in tone or the user's files. Never empty. */
    List<Uri> tracks() {
        List<Uri> tracks = read("tracks");
        return tracks.isEmpty() ? Collections.singletonList(uri(Tone.DEEP_SLEEP)) : tracks;
    }

    void setTone(Tone t) {
        files(); // Saves files chosen in an older version before they are replaced.
        write("tracks", Collections.singletonList(uri(t)));
    }

    /** The user's own files, remembered while a built-in tone is selected. */
    List<Uri> files() {
        List<Uri> files = read("files");
        if (files.isEmpty()) {
            files = read("tracks");
            if (files.isEmpty() || tone(files.get(0)) != null) return new ArrayList<>();
            write("files", files);
        }
        return files;
    }

    void setFiles(List<Uri> uris) {
        write("files", uris);
        write("tracks", uris);
    }

    /** The built-in tone a track refers to, or null for the user's own file. */
    static Tone tone(Uri u) {
        if (!TONE.equals(u.getScheme())) return null;
        for (Tone t : Tone.values()) {
            if (t.name().equals(u.getSchemeSpecificPart())) return t;
        }
        return Tone.DEEP_SLEEP;
    }

    private static Uri uri(Tone t) {
        return Uri.fromParts(TONE, t.name(), null);
    }

    private List<Uri> read(String key) {
        List<Uri> out = new ArrayList<>();
        for (String s : prefs.getString(key, "").split("\n")) {
            // Android can add spaces after a line break when it saves the settings file.
            String uri = s.trim();
            if (!uri.isEmpty()) out.add(Uri.parse(uri));
        }
        return out;
    }

    private void write(String key, List<Uri> uris) {
        prefs.edit().putString(key, TextUtils.join("\n", uris)).apply();
    }

    /** Locked media volume, or -1 if never chosen. */
    int volume() {
        return prefs.getInt("volume", -1);
    }

    void setVolume(int v) {
        prefs.edit().putInt("volume", v).apply();
    }

    /** Clock time in milliseconds when playback must end, or 0 to play all night. */
    long stopAt() {
        return prefs.getLong("stopAt", 0);
    }

    void setStopAt(long time) {
        prefs.edit().putLong("stopAt", time).apply();
    }

    /** True from Start until Stop, so playback can recover if Android kills the app. */
    boolean shouldPlay() {
        return prefs.getBoolean("shouldPlay", false);
    }

    void setShouldPlay(boolean b) {
        prefs.edit().putBoolean("shouldPlay", b).apply();
    }
}
