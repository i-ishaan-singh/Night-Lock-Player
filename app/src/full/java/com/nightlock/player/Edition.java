package com.nightlock.player;

import android.view.View;

/** The full version: no ads and no limits. The free version has its own copy of this class. */
final class Edition {
    private final MainActivity activity;

    Edition(MainActivity activity) {
        this.activity = activity;
    }

    View frame(View content) {
        return content;
    }

    void requestStart() {
        activity.startPlayback(0);
    }

    void onResume() {
    }

    void onPause() {
    }

    void onDestroy() {
    }
}
