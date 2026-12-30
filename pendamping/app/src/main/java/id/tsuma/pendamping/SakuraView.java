package id.tsuma.pendamping;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.Random;

/** Ornamen kelopak sakura jatuh yang ringan, digambar dengan Canvas. */
public class SakuraView extends View {
    private static final int PETALS = 22;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random random = new Random(seed());
    private final float[] x = new float[PETALS];
    private final float[] y = new float[PETALS];
    private final float[] size = new float[PETALS];
    private final float[] speed = new float[PETALS];
    private final float[] sway = new float[PETALS];
    private final float[] phase = new float[PETALS];
    private final boolean night;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running;

    private static long seed() { return 20261230L; }

    public SakuraView(Context ctx, boolean night) {
        super(ctx);
        this.night = night;
        setClickable(false);
        setFocusable(false);
        for (int i = 0; i < PETALS; i++) {
            x[i] = random.nextFloat();
            y[i] = random.nextFloat();
            size[i] = 5f + random.nextFloat() * 7f;
            speed[i] = 0.0009f + random.nextFloat() * 0.0016f;
            sway[i] = 8f + random.nextFloat() * 16f;
            phase[i] = random.nextFloat() * 6.28f;
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            for (int i = 0; i < PETALS; i++) {
                y[i] += speed[i];
                phase[i] += 0.02f;
                if (y[i] > 1.05f) {
                    y[i] = -0.05f;
                    x[i] = random.nextFloat();
                }
            }
            invalidate();
            handler.postDelayed(this, 40);
        }
    };

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        handler.post(tick);
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;
        paint.setColor(night ? Color.argb(90, 244, 154, 193)
                : Color.argb(120, 244, 154, 193));
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < PETALS; i++) {
            float cx = x[i] * w + (float) Math.sin(phase[i]) * sway[i] * density;
            float cy = y[i] * h;
            float r = size[i] * density;
            canvas.save();
            canvas.rotate((float) Math.toDegrees(phase[i]) % 360f, cx, cy);
            canvas.drawOval(cx - r, cy - r * 0.55f, cx + r, cy + r * 0.55f, paint);
            canvas.restore();
        }
    }
}
