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
 * Clean snowfall overlay: flakes fall down with gentle sway and respawn at top.
 * No accumulation. Finger movement lightly scatters nearby flakes.
 */
final class SnowView extends View {

    private static final String TAG = "SnowfallHook";

    private static final int MAX_FLAKES = 120;
    private static final float TOUCH_RADIUS_DP = 42f;

    private final Paint flakePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random();

    private final float[] fx = new float[MAX_FLAKES];
    private final float[] fy = new float[MAX_FLAKES];
    private final float[] fvx = new float[MAX_FLAKES];
    private final float[] fvy = new float[MAX_FLAKES];
    private final float[] fr = new float[MAX_FLAKES];
    private final float[] fa = new float[MAX_FLAKES];
    private final float[] fphase = new float[MAX_FLAKES];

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
        fy[i] = randomY ? (random.nextFloat() * h) : (-dp(4 + random.nextFloat() * 40f));
        fvx[i] = (random.nextFloat() - 0.5f) * dp(6f);
        fvy[i] = dp(18f + random.nextFloat() * 30f);
        fr[i] = dp(1.0f + random.nextFloat() * 2.8f);
        fa[i] = 0.25f + random.nextFloat() * 0.55f;
        fphase[i] = random.nextFloat() * 10f;
    }

    void onResume() {
        running = true;
        scheduleFrame();
        GLog.i(TAG, "SnowView.onResume (clean snowfall)");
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
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (fx[i] > w) fx[i] = random.nextFloat() * Math.max(1, w);
            if (fy[i] > h + dp(30)) fy[i] = -random.nextFloat() * dp(40);
        }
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
        final float t = SystemClock.uptimeMillis() * 0.001f;

        for (int i = 0; i < MAX_FLAKES; i++) {
            float sway = (float) Math.sin((t * (0.7f + (fr[i] / dp(6f)) * 0.15f)) + fphase[i] + (fy[i] * 0.01f)) * dp(7f);
            float targetVx = sway;
            float targetVy = fvy[i];

            // ease vx back to gentle sway after touch scatter
            fvx[i] += (targetVx - fvx[i]) * Math.min(1f, dt * 1.8f);
            fx[i] += fvx[i] * dt;
            fy[i] += targetVy * dt;

            // wrap X softly
            if (fx[i] < -dp(12)) fx[i] = w + dp(12);
            if (fx[i] > w + dp(12)) fx[i] = -dp(12);

            // reached bottom: respawn at top with new random X/props
            if (fy[i] - fr[i] > h) {
                respawnAtTop(i, w);
            }
        }
    }

    private void respawnAtTop(int i, int w) {
        fx[i] = random.nextFloat() * Math.max(1, w);
        fy[i] = -dp(4f + random.nextFloat() * 40f);
        fvx[i] = (random.nextFloat() - 0.5f) * dp(6f);
        fvy[i] = dp(18f + random.nextFloat() * 30f);
        fr[i] = dp(1.0f + random.nextFloat() * 2.8f);
        fa[i] = 0.25f + random.nextFloat() * 0.55f;
        fphase[i] = random.nextFloat() * 10f;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            final int h = Math.max(1, heightPx);
            for (int i = 0; i < MAX_FLAKES; i++) {
                float alpha = fa[i];
                // soft fade near bottom edge
                float bottomFadeStart = h - dp(24f);
                if (fy[i] > bottomFadeStart) {
                    float t = (fy[i] - bottomFadeStart) / dp(24f);
                    if (t < 0f) t = 0f;
                    if (t > 1f) t = 1f;
                    alpha = alpha * (1f - t);
                }
                int a = (int) (alpha * 255f);
                if (a <= 2) continue;
                flakePaint.setAlpha(a);
                canvas.drawCircle(fx[i], fy[i], fr[i], flakePaint);
            }
        } catch (Throwable ignored) {
            // never crash launcher drawing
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
                int count = ev.getPointerCount();
                for (int p = 0; p < count; p++) {
                    float rawX = ev.getX(p) + getRawOffsetX(ev, p);
                    float rawY = ev.getY(p) + getRawOffsetY(ev, p);
                    scatterNear(rawX, rawY);
                }
            }
        } catch (Throwable ignored) {
        }
    }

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

    private void scatterNear(float rawX, float rawY) {
        getLocationOnScreen(loc);
        float x = rawX - loc[0];
        float y = rawY - loc[1];
        float radius = dp(TOUCH_RADIUS_DP);
        float r2 = radius * radius;
        for (int i = 0; i < MAX_FLAKES; i++) {
            float dx = fx[i] - x;
            float dy = fy[i] - y;
            float d2 = dx * dx + dy * dy;
            if (d2 > r2) continue;
            float d = (float) Math.sqrt(Math.max(0.0001f, d2));
            float push = (1f - (d / radius));
            float nx = dx / d;
            float ny = dy / d;
            // light scatter/blow aside, no blocking, no heavy work
            fvx[i] += nx * dp(55f) * push;
            fx[i] += nx * dp(2.5f) * push;
            fy[i] += ny * dp(1.2f) * push;
            // keep it gentle
            if (fvx[i] > dp(90f)) fvx[i] = dp(90f);
            if (fvx[i] < -dp(90f)) fvx[i] = -dp(90f);
        }
    }

    private float dp(float v) { return v * density; }
}
