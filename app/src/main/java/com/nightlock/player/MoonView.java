package com.nightlock.player;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;

/**
 * The start/stop button, drawn as a moon: a crescent when stopped, full while playing. Starting
 * takes a tap; stopping takes a hold, so a stray touch in bed does not end playback.
 */
public class MoonView extends View {
    private static final long HOLD_MS = 1200;
    private static final float CRESCENT = 0.12f;
    private static final float WAITING = 0.2f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path lit = new Path();
    private final ArgbEvaluator dim = new ArgbEvaluator();
    private final int amber, dimAmber, cream, shade;
    private float phase = CRESCENT;
    private float targetPhase = CRESCENT;
    private float hold;
    private boolean running;
    private ValueAnimator phaseAnimator, holdAnimator;

    public MoonView(Context c, AttributeSet attrs) {
        super(c, attrs);
        amber = c.getColor(R.color.amber);
        dimAmber = c.getColor(R.color.amber_dim);
        cream = c.getColor(R.color.text);
        shade = c.getColor(R.color.card);
        label.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setFocusable(true);
        setContentDescription(c.getString(R.string.start));
    }

    void setState(boolean running, boolean playing) {
        if (this.running != running) {
            this.running = running;
            cancelHold();
            setContentDescription(getContext().getString(running ? R.string.stop : R.string.start));
            invalidate();
        }
        float target = playing ? 1f : running ? WAITING : CRESCENT;
        if (target == targetPhase) return;
        targetPhase = target;
        if (!isLaidOut()) {
            phase = target; // Just opened or rotated: show the current state at once.
            return;
        }
        if (phaseAnimator != null) phaseAnimator.cancel();
        phaseAnimator = ValueAnimator.ofFloat(phase, target).setDuration(900);
        phaseAnimator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
        phaseAnimator.start();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        glow.setShader(new RadialGradient(w / 2f, h / 2f, Math.min(w, h) / 2f,
                new int[]{amber, amber, amber & 0x00FFFFFF},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float half = Math.min(cx, cy);
        float r = half * 0.74f;

        glow.setAlpha(Math.round(60 * phase));
        canvas.drawCircle(cx, cy, half, glow);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(shade);
        canvas.drawCircle(cx, cy, r, paint);

        // Lit part: the right edge of the disc, closed by an ellipse that sweeps right to left.
        float k = 1 - 2 * phase;
        float e = Math.abs(k) * r;
        lit.reset();
        lit.arcTo(cx - r, cy - r, cx + r, cy + r, -90, 180, true);
        lit.arcTo(cx - e, cy - r, cx + e, cy + r, 90, k > 0 ? -180 : 180, false);
        lit.close();
        // A full moon is a lot of light in a dark room, so it dims as it fills.
        paint.setColor((int) dim.evaluate(phase, amber, dimAmber));
        canvas.drawPath(lit, paint);

        if (hold > 0) {
            float ring = r * 1.12f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(r * 0.05f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(cream);
            canvas.drawArc(cx - ring, cy - ring, cx + ring, cy + ring,
                    -90, 360 * hold, false, paint);
        }

        label.setColor(phase > 0.6f ? 0xFF1A120A : cream);
        String text = getContext().getString(running ? R.string.hold_to_stop : R.string.start);
        label.setTextSize(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 18, getResources().getDisplayMetrics()));
        // Shrinks to fit when a banner or a small phone leaves little room for the moon.
        label.setTextSize(label.getTextSize() * Math.min(1, 1.6f * r / label.measureText(text)));
        canvas.drawText(text, cx, cy - (label.ascent() + label.descent()) / 2, label);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !onDisc(e)) return false;
        if (!running) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                startHold();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                cancelHold();
                return true;
            default:
                return true;
        }
    }

    /** Also called directly by TalkBack, which starts and stops with its usual double tap. */
    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private boolean onDisc(MotionEvent e) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        return Math.hypot(e.getX() - cx, e.getY() - cy) <= Math.min(cx, cy) * 0.85f;
    }

    private void startHold() {
        cancelHold();
        holdAnimator = ValueAnimator.ofFloat(0f, 1f).setDuration(HOLD_MS);
        holdAnimator.addUpdateListener(a -> {
            hold = (float) a.getAnimatedValue();
            invalidate();
        });
        holdAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator a) {
                hold = 0;
                invalidate();
                if (cancelled) return;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                performClick();
            }
        });
        holdAnimator.start();
    }

    private void cancelHold() {
        if (holdAnimator != null) holdAnimator.cancel();
        holdAnimator = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelHold();
        if (phaseAnimator != null) phaseAnimator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
    }
}
