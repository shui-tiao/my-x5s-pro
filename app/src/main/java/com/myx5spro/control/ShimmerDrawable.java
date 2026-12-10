package com.myx5spro.control;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.view.animation.LinearInterpolator;

/**
 * 骨架屏占位：圆角矩形底色 + 一条从左到右循环扫过的高光带（shimmer）。
 *
 * <p>作为 View 的前景（foreground）叠在清空文字的 TextView 上，
 * 数据读回后由调用方移除并播放渐显动效。视图不可见时自动暂停动画，避免后台耗电。
 */
public class ShimmerDrawable extends Drawable implements Animatable {

    /** 一次扫光周期（毫秒）。 */
    private static final long SWEEP_DURATION_MS = 1300L;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radiusPx;
    private final int highlightColor;

    private LinearGradient shader;
    private final Matrix shaderMatrix = new Matrix();
    private float fraction;
    private boolean running;
    private ValueAnimator animator;

    public ShimmerDrawable(float radiusPx, int baseColor, int highlightColor) {
        this.radiusPx = radiusPx;
        this.highlightColor = highlightColor;
        basePaint.setColor(baseColor);
        basePaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        int w = bounds.width();
        if (w <= 0) {
            shader = null;
            return;
        }
        shader = new LinearGradient(0, 0, w, 0,
                new int[]{Color.TRANSPARENT, highlightColor, Color.TRANSPARENT},
                new float[]{0.2f, 0.5f, 0.8f}, Shader.TileMode.CLAMP);
        highlightPaint.setShader(shader);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) {
            return;
        }
        float r = Math.min(radiusPx, b.height() / 2f);
        canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, basePaint);
        if (shader != null) {
            // 高光带中心从 -width 扫到 +width，保证完整进出画面
            float translate = (fraction * 2f - 1f) * b.width();
            shaderMatrix.setTranslate(b.left + translate, 0);
            shader.setLocalMatrix(shaderMatrix);
            canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, highlightPaint);
        }
    }

    @Override
    public void start() {
        running = true;
        if (isVisible()) {
            ensureAnimator();
            if (!animator.isRunning()) {
                animator.start();
            }
        }
    }

    @Override
    public void stop() {
        running = false;
        if (animator != null) {
            animator.cancel();
        }
    }

    @Override
    public boolean isRunning() {
        return animator != null && animator.isRunning();
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible && running) {
            ensureAnimator();
            if (!animator.isRunning()) {
                animator.start();
            }
        } else if (!visible && animator != null) {
            animator.cancel();
        }
        return changed;
    }

    private void ensureAnimator() {
        if (animator != null) {
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(SWEEP_DURATION_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.addUpdateListener(a -> {
            fraction = (float) a.getAnimatedValue();
            invalidateSelf();
        });
    }

    @Override
    public void setAlpha(int alpha) {
        basePaint.setAlpha(alpha);
        highlightPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        basePaint.setColorFilter(colorFilter);
        highlightPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}