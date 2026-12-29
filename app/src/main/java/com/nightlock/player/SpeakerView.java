package com.nightlock.player;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;

/** A button drawn as a small loudspeaker. Its cone lights up and moves while its chime plays. */
public class SpeakerView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String label;
    private final int amber, body, edge, dark;
    private float beat;
    private ValueAnimator animator;

    public SpeakerView(Context c, AttributeSet attrs) {
        super(c, attrs);
        TypedArray a = c.obtainStyledAttributes(attrs, new int[]{android.R.attr.text});
        label = a.getString(0);
        a.recycle();
        amber = c.getColor(R.color.amber);
        body = c.getColor(R.color.card);
        edge = c.getColor(R.color.edge);
        dark = c.getColor(R.color.bg);
        letter.setTextAlign(Paint.Align.CENTER);
        letter.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setClickable(true);
        setFocusable(true);
    }

    void setSounding(boolean sounding) {
        if (sounding == (animator != null)) return;
        if (sounding) {
            animator = ValueAnimator.ofFloat(0f, 1f).setDuration(260);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.addUpdateListener(v -> {
                beat = (float) v.getAnimatedValue();
                invalidate();
            });
            animator.start();
        } else {
            animator.cancel();
            animator = null;
            beat = 0;
        }
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        boolean on = animator != null;
        boolean lit = on || isPressed() || isFocused();
        float w = getWidth(), h = getHeight();
        float line = w * 0.03f;
        float cx = w / 2;

        fill(body);
        canvas.drawRoundRect(line, line, w - line, h - line, w * 0.2f, w * 0.2f, paint);
        stroke(lit ? amber : edge, line);
        canvas.drawRoundRect(line, line, w - line, h - line, w * 0.2f, w * 0.2f, paint);

        // Tweeter.
        float tweeterY = h * 0.22f;
        canvas.drawCircle(cx, tweeterY, w * 0.13f, paint);
        fill(lit ? amber : edge);
        canvas.drawCircle(cx, tweeterY, w * 0.05f, paint);

        // Woofer, with the letter on its cone.
        float wooferY = h * 0.63f;
        stroke(lit ? amber : edge, line);
        canvas.drawCircle(cx, wooferY, w * 0.35f, paint);
        fill(on ? amber : dark);
        canvas.drawCircle(cx, wooferY, w * (0.25f + 0.05f * beat), paint);
        letter.setTextSize(w * 0.3f);
        letter.setColor(on ? dark : amber);
        canvas.drawText(label, cx, wooferY - (letter.ascent() + letter.descent()) / 2, letter);
    }

    private void fill(int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
    }

    @Override
    protected void onDetachedFromWindow() {
        setSounding(false);
        super.onDetachedFromWindow();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(Button.class.getName());
    }
}
