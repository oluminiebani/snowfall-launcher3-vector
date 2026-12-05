package com.snowfall.launcher;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.Display;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.Random;

final class SnowView extends View implements SensorEventListener {

    private static final String TAG = "SnowfallHook";

    private static final int MODE_NORMAL = 0;
    private static final int MODE_BLOW = 1; // after 1st shake: tilt-driven pour

    private static final int MAX_FLAKES = 140;
    private static final float BASE_FALL_SPEED_DP = 28f;
    private static final float BLOW_SPEED_DP = 260f;
    private static final float MAX_DRIFT_DP = 14f;
    private static final float BG_MAX_DRIFT_DP = 6f;
    private static final float WIPE_RADIUS_DP = 30f;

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

    private final ArrayList<SurfacePile> surfaces = new ArrayList<>();
    private SurfacePile dockPile;
    private SurfacePile backgroundPile;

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
    private int mode = MODE_NORMAL;

    private SensorManager sensorManager;
    private Sensor gravitySensor;
    private Sensor accelSensor;
    private Display display;
    private float tiltX;
    private float tiltY = 1f;
    private long lastTiltLog;

    private float density = 3f;
    private int widthPx;
    private int heightPx;

    private final int[] loc = new int[2];
    private final Rect tmpRect = new Rect();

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
        initSensors(context);
        initFlakes();
    }

    private void initSensors(Context context) {
        try {
            sensorManager = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
            if (sensorManager != null) {
                gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
                accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
            if (context instanceof Activity) {
                display = ((Activity) context).getWindowManager().getDefaultDisplay();
            }
        } catch (Throwable t) {
            GLog.e(TAG, "initSensors failed", t);
        }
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
        fvy[i] = dp(18 + random.nextFloat() * 26);
        fr[i] = dp(1.2f + random.nextFloat() * 2.4f);
        fa[i] = 0.45f + random.nextFloat() * 0.55f;
        factive[i] = true;
    }

    void onResume() {
        running = true;
        registerSensors();
        scheduleFrame();
        GLog.i(TAG, "SnowView.onResume mode=" + mode);
    }

    void onPause() {
        running = false;
        unscheduleFrame();
        unregisterSensors();
        GLog.i(TAG, "SnowView.onPause");
    }

    void onDestroy() {
        running = false;
        unscheduleFrame();
        unregisterSensors();
        surfaces.clear();
        dockPile = null;
        backgroundPile = null;
    }

    private void registerSensors() {
        if (sensorManager == null) return;
        try {
            Sensor s = gravitySensor != null ? gravitySensor : accelSensor;
            if (s != null) {
                sensorManager.registerListener(this, s, SensorManager.SENSOR_DELAY_GAME);
            }
        } catch (Throwable t) {
            GLog.e(TAG, "registerSensors failed", t);
        }
    }

    private void unregisterSensors() {
        if (sensorManager == null) return;
        try {
            sensorManager.unregisterListener(this);
        } catch (Throwable ignored) {}
    }

    void onShakeToggle() {
        if (mode == MODE_NORMAL) {
            mode = MODE_BLOW;
            loosenAccumulatedSnow();
            boostFlakesForBlow();
            GLog.i(TAG, "SnowView mode -> BLOW (tilt pour)");
        } else {
            // 2nd shake: do NOT return up; just fall down to dock and continue normal snowfall.
            mode = MODE_NORMAL;
            dropEverythingDown();
            GLog.i(TAG, "SnowView mode -> NORMAL (fall down to dock)");
        }
    }

    private void loosenAccumulatedSnow() {
        // Convert settled piles into loose falling flakes/particles so they pour with tilt.
        for (int i = 0; i < surfaces.size(); i++) {
            releasePileToFlakes(surfaces.get(i), 40);
        }
        if (dockPile != null) releasePileToFlakes(dockPile, 35);
        if (backgroundPile != null) releasePileToFlakes(backgroundPile, 25);
    }

    private void releasePileToFlakes(SurfacePile pile, int maxParticles) {
        if (pile == null || pile.heights == null) return;
        int emitted = 0;
        for (int i = 0; i < pile.heights.length && emitted < maxParticles; i++) {
            float h = pile.heights[i];
            if (h < dp(1.5f)) continue;
            int spawn = Math.min(2, 1 + (int) (h / dp(6f)));
            for (int s = 0; s < spawn && emitted < maxParticles; s++) {
                int idx = findReusableFlake();
                if (idx < 0) { pile.heights[i] = 0; break; }
                fx[idx] = pile.left + i * pile.bucketPx + random.nextFloat() * pile.bucketPx;
                fy[idx] = pile.topY() - h - random.nextFloat() * dp(4);
                fvx[idx] = (random.nextFloat() - 0.5f) * dp(30);
                fvy[idx] = dp(10 + random.nextFloat() * 30);
                fr[idx] = dp(1.4f + random.nextFloat() * 2.0f);
                fa[idx] = 0.65f + random.nextFloat() * 0.35f;
                factive[idx] = true;
                emitted++;
            }
            pile.heights[i] = 0;
        }
        // clear any residue
        for (int i = 0; i < pile.heights.length; i++) pile.heights[i] = 0;
    }

    private int findReusableFlake() {
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i] || fy[i] > heightPx + dp(40) || fy[i] < -dp(200) || fx[i] < -dp(200) || fx[i] > widthPx + dp(200)) {
                return i;
            }
        }
        return random.nextInt(MAX_FLAKES);
    }

    private void boostFlakesForBlow() {
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) continue;
            fvx[i] += (random.nextFloat() - 0.5f) * dp(20);
            fvy[i] = Math.max(fvy[i], dp(18));
        }
    }

    private void dropEverythingDown() {
        // Release settled snow so it falls down (not up), then normal snow resumes.
        for (int i = 0; i < surfaces.size(); i++) {
            releasePileToFlakesAsFalling(surfaces.get(i));
        }
        if (backgroundPile != null) releasePileToFlakesAsFalling(backgroundPile);
        // keep dock pile target as ground; dock itself can remain but we also let loose flakes fall there.
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) continue;
            fvx[i] = (random.nextFloat() - 0.5f) * dp(20);
            fvy[i] = dp(40 + random.nextFloat() * 50);
        }
    }

    private void releasePileToFlakesAsFalling(SurfacePile pile) {
        if (pile == null || pile.heights == null) return;
        for (int i = 0; i < pile.heights.length; i++) {
            float h = pile.heights[i];
            if (h < dp(1.5f)) { pile.heights[i] = 0; continue; }
            int idx = findReusableFlake();
            if (idx >= 0) {
                fx[idx] = pile.left + i * pile.bucketPx + random.nextFloat() * pile.bucketPx;
                fy[idx] = pile.topY() - h - random.nextFloat() * dp(2);
                fvx[idx] = (random.nextFloat() - 0.5f) * dp(15);
                fvy[idx] = dp(30 + random.nextFloat() * 40);
                fr[idx] = dp(1.3f + random.nextFloat() * 2.2f);
                fa[idx] = 0.7f;
                factive[idx] = true;
            }
            pile.heights[i] = 0;
        }
    }

    void refreshSurfacesForActivePage(Activity activity) {
        try {
            post(new Runnable() {
                @Override
                public void run() {
                    try {
                        rebuildSurfaces(activity);
                    } catch (Throwable t) {
                        GLog.e(TAG, "rebuildSurfaces failed", t);
                    }
                }
            });
        } catch (Throwable t) {
            GLog.e(TAG, "refreshSurfacesForActivePage failed", t);
        }
    }

    private void rebuildSurfaces(Activity activity) {
        View root = activity.getWindow() != null ? activity.getWindow().getDecorView() : null;
        if (!(root instanceof ViewGroup)) return;
        widthPx = getWidth() > 0 ? getWidth() : root.getWidth();
        heightPx = getHeight() > 0 ? getHeight() : root.getHeight();
        if (widthPx <= 0 || heightPx <= 0) return;

        ArrayList<SurfacePile> newSurfaces = new ArrayList<>();
        // Dock
        View dock = findFirstByClass(root, new String[]{"com.android.launcher3.Hotseat"});
        SurfacePile newDock = null;
        if (dock != null && dock.isAttachedToWindow() && dock.getWidth() > 0) {
            Rect r = getViewRectInThisView(dock);
            if (r.width() > 0 && r.height() > 0) {
                newDock = reuseOrCreate(dockPile, r.left, r.top, r.right, dp(12f), SurfacePile.TYPE_DOCK);
            }
        }
        dockPile = newDock;

        // Google bar / QSB
        View qsb = findFirstByClass(root, new String[]{"com.android.launcher3.qsb.QsbContainerView", "com.android.launcher3.qsb.QsbWidgetHostView"});
        if (qsb == null) qsb = findFirstByNameHint(root, "qsb");
        if (qsb != null && qsb.isAttachedToWindow() && qsb.getWidth() > 0) {
            Rect r = getViewRectInThisView(qsb);
            if (r.width() > 0 && r.height() > 0) {
                newSurfaces.add(createOrMatch(surfaces, r.left, r.top, r.right, dp(10f), SurfacePile.TYPE_BAR));
            }
        }

        // Widgets on visible/active page
        ArrayList<View> widgets = new ArrayList<>();
        findViewsByClass(root, new String[]{"android.appwidget.AppWidgetHostView", "com.android.launcher3.widget.LauncherAppWidgetHostView"}, widgets);
        for (int i = 0; i < widgets.size(); i++) {
            View w = widgets.get(i);
            if (w == null || !w.isAttachedToWindow() || w.getWidth() <= 0 || w.getHeight() <= 0) continue;
            if (!isOnCurrentScreen(w)) continue;
            Rect r = getViewRectInThisView(w);
            if (r.width() < dp(40) || r.height() < dp(40)) continue;
            // Keep pile on top edge of widget
            newSurfaces.add(createOrMatch(surfaces, r.left, r.top, r.right, dp(14f), SurfacePile.TYPE_WIDGET));
        }

        surfaces.clear();
        surfaces.addAll(newSurfaces);

        // Background dusting pile near bottom (above dock if exists, else above nav area)
        int bgTop = heightPx - dpInt(100);
        if (dockPile != null) bgTop = dockPile.baseTop - dpInt(4);
        bgTop = Math.max(dpInt(100), bgTop);
        if (backgroundPile == null || Math.abs(backgroundPile.baseTop - bgTop) > dp(20) || backgroundPile.right - backgroundPile.left != widthPx) {
            backgroundPile = new SurfacePile(0, bgTop, widthPx, dp(6f), SurfacePile.TYPE_BG, widthPx);
        } else {
            backgroundPile.baseTop = bgTop;
        }
    }

    private SurfacePile reuseOrCreate(SurfacePile oldPile, int left, int top, int right, float maxH, int type) {
        if (oldPile != null && oldPile.type == type && Math.abs(oldPile.baseTop - top) < dp(20) && Math.abs(oldPile.left - left) < dp(30) && Math.abs(oldPile.right - right) < dp(30)) {
            oldPile.left = left;
            oldPile.right = right;
            oldPile.baseTop = top;
            oldPile.maxHeight = maxH;
            return oldPile;
        }
        return new SurfacePile(left, top, right, maxH, type, widthPx);
    }

    private SurfacePile createOrMatch(ArrayList<SurfacePile> old, int left, int top, int right, float maxH, int type) {
        for (int i = 0; i < old.size(); i++) {
            SurfacePile p = old.get(i);
            if (p.type == type && Math.abs(p.baseTop - top) < dp(24) && Math.abs(p.left - left) < dp(40) && Math.abs(p.right - right) < dp(40)) {
                SurfacePile np = new SurfacePile(left, top, right, maxH, type, widthPx);
                // preserve some existing pile where overlap exists
                np.copyOverlapFrom(p);
                return np;
            }
        }
        return new SurfacePile(left, top, right, maxH, type, widthPx);
    }

    private Rect getViewRectInThisView(View v) {
        v.getLocationOnScreen(loc);
        int vx = loc[0];
        int vy = loc[1];
        getLocationOnScreen(loc);
        int myX = loc[0];
        int myY = loc[1];
        tmpRect.set(vx - myX, vy - myY, vx - myX + v.getWidth(), vy - myY + v.getHeight());
        return tmpRect;
    }

    private boolean isOnCurrentScreen(View v) {
        try {
            if (!v.isAttachedToWindow()) return false;
            Rect r = new Rect();
            boolean vis = v.getGlobalVisibleRect(r);
            if (!vis) return false;
            View root = v.getRootView();
            if (root == null) return true;
            Rect rr = new Rect();
            root.getGlobalVisibleRect(rr);
            return Rect.intersects(r, rr) && r.width() > 2 && r.height() > 2;
        } catch (Throwable t) {
            return true;
        }
    }

    private View findFirstByClass(View root, String[] classNames) {
        try {
            if (root == null) return null;
            if (matchesClass(root, classNames)) return root;
            if (root instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) root;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View r = findFirstByClass(vg.getChildAt(i), classNames);
                    if (r != null) return r;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void findViewsByClass(View root, String[] classNames, ArrayList<View> out) {
        try {
            if (root == null) return;
            if (matchesClass(root, classNames)) {
                out.add(root);
                return;
            }
            if (root instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) root;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    findViewsByClass(vg.getChildAt(i), classNames, out);
                }
            }
        } catch (Throwable ignored) {}
    }

    private boolean matchesClass(View v, String[] classNames) {
        if (v == null) return false;
        try {
            String actual = v.getClass().getName();
            for (String cn : classNames) {
                if (actual.equals(cn)) return true;
                try {
                    Class<?> cls = Class.forName(cn, false, v.getContext().getClassLoader());
                    if (cls.isInstance(v)) return true;
                } catch (Throwable ignored) {}
            }
            for (String cn : classNames) {
                if (cn.contains("AppWidgetHostView") && actual.contains("AppWidgetHostView")) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private View findFirstByNameHint(View root, String hint) {
        try {
            if (root == null) return null;
            String name = root.getClass().getName().toLowerCase();
            String idName = "";
            try {
                if (root.getId() != View.NO_ID) idName = getResources().getResourceEntryName(root.getId()).toLowerCase();
            } catch (Throwable ignored) {}
            if ((name.contains(hint) || idName.contains(hint)) && root.getWidth() > 0 && root.getHeight() > 0) return root;
            if (root instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) root;
                for (int i = 0; i < vg.getChildCount(); i++) {
                    View r = findFirstByNameHint(vg.getChildAt(i), hint);
                    if (r != null) return r;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        widthPx = w;
        heightPx = h;
        if (backgroundPile != null) {
            int bgTop = h - dpInt(100);
            if (dockPile != null) bgTop = dockPile.baseTop - dpInt(4);
            backgroundPile = new SurfacePile(0, Math.max(dpInt(100), bgTop), w, dp(6f), SurfacePile.TYPE_BG, w);
        }
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (fx[i] > w) fx[i] = random.nextFloat() * Math.max(1, w);
            if (fy[i] > h + dp(40)) fy[i] = random.nextFloat() * Math.max(1, h);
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
        final float windBase = (mode == MODE_BLOW ? tiltX * dp(220) : tiltX * dp(8));
        final float gravityDown = dp(28);
        final float maxYDrift = mode == MODE_BLOW ? dp(260) : dp(60);

        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) { spawnFlake(i, false); continue; }

            float sway = (float) Math.sin((fy[i] * 0.02f) + (i * 0.37f)) * dp(mode == MODE_BLOW ? 4 : 8);
            float targetVx = windBase + sway;
            float targetVy = gravityDown + Math.abs(tiltY) * dp(mode == MODE_BLOW ? 35 : 12);

            // In blow mode, let snow pour strongly sideways/down in tilt direction.
            if (mode == MODE_BLOW) {
                targetVx = tiltX * dp(260) + sway * 0.3f;
                targetVy = dp(40) + Math.max(0f, tiltY) * dp(120) + Math.abs(tiltX) * dp(30);
                if (targetVy < dp(25)) targetVy = dp(25);
            }

            fvx[i] += (targetVx - fvx[i]) * Math.min(1f, dt * 2.5f);
            fvy[i] += (targetVy - fvy[i]) * Math.min(1f, dt * 2.0f);
            fvx[i] = clamp(fvx[i], -maxYDrift, maxYDrift);
            fvy[i] = clamp(fvy[i], dp(8), dp(mode == MODE_BLOW ? 320 : 85));

            fx[i] += fvx[i] * dt;
            fy[i] += fvy[i] * dt;

            // wrap horizontally with margin
            if (fx[i] < -dp(20)) fx[i] = w + dp(20);
            if (fx[i] > w + dp(20)) fx[i] = -dp(20);

            // check accumulation surfaces
            boolean settled = checkSurfaceHit(i);
            if (settled) continue;

            // ground / dock
            float groundY = h - dp(2);
            if (dockPile != null) {
                // if over dock horizontally, use dock top as ground target
                if (fx[i] >= dockPile.left && fx[i] <= dockPile.right) {
                    float dockTop = dockPile.topY() - dockPile.heightAt(fx[i]) - fr[i];
                    if (fy[i] >= dockTop) {
                        if (dockPile.addSnowAt(fx[i], fr[i] * 0.9f)) {
                            spawnFlake(i, false);
                            continue;
                        } else {
                            fy[i] = dockTop;
                            fvy[i] = 0;
                            fvx[i] *= 0.6f;
                        }
                    }
                }
            }

            if (fy[i] > groundY) {
                if (backgroundPile != null && fx[i] >= 0 && fx[i] <= w) {
                    backgroundPile.addSnowAt(fx[i], fr[i] * 0.5f);
                }
                spawnFlake(i, false);
            }
        }
    }

    private boolean checkSurfaceHit(int i) {
        float x = fx[i];
        float y = fy[i];
        float r = fr[i];
        // check widget/qsb surfaces
        for (int s = 0; s < surfaces.size(); s++) {
            SurfacePile p = surfaces.get(s);
            if (x < p.left - r || x > p.right + r) continue;
            float surfaceY = p.topY() - p.heightAt(x);
            if (y + r >= surfaceY && y - r <= p.baseTop + dp(8)) {
                // only settle when moving downward-ish
                if (fvy[i] >= -dp(10)) {
                    if (p.addSnowAt(x, r * 0.95f)) {
                        spawnFlake(i, false);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        try {
            // background dusting
            if (backgroundPile != null) drawPile(canvas, backgroundPile, 0x66FFFFFF);
            if (dockPile != null) drawPile(canvas, dockPile, 0xF2FFFFFF);
            for (int i = 0; i < surfaces.size(); i++) {
                drawPile(canvas, surfaces.get(i), 0xEEFFFFFF);
            }

            // flakes
            for (int i = 0; i < MAX_FLAKES; i++) {
                if (!factive[i]) continue;
                flakePaint.setAlpha((int) (fa[i] * 255));
                canvas.drawCircle(fx[i], fy[i], fr[i], flakePaint);
            }
        } catch (Throwable t) {
            // do not crash launcher drawing
        }
    }

    private void drawPile(Canvas canvas, SurfacePile p, int color) {
        if (p == null || p.heights == null) return;
        pilePaint.setColor(color);
        int n = p.heights.length;
        if (n <= 0) return;
        float step = p.bucketPx;
        float x = p.left;
        // simple strip of rounded rects; cheap enough for <= ~120 buckets per surface
        for (int i = 0; i < n; i++) {
            float h = p.heights[i];
            if (h < 0.5f) continue;
            float left = x + i * step;
            float right = left + step + 1f;
            float top = p.topY() - h;
            float bottom = p.baseTop + dp(2);
            if (bottom < top) bottom = top + 1;
            canvas.drawRoundRect(left, top, right, bottom, step * 0.6f, step * 0.6f, pilePaint);
        }
    }

    // Called from hooked Activity.dispatchTouchEvent (before super). Must be fast and safe.
    void onTouchEventExternal(MotionEvent ev) {
        if (ev == null) return;
        try {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                float x = ev.getRawX();
                float y = ev.getRawY();
                // convert raw to this view coords
                getLocationOnScreen(loc);
                float lx = x - loc[0];
                float ly = y - loc[1];
                wipeAt(lx, ly, dp(WIPE_RADIUS_DP));
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                // no-op
            }
        } catch (Throwable ignored) {}
    }

    private void wipeAt(float x, float y, float radius) {
        wipePile(dockPile, x, y, radius, true);
        if (backgroundPile != null) wipePile(backgroundPile, x, y, radius, false);
        for (int i = 0; i < surfaces.size(); i++) {
            wipePile(surfaces.get(i), x, y, radius, true);
        }
        // also clear nearby falling flakes
        float r2 = (radius * 1.1f) * (radius * 1.1f);
        for (int i = 0; i < MAX_FLAKES; i++) {
            if (!factive[i]) continue;
            float dx = fx[i] - x;
            float dy = fy[i] - y;
            if (dx * dx + dy * dy <= r2) {
                fy[i] = heightPx + dp(30);
                factive[i] = false;
            }
        }
    }

    private void wipePile(SurfacePile p, float x, float y, float radius, boolean topSurfaceOnly) {
        if (p == null || p.heights == null) return;
        if (x < p.left - radius || x > p.right + radius) return;
        float top = p.topY() - p.maxHeight - dp(6);
        float bottom = p.baseTop + dp(6);
        if (y < top - radius || y > bottom + radius) return;

        int center = (int) ((x - p.left) / p.bucketPx);
        int span = (int) Math.ceil(radius / p.bucketPx) + 1;
        for (int i = center - span; i <= center + span; i++) {
            if (i < 0 || i >= p.heights.length) continue;
            float bx = p.left + i * p.bucketPx + p.bucketPx * 0.5f;
            float by = p.topY() - p.heights[i] * 0.5f;
            float dx = bx - x;
            float dy = by - y;
            float dist = (float) Math.sqrt(dx * dx + dy * dy);
            if (dist <= radius) {
                float factor = dist / radius;
                // erase more at center
                p.heights[i] = p.heights[i] * (factor * 0.7f);
                if (p.heights[i] < dp(0.6f)) p.heights[i] = 0;
            } else if (Math.abs(dx) <= radius && topSurfaceOnly) {
                // wipe along finger path over top edge
                float topY = p.topY() - p.heights[i];
                if (Math.abs(topY - y) <= radius) {
                    p.heights[i] *= 0.25f;
                    if (p.heights[i] < dp(0.6f)) p.heights[i] = 0;
                }
            }
        }
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.values == null || event.values.length < 3) return;
        try {
            float x = event.values[0];
            float y = event.values[1];
            float[] mapped = mapToScreen(x, y);
            // positive tiltX means tilt to right
            tiltX = clamp(mapped[0] / SensorManager.GRAVITY_EARTH, -1.5f, 1.5f);
            tiltY = clamp(mapped[1] / SensorManager.GRAVITY_EARTH, -1.5f, 1.5f);
            long now = SystemClock.uptimeMillis();
            if (now - lastTiltLog > 2500L) {
                lastTiltLog = now;
                GLog.d(TAG, "SnowView tilt x=" + tiltX + " y=" + tiltY + " mode=" + mode);
            }
        } catch (Throwable ignored) {}
    }

    private float[] mapToScreen(float x, float y) {
        // Convert gravity vector to screen tilt direction (positive sx = tilted right, snow should pour right)
        int rotation = Surface.ROTATION_0;
        try { if (display != null) rotation = display.getRotation(); } catch (Throwable ignored) {}
        float sx, sy;
        switch (rotation) {
            case Surface.ROTATION_90:
                sx = y; sy = x; break;
            case Surface.ROTATION_180:
                sx = -x; sy = y; break;
            case Surface.ROTATION_270:
                sx = -y; sy = -x; break;
            case Surface.ROTATION_0:
            default:
                sx = -x; sy = y; break;
        }
        return new float[]{sx, sy};
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private float dp(float v) { return v * density; }
    private int dpInt(float v) { return Math.round(v * density); }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : (v > max ? max : v);
    }

    static final class SurfacePile {
        static final int TYPE_DOCK = 1;
        static final int TYPE_WIDGET = 2;
        static final int TYPE_BAR = 3;
        static final int TYPE_BG = 4;

        int left;
        int right;
        int baseTop;
        float maxHeight;
        final int type;
        final int bucketPx;
        final float[] heights;

        SurfacePile(int left, int top, int right, float maxHeight, int type, int screenWidth) {
            this.left = left;
            this.baseTop = top;
            this.right = right;
            this.maxHeight = maxHeight;
            this.type = type;
            float d = screenWidth > 0 ? 3f : 3f;
            // fixed bucket size in px (3dp-ish) passed via maxHeight context not available; use 8px minimum
            this.bucketPx = 8;
            int w = Math.max(1, right - left);
            int count = Math.max(1, (w / bucketPx) + 2);
            this.heights = new float[count];
        }

        float topY() { return baseTop; }

        float heightAt(float x) {
            int i = indexFor(x);
            if (i < 0 || i >= heights.length) return 0f;
            return heights[i];
        }

        boolean addSnowAt(float x, float amount) {
            int i = indexFor(x);
            if (i < 0 || i >= heights.length) return false;
            if (heights[i] >= maxHeight) {
                // spread to neighbors
                int leftI = i - 1;
                int rightI = i + 1;
                boolean placed = false;
                if (leftI >= 0 && heights[leftI] < maxHeight) { heights[leftI] = Math.min(maxHeight, heights[leftI] + amount * 0.6f); placed = true; }
                if (rightI < heights.length && heights[rightI] < maxHeight) { heights[rightI] = Math.min(maxHeight, heights[rightI] + amount * 0.6f); placed = true; }
                return placed;
            }
            heights[i] = Math.min(maxHeight, heights[i] + amount);
            // tiny smoothing
            if (i > 0) heights[i - 1] = Math.min(maxHeight, heights[i - 1] + amount * 0.15f);
            if (i + 1 < heights.length) heights[i + 1] = Math.min(maxHeight, heights[i + 1] + amount * 0.15f);
            return true;
        }

        int indexFor(float x) {
            return (int) ((x - left) / bucketPx);
        }

        void copyOverlapFrom(SurfacePile old) {
            if (old == null || old.heights == null) return;
            for (int i = 0; i < heights.length; i++) {
                float x = left + i * bucketPx;
                int oi = old.indexFor(x);
                if (oi >= 0 && oi < old.heights.length) {
                    heights[i] = Math.min(maxHeight, old.heights[oi]);
                }
            }
        }
    }
}
