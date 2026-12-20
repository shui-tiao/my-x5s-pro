package com.myx5spro.control;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** 轻量 M3 风格圆形加载指示器：仅在可见时运行，避免后台空转。 */
public class M3SpinnerView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private ValueAnimator animator;
    private float phase;

    public M3SpinnerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        float density = context.getResources().getDisplayMetrics().density;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(2.2f * density);
        TypedArray ta = context.obtainStyledAttributes(attrs, new int[]{R.attr.m3Primary});
        int color = ta.getColor(0, Color.WHITE);
        ta.recycle();
        paint.setColor(color);
    }

    private void updateAnimator() {
        boolean shouldRun = isAttachedToWindow() && getVisibility() == VISIBLE
                && getWindowVisibility() == VISIBLE;
        if (shouldRun) {
            if (animator == null) {
                animator = ValueAnimator.ofFloat(0f, 1f);
                animator.setDuration(1100L);
                animator.setRepeatCount(ValueAnimator.INFINITE);
                animator.setInterpolator(new LinearInterpolator());
                animator.addUpdateListener(a -> {
                    phase = (float) a.getAnimatedValue();
                    invalidate();
                });
                animator.start();
            }
        } else if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimator();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        updateAnimator();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateAnimator();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateAnimator();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float inset = paint.getStrokeWidth() / 2f;
        oval.set(inset, inset, w - inset, h - inset);
        // 弧长在 60°~270° 之间呼吸，同时整体匀速旋转
        float breathing = (float) (0.5d - 0.5d * Math.cos(phase * Math.PI * 2d));
        float sweep = 60f + 210f * breathing;
        canvas.save();
        canvas.rotate(phase * 360f, w / 2f, h / 2f);
        canvas.drawArc(oval, -90f, sweep, false, paint);
        canvas.restore();
    }
}
