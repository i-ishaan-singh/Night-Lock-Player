package com.nightlock.player;

import android.content.Context;
import android.content.SharedPreferences;

/** What this user may do: bought the ad-free version, or watched tonight's ad. */
final class Access {
    /** One ad covers the night, so restarting at 3 a.m. never shows a bright, loud ad. */
    private static final long NIGHT_MS = 12 * 3_600_000L;

    private final SharedPreferences prefs;

    Access(Context c) {
        prefs = c.getSharedPreferences("access", Context.MODE_PRIVATE);
    }

    boolean owned() {
        return prefs.getBoolean("owned", false);
    }

    void setOwned(boolean b) {
        prefs.edit().putBoolean("owned", b).apply();
    }

    boolean unlimited() {
        long left = prefs.getLong("nightUntil", 0) - System.currentTimeMillis();
        // The upper bound ignores a night "bought" by moving the clock.
        return owned() || (left > 0 && left <= NIGHT_MS);
    }

    void unlockNight() {
        prefs.edit().putLong("nightUntil", System.currentTimeMillis() + NIGHT_MS).apply();
    }
}
