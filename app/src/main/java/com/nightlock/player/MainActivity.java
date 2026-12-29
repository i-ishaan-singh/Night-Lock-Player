package com.nightlock.player;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Insets;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

public class MainActivity extends Activity {
    private static final int PICK = 1;
    private static final String SOUNDS_OPEN = "soundsOpen";
    private static final long HINT_MS = 3000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Edition edition;
    private Store store;
    private AudioManager audio;
    private MoonView moon;
    private SeekBar volumeBar;
    private SpeakerView leftSpeaker, rightSpeaker;
    private StereoCheck check;
    private boolean checkedLeft;
    private long hintUntil;
    private Dialog sounds;
    private List<String> names = Collections.emptyList();

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            showState();
            handler.postDelayed(this, 500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        edition = new Edition(this);
        setContentView(edition.frame(getLayoutInflater().inflate(R.layout.main, null)));
        // The layout's root has no id: it is a different kind of view in each orientation, and
        // Android would crash restoring the state of one into the other.
        ((ViewGroup) findViewById(android.R.id.content)).getChildAt(0)
                .setOnApplyWindowInsetsListener(MainActivity::avoidSystemBars);
        store = new Store(this);
        audio = getSystemService(AudioManager.class);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        moon = findViewById(R.id.moon);
        moon.setOnClickListener(v -> toggle());
        findViewById(R.id.audio).setOnClickListener(v -> showSounds());
        findViewById(R.id.battery).setOnClickListener(v -> startActivity(new Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName()))));

        volumeBar = findViewById(R.id.volume);
        volumeBar.setMax(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        if (store.volume() < 0) store.setVolume(audio.getStreamVolume(AudioManager.STREAM_MUSIC));
        volumeBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar b, int value, boolean fromUser) {
                if (fromUser) setVolume(value);
            }

            @Override
            public void onStartTrackingTouch(SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar b) {
            }
        });
        check = new StereoCheck(this, () -> {
            hintUntil = SystemClock.elapsedRealtime() + HINT_MS;
            showState();
        });
        leftSpeaker = findViewById(R.id.speaker_left);
        rightSpeaker = findViewById(R.id.speaker_right);
        leftSpeaker.setOnClickListener(v -> check(true));
        rightSpeaker.setOnClickListener(v -> check(false));
        findViewById(R.id.quieter).setOnClickListener(v -> setVolume(store.volume() - 1));
        findViewById(R.id.louder).setOnClickListener(v -> setVolume(store.volume() + 1));
        showVolume();
        showTracks();
        if (state != null && state.getBoolean(SOUNDS_OPEN)) showSounds();
    }

    /** Keeps the content clear of the status bar, navigation bar and camera cutout. */
    private static WindowInsets avoidSystemBars(View v, WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            Insets i = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
        } else {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
        }
        return insets;
    }

    /** Without playback nothing has applied the locked volume yet, so other sounds could be loud. */
    void useLockedVolume() {
        if (!PlayerService.running) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, store.volume(), 0);
        }
    }

    private void check(boolean left) {
        useLockedVolume();
        checkedLeft = left;
        check.play(left);
        showState();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(SOUNDS_OPEN, sounds != null && sounds.isShowing());
    }

    @Override
    protected void onDestroy() {
        if (sounds != null) sounds.dismiss();
        edition.onDestroy();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean allowed = getSystemService(PowerManager.class)
                .isIgnoringBatteryOptimizations(getPackageName());
        findViewById(R.id.battery).setVisibility(allowed ? View.GONE : View.VISIBLE);
        handler.post(refresh);
        edition.onResume();
    }

    @Override
    protected void onPause() {
        edition.onPause();
        check.stop();
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void toggle() {
        check.stop();
        if (PlayerService.running) {
            send(PlayerService.ACTION_STOP);
        } else {
            edition.requestStart();
        }
    }

    /** stopAt: clock time in milliseconds to stop at, or 0 to play all night. */
    void startPlayback(long stopAt) {
        store.setStopAt(stopAt);
        startForegroundService(new Intent(this, PlayerService.class)
                .setAction(PlayerService.ACTION_START));
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 0);
        }
    }

    private void send(String action) {
        startService(new Intent(this, PlayerService.class).setAction(action));
    }

    private void showState() {
        boolean running = PlayerService.running;
        boolean playing = running && PlayerService.playing;
        boolean checking = check.isPlaying();
        // The check briefly pauses playback itself; the moon should not flicker for that.
        moon.setState(running, playing || (running && checking));
        leftSpeaker.setSounding(checking && checkedLeft);
        rightSpeaker.setSounding(checking && !checkedLeft);

        String status;
        if (checking) {
            status = getString(checkedLeft ? R.string.left_only : R.string.right_only);
        } else if (playing && store.stopAt() > 0) {
            status = getString(R.string.playing_until,
                    DateFormat.getTimeFormat(this).format(new Date(store.stopAt())));
        } else if (playing) {
            int min = (int) ((SystemClock.elapsedRealtime() - PlayerService.startedAt) / 60_000);
            status = min < 1 ? getString(R.string.playing_now)
                    : min < 60 ? getString(R.string.playing_min, min)
                    : getString(R.string.playing_hours, min / 60, min % 60);
        } else if (running || !PlayerService.STOPPED.equals(PlayerService.status)) {
            status = PlayerService.status;
        } else {
            status = getString(R.string.ready);
        }
        set(R.id.status, status);
        int current = playing ? Math.min(PlayerService.trackNumber, names.size()) : 1;
        set(R.id.audio_title, names.get(current - 1));
        if (names.size() > 1) {
            set(R.id.audio_hint, playing ? getString(R.string.track_of, current, names.size())
                    : getResources().getQuantityString(R.plurals.tracks, names.size(), names.size()));
        }
        set(R.id.taps, String.valueOf(PlayerService.blockedTaps));
        set(R.id.fixes, String.valueOf(PlayerService.volumeFixes));

        String earphones = getString(R.string.earphones_off);
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            if (PlayerService.isEarphone(d)) {
                earphones = getString(R.string.earphones_on, d.getProductName());
            }
        }
        boolean hint = checking || SystemClock.elapsedRealtime() < hintUntil;
        set(R.id.detail, hint ? getString(R.string.mono_hint) : earphones);
    }

    /** Skips unchanged text, so the twice-a-second refresh does not redo layout. */
    private void set(int id, String s) {
        TextView t = findViewById(id);
        if (!s.contentEquals(t.getText())) t.setText(s);
    }

    private void setVolume(int value) {
        store.setVolume(Math.max(0, Math.min(volumeBar.getMax(), value)));
        showVolume();
        if (PlayerService.running) send(PlayerService.ACTION_APPLY_VOLUME);
    }

    private void showVolume() {
        volumeBar.setProgress(store.volume());
        set(R.id.volume_text, getString(R.string.volume_value, store.volume(), volumeBar.getMax()));
    }

    private void pick() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) return;
        for (Uri u : uris) {
            try {
                // Keeps access to the file after the phone restarts.
                getContentResolver().takePersistableUriPermission(
                        u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // This file source only gives temporary access.
            }
        }
        store.setFiles(uris);
        soundChanged();
    }

    private void soundChanged() {
        showTracks();
        if (PlayerService.running) send(PlayerService.ACTION_START);
        else PlayerService.status = PlayerService.STOPPED; // Clears an error about the old choice.
        showState();
    }

    private void showTracks() {
        names = new ArrayList<>();
        for (Uri u : store.tracks()) names.add(name(u));
        Tone tone = Store.tone(store.tracks().get(0));
        set(R.id.audio_hint, tone != null ? tone.kind : getString(R.string.own_files));
    }

    /** The list of built-in sounds and the user's own files, shown as a sheet from the bottom, or from the side in
     * landscape. */
    private void showSounds() {
        Dialog sheet = new Dialog(this);
        sounds = sheet;
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        sheet.setContentView(R.layout.sounds);
        ViewGroup rows = sheet.findViewById(R.id.rows);
        Tone selected = Store.tone(store.tracks().get(0));

        List<Uri> files = store.files();
        if (!files.isEmpty()) {
            addRow(sheet, rows, getString(R.string.my_audio), getResources().getQuantityString(
                    R.plurals.tracks, files.size(), files.size()), name(files.get(0)),
                    selected == null, () -> {
                        store.setFiles(files);
                        soundChanged();
                    });
        }
        for (Tone t : Tone.values()) {
            addRow(sheet, rows, t.title, t.kind, t.note, t == selected, () -> {
                store.setTone(t);
                soundChanged();
            });
        }
        addRow(sheet, rows, getString(R.string.choose), getString(R.string.choose_note), "",
                false, this::pick);

        TextView footer = new TextView(this, null, 0, R.style.Label);
        footer.setText(R.string.sound_footer);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        footer.setPadding(pad, pad / 2, pad, 0);
        rows.addView(footer);

        Window w = sheet.getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.setWindowAnimations(android.R.style.Animation_InputMethod);
        if (getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            w.setGravity(Gravity.END);
            w.setLayout(Math.round(400 * getResources().getDisplayMetrics().density),
                    ViewGroup.LayoutParams.MATCH_PARENT);
        } else {
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.round(getResources().getDisplayMetrics().heightPixels * 0.8f));
        }
        sheet.show();
    }

    private void addRow(Dialog sheet, ViewGroup rows, String title, String kind, String note,
            boolean selected, Runnable onPick) {
        View row = getLayoutInflater().inflate(R.layout.sound_row, rows, false);
        TextView titleView = row.findViewById(R.id.row_title);
        titleView.setText(title);
        ((TextView) row.findViewById(R.id.row_kind)).setText(kind);
        TextView noteView = row.findViewById(R.id.row_note);
        noteView.setText(note);
        noteView.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
        row.setSelected(selected);
        if (selected) {
            titleView.setTextColor(getColor(R.color.amber));
            row.setBackgroundColor(getColor(R.color.selected));
        }
        row.setOnClickListener(v -> {
            sheet.dismiss();
            onPick.run();
        });
        rows.addView(row);
    }

    private String name(Uri u) {
        Tone tone = Store.tone(u);
        if (tone != null) return tone.title;
        try (Cursor c = getContentResolver().query(
                u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) {
                return c.getString(0).replaceFirst("\\.[A-Za-z0-9]{2,4}$", "")
                        .replace('_', ' ').trim();
            }
        } catch (RuntimeException ignored) {
            // File moved, deleted or no longer accessible.
        }
        return getString(R.string.unavailable);
    }
}
