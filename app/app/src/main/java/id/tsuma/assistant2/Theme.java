package id.tsuma.assistant2;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Tema visual Tsuma 2, direkonstruksi persis dari APK pertama (v1.2):
 * siang "krem sakura", malam "ungu plum". Nilai warna dan primitif UI
 * mengikuti spesifikasi desain v1 (audit desain-v1.md §1 dan §8.1).
 *
 * Pemetaan nama field repo baru ke peran v1:
 * soft = surface, line = stroke, accentDark = accentInk.
 * Alias surface/accentInk/stroke juga disediakan agar pemanggil baru
 * bisa memakai nama peran v1 langsung.
 */
public final class Theme {

    public final boolean night;

    public final int bg;
    public final int card;
    public final int surface;
    public final int soft;
    public final int ink;
    public final int muted;
    public final int accent;
    public final int accentInk;
    public final int accentDark;
    public final int stroke;
    public final int line;
    public final int onAccent;

    public Theme(boolean night) {
        this.night = night;
        if (night) {
            bg = 0xFF2E2233;
            card = 0xFF3D2C44;
            surface = 0xFF382A40;
            ink = 0xFFF3E4EC;
            muted = 0xFFDCC0D0;
            accentInk = 0xFFE8B7C9;
            stroke = 0xFF553D5E;
        } else {
            bg = 0xFFFFF8F3;
            card = 0xFFFFEEF2;
            surface = 0xFFFFFFFF;
            ink = 0xFF5E3E4A;
            muted = 0xFF85616E;
            accentInk = 0xFFAC5F7E;
            stroke = 0xFFF3D9E0;
        }
        // accent dan teks di atasnya sama di kedua tema (v1).
        accent = 0xFFE3A3B8;
        onAccent = 0xFFFFFFFF;
        soft = surface;
        accentDark = accentInk;
        line = stroke;
    }

    /** dp -> px, Math.round(v * density) seperti v1. */
    public int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** Varian float; v1 hanya punya int, ini untuk radius/ukuran pecahan. */
    public int dp(Context ctx, float v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * Primitif text() v1: ukuran sp, DEFAULT_BOLD bila bold,
     * tanpa line-spacing/letter-spacing tambahan.
     */
    /** Teks lebih tajam: anti-alias + subpixel + hinting, tanpa linear-text. */
    public static void sharpen(TextView t) {
        if (t == null) return;
        t.getPaint().setFlags(t.getPaint().getFlags()
                | Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        t.getPaint().setHinting(Paint.HINTING_ON);
    }

    public TextView text(Context ctx, String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(ctx);
        sharpen(t);
        t.setText(s == null ? "" : s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return t;
    }

    /**
     * round() v1: GradientDrawable berwarna fill, sudut radiusDp,
     * selalu berbingkai stroke tema setebal 1px
     * (v1: max(1, dp(1)/3), praktis 1px di semua density umum).
     */
    public GradientDrawable rounded(int fill, float radiusDp, Context ctx) {
        return roundedStroke(fill, line, radiusDp, ctx);
    }

    /** Sama seperti rounded(), dengan warna stroke eksplisit. */
    public GradientDrawable roundedStroke(int fill, int strokeColor, float radiusDp, Context ctx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        d.setStroke(1, strokeColor);
        return d;
    }

    /** col() v1 tanpa padding: LinearLayout vertikal. */
    public LinearLayout column(Context ctx) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    /**
     * pillBtn() v1 varian panel (call site Overlay): teks 12sp,
     * padding 14/9dp, radius 999. Primary: teks putih di atas accent;
     * sekunder: teks ink di atas bg (bingkai stroke dari rounded()).
     * Margin atas diatur pemanggil (v1 panel: 7dp).
     */
    public Button button(Context ctx, String label, boolean primary) {
        return pill(ctx, label, primary, 12.5f, 14, 9, bg);
    }

    /**
     * pillBtn() v1 varian aplikasi (MainActivity): teks 13sp,
     * padding 16/11dp, radius 999. Sekunder: teks ink di atas card.
     * Margin atas diatur pemanggil (v1 aplikasi: 9dp).
     */
    public Button buttonApp(Context ctx, String label, boolean primary) {
        return pill(ctx, label, primary, 13f, 16, 11, card);
    }

    private Button pill(Context ctx, String label, boolean primary,
                        float textSp, int padHDp, int padVDp, int secondaryFill) {
        Button b = new Button(ctx);
        sharpen(b);
        b.setText(label == null ? "" : label);
        b.setTextSize(textSp);
        b.setAllCaps(false);
        // Tombol v1 tidak bold, termasuk primary.
        b.setTypeface(Typeface.DEFAULT);
        int ph = dp(ctx, padHDp);
        int pv = dp(ctx, padVDp);
        b.setPadding(ph, pv, ph, pv);
        if (primary) {
            b.setTextColor(onAccent);
            b.setBackground(rounded(accent, 999f, ctx));
        } else {
            b.setTextColor(ink);
            b.setBackground(rounded(secondaryFill, 999f, ctx));
        }
        return b;
    }
}
