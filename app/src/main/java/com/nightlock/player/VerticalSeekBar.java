package com.nightlock.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.widget.SeekBar;

/** A tall pill that fills from the bottom. Drag anywhere on it to set the level. */
public class VerticalSeekBar extends SeekBar {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path pill = new Path();
    private OnSeekBarChangeListener listener;

    public VerticalSeekBar(Context c, AttributeSet attrs) {
        super(c, attrs);
        setBackground(null);
    }

    @Override
    public void setOnSeekBarChangeListener(OnSeekBarChangeListener l) {
        super.setOnSeekBarChangeListener(l);
        listener = l;
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        float r = Math.min(w, h) / 2f;
        pill.reset();
        pill.addRoundRect(0, 0, w, h, r, r, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.save();
        canvas.clipPath(pill);
        canvas.drawColor(getContext().getColor(R.color.edge));
        paint.setColor(getContext().getColor(isPressed() ? R.color.amber : R.color.amber_dim));
        float top = getHeight() * (1 - (float) getProgress() / getMax());
        canvas.drawRect(0, top, getWidth(), getHeight(), paint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                setPressed(true);
                follow(e);
                return true;
            case MotionEvent.ACTION_MOVE:
                follow(e);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                setPressed(false);
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void follow(MotionEvent e) {
        float level = Math.max(0, Math.min(1, 1 - e.getY() / getHeight()));
        int value = Math.round(level * getMax());
        if (value != getProgress() && listener != null) listener.onProgressChanged(this, value, true);
        invalidate();
    }
}
