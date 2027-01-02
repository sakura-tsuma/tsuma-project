package id.tsuma.assistant2;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Panel melayang Tsuma 2, rupa mengikuti v1.2: bola 妻 48dp,
 * bar pill 344dp saat mesin aktif/selesai, kartu 300dp untuk
 * menu/berjalan/menunggu, isian manual di mode menunggu.
 *
 * Perbaikan stabilitas (audit): satu root window yang dipasang sekali;
 * perubahan status/log memperbarui TextView di tempat, bukan membongkar
 * jendela. Hierarki hanya dibangun ulang bila mode/tema/struktur berubah.
 * Attach/detach hanya pada transisi tampil/sembunyi yang diputuskan
 * PanelService. Ketukan panel dikonsumsi, tidak tembus ke bawah.
 */
public class Overlay {

    public interface Callbacks {
        void onOpenJob(int job);
        void onOpenMain();
        void onWelcome();
        void onHide();
        void onPause(long runId, String source);
        void onResume(long runId, String source);
        void onStop(long runId, String source);
        /** DOWN pada Pause/Lanjut/Berhenti: batalkan tick/gesture tertunda. */
        void onControlDown(long runId, String source, String control);
        void onWaitingChoiceDown(String choice, long runId, String source,
                                 long waitingRevision);
        void onWaitingChoice(String choice, long runId, String source,
                             long waitingRevision);
        void onWaitingManualInput(String text, long runId, String source,
                                  long waitingRevision);
        void onDoneOk(String returnScreen);
    }

    public enum Mode { BALL, MENU, RUNNING, WAITING, DONE }

    private final Context ctx;
    private final Store store;
    private final Callbacks callbacks;
    private final WindowManager wm;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private WindowManager.LayoutParams params;
    private boolean attached = false;
    private boolean menuOpen = false;
    private boolean expanded = false;
    // Waiting dikecilkan user lewat Kecilkan/logo header: hanya
    // berlaku untuk revisi waiting yang sama; waiting baru tampil
    // penuh lagi. Bar kendali Pause/Berhenti tetap tersedia.
    private boolean waitingMinimized = false;
    private long waitingMinimizedRunId = 0L;
    private long waitingMinimizedRevision = 0L;
    private String doneStatus = null;
    private String doneReturnScreen = null;
    private long doneUntil = 0L;
    private boolean ownAppForeground = false;
    private int savedX = -1;
    private int savedY = -1;
    private Mode currentMode = Mode.BALL;
    private Mode builtMode = null;
    private boolean builtLayoutPending = false;
    /**
     * Selama scan grid panel wajib ringkas (bar Pause/Berhenti di
     * tepi atas): kartu waiting/scan yang mengembang menutup
     * koridor swipe sehingga semua gesture scan ditolak sebelum
     * dispatch. Waiting penuh dipulihkan sesudah scan.
     */
    private boolean scanCompact = false;
    private boolean scanGesturePassthrough = false;
    private boolean scanGesturePanelDetached = false;
    private long scanGesturePassthroughUntilMs = 0L;
    private long scanGesturePassthroughGeneration = 0L;
    private String structureKey = "";
    private long expandedRunId = 0L;
    private long anchoredRunId = 0L;
    private String manualDraft = "";
    private long manualDraftRunId = 0L;
    private long manualDraftRevision = 0L;

    // Referensi view dinamis untuk update in-place.
    private TextView dynTitle;
    private TextView dynStatus;
    private boolean dynStatusIsLatest = false;
    private TextView dynLog;
    private ScrollView dynLogScroll;
    private Button dynPause;
    private Button dynStop;
    private boolean dynPauseLong = false;
    private boolean dynPauseWaiting = false;
    private boolean draggingPanel = false;
    private EditText dynManual;
    private final Map<Button, WaitingTouch> waitingTouchByButton =
            new WeakHashMap<>();

    private static final class WaitingTouch {
        final String choice;
        final long runId;
        final long waitingRevision;

        WaitingTouch(String choice, long runId, long waitingRevision) {
            this.choice = choice;
            this.runId = runId;
            this.waitingRevision = waitingRevision;
        }
    }

    private int userX = -1;
    private int userY = -1;
    private boolean movedAway = false;
    private long lastMoveAwayAt = 0L;
    private boolean touchingPanel = false;
    private String lastLayoutSignature = "";
    private String lastGeometrySignature = "";
    private String lastControlStateSignature = "";
    private String pendingGeometryReason = "refresh";

    private final Runnable doneTimeout = new Runnable() {
        @Override public void run() {
            doneStatus = null;
            doneReturnScreen = null;
            doneUntil = 0L;
            refresh(true);
        }
    };

    private final Runnable returnFromMoveAway = new Runnable() {
        @Override public void run() {
            if (!attached || root == null || params == null || !movedAway) return;
            // RUNNING/PAUSED/WAITING tidak boleh menunda return:
            // penundaan aktif 12 detik membuat Berhenti berpindah dari
            // koordinat jangkar. Hanya jari user yang menahan sebentar.
            if (touchingPanel) {
                handler.postDelayed(this, 250L);
                return;
            }
            if (!CloneLogic.panelReturnDue(movedAway, touchingPanel,
                    lastMoveAwayAt, System.currentTimeMillis())) {
                long remaining = CloneLogic.PANEL_AVOIDANCE_RETURN_MS
                        - (System.currentTimeMillis() - lastMoveAwayAt);
                handler.postDelayed(this, Math.max(50L, remaining));
                return;
            }
            returnHome("return-avoidance");
        }
    };

    private final Runnable scanGesturePassthroughWatchdog =
            new Runnable() {
                @Override public void run() {
                    synchronized (Overlay.this) {
                        if (!scanGesturePassthrough) return;
                        long now = SystemClock.elapsedRealtime();
                        if (!CloneLogic
                                .scanGesturePassthroughRestoreDue(
                                        now,
                                        scanGesturePassthroughUntilMs)) {
                            handler.postDelayed(this, Math.max(1L,
                                    scanGesturePassthroughUntilMs - now));
                            return;
                        }
                        restoreScanGesturePassthroughLocked();
                    }
                }
            };

    public Overlay(Context context, Store store, Callbacks callbacks) {
        this.ctx = context.getApplicationContext();
        this.store = store;
        this.callbacks = callbacks;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    // ------------------------------------------------------------- lifecycle

    /** Idempoten: sudah terpasang berarti cukup perbarui isi. */
    public synchronized void show() {
        try {
            refresh(true);
        } catch (Exception e) {
            logFailure("menampilkan panel", e);
        }
    }

    public synchronized void hide() {
        // Window dilepas; lease tidak perlu ditahan lagi.
        scanGesturePassthroughGeneration++;
        scanGesturePassthrough = false;
        scanGesturePanelDetached = false;
        scanGesturePassthroughUntilMs = 0L;
        handler.removeCallbacks(scanGesturePassthroughWatchdog);
        touchingPanel = false;
        draggingPanel = false;
        boolean wasScanCompact = scanCompact;
        scanCompact = false;
        handler.removeCallbacks(doneTimeout);
        handler.removeCallbacks(returnFromMoveAway);
        if ((movedAway || wasScanCompact) && params != null
                && userX >= 0 && userY >= 0) {
            params.x = userX;
            params.y = userY;
            movedAway = false;
        }
        detach();
    }

    public synchronized void destroy() {
        hide();
        waitingTouchByButton.clear();
        root = null;
        params = null;
        structureKey = "";
    }

    public synchronized boolean isAttached() {
        return attached;
    }

    public synchronized Mode currentMode() {
        return currentMode;
    }

    public synchronized boolean isTouchingPanel() {
        return touchingPanel;
    }

    /**
     * Bukti lease ringkas benar-benar aktif, bukan sekadar
     * permintaan setScanCompact pernah dikirim. Pemanggil scan/
     * locate wajib menahan dispatch dan mask metode sampai ini
     * true: kartu waiting raksasa, sentuhan yang masih berjalan,
     * layout bar yang belum selesai, atau posisi home lama tidak
     * boleh membuat semua metode tampak tidak bergerak.
     */
    public synchronized boolean isScanCompactLeaseActive() {
        if (root == null || params == null) return false;
        if (scanGesturePanelDetached) {
            return CloneLogic.scanGesturePanelDetachedActive(
                    store.engineActive() && scanCompact
                            && currentMode == Mode.BALL
                            && builtMode == Mode.BALL
                            && barMode(Mode.BALL)
                            && !expanded && !menuOpen
                            && !touchingPanel,
                    scanGesturePassthrough, true, attached);
        }
        Point screen = screenSize();
        int panelW = dp(modeWidthDp(Mode.BALL));
        int panelH = dp(estimatedHeightDp(Mode.BALL));
        int[] pos = CloneLogic.scanCompactPanelPosition(
                screen.x, screen.y, panelW, panelH, dp(8));
        boolean atCompactPosition = params.x == pos[0]
                && params.y == pos[1];
        boolean compactBounds = root.getWidth() > 0
                && root.getHeight() > 0
                && root.getWidth() <= panelW + dp(4)
                && root.getHeight() <= screen.y * 0.40f;
        return CloneLogic.scanCompactLeaseActive(
                store.engineActive(),
                store.waitingMessage().trim().isEmpty(),
                touchingPanel, attached, scanCompact,
                currentMode == Mode.BALL && builtMode == Mode.BALL
                        && barMode(Mode.BALL) && !expanded
                        && !menuOpen,
                builtLayoutPending, atCompactPosition,
                compactBounds);
    }

    /**
     * Lease panel ringkas selama scan grid. True berarti geometri
     * berubah (mode/posisi), sehingga gesture scan pemanggil wajib
     * ditunda sesaat sampai layout baru benar-benar terpasang;
     * false berarti sudah ringkas di posisi scan / sudah pulih.
     * Waiting yang tampil tidak pernah diringkas: teks penuh dan
     * pilihan waiting tetap utuh, scan baru merapatkan panel
     * sesudah waiting dibersihkan oleh pilihan user.
     */
    public synchronized boolean setScanCompact(boolean compact) {
        if (compact) {
            if (!store.engineActive() || touchingPanel
                    || !store.waitingMessage().isEmpty()) {
                return false;
            }
            boolean changed = !scanCompact || expanded || menuOpen
                    || currentMode != Mode.BALL;
            scanCompact = true;
            expanded = false;
            menuOpen = false;
            if (params != null) {
                Point screen = screenSize();
                int[] pos = CloneLogic.scanCompactPanelPosition(
                        screen.x, screen.y, dp(modeWidthDp(Mode.BALL)),
                        dp(estimatedHeightDp(Mode.BALL)), dp(8));
                if (params.x != pos[0] || params.y != pos[1]) {
                    changed = true;
                    params.x = pos[0];
                    params.y = pos[1];
                }
                movedAway = false;
                handler.removeCallbacks(returnFromMoveAway);
            }
            pendingGeometryReason = "scan-ringkas";
            refresh(true);
            return changed;
        }
        if (!scanCompact) return false;
        // Lease gesture yang masih dalam durasi+settle tetap
        // NOT_TOUCHABLE sampai watchdog; geometri boleh pulih.
        scanCompact = false;
        expanded = false;
        menuOpen = false;
        handler.removeCallbacks(returnFromMoveAway);
        movedAway = false;
        if (params != null && userX >= 0 && userY >= 0) {
            params.x = userX;
            params.y = userY;
        }
        pendingGeometryReason = "scan-selesai-pulih";
        refresh(true);
        return true;
    }

    /**
     * Lease lepas-panel untuk satu gesture scan/locate.
     * Cloud 2.0.63/64 membuktikan callback dapat tiba sekitar
     * 1ms sesudah dispatch, jauh sebelum stroke 350-600ms
     * selesai; cloud 2.0.66 membuktikan NOT_TOUCHABLE saja
     * tetap tidak menggerakkan grid. Karena itu root dilepas
     * total dari WindowManager dan ditahan sampai batas
     * pra-dispatch + durasi gesture + settle, lalu watchdog
     * memasang kembali Pause/Berhenti/waiting penuh. Token
     * generasi mencegah lease lama memulihkan lease berikutnya.
     */
    public synchronized long beginScanGesturePassthrough(long holdMs) {
        if (!isScanCompactLeaseActive() || params == null) return 0L;
        long now = SystemClock.elapsedRealtime();
        long until = now + Math.max(0L, holdMs);
        if (scanGesturePassthrough) {
            until = Math.max(until, scanGesturePassthroughUntilMs);
        }
        scanGesturePassthroughGeneration++;
        long token = scanGesturePassthroughGeneration;
        scanGesturePassthrough = true;
        scanGesturePassthroughUntilMs = until;
        params.flags = CloneLogic.scanGestureOverlayFlags(
                params.flags, true);
        params.softInputMode = 0;
        // Cloud 2.0.66 membuktikan NOT_TOUCHABLE saja belum
        // cukup: window overlay sendiri dapat tetap aktif dan
        // gesture selesai tanpa menggerakkan grid. Lepas root
        // benar-benar dari WindowManager sebelum pra-dispatch;
        // watchdog memasangnya kembali sesudah durasi+settle.
        try {
            if (attached && root != null) wm.removeView(root);
            attached = false;
            lastLayoutSignature = "";
            scanGesturePanelDetached = true;
        } catch (Exception e) {
            scanGesturePanelDetached = false;
            scanGesturePassthrough = false;
            scanGesturePassthroughUntilMs = 0L;
            logFailure("melepas panel untuk gesture scan", e);
            return 0L;
        }
        handler.removeCallbacks(scanGesturePassthroughWatchdog);
        handler.postDelayed(scanGesturePassthroughWatchdog,
                Math.max(1L, until - now));
        boolean detached = CloneLogic
                .scanGesturePanelDetachedActive(
                        isScanCompactLeaseActive(), true,
                        scanGesturePanelDetached, attached);
        android.util.Log.i("TsumaScan",
                "[scan-gesture] panel-lepas=" + detached
                        + " token=" + token
                        + " tahan-ms=" + Math.max(0L, until - now));
        return detached ? token : 0L;
    }

    /** Perpanjang lease dari dispatch nyata, token yang sama. */
    public synchronized boolean extendScanGesturePassthrough(
            long token, long holdMs) {
        if (!scanGesturePassthrough
                || token != scanGesturePassthroughGeneration) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        scanGesturePassthroughUntilMs = Math.max(
                scanGesturePassthroughUntilMs,
                now + Math.max(0L, holdMs));
        handler.removeCallbacks(scanGesturePassthroughWatchdog);
        handler.postDelayed(scanGesturePassthroughWatchdog,
                Math.max(1L, scanGesturePassthroughUntilMs - now));
        return true;
    }

    public synchronized boolean setScanGesturePassthrough(
            boolean passthrough) {
        if (passthrough) {
            return beginScanGesturePassthrough(2500L) > 0L;
        }
        if (!scanGesturePassthrough) return false;
        long now = SystemClock.elapsedRealtime();
        if (!CloneLogic.scanGesturePassthroughRestoreDue(
                now, scanGesturePassthroughUntilMs)) {
            handler.removeCallbacks(scanGesturePassthroughWatchdog);
            handler.postDelayed(scanGesturePassthroughWatchdog,
                    Math.max(1L, scanGesturePassthroughUntilMs - now));
            return false;
        }
        return restoreScanGesturePassthroughLocked();
    }

    /**
     * Hanya untuk dispatch yang terbukti tidak pernah terkirim
     * (ditolak/exception sebelum gesture berjalan). Token lama
     * tidak boleh menyentuh lease yang lebih baru.
     */
    public synchronized boolean forceRestoreScanGesturePassthrough(
            long token) {
        if (!scanGesturePassthrough
                || token != scanGesturePassthroughGeneration) {
            return false;
        }
        return restoreScanGesturePassthroughLocked();
    }

    private boolean restoreScanGesturePassthroughLocked() {
        boolean was = scanGesturePassthrough;
        boolean wasDetached = scanGesturePanelDetached;
        scanGesturePassthroughGeneration++;
        scanGesturePassthrough = false;
        scanGesturePanelDetached = false;
        scanGesturePassthroughUntilMs = 0L;
        handler.removeCallbacks(scanGesturePassthroughWatchdog);
        if (params != null) {
            Mode mode = decideMode();
            currentMode = mode;
            if (mode == Mode.WAITING) {
                params.flags &= ~WindowManager.LayoutParams
                        .FLAG_NOT_TOUCHABLE;
                params.flags &= ~WindowManager.LayoutParams
                        .FLAG_NOT_FOCUSABLE;
                params.flags |= WindowManager.LayoutParams
                        .FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
                params.softInputMode = WindowManager.LayoutParams
                        .SOFT_INPUT_STATE_VISIBLE
                        | WindowManager.LayoutParams
                                .SOFT_INPUT_ADJUST_RESIZE;
            } else {
                params.flags = CloneLogic.scanGestureOverlayFlags(
                        params.flags, false);
                params.softInputMode = 0;
            }
        }
        // Pasang kembali mode terkini utuh: bar Pause/Berhenti
        // selama scan, atau kartu waiting penuh bila transisi
        // waiting terjadi di tengah stroke. Di aplikasi sendiri
        // PanelService tetap pemilik tampil/sembunyi; jangan
        // memasang panel di atas MainActivity dari watchdog.
        if (!ownAppForeground
                && (store.engineActive() || isDoneShowing()
                        || !store.panelHidden())) {
            refresh(true);
        }
        boolean restored = CloneLogic
                .scanGesturePanelControlsRestored(
                        false, scanGesturePanelDetached, attached,
                        params == null ? 0 : params.flags);
        android.util.Log.i("TsumaScan",
                "[scan-gesture] panel-pasang=" + restored
                        + " sebelumnya-lepas=" + wasDetached
                        + " mode=" + currentMode);
        return was && restored;
    }

    public synchronized boolean isScanGesturePassthroughActive() {
        return scanGesturePassthrough;
    }

    public synchronized boolean isScanGesturePanelDetached() {
        return scanGesturePanelDetached && !attached;
    }

    private boolean scanGesturePassthroughHoldActiveLocked() {
        return scanGesturePassthrough && !CloneLogic
                .scanGesturePassthroughRestoreDue(
                        SystemClock.elapsedRealtime(),
                        scanGesturePassthroughUntilMs);
    }

    public synchronized boolean isDoneShowing() {
        return doneStatus != null && System.currentTimeMillis() < doneUntil;
    }

    public synchronized void setDone(String status) {
        setDone(status, null);
    }

    public synchronized void setDone(String status, String returnScreen) {
        doneStatus = status;
        doneReturnScreen = returnScreen;
        boolean stopped = status != null
                && status.toLowerCase(java.util.Locale.ROOT)
                        .contains("dihentikan");
        // Konfirmasi Berhenti bertahan sampai Oke: panel tidak menyusut
        // menjadi bola di atas tombol Klon yang masih hidup, sehingga
        // tap ulang koordinat lama tidak tembus ke Clone App.
        doneUntil = stopped ? Long.MAX_VALUE
                : System.currentTimeMillis() + 8000L;
        menuOpen = false;
        expanded = false;
        boolean wasScanCompact = scanCompact;
        scanCompact = false;
        if ((movedAway || wasScanCompact) && params != null
                && userX >= 0 && userY >= 0) {
            handler.removeCallbacks(returnFromMoveAway);
            movedAway = false;
            params.x = userX;
            params.y = userY;
        }
        handler.removeCallbacks(doneTimeout);
        if (!stopped) handler.postDelayed(doneTimeout, 8000L);
        refresh(true);
    }

    // ------------------------------------------------------------------ mode

    private Mode decideMode() {
        if (store.engineActive()) {
            // Run baru selalu mulai dari bar kendali ringkas yang jelas,
            // bukan kartu expanded sisa run sebelumnya.
            if (expandedRunId != store.engineRunId()) {
                expandedRunId = store.engineRunId();
                expanded = false;
            }
            menuOpen = false;
            String waiting = store.waitingMessage();
            if (waiting != null && !waiting.trim().isEmpty()) {
                if (CloneLogic.waitingPanelMinimized(waitingMinimized,
                        waitingMinimizedRunId, waitingMinimizedRevision,
                        store.engineRunId(), store.waitingAt())) {
                    return Mode.BALL;
                }
                // Waiting baru tidak boleh tersembunyi oleh minimize lama.
                waitingMinimized = false;
                return Mode.WAITING;
            }
            waitingMinimized = false;
            // Scan grid: bar ringkas saja, kartu expanded tidak
            // boleh menutup koridor swipe. Pause/Berhenti tetap ada.
            if (scanCompact) return Mode.BALL;
            return expanded ? Mode.RUNNING : Mode.BALL;
        }
        expanded = false;
        if (isDoneShowing()) return Mode.DONE;
        if (menuOpen) return Mode.MENU;
        return Mode.BALL;
    }

    private boolean barMode(Mode mode) {
        return mode == Mode.DONE || (mode == Mode.BALL && store.engineActive());
    }

    private String structureKey(Mode mode) {
        StringBuilder sb = new StringBuilder();
        sb.append(mode).append('|').append(barMode(mode)).append('|')
                .append(scanCompact).append('|')
                .append(store.night()).append('|').append(store.showRomaji())
                .append('|').append(store.showArti()).append('|')
                .append(store.engineJob()).append('|')
                .append(store.engineRunId()).append('|')
                .append(store.stoppedRunId());
        if (mode == Mode.WAITING) {
            // Pause/Lanjut waiting diperbarui in-place; state jeda tidak
            // boleh membangun ulang kartu dan mengganti tombol Berhenti.
            sb.append('|').append(CloneLogic.waitingStructureToken(
                            store.engineRunId(), store.waitingKind(),
                            store.waitingAt(), store.waitingMessage()))
                    .append('|')
                    .append(store.waitingSuggestion()).append('|')
                    .append(store.waitingSuggestedStart()).append('|')
                    .append(store.waitingSuggestedEnd()).append('|')
                    .append(store.job1RangeManual()).append('|')
                    .append(store.job1RangeStart()).append('|')
                    .append(store.job1RangeEnd());
        }
        return sb.toString();
    }

    public synchronized void refresh() {
        refresh(false);
    }

    /**
     * Rekonsiliasi isi panel. Tidak memasang jendela yang belum terpasang
     * kecuali lewat jalur ini dari PanelService yang sudah memutuskan
     * panel boleh tampil.
     */
    public synchronized void refresh(boolean force) {
        try {
            Mode mode = decideMode();
            currentMode = mode;
            String key = structureKey(mode);
            if (root == null) {
                root = new FrameLayout(ctx);
                // Root hanya wadah; kontrol anak yang menerima sentuhan.
                // Root clickable dapat menelan tap pada area transparan
                // sisa bounds panel di atas aplikasi sendiri.
                root.setClickable(false);
                root.setFocusable(false);
                root.setImportantForAccessibility(
                        View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                root.setContentDescription("Panel melayang Tsuma");
                if (android.os.Build.VERSION.SDK_INT
                        >= android.os.Build.VERSION_CODES.P) {
                    root.setAccessibilityPaneTitle("Panel melayang Tsuma");
                }
            }
            String controlState = store.engineRunId() + "|" + mode + "|"
                    + store.enginePaused() + "|"
                    + (!store.waitingMessage().isEmpty()) + "|" + expanded;
            boolean controlTransition =
                    !controlState.equals(lastControlStateSignature);
            if (controlTransition) {
                lastControlStateSignature = controlState;
                pendingGeometryReason = "transisi-" + mode
                        + (store.enginePaused() ? "-paused" : "-running");
                // Sesudah Pause/WAITING mesin tidak bertindak; panel yang
                // sempat menghindar kembali ke home sebelum tap berikutnya.
                if (movedAway && !touchingPanel
                        && (store.enginePaused() || mode == Mode.WAITING)) {
                    returnHome("return-transisi-pause-waiting");
                }
            }
            boolean rebuild = root.getChildCount() == 0
                    || !key.equals(structureKey)
                    || (force && !CloneLogic.panelGeometryLocked(
                            store.engineActive()));
            if (rebuild
                    && !(touchingPanel && attached
                            && root.getChildCount() > 0)) {
                if (dynManual != null) manualDraft = dynManual.getText().toString();
                structureKey = key;
                builtMode = mode;
                builtLayoutPending = true;
                root.post(() -> builtLayoutPending = false);
                dynTitle = null;
                dynStatus = null;
                dynStatusIsLatest = false;
                dynLog = null;
                dynLogScroll = null;
                dynPause = null;
                dynStop = null;
                dynPauseLong = false;
                dynPauseWaiting = false;
                dynManual = null;
                waitingTouchByButton.clear();
                root.removeAllViews();
                root.addView(buildView(mode),
                        new FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                FrameLayout.LayoutParams.WRAP_CONTENT));
            }
            updateDynamic(mode);
            ensureAttached(mode);
            // Tinggi aktual baru diketahui sesudah layout rebuild/
            // teks dinamis berubah; reclamp sekali agar ekor kartu/
            // bar tidak terpotong di bawah layar. ScanCompact dan
            // sentuhan aktif tidak digeser dari sini.
            if (root != null && attached && !touchingPanel
                    && !scanCompact) {
                final Mode reclampMode = mode;
                root.post(() -> {
                    synchronized (Overlay.this) {
                        if (!attached || touchingPanel || scanCompact
                                || currentMode != reclampMode) return;
                        clampParams(reclampMode);
                        updateLayoutQuietly();
                    }
                });
            }
            logGeometry(pendingGeometryReason);
            pendingGeometryReason = "refresh";
            if (mode == Mode.DONE && doneStatus != null) {
                long remaining = doneUntil - System.currentTimeMillis();
                handler.removeCallbacks(doneTimeout);
                if (remaining <= 0) {
                    doneStatus = null;
                    doneReturnScreen = null;
                    doneUntil = 0L;
                    refresh(true);
                } else if (remaining <= 60000L) {
                    // doneUntil=MAX (Berhenti) tidak boleh dijadwalkan:
                    // postDelayed overflow dan konfirmasi hilang seketika.
                    handler.postDelayed(doneTimeout, remaining);
                }
            }
        } catch (Exception e) {
            // Satu error render tidak boleh membunuh proses/panel.
            logFailure("memperbarui panel", e);
        }
    }

    private void updateDynamic(Mode mode) {
        if (dynStatus != null && (dynStatusIsLatest || mode == Mode.WAITING
                || mode == Mode.DONE)) {
            String text;
            if (mode == Mode.DONE) text = doneStatus != null ? doneStatus : latestStatus();
            else if (mode == Mode.WAITING) text = store.waitingMessage();
            else text = latestStatus();
            if (text == null) text = "";
            if (!text.equals(dynStatus.getText().toString())) dynStatus.setText(text);
        }
        if (dynTitle != null && barMode(mode)) {
            String title = mode == Mode.DONE
                    ? (doneStatus != null
                            && (doneStatus.toLowerCase(java.util.Locale.ROOT)
                                    .contains("berhenti")
                                    || doneStatus.toLowerCase(
                                            java.util.Locale.ROOT)
                                            .contains("dihentikan"))
                            ? "Tsuma · berhenti" : "Tsuma · selesai")
                    : "Tsuma";
            if (!title.equals(dynTitle.getText().toString())) dynTitle.setText(title);
        }
        if (dynPause != null && !touchingPanel) {
            String label = dynPauseWaiting
                    ? (store.enginePaused()
                            ? "Lanjut dari jeda" : "Pause dulu ya")
                    : store.enginePaused()
                            ? (dynPauseLong ? "Lanjut ya, anata" : "Lanjut")
                            : (dynPauseLong ? "Pause dulu ya" : "Pause");
            if (!label.equals(dynPause.getText().toString())) {
                dynPause.setText(label);
                pendingGeometryReason = "label-pause-lanjut-in-place";
            }
            markControl(dynPause, store.enginePaused()
                    ? "Lanjut pekerjaan Tsuma" : "Pause pekerjaan Tsuma");
        }
        if (dynLog != null) {
            String text = logTailText();
            if (!text.equals(dynLog.getText().toString())) {
                boolean nearBottom = true;
                if (dynLogScroll != null && dynLogScroll.getChildCount() > 0) {
                    View child = dynLogScroll.getChildAt(0);
                    int bottom = child.getBottom()
                            - (dynLogScroll.getHeight() + dynLogScroll.getScrollY());
                    nearBottom = bottom < dp(48);
                }
                dynLog.setText(text);
                if (nearBottom && dynLogScroll != null) {
                    dynLogScroll.post(() -> dynLogScroll.fullScroll(View.FOCUS_DOWN));
                }
            }
        }
    }

    private String logTailText() {
        List<String> lines = store.logLines();
        if (lines == null || lines.isEmpty()) return "belum ada catatan, anata";
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, lines.size() - 12);
        for (int i = from; i < lines.size(); i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    // ------------------------------------------------------------ window ops

    private int dp(float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    private int modeWidthDp(Mode mode) {
        int wanted = barMode(mode) ? 344 : mode == Mode.BALL ? 52 : 304;
        int screenDp = Math.round(screenSize().x
                / ctx.getResources().getDisplayMetrics().density);
        if (mode == Mode.BALL && !barMode(mode)) {
            return Math.max(52, Math.min(wanted, screenDp - 16));
        }
        return Math.max(180, Math.min(wanted, screenDp - 16));
    }

    private void ensureAttached(Mode mode) {
        if (wm == null || root == null) return;
        if (!CloneLogic.scanGesturePanelReattachAllowed(
                scanGesturePassthrough, scanGesturePanelDetached,
                SystemClock.elapsedRealtime(),
                scanGesturePassthroughUntilMs)) {
            // Refresh/reconcile/heartbeat di tengah stroke tidak
            // boleh memasang kembali window yang sengaja dilepas.
            return;
        }
        if (scanGesturePassthrough && scanGesturePanelDetached) {
            restoreScanGesturePassthroughLocked();
            return;
        }
        if (params == null) {
            params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.START;
            Point screen = screenSize();
            int x = store.panelX();
            int y = store.panelY();
            params.x = x >= 0 ? x : Math.max(0, screen.x - dp(60));
            params.y = y >= 0 ? y : dp(180);
            userX = params.x;
            userY = params.y;
        }
        // Mode menunggu harus bisa diketik tanpa tembus ke bawah (v1.2).
        if (mode == Mode.WAITING
                && !scanGesturePassthroughHoldActiveLocked()) {
            if (scanGesturePassthrough) {
                restoreScanGesturePassthroughLocked();
            }
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
            params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        } else if (scanGesturePassthroughHoldActiveLocked()) {
            // Termasuk transisi waiting/done/scan-selesai di tengah
            // stroke: panel tetap tembus sampai durasi+settle habis.
            params.flags = CloneLogic.scanGestureOverlayFlags(
                    params.flags, true);
            params.softInputMode = 0;
        } else {
            if (scanGesturePassthrough) {
                restoreScanGesturePassthroughLocked();
            }
            params.flags = CloneLogic.scanGestureOverlayFlags(
                    params.flags, false);
            params.softInputMode = 0;
        }
        params.setTitle("Panel melayang Tsuma");
        anchorActiveBar(mode);
        positionForOwnApp(mode);
        if (scanCompact && mode == Mode.BALL) {
            Point screen = screenSize();
            int[] pos = CloneLogic.scanCompactPanelPosition(
                    screen.x, screen.y, dp(modeWidthDp(Mode.BALL)),
                    dp(estimatedHeightDp(Mode.BALL)), dp(8));
            params.x = pos[0];
            params.y = pos[1];
        }
        clampParams(mode);
        if (!attached) {
            try {
                wm.addView(root, params);
                attached = true;
            } catch (Exception e) {
                attached = false;
                logFailure("memasang panel", e);
            }
        } else {
            updateLayoutQuietly();
        }
    }

    /**
     * Run aktif baru selalu mulai di jangkar yang sama, bukan posisi
     * bola lama: bar 344dp tengah horizontal, y=180dp seperti posisi
     * awal v1. User tetap boleh drag sesudahnya; moveAwayFrom hanya
     * menggeser sementara bila target/dialog tertutup lalu kembali.
     * Geometri dicatat sekali agar cloud dapat mengetuk koordinat
     * terukur walaupun uiautomator tidak memuat window overlay.
     */
    private void anchorActiveBar(Mode mode) {
        if (params == null || touchingPanel
                || !store.engineActive()
                || !(barMode(mode) || mode == Mode.RUNNING
                        || mode == Mode.WAITING)) return;
        long runId = store.engineRunId();
        if (runId <= 0L || anchoredRunId == runId) return;
        Point screen = screenSize();
        int barW = dp(modeWidthDp(Mode.BALL));
        int barH = dp(62);
        int[] anchor = CloneLogic.activeBarAnchor(screen.x, screen.y,
                barW, barH, dp(8), dp(180));
        params.x = anchor[0];
        params.y = anchor[1];
        userX = params.x;
        userY = params.y;
        movedAway = false;
        handler.removeCallbacks(returnFromMoveAway);
        anchoredRunId = runId;
        pendingGeometryReason = "jangkar-run-baru";
        // Bounds dicatat logGeometry sesudah clamp/layout aktual,
        // bukan dari koordinat pra-clamp yang bisa berbeda di layar.
    }

    /** Kembali deterministik ke home; hanya sentuhan yang menunda. */
    private void returnHome(String reason) {
        if (params == null || userX < 0 || userY < 0) return;
        if (touchingPanel) {
            handler.removeCallbacks(returnFromMoveAway);
            handler.postDelayed(returnFromMoveAway, 250L);
            return;
        }
        handler.removeCallbacks(returnFromMoveAway);
        movedAway = false;
        if (scanCompact) {
            Point screen = screenSize();
            int[] pos = CloneLogic.scanCompactPanelPosition(
                    screen.x, screen.y, dp(modeWidthDp(Mode.BALL)),
                    dp(estimatedHeightDp(Mode.BALL)), dp(8));
            params.x = pos[0];
            params.y = pos[1];
        } else {
            params.x = userX;
            params.y = userY;
        }
        clampParams(currentMode);
        updateLayoutQuietly();
        pendingGeometryReason = reason;
        logGeometry(reason);
    }

    /** Bounds panel aktual untuk memilih segmen swipe tanpa menggesernya. */
    public synchronized android.graphics.Rect bounds() {
        if ((!attached && !scanGesturePanelDetached)
                || params == null) return null;
        // Sesudah transisi waiting->scan, root dapat masih memuat
        // tinggi kartu waiting raksasa sebelum layout bar ringkas
        // selesai. Bounds basi itu membuat semua segmen swipe scan
        // null; ukuran mode yang benar-benar dibangun yang dipakai.
        boolean measuredCurrent = root != null && builtMode == currentMode
                && !builtLayoutPending;
        int w = measuredCurrent && root.getWidth() > 0
                ? root.getWidth() : dp(modeWidthDp(currentMode));
        int h = measuredCurrent && root.getHeight() > 0
                ? root.getHeight() : dp(estimatedHeightDp(currentMode));
        return new android.graphics.Rect(params.x, params.y,
                params.x + w, params.y + h);
    }

    private String viewBounds(View view) {
        if (view == null || view.getWidth() <= 0 || view.getHeight() <= 0) {
            return "-";
        }
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return "[" + loc[0] + "," + loc[1] + "]["
                + (loc[0] + view.getWidth()) + ","
                + (loc[1] + view.getHeight()) + "]";
    }

    /**
     * Bukti geometri tiap transisi kendali. Signature mencegah banjir:
     * status/log/heartbeat dengan bounds sama tidak menulis ulang,
     * sedangkan Pause/Lanjut/avoidance/return/drag/mode selalu tercatat.
     */
    private void logGeometry(final String reason) {
        if (root == null || params == null || !store.engineActive()) return;
        root.post(() -> {
            synchronized (Overlay.this) {
                if (params == null || !store.engineActive()) return;
                String pauseBounds = viewBounds(dynPause);
                String stopBounds = viewBounds(dynStop);
                if ("-".equals(pauseBounds) && barMode(currentMode)) {
                    int density = Math.max(1, Math.round(
                            ctx.getResources().getDisplayMetrics().density));
                    int[] b = CloneLogic.activeBarButtonBounds(params.x,
                            params.y, dp(modeWidthDp(Mode.BALL)), density);
                    pauseBounds = "[" + b[0] + "," + b[1] + "]["
                            + b[2] + "," + b[3] + "]";
                    stopBounds = "[" + b[4] + "," + b[5] + "]["
                            + b[6] + "," + b[7] + "]";
                }
                int w = root.getWidth() > 0 ? root.getWidth()
                        : dp(modeWidthDp(currentMode));
                int h = root.getHeight() > 0 ? root.getHeight()
                        : dp(estimatedHeightDp(currentMode));
                String signature = store.engineRunId() + "|" + currentMode
                        + "|" + store.enginePaused() + "|"
                        + (!store.waitingMessage().isEmpty()) + "|"
                        + params.x + "," + params.y + "," + w + "," + h
                        + "|" + pauseBounds + "|" + stopBounds + "|"
                        + movedAway + "|" + userX + "," + userY;
                if (signature.equals(lastGeometrySignature)) return;
                lastGeometrySignature = signature;
                store.addLog("[panel] geometri alasan=" + reason
                        + " run=" + store.engineRunId()
                        + " mode=" + currentMode
                        + " paused=" + store.enginePaused()
                        + " waiting=" + (!store.waitingMessage().isEmpty())
                        + " panel=[" + params.x + "," + params.y + "]["
                        + (params.x + w) + "," + (params.y + h) + "]"
                        + " Pause=" + pauseBounds
                        + " Berhenti=" + stopBounds
                        + " movedAway=" + movedAway
                        + " home=[" + userX + "," + userY + "].");
            }
        });
    }

    public synchronized void setOwnAppForeground(boolean foreground) {
        if (ownAppForeground == foreground) return;
        ownAppForeground = foreground;
        if (params != null) {
            positionForOwnApp(currentMode);
            clampParams(currentMode);
            updateLayoutQuietly();
        }
    }

    /**
     * DONE di aplikasi sendiri tengah-bawah. Run aktif/WAITING tidak
     * dipindah oleh foreground aplikasi sendiri: panel memang sembunyi
     * di sana, dan saat keluar bounds Pause/Berhenti harus sama persis.
     */
    private void positionForOwnApp(Mode mode) {
        if (params == null || store.engineActive()) return;
        boolean centerBottom = ownAppForeground && mode == Mode.DONE;
        if (centerBottom) {
            if (savedX < 0) {
                savedX = params.x;
                savedY = params.y;
            }
            Point screen = screenSize();
            int width = dp(modeWidthDp(mode));
            params.x = Math.max(dp(8), (screen.x - width) / 2);
            params.y = Math.max(dp(8), screen.y - dp(190));
        } else if (savedX >= 0) {
            params.x = savedX;
            params.y = savedY;
            savedX = -1;
            savedY = -1;
        }
    }

    private void clampParams(Mode mode) {
        if (params == null) return;
        Point screen = screenSize();
        int width = dp(modeWidthDp(mode));
        // Estimasi mode hanya lantai: tinggi aktual terukur (kartu
        // sampai layar-48dp, bar teks panjang) wajib menang, kalau
        // tidak ekor kartu/bar terpotong di bawah layar. Reclamp
        // sesudah layout di refresh menutup tinggi basi saat rebuild.
        int measuredPx = root != null ? root.getHeight() : 0;
        int height = CloneLogic.panelEffectiveHeightDp(
                dp(estimatedHeightDp(mode)), measuredPx, screen.y);
        if (CloneLogic.panelGeometryLocked(store.engineActive())
                || barMode(mode)) {
            int[] clamped = CloneLogic.clampPanelPosition(params.x,
                    params.y, width,
                    Math.min(height, Math.max(dp(62), screen.y - dp(16))),
                    screen.x, screen.y);
            params.x = clamped[0];
            params.y = clamped[1];
            return;
        }
        params.x = clamp(params.x, 0, Math.max(0, screen.x - width));
        // Bola/menu idle yang menempel kanan mempertahankan tepi kanan.
        if (!movedAway && !draggingPanel && userX >= 0
                && userX + width >= screen.x - dp(24)) {
            params.x = Math.max(0, screen.x - width);
        }
        int maxY = Math.max(0, screen.y - Math.min(height,
                Math.max(dp(160), screen.y - dp(32))));
        if (!movedAway) params.y = clamp(params.y, 0, maxY);
        else params.y = clamp(params.y, 0, Math.max(0, screen.y - dp(48)));
    }

    private int estimatedHeightDp(Mode mode) {
        switch (mode) {
            case MENU: return 520;
            case WAITING: return 592;
            case RUNNING: return 592;
            case DONE: return 130;
            case BALL:
            default: return barMode(mode) ? 130 : 52;
        }
    }

    private void updateLayoutQuietly() {
        if (!attached || root == null || params == null) return;
        String signature = params.x + "|" + params.y + "|" + params.flags
                + "|" + params.softInputMode + "|" + currentMode
                + "|" + modeWidthDp(currentMode);
        if (signature.equals(lastLayoutSignature)) return;
        try {
            wm.updateViewLayout(root, params);
            lastLayoutSignature = signature;
        } catch (Exception e) {
            attached = false;
            lastLayoutSignature = "";
            logFailure("menggeser panel", e);
        }
    }

    private void detach() {
        if (root != null && attached) {
            try {
                wm.removeView(root);
            } catch (Exception ignored) { }
        }
        attached = false;
        lastLayoutSignature = "";
    }

    private Point screenSize() {
        Point p = new Point();
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                android.graphics.Rect b = wm.getCurrentWindowMetrics().getBounds();
                p.x = b.width();
                p.y = b.height();
            } else {
                wm.getDefaultDisplay().getRealSize(p);
            }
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

    private void logFailure(String what, Exception e) {
        try {
            store.addLog("Panel gagal " + what + " ("
                    + e.getClass().getSimpleName() + "), anata.");
        } catch (Exception ignored) { }
    }

    /**
     * Geser panel hanya bila benar-benar menutupi target/dialog nyata,
     * sejauh yang perlu ke posisi aman terdekat. Return deterministik
     * 800ms sesudah avoidance terakhir, termasuk saat RUNNING; Pause/
     * WAITING/sentuhan membatalkan gesture dan tidak menggeser panel.
     */
    public synchronized boolean moveAwayFrom(int px, int py) {
        return moveAwayFromRect(px, py, px, py);
    }

    /** True bila panel berpindah/baru berpindah; pemanggil menunda gesture. */
    public synchronized boolean moveAwayFromRect(int left, int top, int right, int bottom) {
        if (!attached || root == null || params == null) return false;
        if (touchingPanel || store.enginePaused()
                || currentMode == Mode.WAITING
                || !store.waitingMessage().isEmpty()) {
            return true; // pemanggil wajib membatalkan gesture
        }
        int w = root.getWidth() > 0 ? root.getWidth() : dp(modeWidthDp(currentMode));
        int h = root.getHeight() > 0 ? root.getHeight() : dp(estimatedHeightDp(currentMode));
        Point screen = screenSize();
        int[] safe = CloneLogic.nearestSafePanelPosition(
                left, top, right, bottom, params.x, params.y, w, h,
                screen.x, screen.y, dp(8));
        if (safe[0] == params.x && safe[1] == params.y) {
            if (movedAway) {
                long elapsed = System.currentTimeMillis() - lastMoveAwayAt;
                handler.removeCallbacks(returnFromMoveAway);
                handler.postDelayed(returnFromMoveAway, Math.max(50L,
                        CloneLogic.PANEL_AVOIDANCE_RETURN_MS - elapsed));
                // Panel baru saja berpindah: gesture tetap ditunda agar
                // tidak mengenai posisi lama di cloud lambat.
                return elapsed < 350L;
            }
            return false;
        }
        if (!movedAway && (userX < 0 || userY < 0)) {
            userX = params.x;
            userY = params.y;
        }
        movedAway = true;
        lastMoveAwayAt = System.currentTimeMillis();
        params.x = safe[0];
        params.y = safe[1];
        clampParams(currentMode);
        updateLayoutQuietly();
        handler.removeCallbacks(returnFromMoveAway);
        handler.postDelayed(returnFromMoveAway,
                CloneLogic.PANEL_AVOIDANCE_RETURN_MS);
        logGeometry("avoidance-target-dialog");
        return true;
    }

    // ----------------------------------------------------------------- views

    private View buildView(Mode mode) {
        Theme theme = new Theme(store.night());
        switch (mode) {
            case MENU: return buildMenu(theme);
            case RUNNING: return buildRunning(theme);
            case WAITING: return buildWaiting(theme);
            case DONE: return buildBar(theme, true);
            case BALL:
            default:
                return barMode(mode) ? buildBar(theme, false) : buildBall(theme);
        }
    }

    private View ballView(Theme theme, int diameterDp) {
        // Custom view persegi persis + drawCircle; oval lama bisa lonjong
        // bila bounds parent tidak persegi.
        TsumaBallView ball = new TsumaBallView(
                ctx, diameterDp, theme.accent, theme.onAccent);
        ball.setContentDescription("Bola panel Tsuma");
        ball.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return ball;
    }

    private View buildBall(Theme theme) {
        View ball = ballView(theme, 48);
        ball.setLayoutParams(new FrameLayout.LayoutParams(dp(48), dp(48)));
        ball.setClickable(true);
        Runnable openMenu = () -> {
            menuOpen = true;
            refresh(true);
        };
        ball.setOnClickListener(v -> openMenu.run());
        attachDrag(ball, openMenu);
        return ball;
    }

    /**
     * DOWN tombol kendali langsung membatalkan tick/gesture tertunda,
     * bukan menunggu click UP. Sentuhan juga menahan rebuild/return.
     */
    private void attachControlTouch(View view, long runId, String source,
                                    String control) {
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touchingPanel = true;
                handler.removeCallbacks(returnFromMoveAway);
                if (!"Oke".equals(control)) {
                    String actual = control;
                    if (v instanceof Button) {
                        String label = ((Button) v).getText().toString();
                        if (label.startsWith("Lanjut")) actual = "Lanjut";
                        else if (label.startsWith("Pause")) actual = "Pause";
                        else if (label.startsWith("Berhenti")) actual = "Berhenti";
                    }
                    callbacks.onControlDown(runId, source, actual);
                }
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                touchingPanel = false;
                if (movedAway) {
                    handler.removeCallbacks(returnFromMoveAway);
                    handler.postDelayed(returnFromMoveAway, 100L);
                }
            }
            return false;
        });
    }

    private void markControl(Button button, String description) {
        button.setContentDescription(description);
        button.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        button.setFocusable(true);
        button.setFocusableInTouchMode(false);
    }

    /** Bar pill 344dp saat mesin aktif / selesai (v1.2). */
    private View buildBar(Theme theme, boolean done) {
        // Baris kontrol tetap di atas dengan geometri Pause/Berhenti
        // persis seperti sebelumnya; status penuh di bawahnya selebar
        // bar dan auto-height, tidak lagi terpotong kolom sempit
        // 2 baris di antara bola dan tombol.
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(5), dp(5), dp(8), dp(8));
        bar.setBackground(theme.rounded(theme.bg, 28f, ctx));
        bar.setClickable(true);
        bar.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bar.setContentDescription(done
                ? "Panel status selesai Tsuma"
                : "Panel kendali pekerjaan Tsuma");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                dp(modeWidthDp(done ? Mode.DONE : Mode.BALL)),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bar.setLayoutParams(lp);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        View ball = ballView(theme, 48);
        row.addView(ball, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(9), dp(2), dp(4), dp(2));
        dynTitle = theme.text(ctx, done ? "Tsuma · selesai" : "Tsuma",
                12f, theme.ink, true);
        dynTitle.setMinHeight(dp(18));
        dynTitle.setIncludeFontPadding(false);
        dynTitle.setSingleLine(true);
        col.addView(dynTitle);
        row.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (done) {
            Button ok = theme.button(ctx, "Oke", true);
            markControl(ok, "Tutup status selesai Tsuma");
            ok.setOnClickListener(v -> {
                handler.removeCallbacks(doneTimeout);
                String target = doneReturnScreen;
                doneStatus = null;
                doneReturnScreen = null;
                doneUntil = 0L;
                refresh(true);
                // OK langsung menutup info; bila ada halaman asal, OK juga
                // langsung kembali ke sana, tidak diam di Clone App.
                if (target != null && !target.isEmpty()) callbacks.onDoneOk(target);
            });
            ok.setMinHeight(dp(52));
            attachControlTouch(ok, store.engineRunId(), "panel-done", "Oke");
            row.addView(ok, new LinearLayout.LayoutParams(dp(72), dp(52)));
        } else {
            dynPauseLong = false;
            dynPause = theme.button(ctx, store.enginePaused() ? "Lanjut" : "Pause", true);
            dynPause.setContentDescription(store.enginePaused()
                    ? "Lanjut pekerjaan Tsuma" : "Pause pekerjaan Tsuma");
            final long runId = store.engineRunId();
            dynPause.setTag(runId);
            dynPause.setOnClickListener(v -> {
                if ("Lanjut".equals(((Button) v).getText().toString())) {
                    callbacks.onResume(runId, "panel-bar");
                } else callbacks.onPause(runId, "panel-bar");
            });
            dynStop = theme.button(ctx, "Berhenti", false);
            markControl(dynStop, "Berhenti pekerjaan Tsuma");
            dynStop.setTag(runId);
            dynStop.setOnClickListener(v -> callbacks.onStop(runId, "panel-bar"));
            attachControlTouch(dynPause, runId, "panel-bar",
                    store.enginePaused() ? "Lanjut" : "Pause");
            attachControlTouch(dynStop, runId, "panel-bar", "Berhenti");
            // Urutan/ukuran sama di semua permukaan; label in-place.
            dynPause.setMinHeight(dp(52));
            dynStop.setMinHeight(dp(52));
            row.addView(dynPause, new LinearLayout.LayoutParams(dp(84), dp(52)));
            LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(
                    dp(96), dp(52));
            stopLp.leftMargin = dp(8);
            row.addView(dynStop, stopLp);
        }

        bar.addView(row, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        dynStatus = theme.text(ctx, latestStatus(), 12f, theme.muted, false);
        dynStatusIsLatest = true;
        dynStatus.setIncludeFontPadding(false);
        dynStatus.setPadding(dp(8), dp(4), dp(8), dp(2));
        dynStatus.setImportantForAccessibility(
                View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        dynStatus.setAccessibilityLiveRegion(
                View.ACCESSIBILITY_LIVE_REGION_POLITE);
        bar.addView(dynStatus, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Drag/expand hanya dari bola/status. Tap meleset di celah
        // Pause-Berhenti tidak membuka kartu dan tidak menggeser bar.
        Runnable expand = () -> {
            if (!done) {
                if (!store.waitingMessage().trim().isEmpty()) {
                    // Ketuk bola/bar membuka lagi waiting penuh.
                    waitingMinimized = false;
                    expanded = false;
                    pendingGeometryReason = "expand-waiting-penuh";
                } else {
                    expanded = true;
                    pendingGeometryReason = "expand-kartu-running";
                }
                refresh(true);
            }
        };
        ball.setClickable(true);
        ball.setOnClickListener(v -> expand.run());
        col.setClickable(true);
        col.setOnClickListener(v -> expand.run());
        dynStatus.setClickable(true);
        dynStatus.setOnClickListener(v -> expand.run());
        attachDrag(ball, expand);
        attachDrag(col, expand);
        attachDrag(dynStatus, expand);
        return bar;
    }

    /** Kecilkan kartu besar ke bola (menu) atau bar kendali. */
    private void minimizeCard() {
        if (scanCompact) return;
        if (!store.waitingMessage().trim().isEmpty()) {
            waitingMinimized = true;
            waitingMinimizedRunId = store.engineRunId();
            waitingMinimizedRevision = store.waitingAt();
            expanded = false;
            pendingGeometryReason = "kecilkan-waiting-ke-bar";
        } else if (store.engineActive()) {
            expanded = false;
            pendingGeometryReason = "kecilkan-ke-bar";
        } else {
            menuOpen = false;
            pendingGeometryReason = "kecilkan-ke-bola";
        }
        refresh(true);
    }

    /**
     * Logo 妻 header adalah toggle: ketuk tanpa geser mengecilkan,
     * drag tetap menggeser panel (attachDrag membedakan keduanya dan
     * mengonsumsi sentuhan agar tidak tembus). Dipasang sesudah
     * attachDragRecursive agar tidak tertimpa drag tanpa tap.
     */
    private void attachHeaderLogoToggle(LinearLayout head) {
        if (head == null || head.getChildCount() == 0) return;
        View logo = head.getChildAt(0);
        logo.setClickable(true);
        logo.setContentDescription("Kecilkan panel Tsuma");
        // ACTION_CLICK aksesibilitas (TalkBack/switch) tidak lewat
        // touch listener; tanpa click listener logo yang diumumkan
        // sebagai Kecilkan tidak melakukan apa-apa.
        logo.setOnClickListener(v -> {
            if (CloneLogic.panelHeaderLogoTapMinimizes(true,
                    scanCompact, false)) {
                minimizeCard();
            }
        });
        attachDrag(logo, () -> {
            if (CloneLogic.panelHeaderLogoTapMinimizes(true,
                    scanCompact, false)) {
                minimizeCard();
            }
        }, true);
    }

    private LinearLayout panelCard(Theme theme) {
        LinearLayout card = theme.column(ctx);
        int pad = dp(15);
        card.setPadding(pad, pad, pad, pad);
        card.setBackground(theme.rounded(theme.bg, 26f, ctx));
        card.setClickable(true);
        card.setLayoutParams(new LinearLayout.LayoutParams(
                dp(modeWidthDp(Mode.MENU) - 4), LinearLayout.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private LinearLayout cardHeader(Theme theme, LinearLayout card,
                                    String title, String status) {
        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(ballView(theme, 48),
                new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(10), 0, 0, 0);
        boolean menuTitle = !"Tsuma".equals(title);
        dynTitle = theme.text(ctx, title, menuTitle ? 13f : 12f,
                menuTitle ? theme.accentDark : theme.ink, true);
        dynTitle.setMinHeight(dp(Math.round(20f
                * ctx.getResources().getConfiguration().fontScale)));
        dynTitle.setIncludeFontPadding(false);
        dynTitle.setSingleLine(true);
        col.addView(dynTitle);
        dynStatus = theme.text(ctx, status == null ? "" : status, 12f, theme.muted, false);
        dynStatus.setMinHeight(dp(Math.round(28f
                * ctx.getResources().getConfiguration().fontScale)));
        dynStatus.setIncludeFontPadding(false);
        dynStatusIsLatest = "Tsuma".equals(title)
                && status != null && status.equals(latestStatus());
        col.addView(dynStatus);
        head.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(head);
        return head;
    }

    private Button menuButton(Theme theme, String label, boolean primary,
                              View.OnClickListener listener) {
        Button b = theme.button(ctx, label, primary);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(7);
        b.setLayoutParams(lp);
        b.setMinHeight(dp(48));
        b.setEnabled(true);
        b.setSingleLine(false);
        markControl(b, label);
        b.setOnClickListener(listener);
        return b;
    }

    private Button waitingButton(Theme theme, String label, boolean primary,
                                 String choice, long runId,
                                 long waitingRevision,
                                 View.OnClickListener listener) {
        Button b = menuButton(theme, label, primary, listener);
        waitingTouchByButton.put(b,
                new WaitingTouch(choice, runId, waitingRevision));
        return b;
    }

    private TextView statusBox(Theme theme, String text, float size, int color) {
        TextView t = theme.text(ctx, text, size, color, false);
        t.setPadding(dp(11), dp(9), dp(11), dp(9));
        t.setBackground(theme.rounded(theme.card, 999f, ctx));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(9);
        t.setLayoutParams(lp);
        return t;
    }

    private View buildMenu(Theme theme) {
        LinearLayout card = panelCard(theme);
        String greeting = "Selamat pulang, sayang. Hari ini mau kubantu apa?";
        LinearLayout head = cardHeader(theme, card, "おかえり、あなた",
                store.showRomaji() ? "Okaeri, anata" : "");
        if (store.showArti()) {
            TextView arti = theme.text(ctx, greeting, 12f, theme.ink, false);
            arti.setPadding(dp(58), 0, 0, 0);
            card.addView(arti);
        }
        card.addView(menuButton(theme, "Pekerjaan 1 · Tambah VMOSCloud", true,
                v -> { menuOpen = false; callbacks.onOpenJob(1); }));
        card.addView(menuButton(theme, "Pekerjaan 2 · Masuk VMOSCloud", false,
                v -> { menuOpen = false; callbacks.onOpenJob(2); }));
        String status = latestStatus();
        card.addView(statusBox(theme,
                "Status terakhir: " + (status == null || status.isEmpty()
                        ? "belum ada, anata" : status), 12f, theme.muted));
        card.addView(menuButton(theme, "Sambut aku lagi dari awal", false,
                v -> { menuOpen = false; callbacks.onWelcome(); }));
        card.addView(menuButton(theme, "Buka Tsuma", false,
                v -> { menuOpen = false; callbacks.onOpenMain(); }));
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button small = theme.button(ctx, "Kecilkan", false);
        markControl(small, "Kecilkan panel Tsuma");
        small.setOnClickListener(v -> minimizeCard());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        slp.topMargin = dp(7);
        slp.rightMargin = dp(10);
        row.addView(small, slp);
        Button hide = theme.button(ctx, "Sembunyikan", false);
        hide.setOnClickListener(v -> callbacks.onHide());
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hlp.topMargin = dp(7);
        row.addView(hide, hlp);
        card.addView(row);
        attachDragRecursive(card);
        attachHeaderLogoToggle(head);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.addView(card, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.WRAP_CONTENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        int maxHeight = Math.max(dp(240), screenSize().y - dp(48));
        card.measure(View.MeasureSpec.makeMeasureSpec(
                        dp(modeWidthDp(Mode.MENU)),
                        View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight,
                        View.MeasureSpec.AT_MOST));
        int height = Math.min(maxHeight,
                Math.max(dp(120), card.getMeasuredHeight()));
        scroll.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, height));
        return scroll;
    }

    private View buildRunning(Theme theme) {
        LinearLayout card = panelCard(theme);
        int job = store.engineJob();
        LinearLayout head = cardHeader(theme, card, "Tsuma",
                latestStatus());
        dynStatus.setMinHeight(dp(Math.round(28f
                * ctx.getResources().getConfiguration().fontScale)));

        dynLogScroll = new ScrollView(ctx);
        dynLogScroll.setBackground(theme.rounded(theme.card, 26f, ctx));
        dynLogScroll.setPadding(dp(11), dp(9), dp(11), dp(9));
        dynLog = theme.text(ctx, logTailText(), 12f, theme.muted, false);
        dynLogScroll.addView(dynLog, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(84));
        lp.topMargin = dp(9);
        dynLogScroll.setLayoutParams(lp);
        final float[] logDownY = {0f};
        dynLogScroll.setOnTouchListener((v, event) -> {
            if (v.getParent() == null) return false;
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                logDownY[0] = event.getY();
                v.getParent().requestDisallowInterceptTouchEvent(false);
            } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
                float dy = event.getY() - logDownY[0];
                boolean can = dy < 0 ? dynLogScroll.canScrollVertically(1)
                        : dy > 0 && dynLogScroll.canScrollVertically(-1);
                v.getParent().requestDisallowInterceptTouchEvent(can);
            } else if (event.getAction() == MotionEvent.ACTION_UP
                    || event.getAction() == MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        card.addView(dynLogScroll);
        dynLogScroll.post(() -> dynLogScroll.fullScroll(View.FOCUS_DOWN));

        dynPauseLong = true;
        final long runId = store.engineRunId();
        dynPause = menuButton(theme,
                store.enginePaused() ? "Lanjut ya, anata" : "Pause dulu ya", true,
                v -> {
                    if (((Button) v).getText().toString().startsWith("Lanjut")) {
                        callbacks.onResume(runId, "panel-kartu");
                    } else callbacks.onPause(runId, "panel-kartu");
                });
        dynPause.setTag(runId);
        markControl(dynPause, store.enginePaused()
                ? "Lanjut pekerjaan Tsuma" : "Pause pekerjaan Tsuma");
        card.addView(dynPause);
        dynStop = menuButton(theme, "Berhenti", false,
                v -> callbacks.onStop(runId, "panel-kartu"));
        dynStop.setTag(runId);
        markControl(dynStop, "Berhenti pekerjaan Tsuma");
        card.addView(dynStop);
        card.addView(menuButton(theme, "Kecilkan", false,
                v -> minimizeCard()));
        attachDragRecursive(card);
        attachHeaderLogoToggle(head);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.addView(card, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.WRAP_CONTENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        int maxHeight = Math.max(dp(240), screenSize().y - dp(48));
        card.measure(View.MeasureSpec.makeMeasureSpec(
                        dp(modeWidthDp(Mode.RUNNING)),
                        View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight,
                        View.MeasureSpec.AT_MOST));
        int height = Math.min(maxHeight,
                Math.max(dp(120), card.getMeasuredHeight()));
        scroll.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, height));
        return scroll;
    }

    private View buildWaiting(Theme theme) {
        final long runId = store.engineRunId();
        final long waitingRevision = store.waitingAt();
        LinearLayout card = panelCard(theme);
        LinearLayout head = cardHeader(theme, card, "Tsuma",
                "Aku menunggu keputusanmu, anata");
        TextView msg = statusBox(theme, store.waitingMessage(), 12f, theme.ink);
        // Auto-height penuh: pesan waiting tidak terpotong ellipsis;
        // kartu waiting sudah di dalam ScrollView sehingga pilihan/
        // Pause/Berhenti tetap terjangkau dengan gulir.
        dynStatus = msg;
        dynStatusIsLatest = false;
        card.addView(msg);
        String kind = store.waitingKind();
        String suggestion = store.waitingSuggestion();
        boolean hasSuggestion = suggestion != null && !suggestion.trim().isEmpty();
        if ("manual".equals(kind)) {
            if (hasSuggestion) {
                int sugStart = store.waitingSuggestedStart();
                int sugEnd = store.waitingSuggestedEnd();
                String sugLabel = sugStart >= 1 && sugEnd >= sugStart
                        ? "Pakai saran " + (store.job1RangeManual()
                                ? "manual " : "otomatis ")
                                + sugStart + "–" + sugEnd + " ("
                                + CloneLogic.job1RangeCount(sugStart, sugEnd)
                                + " clone)"
                        : suggestion;
                card.addView(waitingButton(theme, sugLabel, true, "saran", runId, waitingRevision,
                        v -> callbacks.onWaitingChoice("saran", runId, "panel-waiting", waitingRevision)));
                card.addView(waitingButton(theme, "Periksa ulang rentangku "
                                + store.job1RangeStart() + "–"
                                + store.job1RangeEnd(), false, "isianku", runId, waitingRevision,
                        v -> callbacks.onWaitingChoice("isianku", runId, "panel-waiting", waitingRevision)));
            }
            dynManual = new EditText(ctx);
            Theme.sharpen(dynManual);
            dynManual.setHint("Isi manual: clone tertinggi yang benar");
            dynManual.setContentDescription("Isi manual clone tertinggi yang benar");
            dynManual.setInputType(InputType.TYPE_CLASS_NUMBER);
            dynManual.setKeyListener(
                    android.text.method.DigitsKeyListener.getInstance("0123456789"));
            dynManual.setSingleLine(true);
            dynManual.setFocusable(true);
            dynManual.setFocusableInTouchMode(true);
            dynManual.setMinHeight(dp(48));
            dynManual.setTextSize(13f);
            dynManual.setTextColor(theme.ink);
            dynManual.setHintTextColor(theme.muted);
            dynManual.setPadding(dp(12), dp(10), dp(12), dp(10));
            dynManual.setBackground(theme.rounded(theme.card, 999f, ctx));
            dynManual.setImeOptions(EditorInfo.IME_ACTION_DONE);
            if (manualDraftRunId != runId
                    || manualDraftRevision != waitingRevision) {
                manualDraft = "";
                manualDraftRunId = runId;
                manualDraftRevision = waitingRevision;
            }
            if (!manualDraft.isEmpty()) {
                dynManual.setText(manualDraft);
                dynManual.setSelection(dynManual.getText().length());
            }
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            mlp.topMargin = dp(8);
            dynManual.setLayoutParams(mlp);
            card.addView(dynManual);
            card.addView(waitingButton(theme, "Pakai isianku, Tsuma", false, "isian-manual", runId, waitingRevision,
                    v -> {
                        String submitted = dynManual.getText().toString();
                        manualDraft = "";
                        callbacks.onWaitingManualInput(submitted, runId, "panel-waiting", waitingRevision);
                    }));
            card.addView(waitingButton(theme, "Periksa ulang Clone App ya", false, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
        } else if ("fill-pass".equals(kind) || "captcha".equals(kind)
                || "code".equals(kind)) {
            card.addView(waitingButton(theme,
                    CloneLogic.waitingPrimaryChoiceLabel(kind), true, "lanjut", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lanjut", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Periksa ulang Clone App ya", false, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Lewati nomor ini", false, "lewati", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lewati", runId, "panel-waiting", waitingRevision)));
        } else if ("skip".equals(kind) || "verify-skip".equals(kind)) {
            card.addView(waitingButton(theme,
                    CloneLogic.waitingPrimaryChoiceLabel(kind), true, "lanjut", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lanjut", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Periksa ulang Clone App ya", false, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
        } else if ("verify-clone".equals(kind)) {
            card.addView(waitingButton(theme, "Periksa ulang grid Clone App", true, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Buat ulang nomor ini", false, "lanjut", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lanjut", runId, "panel-waiting", waitingRevision)));
        } else if ("verify".equals(kind)) {
            card.addView(waitingButton(theme, "Periksa lagi ya, Tsuma", true, "lanjut", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lanjut", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Periksa ulang dari Clone App", false, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
        } else {
            card.addView(waitingButton(theme, "Lanjut ya, anata", true, "lanjut", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("lanjut", runId, "panel-waiting", waitingRevision)));
            card.addView(waitingButton(theme, "Periksa ulang Clone App ya", false, "periksa", runId, waitingRevision,
                    v -> callbacks.onWaitingChoice("periksa", runId, "panel-waiting", waitingRevision)));
        }
        dynPauseWaiting = true;
        dynPauseLong = true;
        dynPause = menuButton(theme,
                store.enginePaused() ? "Lanjut dari jeda" : "Pause dulu ya",
                false, v -> {
                    if (((Button) v).getText().toString().startsWith("Lanjut")) {
                        callbacks.onResume(runId, "panel-waiting");
                    } else {
                        callbacks.onPause(runId, "panel-waiting");
                    }
                });
        dynPause.setTag(runId);
        markControl(dynPause, store.enginePaused()
                ? "Lanjut pekerjaan Tsuma" : "Pause pekerjaan Tsuma");
        card.addView(dynPause);
        dynStop = menuButton(theme, "Berhenti", false,
                v -> callbacks.onStop(runId, "panel-waiting"));
        dynStop.setTag(runId);
        markControl(dynStop, "Berhenti pekerjaan Tsuma");
        card.addView(dynStop);
        // Kecilkan bukan pilihan waiting: hanya menyembunyikan kartu
        // ke bar kendali; ketuk bola/bar membuka waiting penuh lagi.
        card.addView(menuButton(theme, "Kecilkan", false,
                v -> minimizeCard()));
        attachDragRecursive(card);
        attachHeaderLogoToggle(head);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setFillViewport(false);
        scroll.addView(card, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.WRAP_CONTENT,
                ScrollView.LayoutParams.WRAP_CONTENT));
        int maxHeight = Math.max(dp(240), screenSize().y - dp(48));
        card.measure(View.MeasureSpec.makeMeasureSpec(dp(modeWidthDp(Mode.WAITING)),
                        View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST));
        int height = Math.min(maxHeight, Math.max(dp(120), card.getMeasuredHeight()));
        scroll.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, height));
        return scroll;
    }

    private String latestStatus() {
        int job = store.engineJob();
        if (job == 1 || job == 2) {
            String s = store.lastStatus(job);
            if (s != null && !s.trim().isEmpty()) return s;
        }
        String waiting = store.waitingMessage();
        if (waiting != null && !waiting.trim().isEmpty()) return waiting;
        String s2 = store.lastStatus(2);
        if (s2 != null && !s2.trim().isEmpty()) return s2;
        String s1 = store.lastStatus(1);
        return s1 == null ? "" : s1;
    }

    // ------------------------------------------------------------------ drag

    /**
     * Seret dari bola/bar/header. Ketuk tanpa geser menjalankan onTap.
     * Semua sentuhan dikonsumsi agar tidak tembus; tombol dan kolom isian
     * adalah anak terpisah dan tetap menerima sentuhannya sendiri.
     */
    private void claimTouchStream(View view, boolean claim) {
        ViewParent parent = view.getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(claim);
        }
    }

    private ScrollView ancestorScrollView(View view) {
        ViewParent parent = view.getParent();
        while (parent != null) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = parent.getParent();
        }
        return null;
    }

    private void attachDragRecursive(View view) {
        if (view == null) return;
        if (view instanceof Button || view instanceof EditText) {
            final float[] downRaw = {0f, 0f};
            final float[] lastRawY = {0f};
            final long[] downTime = {-1L};
            final boolean[] handled = {false};
            final boolean[] dragged = {false};
            view.setOnTouchListener((v, event) -> {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    touchingPanel = true;
                    handler.removeCallbacks(returnFromMoveAway);
                    downRaw[0] = event.getRawX();
                    downRaw[1] = event.getRawY();
                    lastRawY[0] = event.getRawY();
                    downTime[0] = event.getDownTime();
                    handled[0] = false;
                    dragged[0] = false;
                    // Kunci akar 2.0.51: kartu waiting/menu berada di
                    // ScrollView. Tombol/kolom mengklaim stream sejak
                    // DOWN agar MOVE jitter tap tidak diintersep menjadi
                    // ACTION_CANCEL sebelum click UP sempat terjadi.
                    if (CloneLogic.panelButtonClaimsTouchStream(
                            v instanceof Button, v instanceof EditText)) {
                        claimTouchStream(v, true);
                    }
                    if (v instanceof Button) {
                        WaitingTouch waiting =
                                waitingTouchByButton.get((Button) v);
                        if (waiting != null) {
                            callbacks.onWaitingChoiceDown(waiting.choice,
                                    waiting.runId, "panel-waiting",
                                    waiting.waitingRevision);
                        }
                    }
                    if (v instanceof Button && v.getTag() instanceof Long) {
                        CharSequence desc = v.getContentDescription();
                        String d = desc == null ? "" : desc.toString();
                        String control = d.startsWith("Berhenti")
                                ? "Berhenti"
                                : d.startsWith("Lanjut") ? "Lanjut"
                                : d.startsWith("Pause") ? "Pause" : "";
                        if (!control.isEmpty()) {
                            callbacks.onControlDown((Long) v.getTag(),
                                    currentMode == Mode.WAITING
                                            ? "panel-waiting" : "panel-kartu",
                                    control);
                        }
                    }
                    return false;
                }
                if (action == MotionEvent.ACTION_MOVE
                        && v instanceof Button
                        && downTime[0] == event.getDownTime()) {
                    float dx = event.getRawX() - downRaw[0];
                    float dy = event.getRawY() - downRaw[1];
                    if (!CloneLogic.panelButtonTapWithinTolerance(
                            dx, dy, dp(28))) {
                        // Geser jauh bukan ketukan: jangan klik. Karena
                        // stream diklaim tombol, gulir kartu manual agar
                        // scroll dari atas tombol tetap bekerja.
                        dragged[0] = true;
                        v.setPressed(false);
                        ScrollView scroll = ancestorScrollView(v);
                        if (scroll != null) {
                            scroll.scrollBy(0, Math.round(
                                    lastRawY[0] - event.getRawY()));
                        }
                        lastRawY[0] = event.getRawY();
                        return true;
                    }
                    lastRawY[0] = event.getRawY();
                    return false;
                }
                if (action == MotionEvent.ACTION_UP
                        || action == MotionEvent.ACTION_CANCEL) {
                    touchingPanel = false;
                    claimTouchStream(v, false);
                    if (movedAway) {
                        handler.removeCallbacks(returnFromMoveAway);
                        handler.postDelayed(returnFromMoveAway, 100L);
                    }
                    if (action == MotionEvent.ACTION_UP
                            && v instanceof Button) {
                        float dx = event.getRawX() - downRaw[0];
                        float dy = event.getRawY() - downRaw[1];
                        boolean fallback =
                                CloneLogic.panelButtonFallbackClick(
                                        downTime[0] == event.getDownTime()
                                                && downTime[0] >= 0L,
                                        CloneLogic
                                                .panelButtonTapWithinTolerance(
                                                        dx, dy, dp(28)),
                                        handled[0], dragged[0]);
                        downTime[0] = -1L;
                        if (fallback && v.isEnabled()) {
                            handled[0] = true;
                            v.setPressed(false);
                            // Tepat sekali: UP dikonsumsi di sini agar
                            // Button tidak memicu click kedua, termasuk
                            // bila UP jitter sedikit di luar bounds.
                            v.performClick();
                            return true;
                        }
                        if (dragged[0] || handled[0]) return true;
                    } else {
                        downTime[0] = -1L;
                    }
                }
                return false;
            });
        } else if (!(view instanceof ScrollView)) {
            attachDrag(view, null);
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                attachDragRecursive(group.getChildAt(i));
            }
        }
    }

    private void attachDrag(final View view, final Runnable onTap) {
        attachDrag(view, onTap, false);
    }

    private void attachDrag(final View view, final Runnable onTap,
                            final boolean claimStream) {
        view.setOnTouchListener(new View.OnTouchListener() {
            private float downX, downY;
            private int startX, startY;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (params == null) return true;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        touchingPanel = true;
                        draggingPanel = true;
                        // Logo header di dalam ScrollView kartu: klaim
                        // stream agar drag logo menggeser panel, bukan
                        // diintersep menjadi scroll/CANCEL. Area kartu
                        // lain tetap bisa menggulir kartu.
                        if (claimStream) claimTouchStream(v, true);
                        downX = event.getRawX();
                        downY = event.getRawY();
                        startX = params.x;
                        startY = params.y;
                        moved = false;
                        handler.removeCallbacks(returnFromMoveAway);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        // Selama scan geometri bar ringkas terkunci
                        // prediktabel; Pause/Berhenti tetap tombol
                        // terpisah dan tidak ikut terkunci.
                        if (scanCompact) return true;
                        int dx = (int) (event.getRawX() - downX);
                        int dy = (int) (event.getRawY() - downY);
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                            moved = true;
                            movedAway = false;
                        }
                        if (moved) {
                            params.x = startX + dx;
                            params.y = startY + dy;
                            clampParams(currentMode);
                            updateLayoutQuietly();
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        touchingPanel = false;
                        draggingPanel = false;
                        if (claimStream) claimTouchStream(v, false);
                        if (moved) {
                            userX = params.x;
                            userY = params.y;
                            movedAway = false;
                            handler.removeCallbacks(returnFromMoveAway);
                            store.setPanelPos(params.x, params.y);
                            logGeometry("drag-user-home-baru");
                            // Rebuild yang tertunda selama sentuhan
                            // (mis. waiting baru muncul saat drag)
                            // wajib dikejar sesudah lepas, bukan
                            // menunggu heartbeat.
                            refresh(false);
                        } else if (!scanCompact && onTap != null
                                && event.getActionMasked() == MotionEvent.ACTION_UP) {
                            onTap.run();
                        }
                        return true;
                    default:
                        return true;
                }
            }
        });
    }
}
