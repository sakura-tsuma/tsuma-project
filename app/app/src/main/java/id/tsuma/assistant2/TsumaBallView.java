package id.tsuma.assistant2;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * Bola 妻 yang selalu persegi dan lingkaran sejati.
 *
 * TextView + GradientDrawable OVAL lama meregang mengikuti bounds view;
 * bila parent/font/padding membuat bounds tidak persegi, hasilnya lonjong.
 * View ini mengukur dirinya persegi persis dalam px, lalu menggambar
 * lingkaran dari diameter min(width,height) di pusat view. Ukuran huruf
 * tidak ikut menentukan ukuran view.
 */
final class TsumaBallView extends View {
    private final int diameterPx;
    private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    TsumaBallView(Context context, int diameterDp, int circleColor, int textColor) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        diameterPx = Math.max(1, Math.round(diameterDp * density));
        circlePaint.setStyle(Paint.Style.FILL);
        circlePaint.setColor(circleColor);
        textPaint.setColor(textColor);
        textPaint.setTextAlign(Paint.Align.CENTER);
        // Setengah diameter seperti v1; satuan px agar font scale tidak
        // mengubah geometri bola.
        textPaint.setTextSize(diameterPx / 2f);
        setPadding(0, 0, 0, 0);
        setContentDescription("Panel Tsuma");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = resolveSize(diameterPx, widthMeasureSpec);
        int height = resolveSize(diameterPx, heightMeasureSpec);
        int side = Math.min(width, height);
        // Bila salah satu spec EXACTLY lebih kecil, sisi mengikuti yang
        // terkecil; tidak pernah lonjong.
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) {
            side = Math.min(side, MeasureSpec.getSize(widthMeasureSpec));
        }
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            side = Math.min(side, MeasureSpec.getSize(heightMeasureSpec));
        }
        setMeasuredDimension(side, side);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float diameter = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        canvas.drawCircle(cx, cy, diameter / 2f, circlePaint);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float baseline = cy - (fm.ascent + fm.descent) / 2f;
        canvas.drawText("妻", cx, baseline, textPaint);
    }
}
