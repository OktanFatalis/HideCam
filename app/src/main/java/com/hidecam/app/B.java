package com.hidecam.app;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Pixel-style shutter: white ring; white (photo) / red (video) disc that morphs to a square while recording. */
final class B extends View implements ValueAnimator.AnimatorUpdateListener {
    final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    final float d;
    float morph;
    boolean video, rec;
    ValueAnimator a;

    B(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(4 * d);
        ring.setColor(0xFFFFFFFF);
        setClickable(true);
        setContentDescription("Затвор");
    }

    void set(boolean v, boolean r) {
        video = v;
        if (r != rec) {
            rec = r;
            if (a != null) a.cancel();
            a = ValueAnimator.ofFloat(morph, r ? 1f : 0f);
            a.setDuration(220);
            a.addUpdateListener(this);
            a.start();
        }
        invalidate();
    }

    @Override public void onAnimationUpdate(ValueAnimator v) { morph = (Float) v.getAnimatedValue(); invalidate(); }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        float r = Math.min(cx, cy) - 2 * d;
        c.drawCircle(cx, cy, r, ring);
        fill.setColor(video || rec ? 0xFFE8453C : 0xFFFFFFFF);
        float in = r - 7 * d;
        if (isPressed()) in *= 0.9f;
        float half = in + (in * 0.42f - in) * morph;
        float cr = half + (6 * d - half) * morph;
        c.drawRoundRect(cx - half, cy - half, cx + half, cy + half, cr, cr, fill);
    }
}
