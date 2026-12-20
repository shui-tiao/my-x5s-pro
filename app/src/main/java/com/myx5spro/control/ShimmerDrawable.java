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

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * 骨架屏占位：圆角矩形底色 + 一条从左到右循环扫过的高光带（shimmer）。
 *
 * <p>作为 View 的前景（foreground）叠在清空文字的 TextView 上，
 * 数据读回后由调用方移除并播放渐显动效。设备未连接时只画静态占位底色，
 * 不启动扫光动画。
 *
 * <p>所有可见的 shimmer 共用一个 ValueAnimator：即使回前台后整页有十几个
 * 未读占位同时显示，也只产生一个动画回调，避免每帧驱动十几个动画造成掉帧。
 * 视图不可见时自动从共享动画中移除，避免后台耗电。
 */
public class ShimmerDrawable extends Drawable implements Animatable {

    /** 一次扫光周期（毫秒）。 */
    private static final long SWEEP_DURATION_MS = 1300L;

    private static final Set<ShimmerDrawable> ACTIVE =
            Collections.newSetFromMap(new WeakHashMap<ShimmerDrawable, Boolean>());
    private static ValueAnimator sharedAnimator;
    private static float sharedFraction;

    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radiusPx;
    private final int highlightColor;

    private LinearGradient shader;
    private final Matrix shaderMatrix = new Matrix();
    private boolean running;
    private boolean animated;

    public ShimmerDrawable(float radiusPx, int baseColor, int highlightColor) {
        this(radiusPx, baseColor, highlightColor, true);
    }

    public ShimmerDrawable(float radiusPx, int baseColor, int highlightColor, boolean animated) {
        this.radiusPx = radiusPx;
        this.highlightColor = highlightColor;
        this.animated = animated;
        basePaint.setColor(baseColor);
        basePaint.setStyle(Paint.Style.FILL);
        highlightPaint.setStyle(Paint.Style.FILL);
    }

    /** 切换是否播放扫光动画：未连接设备时只保留静态骨架底色。 */
    public void setAnimated(boolean animated) {
        if (this.animated == animated) {
            return;
        }
        this.animated = animated;
        if (animated) {
            if (running && isVisible()) {
                registerActive();
            }
        } else {
            unregisterActive();
        }
        invalidateSelf();
    }

    public boolean isAnimated() {
        return animated;
    }

    private static void ensureSharedAnimator() {
        if (sharedAnimator != null) {
            return;
        }
        sharedAnimator = ValueAnimator.ofFloat(0f, 1f);
        sharedAnimator.setDuration(SWEEP_DURATION_MS);
        sharedAnimator.setInterpolator(new LinearInterpolator());
        sharedAnimator.setRepeatCount(ValueAnimator.INFINITE);
        sharedAnimator.setRepeatMode(ValueAnimator.RESTART);
        sharedAnimator.addUpdateListener(a -> {
            sharedFraction = (float) a.getAnimatedValue();
            for (ShimmerDrawable d : new ArrayList<>(ACTIVE)) {
                d.invalidateSelf();
            }
        });
    }

    private void registerActive() {
        ACTIVE.add(this);
        ensureSharedAnimator();
        if (!sharedAnimator.isRunning()) {
            sharedAnimator.start();
        }
        invalidateSelf();
    }

    private void unregisterActive() {
        ACTIVE.remove(this);
        if (ACTIVE.isEmpty() && sharedAnimator != null && sharedAnimator.isRunning()) {
            sharedAnimator.cancel();
        }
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
        if (animated && shader != null) {
            // 高光带中心从 -width 扫到 +width，保证完整进出画面
            float translate = (sharedFraction * 2f - 1f) * b.width();
            shaderMatrix.setTranslate(b.left + translate, 0);
            shader.setLocalMatrix(shaderMatrix);
            canvas.drawRoundRect(b.left, b.top, b.right, b.bottom, r, r, highlightPaint);
        }
    }

    @Override
    public void start() {
        running = true;
        if (animated && isVisible()) {
            registerActive();
        }
    }

    @Override
    public void stop() {
        running = false;
        unregisterActive();
    }

    @Override
    public boolean isRunning() {
        return running && animated && isVisible() && ACTIVE.contains(this);
    }

    @Override
    public boolean setVisible(boolean visible, boolean restart) {
        boolean changed = super.setVisible(visible, restart);
        if (visible) {
            if (running && animated) {
                registerActive();
            }
        } else {
            unregisterActive();
        }
        return changed;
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
