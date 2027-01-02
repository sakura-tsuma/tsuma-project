package id.tsuma.assistant2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Choreographer;
import android.view.View;

import java.util.Random;

/**
 * Latar kelopak sakura jatuh, parameter persis APK pertama (v1.2):
 * 22 partikel, seed tetap 20261230L, kelopak Path vertikal tanpa rotasi,
 * warna siang 0x66F0C3D2 / malam 0x55E8B7C9, ritme v1
 * postInvalidateDelayed(50) (~20fps) yang diselaraskan vsync dan
 * tepat satu rantai frame (single-flight) agar UI/cloud sempat idle.
 * Ritme 120ms iterasi sebelumnya tampak macet menurut Joshua.
 *
 * Perilaku hidup (perbaikan dari v1, rupa sama): animasi hanya berjalan
 * saat view ter-attach dan terlihat. start()/stop() eksplisit seperti v1;
 * stop() yang disengaja tidak dibatalkan oleh attach/visibility berikutnya,
 * sedangkan berhenti karena detach/sembunyi dilanjutkan otomatis saat
 * view kembali tampil (selama belum di-stop eksplisit).
 */
public final class SakuraView extends View {

    private static final int COUNT = 22;
    private static final long SEED = 20261230L;

    private final float[] x = new float[COUNT];
    private final float[] y = new float[COUNT];
    private final float[] size = new float[COUNT];
    private final float[] speed = new float[COUNT];
    private final float[] phase = new float[COUNT];

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path petal = new Path();
    private final Random rnd = new Random(SEED);
    private final float density;

    /** Keinginan pemanggil: false hanya sesudah stop() eksplisit. */
    private boolean wantRunning = true;
    /** Jeda sesaat selama konten digulir agar fling tidak berebut frame. */
    private boolean scrollPaused = false;
    /** Sedang menjadwalkan frame (attach + terlihat + wantRunning). */
    private boolean running;
    private long last;
    private long lastDrawMs;
    private boolean framePosted;
    private final Choreographer.FrameCallback frame = frameTimeNanos -> {
        framePosted = false;
        if (!running) return;
        long now = System.currentTimeMillis();
        if (CloneLogic.sakuraFrameDue(lastDrawMs, now)) {
            invalidate();
        } else {
            // Belum jatuh tempo ~50ms: tunggu vsync berikutnya, jangan
            // menggambar dua kali dalam satu ritme v1.
            scheduleFrame();
        }
    };

    private void scheduleFrame() {
        if (!running || framePosted) return;
        framePosted = true;
        Choreographer.getInstance().postFrameCallback(frame);
    }

    private void cancelFrame() {
        Choreographer.getInstance().removeFrameCallback(frame);
        framePosted = false;
    }

    public SakuraView(Context ctx, boolean night) {
        super(ctx);
        density = ctx.getResources().getDisplayMetrics().density;
        paint.setColor(night ? 0x55E8B7C9 : 0x66F0C3D2);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < COUNT; i++) {
            x[i] = rnd.nextFloat();
            y[i] = rnd.nextFloat();
            speed[i] = 0.008f + rnd.nextFloat() * 0.014f;
            size[i] = 7f + rnd.nextFloat() * 9f;
            phase[i] = rnd.nextFloat() * 6.28f;
        }
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    /** Mulai/lanjutkan animasi (v1: running + last=now + invalidate). */
    public void start() {
        wantRunning = true;
        last = System.currentTimeMillis();
        updateRunning();
        scheduleFrame();
    }

    /** Hentikan animasi sampai start() dipanggil lagi. */
    public void stop() {
        wantRunning = false;
        running = false;
        cancelFrame();
    }

    public boolean isRunning() {
        return running;
    }

    /** Dipanggil ScrollView: berhenti menggambar selama guliran aktif. */
    public void setScrollPaused(boolean paused) {
        if (scrollPaused == paused) return;
        scrollPaused = paused;
        if (!paused) last = System.currentTimeMillis();
        updateRunning();
        if (!paused) scheduleFrame();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        last = System.currentTimeMillis();
        updateRunning();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        cancelFrame();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            last = System.currentTimeMillis();
        }
        updateRunning();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) {
            last = System.currentTimeMillis();
        }
        updateRunning();
    }

    private void updateRunning() {
        boolean should = wantRunning
                && !scrollPaused
                && isAttachedToWindow()
                && getVisibility() == VISIBLE
                && getWindowVisibility() == VISIBLE;
        if (should && !running) {
            running = true;
            last = System.currentTimeMillis();
            scheduleFrame();
        } else if (!should) {
            running = false;
            cancelFrame();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        long now = System.currentTimeMillis();
        lastDrawMs = now;
        if (running) {
            float dt = CloneLogic.sakuraDtSeconds(last, now);
            for (int i = 0; i < COUNT; i++) {
                y[i] += speed[i] * dt * 3f;
                x[i] += (float) Math.sin(now / 1400.0 + phase[i]) * 0.00035f;
                if (y[i] > 1.05f) {
                    y[i] = -0.05f;
                    x[i] = rnd.nextFloat();
                }
            }
            last = now;
        }

        for (int i = 0; i < COUNT; i++) {
            float cx = x[i] * w;
            float cy = y[i] * h;
            float r = size[i] * density;
            petal.reset();
            petal.moveTo(cx, cy - r);
            petal.quadTo(cx + 0.9f * r, cy - 0.2f * r, cx, cy + r);
            petal.quadTo(cx - 0.9f * r, cy - 0.2f * r, cx, cy - r);
            petal.close();
            canvas.drawPath(petal, paint);
        }

        if (running) {
            scheduleFrame();
        }
    }
}
