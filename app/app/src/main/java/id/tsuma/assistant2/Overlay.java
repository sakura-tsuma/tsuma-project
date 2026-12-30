package id.tsuma.assistant2;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * Panel melayang Tsuma 2: bola 妻, menu, keadaan berjalan, menunggu, selesai.
 * Mode ditentukan dari Store. Ketukan tidak tembus ke aplikasi di bawahnya.
 */
public class Overlay {

    public interface Callbacks {
        void onOpenJob(int job);
        void onOpenMain();
        void onWelcome();
        void onHide();
        void onPauseResume();
        void onStop();
        void onWaitingChoice(String choice);
    }

    public enum Mode { BALL, MENU, RUNNING, WAITING, DONE }

    private final Context ctx;
    private final Store store;
    private final Callbacks callbacks;
    private final WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private View root;
    private WindowManager.LayoutParams params;
    private boolean attached = false;
    private boolean menuOpen = false;
    private String doneStatus = null;
    private long doneUntil = 0L;
    private String lastSignature = "";
    private Mode currentMode = Mode.BALL;

    private final Runnable doneTimeout = new Runnable() {
        @Override public void run() {
            doneStatus = null;
            doneUntil = 0L;
            refresh(true);
        }
    };

    public Overlay(Context context, Store store, Callbacks callbacks) {
        this.ctx = context.getApplicationContext();
        this.store = store;
        this.callbacks = callbacks;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    // ------------------------------------------------------------- lifecycle

    public synchronized void show() {
        // Bola harus andal kembali: lepas lalu pasang ulang bila perlu.
        if (!store.engineActive()) {
            menuOpen = false;
            if (System.currentTimeMillis() > doneUntil) doneStatus = null;
        }
        lastSignature = "";
        refresh(true);
    }

    public synchronized void hide() {
        handler.removeCallbacks(doneTimeout);
        detach();
        lastSignature = "";
    }

    public synchronized void destroy() {
        hide();
    }

    public synchronized boolean isAttached() {
        return attached;
    }

    public synchronized void setMenuOpen(boolean open) {
        menuOpen = open;
        refresh(true);
    }

    public synchronized void setDone(String status) {
        doneStatus = status;
        doneUntil = System.currentTimeMillis() + 8000L;
        menuOpen = false;
        handler.removeCallbacks(doneTimeout);
        handler.postDelayed(doneTimeout, 8000L);
        refresh(true);
    }

    public Mode currentMode() {
        return currentMode;
    }

    // ----------------------------------------------------------------- mode

    private Mode decideMode() {
        if (store.engineActive()) {
            String waiting = store.waitingMessage();
            if (waiting != null && !waiting.trim().isEmpty()) return Mode.WAITING;
            return Mode.RUNNING;
        }
        if (doneStatus != null && System.currentTimeMillis() < doneUntil) return Mode.DONE;
        if (menuOpen) return Mode.MENU;
        return Mode.BALL;
    }

    public synchronized void refresh() {
        refresh(false);
    }

    public synchronized void refresh(boolean force) {
        Mode mode = decideMode();
        String signature = signature(mode);
        if (!force && attached && signature.equals(lastSignature)) return;
        lastSignature = signature;
        currentMode = mode;
        View newRoot = buildView(mode);
        attach(newRoot, mode);
    }

    private String signature(Mode mode) {
        StringBuilder sb = new StringBuilder();
        sb.append(mode).append('|').append(store.night()).append('|')
                .append(store.engineActive()).append('|').append(store.enginePaused())
                .append('|').append(store.engineJob()).append('|')
                .append(store.lastStatus(Math.max(1, store.engineJob()))).append('|')
                .append(store.waitingMessage()).append('|').append(store.waitingSuggestion())
                .append('|').append(doneStatus);
        List<String> lines = store.logLines();
        int from = Math.max(0, lines.size() - 4);
        for (int i = from; i < lines.size(); i++) sb.append('|').append(lines.get(i));
        return sb.toString();
    }

    // ------------------------------------------------------------ window ops

    private void attach(View newRoot, Mode mode) {
        Point screen = screenSize();
        Theme theme = new Theme(store.night());
        int x = store.panelX();
        int y = store.panelY();
        if (x < 0) x = screen.x - theme.dp(ctx, 76);
        if (y < 0) y = theme.dp(ctx, 120);
        int width = mode == Mode.BALL ? theme.dp(ctx, 60) : theme.dp(ctx, 288);
        x = clamp(x, 0, Math.max(0, screen.x - width));
        int maxY = Math.max(0, screen.y - theme.dp(ctx, 120));
        if (mode == Mode.DONE) {
            // Panel selesai tidak menutupi kontrol bawah aplikasi target.
            maxY = Math.min(maxY, (int) (screen.y * 0.55f));
        }
        y = clamp(y, 0, maxY);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x;
        lp.y = y;

        detach();
        root = newRoot;
        params = lp;
        try {
            wm.addView(root, params);
            attached = true;
        } catch (Exception e) {
            attached = false;
            root = null;
            params = null;
        }
    }

    private void detach() {
        if (root != null) {
            try {
                wm.removeView(root);
            } catch (Exception ignored) { }
            root = null;
        }
        attached = false;
    }

    private Point screenSize() {
        Point p = new Point();
        try {
            wm.getDefaultDisplay().getRealSize(p);
        } catch (Exception e) {
            p.x = ctx.getResources().getDisplayMetrics().widthPixels;
            p.y = ctx.getResources().getDisplayMetrics().heightPixels;
        }
        if (p.x <= 0) p.x = 1080;
        if (p.y <= 0) p.y = 1920;
        return p;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Geser panel ke sisi berlawanan bila menutupi titik yang akan diketuk mesin. */
    public synchronized void moveAwayFrom(int px, int py) {
        if (!attached || root == null || params == null) return;
        int w = root.getWidth();
        int h = root.getHeight();
        if (w <= 0) w = new Theme(store.night()).dp(ctx, 288);
        if (h <= 0) h = new Theme(store.night()).dp(ctx, 120);
        boolean covers = px >= params.x && px <= params.x + w
                && py >= params.y && py <= params.y + h;
        if (!covers) return;
        Point screen = screenSize();
        params.x = px < screen.x / 2 ? Math.max(0, screen.x - w) : 0;
        params.y = py < screen.y / 2
                ? Math.max(0, screen.y - h - new Theme(store.night()).dp(ctx, 24))
                : new Theme(store.night()).dp(ctx, 48);
        try {
            wm.updateViewLayout(root, params);
            store.setPanelPos(params.x, params.y);
        } catch (Exception ignored) { }
    }

    // ----------------------------------------------------------------- views

    private View buildView(Mode mode) {
        Theme theme = new Theme(store.night());
        switch (mode) {
            case MENU: return buildMenu(theme);
            case RUNNING: return buildRunning(theme, false);
            case WAITING: return buildRunning(theme, true);
            case DONE: return buildDone(theme);
            case BALL:
            default: return buildBall(theme);
        }
    }

    private View buildBall(final Theme theme) {
        FrameLayout frame = new FrameLayout(ctx);
        int size = theme.dp(ctx, 60);
        frame.setLayoutParams(new FrameLayout.LayoutParams(size, size));
        frame.setClickable(true);
        frame.setContentDescription("Panel Tsuma 2");

        TextView ball = theme.text(ctx, "妻", 24f, theme.onAccent, true);
        ball.setGravity(Gravity.CENTER);
        ball.setBackground(theme.rounded(theme.accent, 26f, ctx));
        int ballSize = theme.dp(ctx, 52);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ballSize, ballSize);
        blp.gravity = Gravity.BOTTOM | Gravity.START;
        frame.addView(ball, blp);

        TextView badge = theme.text(ctx, "2", 11f, theme.onAccent, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(theme.rounded(theme.accentDark, 10f, ctx));
        int badgeSize = theme.dp(ctx, 20);
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(badgeSize, badgeSize);
        nlp.gravity = Gravity.TOP | Gravity.END;
        frame.addView(badge, nlp);

        attachDrag(frame, true);
        return frame;
    }

    private LinearLayout panelCard(Theme theme) {
        LinearLayout card = theme.column(ctx);
        int pad = theme.dp(ctx, 14);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(theme.roundedStroke(theme.bg, theme.line, 18f, ctx));
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                theme.dp(ctx, 288), LinearLayout.LayoutParams.WRAP_CONTENT);
        card.setLayoutParams(lp);
        return card;
    }

    private TextView header(Theme theme, String title) {
        TextView t = theme.text(ctx, title, 16f, theme.ink, true);
        t.setPadding(0, 0, 0, theme.dp(ctx, 8));
        return t;
    }

    private Button menuButton(Theme theme, String label, boolean primary,
                              View.OnClickListener listener) {
        Button b = theme.button(ctx, label, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = theme.dp(ctx, 6);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private View buildMenu(final Theme theme) {
        LinearLayout card = panelCard(theme);
        TextView head = header(theme, "妻 Tsuma 2");
        card.addView(head);
        String status = latestStatus();
        if (status != null && !status.trim().isEmpty()) {
            TextView s = theme.text(ctx, status, 13f, theme.muted, false);
            s.setPadding(0, 0, 0, theme.dp(ctx, 4));
            card.addView(s);
        }
        card.addView(menuButton(theme, "Pekerjaan 1 — Clone VMOSCloud", true,
                v -> { menuOpen = false; callbacks.onOpenJob(1); }));
        card.addView(menuButton(theme, "Pekerjaan 2 — Masuk VMOSCloud", true,
                v -> { menuOpen = false; callbacks.onOpenJob(2); }));
        card.addView(menuButton(theme, "Sambut aku lagi dari awal", false,
                v -> { menuOpen = false; callbacks.onWelcome(); }));
        card.addView(menuButton(theme, "Buka Tsuma 2", false,
                v -> { menuOpen = false; callbacks.onOpenMain(); }));
        card.addView(menuButton(theme, "Kecilkan", false,
                v -> { menuOpen = false; refresh(true); }));
        card.addView(menuButton(theme, "Sembunyikan", false,
                v -> callbacks.onHide()));
        attachDrag(card, false);
        attachDrag(head, false);
        return card;
    }

    private View buildRunning(final Theme theme, boolean waiting) {
        LinearLayout card = panelCard(theme);
        int job = store.engineJob();
        String title = waiting ? "妻 Aku menunggu keputusanmu, anata"
                : "妻 Pekerjaan " + (job > 0 ? job : "") + " berjalan";
        TextView head = header(theme, title);
        card.addView(head);

        if (waiting) {
            String msg = store.waitingMessage();
            if (msg != null && !msg.trim().isEmpty()) {
                TextView m = theme.text(ctx, msg, 14f, theme.ink, false);
                card.addView(m);
            }
            String suggestion = store.waitingSuggestion();
            if (suggestion != null && !suggestion.trim().isEmpty()) {
                TextView s = theme.text(ctx, "Saranku: " + suggestion, 13f, theme.accentDark, true);
                s.setPadding(0, theme.dp(ctx, 6), 0, 0);
                card.addView(s);
                card.addView(menuButton(theme, "Ikuti saran", true,
                        v -> callbacks.onWaitingChoice("saran")));
                card.addView(menuButton(theme, "Pakai isianku", false,
                        v -> callbacks.onWaitingChoice("isianku")));
            }
            card.addView(menuButton(theme, "Lanjut", true,
                    v -> callbacks.onWaitingChoice("lanjut")));
            card.addView(menuButton(theme, "Periksa ulang", false,
                    v -> callbacks.onWaitingChoice("periksa")));
            card.addView(menuButton(theme, "Pause dulu", false,
                    v -> callbacks.onWaitingChoice("pause")));
            card.addView(menuButton(theme, "Berhenti", false,
                    v -> callbacks.onWaitingChoice("stop")));
        } else {
            String status = latestStatus();
            if (status != null && !status.trim().isEmpty()) {
                TextView s = theme.text(ctx, status, 14f, theme.ink, false);
                card.addView(s);
            }
            card.addView(logView(theme));
            boolean paused = store.enginePaused();
            card.addView(menuButton(theme, paused ? "Lanjut" : "Pause", true,
                    v -> callbacks.onPauseResume()));
            card.addView(menuButton(theme, "Berhenti", false,
                    v -> callbacks.onStop()));
        }
        attachDrag(card, false);
        attachDrag(head, false);
        return card;
    }

    private View logView(Theme theme) {
        ScrollView scroll = new ScrollView(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, theme.dp(ctx, 84));
        lp.topMargin = theme.dp(ctx, 8);
        scroll.setLayoutParams(lp);
        scroll.setBackground(theme.rounded(theme.soft, 10f, ctx));
        int pad = theme.dp(ctx, 8);
        scroll.setPadding(pad, pad, pad, pad);

        List<String> lines = store.logLines();
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, lines.size() - 12);
        for (int i = from; i < lines.size(); i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        TextView tv = theme.text(ctx, sb.length() == 0 ? "—" : sb.toString(),
                11f, theme.muted, false);
        scroll.addView(tv);
        scroll.setOnTouchListener((v, event) -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            return false;
        });
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        return scroll;
    }

    private View buildDone(final Theme theme) {
        LinearLayout card = panelCard(theme);
        TextView head = header(theme, "妻 Selesai, anata");
        card.addView(head);
        String status = doneStatus != null ? doneStatus : latestStatus();
        if (status != null && !status.trim().isEmpty()) {
            card.addView(theme.text(ctx, status, 14f, theme.ink, false));
        }
        card.addView(menuButton(theme, "Oke", true, v -> {
            handler.removeCallbacks(doneTimeout);
            doneStatus = null;
            doneUntil = 0L;
            refresh(true);
        }));
        attachDrag(card, false);
        attachDrag(head, false);
        return card;
    }

    private String latestStatus() {
        int job = store.engineJob();
        if (job == 1 || job == 2) {
            String s = store.lastStatus(job);
            if (s != null && !s.trim().isEmpty()) return s;
        }
        String s2 = store.lastStatus(2);
        String s1 = store.lastStatus(1);
        if (s2 != null && !s2.trim().isEmpty()) return s2;
        return s1;
    }

    // ------------------------------------------------------------------ drag

    /**
     * Seret dari bola/header/kartu. Ketuk bola (tanpa geser) membuka menu.
     * Semua sentuhan dikonsumsi supaya tidak tembus ke aplikasi bawah.
     */
    private void attachDrag(final View view, final boolean tapOpensMenu) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (params == null) return true;
                // Sentuhan pada panel selesai membatalkan auto-hide.
                if (currentMode == Mode.DONE) handler.removeCallbacks(doneTimeout);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        int slop = new Theme(store.night()).dp(ctx, 8);
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (moved && root != null) {
                            Point screen = screenSize();
                            params.x = clamp(startX + dx, 0,
                                    Math.max(0, screen.x - root.getWidth()));
                            params.y = clamp(startY + dy, 0,
                                    Math.max(0, screen.y - root.getHeight()));
                            try {
                                wm.updateViewLayout(root, params);
                            } catch (Exception ignored) { }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (moved) {
                            store.setPanelPos(params.x, params.y);
                        } else if (tapOpensMenu
                                && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            menuOpen = true;
                            refresh(true);
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
    }
}
