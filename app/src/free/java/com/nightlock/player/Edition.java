package com.nightlock.player;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.RequestConfiguration;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;
import com.google.android.ump.ConsentInformation;
import com.google.android.ump.ConsentRequestParameters;
import com.google.android.ump.UserMessagingPlatform;

/**
 * The free version: a banner beside the player, and an offer to watch one ad for a whole night.
 * Google Play only allows an ad this long when the user chooses it, so there is always a way to
 * play without it.
 */
final class Edition {
    private static final String TAG = "NightLockAds";
    // Google's test units. Clicking your own real ads gets an AdMob account banned.
    private static final String BANNER = BuildConfig.DEBUG
            ? "ca-app-pub-3940256099942544/6300978111" : BuildConfig.BANNER_ID;
    private static final String REWARDED = BuildConfig.DEBUG
            ? "ca-app-pub-3940256099942544/5224354917" : BuildConfig.REWARDED_ID;
    private static final long SHORT_MS = 45 * 60_000L;
    private static final long AD_WAIT_MS = 10_000;
    private static final long AD_LIFETIME_MS = 55 * 60_000L; // Google expires them after an hour.
    private static final int SIDE_BANNER_MIN_WIDTH_DP = 860;

    // Shared, because rotating the phone replaces the activity while an ad loads or plays.
    private static boolean initialized;
    private static boolean loading;
    private static RewardedAd rewarded;
    private static long rewardedAt;
    private static boolean startWhenBack;
    private static Edition current;

    private final MainActivity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Access access;
    private final boolean showsAds;
    private final Upgrade upgrade;
    private boolean resumed;
    private boolean destroyed;
    private boolean waitingForAd;
    private AdView banner;
    private FrameLayout bannerSlot;
    private AdSize bannerSize;
    private TextView upgradeLink;
    private Dialog offer;

    private final Runnable adTimeout = this::noAd;

    Edition(MainActivity activity) {
        this.activity = activity;
        access = new Access(activity);
        showsAds = !access.owned();
        current = this;
        upgrade = new Upgrade(activity, this::upgradeChanged);
        if (showsAds) askConsent();
    }

    // ---- Banner ----

    /** Puts the banner under the player, or to its left in landscape. */
    View frame(View content) {
        if (!showsAds) return content;
        Configuration c = activity.getResources().getConfiguration();
        boolean landscape = c.orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean side = landscape && c.screenWidthDp >= SIDE_BANNER_MIN_WIDTH_DP;
        boolean strip = landscape && !side; // A small phone on its side has no height to spare.
        bannerSize = side ? AdSize.MEDIUM_RECTANGLE
                : strip ? AdSize.BANNER
                : AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(
                        activity, c.screenWidthDp);

        upgradeLink = new TextView(activity, null, 0, R.style.Label);
        upgradeLink.setGravity(Gravity.CENTER);
        upgradeLink.setTextColor(activity.getColor(R.color.amber));
        upgradeLink.setBackgroundResource(R.drawable.link);
        upgradeLink.setMinHeight(dp(48));
        upgradeLink.setPadding(dp(24), 0, dp(24), 0);
        upgradeLink.setOnClickListener(v -> showOffer(false));
        showPrice(upgradeLink);

        // Sized before the ad arrives, so nothing jumps under the user's finger.
        bannerSlot = new FrameLayout(activity);
        LinearLayout ads = new LinearLayout(activity);
        ads.setOrientation(strip ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        ads.setGravity(Gravity.CENTER);
        ads.addView(upgradeLink);
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(
                bannerSize.getWidthInPixels(activity), bannerSize.getHeightInPixels(activity));
        if (strip) slot.setMarginStart(dp(16));
        else slot.topMargin = dp(8);
        ads.addView(bannerSlot, slot);

        LinearLayout frame = new LinearLayout(activity);
        frame.setBaselineAligned(false);
        int match = ViewGroup.LayoutParams.MATCH_PARENT;
        int wrap = ViewGroup.LayoutParams.WRAP_CONTENT;
        if (side) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(wrap, match);
            p.setMarginStart(dp(12));
            frame.addView(ads, p);
            frame.addView(content, new LinearLayout.LayoutParams(0, match, 1));
        } else {
            frame.setOrientation(LinearLayout.VERTICAL);
            frame.addView(content, new LinearLayout.LayoutParams(match, 0, 1));
            frame.addView(ads, new LinearLayout.LayoutParams(match, wrap));
        }
        loadBanner();
        return frame;
    }

    private void loadBanner() {
        if (!initialized || destroyed || bannerSlot == null || banner != null) return;
        banner = new AdView(activity);
        banner.setAdUnitId(BANNER);
        banner.setAdSize(bannerSize);
        bannerSlot.addView(banner);
        banner.loadAd(new AdRequest.Builder().build());
        if (!resumed) banner.pause();
    }

    // ---- Consent and setup ----

    private void askConsent() {
        ConsentInformation info = UserMessagingPlatform.getConsentInformation(activity);
        info.requestConsentInfoUpdate(activity, new ConsentRequestParameters.Builder().build(),
                () -> {
                    if (destroyed) return;
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity, error -> {
                        if (error != null) Log.w(TAG, "Consent form: " + error.getMessage());
                        initializeAds(info);
                    });
                },
                error -> {
                    Log.w(TAG, "Consent: " + error.getMessage());
                    initializeAds(info);
                });
        initializeAds(info); // Consent from an earlier session is enough to start.
    }

    private void initializeAds(ConsentInformation info) {
        if (!info.canRequestAds()) return;
        if (!initialized) {
            initialized = true;
            MobileAds.setRequestConfiguration(new RequestConfiguration.Builder()
                    .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_PG).build());
            Context app = activity.getApplicationContext();
            new Thread(() -> MobileAds.initialize(app)).start();
        }
        loadBanner();
        loadRewarded();
    }

    // ---- The ad for a whole night ----

    private void loadRewarded() {
        if (!initialized || loading || access.unlimited() || rewardedReady()) return;
        loading = true;
        RewardedAd.load(activity.getApplicationContext(), REWARDED,
                new AdRequest.Builder().build(), new RewardedAdLoadCallback() {
                    @Override
                    public void onAdLoaded(RewardedAd ad) {
                        loading = false;
                        rewarded = ad;
                        rewardedAt = SystemClock.elapsedRealtime();
                        if (current != null && current.waitingForAd) current.showRewarded();
                    }

                    @Override
                    public void onAdFailedToLoad(LoadAdError error) {
                        loading = false;
                        Log.w(TAG, "Rewarded ad: " + error.getMessage());
                        if (current != null && current.waitingForAd) current.noAd();
                    }
                });
    }

    private static boolean rewardedReady() {
        return rewarded != null && SystemClock.elapsedRealtime() - rewardedAt < AD_LIFETIME_MS;
    }

    void requestStart() {
        if (access.unlimited()) {
            activity.startPlayback(0);
        } else {
            loadRewarded();
            showOffer(true);
        }
    }

    private void watch() {
        if (waitingForAd) return;
        waitingForAd = true;
        if (rewardedReady()) {
            showRewarded();
            return;
        }
        ((TextView) offer.findViewById(R.id.offer_watch)).setText(R.string.offer_loading);
        handler.postDelayed(adTimeout, AD_WAIT_MS);
        loadRewarded();
    }

    private void showRewarded() {
        closeOffer();
        RewardedAd ad = rewarded;
        rewarded = null;
        Context app = activity.getApplicationContext();
        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override
            public void onAdFailedToShowFullScreenContent(AdError error) {
                Log.w(TAG, "Could not show ad: " + error.getMessage());
                if (current != null) current.noAd();
            }

            @Override
            public void onAdDismissedFullScreenContent() {
                if (current != null && current.resumed) current.startIfWaiting();
            }
        });
        activity.useLockedVolume(); // The ad should be no louder than the user's own sound.
        ad.show(activity, reward -> {
            new Access(app).unlockNight();
            startWhenBack = true;
            if (current != null && current.resumed) current.startIfWaiting();
        });
    }

    /** Runs once the ad has closed, so the two never play over each other. */
    private void startIfWaiting() {
        if (!startWhenBack) return;
        startWhenBack = false;
        activity.startPlayback(0);
    }

    /** Offline or no ad to show: that is not the user's fault, so they get the night anyway. */
    private void noAd() {
        closeOffer();
        access.unlockNight();
        Toast.makeText(activity, R.string.no_ad, Toast.LENGTH_LONG).show();
        startWhenBack = true;
        if (resumed) startIfWaiting();
    }

    // ---- Offer sheet and purchase ----

    /** starting: opened by tapping the moon, so it also offers ways to play. */
    private void showOffer(boolean starting) {
        closeOffer();
        Dialog d = new Dialog(activity);
        offer = d;
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(R.layout.offer);
        ((TextView) d.findViewById(R.id.offer_title)).setText(
                starting ? R.string.offer_title : R.string.upgrade_title);
        ((TextView) d.findViewById(R.id.offer_text)).setText(
                starting ? R.string.offer_text : R.string.upgrade_text);
        TextView watch = d.findViewById(R.id.offer_watch);
        TextView shorter = d.findViewById(R.id.offer_short);
        watch.setVisibility(starting ? View.VISIBLE : View.GONE);
        shorter.setVisibility(starting ? View.VISIBLE : View.GONE);
        watch.setOnClickListener(v -> watch());
        shorter.setOnClickListener(v -> {
            closeOffer();
            activity.startPlayback(System.currentTimeMillis() + SHORT_MS);
        });
        TextView buy = d.findViewById(R.id.offer_upgrade);
        showPrice(buy);
        buy.setOnClickListener(v -> upgrade.buy());

        boolean privacy = !starting && UserMessagingPlatform.getConsentInformation(activity)
                .getPrivacyOptionsRequirementStatus()
                == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED;
        View choices = d.findViewById(R.id.offer_privacy);
        choices.setVisibility(privacy ? View.VISIBLE : View.GONE);
        choices.setOnClickListener(v -> UserMessagingPlatform.showPrivacyOptionsForm(
                activity, error -> { }));

        d.setOnDismissListener(x -> stopWaiting());
        Window w = d.getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        Configuration c = activity.getResources().getConfiguration();
        w.setLayout(dp(Math.min(420, c.screenWidthDp - 32)), ViewGroup.LayoutParams.WRAP_CONTENT);
        d.show();
    }

    private void stopWaiting() {
        waitingForAd = false;
        handler.removeCallbacks(adTimeout);
    }

    private void closeOffer() {
        stopWaiting();
        if (offer != null) {
            offer.setOnDismissListener(null);
            offer.dismiss();
            offer = null;
        }
    }

    private void showPrice(TextView t) {
        String price = upgrade.price();
        t.setText(price == null ? activity.getString(R.string.upgrade)
                : activity.getString(R.string.upgrade_price, price));
    }

    private void upgradeChanged() {
        if (destroyed) return;
        if (access.owned() == showsAds) {
            if (access.owned()) new Store(activity).setStopAt(0);
            activity.recreate(); // Rebuilds the screen with or without the ads.
            return;
        }
        if (upgradeLink != null) showPrice(upgradeLink);
        if (offer != null) showPrice(offer.findViewById(R.id.offer_upgrade));
    }

    // ---- Lifecycle ----

    void onResume() {
        resumed = true;
        if (banner != null) banner.resume();
        upgrade.refresh();
        startIfWaiting();
    }

    void onPause() {
        resumed = false;
        if (banner != null) banner.pause();
    }

    void onDestroy() {
        destroyed = true;
        closeOffer();
        if (banner != null) banner.destroy();
        upgrade.close();
        if (current == this) current = null;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
