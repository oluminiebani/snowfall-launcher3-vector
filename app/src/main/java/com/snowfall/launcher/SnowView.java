package com.snowfall.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.Random;

/**
 * Simple snow overlay: flakes fall down and accumulate only at the bottom.
 * Touch/move across screen erases snow (bottom drift + nearby flakes) where finger passes.
 */
final class SnowView extends View {

    private static final String TAG = "SnowfallHook";

    private static final int MAX_FLAKES = 120;
    private static final float MAX_PILE_DP = 26f;
    private static final float BUCKET_PX = 8f;
    private static final float WIPE_RADIUS_DP = 34f;

    private final Paint flakePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pilePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();

    private final float[] fx = new float[MAX_FLAKES];
    private final float[] fy = new float[MAX_FLAKES];
    private final float[] fvx = new float[MAX_FLAKES];
    private final float[] fvy = new float[MAX_FLAKES];
    private final float[] fr = new float[MAX_FLAKES];
    private final float[] fa = new float[MAX_FLAKES];
    private final boolean[] factive = new boolean[MAX_FLAKES];

    private float[] pile = new float[1];
    private int pileCount = 1;

    private final Choreographer choreographer;
    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            tick(frameTimeNanos);
        }
    };

    private boolean running;
    private boolean frameScheduled;
    private long lastFrameNanos;
    private float density = 3f;
    private int widthPx;
    private int heightPx;

    private final int[] loc = new int[2];

    SnowView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        flakePaint.setColor(0xFFFFFFFF);
        flakePaint.setStyle(Paint.Style.FILL);
        pilePaint.setColor(0xF2FFFFFF);
        pilePaint.setStyle(Paint.Style.FILL);
        choreographer = Choreographer.getInstance();
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        initFlakes();
    }

    private void initFlakes() {
        for (int i = 0; i < MAX_FLAKES; i++) {
            spawnFlake(i, true);
        }
    }

    private void spawnFlake(int i, boolean randomY) {
        float w = Math.max(1, widthPx);
        float h = Math.max(1, heightPx);
        fx[i] = random.nextFloat() * w;
        fy[i] = randomY ? random.nextFloat() * h : -random.nextFloat() * h * 0.2f - dp(8);
        fvx[i] = (random.nextFloat() - 0.5f) * dp(10);
        fvy[i] = dp(20 + random.nextFloat() * 28);
        fr[i] = dp(1.2f + random.nextFloat() * 2.6f);
        fa[i] = 0.50f + random.nextFloat() * 0.50f;
        factive[i] = true;
    }

    void onResume() {
        running = true;
        scheduleFrame();
        GLog.i(TAG, "SnowView.onResume (simple mode)");
    }

    void onPause() {
        running = false;
        unscheduleFrame();
    }

    void onDestroy() {
        running = false;
        unscheduleFrame();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        widthPx = w;
        heightPx = h;
        ensurePile();
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (fx[i] > w) fx[i] = random.nextFloat() * Math.max(1, w);
            if (fy[i] > h + dp(40)) fy[i] = random.nextFloat() * Math.max(1, h);
        }
    }

    private void ensurePile() {
        int newCount = Math.max(1, (int) Math.ceil(Math.max(1, widthPx) / BUCKET_PX) + 2);
        if (pile == null || pile.length != newCount) {
            float[] np = new float[newCount];
            if (pile != null) {
                // resample old pile
                for (int i = 0; i < newCount; i++) {
                    float x = i * BUCKET_PX;
                    int oi = (int) (x / BUCKET_PX);
                    if (oi >= 0 && oi < pile.length) np[i] = pile[oi];
                }
            }
            pile = np;
        }
        pileCount = newCount;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running) scheduleFrame();
    }

    @Override
    protected void onDetachedFromWindow() {
        unscheduleFrame();
        super.onDetachedFromWindow();
    }

    private void scheduleFrame() {
        if (frameScheduled || !running) return;
        try {
            choreographer.postFrameCallback(frameCallback);
            frameScheduled = true;
        } catch (Throwable t) {
            frameScheduled = false;
        }
    }

    private void unscheduleFrame() {
        if (!frameScheduled) return;
        try { choreographer.removeFrameCallback(frameCallback); } catch (Throwable ignored) {}
        frameScheduled = false;
        lastFrameNanos = 0L;
    }

    private void tick(long frameTimeNanos) {
        frameScheduled = false;
        if (!running) return;
        if (lastFrameNanos == 0L) {
            lastFrameNanos = frameTimeNanos;
            scheduleFrame();
            invalidate();
            return;
        }
        float dt = (frameTimeNanos - lastFrameNanos) / 1_000_000_000f;
        lastFrameNanos = frameTimeNanos;
        if (dt <= 0f || dt > 0.05f) dt = 0.016f;

        stepFlakes(dt);
        scheduleFrame();
        postInvalidateOnAnimation();
    }

    private void stepFlakes(float dt) {
        final int w = Math.max(1, widthPx);
        final int h = Math.max(1, heightPx);
        final float maxPile = dp(MAX_PILE_DP);

        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) { spawnFlake(i, false); continue; }

            float sway = (float) Math.sin((fy[i] * 0.02f) + (i * 0.37f) + (SystemClock.uptimeMillis() * 0.0006f)) * dp(6);
            float targetVx = sway;
            float targetVy = dp(24) + fr[i] * 6f;

            fvx[i] += (targetVx - fvx[i]) * Math.min(1f, dt * 1.5f);
            fvy[i] += (targetVy - fvy[i]) * Math.min(1f, dt * 1.8f);
            fx[i] += fvx[i] * dt;
            fy[i] += fvy[i] * dt;

            if (fx[i] < -dp(10)) fx[i] = w + dp(10);
            if (fx[i] > w + dp(10)) fx[i] = -dp(10);

            int idx = pileIndex(fx[i]);
            float groundY = h - dp(2) - pileHeight(idx);
            if (fy[i] + fr[i] >= groundY) {
                addToPile(fx[i], fr[i] * 1.1f, maxPile);
                spawnFlake(i, false);
            } else if (fy[i] > h + dp(40)) {
                spawnFlake(i, false);
            }
        }
    }

    private int pileIndex(float x) {
        if (pile == null || pileCount <= 0) return 0;
        int i = (int) (x / BUCKET_PX);
        if (i < 0) i = 0;
        if (i >= pileCount) i = pileCount - 1;
        return i;
    }

    private float pileHeight(int idx) {
        if (pile == null || idx < 0 || idx >= pileCount) return 0f;
        return pile[idx];
    }

    private void addToPile(float x, float amount, float maxPile) {
        if (pile == null) ensurePile();
        int i = pileIndex(x);
        if (i < 0 || i >= pileCount) return;
        if (pile[i] < maxPile) {
            pile[i] = Math.min(maxPile, pile[i] + amount);
            if (i > 0) pile[i - 1] = Math.min(maxPile, pile[i - 1] + amount * 0.18f);
            if (i + 1 < pileCount) pile[i + 1] = Math.min(maxPile, pile[i + 1] + amount * 0.18f);
        } else {
            // spill to sides to keep drift neat
            if (i > 0 && pile[i - 1] < maxPile) pile[i - 1] = Math.min(maxPile, pile[i - 1] + amount * 0.35f);
            if (i + 1 < pileCount && pile[i + 1] < maxPile) pile[i + 1] = Math.min(maxPile, pile[i + 1] + amount * 0.35f);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            drawPile(canvas);
            for (int i = 0; i < MAX_FLAKES; i++) {
                if (!factive[i]) continue;
                flakePaint.setAlpha((int) (fa[i] * 255));
                canvas.drawCircle(fx[i], fy[i], fr[i], flakePaint);
            }
        } catch (Throwable ignored) {
            // never crash launcher drawing
        }
    }

    private void drawPile(Canvas canvas) {
        if (pile == null || widthPx <= 0 || heightPx <= 0) return;
        float bottom = heightPx + dp(2);
        for (int i = 0; i < pileCount; i++) {
            float h = pile[i];
            if (h < 0.5f) continue;
            float left = i * BUCKET_PX;
            float right = left + BUCKET_PX + 1f;
            float top = heightPx - dp(2) - h;
            canvas.drawRoundRect(left, top, right, bottom, BUCKET_PX * 0.5f, BUCKET_PX * 0.5f, pilePaint);
        }
    }

    /**
     * Called from hooked dispatchTouchEvent. Must be fast and never block launcher.
     */
    void onTouchEventExternal(MotionEvent ev) {
        if (ev == null) return;
        try {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN) {
                // erase along all pointers for robustness
                int count = ev.getPointerCount();
                for (int p = 0; p < count; p++) {
                    float rawX = ev.getX(p) + getRawOffsetX(ev, p);
                    float rawY = ev.getY(p) + getRawOffsetY(ev, p);
                    wipeAtRaw(rawX, rawY);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                // optional small clear at release point
                float rawX = ev.getX() + getRawOffsetX(ev, 0);
                float rawY = ev.getY() + getRawOffsetY(ev, 0);
                wipeAtRaw(rawX, rawY);
            }
        } catch (Throwable ignored) {}
    }

    // For MotionEvents coming from child views, getX/getRawX relation can vary.
    // Use raw coordinates when available; fall back to event coords.
    private float getRawOffsetX(MotionEvent ev, int pointerIndex) {
        try {
            if (ev.getPointerCount() == 1) return ev.getRawX() - ev.getX();
        } catch (Throwable ignored) {}
        return 0f;
    }

    private float getRawOffsetY(MotionEvent ev, int pointerIndex) {
        try {
            if (ev.getPointerCount() == 1) return ev.getRawY() - ev.getY();
        } catch (Throwable ignored) {}
        return 0f;
    }

    private void wipeAtRaw(float rawX, float rawY) {
        getLocationOnScreen(loc);
        float x = rawX - loc[0];
        float y = rawY - loc[1];
        wipeAt(x, y, dp(WIPE_RADIUS_DP));
    }

    private void wipeAt(float x, float y, float radius) {
        if (widthPx <= 0 || heightPx <= 0) return;
        // wipe bottom drift (important near dock/bottom)
        if (pile != null) {
            int center = pileIndex(x);
            int span = (int) Math.ceil(radius / BUCKET_PX) + 1;
            float bottomBase = heightPx - dp(2);
            for (int i = center - span; i <= center + span; i++) {
                if (i < 0 || i >= pileCount) continue;
                float h = pile[i];
                if (h <= 0f) continue;
                float bx = i * BUCKET_PX + BUCKET_PX * 0.5f;
                float topY = bottomBase - h;
                // distance to pile top segment / body
                float dx = Math.abs(bx - x);
                if (dx > radius) continue;
                float dy;
                if (y < topY) dy = topY - y;
                else if (y > bottomBase) dy = y - bottomBase;
                else dy = 0f;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist <= radius) {
                    float factor = dist / radius; // 0 center -> 1 edge
                    pile[i] = h * (factor * 0.55f);
                    if (pile[i] < dp(0.6f)) pile[i] = 0f;
                } else if (Math.abs(y - topY) <= radius) {
                    pile[i] = h * 0.25f;
                    if (pile[i] < dp(0.6f)) pile[i] = 0f;
                }
            }
        }

        // wipe falling flakes around finger
        float r2 = (radius * 1.05f) * (radius * 1.05f);
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) continue;
            float dx = fx[i] - x;
            float dy = fy[i] - y;
            if (dx * dx + dy * dy <= r2) {
                factive[i] = false;
                fy[i] = heightPx + dp(50);
            }
        }
    }

    private float dp(float v) { return v * density; }
}
