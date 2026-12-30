package id.tsuma.assistant2;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * UI utama Tsuma 2. Semua tampilan dibangun programmatic (tanpa AndroidX,
 * tanpa resource layout) di atas SakuraView sebagai latar.
 *
 * Halaman: welcome (sambutan 4 langkah), jobs (tab Pekerjaan), job1, job2,
 * clone, notes, history, settings. Tab bawah tetap: Pekerjaan, Clone,
 * Catatan, Riwayat.
 */
public class MainActivity extends Activity {

    private interface IntAction { void run(int value); }

    private Store store;
    private SecretStore secret;
    private Theme theme;

    private FrameLayout root;
    private ScrollView scroll;
    private LinearLayout content;
    private LinearLayout tabBar;

    private String page = "jobs";
    private int welcomeStep = 0;
    private int historyFilter = 0; // 0 semua, 1 pekerjaan 1, 2 pekerjaan 2
    private boolean showFullLog = false;
    private String noteDraft = "";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> dyn = new ArrayList<>();
    private int gen = 0;
    private long lastQuoteAt = 0L;
    private Runnable refreshJob2Summary;

    // Gerbang Pekerjaan 2: menunggu scan "Periksa ulang" benar-benar selesai.
    private boolean pendingGate = false;
    private boolean pendingGateSawRunning = false;
    private long pendingGateCheckedAt = -1L;
    private long pendingGateStartedAt = 0L;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            tick();
            handler.postDelayed(this, 1000L);
        }
    };

    // ------------------------------------------------------------------
    // Siklus hidup
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        secret = new SecretStore(this);
        theme = new Theme(store.night());
        lastQuoteAt = System.currentTimeMillis();
        buildRoot();
        askNotificationOnce();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        EngineControl.ensurePanel(this);
        render(page);
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 1000L);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(ticker);
        super.onPause();
    }

    private void handleIntent(Intent intent) {
        String screen = intent == null ? null : intent.getStringExtra("screen");
        if (!store.onboarded()) {
            welcomeStep = 0;
            render("welcome");
            return;
        }
        if (screen == null) screen = "jobs";
        switch (screen) {
            case "welcome": welcomeStep = 0; render("welcome"); break;
            case "job1": render("job1"); break;
            case "job2": render("job2"); break;
            case "settings": render("settings"); break;
            case "clone": render("clone"); break;
            case "notes": render("notes"); break;
            case "history": render("history"); break;
            default: render("jobs"); break;
        }
    }

    /** Minta izin notifikasi sekali saja, sopan, tanpa memaksa. */
    private void askNotificationOnce() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        if (store.prefs().getBoolean("notifAsked", false)) return;
        store.prefs().edit().putBoolean("notifAsked", true).apply();
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
    }

    private boolean notifOk() {
        return Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------
    // Kerangka: sakura di belakang, konten scroll, tab bar bawah tetap
    // ------------------------------------------------------------------

    private void buildRoot() {
        root = new FrameLayout(this);
        root.setBackgroundColor(theme.bg);

        SakuraView sakura = new SakuraView(this, store.night());
        root.addView(sakura, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(18), dp(16), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        shell.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(theme.card);
        tabBar.setPadding(dp(6), dp(4), dp(6), dp(6));
        shell.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    private void render(String newPage) {
        boolean samePage = newPage.equals(page);
        int keepScroll = samePage && scroll != null ? scroll.getScrollY() : 0;
        page = newPage;
        gen++;
        dyn.clear();
        refreshJob2Summary = null;
        content.removeAllViews();
        switch (page) {
            case "welcome": buildWelcome(content); break;
            case "job1": buildJob1(content); break;
            case "job2": buildJob2(content); break;
            case "clone": buildClone(content); break;
            case "notes": buildNotes(content); break;
            case "history": buildHistory(content); break;
            case "settings": buildSettings(content); break;
            default: buildJobs(content); break;
        }
        buildTabBar();
        tabBar.setVisibility("welcome".equals(page) ? View.GONE : View.VISIBLE);
        final int y = keepScroll;
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void buildTabBar() {
        tabBar.removeAllViews();
        String[][] tabs = {
                {"jobs", "妻", "Pekerjaan"},
                {"clone", "妻", "Clone"},
                {"notes", "妻", "Catatan"},
                {"history", "妻", "Riwayat"},
        };
        for (String[] t : tabs) {
            final String target = t[0];
            boolean active = target.equals(page)
                    || ("jobs".equals(target) && ("job1".equals(page) || "job2".equals(page)
                            || "settings".equals(page)));
            Button b = new Button(this);
            b.setText(t[1] + "\n" + t[2]);
            b.setTextSize(12f);
            b.setAllCaps(false);
            b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setTextColor(active ? theme.accent : theme.muted);
            b.setBackgroundColor(0x00000000);
            b.setMinHeight(dp(52));
            b.setContentDescription("Tab " + t[2]);
            b.setOnClickListener(v -> render(target));
            tabBar.addView(b, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    /** Detik berkala: status/log hidup, kutipan berganti, gerbang job2. */
    private void tick() {
        // Gerbang Pekerjaan 2 menunggu scan selesai.
        if (pendingGate) {
            boolean running = engineRunning();
            if (running) pendingGateSawRunning = true;
            long elapsed = System.currentTimeMillis() - pendingGateStartedAt;
            if (pendingGateSawRunning && !running) {
                pendingGate = false;
                if (store.cloneCheckedAt() != pendingGateCheckedAt) {
                    store.setJob2Gate(1);
                    toast("Sudah kuperiksa, anata. Silakan pilih nomornya.");
                } else {
                    toast("Pemeriksaannya belum selesai, anata. Coba lagi ya.");
                }
                if ("job2".equals(page)) render("job2");
            } else if (!pendingGateSawRunning && elapsed > 6000L) {
                pendingGate = false;
                toast("Pemeriksaannya belum jalan, anata. Coba lagi ya.");
                if ("job2".equals(page)) render("job2");
            }
        }
        // Kutipan berganti tiap 60 detik di tab Pekerjaan & Pekerjaan 2.
        if (("jobs".equals(page) || "job2".equals(page))
                && System.currentTimeMillis() - lastQuoteAt >= 60000L) {
            lastQuoteAt = System.currentTimeMillis();
            store.setQuoteIndex(store.quoteIndex() + 1);
            if ("jobs".equals(page)) {
                render("jobs");
                return;
            }
            // Di Pekerjaan 2 cukup perbarui teks kutipannya (dyn), jangan
            // gambar ulang halaman agar ketikan email tidak terganggu.
        }
        for (Runnable r : new ArrayList<>(dyn)) r.run();
    }

    // ------------------------------------------------------------------
    // Pembantu tampilan kecil
    // ------------------------------------------------------------------

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable roundedStroke(int fill, int stroke, float radiusDp) {
        GradientDrawable d = rounded(fill, radiusDp);
        d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }

    private TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text == null ? "" : text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0f, 1.15f);
        return t;
    }

    private TextView body(LinearLayout parent, String text) {
        TextView t = tv(text, 15f, theme.ink, false);
        parent.addView(t, lpWrap());
        return t;
    }

    private TextView small(LinearLayout parent, String text) {
        TextView t = tv(text, 13f, theme.muted, false);
        parent.addView(t, lpWrap());
        return t;
    }

    private TextView title(LinearLayout parent, String text) {
        TextView t = tv(text, 18f, theme.ink, true);
        parent.addView(t, lpWrap());
        return t;
    }

    private LinearLayout.LayoutParams lpWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void spacer(LinearLayout parent, int hDp) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(hDp)));
    }

    private LinearLayout rowOf(LinearLayout parent) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(r, lpWrap());
        return r;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(roundedStroke(theme.card, theme.line, 18f));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private Button btn(String text, boolean primary, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15f);
        b.setAllCaps(false);
        b.setMinHeight(dp(48));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        if (primary) {
            b.setTextColor(theme.onAccent);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setBackground(rounded(theme.accent, 14f));
        } else {
            b.setTextColor(theme.ink);
            b.setBackground(roundedStroke(theme.soft, theme.line, 14f));
        }
        if (listener != null) b.setOnClickListener(listener);
        return b;
    }

    private Button addBtn(LinearLayout parent, String text, boolean primary,
                          View.OnClickListener listener) {
        Button b = btn(text, primary, listener);
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        return b;
    }

    /** Pilihan segmented satu baris. */
    private void seg(LinearLayout parent, String[] labels, int selected, IntAction onPick) {
        LinearLayout r = rowOf(parent);
        LinearLayout.LayoutParams rlp = (LinearLayout.LayoutParams) r.getLayoutParams();
        rlp.topMargin = dp(8);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = btn(labels[i], i == selected, v -> onPick.run(idx));
            b.setTextSize(14f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            r.addView(b, lp);
        }
    }

    /** Baris label + tombol nyala/mati. */
    private void toggleRow(LinearLayout parent, String label, boolean on, IntAction onPick) {
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        TextView t = tv(label, 15f, theme.ink, false);
        r.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button b = btn(on ? "● Nyala" : "○ Mati", on, v -> onPick.run(on ? 0 : 1));
        b.setContentDescription(label + (on ? " nyala" : " mati"));
        r.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** Stepper angka dengan − / + dibatasi min..max. */
    private void stepper(LinearLayout parent, String label, int value, int min, int max,
                         IntAction onChange) {
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        TextView t = tv(label, 15f, theme.ink, false);
        r.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button minus = btn("−", false, v -> onChange.run(Math.max(min, value - 1)));
        minus.setContentDescription("Kurangi " + label);
        minus.setMinWidth(dp(52));
        r.addView(minus);
        TextView val = tv(String.valueOf(value), 17f, theme.ink, true);
        val.setGravity(Gravity.CENTER);
        val.setMinWidth(dp(52));
        r.addView(val);
        Button plus = btn("+", false, v -> onChange.run(Math.min(max, value + 1)));
        plus.setContentDescription("Tambah " + label);
        plus.setMinWidth(dp(52));
        r.addView(plus);
    }

    private EditText edit(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(15f);
        e.setTextColor(theme.ink);
        e.setHintTextColor(theme.muted);
        e.setInputType(inputType);
        e.setMinHeight(dp(48));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setBackground(roundedStroke(theme.soft, theme.line, 12f));
        return e;
    }

    /** Kepala halaman dengan tombol kembali ‹. */
    private void header(LinearLayout parent, String text) {
        LinearLayout r = rowOf(parent);
        Button back = btn("‹ Kembali", false, v -> render("jobs"));
        back.setContentDescription("Kembali ke Pekerjaan");
        r.addView(back);
        TextView t = tv(text, 20f, theme.ink, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(12);
        r.addView(t, lp);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private String fmtTime(long millis) {
        if (millis <= 0L) return "belum pernah";
        try {
            return new SimpleDateFormat("d MMM yyyy HH:mm", new Locale("in", "ID"))
                    .format(new Date(millis));
        } catch (Exception e) {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(millis));
        }
    }

    // Sapaan waktu + kutipan, romaji/arti mengikuti toggle.
    private void greetingBlock(LinearLayout parent, boolean compact) {
        String[] g = Quotes.greeting();
        if (g == null || g.length < 3) return;
        TextView jp = tv(g[0], compact ? 17f : 24f, theme.accentDark, true);
        parent.addView(jp, lpWrap());
        if (store.showRomaji() && !nz(g[1]).isEmpty()) small(parent, g[1]);
        if (store.showArti() && !nz(g[2]).isEmpty()) {
            TextView a = tv(g[2], compact ? 13f : 15f, theme.muted, false);
            parent.addView(a, lpWrap());
        }
    }

    private void quoteBlock(LinearLayout parent, boolean compact) {
        Quotes.Quote q = Quotes.at(store.quoteIndex());
        if (q == null) return;
        TextView jp = tv(q.jp, compact ? 14f : 17f, theme.ink, false);
        jp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(6);
        parent.addView(jp, lp);
        final TextView romaji = store.showRomaji() ? small(parent, nz(q.romaji)) : null;
        final TextView arti = store.showArti() ? small(parent, nz(q.arti)) : null;
        final int g = gen;
        dyn.add(() -> {
            if (g != gen) return;
            Quotes.Quote now = Quotes.at(store.quoteIndex());
            if (now == null) return;
            jp.setText(nz(now.jp));
            if (romaji != null) romaji.setText(nz(now.romaji));
            if (arti != null) arti.setText(nz(now.arti));
        });
    }

    // ------------------------------------------------------------------
    // Keadaan engine & izin bersama
    // ------------------------------------------------------------------

    private boolean engineRunning() {
        return EngineControl.isRunning() || store.engineActive();
    }

    private int engineJobNow() {
        int j = EngineControl.currentJob();
        return j != 0 ? j : store.engineJob();
    }

    private boolean enginePausedNow() {
        return EngineControl.isPaused() || store.enginePaused();
    }

    private String statusTextFor(int job) {
        String last = nz(store.lastStatus(job));
        if (engineRunning() && engineJobNow() == job) {
            String stage = nz(store.engineStage());
            String s = enginePausedNow() ? "Sedang kujeda, anata." : "Sedang kukerjakan, anata.";
            if (!stage.isEmpty()) s += " " + stage;
            return s;
        }
        return last.isEmpty() ? "Belum pernah kukerjakan." : last;
    }

    /** Baris status hidup yang diperbarui ticker. */
    private TextView liveStatus(LinearLayout parent, int job) {
        TextView t = tv(statusTextFor(job), 14f, theme.muted, false);
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(6);
        parent.addView(t, lp);
        final int g = gen;
        dyn.add(() -> { if (g == gen) t.setText(statusTextFor(job)); });
        return t;
    }

    /** Bila keadaan berjalan/jeda berubah, gambar ulang halaman sekali. */
    private void watchEngineFlip() {
        final int g = gen;
        final boolean wasRunning = engineRunning();
        final boolean wasPaused = enginePausedNow();
        dyn.add(() -> {
            if (g != gen) return;
            if (engineRunning() != wasRunning || enginePausedNow() != wasPaused) {
                render(page);
            }
        });
    }

    private void waitingCard(LinearLayout parent) {
        String msg = nz(store.waitingMessage());
        if (msg.isEmpty()) return;
        LinearLayout c = card(parent);
        title(c, "Aku menunggu keputusanmu, anata");
        body(c, msg);
        String sug = nz(store.waitingSuggestion());
        if (!sug.isEmpty()) small(c, "Saranku: " + sug);
    }

    /** Kartu keadaan clone dari catatan terakhir. */
    private void cloneStateCard(LinearLayout parent, String heading) {
        LinearLayout c = card(parent);
        title(c, heading);
        TreeSet<Integer> numbers = store.cloneNumbers();
        if (numbers == null) numbers = new TreeSet<>();
        TreeSet<Integer> gaps = CloneLogic.gaps(numbers);
        int next = CloneLogic.nextNumber(numbers);
        spacer(c, 4);
        body(c, store.cloneBasic()
                ? "VMOSCloud (basic) ada — hanya sumber salinan, tidak masuk target."
                : "VMOSCloud (basic) belum kutemukan.");
        body(c, "Nomor ada: " + (numbers.isEmpty()
                ? "belum ada" : CloneLogic.rangeText(numbers)));
        body(c, "Kosong: " + (gaps == null || gaps.isEmpty()
                ? "tidak ada" : CloneLogic.rangeText(gaps)));
        body(c, next > CloneLogic.AUTO_MAX
                ? "Berikutnya: sudah penuh sampai " + CloneLogic.AUTO_MAX + "."
                : "Berikutnya: VMOSCloud " + next + ".");
        small(c, "Terakhir kuperiksa: " + fmtTime(store.cloneCheckedAt()));
    }

    /** Log kecil dengan scroll internal di dalam halaman. */
    private void logBox(LinearLayout parent, int heightDp) {
        ScrollView sv = new ScrollView(this);
        sv.setBackground(roundedStroke(theme.soft, theme.line, 12f));
        sv.setNestedScrollingEnabled(true);
        TextView t = tv(logDisplayText(), 12.5f, theme.ink, false);
        t.setTypeface(Typeface.MONOSPACE);
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        sv.addView(t, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.topMargin = dp(8);
        parent.addView(sv, lp);
        sv.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN
                    || ev.getAction() == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            }
            return false;
        });
        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
        final int g = gen;
        final String[] last = {logDisplayText()};
        dyn.add(() -> {
            if (g != gen) return;
            String now = logDisplayText();
            if (!now.equals(last[0])) {
                last[0] = now;
                t.setText(now);
                sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    private String logDisplayText() {
        String text = nz(store.logText());
        return text.isEmpty() ? "Log masih kosong, anata." : text;
    }

    private void copyLog() {
        String text = nz(store.logText());
        if (text.trim().isEmpty()) {
            toast("Log masih kosong, anata. Belum ada yang kusalin.");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Log Tsuma 2", text));
        toast("Log sudah kusalin untukmu, anata.");
    }

    private void speedSeg(LinearLayout parent) {
        small(parent, "Kecepatanku:");
        seg(parent, new String[]{"Cepat", "Normal", "Lambat"}, store.speed(), idx -> {
            store.setSpeed(idx);
            render(page);
        });
    }

    /** Tombol Pause/Lanjut + Berhenti saat engine berjalan. */
    private boolean runningControls(LinearLayout parent, int job) {
        if (!engineRunning() || engineJobNow() != job) return false;
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(10);
        Button pause = btn(enginePausedNow() ? "Lanjut sayang" : "Jeda dulu", true, v -> {
            if (enginePausedNow()) EngineControl.resume(this);
            else EngineControl.pause(this);
            render(page);
        });
        r.addView(pause, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button stop = btn("Berhenti", false, v -> {
            EngineControl.stop(this);
            toast("Baik, aku berhenti, anata.");
            render(page);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(8);
        r.addView(stop, lp);
        return true;
    }

    /** Bimbingan jelas bila aksesibilitas mati; true bila boleh mulai. */
    private boolean checkA11yOrGuide() {
        if (EngineControl.isA11yConnected(this)) return true;
        new AlertDialog.Builder(this)
                .setTitle("Aksesibilitasku belum menyala, anata")
                .setMessage("Supaya aku bisa melihat layar Clone App dan menekan tombol "
                        + "yang benar, nyalakan dulu ya:\n\n"
                        + "1. Ketuk tombol di bawah.\n"
                        + "2. Buka Pengaturan > Aksesibilitas.\n"
                        + "3. Pilih Tsuma 2, lalu nyalakan.\n"
                        + "4. Kembali ke sini, aku siap menemanimu.")
                .setPositiveButton("Buka Pengaturan", (d, w) ->
                        EngineControl.openA11ySettings(this))
                .setNegativeButton("Nanti saja", null)
                .show();
        return false;
    }

    private boolean startScan(boolean forGate) {
        if (!checkA11yOrGuide()) return false;
        EngineControl.showPanel(this);
        if (forGate) {
            pendingGateCheckedAt = store.cloneCheckedAt();
            pendingGateStartedAt = System.currentTimeMillis();
            pendingGateSawRunning = false;
        }
        boolean ok = EngineControl.startScanOnly(this);
        if (ok) {
            if (forGate) pendingGate = true;
            toast("Kuperiksa dulu ya, anata.");
        } else {
            toast("Pemeriksaannya belum bisa jalan, anata.");
        }
        return ok;
    }

    // ------------------------------------------------------------------
    // Sambutan 4 langkah
    // ------------------------------------------------------------------

    private void finishWelcome() {
        store.setOnboarded(true);
        store.setPanelRequested(true);
        store.setPanelHidden(false);
        EngineControl.showPanel(this);
        render("jobs");
    }

    private void buildWelcome(LinearLayout parent) {
        // Indikator langkah + Lewati
        LinearLayout top = rowOf(parent);
        StringBuilder dots = new StringBuilder();
        for (int i = 0; i < 4; i++) dots.append(i == welcomeStep ? "●" : "○").append(' ');
        TextView dotTv = tv(dots.toString().trim(), 15f, theme.accent, false);
        dotTv.setContentDescription("Langkah " + (welcomeStep + 1) + " dari 4");
        top.addView(dotTv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button skip = btn("Lewati", false, v -> finishWelcome());
        top.addView(skip);

        spacer(parent, 14);
        switch (welcomeStep) {
            case 0: welcomeStep1(parent); break;
            case 1: welcomeStep2(parent); break;
            case 2: welcomeStep3(parent); break;
            default: welcomeStep4(parent); break;
        }
    }

    private void welcomeNext(LinearLayout parent, String label) {
        addBtn(parent, label, true, v -> {
            welcomeStep = Math.min(3, welcomeStep + 1);
            render("welcome");
        });
        if (welcomeStep > 0) {
            addBtn(parent, "‹ Kembali", false, v -> {
                welcomeStep--;
                render("welcome");
            });
        }
    }

    private void welcomeStep1(LinearLayout parent) {
        greetingBlock(parent, false);
        quoteBlock(parent, false);
        spacer(parent, 16);
        TextView t = tv("Selamat pulang, sayang. Aku Tsuma, istrimu yang menemanimu.",
                19f, theme.ink, true);
        parent.addView(t, lpWrap());
        spacer(parent, 8);
        body(parent, "Aku akan membantumu membuat dan membuka clone VMOSCloud "
                + "di Clone App, pelan-pelan dan hati-hati, sambil terus melapor padamu.");
        welcomeNext(parent, "Mulai menemani anata →");
    }

    private void welcomeStep2(LinearLayout parent) {
        title(parent, "Bahasa kita");
        spacer(parent, 6);
        body(parent, "Aku suka menyapamu dalam bahasa Jepang. Atur saja sesukamu, "
                + "anata — bisa diubah lagi kapan pun di Pengaturan.");
        LinearLayout c = card(parent);
        toggleRow(c, "Tampilkan romaji", store.showRomaji(), v -> {
            store.setShowRomaji(v == 1);
            render("welcome");
        });
        toggleRow(c, "Tampilkan arti", store.showArti(), v -> {
            store.setShowArti(v == 1);
            render("welcome");
        });
        LinearLayout ex = card(parent);
        small(ex, "Contohnya begini:");
        greetingBlock(ex, false);
        quoteBlock(ex, false);
        welcomeNext(parent, "Lanjut →");
    }

    private void welcomeStep3(LinearLayout parent) {
        title(parent, "Yang bisa kulakukan untukmu");
        spacer(parent, 6);
        body(parent, "Aku membuka aplikasi lewat sistem, mengenali halamannya, "
                + "menekan tombol yang benar, memverifikasi tiap tahap, dan "
                + "menyesuaikan cepat atau lambatnya untukmu. Kalau macet, aku "
                + "memulihkan diri dan melapor, tidak berhenti sendiri.");
        LinearLayout c1 = card(parent);
        title(c1, "Pekerjaan 1 — Membuat clone");
        body(c1, "Kubuatkan VMOSCloud bernomor di Clone App, otomatis sampai 40 "
                + "atau manual sesuai angka anata.");
        LinearLayout c2 = card(parent);
        title(c2, "Pekerjaan 2 — Masuk akun");
        body(c2, "Kubuka clone bernomor pilihanmu satu per satu dan kumasukkan "
                + "akun anata dengan email dan kata sandi yang anata tanam.");
        LinearLayout priv = card(parent);
        title(priv, "Soal privasi, jujur ya");
        body(priv, "Aksesibilitas membuatku bisa membaca layar Clone App dan "
                + "menekan tombol di sana — hanya untuk pekerjaan yang anata minta. "
                + "Aku bekerja offline, tanpa internet, dan tidak mengirim apa pun "
                + "ke mana pun. Kata sandi anata kusimpan terenkripsi di ponsel ini "
                + "saja, tidak pernah kutampilkan dan tidak kutulis di log.");
        welcomeNext(parent, "Lanjut →");
    }

    /** Baris checklist izin dengan status hidup. */
    private void permissionRow(LinearLayout parent, String label, String desc,
                               java.util.concurrent.Callable<Boolean> okCall,
                               String buttonLabel, View.OnClickListener action) {
        LinearLayout c = card(parent);
        LinearLayout r = rowOf(c);
        TextView t = tv(label, 16f, theme.ink, true);
        r.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView status = tv("", 14f, theme.accentDark, true);
        r.addView(status);
        small(c, desc);
        Runnable update = () -> {
            boolean ok;
            try { ok = Boolean.TRUE.equals(okCall.call()); }
            catch (Exception e) { ok = false; }
            status.setText(ok ? "✓ Aktif" : "Belum");
            status.setTextColor(ok ? theme.accentDark : theme.muted);
        };
        update.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) update.run(); });
        if (buttonLabel != null) addBtn(c, buttonLabel, false, action);
    }

    private void welcomeStep4(LinearLayout parent) {
        title(parent, "Terakhir, izinkan aku menemanimu");
        spacer(parent, 6);
        body(parent, "Tiga izin ini kubutuhkan supaya bisa bekerja dan melapor "
                + "padamu. Ketuk satu per satu ya, anata.");
        permissionRow(parent, "Panel melayang",
                "Bola kecilku melayang di atas aplikasi lain, supaya anata selalu "
                        + "bisa melihat keadaanku dan menghentikanku.",
                () -> EngineControl.canOverlay(this),
                "Izinkan panelku tampil",
                v -> EngineControl.openOverlaySettings(this));
        permissionRow(parent, "Aksesibilitas",
                "Mataku dan tanganku di Clone App: membaca layar dan menekan tombol "
                        + "yang benar untukmu.",
                () -> EngineControl.isA11yConnected(this),
                "Nyalakan Aksesibilitasku",
                v -> EngineControl.openA11ySettings(this));
        if (!EngineControl.isA11yConnected(this)) {
            LinearLayout guide = card(parent);
            small(guide, "Kalau belum menyala, begini caranya: buka Pengaturan > "
                    + "Aksesibilitas > Tsuma 2, lalu nyalakan. Sesudah itu kembali "
                    + "ke sini — statusnya akan berubah sendiri.");
        }
        permissionRow(parent, "Notifikasi",
                "Supaya kabar pentingku tetap sampai walau anata sedang di aplikasi lain.",
                this::notifOk, null, null);
        addBtn(parent, "Selesai, temani aku sayang", true, v -> finishWelcome());
        addBtn(parent, "‹ Kembali", false, v -> {
            welcomeStep = 2;
            render("welcome");
        });
    }

    // ------------------------------------------------------------------
    // Tab Pekerjaan
    // ------------------------------------------------------------------

    private void buildJobs(LinearLayout parent) {
        greetingBlock(parent, false);
        quoteBlock(parent, false);
        waitingCard(parent);

        LinearLayout c1 = card(parent);
        title(c1, "Pekerjaan 1 — Membuat clone");
        body(c1, "Kubuatkan VMOSCloud bernomor di Clone App, otomatis sampai 40 "
                + "atau manual sesuai angka anata.");
        liveStatus(c1, 1);
        addBtn(c1, "Buka Pekerjaan 1", true, v -> render("job1"));

        LinearLayout c2 = card(parent);
        title(c2, "Pekerjaan 2 — Masuk akun");
        body(c2, "Kubuka clone VMOSCloud bernomor pilihan anata satu per satu, "
                + "lalu kumasukkan akun anata di dalamnya.");
        liveStatus(c2, 2);
        addBtn(c2, "Buka Pekerjaan 2", true, v -> render("job2"));

        addBtn(parent, "Pengaturan", false, v -> render("settings"));
        watchEngineFlip();
    }

    // ------------------------------------------------------------------
    // Pekerjaan 1
    // ------------------------------------------------------------------

    private void buildJob1(LinearLayout parent) {
        header(parent, "Pekerjaan 1");
        spacer(parent, 6);
        greetingBlock(parent, true);
        waitingCard(parent);
        cloneStateCard(parent, "Keadaan clone terakhir");

        LinearLayout c = card(parent);
        title(c, "Cara kubuatkan");
        seg(c, new String[]{"Otomatis", "Manual"}, store.job1Manual() ? 1 : 0, idx -> {
            store.setJob1Manual(idx == 1);
            render("job1");
        });

        if (!store.job1Manual()) {
            spacer(c, 6);
            body(c, "Kuperiksa dulu clone yang sudah ada, lalu kubuatkan nomor "
                    + "berikutnya satu per satu dan kuverifikasi, sampai "
                    + CloneLogic.AUTO_MAX + ". Nomor yang kosong kuisi lebih dulu.");
        } else {
            int start = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.manualStart()));
            int end = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.manualEnd()));
            stepper(c, "Dari nomor", start, 1, CloneLogic.AUTO_MAX, v -> {
                store.setManual(v, Math.max(v, end));
                render("job1");
            });
            stepper(c, "Sampai nomor", end, 1, CloneLogic.AUTO_MAX, v -> {
                store.setManual(Math.min(start, v), v);
                render("job1");
            });
            TreeSet<Integer> numbers = store.cloneNumbers();
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    numbers == null ? new TreeSet<>() : numbers, start, end);
            spacer(c, 6);
            if (check != null && check.ok) {
                body(c, nz(check.message).isEmpty()
                        ? "Rentang ini aman, anata. Siap kubuatkan." : check.message);
            } else if (check != null) {
                LinearLayout warn = new LinearLayout(this);
                warn.setOrientation(LinearLayout.VERTICAL);
                warn.setPadding(dp(12), dp(10), dp(12), dp(10));
                warn.setBackground(roundedStroke(theme.soft, theme.accent, 12f));
                LinearLayout.LayoutParams wlp = lpWrap();
                wlp.topMargin = dp(4);
                c.addView(warn, wlp);
                TextView wt = tv("⚠ " + nz(check.message), 14.5f, theme.ink, false);
                warn.addView(wt, lpWrap());
                if (check.suggestedStart >= 1
                        && check.suggestedEnd >= check.suggestedStart
                        && check.suggestedEnd <= CloneLogic.AUTO_MAX) {
                    addBtn(warn, "Pakai saran: " + check.suggestedStart
                            + "–" + check.suggestedEnd, false, v -> {
                        store.setManual(check.suggestedStart, check.suggestedEnd);
                        render("job1");
                    });
                }
            }
        }

        spacer(c, 8);
        speedSeg(c);

        LinearLayout act = card(parent);
        title(act, "Status terakhir");
        liveStatus(act, 1);
        if (!runningControls(act, 1)) {
            addBtn(act, "Periksa clone dulu", false, v -> {
                if (startScan(false)) render("job1");
            });
            addBtn(act, "Mulai sayang", true, v -> startJob1());
        }
        small(act, "Log pekerjaanku:");
        logBox(act, 160);
        watchEngineFlip();
    }

    private void startJob1() {
        boolean manual = store.job1Manual();
        int start = store.manualStart();
        int end = store.manualEnd();
        if (manual) {
            TreeSet<Integer> numbers = store.cloneNumbers();
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    numbers == null ? new TreeSet<>() : numbers, start, end);
            if (check != null && !check.ok) {
                AlertDialog.Builder b = new AlertDialog.Builder(this)
                        .setTitle("Sebentar ya, anata")
                        .setMessage(nz(check.message))
                        .setNegativeButton("Tutup", null);
                if (check.suggestedStart >= 1
                        && check.suggestedEnd >= check.suggestedStart) {
                    b.setPositiveButton("Pakai saran " + check.suggestedStart
                            + "–" + check.suggestedEnd, (d, w) -> {
                        store.setManual(check.suggestedStart, check.suggestedEnd);
                        render("job1");
                    });
                }
                b.show();
                return;
            }
        }
        if (!checkA11yOrGuide()) return;
        EngineControl.showPanel(this);
        boolean ok = EngineControl.startJob1(this, manual, start, end, false);
        toast(ok ? "Baik sayang, mulai kubuatkan." : "Belum bisa mulai, anata.");
        render("job1");
    }

    // ------------------------------------------------------------------
    // Pekerjaan 2
    // ------------------------------------------------------------------

    private TreeSet<Integer> detected() {
        TreeSet<Integer> n = store.cloneNumbers();
        return n == null ? new TreeSet<>() : new TreeSet<>(n);
    }

    /** Nomor terpilih menurut mode aktif, urut, hanya yang terdeteksi. */
    private List<Integer> selectedJob2() {
        TreeSet<Integer> det = detected();
        List<Integer> out = new ArrayList<>();
        switch (store.job2Mode()) {
            case 0:
                if (det.contains(store.job2One())) out.add(store.job2One());
                break;
            case 1:
                for (int n : det) {
                    if (n >= store.job2From() && n <= store.job2To()) out.add(n);
                }
                break;
            case 2: {
                TreeSet<Integer> sel = store.job2Selected();
                if (sel != null) for (int n : sel) if (det.contains(n)) out.add(n);
                break;
            }
            default:
                out.addAll(det);
                break;
        }
        return out;
    }

    /** Kolom email satu nomor: tersimpan saat berubah, tanda ✓ siap. */
    private void emailRow(LinearLayout parent, int number) {
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        TextView label = tv("VMOSCloud " + number, 14f, theme.ink, true);
        label.setMinWidth(dp(104));
        r.addView(label);
        EditText e = edit("email nomor " + number,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        e.setText(nz(store.emailFor(number)));
        e.setSelection(e.getText().length());
        e.setContentDescription("Email untuk VMOSCloud " + number);
        r.addView(e, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView mark = tv("", 16f, theme.accentDark, true);
        mark.setMinWidth(dp(30));
        mark.setGravity(Gravity.CENTER);
        r.addView(mark);
        Runnable updateMark = () -> {
            boolean ok = CloneLogic.validEmail(e.getText().toString().trim());
            mark.setText(ok ? "✓" : "…");
            mark.setTextColor(ok ? theme.accentDark : theme.muted);
            mark.setContentDescription(ok ? "Email siap" : "Email belum siap");
        };
        updateMark.run();
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                store.setEmail(number, s.toString().trim());
                updateMark.run();
                if (refreshJob2Summary != null) refreshJob2Summary.run();
            }
        });
    }

    private void buildJob2(LinearLayout parent) {
        header(parent, "Pekerjaan 2");
        spacer(parent, 6);
        greetingBlock(parent, true);
        quoteBlock(parent, true);
        waitingCard(parent);
        cloneStateCard(parent, "Keadaan clone terakhir");
        small(parent, "Terakhir sinkron/periksa: " + fmtTime(store.cloneCheckedAt()));

        // --- Gerbang: pastikan catatan clone sesuai keadaan sebenarnya ---
        LinearLayout gate = card(parent);
        title(gate, "Sebelum mulai, pastikan dulu ya");
        int gateState = store.job2Gate();
        if (pendingGate) {
            body(gate, "Kuperiksa dulu ya, anata… pilihan nomornya kukunci sebentar "
                    + "sampai pemeriksaanku selesai.");
            liveStatus(gate, 2);
        } else if (gateState == 0) {
            body(gate, "Catatan clone di atas dari pemeriksaan terakhir. Kalau "
                    + "anata ragu, biar kuperiksa ulang langsung di Clone App. "
                    + "Kalau sudah yakin sesuai, ketuk Sudah sesuai.");
        } else {
            body(gate, gateState == 1
                    ? "Sudah kuperiksa ulang, anata. Catatannya segar."
                    : "Baik, anata bilang catatannya sudah sesuai.");
        }
        LinearLayout gr = rowOf(gate);
        ((LinearLayout.LayoutParams) gr.getLayoutParams()).topMargin = dp(10);
        Button recheck = btn("Periksa ulang", gateState == 0, v -> {
            if (startScan(true)) render("job2");
        });
        recheck.setEnabled(!pendingGate && !engineRunning());
        if (!recheck.isEnabled()) recheck.setAlpha(0.45f);
        gr.addView(recheck, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button fits = btn("Sudah sesuai", false, v -> {
            store.setJob2Gate(2);
            render("job2");
        });
        fits.setEnabled(!pendingGate);
        if (!fits.isEnabled()) fits.setAlpha(0.45f);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        flp.leftMargin = dp(8);
        gr.addView(fits, flp);

        // --- Empat pilihan, terkunci sampai gerbang terbuka ---
        LinearLayout pick = card(parent);
        title(pick, "Nomor mana yang kubuka, sayang?");
        boolean unlocked = gateState != 0 && !pendingGate;
        String[] modeLabels = {"Satu nomor", "Rentang", "Pilihan bebas", "Semua nomor"};
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout r = rowOf(pick);
            ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
            for (int col = 0; col < 2; col++) {
                int mode = rowIdx * 2 + col;
                Button b = btn(modeLabels[mode], unlocked && store.job2Mode() == mode,
                        v -> {
                            store.setJob2Mode(mode);
                            render("job2");
                        });
                b.setEnabled(unlocked);
                if (!unlocked) b.setAlpha(0.4f);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col == 1) lp.leftMargin = dp(8);
                r.addView(b, lp);
            }
        }
        if (!unlocked) {
            spacer(pick, 6);
            small(pick, pendingGate
                    ? "Tunggu pemeriksaanku selesai dulu ya, anata."
                    : "Pilihannya kukunci dulu — ketuk Periksa ulang atau "
                            + "Sudah sesuai di atas ya, anata.");
        } else {
            buildJob2ModeSection(pick);
        }

        buildPasswordCard(parent);
        buildJob2Summary(parent);
        watchEngineFlip();
    }

    private void buildJob2ModeSection(LinearLayout parent) {
        TreeSet<Integer> det = detected();
        spacer(parent, 8);
        switch (store.job2Mode()) {
            case 0: { // Satu nomor
                int one = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.job2One()));
                stepper(parent, "Nomor", one, 1, CloneLogic.AUTO_MAX, v -> {
                    store.setJob2One(v);
                    render("job2");
                });
                if (det.contains(one)) {
                    emailRow(parent, one);
                } else {
                    spacer(parent, 6);
                    body(parent, "Nomor " + one + " tidak kutemukan di catatan "
                            + "clone terakhir, anata. Mulainya kukunci dulu — "
                            + "pilih nomor yang ada, atau periksa ulang.");
                }
                break;
            }
            case 1: { // Rentang
                int from = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.job2From()));
                int to = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.job2To()));
                stepper(parent, "Dari nomor", from, 1, CloneLogic.AUTO_MAX, v -> {
                    store.setJob2Range(v, Math.max(v, to));
                    render("job2");
                });
                stepper(parent, "Sampai nomor", to, 1, CloneLogic.AUTO_MAX, v -> {
                    store.setJob2Range(Math.min(from, v), v);
                    render("job2");
                });
                List<Integer> inRange = new ArrayList<>();
                List<Integer> skipped = new ArrayList<>();
                for (int n = from; n <= to; n++) {
                    if (det.contains(n)) inRange.add(n); else skipped.add(n);
                }
                if (inRange.isEmpty()) {
                    spacer(parent, 6);
                    body(parent, "Tidak ada nomor terdeteksi di rentang ini, anata.");
                }
                for (int n : inRange) emailRow(parent, n);
                if (!skipped.isEmpty()) {
                    spacer(parent, 6);
                    small(parent, "Nomor " + CloneLogic.rangeText(new TreeSet<>(skipped))
                            + " tidak terdeteksi, kulewati ya.");
                }
                break;
            }
            case 2: { // Pilihan bebas (basic tidak tampil)
                if (det.isEmpty()) {
                    body(parent, "Belum ada nomor terdeteksi, anata. Periksa ulang dulu ya.");
                    break;
                }
                small(parent, "Ketuk nomor yang mau kubuka. Nomor kosong tidak bisa dipilih.");
                TreeSet<Integer> sel = store.job2Selected();
                if (sel == null) sel = new TreeSet<>();
                int highest = CloneLogic.highest(det);
                LinearLayout chipRow = null;
                for (int n = 1; n <= highest; n++) {
                    if ((n - 1) % 5 == 0) {
                        chipRow = rowOf(parent);
                        ((LinearLayout.LayoutParams) chipRow.getLayoutParams())
                                .topMargin = dp(6);
                    }
                    final int num = n;
                    boolean exists = det.contains(n);
                    boolean chosen = exists && sel.contains(n);
                    Button chip = btn(String.valueOf(n), chosen, v -> {
                        TreeSet<Integer> next = store.job2Selected();
                        if (next == null) next = new TreeSet<>();
                        if (next.contains(num)) next.remove(num); else next.add(num);
                        store.setJob2Selected(next);
                        render("job2");
                    });
                    chip.setContentDescription("VMOSCloud " + n
                            + (exists ? (chosen ? " terpilih" : "") : " kosong"));
                    if (!exists) {
                        chip.setEnabled(false);
                        chip.setAlpha(0.35f);
                        chip.setPaintFlags(chip.getPaintFlags()
                                | Paint.STRIKE_THRU_TEXT_FLAG);
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    if ((n - 1) % 5 != 0) lp.leftMargin = dp(6);
                    chipRow.addView(chip, lp);
                }
                List<Integer> chosenList = selectedJob2();
                if (chosenList.isEmpty()) {
                    spacer(parent, 6);
                    small(parent, "Belum ada nomor tercentang, anata.");
                }
                for (int n : chosenList) emailRow(parent, n);
                break;
            }
            default: { // Semua nomor: satu kolom email per baris
                List<Integer> all = new ArrayList<>(det);
                if (all.isEmpty()) {
                    body(parent, "Belum ada nomor terdeteksi, anata. Periksa ulang dulu ya.");
                    break;
                }
                small(parent, "Tulis satu email per baris, urut dari nomor terkecil ("
                        + CloneLogic.rangeText(det) + "). Kubagikan berurutan ya.");
                EditText bulk = edit("satu email per baris",
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                                | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
                bulk.setSingleLine(false);
                bulk.setMinLines(3);
                bulk.setGravity(Gravity.TOP | Gravity.START);
                bulk.setContentDescription("Daftar email, satu per baris");
                String draft = store.prefs().getString("job2Bulk", "");
                if (draft == null || draft.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (int n : all) {
                        String em = nz(store.emailFor(n));
                        if (!em.isEmpty()) {
                            if (sb.length() > 0) sb.append('\n');
                            sb.append(em);
                        }
                    }
                    draft = sb.toString();
                }
                bulk.setText(draft);
                LinearLayout.LayoutParams blp = lpWrap();
                blp.topMargin = dp(8);
                parent.addView(bulk, blp);
                TextView info = tv("", 13.5f, theme.muted, false);
                LinearLayout.LayoutParams ilp = lpWrap();
                ilp.topMargin = dp(6);
                parent.addView(info, ilp);
                Runnable updateBulk = () -> {
                    List<String> lines = bulkLines(bulk.getText().toString());
                    StringBuilder sb = new StringBuilder();
                    sb.append(lines.size()).append(" baris email untuk ")
                            .append(all.size()).append(" nomor.");
                    if (lines.size() < all.size()) {
                        sb.append(" Kurang ").append(all.size() - lines.size())
                                .append(" baris lagi, anata.");
                    } else if (lines.size() > all.size()) {
                        sb.append(" Kelebihan ").append(lines.size() - all.size())
                                .append(" baris — yang lebih tidak kupakai.");
                    } else {
                        sb.append(" Pas, sayang.");
                    }
                    int pairs = Math.min(lines.size(), all.size());
                    for (int i = 0; i < pairs; i++) {
                        sb.append('\n').append("VMOSCloud ").append(all.get(i))
                                .append(" → ").append(CloneLogic.maskEmail(lines.get(i)))
                                .append(CloneLogic.validEmail(lines.get(i)) ? " ✓" : " …");
                    }
                    info.setText(sb.toString());
                };
                updateBulk.run();
                bulk.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                    @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                    @Override public void afterTextChanged(Editable s) {
                        store.prefs().edit().putString("job2Bulk", s.toString()).apply();
                        List<String> lines = bulkLines(s.toString());
                        int pairs = Math.min(lines.size(), all.size());
                        for (int i = 0; i < pairs; i++) {
                            store.setEmail(all.get(i), lines.get(i));
                        }
                        updateBulk.run();
                        if (refreshJob2Summary != null) refreshJob2Summary.run();
                    }
                });
                break;
            }
        }
    }

    private List<String> bulkLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\n", -1)) {
            String t = line.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private void buildPasswordCard(LinearLayout parent) {
        LinearLayout c = card(parent);
        title(c, "Kata sandi akun anata");
        if (secret.hasPassword()) {
            body(c, "Sudah tertanam: " + nz(secret.masked()));
            small(c, "Kusimpan terenkripsi di ponsel ini saja. Tidak pernah "
                    + "kutampilkan utuh dan tidak kutulis di log.");
        } else {
            body(c, "Belum tertanam, anata.");
            small(c, "Tanam sekali di sini; kusimpan terenkripsi dan hanya "
                    + "kupakai saat masuk akun untukmu.");
        }
        EditText pw = edit(secret.hasPassword()
                        ? "kata sandi baru (kalau mau ganti)" : "kata sandi",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setContentDescription("Kolom kata sandi");
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(10);
        c.addView(pw, lp);
        addBtn(c, "Tanam kata sandi", true, v -> {
            String value = pw.getText().toString();
            if (value.isEmpty()) {
                toast("Kolomnya masih kosong, anata.");
                return;
            }
            secret.savePassword(value);
            pw.setText("");
            toast("Sudah kutanam dengan aman, sayang.");
            render("job2");
        });
        if (secret.hasPassword()) {
            addBtn(c, "Hapus kata sandi tertanam", false, v ->
                    new AlertDialog.Builder(this)
                            .setTitle("Hapus kata sandi?")
                            .setMessage("Kata sandi tertanam akan kuhapus dari "
                                    + "ponsel ini. Anata bisa menanam lagi kapan pun.")
                            .setPositiveButton("Hapus", (d, w) -> {
                                secret.clearPassword();
                                toast("Sudah kuhapus, anata.");
                                render("job2");
                            })
                            .setNegativeButton("Batal", null)
                            .show());
        }
    }

    private void buildJob2Summary(LinearLayout parent) {
        LinearLayout c = card(parent);
        title(c, "Ringkasan sebelum mulai");
        LinearLayout summaryBox = new LinearLayout(this);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(summaryBox, lpWrap());

        TextView progress = tv("", 13.5f, theme.muted, false);
        LinearLayout.LayoutParams plp = lpWrap();
        plp.topMargin = dp(8);
        c.addView(progress, plp);
        Runnable updateProgress = () -> {
            StringBuilder sb = new StringBuilder();
            for (int n : detected()) {
                String st = nz(store.job2Status(n));
                if (!st.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("VMOSCloud ").append(n).append(": ").append(st);
                }
            }
            progress.setText(sb.length() == 0 ? "" : "Kemajuan tiap nomor:\n" + sb);
        };
        updateProgress.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) updateProgress.run(); });

        liveStatus(c, 2);
        final Button[] startBtn = new Button[1];
        if (!runningControls(c, 2)) {
            startBtn[0] = addBtn(c, "Mulai sayang", true, v -> startJob2());
        }
        small(c, "Log pekerjaanku:");
        logBox(c, 160);

        refreshJob2Summary = () -> {
            summaryBox.removeAllViews();
            List<Integer> selected = selectedJob2();
            boolean gateOpen = store.job2Gate() != 0 && !pendingGate;
            List<Integer> notReady = new ArrayList<>();
            if (selected.isEmpty()) {
                small(summaryBox, "Belum ada nomor terpilih yang terdeteksi, anata.");
            } else {
                for (int n : selected) {
                    String em = nz(store.emailFor(n));
                    boolean ok = CloneLogic.validEmail(em);
                    if (!ok) notReady.add(n);
                    body(summaryBox, "VMOSCloud " + n + " → "
                            + (em.isEmpty() ? "(email belum diisi)"
                                    : CloneLogic.maskEmail(em))
                            + (ok ? " ✓ siap" : " … belum siap"));
                }
            }
            if (!notReady.isEmpty()) {
                small(summaryBox, "Yang belum siap: nomor "
                        + CloneLogic.rangeText(new TreeSet<>(notReady))
                        + " — emailnya perlu mengandung @ dan berakhir .com ya.");
            }
            if (!secret.hasPassword()) {
                small(summaryBox, "Kata sandinya belum tertanam, anata.");
            }
            if (!gateOpen) {
                small(summaryBox, "Gerbangnya belum terbuka — periksa ulang "
                        + "atau ketuk Sudah sesuai dulu ya.");
            }
            boolean bulkMismatch = store.job2Mode() == 3 && !selected.isEmpty()
                    && bulkLines(store.prefs().getString("job2Bulk", "")).size()
                            != selected.size();
            if (bulkMismatch) {
                small(summaryBox, "Jumlah baris emailnya belum sama dengan "
                        + "jumlah nomor, anata.");
            }
            boolean canStart = gateOpen && !selected.isEmpty()
                    && notReady.isEmpty() && secret.hasPassword() && !bulkMismatch;
            if (startBtn[0] != null) {
                startBtn[0].setEnabled(canStart);
                startBtn[0].setAlpha(canStart ? 1f : 0.45f);
            }
        };
        refreshJob2Summary.run();
    }

    private void startJob2() {
        List<Integer> selected = selectedJob2();
        if (selected.isEmpty() || store.job2Gate() == 0 || pendingGate) return;
        for (int n : selected) {
            if (!CloneLogic.validEmail(nz(store.emailFor(n)))) {
                toast("Email nomor " + n + " belum siap, anata.");
                return;
            }
        }
        if (!secret.hasPassword()) {
            toast("Tanam kata sandinya dulu ya, sayang.");
            return;
        }
        if (!checkA11yOrGuide()) return;
        EngineControl.showPanel(this);
        boolean ok = EngineControl.startJob2(this, selected);
        toast(ok ? "Baik sayang, kubukakan satu per satu." : "Belum bisa mulai, anata.");
        render("job2");
    }

    // ------------------------------------------------------------------
    // Tab Clone
    // ------------------------------------------------------------------

    private void buildClone(LinearLayout parent) {
        TextView h = tv("Clone kita", 20f, theme.ink, true);
        parent.addView(h, lpWrap());
        spacer(parent, 4);
        small(parent, "Catatan bersama tentang clone di Clone App. Yang basic "
                + "hanya sumber salinan — tidak pernah masuk target pekerjaan.");
        cloneStateCard(parent, "Keadaan terakhir");

        LinearLayout c = card(parent);
        title(c, "Per nomor");
        TreeSet<Integer> det = detected();
        if (det.isEmpty()) {
            body(c, "Belum ada nomor terdeteksi, anata.");
        } else {
            for (int n : det) {
                String st = nz(store.job2Status(n));
                String em = nz(store.emailFor(n));
                body(c, "VMOSCloud " + n
                        + (st.isEmpty() ? "" : " — " + st)
                        + (em.isEmpty() ? " — email belum diisi"
                                : " — " + CloneLogic.maskEmail(em)));
            }
        }
        liveStatus(c, 2);
        addBtn(c, "Periksa ulang", false, v -> {
            if (startScan(false)) render("clone");
        });
        watchEngineFlip();
    }

    // ------------------------------------------------------------------
    // Tab Catatan
    // ------------------------------------------------------------------

    private void buildNotes(LinearLayout parent) {
        TextView h = tv("Catatan untukku", 20f, theme.ink, true);
        parent.addView(h, lpWrap());
        spacer(parent, 4);
        small(parent, "Tulis apa saja di sini, anata. Kusimpan di ponsel ini saja.");

        LinearLayout c = card(parent);
        EditText input = edit("tulis catatanmu…",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(false);
        input.setMinLines(2);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setText(noteDraft);
        input.setSelection(input.getText().length());
        input.setContentDescription("Kolom catatan baru");
        c.addView(input, lpWrap());
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void afterTextChanged(Editable s) { noteDraft = s.toString(); }
        });
        addBtn(c, "Simpan catatan", true, v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                toast("Catatannya masih kosong, anata.");
                return;
            }
            store.addNote(text);
            noteDraft = "";
            toast("Sudah kusimpan, sayang.");
            render("notes");
        });

        List<String> notes = store.notes();
        if (notes == null || notes.isEmpty()) {
            spacer(parent, 14);
            body(parent, "Belum ada catatan, anata.");
            return;
        }
        for (int i = 0; i < notes.size(); i++) {
            final int idx = i;
            LinearLayout nc = card(parent);
            body(nc, nz(notes.get(i)));
            addBtn(nc, "Hapus catatan ini", false, v -> {
                store.deleteNote(idx);
                toast("Catatannya sudah kuhapus, anata.");
                render("notes");
            });
        }
    }

    // ------------------------------------------------------------------
    // Tab Riwayat
    // ------------------------------------------------------------------

    private void buildHistory(LinearLayout parent) {
        TextView h = tv("Riwayat kita", 20f, theme.ink, true);
        parent.addView(h, lpWrap());
        seg(parent, new String[]{"Semua", "Pekerjaan 1", "Pekerjaan 2"},
                historyFilter, idx -> {
                    historyFilter = idx;
                    render("history");
                });

        LinearLayout tools = card(parent);
        addBtn(tools, "Salin log", false, v -> copyLog());
        addBtn(tools, showFullLog ? "Sembunyikan log" : "Lihat log", false, v -> {
            showFullLog = !showFullLog;
            render("history");
        });
        if (showFullLog) logBox(tools, 320);

        List<String[]> history = store.history();
        int shown = 0;
        if (history != null) {
            for (String[] row : history) {
                if (row == null || row.length < 3) continue;
                int job = parseIntSafe(row[0]);
                if (historyFilter != 0 && job != historyFilter) continue;
                shown++;
                LinearLayout c = card(parent);
                small(c, (job == 1 ? "Pekerjaan 1" : job == 2 ? "Pekerjaan 2" : "Tsuma")
                        + " • " + fmtTime(parseLongSafe(row[1])));
                body(c, nz(row[2]));
            }
        }
        if (shown == 0) {
            spacer(parent, 14);
            body(parent, "Belum ada riwayat, anata");
        }
    }

    private int parseIntSafe(String s) {
        try { return Integer.parseInt(nz(s).trim()); } catch (Exception e) { return 0; }
    }

    private long parseLongSafe(String s) {
        try { return Long.parseLong(nz(s).trim()); } catch (Exception e) { return 0L; }
    }

    // ------------------------------------------------------------------
    // Pengaturan
    // ------------------------------------------------------------------

    private String versionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null || v.isEmpty() ? "2.0" : v;
        } catch (Exception e) {
            return "2.0";
        }
    }

    private void buildSettings(LinearLayout parent) {
        header(parent, "Pengaturan");
        spacer(parent, 6);
        greetingBlock(parent, true);

        LinearLayout look = card(parent);
        title(look, "Tampilanku");
        small(look, "Tema:");
        seg(look, new String[]{"Siang", "Malam"}, store.night() ? 1 : 0, idx -> {
            store.setNight(idx == 1);
            theme = new Theme(store.night());
            buildRoot();
            render("settings");
        });
        toggleRow(look, "Tampilkan romaji", store.showRomaji(), v -> {
            store.setShowRomaji(v == 1);
            render("settings");
        });
        toggleRow(look, "Tampilkan arti", store.showArti(), v -> {
            store.setShowArti(v == 1);
            render("settings");
        });
        quoteBlock(look, true);
        addBtn(look, "Ganti kata-kata", false, v -> {
            store.setQuoteIndex(store.quoteIndex() + 1);
            lastQuoteAt = System.currentTimeMillis();
            render("settings");
        });

        LinearLayout pace = card(parent);
        title(pace, "Kecepatanku");
        speedSeg(pace);
        small(pace, "Cepat untuk yang sudah yakin, Normal untuk sehari-hari. "
                + "Lambat hanya menambah jeda di antara tahap untuk pengujian — "
                + "pekerjaannya tetap sama, hanya lebih pelan.");

        LinearLayout panel = card(parent);
        title(panel, "Panel melayang");
        TextView panelStatus = tv("", 14f, theme.muted, false);
        panel.addView(panelStatus, lpWrap());
        Runnable updatePanel = () -> panelStatus.setText(EngineControl.canOverlay(this)
                ? (store.panelHidden()
                        ? "Izinnya aktif, tapi bolaku sedang kusembunyikan."
                        : "Izinnya aktif, bolaku siap menemani.")
                : "Belum diizinkan tampil di atas aplikasi lain, anata.");
        updatePanel.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) updatePanel.run(); });
        if (!EngineControl.canOverlay(this)) {
            addBtn(panel, "Izinkan panelku tampil", false,
                    v -> EngineControl.openOverlaySettings(this));
        }
        LinearLayout pr = rowOf(panel);
        ((LinearLayout.LayoutParams) pr.getLayoutParams()).topMargin = dp(10);
        Button show = btn("Munculkan", true, v -> {
            store.setPanelRequested(true);
            store.setPanelHidden(false);
            EngineControl.showPanel(this);
            toast("Aku di sini, anata.");
            render("settings");
        });
        pr.addView(show, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button hide = btn("Sembunyikan", false, v -> {
            store.setPanelHidden(true);
            EngineControl.hidePanel(this);
            render("settings");
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hlp.leftMargin = dp(8);
        pr.addView(hide, hlp);

        LinearLayout access = card(parent);
        title(access, "Aksesibilitas");
        TextView a11yStatus = tv("", 14f, theme.muted, false);
        access.addView(a11yStatus, lpWrap());
        Runnable updateA11y = () -> a11yStatus.setText(
                EngineControl.isA11yConnected(this)
                        ? "✓ Aktif — aku bisa melihat dan membantu di Clone App."
                        : "Belum menyala, anata. Tanpa ini aku tidak bisa bekerja.");
        updateA11y.run();
        dyn.add(() -> { if (g == gen) updateA11y.run(); });
        small(access, "Caranya: Pengaturan > Aksesibilitas > Tsuma 2, lalu nyalakan.");
        addBtn(access, "Buka Pengaturan Aksesibilitas", false,
                v -> EngineControl.openA11ySettings(this));

        LinearLayout notif = card(parent);
        title(notif, "Notifikasi");
        body(notif, notifOk()
                ? "✓ Aktif — kabarku bisa sampai padamu."
                : "Belum diizinkan, anata.");
        if (!notifOk() && Build.VERSION.SDK_INT >= 33) {
            addBtn(notif, "Izinkan notifikasi", false, v ->
                    requestPermissions(new String[]{
                            Manifest.permission.POST_NOTIFICATIONS}, 7));
        }

        LinearLayout misc = card(parent);
        title(misc, "Lainnya");
        addBtn(misc, "Sambut aku lagi dari awal", false, v -> {
            welcomeStep = 0;
            render("welcome");
        });
        small(misc, "Log pekerjaanku:");
        logBox(misc, 160);
        addBtn(misc, "Salin log", false, v -> copyLog());

        LinearLayout about = card(parent);
        title(about, "Tentang Tsuma 2");
        body(about, "Tsuma 2 versi " + versionName());
        small(about, "Istrimu yang menemanimu membuat dan membuka clone VMOSCloud "
                + "di Clone App — offline, hati-hati, dan selalu melapor padamu, anata.");
    }
}
