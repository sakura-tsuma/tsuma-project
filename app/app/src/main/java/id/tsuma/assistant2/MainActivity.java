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
import android.graphics.Rect;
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
import android.view.WindowManager;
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
    private SakuraView sakura;
    private ScrollView scroll;
    private LinearLayout content;
    private LinearLayout tabBar;
    private LinearLayout welcomeFooter;
    private LinearLayout engineFooter;
    private Button enginePauseBtn;
    private boolean engineControlTouching = false;
    private boolean job1DetailExpanded = false;
    private boolean job1LogExpanded = false;
    private boolean job2PasswordExpanded = false;
    private boolean job2DetailExpanded = false;
    private boolean job2LogExpanded = false;
    private Button engineStopBtn;
    private TextView engineFooterStatus;
    private int lastWelcomeStepRendered = -1;
    private String lastWelcomeFooterKey = "";
    private int bottomInsetPx = 0;
    private String lastPageForQuote = "";

    private String page = "jobs";
    private int welcomeStep = 0;
    private int historyFilter = 0; // 0 semua, 1 pekerjaan 1, 2 pekerjaan 2
    private boolean showFullLog = false;
    private String noteDraft = "";
    private String job2PasswordDraft = "";
    private boolean welcomeQuoteShown = false;
    /**
     * Penanda proses: true sesudah sambutan ditampilkan dalam proses ini.
     * Force-stop (dan kematian proses lain) mengosongkannya, jadi bukaan
     * berikutnya mulai dari 4 halaman pembuka. Android tidak menyediakan
     * API untuk membedakan force-stop dari kematian proses biasa.
     */
    private static boolean processWelcomeShown = false;
    private String pendingScreenAfterWelcome = null;
    private boolean resumed = false;
    private long quoteDueAt = 0L;
    private String lastTabKey = "";
    private static final long JOB2_GATE_TTL_MS = 30L * 60L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> dyn = new ArrayList<>();
    private int gen = 0;
    private int tickCounter = 0;
    private long lastQuoteAt = 0L;
    private Runnable refreshJob2Summary;
    private LinearLayout job2PickCard;
    private boolean scrollJob2ToPick = false;
    /** Render penuh tidak boleh mengganti tombol di antara DOWN dan UP. */
    private boolean userTouching = false;
    private String pendingRenderPage = null;
    private Button job2ApplyRangeButton;
    private long job2ApplyDownTime = -1L;
    private long job2ApplyHandledDownTime = -1L;
    private String job2ApplySource = "klik/aksesibilitas";

    // Gerbang Pekerjaan 2: menunggu scan "Periksa ulang" benar-benar selesai.
    private String lastResumeSignature = "";

    private final Runnable resumeSakuraAfterScroll = () -> {
        if (sakura != null) sakura.setScrollPaused(false);
    };

    private final Runnable refreshSummaryDebounced = () -> {
        if (refreshJob2Summary != null) refreshJob2Summary.run();
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            tick();
            handler.postDelayed(this, 1000L);
        }
    };

    /**
     * Kutipan utama v1: maju tepat tiap 60 detik hanya selama halaman
     * utama tab Pekerjaan terbuka dan Activity resumed. Timer dijadwal
     * ulang dari nol tiap masuk halaman itu, bukan dihitung dari latar.
     */
    private final Runnable quoteTimer = new Runnable() {
        @Override public void run() {
            if (!resumed || !"jobs".equals(page)) return;
            store.setQuoteMain(store.quoteMain() + 1);
            store.setQuoteIndex(store.quoteMain());
            lastQuoteAt = System.currentTimeMillis();
            for (Runnable r : new ArrayList<>(dyn)) r.run();
            scheduleQuoteTimer();
        }
    };

    private void scheduleQuoteTimer() {
        if (!resumed || !"jobs".equals(page)) {
            handler.removeCallbacks(quoteTimer);
            lastPageForQuote = page;
            return;
        }
        // Render ulang halaman Pekerjaan yang sama tidak me-reset menit
        // kutipan; hanya transisi masuk halaman yang memulai dari nol.
        if ("jobs".equals(lastPageForQuote)
                && quoteDueAt > System.currentTimeMillis()) {
            // onPause menghapus callback; resume harus memasangnya lagi
            // untuk sisa menit yang sama, bukan membiarkan timer mati.
            handler.removeCallbacks(quoteTimer);
            handler.postDelayed(quoteTimer,
                    Math.max(0L, quoteDueAt - System.currentTimeMillis()));
            return;
        }
        lastPageForQuote = page;
        handler.removeCallbacks(quoteTimer);
        quoteDueAt = System.currentTimeMillis() + 60000L;
        handler.postDelayed(quoteTimer, 60000L);
    }

    /** Status/nav bar mengikuti tema terpilih, bukan selalu krem siang. */
    private void applyWindowTheme() {
        try {
            getWindow().setStatusBarColor(theme.bg);
            getWindow().setNavigationBarColor(theme.bg);
            int flags = getWindow().getDecorView().getSystemUiVisibility();
            if (theme.night) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------
    // Siklus hidup
    // ------------------------------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        secret = new SecretStore(this);
        theme = new Theme(store.night());
        applyWindowTheme();
        lastQuoteAt = System.currentTimeMillis();
        if (savedInstanceState != null) {
            page = savedInstanceState.getString("page", page);
            welcomeStep = savedInstanceState.getInt("welcomeStep", 0);
            historyFilter = savedInstanceState.getInt("historyFilter", 0);
            welcomeQuoteShown = savedInstanceState.getBoolean("welcomeQuoteShown", false);
            noteDraft = savedInstanceState.getString("noteDraft", "");
        }
        buildRoot();
        handleIntent(getIntent(), savedInstanceState == null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent, false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        clearSensitiveClipboardIfPending();
        EngineControl.reconcileStaleEngine(this);
        EngineControl.setOwnAppForeground(this, true);
        if (sakura != null && !"welcome".equals(page)) sakura.start();
        // Kembali dari Clone App/Pengaturan dalam proses yang sama tidak
        // mengulang sambutan. Render ulang hanya bila keadaan yang
        // memengaruhi halaman berubah, agar draft/fokus/scroll tidak hilang.
        String signature = resumeSignature();
        if (!signature.equals(lastResumeSignature)
                || content.getChildCount() == 0) {
            lastResumeSignature = signature;
            render(page);
        }
        handler.removeCallbacks(ticker);
        handler.postDelayed(ticker, 1000L);
        scheduleQuoteTimer();
    }

    private String resumeSignature() {
        return page + "|" + welcomeStep + "|" + store.night() + "|"
                + store.showRomaji() + "|" + store.showArti() + "|"
                + EngineControl.a11yState(this) + "|" + EngineControl.canOverlay(this)
                + "|" + notifOk() + "|" + engineSignature() + "|"
                + effectiveJob2Gate() + "|" + store.cloneRevision();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (sakura == null) return;
        if (hasFocus && resumed && !"welcome".equals(page)) sakura.start();
        else sakura.stop();
    }

    protected void onPause() {
        resumed = false;
        handler.removeCallbacks(ticker);
        handler.removeCallbacks(quoteTimer);
        if (sakura != null) sakura.stop();
        EngineControl.setOwnAppForeground(this, false);
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString("page", page);
        outState.putInt("welcomeStep", welcomeStep);
        outState.putInt("historyFilter", historyFilter);
        outState.putBoolean("welcomeQuoteShown", welcomeQuoteShown);
        outState.putString("noteDraft", noteDraft);
    }

    @Override
    public void onBackPressed() {
        if ("welcome".equals(page) && welcomeStep > 0) {
            welcomeStep--;
            render("welcome");
        } else if ("log".equals(page)) {
            render("history");
        } else if ("job1".equals(page) || "job2".equals(page)
                || "settings".equals(page)) {
            render("jobs");
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            userTouching = true;
            job2ApplyDownTime = job2ApplyButtonContains(event)
                    ? event.getDownTime() : -1L;
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP) {
            // Fallback exact: ScrollView dapat mengintersep UP sesudah
            // DOWN di tombol. Activity tetap menerima UP; bila klik
            // normal belum menangani DOWN yang sama, terapkan sekali.
            boolean fallback = CloneLogic.job2ApplyFallbackClick(
                    job2ApplyDownTime == event.getDownTime()
                            && job2ApplyDownTime >= 0,
                    job2ApplyButtonContains(event),
                    job2ApplyHandledDownTime == event.getDownTime());
            if (fallback && job2ApplyRangeButton != null
                    && job2ApplyRangeButton.isEnabled()) {
                job2ApplySource = "sentuh-fallback";
                job2ApplyRangeButton.performClick();
                handled = true;
            }
            job2ApplyDownTime = -1L;
        } else if (action == MotionEvent.ACTION_CANCEL) {
            job2ApplyDownTime = -1L;
        }
        if (action == MotionEvent.ACTION_UP
                || action == MotionEvent.ACTION_CANCEL) {
            userTouching = false;
            if (pendingRenderPage != null) {
                String target = pendingRenderPage;
                pendingRenderPage = null;
                handler.post(() -> render(target));
            }
        }
        return handled;
    }

    private boolean job2ApplyButtonContains(MotionEvent event) {
        Button b = job2ApplyRangeButton;
        if (b == null || !b.isShown() || !"job2".equals(page)) return false;
        Rect visible = new Rect();
        return b.getGlobalVisibleRect(visible)
                && visible.contains(Math.round(event.getRawX()),
                        Math.round(event.getRawY()));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 7) {
            store.prefs().edit().putBoolean("notifAsked", true).apply();
            render(page);
        }
    }

    private void handleIntent(Intent intent, boolean coldProcess) {
        String screen = intent == null ? null : intent.getStringExtra("screen");
        boolean coldLauncher = coldProcess && !processWelcomeShown
                && intent != null
                && Intent.ACTION_MAIN.equals(intent.getAction())
                && screen == null;
        if (!store.onboarded() || coldLauncher) {
            pendingScreenAfterWelcome = !store.onboarded() ? screen : null;
            // Bukaan launcher pada proses baru (termasuk sesudah force-stop;
            // Android tidak bisa membedakannya dari kematian proses lain)
            // selalu mulai dari sambutan. Intent eksplisit panel/notifikasi/
            // selesai pekerjaan tidak disela sambutan.
            processWelcomeShown = true;
            enterWelcome();
            return;
        }
        processWelcomeShown = true;
        if (screen == null) {
            // Rekreasi Activity (rotasi) mempertahankan halaman tersimpan.
            render(page == null ? "jobs" : page);
            return;
        }
        switch (screen) {
            case "welcome": enterWelcome(); break;
            case "job1": render("job1"); break;
            case "job2": render("job2"); break;
            case "settings": render("settings"); break;
            case "clone": render("clone"); break;
            case "notes": render("notes"); break;
            case "history": render("history"); break;
            case "log": render("log"); break;
            default: render("jobs"); break;
        }
    }

    /** Izin notifikasi hanya diminta dari ketukan user, bukan saat buka app. */
    private void askNotification() {
        if (Build.VERSION.SDK_INT < 33 || notifOk()) return;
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
        if (sakura != null) sakura.stop();
        bottomInsetPx = -1;
        lastWelcomeFooterKey = "";
        lastTabKey = "";
        root = new FrameLayout(this);
        root.setBackgroundColor(theme.bg);

        sakura = new SakuraView(this, store.night());
        root.addView(sakura, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setSmoothScrollingEnabled(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        // Sakura layar-penuh berhenti menggambar selama guliran/fling,
        // lalu lanjut saat diam: rupa v1 sama, frame scroll tidak berebut.
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (sakura == null) return;
            sakura.setScrollPaused(true);
            handler.removeCallbacks(resumeSakuraAfterScroll);
            handler.postDelayed(resumeSakuraAfterScroll, 140L);
        });
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        shell.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer mesin terpaku dan dibangun sekali: Pause/Berhenti tidak
        // pernah terpotong tab, bergeser, atau hilang karena render ticker.
        engineFooter = new LinearLayout(this);
        engineFooter.setOrientation(LinearLayout.HORIZONTAL);
        engineFooter.setGravity(Gravity.CENTER_VERTICAL);
        engineFooter.setPadding(dp(12), dp(8), dp(12), dp(8));
        engineFooter.setBackground(roundedStroke(theme.card, theme.line, 24f));
        engineFooterStatus = tv("", 12f, theme.muted, false);
        // Status footer penuh, tidak terpotong diam-diam.
        engineFooter.addView(engineFooterStatus, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        enginePauseBtn = btn("Pause", true, v -> {
            v.setEnabled(false);
            long runId = v.getTag() instanceof Long
                    ? (Long) v.getTag() : 0L;
            if ("Lanjut".equals(((Button) v).getText().toString())) {
                EngineControl.resume(this, "main-footer", runId);
            } else {
                EngineControl.pause(this, "main-footer", runId);
            }
            updateEngineFooter();
            render(page);
        });
        enginePauseBtn.setMinHeight(dp(52));
        enginePauseBtn.setContentDescription("Pause atau lanjut pekerjaan");
        LinearLayout.LayoutParams pauseLp = new LinearLayout.LayoutParams(
                dp(88), ViewGroup.LayoutParams.WRAP_CONTENT);
        pauseLp.leftMargin = dp(8);
        engineFooter.addView(enginePauseBtn, pauseLp);
        engineStopBtn = btn("Berhenti", false, v -> {
            v.setEnabled(false);
            long runId = v.getTag() instanceof Long
                    ? (Long) v.getTag() : 0L;
            boolean stopped = EngineControl.stop(this, "main-footer", runId);
            toast(stopped ? "Baik, aku berhenti, anata."
                    : "Berhenti belum terverifikasi, anata.");
            updateEngineFooter();
            render(page);
        });
        engineStopBtn.setMinHeight(dp(52));
        engineStopBtn.setContentDescription("Berhenti pekerjaan");
        View.OnTouchListener controlTouch = (v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                engineControlTouching = true;
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                engineControlTouching = false;
            }
            return false;
        };
        enginePauseBtn.setOnTouchListener(controlTouch);
        engineStopBtn.setOnTouchListener(controlTouch);
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                dp(96), ViewGroup.LayoutParams.WRAP_CONTENT);
        stopLp.leftMargin = dp(8);
        engineFooter.addView(engineStopBtn, stopLp);
        engineFooter.setVisibility(View.GONE);
        LinearLayout.LayoutParams engineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        engineLp.setMargins(dp(16), dp(8), dp(16), 0);
        shell.addView(engineFooter, engineLp);

        // Footer sambutan tetap di luar ScrollView dan di atas area
        // navigasi sistem: Berikutnya/Lewati tidak pernah tertutup tab,
        // gesture bar, atau posisi scroll langkah sebelumnya.
        welcomeFooter = new LinearLayout(this);
        welcomeFooter.setOrientation(LinearLayout.HORIZONTAL);
        welcomeFooter.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        welcomeFooter.setPadding(dp(18), dp(12), dp(18),
                dp(CloneLogic.welcomeFooterBottomPaddingDp(0)));
        welcomeFooter.setVisibility(View.GONE);
        shell.addView(welcomeFooter, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackground(rounded(theme.card, 999f));
        tabBar.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tabLp.setMargins(dp(16), dp(8), dp(16), dp(16));
        tabBar.setLayoutParams(tabLp);
        shell.addView(tabBar);

        root.addView(shell, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // Cloud dapat menggambar jendela sampai bawah nav/gesture bar.
        // Inset bawah diterapkan ke footer sambutan/tab hanya bila
        // berubah, agar CTA tidak pernah jatuh di zona navigasi.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = insets.getSystemWindowInsetBottom();
            if (bottom != bottomInsetPx) {
                bottomInsetPx = bottom;
                welcomeFooter.setPadding(dp(18), dp(12), dp(18),
                        dp(CloneLogic.welcomeFooterBottomPaddingDp(0)) + bottom);
                LinearLayout.LayoutParams lp =
                        (LinearLayout.LayoutParams) tabBar.getLayoutParams();
                lp.bottomMargin = dp(16) + bottom;
                tabBar.setLayoutParams(lp);
            }
            return insets;
        });
        setContentView(root);
    }

    private void render(String newPage) {
        boolean samePage = newPage.equals(page);
        int keepScroll = samePage && scroll != null ? scroll.getScrollY() : 0;
        if (!samePage && "job2".equals(newPage)) {
            scrollJob2ToPick = CloneLogic.shouldScrollJob2PickOnEnter(
                    effectiveJob2Gate(), engineRunning());
        }
        page = newPage;
        gen++;
        dyn.clear();
        refreshJob2Summary = null;
        job2ApplyRangeButton = null;
        job2ApplyDownTime = -1L;
        content.removeAllViews();
        int pad = "welcome".equals(page) ? dp(18) : dp(16);
        int padTop = "job1".equals(page) || "job2".equals(page)
                ? dp(10) : pad;
        content.setPadding(pad, padTop, pad,
                "welcome".equals(page) ? dp(12) : dp(32));
        switch (page) {
            case "welcome": buildWelcome(content); break;
            case "job1": buildJob1(content); break;
            case "job2": buildJob2(content); break;
            case "clone": buildClone(content); break;
            case "notes": buildNotes(content); break;
            case "history": buildHistory(content); break;
            case "settings": buildSettings(content); break;
            case "log": buildLog(content); break;
            default: buildJobs(content); break;
        }
        spacer(content, "welcome".equals(page) ? 8 : 24);
        buildWelcomeFooter();
        String tabKey = page + "|" + theme.night;
        if (!tabKey.equals(lastTabKey) || tabBar.getChildCount() == 0) {
            lastTabKey = tabKey;
            buildTabBar();
        }
        tabBar.setVisibility("welcome".equals(page) ? View.GONE : View.VISIBLE);
        updateEngineFooter();
        if (sakura != null) {
            boolean showSakura = !"welcome".equals(page);
            sakura.setVisibility(showSakura ? View.VISIBLE : View.GONE);
            if (showSakura) sakura.start(); else sakura.stop();
        }
        if ("job2".equals(page)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        lastResumeSignature = resumeSignature();
        scheduleQuoteTimer();
        boolean welcomeStepChanged = "welcome".equals(page)
                && welcomeStep != lastWelcomeStepRendered;
        if ("welcome".equals(page)) lastWelcomeStepRendered = welcomeStep;
        final int y = welcomeStepChanged ? 0 : keepScroll;
        if (y != scroll.getScrollY()) {
            scroll.post(() -> scroll.scrollTo(0, y));
        }
        if (scrollJob2ToPick && "job2".equals(page) && job2PickCard != null) {
            scrollJob2ToPick = false;
            final View target = job2PickCard;
            // Tunggu layout konten baru selesai; post biasa berjalan
            // sebelum kartu ter-layout (getTop masih 0) sehingga halaman
            // tampak tidak bergerak (temuan cloud 2.0.2).
            final int gScroll = gen;
            target.addOnLayoutChangeListener(
                    new View.OnLayoutChangeListener() {
                        @Override public void onLayoutChange(View v, int l,
                                int t, int r, int b, int ol, int ot,
                                int orr, int ob) {
                            if (v.getHeight() <= 0) return;
                            v.removeOnLayoutChangeListener(this);
                            if (gScroll != gen || !"job2".equals(page)) return;
                            scroll.smoothScrollTo(0,
                                    Math.max(0, v.getTop() - dp(12)));
                        }
                    });
        }
    }

    private void buildTabBar() {
        tabBar.removeAllViews();
        String[][] tabs = {
                {"jobs", "妻 Pekerjaan"},
                {"clone", "Clone"},
                {"notes", "Catatan"},
                {"history", "Riwayat"},
        };
        for (String[] t : tabs) {
            final String target = t[0];
            boolean active = target.equals(page)
                    || ("jobs".equals(target) && ("job1".equals(page) || "job2".equals(page)
                            || "settings".equals(page)));
            Button b = new Button(this);
            Theme.sharpen(b);
            b.setText(t[1]);
            b.setTextSize(12f);
            b.setAllCaps(false);
            b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            b.setTextColor(active ? theme.onAccent : theme.ink);
            b.setBackground(active ? rounded(theme.accent, 999f)
                    : roundedStroke(0x00000000, 0x00000000, 999f));
            b.setPadding(dp(4), dp(8), dp(4), dp(8));
            b.setMinHeight(0);
            b.setMinimumHeight(0);
            b.setContentDescription("Tab " + t[1]);
            b.setOnClickListener(v -> render(target));
            tabBar.addView(b, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    /** Footer mesin stabil: hanya visibility/label/enabled yang berubah. */
    private void updateEngineFooter() {
        if (engineFooter == null) return;
        boolean show = engineRunning();
        engineFooter.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        int job = Math.max(1, engineJobNow());
        setTextIfChanged(engineFooterStatus,
                "Pekerjaan " + job + " · " + statusTextFor(job));
        if (!engineControlTouching) {
            String pauseLabel = enginePausedNow() ? "Lanjut" : "Pause";
            if (!pauseLabel.equals(enginePauseBtn.getText().toString())) {
                enginePauseBtn.setText(pauseLabel);
            }
            long runId = store.engineRunId();
            enginePauseBtn.setTag(runId);
            engineStopBtn.setTag(runId);
        }
        enginePauseBtn.setContentDescription(enginePausedNow()
                ? "Lanjut pekerjaan" : "Pause pekerjaan");
        // Pause tersedia juga saat waiting, sama seperti teks/panel/
        // notifikasi; footer hanya tampil selama mesin berjalan.
        enginePauseBtn.setEnabled(
                CloneLogic.enginePauseFooterEnabled(engineRunning()));
        engineStopBtn.setEnabled(true);
    }

    /** Detik berkala: hanya update dinamis yang berubah di tempat. */
    private void tick() {
        if (!resumed) return;
        tickCounter++;
        // Sambutan tidak perlu memeriksa AppOps/Settings tiap detik;
        // onResume tetap refresh seketika, ticker cukup 2 detik agar
        // UI/dump punya celah idle yang bersih.
        if ("welcome".equals(page) && tickCounter % 2 == 1) return;
        // Ticker tidak pernah render penuh: render churn membunuh tap
        // Berhenti dan mencegah UiAutomator idle. Kembali dari Settings/
        // Clone App ditangani onResume/onNewIntent; selama halaman tampil
        // hanya teks dinamis dan footer mesin yang diperbarui di tempat.
        updateEngineFooter();
        for (Runnable r : new ArrayList<>(dyn)) r.run();
    }

    // ------------------------------------------------------------------
    // Pembantu tampilan kecil
    // ------------------------------------------------------------------

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** round() v1: selalu stroke tema 1px, bukan 1dp. */
    private GradientDrawable rounded(int fill, float radiusDp) {
        return roundedStroke(fill, theme.line, radiusDp);
    }

    private GradientDrawable roundedStroke(int fill, int stroke, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        d.setStroke(1, stroke);
        return d;
    }

    private TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        Theme.sharpen(t);
        t.setText(text == null ? "" : text);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView body(LinearLayout parent, String text) {
        TextView t = tv(text, 12.5f, theme.ink, false);
        parent.addView(t, lpWrap());
        return t;
    }

    private TextView small(LinearLayout parent, String text) {
        TextView t = tv(text, 12f, theme.muted, false);
        parent.addView(t, lpWrap());
        return t;
    }

    private TextView title(LinearLayout parent, String text) {
        TextView t = tv(text, 13f, theme.ink, true);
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
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(roundedStroke(theme.card, theme.line, 24f));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(10);
        parent.addView(c, lp);
        return c;
    }

    private Button btn(String text, boolean primary, View.OnClickListener listener) {
        Button b = new Button(this);
        Theme.sharpen(b);
        b.setText(text);
        b.setTextSize(13f);
        b.setAllCaps(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(16), dp(11), dp(16), dp(11));
        if (primary) {
            b.setTextColor(theme.onAccent);
            b.setBackground(rounded(theme.accent, 999f));
        } else {
            b.setTextColor(theme.ink);
            b.setBackground(roundedStroke(theme.card, theme.line, 999f));
        }
        if (listener != null) b.setOnClickListener(listener);
        return b;
    }

    private Button addBtn(LinearLayout parent, String text, boolean primary,
                          View.OnClickListener listener) {
        Button b = btn(text, primary, listener);
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(9);
        parent.addView(b, lp);
        return b;
    }

    /** Bola 妻 v1.2: lingkaran sejati persegi persis, bukan oval. */
    private View ballView(int diameterDp) {
        TsumaBallView ball = new TsumaBallView(
                this, diameterDp, theme.accent, theme.onAccent);
        ball.setLayoutParams(new LinearLayout.LayoutParams(
                dp(diameterDp), dp(diameterDp)));
        return ball;
    }

    /** Dialog sakura v1.2: kartu radius 26 dengan tombol pill. */
    private void sakuraDialog(String title, String message,
                              String[] options, IntAction onPick) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(rounded(theme.bg, 26f));
        TextView t = tv(title, 16f, theme.ink, true);
        box.addView(t, lpWrap());
        if (message != null && !message.isEmpty()) {
            TextView m = tv(message, 13f, theme.muted, false);
            m.setPadding(0, dp(8), 0, 0);
            box.addView(m, lpWrap());
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        if (options != null) {
            for (int i = 0; i < options.length; i++) {
                final int idx = i;
                addBtn(box, options[i], false, v -> {
                    dialog.dismiss();
                    if (onPick != null) onPick.run(idx);
                });
            }
        }
        addBtn(box, "Oke, Tsuma", true, v -> dialog.dismiss());
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(rounded(theme.bg, 26f));
        }
    }

    /** Konfirmasi rentang lebar: Batal primary/aman, Ya eksplisit. */
    private void sakuraConfirmDialog(String title, String message,
                                     String confirmLabel, Runnable onConfirm) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(18));
        box.setBackground(rounded(theme.bg, 26f));
        box.addView(tv(title, 16f, theme.ink, true), lpWrap());
        TextView m = tv(message, 13f, theme.muted, false);
        m.setPadding(0, dp(8), 0, 0);
        box.addView(m, lpWrap());
        AlertDialog dialog = new AlertDialog.Builder(this).setView(box).create();
        addBtn(box, confirmLabel, false, v -> {
            dialog.dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        addBtn(box, "Batal, Tsuma", true, v -> dialog.dismiss());
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(rounded(theme.bg, 26f));
        }
    }

    /** Pill toggle v1: aktif primary + ✓, tanpa render ulang halaman. */
    private void seg(LinearLayout parent, String[] labels, int selected, IntAction onPick) {
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        Button[] buttons = new Button[labels.length];
        int[] current = {selected};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = btn("", i == selected, null);
            buttons[i] = b;
            b.setOnClickListener(v -> {
                current[0] = idx;
                for (int j = 0; j < buttons.length; j++) {
                    stylePill(buttons[j], (j == idx ? "✓ " : "") + labels[j], j == idx);
                }
                onPick.run(idx);
            });
            stylePill(b, (i == selected ? "✓ " : "") + labels[i], i == selected);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(10);
            r.addView(b, lp);
        }
    }

    private void stylePill(Button b, String label, boolean primary) {
        if (!label.equals(b.getText().toString())) b.setText(label);
        String key = (primary ? "primary" : "secondary") + "|" + theme.night;
        if (!key.equals(b.getTag())) {
            b.setTag(key);
            b.setTextColor(primary ? theme.onAccent : theme.ink);
            b.setBackground(rounded(primary ? theme.accent : theme.card, 999f));
        }
    }

    /** Dua pill toggle bahasa seperti welcome v1. */
    private void toggleRow(LinearLayout parent, String label, boolean on, IntAction onPick) {
        // Dipertahankan untuk pemanggil lama; rupa sekarang pill v1.
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        boolean[] state = {on};
        Button b = btn("", on, null);
        stylePill(b, (on ? "✓ " : "") + label, on);
        b.setContentDescription(label + (on ? " nyala" : " mati"));
        b.setOnClickListener(v -> {
            state[0] = !state[0];
            stylePill(b, (state[0] ? "✓ " : "") + label, state[0]);
            b.setContentDescription(label + (state[0] ? " nyala" : " mati"));
            onPick.run(state[0] ? 1 : 0);
        });
        r.addView(b, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** numberColumn v1: kolom surface radius24, field 22sp, −/+ 44dp. */
    private LinearLayout numberColumn(String label, int value, int min, int max,
                                      IntAction onChange) {
        return numberColumn(label, value, min, max, onChange, false);
    }

    private LinearLayout numberColumn(String label, int value, int min, int max,
                                      IntAction onChange, boolean compact) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = compact ? 9 : 10;
        col.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        col.setBackground(roundedStroke(theme.surface, theme.line, 24f));
        TextView lab = tv(label, 12f, theme.muted, true);
        lab.setGravity(Gravity.CENTER);
        lab.setSingleLine(true);
        col.addView(lab, lpWrap());
        EditText field = new EditText(this);
        Theme.sharpen(field);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789"));
        field.setSingleLine(true);
        field.setGravity(Gravity.CENTER);
        field.setTextSize(compact ? 18f : 22f);
        field.setTextColor(theme.ink);
        field.setHintTextColor(theme.muted);
        field.setBackground(rounded(theme.card, 16f));
        field.setPadding(dp(8), dp(compact ? 6 : 10), dp(8),
                dp(compact ? 6 : 10));
        field.setMinHeight(dp(compact ? 42 : 56));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        field.setText(String.valueOf(value));
        field.setSelection(field.getText().length());
        field.setContentDescription(label);
        field.setTag("numberField");
        LinearLayout.LayoutParams flp = lpWrap();
        flp.topMargin = dp(compact ? 5 : 6);
        col.addView(field, flp);
        int[] current = {value};
        field.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus && !String.valueOf(current[0])
                    .equals(field.getText().toString())) {
                field.setText(String.valueOf(current[0]));
            }
        });
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence q, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence q, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable q) {
                try {
                    int v = Integer.parseInt(q.toString().trim());
                    if (v >= min && v <= max && v != current[0]) {
                        current[0] = v;
                        onChange.run(v);
                    }
                } catch (Exception ignored) { }
            }
        });
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = lpWrap();
        rlp.topMargin = dp(compact ? 6 : 7);
        row.setLayoutParams(rlp);
        Button minus = btn("−", false, null);
        minus.setTextSize(16f);
        minus.setContentDescription(label + " kurang satu");
        Button plus = btn("+", false, null);
        plus.setTextSize(16f);
        plus.setContentDescription(label + " tambah satu");
        minus.setOnClickListener(v -> {
            int next = Math.max(min, current[0] - 1);
            if (next != current[0]) {
                current[0] = next;
                field.setText(String.valueOf(next));
                field.setSelection(field.getText().length());
                onChange.run(next);
            }
        });
        plus.setOnClickListener(v -> {
            int next = Math.min(max, current[0] + 1);
            if (next != current[0]) {
                current[0] = next;
                field.setText(String.valueOf(next));
                field.setSelection(field.getText().length());
                onChange.run(next);
            }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                0, dp(compact ? 38 : 44), 1f);
        mlp.rightMargin = dp(10);
        row.addView(minus, mlp);
        row.addView(plus, new LinearLayout.LayoutParams(
                0, dp(compact ? 38 : 44), 1f));
        col.addView(row);
        return col;
    }

    /** Stepper lama kini memakai numberColumn v1, update di tempat. */
    private void stepper(LinearLayout parent, String label, int value, int min, int max,
                         IntAction onChange) {
        LinearLayout col = numberColumn(label, value, min, max, onChange);
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(8);
        parent.addView(col, lp);
    }

    private EditText edit(String hint, int inputType) {
        EditText e = new EditText(this);
        Theme.sharpen(e);
        e.setHint(hint);
        e.setTextSize(13.5f);
        e.setTextColor(theme.ink);
        e.setHintTextColor(theme.muted);
        e.setInputType(inputType);
        e.setMinHeight(dp(48));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        // v1: surface hanya kolom angka; kolom umum berlatar card.
        e.setBackground(rounded(theme.card, 16f));
        return e;
    }

    /** Teks kembali v1: 12sp bold accentInk, bukan pill. */
    private TextView backText(LinearLayout parent, String label, Runnable action) {
        TextView back = tv(label, 12f, theme.accentDark, true);
        back.setPadding(dp(4), dp(4), dp(4), dp(4));
        back.setClickable(true);
        back.setFocusable(true);
        back.setContentDescription(label);
        back.setOnClickListener(v -> action.run());
        parent.addView(back, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return back;
    }

    private void header(LinearLayout parent, String text) {
        backText(parent, "‹ Pulang ke halaman utama", () -> render("jobs"));
        TextView t = tv(text, 19f, theme.ink, true);
        t.setPadding(0, dp(8), 0, 0);
        parent.addView(t, lpWrap());
    }

    private TextView pageTitle(LinearLayout parent, String text, float size) {
        TextView t = tv(text, size, theme.ink, true);
        parent.addView(t, lpWrap());
        return t;
    }

    private TextView tabTitle(LinearLayout parent, String text) {
        return pageTitle(parent, text, 18f);
    }

    private void setTextIfChanged(TextView t, String text) {
        String value = text == null ? "" : text;
        if (!value.equals(t.getText().toString())) t.setText(value);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private String fmtTime(long millis) {
        if (millis <= 0L) return "belum pernah";
        try {
            return new SimpleDateFormat("dd/MM HH:mm", Locale.US)
                    .format(new Date(millis));
        } catch (Exception e) {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(millis));
        }
    }

    // Sapaan waktu + kutipan gaya addJp/addQuoteCard v1.2.
    private void addJp(LinearLayout parent, String jp, String romaji, String arti,
                       boolean center) {
        TextView j = tv(jp, 12f, theme.accentDark, false);
        if (center) j.setGravity(Gravity.CENTER);
        parent.addView(j, lpWrap());
        if (store.showRomaji() && !nz(romaji).isEmpty()) {
            TextView r = tv(romaji, 12f, theme.muted, false);
            if (center) r.setGravity(Gravity.CENTER);
            parent.addView(r, lpWrap());
        }
        if (store.showArti() && !nz(arti).isEmpty()) {
            TextView a = tv(arti, 12f, theme.ink, false);
            if (center) a.setGravity(Gravity.CENTER);
            parent.addView(a, lpWrap());
        }
    }

    private void greetingBlock(LinearLayout parent, boolean compact) {
        String[] g = Quotes.greeting();
        if (g == null || g.length < 3) return;
        addJp(parent, g[0], g[1], g[2], false);
    }

    private LinearLayout quoteCard(LinearLayout parent, Quotes.Quote q, String footer,
                                   boolean liveMain) {
        LinearLayout c = card(parent);
        if (q == null) return c;
        TextView jp = tv(q.jp, 12f, theme.accentDark, false);
        jp.setGravity(Gravity.CENTER);
        c.addView(jp, lpWrap());
        final TextView romaji = store.showRomaji()
                ? tv(nz(q.romaji), 12f, theme.muted, false) : null;
        if (romaji != null) {
            romaji.setGravity(Gravity.CENTER);
            c.addView(romaji, lpWrap());
        }
        final TextView arti = store.showArti()
                ? tv("\u201c" + nz(q.arti) + "\u201d", 13f, theme.ink, true) : null;
        if (arti != null) {
            arti.setGravity(Gravity.CENTER);
            arti.setPadding(0, dp(5), 0, 0);
            c.addView(arti, lpWrap());
        }
        if (footer != null && !footer.isEmpty()) {
            TextView f = tv(footer, 12f, theme.muted, false);
            f.setGravity(Gravity.CENTER);
            f.setPadding(0, dp(6), 0, 0);
            c.addView(f, lpWrap());
        }
        if (liveMain) {
            final int g = gen;
            final int[] shown = {store.quoteMain()};
            dyn.add(() -> {
                if (g != gen || shown[0] == store.quoteMain()) return;
                shown[0] = store.quoteMain();
                Quotes.Quote now = Quotes.at(shown[0]);
                if (now == null) return;
                setTextIfChanged(jp, nz(now.jp));
                if (romaji != null) setTextIfChanged(romaji, nz(now.romaji));
                if (arti != null) setTextIfChanged(arti, "\u201c" + nz(now.arti) + "\u201d");
            });
        }
        return c;
    }

    private void quoteBlock(LinearLayout parent, boolean compact) {
        quoteCard(parent, Quotes.at(store.quoteMain()),
                "Berganti tiap 1 menit selama halaman ini terbuka", true);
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
        // Termasuk waiting+paused agar footer menawarkan Lanjut.
        return store.engineActive() && store.enginePaused();
    }

    private boolean engineWaitingNow() {
        return EngineControl.isWaiting(this);
    }

    private String statusTextFor(int job) {
        String last = nz(store.lastStatus(job));
        if (engineRunning() && engineJobNow() == job) {
            if (engineWaitingNow()) {
                String waiting = nz(store.waitingMessage());
                return waiting.isEmpty() ? "Aku menunggu keputusanmu, anata." : waiting;
            }
            if (enginePausedNow()) return "Sedang kujeda, anata.";
            return last.isEmpty() ? "Sedang kukerjakan, anata." : last;
        }
        return last.isEmpty() ? "Belum pernah kukerjakan." : last;
    }

    /** Baris status hidup; setText hanya bila berubah. */
    private TextView liveStatus(LinearLayout parent, int job) {
        TextView t = tv(statusTextFor(job), 12f, theme.muted, false);
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(6);
        parent.addView(t, lp);
        final int g = gen;
        dyn.add(() -> { if (g == gen) setTextIfChanged(t, statusTextFor(job)); });
        return t;
    }

    /** Render ulang sekali hanya bila keadaan mesin/snapshot berubah. */
    private void watchEngineFlip() {
        final int g = gen;
        final String[] signature = {engineSignature()};
        final int[] gate = {effectiveJob2Gate()};
        dyn.add(() -> {
            if (g != gen) return;
            String now = engineSignature();
            if (!now.equals(signature[0])) {
                signature[0] = now;
                int gateNow = effectiveJob2Gate();
                if ("job2".equals(page) && gate[0] == 0 && gateNow != 0
                        && !engineRunning()) {
                    scrollJob2ToPick = true;
                }
                gate[0] = gateNow;
                if (userTouching) pendingRenderPage = page;
                else render(page);
            }
        });
    }

    private String engineSignature() {
        // Hanya transisi struktural. Waktu/sumber/status per nomor berubah
        // selama pekerjaan dan tidak boleh memicu render penuh tiap detik.
        return engineRunning() + "|" + enginePausedNow() + "|" + engineWaitingNow()
                + "|" + engineJobNow() + "|" + store.engineRunId() + "|"
                + store.stoppedRunId() + "|"
                + effectiveJob2Gate() + "|"
                + CloneLogic.waitingStructureToken(store.engineRunId(),
                        nz(store.waitingKind()), store.waitingAt(),
                        nz(store.waitingMessage()));
    }

    private void waitingCard(LinearLayout parent) {
        final long runId = store.engineRunId();
        final long waitingRevision = store.waitingAt();
        String msg = nz(store.waitingMessage());
        if (msg.isEmpty()) return;
        String kind = nz(store.waitingKind());
        LinearLayout c = card(parent);
        title(c, "Aku menunggu keputusanmu, anata");
        body(c, msg);
        if ("manual".equals(kind)) {
            String sug = nz(store.waitingSuggestion());
            if (!sug.isEmpty()) {
                int sugStart = store.waitingSuggestedStart();
                int sugEnd = store.waitingSuggestedEnd();
                String sugLabel = sugStart >= 1 && sugEnd >= sugStart
                        ? "Pakai saran " + (store.job1RangeManual()
                                ? "manual " : "otomatis ")
                                + sugStart + "–" + sugEnd + " ("
                                + CloneLogic.job1RangeCount(sugStart, sugEnd)
                                + " clone)"
                        : "Ikuti saran: " + sug;
                addBtn(c, sugLabel, true,
                        v -> { EngineControl.waitingChoice(this, "saran", "main-waiting", runId, waitingRevision); render(page); });
                addBtn(c, "Periksa ulang rentangku "
                                + store.job1RangeStart() + "–"
                                + store.job1RangeEnd(), false,
                        v -> { EngineControl.waitingChoice(this, "isianku", "main-waiting", runId, waitingRevision); render(page); });
            }
            EditText manual = edit("Isi manual: clone tertinggi yang benar",
                    InputType.TYPE_CLASS_NUMBER);
            manual.setContentDescription("Isi manual clone tertinggi yang benar");
            LinearLayout.LayoutParams mlp = lpWrap();
            mlp.topMargin = dp(8);
            c.addView(manual, mlp);
            addBtn(c, "Pakai isianku, Tsuma", false, v -> {
                EngineControl.waitingManualInput(this, manual.getText().toString(), "main-waiting", runId, waitingRevision);
                render(page);
            });
            addBtn(c, "Periksa ulang Clone App ya", false,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
        } else if ("fill-pass".equals(kind) || "captcha".equals(kind)
                || "code".equals(kind)) {
            addBtn(c, CloneLogic.waitingPrimaryChoiceLabel(kind), true,
                    v -> { EngineControl.waitingChoice(this, "lanjut", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Periksa ulang Clone App ya", false,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Lewati nomor ini", false,
                    v -> { EngineControl.waitingChoice(this, "lewati", "main-waiting", runId, waitingRevision); render(page); });
        } else if ("skip".equals(kind) || "verify-skip".equals(kind)) {
            addBtn(c, CloneLogic.waitingPrimaryChoiceLabel(kind), true,
                    v -> { EngineControl.waitingChoice(this, "lanjut", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Periksa ulang Clone App ya", false,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
        } else if ("verify-clone".equals(kind)) {
            addBtn(c, "Periksa ulang grid Clone App", true,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Buat ulang nomor ini", false,
                    v -> { EngineControl.waitingChoice(this, "lanjut", "main-waiting", runId, waitingRevision); render(page); });
        } else if ("verify".equals(kind)) {
            addBtn(c, "Periksa lagi ya, Tsuma", true,
                    v -> { EngineControl.waitingChoice(this, "lanjut", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Periksa ulang dari Clone App", false,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
        } else {
            addBtn(c, "Lanjut ya, anata", true,
                    v -> { EngineControl.waitingChoice(this, "lanjut", "main-waiting", runId, waitingRevision); render(page); });
            addBtn(c, "Periksa ulang Clone App ya", false,
                    v -> { EngineControl.waitingChoice(this, "periksa", "main-waiting", runId, waitingRevision); render(page); });
        }
        small(c, "Pause dan Berhenti ada di bilah tetap di bawah ya, anata.");
    }

    /**
     * Log v1 11sp. Area scroll internal dipertahankan sebagai perbaikan,
     * tetapi hanya mengambil sentuhan bila masih bisa bergulir searah;
     * sentuhan lain tetap menggulir halaman.
     */
    private void logBox(LinearLayout parent, int heightDp) {
        ScrollView sv = new ScrollView(this);
        sv.setBackground(rounded(theme.card, 18f));
        sv.setNestedScrollingEnabled(true);
        sv.setSmoothScrollingEnabled(true);
        sv.setVerticalScrollBarEnabled(false);
        TextView t = tv(logTailDisplayText(80), 12f, theme.ink, false);
        t.setPadding(dp(11), dp(9), dp(11), dp(9));
        sv.addView(t, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.topMargin = dp(8);
        parent.addView(sv, lp);
        final float[] downY = {0f};
        sv.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                downY[0] = ev.getY();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
            } else if (ev.getAction() == MotionEvent.ACTION_MOVE) {
                float dy = ev.getY() - downY[0];
                boolean can = dy < 0 ? sv.canScrollVertically(1)
                        : dy > 0 && sv.canScrollVertically(-1);
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(can);
                }
            } else if (ev.getAction() == MotionEvent.ACTION_UP
                    || ev.getAction() == MotionEvent.ACTION_CANCEL) {
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
            return false;
        });
        sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
        final int g = gen;
        final String[] last = {logTailDisplayText(80)};
        dyn.add(() -> {
            if (g != gen) return;
            String now = logTailDisplayText(80);
            if (!now.equals(last[0])) {
                boolean nearBottom = sv.getChildCount() == 0
                        || sv.getChildAt(0).getBottom()
                                - (sv.getHeight() + sv.getScrollY()) < dp(64);
                last[0] = now;
                t.setText(now);
                if (nearBottom) sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            }
        });
    }

    private String logTailDisplayText(int maxLines) {
        List<String> lines = store.logLines();
        if (lines == null || lines.isEmpty()) return "Belum ada catatan, anata.";
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, lines.size() - maxLines);
        for (int i = from; i < lines.size(); i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private String logDisplayText() {
        String text = nz(store.logText());
        return text.isEmpty() ? "Log masih kosong, anata." : text;
    }

    /**
     * Retry pembersihan clipboard sensitif saat foreground: akses
     * clipboard background dapat gagal, dan flag persisten hanya
     * dihapus sesudah clip terbukti bersih/terganti.
     */
    private void clearSensitiveClipboardIfPending() {
        try {
            if (store == null || !store.clipboardSensitivePending()) return;
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            ClipData current = cm.getPrimaryClip();
            if (current == null || current.getDescription() == null) return;
            CharSequence label = current.getDescription().getLabel();
            if (label == null) return;
            if ("tsuma-sensitive".contentEquals(label)) {
                if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
                else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            }
            store.setClipboardSensitivePending(false);
        } catch (Exception ignored) { }
    }

    /**
     * Bukti clipboard sensitif Tsuma sudah bersih: tidak ada flag
     * pending, atau clip terbaca bukan clip sensitif kita, atau
     * clip sensitif berhasil dibersihkan dan terbukti terganti.
     * Clip tak terbaca bukan bukti bersih.
     */
    private boolean sensitiveClipboardCleanProof() {
        try {
            if (store == null || !store.clipboardSensitivePending()) {
                return true;
            }
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            ClipData current = cm.getPrimaryClip();
            if (current == null || current.getDescription() == null) {
                return false;
            }
            CharSequence label = current.getDescription().getLabel();
            if (label == null) return false;
            if (!"tsuma-sensitive".contentEquals(label)) return true;
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
            else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            ClipData after = cm.getPrimaryClip();
            if (after == null || after.getDescription() == null) {
                return true;
            }
            CharSequence afterLabel = after.getDescription().getLabel();
            return afterLabel == null
                    || !"tsuma-sensitive".contentEquals(afterLabel);
        } catch (Exception ignored) {
            return false;
        }
    }

    private void copyLog() {
        String text = nz(store.logText());
        if (text.trim().isEmpty()) {
            toast("Lognya masih kosong, anata. Belum ada yang kusalin.");
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) {
            toast("Clipboard belum bisa kupakai, anata.");
            return;
        }
        try {
            ClipData clip = ClipData.newPlainText("Log Tsuma 2", text);
            if (Build.VERSION.SDK_INT >= 33) {
                android.os.PersistableBundle extras = new android.os.PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
            toast("Log sudah kusalin untukmu, anata.");
        } catch (Exception e) {
            toast("Log belum bisa kusalin, anata.");
        }
    }

    private void speedSeg(LinearLayout parent) {
        small(parent, "Kecepatanku:");
        seg(parent, new String[]{"Cepat", "Normal", "Lambat"}, store.speed(), idx -> {
            store.setSpeed(idx);
            render(page);
        });
    }

    /** Kontrol Pause/Berhenti hanya di footer mesin terpaku. */
    private boolean runningControls(LinearLayout parent, int job) {
        if (!engineRunning()) return false;
        if (engineJobNow() != job) {
            small(parent, "Pekerjaan " + engineJobNow()
                    + " sedang berjalan, anata. Selesaikan atau hentikan dulu ya.");
        } else {
            small(parent, "Pause dan Berhenti ada di bilah tetap di bawah ya, anata.");
        }
        return true;
    }

    /** Bimbingan jelas bila aksesibilitas belum terikat; true bila siap. */
    private boolean checkA11yOrGuide() {
        int state = EngineControl.a11yState(this);
        if (state == EngineControl.A11Y_BOUND) return true;
        String message = state == EngineControl.A11Y_ENABLED_NOT_BOUND
                ? "Aksesibilitas Tsuma 2 sudah menyala tetapi belum terhubung "
                        + "ke sistem, anata. Tunggu sebentar lalu coba lagi, "
                        + "atau matikan dan nyalakan lagi di Pengaturan > "
                        + "Aksesibilitas > Tsuma 2. Bila ada peringatan "
                        + "pengaturan terbatas, izinkan dulu untuk Tsuma 2."
                : "Supaya aku bisa melihat layar Clone App dan menekan tombol "
                        + "yang benar, nyalakan dulu ya:\n\n"
                        + "1. Ketuk tombol di bawah.\n"
                        + "2. Buka Pengaturan > Aksesibilitas.\n"
                        + "3. Pilih Tsuma 2, lalu nyalakan.\n"
                        + "4. Kembali ke sini, aku siap menemanimu.";
        sakuraDialog("Aksesibilitasku belum siap, anata", message,
                new String[]{"Buka Pengaturan Aksesibilitas"},
                idx -> EngineControl.openA11ySettings(this));
        return false;
    }

    private void setJob2Gate(int gate) {
        if (gate == 2) store.confirmJob2Gate();
        else store.setJob2Gate(gate);
    }

    /**
     * Gerbang terbuka oleh salah satu dari dua pilihan Joshua:
     * periksa ulang yang berhasil menyinkronkan snapshot (gate=1 di Store)
     * atau "Sudah sesuai" (gate=2). Keduanya berlaku 30 menit; sinkronisasi
     * clone yang lebih baru memperbarui gate, bukan membatalkannya.
     */
    private int effectiveJob2Gate() {
        int gate = store.job2Gate();
        if (gate == 0) return 0;
        long at = store.job2GateAt();
        long gateAgeMs = System.currentTimeMillis() - at;
        if (at <= 0 || gateAgeMs < 0 || gateAgeMs > JOB2_GATE_TTL_MS) {
            return 0;
        }
        return gate;
    }

    private boolean startScan(boolean forGate) {
        return startScan(forGate ? "job2" : page);
    }

    private boolean startScan(String origin) {
        if (!checkA11yOrGuide()) return false;
        EngineControl.showPanel(this);
        boolean ok = EngineControl.startScanOnly(this, origin);
        toast(ok ? "Kuperiksa dulu ya, anata. Selesai aku kembali ke halaman ini."
                : "Pemeriksaannya belum bisa jalan, anata.");
        return ok;
    }

    // ------------------------------------------------------------------
    // Sambutan 4 langkah
    // ------------------------------------------------------------------

    /** Satu pintu masuk sambutan: langkah dan kutipan sesi selalu segar. */
    private void enterWelcome() {
        welcomeStep = 0;
        welcomeQuoteShown = false;
        render("welcome");
    }

    private void finishWelcome() {
        boolean firstOnboarding = !store.onboarded();
        store.setOnboarded(true);
        if (firstOnboarding) {
            store.setPanelRequested(true);
            store.setPanelHidden(false);
            EngineControl.showPanel(this);
        }
        String target = pendingScreenAfterWelcome;
        pendingScreenAfterWelcome = null;
        if ("job1".equals(target) || "job2".equals(target)
                || "clone".equals(target) || "notes".equals(target)
                || "history".equals(target) || "settings".equals(target)) {
            render(target);
        } else {
            render("jobs");
        }
    }

    private void buildWelcome(LinearLayout parent) {
        LinearLayout top = rowOf(parent);
        StringBuilder dots = new StringBuilder();
        for (int i = 0; i < 4; i++) dots.append(i <= welcomeStep ? "●" : "○").append(' ');
        dots.append(welcomeStep + 1).append(" / 4");
        TextView dotTv = tv(dots.toString().trim(), 12f, theme.muted, false);
        dotTv.setContentDescription("Langkah " + (welcomeStep + 1) + " dari 4");
        top.addView(dotTv, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        switch (welcomeStep) {
            case 0: welcomeStep1(parent); break;
            case 1: welcomeStep2(parent); break;
            case 2: welcomeStep3(parent); break;
            default: welcomeStepReady(parent); break;
        }
    }

    /**
     * Footer sambutan tetap (bukan bagian scroll): Lewati di kiri dan
     * Berikutnya pill rata kanan selalu terlihat di atas navigasi pada
     * 720x1280, dapat diketuk jari maupun ADB di semua langkah.
     */
    private void buildWelcomeFooter() {
        if (welcomeFooter == null) return;
        if (!"welcome".equals(page)) {
            welcomeFooter.setVisibility(View.GONE);
            lastWelcomeFooterKey = "";
            return;
        }
        String key = welcomeStep + "|" + theme.night;
        if (key.equals(lastWelcomeFooterKey)
                && welcomeFooter.getChildCount() > 0) {
            welcomeFooter.setVisibility(View.VISIBLE);
            return;
        }
        lastWelcomeFooterKey = key;
        welcomeFooter.removeAllViews();
        welcomeFooter.setVisibility(View.VISIBLE);
        if (welcomeStep < 3) {
            Button skip = btn("Lewati", false, v -> finishWelcome());
            skip.setContentDescription("Lewati sambutan");
            skip.setMinHeight(dp(48));
            welcomeFooter.addView(skip, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            View gap = new View(this);
            welcomeFooter.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
        } else {
            View gap = new View(this);
            welcomeFooter.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
        }
        Button next = btn(welcomeStep >= 3
                ? "Mulai menemani anata →" : "Berikutnya →", true, null);
        next.setOnClickListener(v -> {
            v.setEnabled(false);
            if (welcomeStep >= 3) {
                finishWelcome();
            } else {
                welcomeStep = Math.min(3, welcomeStep + 1);
                render("welcome");
            }
        });
        next.setMinHeight(dp(52));
        next.setMinWidth(dp(168));
        next.setContentDescription(welcomeStep >= 3
                ? "Mulai menemani" : "Berikutnya, langkah "
                        + (welcomeStep + 2) + " dari 4");
        welcomeFooter.addView(next, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout welcomeCenter(LinearLayout parent, int ballDp,
                                       String heading, String jp, String romaji,
                                       String arti) {
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(0, dp(26), 0, dp(10));
        if (ballDp > 0) center.addView(ballView(ballDp));
        else center.addView(tv("妻", 30f, theme.accentDark, false));
        TextView t = tv(heading, 22f, theme.ink, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(14), 0, dp(8));
        center.addView(t, lpWrap());
        addJp(center, jp, romaji, arti, true);
        parent.addView(center, lpWrap());
        return center;
    }

    private void welcomeStep1(LinearLayout parent) {
        welcomeCenter(parent, 76, "Selamat datang di rumah, anata",
                "おかえり、あなた。", "Okaeri, anata",
                "Selamat pulang, sayang. Aku Tsuma, istrimu yang menemanimu.");
        LinearLayout lang = card(parent);
        title(lang, "妻 Bahasa kita");
        body(lang, "Jepang kecil, romaji, dan artinya — biar anata nyaman membacanya.");
        LinearLayout row = rowOf(lang);
        ((LinearLayout.LayoutParams) row.getLayoutParams()).topMargin = dp(8);
        Button romaji = btn("", store.showRomaji(), null);
        stylePill(romaji, (store.showRomaji() ? "✓ Romaji" : "Romaji"),
                store.showRomaji());
        romaji.setOnClickListener(v -> {
            store.setShowRomaji(!store.showRomaji());
            render("welcome");
        });
        row.addView(romaji, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button arti = btn("", store.showArti(), null);
        stylePill(arti, (store.showArti() ? "✓ Arti" : "Arti"), store.showArti());
        arti.setOnClickListener(v -> {
            store.setShowArti(!store.showArti());
            render("welcome");
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        alp.leftMargin = dp(10);
        row.addView(arti, alp);

        LinearLayout can = card(parent);
        title(can, "Yang bisa kulakukan untukmu");
        body(can, "• Membuka dan menekan aplikasi lain untukmu\n"
                + "• Pekerjaan 1: membuat clone VMOSCloud\n"
                + "• Panel bola 妻 yang menemanimu\n"
                + "• Catatan, pengingat, dan riwayat pekerjaan");
    }

    private void welcomeStep2(LinearLayout parent) {
        welcomeCenter(parent, 0, "Biar aku yang bekerja, anata",
                "任せてね、あなた。", "Makasete ne, anata",
                "Serahkan padaku ya, sayang.");
        body(parent, "Aku membuka aplikasi untukmu, mengenali halamannya, "
                + "menekan tombol yang benar, dan memverifikasi tiap tahap. "
                + "Kecepatanku bisa anata atur cepat atau lambat, dan kalau "
                + "macet aku memulihkan diri lalu melapor padamu.");
        LinearLayout c1 = card(parent);
        title(c1, "Pekerjaan 1 · Tambah VMOSCloud");
        body(c1, "Kubuatkan VMOSCloud bernomor di Clone App, otomatis sampai 40 "
                + "atau manual sesuai angka anata.");
        if (!welcomeQuoteShown) {
            welcomeQuoteShown = true;
            if (store.quoteWelcomeSeen()) {
                store.setQuoteWelcome(store.quoteWelcome() + 1);
            }
            store.setQuoteWelcomeSeen(true);
        }
        quoteCard(parent, Quotes.at(store.quoteWelcome()),
                "Kata-kata ini berganti tiap sambutan dibuka lagi, untukmu", false);
    }

    private void welcomeStep3(LinearLayout parent) {
        welcomeCenter(parent, 0, "Izinkan aku menemanimu, anata",
                "そばにいさせてね、あなた。", "Soba ni isasete ne, anata",
                "Biarkan aku di sisimu ya, sayang.");
        LinearLayout panel = card(parent);
        panel.setMinimumHeight(dp(150));
        title(panel, "1 · Panel melayangku dulu ya");
        TextView panelStatus = body(panel, "");
        panelStatus.setMinLines(2);
        Button panelBtn = addBtn(panel, "", true, v -> {
            if (EngineControl.canOverlay(this)) {
                store.setPanelRequested(true);
                store.setPanelHidden(false);
                EngineControl.showPanel(this);
                toast("Aku di sini, anata.");
            } else {
                EngineControl.openOverlaySettings(this);
            }
        });
        LinearLayout a11y = card(parent);
        a11y.setMinimumHeight(dp(150));
        title(a11y, "2 · Lalu Aksesibilitas");
        TextView a11yStatus = body(a11y, "");
        a11yStatus.setMinLines(2);
        Button a11yBtn = addBtn(a11y, "", true,
                v -> EngineControl.openA11ySettings(this));
        TextView note = small(parent,
                "Yang sudah aktif ditandai ✓ dan tidak diminta lagi, sayang. "
                        + "Statusnya kuperbarui sendiri saat anata kembali.");
        note.setPadding(0, dp(10), 0, 0);
        Runnable refresh = () -> {
            boolean panelOk = EngineControl.canOverlay(this);
            int a11yState = EngineControl.a11yState(this);
            boolean a11yOk = a11yState == EngineControl.A11Y_BOUND;
            setTextIfChanged(panelStatus, panelOk
                    ? "✓ Aktif, panelku bisa tampil menemanimu."
                    : "Belum aktif — supaya bola 妻 bisa melayang di atas aplikasi lain.");
            stylePill(panelBtn, panelOk ? "Munculkan panelku, anata"
                    : "Izinkan panelku tampil, anata", true);
            setTextIfChanged(a11yStatus, a11yOk
                    ? "✓ Aktif, siap bekerja"
                    : a11yState == EngineControl.A11Y_ENABLED_NOT_BOUND
                            ? "Sudah menyala di Pengaturan, menunggu terhubung…"
                            : "Belum aktif — supaya aku bisa menekan aplikasi lain untukmu");
            stylePill(a11yBtn, a11yOk ? "Aksesibilitas sudah aktif ✓"
                    : a11yState == EngineControl.A11Y_ENABLED_NOT_BOUND
                            ? "Periksa lagi di Pengaturan"
                            : "Nyalakan Aksesibilitas", panelOk || a11yOk);
        };
        refresh.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) refresh.run(); });
    }

    private void welcomeStepReady(LinearLayout parent) {
        LinearLayout center = welcomeCenter(parent, 60, "Aku siap, anata",
                "準備ができたよ、あなた。", "Junbi ga dekita yo, anata",
                "Aku sudah siap, sayang.");
        TextView sentence = body(center,
                "Sesudah ini aku langsung menyambutmu di halaman utama.");
        sentence.setGravity(Gravity.CENTER);
        LinearLayout status = card(parent);
        status.setMinimumHeight(dp(92));
        TextView p = body(status, "");
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(13f);
        p.setMinLines(1);
        TextView a = body(status, "");
        a.setTypeface(Typeface.DEFAULT_BOLD);
        a.setTextSize(13f);
        a.setMinLines(1);
        small(status, "Catatan: force-stop bisa membuat Android mematikan "
                + "aksesibilitas; aku tidak bisa mencegahnya, tapi status di "
                + "sini selalu jujur dan tombolnya tidak berpindah.");
        // Dua baris aksi selalu ada dengan tinggi sama agar layout tidak
        // bergeser saat izin berubah.
        Button panelBtn = addBtn(parent, "", false, v -> {
            if (!EngineControl.canOverlay(this)) {
                EngineControl.openOverlaySettings(this);
            } else {
                store.setPanelRequested(true);
                store.setPanelHidden(false);
                EngineControl.showPanel(this);
                toast("Aku di sini, anata.");
            }
        });
        panelBtn.setMinHeight(dp(48));
        Button a11yBtn = addBtn(parent, "", false, v -> {
            if (EngineControl.a11yState(this) != EngineControl.A11Y_BOUND) {
                EngineControl.openA11ySettings(this);
            } else {
                toast("Aksesibilitas sudah aktif, sayang.");
            }
        });
        a11yBtn.setMinHeight(dp(48));
        Runnable refresh = () -> {
            boolean panelOk = EngineControl.canOverlay(this);
            int a11yState = EngineControl.a11yState(this);
            boolean a11yOk = a11yState == EngineControl.A11Y_BOUND;
            setTextIfChanged(p, "妻 Panel melayang: "
                    + (panelOk ? "✓ Aktif" : "Belum aktif"));
            setTextIfChanged(a, "Aksesibilitas: "
                    + (a11yOk ? "✓ Aktif, siap bekerja"
                            : a11yState == EngineControl.A11Y_ENABLED_NOT_BOUND
                                    ? "Menunggu terhubung…" : "Belum aktif"));
            stylePill(panelBtn, !panelOk ? "Izinkan panelku tampil dulu ya"
                    : "Munculkan panelku dulu ya", false);
            stylePill(a11yBtn, a11yOk ? "Aksesibilitas sudah aktif ✓"
                    : a11yState == EngineControl.A11Y_ENABLED_NOT_BOUND
                            ? "Periksa lagi di Pengaturan"
                            : "Nyalakan Aksesibilitas dulu ya", false);
        };
        refresh.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) refresh.run(); });
    }

    // ------------------------------------------------------------------
    // Tab Pekerjaan
    // ------------------------------------------------------------------

    private void mainHeader(LinearLayout parent) {
        LinearLayout head = rowOf(parent);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(tv("Tsuma", 22f, theme.ink, true), lpWrap());
        greetingBlock(left, true);
        head.addView(left, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button panelBtn = btn("妻 Panel", false, v -> sakuraDialog(
                "妻 Panel Tsuma",
                "Status terakhir: " + nz(store.lastStatus(
                        Math.max(1, engineJobNow()))) + "\n"
                        + panelStatusText() + ", sayang.",
                new String[]{
                        "Pekerjaan 1 · Tambah VMOSCloud",
                        "Pekerjaan 2 · Masuk VMOSCloud",
                        "Sambut aku lagi dari awal",
                        store.panelHidden()
                                ? "Munculkan panelku di aplikasi lain"
                                : "Sembunyikan panelku di aplikasi lain"},
                idx -> {
                    if (idx == 0) render("job1");
                    else if (idx == 1) render("job2");
                    else if (idx == 2) enterWelcome();
                    else if (store.panelHidden()) {
                        store.setPanelRequested(true);
                        store.setPanelHidden(false);
                        EngineControl.showPanel(this);
                    } else {
                        EngineControl.hidePanel(this);
                    }
                }));
        panelBtn.setTextSize(12f);
        panelBtn.setPadding(dp(4), dp(4), dp(4), dp(4));
        head.addView(panelBtn, new LinearLayout.LayoutParams(dp(76), dp(42)));
        Button atur = btn("Atur", false, v -> render("settings"));
        atur.setTextSize(12f);
        atur.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(54), dp(42));
        alp.leftMargin = dp(10);
        head.addView(atur, alp);
    }

    private String panelStatusText() {
        if (!EngineControl.canOverlay(this)) return "Izin overlay belum aktif";
        if (store.panelHidden()) return "Izin aktif, panel disembunyikan anata";
        if (PanelService.instance != null) {
            return "✓ Aktif, menemani di aplikasi lain";
        }
        return "Izin aktif, panel belum dimunculkan";
    }

    private LinearLayout jobCard(LinearLayout parent, boolean ball, String heading,
                                 String jp, String romaji, String arti, String target) {
        LinearLayout c = card(parent);
        c.setClickable(true);
        c.setFocusable(true);
        c.setContentDescription(heading);
        c.setOnClickListener(v -> render(target));
        LinearLayout r = rowOf(c);
        if (ball) {
            r.addView(ballView(40));
        } else {
            TextView square = tv("妻", 18f, theme.accentDark, false);
            square.setGravity(Gravity.CENTER);
            square.setBackground(rounded(theme.surface, 14f));
            r.addView(square, new LinearLayout.LayoutParams(dp(40), dp(40)));
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(10), 0, 0, 0);
        col.addView(tv(heading, 13f, theme.ink, true), lpWrap());
        addJp(col, jp, romaji, arti, false);
        r.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(tv("›", 20f, theme.muted, false));
        return c;
    }

    private void buildJobs(LinearLayout parent) {
        mainHeader(parent);
        quoteBlock(parent, false);
        waitingCard(parent);
        if (engineRunning()) {
            // Kontrol Pause/Berhenti tidak boleh jatuh di y1121 dekat tab
            // seperti runtime 2.0.3; kartu berjalan naik sebelum pilihan.
            LinearLayout c = card(parent);
            title(c, "Sedang kukerjakan");
            liveStatus(c, Math.max(1, engineJobNow()));
            runningControls(c, Math.max(1, engineJobNow()));
        }
        TextView ask = tv("Hari ini mau kubantu apa, anata?", 14f, theme.ink, true);
        ask.setPadding(0, dp(14), 0, 0);
        parent.addView(ask, lpWrap());
        jobCard(parent, true, "Pekerjaan 1 · Tambah VMOSCloud",
                "これをやろうか、あなた？", "Kore wo yarou ka, anata?",
                "Mau kerjakan yang ini, sayang?", "job1");
        jobCard(parent, false, "Pekerjaan 2 · Masuk VMOSCloud",
                "これも任せてね、あなた。", "Kore mo makasete ne, anata?",
                "Yang ini juga serahkan padaku ya, sayang?", "job2");
        watchEngineFlip();
    }

    // ------------------------------------------------------------------
    // Pekerjaan 1
    // ------------------------------------------------------------------

    private void jobHead(LinearLayout parent, String heading, String desc) {
        backText(parent, "‹ Pulang ke halaman utama", () -> render("jobs"));
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(0, dp(10), 0, 0);
        center.addView(ballView(54));
        TextView t = tv(heading, 19f, theme.ink, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(8), 0, 0);
        center.addView(t, lpWrap());
        addJp(center, "任せてね、あなた。", "Makasete ne, anata",
                "Serahkan padaku ya, sayang.", true);
        TextView d = tv(desc, 12f, theme.ink, false);
        d.setGravity(Gravity.CENTER);
        center.addView(d, lpWrap());
        parent.addView(center, lpWrap());
    }

    private void setEnabledRecursive(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                setEnabledRecursive(group.getChildAt(i), enabled);
            }
        }
    }

    /** Samakan field pasangan sesudah clamp Dari/Sampai. */
    private void syncNumberColumn(LinearLayout column, int value) {
        if (column == null) return;
        View field = column.findViewWithTag("numberField");
        if (field instanceof EditText) {
            EditText edit = (EditText) field;
            String text = String.valueOf(value);
            if (!text.equals(edit.getText().toString())) {
                edit.setText(text);
                edit.setSelection(edit.getText().length());
            }
        }
    }

    /**
     * Kartu Pekerjaan 1/2: scroll wajar diterima, jadi jarak dan batas
     * antar kolom tidak dikorbankan demi memaksa satu layar.
     */
    private LinearLayout compactCard(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        c.setBackground(roundedStroke(theme.card, theme.line, 24f));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    private Button compactToggle(LinearLayout parent, String label,
                                 boolean expanded, Runnable action) {
        Button b = btn((expanded ? "⌄ " : "› ") + label, false,
                v -> action.run());
        b.setTextSize(12f);
        b.setPadding(dp(10), dp(5), dp(10), dp(5));
        b.setContentDescription(label + (expanded ? " terbuka" : " tertutup"));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }

    /** Kepala Pekerjaan 1 ringkas; rasa v1 tetap, tinggi jauh lebih pendek. */
    private void job1HeadCompact(LinearLayout parent) {
        jobHeadCompact(parent, "Pekerjaan Tsuma 1",
                "任せてね、あなた。 Kubuatkan VMOSCloud bernomor "
                        + "untukmu di Clone App.");
    }

    private void jobHeadCompact(LinearLayout parent, String heading,
                                String desc) {
        backText(parent, "‹ Pulang ke halaman utama", () -> render("jobs"));
        LinearLayout head = rowOf(parent);
        ((LinearLayout.LayoutParams) head.getLayoutParams()).topMargin = dp(2);
        head.addView(ballView(36),
                new LinearLayout.LayoutParams(dp(36), dp(36)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(8), 0, 0, 0);
        TextView headingView = tv(heading, 16f, theme.ink, true);
        headingView.setIncludeFontPadding(false);
        col.addView(headingView, lpWrap());
        TextView descView = tv(desc, 12f, theme.muted, false);
        descView.setIncludeFontPadding(false);
        col.addView(descView, lpWrap());
        head.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    /** Ringkasan clone 2 baris; chip nomor hanya bila dibuka Joshua. */
    private String[] cloneSummaryTexts() {
        TreeSet<Integer> numbers = store.cloneNumbers();
        if (numbers == null) numbers = new TreeSet<>();
        TreeSet<Integer> gaps = CloneLogic.gaps(numbers);
        int next = CloneLogic.nextNumber(numbers);
        boolean known = store.cloneRecordKnown();
        String basic = !known && !store.cloneBasic()
                ? "basic belum diketahui"
                : store.cloneBasic() ? "VMOSCloud basic"
                : "basic belum kutemukan";
        String have = !known && numbers.isEmpty() ? "nomor belum diketahui"
                : numbers.isEmpty() ? "belum ada nomor"
                : CloneLogic.rangeText(numbers);
        String nextText = !known ? "berikutnya belum diketahui"
                : next > CloneLogic.AUTO_MAX ? "sudah penuh"
                : "berikutnya VMOSCloud" + next;
        String line = (known && store.cloneBasic() ? "✓ " : "") + basic + " + " + have + " · " + nextText;
        String source = !known && store.cloneObservedAt() <= 0
                ? "Terakhir kuperiksa: belum pernah"
                : "Terakhir kusinkronkan: " + fmtTime(store.cloneObservedAt())
                        + (store.cloneSyncSource().isEmpty() ? ""
                                : " · " + store.cloneSyncSource());
        if (!gaps.isEmpty()) {
            source += " · Kosong dicatat: " + CloneLogic.rangeText(gaps)
                    + " (tidak kuisi diam-diam)";
        }
        return new String[]{line, source};
    }

    private void cloneSummaryCompact(LinearLayout parent) {
        LinearLayout c = compactCard(parent);
        String[] texts = cloneSummaryTexts();
        TextView line = tv(texts[0], 13f, theme.ink, true);
        line.setIncludeFontPadding(false);
        c.addView(line, lpWrap());
        TextView sync = small(c, texts[1]);
        sync.setIncludeFontPadding(false);
        final int g = gen;
        final long[] revision = {store.cloneRevision()};
        dyn.add(() -> {
            if (g != gen || store.cloneRevision() == revision[0]) return;
            revision[0] = store.cloneRevision();
            String[] fresh = cloneSummaryTexts();
            setTextIfChanged(line, fresh[0]);
            setTextIfChanged(sync, fresh[1]);
        });
    }

    private void buildJob1(LinearLayout parent) {
        job1HeadCompact(parent);
        waitingCard(parent);
        cloneSummaryCompact(parent);

        final boolean manualMode = store.job1Manual();
        int rangeStart = manualMode ? store.manualStart() : store.autoStart();
        int rangeEnd = manualMode ? store.manualEnd() : store.autoEnd();

        // Satu kartu kontrol kompak: mode + Dari/Sampai + rentang aktif +
        // saran + detail penjelasan yang bisa dibuka.
        LinearLayout control = compactCard(parent);
        LinearLayout modeRow = rowOf(control);
        Button auto = btn("", !manualMode, null);
        stylePill(auto, (!manualMode ? "✓ " : "") + "Otomatis", !manualMode);
        auto.setPadding(dp(10), dp(6), dp(10), dp(6));
        auto.setOnClickListener(v -> {
            store.setJob1Manual(false);
            render("job1");
        });
        modeRow.addView(auto, new LinearLayout.LayoutParams(
                0, dp(40), 1f));
        Button manual = btn("", manualMode, null);
        stylePill(manual, (manualMode ? "✓ " : "") + "Manual", manualMode);
        manual.setPadding(dp(10), dp(6), dp(10), dp(6));
        manual.setOnClickListener(v -> {
            store.setJob1Manual(true);
            render("job1");
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                0, dp(40), 1f);
        mlp.leftMargin = dp(10);
        modeRow.addView(manual, mlp);

        LinearLayout range = rowOf(control);
        ((LinearLayout.LayoutParams) range.getLayoutParams()).topMargin = dp(10);
        TextView warning = tv("", 12f, theme.ink, false);
        warning.setPadding(0, dp(9), 0, 0);
        warning.setIncludeFontPadding(false);
        Button suggestion = btn("", false, null);
        suggestion.setPadding(dp(10), dp(6), dp(10), dp(6));
        final Button[] startButton = new Button[1];
        Runnable refreshRangeWarning = () -> {
            int sNow = manualMode ? store.manualStart() : store.autoStart();
            int eNow = manualMode ? store.manualEnd() : store.autoEnd();
            int count = CloneLogic.job1RangeCount(sNow, eNow);
            if (startButton[0] != null) {
                stylePill(startButton[0],
                        CloneLogic.job1StartLabel(manualMode, sNow, eNow), true);
            }
            boolean known = CloneLogic.suggestionSnapshotFresh(
                    store.cloneRecordKnown(), store.cloneCheckedAt(),
                    System.currentTimeMillis());
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    detected(), sNow, eNow);
            if (!known) {
                setTextIfChanged(warning, "Rentang aktif " + sNow + "–" + eNow
                        + " (" + count + " clone). Catatan belum segar; "
                        + "kupindai ulang sebelum membuat.");
                suggestion.setVisibility(View.GONE);
                return;
            }
            if (check.ok) {
                setTextIfChanged(warning, "✓ Rentang aktif " + sNow + "–" + eNow
                        + " (" + count + " clone), sesuai pindai "
                        + fmtTime(store.cloneCheckedAt())
                        + "; berhenti tepat di " + eNow + ".");
            } else {
                setTextIfChanged(warning, "Rentang aktif " + sNow + "–" + eNow
                        + " (" + count + " clone). ⚠ "
                        + (sNow <= check.highest
                                ? "Nomor di rentang ini sudah ada"
                                : "Berikutnya VMOSCloud" + (check.highest + 1))
                        + "; pakai saran agar jumlahnya persis.");
            }
            int[] suggested = CloneLogic.suggestedJob1Range(manualMode,
                    detected(), true, sNow, eNow);
            if (suggested == null) {
                suggestion.setVisibility(View.GONE);
                return;
            }
            final int sugStart = suggested[0];
            final int sugEnd = suggested[1];
            final boolean sameCountSuggestion = manualMode && !check.ok;
            boolean active = sNow == sugStart && eNow == sugEnd;
            suggestion.setVisibility(View.VISIBLE);
            suggestion.setEnabled(!engineRunning());
            stylePill(suggestion, (active ? "✓ Saran aktif: " : "Pakai saran: ")
                    + sugStart + "–" + sugEnd + " ("
                    + CloneLogic.job1RangeCount(sugStart, sugEnd) + " clone)",
                    active);
            suggestion.setContentDescription((active
                    ? "Saran aktif " : "Pakai saran ")
                    + sugStart + " sampai " + sugEnd);
            suggestion.setOnClickListener(v -> {
                boolean freshSnapshot = CloneLogic.suggestionSnapshotFresh(
                        store.cloneRecordKnown(), store.cloneCheckedAt(),
                        System.currentTimeMillis());
                int[] freshRange = CloneLogic.suggestedJob1Range(manualMode,
                        detected(), freshSnapshot,
                        manualMode ? store.manualStart() : store.autoStart(),
                        manualMode ? store.manualEnd() : store.autoEnd());
                boolean fresh = freshRange != null
                        && freshRange[0] == sugStart
                        && freshRange[1] == sugEnd
                        && (!sameCountSuggestion
                                || CloneLogic.suggestionStillFresh(detected(),
                                        true, sugStart, sugEnd));
                if (!fresh) {
                    String msg = "Saran " + sugStart + "–" + sugEnd
                            + " sudah basi karena catatan clone berubah, "
                            + "anata. Tidak kupakai; lihat saran terbaru ya.";
                    store.addLog(msg);
                    toast(msg);
                    render("job1");
                    return;
                }
                if (manualMode) store.setManual(sugStart, sugEnd);
                else store.setAutoRange(sugStart, sugEnd);
                String msg = "Saran kupakai: rentang "
                        + (manualMode ? "manual " : "otomatis ")
                        + sugStart + "–" + sugEnd + " ("
                        + CloneLogic.job1RangeCount(sugStart, sugEnd)
                        + " clone), anata.";
                store.addLog(msg);
                toast(msg);
                render("job1");
            });
        };
        final LinearLayout[] rangeColumns = new LinearLayout[2];
        rangeColumns[0] = numberColumn("Dari", rangeStart, 1,
                CloneLogic.AUTO_MAX, v -> {
                    if (manualMode) {
                        store.setManual(v, Math.max(v, store.manualEnd()));
                    } else {
                        store.setAutoRange(v, Math.max(v, store.autoEnd()));
                    }
                    syncNumberColumn(rangeColumns[1],
                            manualMode ? store.manualEnd() : store.autoEnd());
                    refreshRangeWarning.run();
                }, true);
        range.addView(rangeColumns[0],
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = tv("→", 16f, theme.muted, false);
        arrow.setGravity(Gravity.CENTER);
        range.addView(arrow, new LinearLayout.LayoutParams(
                dp(22), ViewGroup.LayoutParams.WRAP_CONTENT));
        rangeColumns[1] = numberColumn("Sampai", rangeEnd, 1,
                CloneLogic.AUTO_MAX, v -> {
                    if (manualMode) {
                        store.setManual(Math.min(store.manualStart(), v), v);
                    } else {
                        store.setAutoRange(Math.min(store.autoStart(), v), v);
                    }
                    syncNumberColumn(rangeColumns[0],
                            manualMode ? store.manualStart() : store.autoStart());
                    refreshRangeWarning.run();
                }, true);
        range.addView(rangeColumns[1],
                new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        control.addView(warning, lpWrap());
        LinearLayout suggestionRow = rowOf(control);
        ((LinearLayout.LayoutParams) suggestionRow.getLayoutParams())
                .topMargin = dp(9);
        suggestionRow.addView(suggestion, new LinearLayout.LayoutParams(
                0, dp(40), 1f));
        LinearLayout detail = new LinearLayout(this);
        detail.setOrientation(LinearLayout.VERTICAL);
        detail.setVisibility(job1DetailExpanded ? View.VISIBLE : View.GONE);
        body(detail, manualMode
                ? "Ketik angka atau pakai tombol −/+. Jumlah clone yang kubuat "
                        + "tetap persis rentang ini; kalau tidak aman aku "
                        + "berhenti dan menyarankan rentang jumlah sama."
                : "Rentang otomatisnya eksplisit, anata. Aku hanya membuat "
                        + "nomor Dari sampai Sampai ini, lalu berhenti tepat "
                        + "di Sampai. Nomor kosong hanya kucatat; berikutnya "
                        + "selalu tertinggi + 1. Di Ubah nama/ikon nama "
                        + "bawaan VMOSCloud kubiarkan apa adanya seperti "
                        + "Tsuma awal, tanpa edit/keyboard, lalu Klon.");
        if (engineRunning()) {
            small(detail, "Rentang dan mode kukunci selama pekerjaan "
                    + "berjalan, anata, agar batasnya tidak berubah di "
                    + "tengah jalan.");
        }
        Button detailToggle = compactToggle(suggestionRow, "Penjelasan",
                job1DetailExpanded, () -> {
                    job1DetailExpanded = !job1DetailExpanded;
                    render("job1");
                });
        detailToggle.setContentDescription("Penjelasan rentang"
                + (job1DetailExpanded ? " terbuka" : " tertutup"));
        LinearLayout.LayoutParams detailLp = new LinearLayout.LayoutParams(
                dp(112), dp(40));
        detailLp.leftMargin = dp(10);
        detailToggle.setLayoutParams(detailLp);
        control.addView(detail, lpWrap());

        // Kecepatan satu baris segmented kompak.
        LinearLayout paceRow = rowOf(parent);
        ((LinearLayout.LayoutParams) paceRow.getLayoutParams()).topMargin = dp(12);
        TextView paceLabel = tv("Kecepatanku", 12f, theme.ink, true);
        paceLabel.setPadding(0, dp(8), dp(10), dp(8));
        paceRow.addView(paceLabel, new LinearLayout.LayoutParams(
                dp(96), ViewGroup.LayoutParams.WRAP_CONTENT));
        String[] speeds = {"Cepat", "Normal", "Lambat"};
        Button[] speedButtons = new Button[speeds.length];
        for (int i = 0; i < speeds.length; i++) {
            final int idx = i;
            Button b = btn("", store.speed() == idx, null);
            stylePill(b, (store.speed() == idx ? "✓ " : "") + speeds[idx],
                    store.speed() == idx);
            b.setTextSize(12f);
            b.setPadding(dp(6), dp(6), dp(6), dp(6));
            b.setContentDescription("Kecepatan " + speeds[idx]);
            b.setOnClickListener(v -> {
                store.setSpeed(idx);
                for (int j = 0; j < speedButtons.length; j++) {
                    stylePill(speedButtons[j],
                            (j == idx ? "✓ " : "") + speeds[j], j == idx);
                }
            });
            speedButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, dp(42), 1f);
            if (i > 0) lp.leftMargin = dp(10);
            paceRow.addView(b, lp);
        }
        if (engineRunning()) setEnabledRecursive(paceRow, false);

        if (!engineRunning()) {
            LinearLayout actions = rowOf(parent);
            ((LinearLayout.LayoutParams) actions.getLayoutParams())
                    .topMargin = dp(10);
            Button check = btn("Periksa clone dulu", false, v -> {
                if (startScan("job1")) render("job1");
            });
            check.setTextSize(12f);
            check.setPadding(dp(8), dp(8), dp(8), dp(8));
            actions.addView(check, new LinearLayout.LayoutParams(
                    0, dp(50), 0.85f));
            startButton[0] = btn(
                    CloneLogic.job1StartLabel(manualMode, rangeStart, rangeEnd),
                    true, v -> startJob1());
            startButton[0].setTextSize(12f);
            startButton[0].setPadding(dp(8), dp(8), dp(8), dp(8));
            LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(
                    0, dp(50), 1.15f);
            startLp.leftMargin = dp(10);
            actions.addView(startButton[0], startLp);
        }
        if (engineRunning()) {
            auto.setEnabled(false);
            manual.setEnabled(false);
            setEnabledRecursive(range, false);
        }
        refreshRangeWarning.run();
        final int gRange = gen;
        dyn.add(() -> {
            if (gRange == gen) refreshRangeWarning.run();
        });

        LinearLayout act = compactCard(parent);
        TextView status = tv("Status terakhir: " + statusTextFor(1),
                12f, theme.ink, false);
        act.addView(status, lpWrap());
        final int g = gen;
        dyn.add(() -> {
            if (g == gen) {
                setTextIfChanged(status,
                        "Status terakhir: " + statusTextFor(1));
            }
        });
        if (engineRunning()) {
            runningControls(act, 1);
        }
        compactToggle(act, "Log kecil pekerjaanku", job1LogExpanded, () -> {
            job1LogExpanded = !job1LogExpanded;
            render("job1");
        });
        if (job1LogExpanded) {
            logBox(act, 72);
        }
        watchEngineFlip();
    }

    private void startJob1() {
        boolean manual = store.job1Manual();
        int start = manual ? store.manualStart() : store.autoStart();
        int end = manual ? store.manualEnd() : store.autoEnd();
        int count = CloneLogic.job1RangeCount(start, end);
        if (count <= 0) {
            toast("Rentangnya belum jelas, anata. Perbaiki Dari–Sampai dulu ya.");
            return;
        }
        if (!checkA11yOrGuide()) return;
        if (CloneLogic.job1StartNeedsConfirmation(start, end)) {
            int already = 0;
            if (store.cloneRecordKnown()) {
                for (int n : detected()) {
                    if (n >= start && n <= end) already++;
                }
            }
            sakuraConfirmDialog("Buat rentang " + start + "–" + end + ", anata?",
                    "Rentang aktifnya " + (manual ? "manual " : "otomatis ")
                            + start + "–" + end + " (" + count + " nomor). "
                            + (store.cloneRecordKnown()
                                    ? already + " nomor di rentang ini sudah "
                                            + "tercatat ada. "
                                    : "Catatan clone belum diketahui. ")
                            + "Aku pindai ulang dulu; bila rentangnya tidak "
                            + "aman aku berhenti menunggu keputusan, dan "
                            + "bila aman aku berhenti tepat di " + end
                            + ". Lanjut hanya bila memang segitu ya.",
                    "Ya, buat rentang " + start + "–" + end,
                    () -> startJob1Confirmed(manual, start, end));
            return;
        }
        startJob1Confirmed(manual, start, end);
    }

    private void startJob1Confirmed(boolean manual, int start, int end) {
        // Mesin selalu memindai dulu dan memvalidasi rentang exact ini
        // terhadap keadaan sebenarnya; snapshot lama tidak memperluasnya.
        if (!checkA11yOrGuide()) return;
        EngineControl.showPanel(this);
        boolean ok = EngineControl.startJob1(this, manual, start, end, false);
        int count = CloneLogic.job1RangeCount(start, end);
        toast(ok ? "Baik sayang, mulai " + (manual ? "manual " : "otomatis ")
                        + start + "–" + end + " (" + count + " clone)."
                : "Belum bisa mulai, anata.");
        render("job1");
    }

    // ------------------------------------------------------------------
    // Pekerjaan 2
    // ------------------------------------------------------------------

    private TreeSet<Integer> detected() {
        TreeSet<Integer> n = store.cloneNumbers();
        return n == null ? new TreeSet<>() : new TreeSet<>(n);
    }

    /** Nomor terpilih; logika murninya di CloneLogic agar teruji. */
    private List<Integer> selectedJob2() {
        return CloneLogic.selectJob2Numbers(effectiveJob2Gate(),
                store.job2Mode(), detected(), store.job2One(),
                store.job2From(), store.job2To(), store.job2Selected());
    }

    /**
     * Kolom email satu nomor: satu baris, identitas stabil, tersimpan saat
     * berubah, tanda ✓ siap. Isi salah yang panjang dapat diganti utuh:
     * fokus/ketuk memilih semuanya hanya bila isi belum valid, dan tombol ×
     * menghapus hanya email nomor ini. Email valid tidak pernah dihapus
     * atau dipilih otomatis.
     */
    private void emailRow(LinearLayout parent, int number) {
        LinearLayout r = rowOf(parent);
        ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
        TextView label = tv("VMOSCloud" + number, 12f, theme.ink, true);
        label.setMinWidth(dp(88));
        label.setPadding(0, dp(8), 0, dp(8));
        label.setGravity(Gravity.CENTER_VERTICAL);
        r.addView(label);
        EditText e = edit("email nomor " + number,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        e.setId(CloneLogic.emailFieldViewId(number));
        e.setTag("job2Email_" + number);
        e.setSingleLine(true);
        e.setMaxLines(1);
        e.setHorizontallyScrolling(true);
        e.setSelectAllOnFocus(false);
        e.setText(nz(store.emailFor(number)));
        e.setSelection(e.getText().length());
        e.setContentDescription("Email untuk VMOSCloud " + number);
        e.setMinHeight(dp(42));
        e.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams emailLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        // Bounds label->field tepat 10dp (20px di cloud), bukan 2dp/4px.
        emailLp.leftMargin = dp(CloneLogic.EMAIL_LABEL_FIELD_GAP_DP);
        emailLp.rightMargin = dp(6);
        r.addView(e, emailLp);

        Button clear = btn("×", false, v -> {
            if (e.getText().length() == 0) return;
            e.setText("");
            e.requestFocus();
            e.setSelection(0);
        });
        clear.setId(CloneLogic.emailClearViewId(number));
        clear.setTag("job2EmailClear_" + number);
        clear.setContentDescription("Hapus email untuk VMOSCloud " + number);
        clear.setTextSize(16f);
        clear.setPadding(0, 0, 0, 0);
        clear.setMinWidth(0);
        clear.setMinimumWidth(0);
        // Slot tetap 36dp: × hanya terlihat bila ada isi, tetapi kolom dan
        // tanda siap tidak bergeser saat isi muncul/dihapus.
        r.addView(clear, new LinearLayout.LayoutParams(dp(36), dp(42)));

        TextView mark = tv("", 13f, theme.accentDark, true);
        mark.setMinWidth(dp(24));
        mark.setPadding(dp(2), dp(8), dp(2), dp(8));
        mark.setGravity(Gravity.CENTER);
        r.addView(mark);
        Runnable updateMark = () -> {
            String value = e.getText().toString();
            boolean ok = CloneLogic.validEmail(
                    CloneLogic.normalizedEmailInput(value));
            setTextIfChanged(mark, ok ? "✓" : "…");
            mark.setTextColor(ok ? theme.accentDark : theme.muted);
            mark.setContentDescription(ok ? "Email siap" : "Email belum siap");
            boolean hasText = value.length() > 0;
            clear.setVisibility(hasText ? View.VISIBLE : View.INVISIBLE);
            clear.setEnabled(hasText);
        };
        updateMark.run();

        Runnable selectWrongText = () -> e.post(() -> {
            if (e.hasFocus() && CloneLogic.emailInputNeedsReplacement(
                    e.getText().toString())) {
                e.selectAll();
            }
        });
        e.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) selectWrongText.run();
        });
        // Ketuk ulang saat kolom sudah fokus juga menyiapkan penggantian
        // utuh isi salah; isi valid tetap dapat disunting seperti biasa.
        e.setOnClickListener(v -> selectWrongText.run());

        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                // Hanya nilai trim yang disimpan untuk nomor ini; invalid
                // tetap belum siap dan tidak menggeser pasangan lain.
                store.setEmail(number,
                        CloneLogic.normalizedEmailInput(s.toString()));
                updateMark.run();
                handler.removeCallbacks(refreshSummaryDebounced);
                handler.postDelayed(refreshSummaryDebounced, 250L);
            }
        });
    }

    private void buildJob2(LinearLayout parent) {
        jobHeadCompact(parent, "Pekerjaan Tsuma 2",
                "任せてね、あなた。 Kubukakan VMOSCloud bernomor "
                        + "untukmu, satu per satu.");
        waitingCard(parent);
        cloneSummaryCompact(parent);

        // --- Gerbang: pastikan catatan clone sesuai keadaan sebenarnya ---
        LinearLayout gate = compactCard(parent);
        title(gate, "Sebelum mulai, pastikan dulu ya");
        int gateState = effectiveJob2Gate();
        if (engineRunning()) {
            body(gate, "Sedang kukerjakan/periksa; pilihan nomor kukunci "
                    + "sebentar, status clone tersinkron sesudahnya.");
            liveStatus(gate, 2);
        } else if (gateState == 0) {
            body(gate, "Ragu? Periksa ulang di Clone App. Yakin? "
                    + "Ketuk Sudah sesuai.");
        } else {
            body(gate, gateState == 1
                    ? "Sudah kusinkronkan, anata"
                            + (store.cloneSyncSource().isEmpty() ? ""
                                    : " lewat " + store.cloneSyncSource())
                            + ". Pilihan nomornya terbuka (berlaku 30 menit)."
                    : store.cloneRecordKnown()
                            ? "Baik, anata bilang catatannya sudah sesuai"
                                    + (store.cloneSyncSource().isEmpty() ? ""
                                            : " · sumber sinkron: "
                                                    + store.cloneSyncSource())
                                    + ". Pilihan nomornya terbuka (berlaku 30 menit)."
                            : "Pilihan manual kubuka; catatan clone kosong, "
                                    + "nomor pilihanmu kubuktikan di grid dulu.");
        }
        LinearLayout gr = rowOf(gate);
        ((LinearLayout.LayoutParams) gr.getLayoutParams()).topMargin = dp(10);
        Button recheck = btn("Periksa ulang", gateState == 0, v -> {
            if (startScan("job2")) render("job2");
        });
        recheck.setEnabled(!engineRunning());
        recheck.setPadding(dp(8), dp(6), dp(8), dp(6));
        gr.addView(recheck, new LinearLayout.LayoutParams(0, dp(44), 1f));
        Button fits = btn("Sudah sesuai", false, v -> {
            setJob2Gate(2);
            scrollJob2ToPick = true;
            toast(store.cloneRecordKnown()
                    ? "Baik, sumber sinkronnya kucatat dari anata. "
                            + "Pilihan nomor kubuka ya."
                    : "Baik, pilihan nomor manual kubuka ya, anata.");
            render("job2");
        });
        fits.setEnabled(!engineRunning());
        fits.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0,
                dp(44), 1f);
        flp.leftMargin = dp(10);
        gr.addView(fits, flp);

        // --- Empat pilihan, terkunci sampai gerbang terbuka ---
        LinearLayout pick = compactCard(parent);
        job2PickCard = pick;
        title(pick, "Nomor mana yang kubuka, sayang?");
        boolean unlocked = gateState != 0 && !engineRunning();
        String[] modeLabels = {"Satu nomor", "Rentang", "Pilihan bebas", "Semua nomor"};
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout r = rowOf(pick);
            ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(8);
            for (int col = 0; col < 2; col++) {
                int mode = rowIdx * 2 + col;
                Button b = btn(modeLabels[mode], unlocked && store.job2Mode() == mode,
                        v -> {
                            store.setJob2Mode(mode);
                            scrollJob2ToPick = true;
                            render("job2");
                        });
                b.setEnabled(unlocked);
                b.setTextSize(12f);
                b.setPadding(dp(6), dp(5), dp(6), dp(5));
                b.setMinHeight(dp(42));
                if (!unlocked) b.setTextColor(theme.muted);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                        dp(42), 1f);
                if (col == 1) lp.leftMargin = dp(10);
                r.addView(b, lp);
            }
        }
        if (!unlocked) {
            spacer(pick, 4);
            small(pick, engineRunning()
                    ? "Tunggu pekerjaan/pemeriksaanku selesai dulu ya, anata."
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
        boolean trustManual = effectiveJob2Gate() == 2;
        spacer(parent, 10);
        switch (store.job2Mode()) {
            case 0: { // Satu nomor
                int one = Math.max(1, Math.min(CloneLogic.AUTO_MAX, store.job2One()));
                LinearLayout oneBox = new LinearLayout(this);
                oneBox.setOrientation(LinearLayout.VERTICAL);
                Runnable[] refreshOne = new Runnable[1];
                LinearLayout oneRow = rowOf(parent);
                oneRow.addView(numberColumn("Nomor", one, 1, CloneLogic.AUTO_MAX,
                        v -> {
                            store.setJob2One(v);
                            if (refreshOne[0] != null) refreshOne[0].run();
                            handler.removeCallbacks(refreshSummaryDebounced);
                            handler.postDelayed(refreshSummaryDebounced, 250L);
                        }, true), new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                parent.addView(oneBox, lpWrap());
                refreshOne[0] = () -> {
                    oneBox.removeAllViews();
                    int current = Math.max(1, Math.min(CloneLogic.AUTO_MAX,
                            store.job2One()));
                    if (det.contains(current) || trustManual) {
                        if (!det.contains(current)) {
                            spacer(oneBox, 6);
                            small(oneBox, "Nomor " + current + " belum tercatat, anata. "
                                    + "Tetap bisa dipilih; kubuktikan di grid dulu "
                                    + "sebelum masuk akun.");
                        }
                        emailRow(oneBox, current);
                    } else {
                        spacer(oneBox, 6);
                        body(oneBox, "Nomor " + current + " tidak kutemukan di catatan "
                                + "clone terakhir, anata. Mulainya kukunci dulu — "
                                + "pilih nomor yang ada, atau periksa ulang.");
                    }
                };
                refreshOne[0].run();
                break;
            }
            case 1: { // Rentang
                int from = store.job2DraftFrom();
                int to = store.job2DraftTo();
                LinearLayout range = rowOf(parent);
                LinearLayout[] draftColumns = new LinearLayout[2];
                TextView draftWarning = small(parent, "");
                // Peringatan dipindah sesudah kolom lewat urutan tambah ulang.
                parent.removeView(draftWarning);
                Button[] applyDraft = new Button[1];
                LinearLayout rangeEmailBox = new LinearLayout(this);
                rangeEmailBox.setOrientation(LinearLayout.VERTICAL);
                Runnable refreshRangeEmails = () -> {
                    rangeEmailBox.removeAllViews();
                    List<Integer> inRange = new ArrayList<>();
                    List<Integer> skipped = new ArrayList<>();
                    for (int n = store.job2From(); n <= store.job2To(); n++) {
                        if (det.contains(n) || trustManual) inRange.add(n);
                        else skipped.add(n);
                    }
                    if (trustManual && !store.cloneRecordKnown()) {
                        spacer(rangeEmailBox, 6);
                        small(rangeEmailBox, "Catatan cloneku masih kosong, anata; rentang "
                                + "pilihanmu kubuktikan satu per satu di grid.");
                    }
                    if (inRange.isEmpty()) {
                        spacer(rangeEmailBox, 6);
                        body(rangeEmailBox,
                                "Tidak ada nomor terdeteksi di rentang ini, anata.");
                    }
                    for (int n : inRange) emailRow(rangeEmailBox, n);
                    if (!skipped.isEmpty()) {
                        spacer(rangeEmailBox, 6);
                        small(rangeEmailBox, "Nomor "
                                + CloneLogic.rangeText(new TreeSet<>(skipped))
                                + " tidak terdeteksi, kulewati ya.");
                    }
                };
                Runnable refreshDraft = () -> {
                    int f = store.job2DraftFrom();
                    int t = store.job2DraftTo();
                    syncNumberColumn(draftColumns[0], f);
                    syncNumberColumn(draftColumns[1], t);
                    if (applyDraft[0] != null) {
                        stylePill(applyDraft[0], "Pakai rentang " + f + "–" + t, false);
                        applyDraft[0].setContentDescription(
                                "Pakai rentang " + f + " sampai " + t);
                        applyDraft[0].setEnabled(
                                CloneLogic.job2RangeApplyAllowed(f, t));
                        applyDraft[0].setTag("job2ApplyRange");
                    }
                    boolean differs = CloneLogic.job2DraftMismatch(
                            f, t, store.job2From(), store.job2To());
                    draftWarning.setVisibility(differs ? View.VISIBLE : View.GONE);
                    setTextIfChanged(draftWarning, differs
                            ? "Draft rentang " + f + "–" + t
                                    + " belum dipakai; target Mulai masih "
                                    + store.job2From() + "–" + store.job2To()
                                    + " sampai tombol Pakai rentang diketuk."
                            : "");
                    handler.removeCallbacks(refreshSummaryDebounced);
                    handler.postDelayed(refreshSummaryDebounced, 250L);
                };
                draftColumns[0] = numberColumn("Dari", from, 1, CloneLogic.AUTO_MAX,
                        v -> {
                            int[] pair = CloneLogic.normalizeDraftRange(
                                    v, store.job2DraftTo(), true);
                            store.setJob2DraftRange(pair[0], pair[1]);
                            refreshDraft.run();
                        }, true);
                range.addView(draftColumns[0],
                        new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView arrow = tv("→", 18f, theme.muted, false);
                arrow.setGravity(Gravity.CENTER);
                range.addView(arrow, new LinearLayout.LayoutParams(
                        dp(26), ViewGroup.LayoutParams.WRAP_CONTENT));
                draftColumns[1] = numberColumn("Sampai", to, 1, CloneLogic.AUTO_MAX,
                        v -> {
                            int[] pair = CloneLogic.normalizeDraftRange(
                                    store.job2DraftFrom(), v, false);
                            store.setJob2DraftRange(pair[0], pair[1]);
                            refreshDraft.run();
                        }, true);
                range.addView(draftColumns[1],
                        new LinearLayout.LayoutParams(0,
                                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                spacer(parent, 6);
                parent.addView(draftWarning, lpWrap());
                Runnable applyRange = () -> {
                    int f = store.job2DraftFrom();
                    int t = store.job2DraftTo();
                    String source = job2ApplySource;
                    job2ApplySource = "klik/aksesibilitas";
                    if (job2ApplyDownTime >= 0) {
                        job2ApplyHandledDownTime = job2ApplyDownTime;
                    }
                    if (!CloneLogic.job2RangeApplyAllowed(f, t)) {
                        store.addLog(CloneLogic.job2RangeApplyLog(false,
                                f, t, store.job2From(), store.job2To(),
                                effectiveJob2Gate() != 0, engineRunning(),
                                source));
                        toast("Rentang draftnya belum sah, anata.");
                        refreshDraft.run();
                        return;
                    }
                    store.setJob2Range(f, t);
                    boolean stored = store.job2From() == f
                            && store.job2To() == t
                            && !CloneLogic.job2DraftMismatch(
                                    store.job2DraftFrom(),
                                    store.job2DraftTo(), f, t);
                    store.addLog(CloneLogic.job2RangeApplyLog(stored,
                            f, t, store.job2From(), store.job2To(),
                            effectiveJob2Gate() != 0, engineRunning(),
                            source));
                    if (!stored) {
                        toast("Rentang " + f + "–" + t
                                + " belum tersimpan, anata. Coba ketuk lagi ya.");
                        refreshDraft.run();
                        return;
                    }
                    toast("Rentang Pekerjaan 2 kupakai: " + f + "–" + t
                            + ", anata.");
                    // Perbarui target/email/ringkasan di tempat. Render
                    // penuh tidak lagi menjadi satu-satunya bukti apply
                    // dan tidak dapat mengganti tombol saat disentuh.
                    refreshDraft.run();
                    refreshRangeEmails.run();
                    if (refreshJob2Summary != null) refreshJob2Summary.run();
                };
                applyDraft[0] = addBtn(parent, "Pakai rentang " + from + "–" + to,
                        false, v -> applyRange.run());
                job2ApplyRangeButton = applyDraft[0];
                applyDraft[0].setId(CloneLogic.job2ApplyRangeViewId());
                applyDraft[0].setTag("job2ApplyRange");
                applyDraft[0].setClickable(true);
                applyDraft[0].setFocusable(true);
                applyDraft[0].setEnabled(true);
                applyDraft[0].setOnTouchListener((v, event) -> {
                    if (event.getActionMasked() == MotionEvent.ACTION_UP
                            && event.getX() >= 0 && event.getX() <= v.getWidth()
                            && event.getY() >= 0
                            && event.getY() <= v.getHeight()) {
                        // Sentuhan nyata diterapkan pada UP di dalam
                        // bounds, lalu dikonsumsi agar click berikutnya
                        // tidak mengulang. Klik aksesibilitas tetap lewat
                        // OnClickListener yang sama.
                        v.performHapticFeedback(
                                android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                        job2ApplySource = "sentuh";
                        v.performClick();
                        return true;
                    }
                    return false;
                });
                applyDraft[0].setPadding(dp(8), dp(6), dp(8), dp(6));
                ((LinearLayout.LayoutParams) applyDraft[0].getLayoutParams())
                        .height = dp(40);
                parent.addView(rangeEmailBox, lpWrap());
                refreshDraft.run();
                refreshRangeEmails.run();
                break;
            }
            case 2: { // Pilihan bebas (basic tidak tampil)
                if (det.isEmpty() && !trustManual) {
                    body(parent, "Belum ada nomor terdeteksi, anata. Periksa ulang dulu ya.");
                    break;
                }
                small(parent, trustManual && det.isEmpty()
                        ? "Catatan cloneku masih kosong; ketuk nomor manual yang mau kubuka, nanti kubuktikan di grid."
                        : "Ketuk nomor yang mau kubuka. Nomor kosong tidak bisa dipilih.");
                TreeSet<Integer> sel = store.job2Selected();
                if (sel == null) sel = new TreeSet<>();
                int highest = trustManual ? CloneLogic.AUTO_MAX
                        : CloneLogic.highest(det);
                LinearLayout chipRow = null;
                for (int n = 1; n <= highest; n++) {
                    if ((n - 1) % 5 == 0) {
                        chipRow = rowOf(parent);
                        ((LinearLayout.LayoutParams) chipRow.getLayoutParams())
                                .topMargin = dp(6);
                    }
                    final int num = n;
                    boolean exists = det.contains(n) || trustManual;
                    boolean chosen = exists && sel.contains(n);
                    Button chip = btn(String.valueOf(n), chosen, v -> {
                        TreeSet<Integer> next = store.job2Selected();
                        if (next == null) next = new TreeSet<>();
                        if (next.contains(num)) next.remove(num); else next.add(num);
                        store.setJob2Selected(next);
                        render("job2");
                    });
                    chip.setTextSize(12f);
                    chip.setPadding(dp(6), dp(4), dp(6), dp(4));
                    chip.setContentDescription("VMOSCloud " + n
                            + (exists ? (chosen ? " terpilih" : "") : " kosong"));
                    if (!exists) {
                        chip.setEnabled(false);
                        chip.setTextColor(theme.muted);
                        chip.setPaintFlags(chip.getPaintFlags()
                                | Paint.STRIKE_THRU_TEXT_FLAG);
                    }
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                            dp(36), 1f);
                    if ((n - 1) % 5 != 0) lp.leftMargin = dp(8);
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
                // Batas produk 40 sama dengan seleksi/EngineControl;
                // inventory di atas 40 tetap terbaca di catatan.
                List<Integer> all = new ArrayList<>();
                List<Integer> aboveLimit = new ArrayList<>();
                for (Integer n : det) {
                    if (n != null && n >= 1
                            && n <= CloneLogic.AUTO_MAX) {
                        all.add(n);
                    } else if (n != null && n > CloneLogic.AUTO_MAX) {
                        aboveLimit.add(n);
                    }
                }
                if (!aboveLimit.isEmpty()) {
                    small(parent, "Nomor "
                            + CloneLogic.rangeText(
                                    new TreeSet<>(aboveLimit))
                            + " di atas batas produk "
                            + CloneLogic.AUTO_MAX
                            + " tetap tercatat, anata, tetapi tidak ikut "
                            + "mode Semua nomor.");
                }
                if (all.isEmpty()) {
                    body(parent, trustManual
                            ? "Mode Semua nomor butuh catatan clone, anata. Sudah sesuai tidak membuatku tahu jumlahnya; pakai Satu nomor/Rentang/Pilihan bebas, atau Periksa ulang."
                            : "Belum ada nomor terdeteksi, anata. Periksa ulang dulu ya.");
                    break;
                }
                small(parent, "Tulis satu email per baris, urut dari nomor terkecil; baris kosong berarti nomor itu belum diisi dan tidak menggeser pasangan lain ("
                        + CloneLogic.rangeText(new TreeSet<>(all))
                        + "). Kubagikan berurutan ya.");
                EditText bulk = edit("satu email per baris",
                        InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                                | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
                bulk.setId(CloneLogic.bulkEmailViewId());
                bulk.setTag("job2BulkEmail");
                bulk.setSelectAllOnFocus(false);
                bulk.setSingleLine(false);
                bulk.setMinLines(3);
                bulk.setGravity(Gravity.TOP | Gravity.START);
                bulk.setContentDescription("Daftar email, satu per baris");
                String bulkKey = CloneLogic.rangeText(new TreeSet<>(all));
                String draft = bulkKey.equals(store.prefs().getString("job2BulkFor", ""))
                        ? store.prefs().getString("job2Bulk", "") : "";
                java.util.Map<Integer, String> byNumber =
                        new java.util.HashMap<>();
                for (int n : all) byNumber.put(n, nz(store.emailFor(n)));
                String storedBulk = CloneLogic.bulkEmailText(all, byNumber);
                if (draft == null || draft.isEmpty()
                        || !CloneLogic.mapBulkEmails(all, draft)
                                .equals(CloneLogic.mapBulkEmails(all, storedBulk))) {
                    // Edit per-nomor yang lebih baru menang atas draft bulk
                    // basi; draft tidak boleh menimpa pasangan tersimpan.
                    draft = storedBulk;
                    store.prefs().edit().putString("job2Bulk", draft)
                            .putString("job2BulkFor", bulkKey).apply();
                }
                bulk.setText(draft);
                LinearLayout.LayoutParams blp = lpWrap();
                blp.topMargin = dp(8);
                parent.addView(bulk, blp);
                TextView info = tv("", 12f, theme.muted, false);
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
                                .append(" baris — Mulai kukunci sampai pas, "
                                        + "agar pasangan tidak bergeser.");
                    } else {
                        sb.append(" Pas, sayang.");
                    }
                    sb.append(" Pasangan per nomor ada di detail ringkasan.");
                    setTextIfChanged(info, sb.toString());
                };
                updateBulk.run();
                bulk.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                    @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
                    @Override public void afterTextChanged(Editable s) {
                        store.prefs().edit().putString("job2Bulk", s.toString()).putString("job2BulkFor", bulkKey).apply();
                        // Draft belum pas jumlah barisnya hanya draft:
                        // pasangan tersimpan tidak dihapus sementara.
                        if (bulkLines(s.toString()).size() == all.size()) {
                            java.util.Map<Integer, String> mapped = CloneLogic.mapBulkEmails(all, s.toString());
                            for (int number : all) store.setEmail(number, mapped.containsKey(number) ? mapped.get(number) : "");
                        }
                        updateBulk.run();
                        handler.removeCallbacks(refreshSummaryDebounced);
                        handler.postDelayed(refreshSummaryDebounced, 250L);
                    }
                });
                break;
            }
        }
    }

    /** Baris bulk: kosong di tengah dipertahankan agar pasangan tidak bergeser. */
    private List<String> bulkLines(String text) {
        return CloneLogic.bulkEmailLines(text);
    }

    private void buildPasswordCard(LinearLayout parent) {
        LinearLayout c = compactCard(parent);
        if (secret.hasPassword() && !job2PasswordExpanded) {
            LinearLayout r = rowOf(c);
            TextView line = tv("Kata sandi: Sudah tertanam "
                    + nz(secret.masked()), 12f, theme.ink, true);
            r.addView(line, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button change = btn("Ganti", false, v -> {
                job2PasswordExpanded = true;
                render("job2");
            });
            change.setTextSize(12f);
            change.setPadding(dp(10), dp(5), dp(10), dp(5));
            change.setEnabled(!engineRunning());
            r.addView(change, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));
            Button delete = btn("Hapus", false, v -> deletePasswordDialog());
            delete.setTextSize(12f);
            delete.setPadding(dp(10), dp(5), dp(10), dp(5));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            dlp.leftMargin = dp(10);
            delete.setEnabled(!engineRunning());
            r.addView(delete, dlp);
            small(c, "Terenkripsi di ponsel ini; tidak kutampilkan/log.");
            return;
        }
        title(c, "Kata sandi akun anata");
        small(c, secret.hasPassword()
                ? "Sudah tertanam: " + nz(secret.masked())
                        + ". Isi hanya bila mau ganti; terenkripsi, "
                        + "tidak kutampilkan/log."
                : "Belum tertanam. Tanam sekali; kusimpan terenkripsi dan "
                        + "hanya kupakai saat masuk akun.");
        EditText pw = edit(secret.hasPassword()
                        ? "kata sandi baru (kalau mau ganti)" : "kata sandi",
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pw.setContentDescription("Kolom kata sandi");
        if (!job2PasswordDraft.isEmpty()) {
            pw.setText(job2PasswordDraft);
            pw.setSelection(pw.getText().length());
        }
        pw.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void afterTextChanged(Editable s) {
                job2PasswordDraft = s.toString();
            }
        });
        pw.setMinHeight(dp(42));
        pw.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams lp = lpWrap();
        lp.topMargin = dp(10);
        c.addView(pw, lp);
        LinearLayout actions = rowOf(c);
        ((LinearLayout.LayoutParams) actions.getLayoutParams())
                .topMargin = dp(10);
        Button plant = btn("Tanam kata sandi", true, v -> {
            String value = pw.getText().toString();
            if (value.isEmpty()) {
                toast("Kolomnya masih kosong, anata.");
                return;
            }
            boolean saved = secret.savePassword(value);
            job2PasswordDraft = "";
            pw.setText("");
            job2PasswordExpanded = false;
            toast(saved ? "Sudah kutanam dengan aman, sayang."
                    : "Kata sandi belum bisa kusimpan terenkripsi, anata. "
                            + "Tidak kusimpan sebagai teks biasa.");
            render("job2");
        });
        plant.setEnabled(!engineRunning());
        plant.setPadding(dp(8), dp(6), dp(8), dp(6));
        actions.addView(plant, new LinearLayout.LayoutParams(
                0, dp(40), 1f));
        if (secret.hasPassword()) {
            Button delete = btn("Hapus tertanam", false,
                    v -> deletePasswordDialog());
            delete.setEnabled(!engineRunning());
            delete.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    0, dp(40), 1f);
            dlp.leftMargin = dp(10);
            actions.addView(delete, dlp);
        }
    }

    private void deletePasswordDialog() {
        sakuraDialog("Hapus kata sandi?",
                "Kata sandi tertanam akan kuhapus dari ponsel ini. "
                        + "Anata bisa menanam lagi kapan pun.",
                new String[]{"Hapus kata sandi"}, idx -> {
                    boolean cleared = secret.clearPassword();
                    job2PasswordExpanded = false;
                    toast(cleared ? "Sudah kuhapus, anata."
                            : "Kata sandi belum bisa kuhapus, anata.");
                    render("job2");
                });
    }

    private void buildJob2Summary(LinearLayout parent) {
        LinearLayout c = compactCard(parent);
        TextView readiness = tv("", 12f, theme.ink, true);
        c.addView(readiness, lpWrap());
        final Button[] startBtn = new Button[1];
        boolean running = runningControls(c, 2);
        if (!running) {
            startBtn[0] = btn("Mulai sayang", true, v -> startJob2());
            startBtn[0].setPadding(dp(8), dp(7), dp(8), dp(7));
            LinearLayout.LayoutParams slp = lpWrap();
            slp.height = dp(48);
            slp.topMargin = dp(10);
            c.addView(startBtn[0], slp);
        }
        LinearLayout detailBox = new LinearLayout(this);
        detailBox.setOrientation(LinearLayout.VERTICAL);
        detailBox.setVisibility(job2DetailExpanded
                ? View.VISIBLE : View.GONE);
        LinearLayout summaryBox = new LinearLayout(this);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        detailBox.addView(summaryBox, lpWrap());
        TextView progress = tv("", 12f, theme.muted, false);
        detailBox.addView(progress, lpWrap());
        Runnable updateProgress = () -> {
            StringBuilder sb = new StringBuilder();
            for (int n : detected()) {
                String st = nz(store.job2Status(n));
                if (!st.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("VMOSCloud ").append(n).append(": ").append(st);
                }
            }
            setTextIfChanged(progress, sb.length() == 0 ? ""
                    : "Kemajuan tiap nomor:\n" + sb);
        };
        updateProgress.run();
        final int g = gen;
        dyn.add(() -> { if (g == gen) updateProgress.run(); });
        liveStatus(detailBox, 2);
        compactToggle(c, "Detail nomor, kemajuan, dan status",
                job2DetailExpanded, () -> {
                    job2DetailExpanded = !job2DetailExpanded;
                    render("job2");
                });
        c.addView(detailBox, lpWrap());
        compactToggle(c, "Log kecil pekerjaanku", job2LogExpanded, () -> {
            job2LogExpanded = !job2LogExpanded;
            render("job2");
        });
        if (job2LogExpanded) {
            logBox(c, 72);
        }

        refreshJob2Summary = () -> {
            summaryBox.removeAllViews();
            List<Integer> selected = selectedJob2();
            boolean gateOpen = effectiveJob2Gate() != 0 && !engineRunning();
            List<Integer> notReady = new ArrayList<>();
            if (selected.isEmpty()) {
                small(summaryBox, "Belum ada nomor terpilih, anata.");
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
                        + " — emailnya perlu format alamat yang benar ya.");
            }
            if (!secret.hasPassword()) {
                small(summaryBox, "Kata sandinya belum tertanam, anata.");
            }
            if (!gateOpen) {
                small(summaryBox, "Gerbangnya belum terbuka — periksa ulang "
                        + "atau ketuk Sudah sesuai dulu ya.");
            }
            String bulkKey = CloneLogic.rangeText(new TreeSet<>(selected));
            String effectiveBulk = bulkKey.equals(
                    store.prefs().getString("job2BulkFor", ""))
                    ? store.prefs().getString("job2Bulk", "") : null;
            boolean bulkMismatch = store.job2Mode() == 3 && !selected.isEmpty()
                    && effectiveBulk != null
                    && bulkLines(effectiveBulk).size() != selected.size();
            boolean draftMismatch = store.job2Mode() == 1
                    && CloneLogic.job2DraftMismatch(
                            store.job2DraftFrom(), store.job2DraftTo(),
                            store.job2From(), store.job2To());
            if (bulkMismatch) {
                small(summaryBox, "Jumlah baris emailnya belum sama dengan "
                        + "jumlah nomor, anata.");
            }
            if (draftMismatch) {
                small(summaryBox, "Draft rentang belum dipakai, anata; "
                        + "ketuk Pakai rentang dulu agar Mulai tidak "
                        + "memakai rentang lama.");
            }
            boolean canStart = gateOpen && !selected.isEmpty()
                    && notReady.isEmpty() && secret.hasPassword()
                    && !bulkMismatch && !draftMismatch;
            int readyCount = selected.size() - notReady.size();
            String selectedText = selected.isEmpty() ? "belum ada nomor"
                    : CloneLogic.rangeText(new TreeSet<>(selected));
            setTextIfChanged(readiness, "Siap mulai: nomor " + selectedText
                    + " · email " + readyCount + "/" + selected.size()
                    + " siap · kata sandi "
                    + (secret.hasPassword() ? "tertanam ✓" : "belum")
                    + " · gerbang " + (gateOpen ? "terbuka ✓" : "tertutup")
                    + (bulkMismatch ? " · baris email belum pas" : "")
                    + (draftMismatch ? " · draft rentang belum dipakai" : ""));
            if (startBtn[0] != null) {
                startBtn[0].setEnabled(canStart);
                stylePill(startBtn[0], "Mulai sayang", canStart);
                if (!canStart) startBtn[0].setTextColor(theme.muted);
            }
        };
        refreshJob2Summary.run();
    }

    private void startJob2() {
        List<Integer> selected = selectedJob2();
        if (selected.isEmpty() || effectiveJob2Gate() == 0 || engineRunning()) return;
        if (store.job2Mode() == 1
                && CloneLogic.job2DraftMismatch(
                        store.job2DraftFrom(), store.job2DraftTo(),
                        store.job2From(), store.job2To())) {
            toast("Draft rentangnya belum dipakai, anata. Ketuk Pakai "
                    + "rentang dulu ya.");
            return;
        }
        if (store.job2Mode() == 3) {
            String bulkKey = CloneLogic.rangeText(new TreeSet<>(selected));
            String bulk = bulkKey.equals(
                    store.prefs().getString("job2BulkFor", ""))
                    ? store.prefs().getString("job2Bulk", "") : "";
            if (bulkLines(bulk).size() != selected.size()) {
                toast("Jumlah baris email belum sama dengan jumlah nomor, "
                        + "anata.");
                return;
            }
        }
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
        mainHeader(parent);
        tabTitle(parent, "Clone");
        small(parent, "Kucatat rapi untukmu, anata");
        // Ringkasan sinkron yang sama persis dengan Pekerjaan 1/2:
        // dua baris (basic + nomor + berikutnya, lalu sumber/waktu/gap).
        // Deretan chip centang dan kartu empat baris lama dihapus karena
        // membuat tab ini panjang dan berjarak berlebihan (temuan cloud).
        cloneSummaryCompact(parent);
        Button recheckClone = addBtn(parent, "Periksa lagi ya, Tsuma", true, v -> {
            if (startScan("clone")) render("clone");
        });
        recheckClone.setEnabled(!engineRunning());
        if (engineRunning()) small(parent, "Sedang kukerjakan/periksa, anata.");
        // Detail per nomor/status/email dari repo dipertahankan, tetapi
        // sebagai baris rapat yang mudah dipindai, bukan chip berjarak.
        LinearLayout c = compactCard(parent);
        title(c, "Per nomor");
        LinearLayout detailBox = new LinearLayout(this);
        detailBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(detailBox, lpWrap());
        fillCloneDetail(detailBox);
        final int g = gen;
        final String[] detailSig = {cloneDetailSignature()};
        dyn.add(() -> {
            if (g != gen) return;
            String sig = cloneDetailSignature();
            if (sig.equals(detailSig[0])) return;
            detailSig[0] = sig;
            fillCloneDetail(detailBox);
        });
        watchEngineFlip();
    }

    private String cloneDetailSignature() {
        StringBuilder sb = new StringBuilder();
        sb.append(store.cloneRevision()).append('|')
                .append(store.cloneRecordKnown());
        for (int n : detected()) {
            sb.append('|').append(n).append(':')
                    .append(nz(store.job2Status(n))).append(':')
                    .append(nz(store.emailFor(n)).hashCode());
        }
        return sb.toString();
    }

    private void fillCloneDetail(LinearLayout box) {
        box.removeAllViews();
        TreeSet<Integer> det = detected();
        if (det.isEmpty()) {
            body(box, store.cloneRecordKnown()
                    ? "Belum ada nomor terdeteksi, anata."
                    : "Belum kuperiksa, anata. Ketuk Periksa lagi ya.");
            return;
        }
        for (int n : det) {
            String st = nz(store.job2Status(n));
            String em = nz(store.emailFor(n));
            LinearLayout r = rowOf(box);
            ((LinearLayout.LayoutParams) r.getLayoutParams()).topMargin = dp(3);
            TextView name = tv("VMOSCloud" + n + " \u2713", 12.5f,
                    theme.ink, true);
            name.setMinWidth(dp(112));
            r.addView(name);
            String detail = (st.isEmpty() ? "terdeteksi" : st)
                    + (em.isEmpty() ? " \u00b7 email belum diisi"
                            : " \u00b7 " + CloneLogic.maskEmail(em));
            TextView d = tv(detail, 12f, theme.muted, false);
            r.addView(d, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ------------------------------------------------------------------
    // Tab Catatan
    // ------------------------------------------------------------------

    private void buildNotes(LinearLayout parent) {
        mainHeader(parent);
        tabTitle(parent, "Catatan");
        small(parent, "Kusimpan baik-baik untukmu, anata");
        List<String> notes = store.notes();
        if (notes == null || notes.isEmpty()) {
            LinearLayout empty = card(parent);
            title(empty, "Belum ada catatan titipan");
            body(empty, "Titipkan catatan atau pengingat untukku di bawah ya, anata.");
        } else {
            int limit = Math.min(notes.size(), 50);
            for (int shown = 0; shown < limit; shown++) {
                int i = notes.size() - 1 - shown;
                final int idx = i;
                LinearLayout nc = card(parent);
                body(nc, nz(notes.get(i)));
                addBtn(nc, "Hapus catatan ini", false, v -> {
                    store.deleteNote(idx);
                    toast("Catatannya sudah kuhapus, anata.");
                    render("notes");
                });
            }
            if (notes.size() > limit) {
                small(parent, "Menampilkan " + limit + " catatan terbaru dari "
                        + notes.size() + " agar gulirannya tetap ringan.");
            }
        }
        LinearLayout c = card(parent);
        title(c, "Titip catatan ke Tsuma");
        EditText input = edit("Tulis catatan atau pengingat untuk anata…",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(false);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinHeight(dp(52));
        input.setText(noteDraft);
        input.setSelection(input.getText().length());
        input.setContentDescription("Kolom catatan baru");
        LinearLayout.LayoutParams ilp = lpWrap();
        ilp.topMargin = dp(8);
        c.addView(input, ilp);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int cc) {}
            @Override public void afterTextChanged(Editable s) { noteDraft = s.toString(); }
        });
        addBtn(c, "Simpan ya, Tsuma", true, v -> {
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
    }

    // ------------------------------------------------------------------
    // Tab Riwayat + layar log
    // ------------------------------------------------------------------

    private void buildHistory(LinearLayout parent) {
        mainHeader(parent);
        tabTitle(parent, "Riwayat");
        small(parent, "Pekerjaanku untukmu, anata");
        LinearLayout chips = rowOf(parent);
        ((LinearLayout.LayoutParams) chips.getLayoutParams()).topMargin = dp(8);
        String[] labels = {"Semua", "Pekerjaan 1", "Pekerjaan 2"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button chip = btn("", historyFilter == i, null);
            stylePill(chip, labels[i], historyFilter == i);
            chip.setTextSize(12f);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setOnClickListener(v -> {
                historyFilter = idx;
                render("history");
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(10);
            chips.addView(chip, lp);
        }
        addBtn(parent, "Salin log", true, v -> copyLog());
        List<String[]> history = store.history();
        int shown = 0;
        if (history != null) {
            for (String[] row : history) {
                if (row == null || row.length < 3) continue;
                int job = parseIntSafe(row[0]);
                if (historyFilter != 0 && job != historyFilter) continue;
                if (shown >= 50) break;
                shown++;
                LinearLayout c = card(parent);
                TextView meta = tv(fmtTime(parseLongSafe(row[1])) + " · "
                        + (job == 1 ? "Pekerjaan 1" : job == 2 ? "Pekerjaan 2" : "Tsuma"),
                        12f, theme.ink, true);
                c.addView(meta, lpWrap());
                body(c, nz(row[2]));
            }
        }
        if (shown == 0) {
            LinearLayout empty = card(parent);
            title(empty, "Belum ada riwayat, anata");
            body(empty, "Pekerjaan yang selesai akan kucatat di sini untukmu.");
        }
        addBtn(parent, "Lihat log pekerjaanku", false, v -> render("log"));
    }

    private void buildLog(LinearLayout parent) {
        backText(parent, "‹ Kembali", () -> render("history"));
        pageTitle(parent, "Catatan pekerjaanku", 19f);
        small(parent, "Kucatat untukmu, anata");
        LinearLayout c = card(parent);
        logBox(c, 360);
        addBtn(parent, "Salin log", true, v -> copyLog());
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
            return v == null || v.isEmpty() ? "—" : v;
        } catch (Exception e) {
            return "—";
        }
    }

    private void settingRow(LinearLayout parent, String heading, String desc,
                            String action, Runnable onClick) {
        LinearLayout r = rowOf(parent);
        r.setPadding(0, dp(9), 0, dp(9));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(tv(heading, 13f, theme.ink, true), lpWrap());
        if (desc != null && !desc.isEmpty()) {
            col.addView(tv(desc, 12f, theme.muted, false), lpWrap());
        }
        r.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView act = tv(action, 12f, theme.accentDark, true);
        act.setPadding(dp(10), dp(6), dp(2), dp(6));
        act.setClickable(true);
        act.setFocusable(true);
        act.setContentDescription(heading + " " + action);
        act.setOnClickListener(v -> onClick.run());
        r.addView(act);
    }

    private void buildSettings(LinearLayout parent) {
        backText(parent, "‹ Kembali", () -> render("jobs"));
        pageTitle(parent, "Pengaturan kita", 21f);
        small(parent, "Atur aku sesukamu, anata");

        LinearLayout look = card(parent);
        settingRow(look, "Tampilan kita",
                store.night() ? "Malam ungu plum" : "Siang krem sakura",
                store.night() ? "Ganti siang ›" : "Ganti malam ›", () -> {
                    store.setNight(!store.night());
                    theme = new Theme(store.night());
                    applyWindowTheme();
                    lastTabKey = "";
                    buildRoot();
                    PanelService.refresh(this);
                    render("settings");
                });
        settingRow(look, "妻 Bahasa kita", "Jepang, romaji, dan artinya",
                "Pilih ›", () -> sakuraDialog("Bahasa kita, anata",
                        "Pilih yang anata mau tampilkan ya, sayang.",
                        new String[]{
                                (store.showRomaji() ? "✓ " : "") + "Romaji ditampilkan",
                                (store.showArti() ? "✓ " : "") + "Arti ditampilkan"},
                        idx -> {
                            if (idx == 0) store.setShowRomaji(!store.showRomaji());
                            else store.setShowArti(!store.showArti());
                            render("settings");
                        }));
        Quotes.Quote q = Quotes.at(store.quoteMain());
        settingRow(look, "Kata-kata untuk anata",
                q == null ? "" : "\u201c" + nz(q.arti) + "\u201d",
                "Ganti kata ›", () -> {
                    store.setQuoteMain(store.quoteMain() + 1);
                    store.setQuoteIndex(store.quoteMain());
                    render("settings");
                });
        settingRow(look, "Kecepatanku",
                store.speed() == 0 ? "Cepat" : store.speed() == 2 ? "Lambat" : "Normal",
                "Pilih ›", () -> sakuraDialog("Kecepatanku, anata",
                        "Cepat, Normal, atau Lambat — pekerjaannya sama, "
                                + "hanya jeda antartahap yang berubah.",
                        new String[]{
                                (store.speed() == 0 ? "✓ " : "") + "Cepat",
                                (store.speed() == 1 ? "✓ " : "") + "Normal",
                                (store.speed() == 2 ? "✓ " : "") + "Lambat"},
                        idx -> {
                            store.setSpeed(idx);
                            render("settings");
                        }));

        LinearLayout panel = card(parent);
        settingRow(panel, "妻 Panel melayang", panelStatusText(),
                EngineControl.canOverlay(this) ? "Atur ›" : "Izinkan ›",
                () -> {
                    if (!EngineControl.canOverlay(this)) {
                        EngineControl.openOverlaySettings(this);
                        return;
                    }
                    sakuraDialog("Panel melayangku, anata", panelStatusText(),
                            new String[]{"Munculkan panelku", "Sembunyikan panelku",
                                    "Izin tampil di atas aplikasi lain"},
                            idx -> {
                                if (idx == 0) {
                                    store.setPanelRequested(true);
                                    store.setPanelHidden(false);
                                    EngineControl.showPanel(this);
                                } else if (idx == 1) {
                                    EngineControl.hidePanel(this);
                                } else {
                                    EngineControl.openOverlaySettings(this);
                                }
                                render("settings");
                            });
                });
        int a11y = EngineControl.a11yState(this);
        settingRow(panel, "Aksesibilitas",
                a11y == EngineControl.A11Y_BOUND ? "✓ Aktif, siap bekerja"
                        : a11y == EngineControl.A11Y_ENABLED_NOT_BOUND
                                ? "Sudah menyala, belum terhubung" : "Belum aktif",
                "Buka pengaturan ›",
                () -> EngineControl.openA11ySettings(this));
        settingRow(panel, "Notifikasi",
                notifOk() ? "✓ Aktif" : "Belum diizinkan",
                notifOk() ? "✓" : "Izinkan ›", this::askNotification);

        LinearLayout misc = card(parent);
        settingRow(misc, "Sambut aku lagi dari awal",
                "Buka sambutan 4 langkah lagi", "›", this::enterWelcome);
        settingRow(misc, "Catatan pekerjaanku", "Log dan salin log", "›",
                () -> render("log"));
        settingRow(misc, "妻 Tentang Tsuma", "Versi, lisensi, dan privasi", "›",
                () -> sakuraDialog("Tentang Tsuma",
                        "Tsuma 妻 versi " + versionName() + "\n"
                                + "Asisten istri untuk anata.\n"
                                + "Panel: " + panelStatusText() + "\n"
                                + "Aksesibilitas: "
                                + (EngineControl.a11yState(this)
                                        == EngineControl.A11Y_BOUND
                                        ? "✓ Aktif, siap bekerja" : "Belum aktif")
                                + "\nPekerjaan 1: Tambah VMOSCloud di Clone App."
                                + "\nPekerjaan 2: Masuk VMOSCloud bernomor."
                                + "\nOffline: tanpa izin INTERNET."
                                + "\nLisensi: GNU GPL-3.0; teks LICENSE disertakan "
                                + "di kode sumber.",
                        null, null));
        settingRow(misc, "Hapus semua data lokal",
                "Catatan, email, log, status, dan kata sandi tertanam", "›",
                () -> {
                    if (engineRunning()) {
                        toast("Hentikan pekerjaanku dulu ya, anata.");
                        return;
                    }
                    sakuraDialog("Hapus semua data lokal?",
                            "Semua data Tsuma 2 di ponsel ini kuhapus, termasuk kata sandi "
                                    + "tertanam. Ini tidak bisa dibatalkan, anata.",
                            new String[]{"Hapus semua"}, idx -> {
                                // Bukti bersih dulu: clipboard sensitif
                                // dan kata sandi tertanam wajib terbukti
                                // bersih sebelum data dihapus dan toast
                                // sukses ditampilkan.
                                boolean clipboardClean =
                                        sensitiveClipboardCleanProof();
                                boolean passwordCleared =
                                        secret.clearPassword();
                                if (!CloneLogic.wipeCleanProof(
                                        passwordCleared,
                                        secret.hasPassword(),
                                        clipboardClean)) {
                                    toast("Belum semua bersih, anata: "
                                            + (!clipboardClean
                                                    ? "clipboard sensitif "
                                                            + "belum terbukti "
                                                            + "bersih. "
                                                    : "")
                                            + (!passwordCleared
                                                            || secret.hasPassword()
                                                    ? "kata sandi tertanam "
                                                            + "belum terbukti "
                                                            + "terhapus. "
                                                    : "")
                                            + "Data lokal belum kuhapus; "
                                            + "coba lagi ya.");
                                    render(page);
                                    return;
                                }
                                noteDraft = "";
                                job2PasswordDraft = "";
                                boolean dataCleared =
                                        store.clearAllLocalData();
                                if (!dataCleared) {
                                    toast("Data lokal belum terbukti "
                                            + "terhapus bersih, anata. "
                                            + "Coba lagi ya.");
                                    render(page);
                                    return;
                                }
                                theme = new Theme(store.night());
                                applyWindowTheme();
                                lastTabKey = "";
                                buildRoot();
                                processWelcomeShown = true;
                                enterWelcome();
                                toast("Semua data lokal sudah kuhapus, anata.");
                            });
                });
    }
}
