package id.tsuma.assistant2;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Mesin Tsuma 2: pemilik tunggal state pekerjaan yang berjalan.
 *
 * Stabilitas (audit): event foreground difilter (panel sendiri, SystemUI,
 * keyboard, dialog izin tidak membalik flag), onUnbind menghentikan loop,
 * konteks menunggu dipersist penuh, token generasi membatalkan tick lama
 * sesudah Pause/Berhenti, batas exception di tick/event, dan pemulihan
 * dibatasi progres nyata — bukan direset tiap tahap.
 */
public class TsumaService extends AccessibilityService {

    public static volatile TsumaService instance;
    /** Reset hanya saat proses mati; membedakan force-stop dari rebind. */
    private static volatile boolean connectedOnceInProcess = false;

    // Nama varian dikenal hanya benih launch/penjaga guest. Host yang
    // dipakai bekerja dibuktikan dari makna halaman satu package dan
    // di-latch di cloneHostPackage; lihat snapshot().
    private static final int MAX_RECOVERIES = 5;
    private static final long STALE_ENGINE_MS = 6L * 60L * 60L * 1000L;

    // Tahap Pekerjaan 1
    private static final String S1_OPEN = "job1:open";
    private static final String S1_SCAN = "job1:scan";
    private static final String S1_DECIDE = "job1:decide";
    private static final String S1_ADD = "job1:add";
    private static final String S1_CHOOSE = "job1:choose";
    private static final String S1_RENAME = "job1:rename";
    private static final String S1_CONFIRM = "job1:confirm";
    private static final String S1_VERIFY = "job1:verify";

    // Tahap Pekerjaan 2
    private static final String S2_OPEN = "job2:open";
    private static final String S2_FIND = "job2:find";
    private static final String S2_WAIT_LOGIN = "job2:wait-login";
    private static final String S2_FILL_EMAIL = "job2:fill-email";
    private static final String S2_PASTE_EMAIL = "job2:paste-email";
    private static final String S2_CLOSE_KB_EMAIL = "job2:close-kb-email";
    private static final String S2_WAIT_PASS = "job2:wait-pass";
    private static final String S2_FILL_PASS = "job2:fill-pass";
    private static final String S2_PASTE_PASS = "job2:paste-pass";
    private static final String S2_CLOSE_KB_PASS = "job2:close-kb-pass";
    private static final String S2_VERIFY_LOGIN = "job2:verify-login";

    // Jenis menunggu (arti pilihan panel; dipersist di Store)
    static final String WAIT_MANUAL = "manual";
    static final String WAIT_SKIP = "skip";
    static final String WAIT_RETRY = "retry";
    static final String WAIT_VERIFY = "verify";
    static final String WAIT_VERIFY_CLONE = "verify-clone";
    static final String WAIT_VERIFY_SKIP = "verify-skip";
    static final String WAIT_FILL_PASS = "fill-pass";
    static final String WAIT_GENERIC = "generic";
    static final String WAIT_CAPTCHA = "captcha";
    static final String WAIT_CODE = "code";

    private Store store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Handler terpisah: removeCallbacksAndMessages pada handler
    // tick tidak boleh menghapus dispatch gesture yang sah.
    private final Handler gestureHandler =
            new Handler(Looper.getMainLooper());
    private boolean loopScheduled = false;
    private int scheduledGeneration = -1;
    private int generation = 0;

    private boolean running = false;
    private boolean paused = false;
    private boolean waiting = false;
    private String waitingKind = WAIT_GENERIC;
    private int job = 0;
    private String stage = "";
    private long stageDeadline = 0L;
    private long stageStartedAt = 0L;
    private long stageDeadlineCap = 0L;
    private long waitUntil = 0L;
    private long lastPageLogAt = 0L;
    private CloneLogic.Page lastPage = CloneLogic.Page.UNKNOWN;
    private String lastPagePackage = "";
    private int dialogAttempts = 0;
    private long dialogLastTapAt = 0L;
    private String dialogSignature = "";
    private int dialogNoneTicks = 0;
    private int swipeFailures = 0;
    private int recoveries = 0;
    private int tickErrors = 0;
    private String frontPackage = "";
    private String lastStatusSent = "";
    private boolean heldForOwnApp = false;
    private long heldForOwnAppSince = 0L;
    private long capturedStopEpoch = 0L;
    private long capturedRunId = 0L;
    /** Host Clone App kuat ter-latch/persist; kosong sebelum terbukti. */
    private String cloneHostPackage = "";
    private boolean cloneHostLatchedStrong = false;
    private String lastCloneHostLogSignature = "";

    // Keadaan Pekerjaan 1
    private boolean j1VerifyOnly = false;
    private boolean j1Manual = false;
    private int j1ManualStart = 0;
    private int j1ManualEnd = 0;
    private int j1TargetEnd = 0;
    private int j1ExpectedNext = 0;
    private boolean j1ManualValidated = false;
    private boolean j1ClonePendingVerify = false;
    private int j1IntentPhase = CloneLogic.CLONE_INTENT_NONE;
    private int confirmFallbackStableTicks = 0;
    private long defaultNameUnexpectedSinceMs = 0L;
    private long addTapAtMs = 0L;
    private long chooseTapAtMs = 0L;
    private TreeSet<Integer> j1BaselineNumbers = new TreeSet<>();
    private boolean j1BaselineKnown = false;
    private int lastCloneButtonX = 0;
    private int lastCloneButtonY = 0;
    private boolean forceVerifyGridScan = false;
    private TreeSet<Integer> scanNumbers = new TreeSet<>();
    private boolean scanBasic = false;
    private int scanScrolls = 0;
    private int chooseScrolls = 0;
    private int confirmBacks = 0;
    private boolean defaultNameVerifiedLogged = false;
    private long unknownPageLogAt = 0L;
    private int scanPhase = 0; // 0 kembali atas, 1 pindai turun
    private boolean scanComplete = false;
    private boolean scanGridLogged = false;
    private boolean scanDuplicate = false;
    private boolean scanSawAddClone = false;
    private boolean scanSawSearch = false;
    private boolean scanSawCloneTabContext = false;
    private boolean scanSawGridStructure = false;
    private boolean scanSawTopContext = false;
    private boolean scanTopProof = false;
    private boolean scanBottomProof = false;
    private boolean scanWindowGap = false;
    private TreeSet<Integer> scanVisibleNumbers = new TreeSet<>();
    private boolean scanVisibleBasic = false;
    private int scanVisibleBasicTop = -1;
    private int scanVisibleBasicBottom = -1;
    private int scanVisibleMinNumberedTop = -1;
    private int scanVisibleMaxLabelBottom = -1;
    private boolean scanDownProgressed = false;
    private String scanShortGridSignature = "";
    private int scanShortGridStableTicks = 0;
    private long scanShortGridFirstSeenAt = 0L;
    private long scanAbsoluteStartedAt = 0L;
    private int scanTopMethodCycles = 0;
    /** Jendela atas terbukti (basic diwakili 0) untuk grid pendek. */
    private TreeSet<Integer> scanPhaseVisible = new TreeSet<>();
    private int scanSameVisibleTicks = 0;
    private int scanDownAttempts = 0;
    /** Bit metode gulir turun: koridor 0/1/2 dan scroll semantik. */
    /** Restart otomatis scan belum lengkap; manual Periksa ulang mereset. */
    private int scanAutoRestarts = 0;
    /** Urutan metode gulir restart ini; berganti tiap restart scan. */
    /** Metode yang terbukti tidak menggerakkan jendela arah ini. */
    /** Basic terlihat kumulatif fase atas; flicker tidak mereset. */
    private int scanBacks = 0;
    /** Union semua label teramati; bukti parsial/target, bukan inventory. */
    private TreeSet<Integer> scanObservedNumbers = new TreeSet<>();
    private boolean scanObservedBasic = false;
    /**
     * Union live satu percobaan scan: semua jendela kontinu dari
     * perjalanan naik ke jangkar atas lalu turun ke bawah no-new.
     * Inilah pass yang dinilai lengkap; jendela terakhir grid
     * panjang hanya viewport bawah dan tidak memuat nomor atas.
     * Seed snapshot tidak masuk sini, jadi seed saja tidak lengkap.
     */
    private TreeSet<Integer> scanJourneyNumbers = new TreeSet<>();
    private boolean scanJourneyBasic = false;
    private TreeSet<Integer> scanJourneyLastVisible = new TreeSet<>();
    private boolean scanJourneyStarted = false;
    private boolean scanTargetProven = false;
    private int scanNoNewTicks = 0;
    /** Jangkar atas pass ini berasal dari basic terlihat, bukan cadangan. */
    /** Nomor terkecil terlihat fase atas; kemajuan berarti makin kecil. */
    private int scanTopBestVisible = Integer.MAX_VALUE;
    private int scanNoTopProgressTicks = 0;
    private int scanDownSwipesExact = 0;
    private boolean scanGridContext = false;
    private String scanHostPackage = "";
    private boolean scanHostStrongSeen = false;
    private String lastScanDiagnostic = "";
    private long scanLastSwipeAt = 0L;
    private boolean scanSwipeSinceReading = false;
    /**
     * Swipe scan yang menunggu bukti gerak: metode, arah jari
     * (true = jari naik/konten turun), dan signature label+bounds
     * sebelum swipe. Dispatch diterima sistem bukan bukti grid
     * bergerak (cloud 2.0.53: jendela basic+1-18 yang sama persis
     * dikreditkan no-new sampai "bawah"). Signature sama sesudah
     * swipe berarti metode itu tidak menggerakkan jendela ini dan
     * metode berbeda berikutnya wajib dicoba.
     */
    private int scanPendingMethod = 0;
    private boolean scanPendingFingerUp = true;
    private boolean scanPendingSemanticExactRejected = false;
    private String scanPendingSignature = "";
    private int scanPendingStableReadings = 0;
    private boolean scanPendingBounceSeen = false;
    private long lastGestureDispatchAt = 0L;
    private long lastGestureCompletedAt = 0L;
    private long lastGestureCancelledAt = 0L;
    private long scanGestureSeq = 0L;
    private long scanPendingGestureSeq = 0L;
    private long lastScanGestureSeq = 0L;
    private long lastGestureCompletedSeq = 0L;
    private long lastGestureCancelledSeq = 0L;
    private long lastGestureDispatchRejectedSeq = 0L;
    // Satu jadwal pra-dispatch scan yang terkunci per seq.
    private long scheduledScanGestureSeq = 0L;
    private long scheduledScanGestureDueAt = 0L;
    private long dispatchedScanGestureSeq = 0L;
    private GestureDescription scheduledScanGesture;
    private int scheduledScanGestureGen = -1;
    private Runnable scheduledScanGestureOnDispatch;
    private long scheduledScanGestureToken = 0L;
    private long scheduledScanGestureDurationMs = 0L;
    private Runnable scheduledScanGestureRunnable;
    private int scanGestureCancelMethod = 0;
    private String scanGestureCancelSignature = "";
    private int scanGestureCancelCount = 0;
    private String lastScanMethodDiagnostic = "";
    private String lastScanGestureDiagnostic = "";
    private String scanVisibleSignature = "";
    private boolean scanWindowMoved = false;
    private boolean scanWindowMovedUp = false;
    private boolean scanWindowMovedDown = false;
    private int scanNoMoveMethodMask = 0;
    private boolean scanMovedUp = false;
    private boolean scanExactEdgeUp = false;
    private boolean scanExactEdgeDown = false;
    private int scanLeaseHoldTicks = 0;
    private int scanSemanticNoCandidateTicks = 0;
    private boolean scanLastTruncated = false;
    private long scanObservedRunId = 0L;
    /** Buat ulang baru permintaan bukti; fase Klon belum boleh dibuka. */
    private boolean j1RecreateRequested = false;
    /** Baseline target berasal dari scan lengkap segar dalam run ini. */
    private boolean j1CreationScanProven = false;
    private int pendingManualStart = 0;
    private int pendingManualEnd = 0;
    private int addAttempts = 0;
    private int chooseAttempts = 0;
    private int confirmAttempts = 0;
    private int creationBoundaryMask = 0;
    /** Hold sebelum Klon pertama sesudah Lanjut; dikonsumsi di CONFIRM. */
    private boolean resumeKlonHoldPending = false;
    private boolean confirmTapped = false;
    private int verifyRescans = 0;
    private int wrongTabAttempts = 0;
    /** Metode recovery tab salah yang sudah dicoba; tidak direset waiting. */
    private int wrongTabRecoveryMask = 0;
    private int attemptsForExpected = 0;
    private String lastAddBounds = "";
    private final java.util.Set<String> blacklistedAddBounds =
            new java.util.HashSet<>();

    // Keadaan Pekerjaan 2
    private List<Integer> j2Queue = new ArrayList<>();
    private int j2Index = 0;
    private int j2Current = 0;
    private int j2FindScrolls = 0;
    private int j2FindReturn = 0;
    private long j2GraceUntil = 0L;
    private int fillAttempt = 0;
    private int fillStep = 0;
    private boolean fillVerifyPending = false;
    private boolean clipboardClearPending = false;
    private long verifyStartedAt = 0L;
    private int verifyGoneTicks = 0;
    private String j2VmPackage = "";
    private boolean j2EmailSubmitted = false;
    private boolean j2PasswordSubmitted = false;
    private boolean j2DirectPasswordApproved = false;
    private boolean j2HomeApproved = false;
    private int j2OpenAttempts = 0;
    private int j2TapAttempts = 0;
    /** True hanya sesudah ketukan sel exact terbukti meninggalkan grid. */
    private boolean j2TappedExactClone = false;
    private boolean j2TapPending = false;
    private long j2TapDispatchedAt = 0L;
    private int j2EmailSubmitAttempts = 0;
    private int j2KeyboardBacks = 0;
    private boolean j2KeyboardBackSent = false;
    private int j2CheckboxAttempts = 0;
    private int j2EmailRepairCycles = 0;
    /** Latch generik: email pasangan nomor ini pernah terbukti exact. */
    private boolean j2EmailExactVerified = false;
    private int j2FieldFocusAttempts = 0;
    private String j2PageSignature = "";
    private int j2PageStableTicks = 0;
    private long j2PageFirstSeenAt = 0L;
    private String j2LoginMeaningPage = "";
    private long j2LoginMeaningFirstSeenAt = 0L;
    private int j2UnknownStableTicks = 0;
    private boolean j2FindGridProven = false;
    private boolean j2FindSawSignatureChange = false;
    private boolean j2FindDownProgressed = false;
    private boolean j2ReopenVerify = false;
    private String j2ReopenSignature = "";
    private int j2ReopenStableTicks = 0;
    private long j2ReopenFirstSeenAt = 0L;
    private String j2PendingApproval = "";
    private String j2UnknownLoggedInSignature = "";
    private int j2UnknownLoggedInTicks = 0;
    private long j2UnknownLoggedInFirstSeenAt = 0L;
    /** Dialog promo sudah-login hanya ditutup sekali per nomor/run. */
    private int j2PromoDismissedFor = -1;
    private int j2PromoDismissRejects = 0;
    private long j2PromoDismissedAt = 0L;
    /** Menetap popup promo di tengah tahap login (bukan already-login). */
    private String j2PromoStageSignature = "";
    private int j2PromoStageTicks = 0;
    private long j2PromoStageFirstSeenAt = 0L;
    /** Dedup log reason-code promo aman (tanpa teks/email/password). */
    private String lastPromoDiagnosticSignature = "";
    private String lastAccountDiagnosticSignature = "";
    private boolean j2PasswordFilledByUs = false;
    private boolean j2PasswordFullDispatchAccepted = false;
    private boolean j2PasswordMaskedVerified = false;
    private boolean j2PasswordSawEmptyBeforeFill = false;
    private int j2PasswordEmptyTicks = 0;
    private int j2PasswordRefillCycles = 0;
    private int fillVerifyTicks = 0;
    private long fillVerifyStartedAt = 0L;
    private int j2PasswordClearAttempts = 0;
    private boolean j2StalePasswordSubmitCleared = false;
    // Diagnostik aman isi kolom: hanya boolean/kode aksi, tidak pernah
    // isi atau panjang kata sandi.
    private boolean fillRootPresent = true;
    private boolean fillCandidatePresent = false;
    private boolean fillCandidateEditable = true;
    private boolean fillFocusProven = false;
    private boolean fillSetTextAttempted = false;
    private boolean fillSetTextAccepted = false;
    private boolean fillPasteAttempted = false;
    private boolean fillPasteAccepted = false;
    private boolean fillClipboardAvailable = true;
    private boolean fillPasteMenuSeen = false;
    private boolean fillDispatchAcceptedButUnverified = false;
    private String j2RunPassword = "";
    private final Map<Integer, String> j2RunEmails = new HashMap<>();
    /** Status Selesai sebelum run ini menimpanya Menunggu/Dikerjakan. */
    private final java.util.Set<Integer> j2PreviouslyCompleted =
            new java.util.HashSet<>();
    private int j2FindPhase = 0; // 0 kembali atas, 1 cari turun
    private String j2FindSignature = "";
    private int j2FindStable = 0;
    private TreeSet<Integer> j2SeenNumbers = new TreeSet<>();
    private boolean j2SeenBasic = false;
    private boolean j2FindTopProof = false;
    private boolean j2FindWindowGap = false;
    private TreeSet<Integer> j2FindLastVisible = new TreeSet<>();
    /** Guliran tepi bawah locate yang sudah dipakai untuk target ini. */
    private int j2FindEdgeScrolls = 0;

    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            loopScheduled = false;
            int gen = scheduledGeneration;
            if (gen != generation || !running) return;
            try {
                tick(gen);
                tickErrors = 0;
            } catch (Exception e) {
                onTickException(e);
            }
            if (running && gen == generation) scheduleTick();
        }
    };

    private void invalidatePendingTick() {
        // Tick dan gesture tertunda sama-sama callback generasi lama.
        handler.removeCallbacksAndMessages(null);
        gestureHandler.removeCallbacksAndMessages(null);
        clearScheduledScanGesture(true);
        loopScheduled = false;
    }

    private void clearScheduledScanGesture(boolean restoreLease) {
        if (scheduledScanGestureRunnable != null) {
            gestureHandler.removeCallbacks(
                    scheduledScanGestureRunnable);
        }
        if (restoreLease && scheduledScanGestureToken != 0L) {
            PanelService.forceRestoreScanGesturePassthrough(
                    scheduledScanGestureToken);
        }
        scheduledScanGestureSeq = 0L;
        scheduledScanGestureDueAt = 0L;
        scheduledScanGesture = null;
        scheduledScanGestureGen = -1;
        scheduledScanGestureOnDispatch = null;
        scheduledScanGestureToken = 0L;
        scheduledScanGestureDurationMs = 0L;
        scheduledScanGestureRunnable = null;
    }

    /** Generasi baru selalu membatalkan tick lama, bukan hanya menandainya. */
    private void bumpGeneration() {
        generation++;
        invalidatePendingTick();
    }

    // ------------------------------------------------------------- lifecycle

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        try {
            instance = this;
            store = new Store(this);
            loadCloneHostFromStore();
            store.setA11yBound(true);
            store.logConnectionTransition(true, false,
                    "Aksesibilitas Tsuma 2 terhubung.");
            EngineControl.ensurePanel(this);
            boolean firstBind = !connectedOnceInProcess;
            connectedOnceInProcess = true;
            restoreFromStore(firstBind);
            // Reconnect sesudah update/toggle tidak boleh berhenti pada
            // waiting Store yang sah tetapi service idle/divergen. Restore
            // waiting tetap HOLD: tidak ada aksi sebelum pilihan user.
            if (store.engineActive() && store.hasWaiting()) {
                ensureSavedWaitingBound(store.engineRunId());
            }
            PanelService.refresh(this);
        } catch (Exception e) {
            safeLog("Aksesibilitas terhubung tetapi pemulihan gagal ("
                    + e.getClass().getSimpleName() + "), anata.");
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        // Putus berarti berhenti bertindak: loop mati, state dipersist
        // sebagai terjeda/menunggu, tidak ada ketukan buta.
        bumpGeneration();
        clearClipboardIfPending();
        try {
            if (store == null) store = new Store(this);
            store.setA11yBound(false);
            if (running && !store.isRunTombstoned(capturedRunId)) {
                boolean userPaused = paused && !waiting;
                store.saveEngine(true, true, job, stage);
                if (!userPaused && !waiting) {
                    store.setEnginePauseReason("accessibility");
                }
                store.logConnectionTransition(false, true,
                        "Aksesibilitas terputus di tengah pekerjaan; "
                                + "aku berhenti dan menunggu sambungan lagi, anata.");
            } else {
                store.logConnectionTransition(false, false,
                    "Aksesibilitas Tsuma 2 terputus.");
            }
        } catch (Exception ignored) { }
        running = false;
        if (instance == this) instance = null;
        PanelService.refresh(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        bumpGeneration();
        clearClipboardIfPending();
        try {
            if (store == null) store = new Store(this);
            store.setA11yBound(false);
            if (running && !store.isRunTombstoned(capturedRunId)) {
                boolean userPaused = paused && !waiting;
                store.saveEngine(true, true, job, stage);
                if (!userPaused && !waiting) {
                    store.setEnginePauseReason("accessibility");
                }
            }
        } catch (Exception ignored) { }
        running = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        // Interupsi bukan putus dan tidak ada tindakan: jangan catat,
        // agar tidak menelan jatah log transisi nyata.
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (event == null) return;
            if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                return;
            }
            CharSequence pkgCs = event.getPackageName();
            if (pkgCs == null) return;
            String pkg = pkgCs.toString();
            // Filter v1.2 yang hilang di kode baru: panel sendiri, SystemUI,
            // keyboard, dan dialog izin tidak pernah dianggap aplikasi depan.
            if (pkg.equals(getPackageName()) || isSystemPackage(pkg)) return;
            // Event bukan penggerak workflow/paste. Package eksternal
            // yang sama berulang tidak merekonstruksi panel; tick
            // terjadwal tetap memajukan state machine berlatch.
            if (!CloneLogic
                    .accessibilityWindowEventNeedsPanelReconcile(
                            frontPackage, pkg,
                            PanelService.isOwnAppForeground())) {
                return;
            }
            frontPackage = pkg;
            PanelService.setOwnAppForegroundFromAccessibility(false);
        } catch (Exception ignored) {
            // Event tidak boleh membunuh service.
        }
    }

    static boolean isSystemPackage(String pkg) {
        if (pkg == null) return true;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("systemui")
                || p.contains("inputmethod")
                || p.contains("keyboard")
                || p.contains("permissioncontroller")
                || p.equals("android");
    }

    /** Muat ikatan host kuat persisten; data lama kosong berarti belum ada. */
    private void loadCloneHostFromStore() {
        if (store == null || !cloneHostPackage.isEmpty()) return;
        String saved = store.cloneHostPackage();
        if (saved != null && !saved.isEmpty()
                && CloneLogic.cloneHostCandidateAcceptable(
                        saved, getPackageName())) {
            cloneHostPackage = saved;
            cloneHostLatchedStrong = true;
        }
    }

    /** Host snapshot ini, atau ikatan persisten bila host sedang absen. */
    private String hostPackageFor(Snapshot snap) {
        if (snap != null && snap.hostPackage != null
                && !snap.hostPackage.isEmpty()) {
            return snap.hostPackage;
        }
        loadCloneHostFromStore();
        return cloneHostPackage == null ? "" : cloneHostPackage;
    }

    /**
     * Node package ini milik host Clone App snapshot. Varian dikenal
     * exact hanya menjadi identitas host bila belum ada ikatan dan
     * tidak ambigu; bukti grid/pick/edit tetap dinilai dari makna,
     * dan tap konsekuensial tetap menunggu host kuat/ter-latch.
     */
    private boolean isCloneHostPackage(Snapshot snap, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String host = hostPackageFor(snap);
        if (!host.isEmpty()) return host.equals(pkg);
        return snap != null && !snap.hostAmbiguous
                && CloneLogic.knownCloneAppVariant(pkg);
    }

    private String hostOrKnownRootPackage(Snapshot snap) {
        String host = hostPackageFor(snap);
        if (!host.isEmpty()) return host;
        return snap != null && !snap.hostAmbiguous
                && CloneLogic.knownCloneAppVariant(snap.rootPackage)
                ? snap.rootPackage : "";
    }

    /** Host terikat/dikenal tidak pernah boleh terikat sebagai guest. */
    private boolean isKnownOrBoundCloneHost(Snapshot snap, String pkg) {
        return pkg != null && !pkg.isEmpty()
                && (isCloneHostPackage(snap, pkg)
                        || CloneLogic.knownCloneAppVariant(pkg)
                        || pkg.equals(cloneHostPackage));
    }

    private String effectiveClonePackageForLogin(Snapshot snap,
                                                 String candidatePkg) {
        String host = hostPackageFor(snap);
        if (!host.isEmpty()) return host;
        return CloneLogic.knownCloneAppVariant(candidatePkg)
                ? candidatePkg : "";
    }

    private boolean loginSessionAdoptable(Snapshot snap,
                                          String candidatePkg,
                                          boolean exactContext) {
        return CloneLogic.loginSessionAdoptable(candidatePkg,
                j2VmPackage, snap == null ? "" : snap.rootPackage,
                exactContext, getPackageName(),
                effectiveClonePackageForLogin(snap, candidatePkg));
    }

    private boolean loginPackageAdoptable(Snapshot snap,
                                          String rootPackage) {
        return CloneLogic.loginPackageAdoptable(rootPackage,
                j2VmPackage, j2TappedExactClone, getPackageName(),
                effectiveClonePackageForLogin(snap, rootPackage));
    }

    private boolean cloneHostSwitchAllowedNow() {
        boolean creationCritical = job == 1 && !j1VerifyOnly
                && (j1IntentPhase >= CloneLogic.CLONE_INTENT_TARGET
                        || j1ExpectedNext > 0 || j1BaselineKnown);
        boolean exactLoginCritical = job2ExactLoginContext()
                || j2TapPending || j2TappedExactClone
                || j2EmailSubmitted || j2PasswordSubmitted;
        boolean scanLiveEvidence = job == 1 && S1_SCAN.equals(stage)
                && (scanPhase > 0 || scanDownSwipesExact > 0
                        || scanJourneyStarted);
        return CloneLogic.cloneHostSwitchAllowed(creationCritical,
                exactLoginCritical, scanLiveEvidence, j1BaselineKnown);
    }

    private boolean hostConsequentialAllowed(Snapshot snap) {
        String host = hostPackageFor(snap);
        return snap != null && !snap.hostAmbiguous
                && CloneLogic.cloneHostConsequentialAllowed(
                        snap.hostProof,
                        cloneHostLatchedStrong
                                && host.equals(cloneHostPackage));
    }

    private void logCloneHostResolution(String signature, String message) {
        if (signature.equals(lastCloneHostLogSignature)) return;
        lastCloneHostLogSignature = signature;
        safeLog(message);
    }

    private void safeLog(String msg) {
        try {
            if (store == null) store = new Store(this);
            store.addLog(msg);
        } catch (Exception ignored) { }
    }

    private void resetFillDiagnostics() {
        fillRootPresent = true;
        fillCandidatePresent = false;
        fillCandidateEditable = true;
        fillFocusProven = false;
        fillSetTextAttempted = false;
        fillSetTextAccepted = false;
        fillPasteAttempted = false;
        fillPasteAccepted = false;
        fillClipboardAvailable = true;
        fillPasteMenuSeen = false;
        fillDispatchAcceptedButUnverified = false;
        fillVerifyStartedAt = 0L;
    }

    /**
     * State progres kata sandi satu nomor; latch masked ikut direset.
     * Sesudah MASUK tertekan latch dipertahankan: ia bukti persisten
     * bahwa kata sandi terisi masked oleh kita, dan menghapusnya
     * pada reopen/restore membuka jalan MASUK kedua.
     */
    private void resetPasswordFillProgress() {
        if (!j2PasswordSubmitted) {
            j2PasswordFilledByUs = false;
            j2PasswordFullDispatchAccepted = false;
            j2PasswordMaskedVerified = false;
        }
        j2PasswordSawEmptyBeforeFill = false;
        j2PasswordEmptyTicks = 0;
        j2PasswordRefillCycles = 0;
        fillVerifyTicks = 0;
        saveContext();
    }

    private boolean passwordFillStarted() {
        return CloneLogic.passwordFillStarted(fillAttempt, fillStep,
                fillVerifyPending, fillSetTextAttempted, fillPasteAttempted,
                j2PasswordFullDispatchAccepted);
    }

    /**
     * Progres dispatch nyata memperpanjang deadline tahap isi beserta
     * cap-nya. Attempt/step berhingga, jadi ini tidak menjadi loop
     * tanpa batas; snapshot lambat di clone virtualisasi tidak boleh
     * membunuh prefix yang sedang maju.
     */
    private void extendFillDeadline() {
        long candidate = System.currentTimeMillis()
                + CloneLogic.stageDeadlineMs(timingSpeed(), 30000L);
        stageDeadlineCap = Math.max(stageDeadlineCap, candidate);
        stageDeadline = Math.max(stageDeadline, candidate);
    }

    /** Waiting isi kata sandi selalu menyebut kode alasan aman. */
    private void enterPasswordFillWaiting(Snapshot snap, String what) {
        String reason = fillReasonCode(true);
        store.addLog("Isi kata sandi VMOSCloud" + j2Current
                + " berhenti saat " + what + ": alasan=" + reason + " "
                + snapshotDiagnostic(snap) + ".");
        enterWaiting(WAIT_RETRY,
                "Kata sandi VMOSCloud" + j2Current
                        + " belum bisa kuisi (alasan aman: " + reason
                        + "), anata. Periksa layarnya ya, lalu ketuk "
                        + "Lanjut untuk kucoba lagi.",
                "", 0, 0);
    }

    /** Counter satu run tidak boleh bocor ke run berikutnya. */
    private void resetPerRunState() {
        resetFillDiagnostics();
        dialogAttempts = 0;
        dialogLastTapAt = 0L;
        dialogSignature = "";
        dialogNoneTicks = 0;
        swipeFailures = 0;
        recoveries = 0;
        tickErrors = 0;
        heldForOwnApp = false;
        waitUntil = 0L;
        wrongTabAttempts = 0;
        wrongTabRecoveryMask = 0;
        addAttempts = 0;
        chooseAttempts = 0;
        confirmAttempts = 0;
        attemptsForExpected = 0;
        creationBoundaryMask = 0;
        lastAddBounds = "";
        blacklistedAddBounds.clear();
        chooseScrolls = 0;
        confirmBacks = 0;
        verifyRescans = 0;
        scanAutoRestarts = 0;
        j2OpenAttempts = 0;
        j2TapAttempts = 0;
        j2TapPending = false;
        j2TapDispatchedAt = 0L;
        j2EmailSubmitAttempts = 0;
        j2KeyboardBacks = 0;
        j2KeyboardBackSent = false;
        j2CheckboxAttempts = 0;
        j2EmailRepairCycles = 0;
        j2EmailExactVerified = false;
        j2FieldFocusAttempts = 0;
        j2PageSignature = "";
        j2PageStableTicks = 0;
        j2PageFirstSeenAt = 0L;
        j2LoginMeaningPage = "";
        j2LoginMeaningFirstSeenAt = 0L;
        j2UnknownStableTicks = 0;
        j2FindGridProven = false;
        j2FindSawSignatureChange = false;
        j2FindDownProgressed = false;
        j2FindTopProof = false;
        j2FindWindowGap = false;
        j2FindLastVisible = new TreeSet<>();
        j2FindEdgeScrolls = 0;
        j2ReopenVerify = false;
        j2ReopenSignature = "";
        j2ReopenStableTicks = 0;
        j2ReopenFirstSeenAt = 0L;
        j2PendingApproval = "";
        j2UnknownLoggedInSignature = "";
        j2UnknownLoggedInTicks = 0;
        j2UnknownLoggedInFirstSeenAt = 0L;
        j2PromoDismissedFor = -1;
        j2PromoDismissedAt = 0L;
        j2PromoDismissRejects = 0;
        j2PreviouslyCompleted.clear();
        resetPasswordFillProgress();
        j2PasswordClearAttempts = 0;
        j2StalePasswordSubmitCleared = false;
        beginScan();
    }

    /** Lanjut aman sesudah aksesibilitas terhubung lagi. */
    private void restoreFromStore(boolean firstBindInProcess) {
        loadCloneHostFromStore();
        if (running || !store.engineActive()) return;
        long activeRun = store.engineRunId();
        if (CloneLogic.restoreDecisionForRun(firstBindInProcess,
                store.hasWaiting(), store.enginePaused(),
                "accessibility".equals(store.enginePauseReason()), 0L,
                activeRun, store.stoppedRunId())
                == CloneLogic.RESTORE_NEVER) {
            store.addLog("[kontrol] sumber=reconnect perintah=Restore run="
                    + activeRun + " tombstone=" + store.stoppedRunId()
                    + " epoch=" + store.stopEpoch()
                    + " hasil=ditolak-tombstone; pekerjaan yang dihentikan "
                    + "tidak dihidupkan lagi.");
            store.clearEngineState(store.engineJob(), null, null);
            running = false;
            paused = false;
            waiting = false;
            job = 0;
            return;
        }
        capturedRunId = store.adoptRestoredEngineRun();
        job = store.engineJob();
        if (job != 1 && job != 2) {
            store.saveEngine(false, false, 0, "");
            store.clearWaiting();
            return;
        }
        long restoredUpdatedAt = store.engineUpdatedAt();
        String restoredPauseReason = store.enginePauseReason();
        if (job == 1) {
            // Konteks sebelum reset: beginScan di resetPerRunState
            // membaca job/j1VerifyOnly untuk seed teramati; nilai
            // basi/default membuat seed resume salah pasang.
            String savedStageEarly = store.engineStage();
            j1VerifyOnly = store.job1VerifyOnly()
                    || (savedStageEarly != null
                            && savedStageEarly.contains("verify-only"));
        }
        resetPerRunState();
        bumpGeneration();
        capturedStopEpoch = store.stopEpoch();
        running = true;
        waiting = store.hasWaiting();
        waitingKind = store.waitingKind();
        if (waitingKind == null || waitingKind.isEmpty()) waitingKind = WAIT_GENERIC;
        paused = store.enginePaused();
        recoveries = 0;
        tickErrors = 0;

        if (job == 1) {
            j1Manual = store.job1RangeManual();
            j1ManualStart = store.job1RangeStart();
            j1ManualEnd = store.job1RangeEnd();
            String saved = store.engineStage();
            j1VerifyOnly = store.job1VerifyOnly()
                    || (saved != null && saved.contains("verify-only"));
            j1ManualValidated = store.job1ManualValidated();
            j1IntentPhase = store.job1IntentPhase();
            j1ClonePendingVerify =
                    j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT;
            j1ExpectedNext = store.job1ExpectedNext();
            j1BaselineKnown = store.job1BaselineKnown();
            j1BaselineNumbers = store.job1BaselineNumbers();
            j1RecreateRequested = store.job1RecreateRequested()
                    && j1ClonePendingVerify;
            j1CreationScanProven = false;
            pendingManualStart = store.job1PendingStart();
            pendingManualEnd = store.job1PendingEnd();
            confirmTapped = j1ClonePendingVerify;
            j1TargetEnd = j1ManualEnd;
            setStage(S1_OPEN, 30000);
            status("Aku lanjutkan Pekerjaan 1 dari pindai ulang ya, anata.");
        } else {
            j2Queue = new ArrayList<>();
            int waitingNumberEarly = store.waitingNumber();
            for (Integer n : store.job2Queue()) {
                if (CloneLogic.job2RestoreQueueInclude(store.job2Status(n),
                        n == waitingNumberEarly,
                        n == store.job2Current())) {
                    j2Queue.add(n);
                }
            }
            if (j2Queue.isEmpty()) {
                finishJob("Pekerjaan 2 selesai, anata. Semua nomor terpilih sudah beres.");
                return;
            }
            int waitingNumber = store.waitingNumber();
            int savedCurrent = store.job2Current();
            if (j2Queue.contains(savedCurrent)) {
                j2Current = savedCurrent;
                j2Index = j2Queue.indexOf(savedCurrent);
            } else if (j2Queue.contains(waitingNumber)) {
                j2Current = waitingNumber;
                j2Index = j2Queue.indexOf(waitingNumber);
            } else {
                j2Index = Math.max(0, Math.min(store.job2Index(), j2Queue.size() - 1));
                j2Current = j2Queue.get(j2Index);
            }
            // Flag sesi lama hanya sah untuk nomor yang sama persis;
            // nomor terpilih lain mulai bersih dari grid, tidak boleh
            // mewarisi submitted/exact nomor sebelumnya.
            boolean sameSavedNumber = j2Current == savedCurrent;
            j2VmPackage = sameSavedNumber ? store.job2VmPackage() : "";
            j2EmailSubmitted = sameSavedNumber && store.job2EmailSubmitted();
            j2PasswordSubmitted = sameSavedNumber
                    && store.job2PasswordSubmitted();
            j2TappedExactClone = sameSavedNumber
                    && store.job2ExactCloneProven();
            j2PasswordFilledByUs = sameSavedNumber
                    && store.job2PasswordFilledByUs();
            j2PasswordFullDispatchAccepted = sameSavedNumber
                    && store.job2PasswordDispatchAccepted();
            j2PasswordMaskedVerified = sameSavedNumber
                    && store.job2PasswordMaskedVerified();
            j2RunPassword = new SecretStore(this).password();
            if (j2RunPassword == null) j2RunPassword = "";
            j2RunEmails.clear();
            for (Integer n : j2Queue) j2RunEmails.put(n, store.emailFor(n));
            if (store.clipboardSensitivePending()) {
                clipboardClearPending = true;
                clearClipboardIfPending();
            }
            String savedStage = store.engineStage();
            if (sameSavedNumber && savedStage != null
                    && savedStage.startsWith("job2:")
                    && (j2TappedExactClone
                            || S2_OPEN.equals(savedStage)
                            || S2_FIND.equals(savedStage))) {
                setStage(savedStage, 45000);
            } else {
                // Tahap login persisten tanpa bukti ketukan sel exact
                // tidak boleh mengisi dialog/email/kata sandi/MASUK
                // clone yang belum tentu nomor ini: buktikan ulang
                // exact dari grid. Flag submitted dipertahankan agar
                // MASUK tidak ditekan kedua kali.
                if (j2PasswordSubmitted) j2ReopenVerify = true;
                setStage(S2_OPEN, 30000);
            }
            status("Aku lanjutkan Pekerjaan 2 dari VMOSCloud" + j2Current + " ya, anata.");
        }

        long updatedAt = restoredUpdatedAt;
        boolean accessibilityPause = paused && !waiting
                && "accessibility".equals(restoredPauseReason);
        long ageMs = updatedAt > 0
                ? Math.max(0L, System.currentTimeMillis() - updatedAt) : -1L;
        int restore = CloneLogic.restoreDecisionForRun(firstBindInProcess,
                waiting, paused, accessibilityPause, ageMs, capturedRunId,
                store.stoppedRunId());
        if (restore == CloneLogic.RESTORE_RUN && accessibilityPause) {
            // Rebind sesaat dalam proses yang sama bukan Pause pilihan
            // user. Scan-only dan pekerjaan aktif dilanjutkan dari pindai
            // ulang yang aman; waiting/Pause user tidak dibuka diam-diam.
            paused = false;
            waitUntil = 0L;
            if (job == 1 && !j1VerifyOnly) {
                creationBoundaryMask &= ~(1 << 4);
                armResumeKlonHold();
            }
            saveEngineState();
            store.addLog("Aksesibilitas tersambung lagi; kulanjutkan "
                    + (job == 1 && j1VerifyOnly ? "periksa clone" : "pekerjaan")
                    + " dari pindai ulang yang aman, anata.");
        }
        if (restore == CloneLogic.RESTORE_ASK_USER) {
            // Sambungan pertama proses baru (force-stop/proses mati/update)
            // dan state lama tidak boleh bangkit sendiri atau membuka
            // Clone App sebelum keputusan anata.
            String restoreRange = job == 1 && !j1VerifyOnly
                    ? " Rentang tersimpannya " + (j1Manual ? "manual " : "otomatis ")
                            + j1ManualStart + "–" + j1ManualEnd + " ("
                            + CloneLogic.job1RangeCount(
                                    j1ManualStart, j1ManualEnd)
                            + " clone); aku pindai dulu dan berhenti tepat di "
                            + j1ManualEnd + "."
                            + (store.hasJob1Range() ? ""
                                    : " Rentang lama ini belum pernah "
                                            + "dikonfirmasi sebagai exact-range, "
                                            + "jadi batas amannya kupakai apa adanya.")
                    : "";
            if (reevaluateJob2WaitingLabel()) return;
            enterWaiting(WAIT_GENERIC,
                    (firstBindInProcess
                            ? "Pekerjaan tersimpan kutemukan sesudah aplikasi "
                                    + "berhenti, anata. Aku tidak lanjut sendiri; "
                                    + "ketuk Lanjut bila memang mau diteruskan, "
                                    + "atau Berhenti."
                            : "Pekerjaan ini tersimpan dari lama, anata. Aku tidak "
                                    + "lanjut sendiri; ketuk Lanjut bila memang "
                                    + "mau diteruskan, atau Berhenti.")
                            + restoreRange,
                    "", 0, 0);
            return;
        }
        if (waiting) {
            // Kind lama dinilai ulang terhadap halaman exact saat ini:
            // waiting verifikasi berkolom kosong berubah menjadi
            // pilihan Isi kata sandi, bukan Lewati. Tetap ditahan
            // sampai pilihan eksplisit anata.
            if (!reevaluateJob2WaitingLabel()) {
                saveEngineState();
                status(store.waitingMessage());
            }
        } else if (paused) {
            status("Pekerjaan masih kujeda, anata. Ketuk Lanjut bila siap.");
        } else if (job == 1 || S2_OPEN.equals(stage) || S2_FIND.equals(stage)) {
            launchCloneApp();
        }
        scheduleTick();
    }

    /**
     * Ikat ulang waiting tersimpan yang sah ke service ini. Dipakai saat
     * reconnect dan tepat sebelum pilihan eksplisit user diterapkan,
     * karena update/proses mati/toggle dapat meninggalkan Store waiting
     * sementara instance service idle atau state in-memory divergen.
     * Restore-nya sendiri tidak bertindak: waiting tetap ditahan dan
     * tick waiting tidak mengetuk apa pun sebelum pilihan diterapkan.
     */
    public synchronized boolean ensureSavedWaitingBound(long runId) {
        try {
            if (store == null) store = new Store(this);
            int decision = CloneLogic.savedWaitingRebindDecision(runId,
                    store.engineRunId(), store.stoppedRunId(),
                    store.engineActive(), store.hasWaiting(), running,
                    capturedRunId, waiting);
            if (decision == CloneLogic.WAITING_REBIND_REJECT) {
                safeLog("[kontrol] sumber=rebind-waiting perintah=Restore"
                        + " run=" + runId + " runAktif=" + store.engineRunId()
                        + " tombstone=" + store.stoppedRunId()
                        + " hasil=ditolak-basi/tombstone/run-lain.");
                return false;
            }
            if (decision == CloneLogic.WAITING_REBIND_ALREADY) {
                // Loop dapat mati walau state waiting in-memory benar;
                // jadwalkan lagi, tick waiting tetap tidak bertindak.
                // Label kind lama tetap dinilai ulang dari halaman
                // exact sebelum pilihan diterapkan/ditampilkan lagi.
                reevaluateJob2WaitingLabel();
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
            bumpGeneration();
            running = false;
            paused = false;
            waiting = false;
            job = 0;
            restoreFromStore(false);
            boolean bound = running && waiting && capturedRunId == runId
                    && !store.isRunTombstoned(runId);
            store.addLog("[kontrol] sumber=rebind-waiting perintah=Restore"
                    + " run=" + runId + " tahap=" + stage
                    + " hasil=" + (bound
                            ? "waiting-terikat-kembali-ditahan"
                            : "waiting-gagal-diikat") + ".");
            if (bound) scheduleTick();
            PanelService.refresh(this);
            return bound;
        } catch (Exception e) {
            safeLog("[kontrol] sumber=rebind-waiting perintah=Restore run="
                    + runId + " hasil=gagal-" + e.getClass().getSimpleName()
                    + "; waiting tersimpan tidak dibuang.");
            return false;
        }
    }

    // ------------------------------------------------------------- API publik

    public boolean isRunningState() {
        return running;
    }

    public boolean isPausedState() {
        return running && paused && !waiting;
    }

    public boolean isWaitingState() {
        return running && waiting;
    }

    public int currentJobState() {
        return running ? job : 0;
    }

    public long currentRunId() {
        return running ? capturedRunId : 0L;
    }

    public synchronized boolean startJob1(boolean manual, int start, int end,
                                          boolean verifyOnly) {
        if (running) return false;
        if (!verifyOnly && CloneLogic.job1RangeCount(start, end) <= 0) {
            return false;
        }
        if (store == null) store = new Store(this);
        loadCloneHostFromStore();
        bumpGeneration();
        capturedStopEpoch = store.stopEpoch();
        capturedRunId = store.engineRunId();
        job = 1;
        j1VerifyOnly = verifyOnly;
        resetPerRunState();
        running = true;
        paused = false;
        waiting = false;
        waitingKind = WAIT_GENERIC;
        recoveries = 0;
        tickErrors = 0;
        j1Manual = manual;
        j1ManualStart = start;
        j1ManualEnd = end;
        j1VerifyOnly = verifyOnly;
        j1ManualValidated = false;
        j1IntentPhase = CloneLogic.CLONE_INTENT_NONE;
        j1ClonePendingVerify = false;
        j1BaselineNumbers = new TreeSet<>();
        j1BaselineKnown = false;
        j1RecreateRequested = false;
        j1CreationScanProven = false;
        lastCloneButtonX = 0;
        lastCloneButtonY = 0;
        j1ExpectedNext = 0;
        resumeKlonHoldPending = false;
        j1TargetEnd = end;
        pendingManualStart = 0;
        pendingManualEnd = 0;
        store.saveJob1PendingRange(0, 0);
        confirmTapped = false;
        verifyRescans = 0;
        if (!verifyOnly) store.clearScanRequest();
        store.saveJob1Context(verifyOnly, false, 0,
                CloneLogic.CLONE_INTENT_NONE, null, false, false);
        store.clearWaiting();
        if (!verifyOnly) {
            store.setJob1Manual(manual);
            if (manual) store.setManual(start, end);
            else store.setAutoRange(start, end);
            store.saveJob1Range(manual, start, end);
        }
        setStage(S1_OPEN, 30000);
        status(verifyOnly
                ? "Aku periksa clone yang ada dulu ya, anata."
                : "Pekerjaan 1 mulai, anata. Aku buka Clone App dulu.");
        store.addLog(verifyOnly
                ? "Periksa clone saja dimulai dari " + scanOriginLabel()
                        + "; ritme periksa cekat, tidak mengikuti speed pembuatan."
                : "Pekerjaan 1 dimulai (" + (manual ? "manual " : "otomatis ")
                        + start + "–" + end + ", "
                        + CloneLogic.job1RangeCount(start, end)
                        + " clone; berhenti tepat di " + end + ").");
        launchCloneApp();
        long startHold = CloneLogic.creationStartHoldMs(speed(), verifyOnly);
        if (startHold > 0L) {
            waitRawMs(startHold);
            extendDeadline(startHold + 5000L);
            status("Clone App kubuka, anata. Bar Pause/Berhenti kutampilkan; "
                    + "kutahan sebentar sebelum bertindak.");
            store.addLog("[kontrol] sumber=mulai perintah=TenggangAwal run="
                    + capturedRunId + " holdMs=" + startHold
                    + " hasil=bar-kendali-siap-sebelum-tick-pertama.");
        }
        scheduleTick();
        PanelService.refresh(this);
        return true;
    }

    public synchronized boolean startJob2(List<Integer> numbers) {
        if (running || numbers == null || numbers.isEmpty()) return false;
        if (store == null) store = new Store(this);
        loadCloneHostFromStore();
        bumpGeneration();
        capturedStopEpoch = store.stopEpoch();
        capturedRunId = store.engineRunId();
        job = 2;
        resetPerRunState();
        running = true;
        paused = false;
        waiting = false;
        waitingKind = WAIT_GENERIC;
        recoveries = 0;
        tickErrors = 0;
        j2Queue = new ArrayList<>(numbers);
        java.util.Collections.sort(j2Queue);
        j2Index = 0;
        j2Current = j2Queue.get(0);
        j2VmPackage = "";
        j2EmailSubmitted = false;
        j2PasswordSubmitted = false;
        j2TappedExactClone = false;
        j2RunPassword = new SecretStore(this).password();
        if (j2RunPassword == null) j2RunPassword = "";
        j2RunEmails.clear();
        j2PreviouslyCompleted.clear();
        for (Integer n : j2Queue) {
            j2RunEmails.put(n, store.emailFor(n));
            if (store.job2PreviouslyCompleted(n, store.emailFor(n))) {
                j2PreviouslyCompleted.add(n);
            }
        }
        store.clearScanRequest();
        store.clearWaiting();
        store.setJob2Queue(j2Queue);
        store.saveJob2Context(j2Current, j2Index, "", false, false, false,
                false, false, false);
        for (Integer n : j2Queue) store.setJob2Status(n, "Menunggu giliran");
        beginJob2Number();
        status("Pekerjaan 2 mulai, anata. Pertama VMOSCloud" + j2Current + ".");
        store.addLog("Pekerjaan 2 dimulai: " + j2Queue.size() + " nomor.");
        launchCloneApp();
        scheduleTick();
        PanelService.refresh(this);
        return true;
    }

    /**
     * DOWN kendali: generasi baru membatalkan tick/gesture tertunda
     * sebelum click UP. State Pause/Berhenti belum berubah; loop
     * dijadwal ulang dan tick berikutnya tetap ditahan sentuhan panel.
     */
    public synchronized void controlTouchDown(String source, long runId,
                                              String control) {
        if (!running || runId != capturedRunId || store == null
                || store.isRunTombstoned(capturedRunId)) return;
        bumpGeneration();
        scheduleTick();
        store.addLog("[kontrol] sumber=" + source
                + " perintah=DOWN-" + control + " run=" + capturedRunId
                + " tahap=" + stage + " fase=" + j1IntentPhase
                + " hasil=tick-gesture-tertunda-dibatalkan.");
    }

    public synchronized void pauseEngine() {
        pauseEngine("internal", capturedRunId);
    }

    public synchronized void pauseEngine(String source, long runId) {
        if (runId != capturedRunId || store == null
                || store.isRunTombstoned(capturedRunId)) return;
        if (CloneLogic.controlDecision(running, paused, waiting,
                CloneLogic.CONTROL_PAUSE) != CloneLogic.CONTROL_PAUSE) return;
        bumpGeneration();
        paused = true;
        clearClipboardIfPending();
        PanelService.setScanCompact(false);
        saveEngineState();
        if (!waiting) store.setEnginePauseReason("user");
        status(waiting ? "Dijeda saat menunggu keputusanmu, anata."
                : job == 1 && !j1VerifyOnly
                        && j1IntentPhase < CloneLogic.CLONE_INTENT_CONFIRM_SENT
                        ? "Sedang kujeda sebelum Klon, anata. Ketuk Lanjut "
                                + "untuk meneruskan, atau Berhenti."
                        : "Dijeda dulu ya, anata. Aku tunggu di sini.");
        store.addLog("Mesin dijeda eksplisit dari " + source + " run "
                + capturedRunId + " tahap " + stage + " fase "
                + j1IntentPhase + "; tidak ada tahap/Klon yang berjalan "
                + "sebelum Lanjut eksplisit.");
        scheduleTick();
        PanelService.refresh(this);
    }

    public synchronized void resumeEngine() {
        resumeEngine("internal", capturedRunId);
    }

    public synchronized void resumeEngine(String source, long runId) {
        if (runId != capturedRunId || store == null
                || store.isRunTombstoned(capturedRunId)) {
            safeLog("[kontrol] sumber=" + source
                    + " perintah=Lanjut run=" + runId
                    + " hasil=ditolak-basi/tombstone.");
            return;
        }
        if (CloneLogic.controlDecision(running, paused, waiting,
                CloneLogic.CONTROL_RESUME) != CloneLogic.CONTROL_RESUME) {
            if (running && waiting && !paused) {
                status(store.waitingMessage());
                PanelService.refresh(this);
            }
            return;
        }
        if (waiting && !paused) {
            // Lanjut generik tidak boleh berarti lewati nomor / setujui
            // saran. Pilihan menunggu harus eksplisit sesuai artinya.
            status(store.waitingMessage());
            PanelService.refresh(this);
            return;
        }
        bumpGeneration();
        paused = false;
        waitUntil = 0L;
        if (waiting) {
            status(store.waitingMessage());
        } else if (job == 1) {
            creationBoundaryMask &= ~(1 << 4);
            // Lanjut membaca halaman saat ini dulu: Edit/Pilih yang masih
            // terbuka dilanjutkan, grid/unknown dipindai ulang, pending
            // hanya diverifikasi dan tidak dibuat ulang.
            recoverJob1FromCurrentPage();
        } else if (job == 2 && j2PasswordSubmitted) {
            verifyStartedAt = System.currentTimeMillis();
            verifyGoneTicks = 0;
            setStage(S2_VERIFY_LOGIN, 30000);
            status("Lanjut lagi ya, anata. Kuperiksa hasil masuknya.");
        } else if (job == 2 && j2EmailSubmitted) {
            setStage(S2_WAIT_PASS, 45000);
            status("Lanjut lagi ya, anata. Kutunggu halaman kata sandinya.");
        } else if (job == 2 && j2TappedExactClone
                && (S2_WAIT_LOGIN.equals(stage)
                        || S2_FILL_EMAIL.equals(stage)
                        || S2_CLOSE_KB_EMAIL.equals(stage)
                        || S2_FILL_PASS.equals(stage)
                        || S2_CLOSE_KB_PASS.equals(stage))) {
            // Pause di halaman clone exact: Lanjut membaca halaman yang
            // sama dulu, tidak membuka ulang/mengisi dari awal.
            // Fase dispatch isi dipertahankan melewati Pause agar
            // focus/set-text/paste tidak diulang; resume memverifikasi.
            j2PageSignature = "";
            j2PageStableTicks = 0;
            j2LoginMeaningPage = "";
            j2LoginMeaningFirstSeenAt = 0L;
            stageDeadline = System.currentTimeMillis()
                    + CloneLogic.stageDeadlineMs(timingSpeed(), 45000L);
            stageDeadlineCap = Math.max(stageDeadlineCap, stageDeadline);
            status("Lanjut lagi ya, anata. Kubaca halaman VMOSCloud"
                    + j2Current + " yang sama dulu.");
        } else if (job == 2 && !j2EmailSubmitted && !j2PasswordSubmitted) {
            beginJob2Number();
            wrongTabAttempts = 0;
            status("Lanjut lagi ya, anata. Kucari lagi dari grid Clone App.");
            launchCloneApp();
        } else {
            stageDeadline = System.currentTimeMillis()
                    + CloneLogic.stageDeadlineMs(timingSpeed(), 30000L);
            stageDeadlineCap = Math.max(stageDeadlineCap, stageDeadline);
            status("Lanjut lagi ya, anata.");
        }
        saveEngineState();
        store.addLog("Mesin dilanjutkan eksplisit dari " + source
                + " run " + capturedRunId + " tahap " + stage
                + " fase " + j1IntentPhase + ".");
        scheduleTick();
        PanelService.refresh(this);
    }

    public synchronized void stopEngine() {
        stopEngine("internal", capturedRunId);
    }

    public synchronized void stopEngine(String source, long runId) {
        if (running && runId > 0 && runId != capturedRunId) return;
        bumpGeneration();
        clearClipboardIfPending();
        PanelService.setScanCompact(false);
        if (store == null) store = new Store(this);
        if (!running) {
            store.saveEngine(false, false, 0, "");
            store.clearWaiting();
            PanelService.refresh(this);
            return;
        }
        int stoppedJob = job;
        if (stoppedJob == 1) {
            if (scanHostStrongProven()) {
                store.mergeObservedCloneNumbers(
                        scanSource() + " (bukti parsial)",
                        scanBasic, scanNumbers);
            }
        } else if (stoppedJob == 2) {
            if (cloneHostLatchedStrong) {
                store.mergeObservedCloneNumbers(
                        "Pekerjaan 2 (bukti parsial)",
                        j2SeenBasic, j2SeenNumbers);
            }
        }
        boolean scanOnly = stoppedJob == 1 && j1VerifyOnly;
        String scanOrigin = scanOnly ? store.scanOrigin() : "";
        int stoppedPhase = j1IntentPhase;
        int stoppedExpected = j1ExpectedNext;
        // Fase Klon yang belum terkirim dibatalkan atomik bersama stop.
        j1IntentPhase = CloneLogic.CLONE_INTENT_NONE;
        j1ClonePendingVerify = false;
        confirmTapped = false;
        j1RecreateRequested = false;
        j1CreationScanProven = false;
        resumeKlonHoldPending = false;
        waitUntil = 0L;
        running = false;
        paused = false;
        waiting = false;
        store.clearWaiting();
        store.clearScanRequest();
        store.saveEngine(false, false, 0, "");
        if (stoppedJob == 2) {
            for (Integer n : j2Queue) {
                if (CloneLogic.job2TransientStatus(store.job2Status(n))) {
                    store.setJob2Status(n, n == j2Current
                            && j2PasswordSubmitted
                            ? "Menunggu pemeriksaan" : "");
                }
            }
        }
        String msg = stoppedJob == 1
                ? CloneLogic.stoppedCloneMessage(stoppedPhase,
                        stoppedExpected, scanOnly)
                : "Dihentikan, anata. Tidak ada yang kulanjutkan diam-diam.";
        if (stoppedJob > 0) {
            store.setLastStatus(stoppedJob, msg);
            store.addHistory(stoppedJob, msg);
        }
        store.addLog(msg + " Sumber Berhenti=" + source + " run="
                + capturedRunId + " epoch=" + store.stopEpoch()
                + " tahap=" + stage + " fase=" + stoppedPhase
                + " target=" + stoppedExpected
                + ". Callback/tick/gesture terjadwal dibatalkan; "
                + "tombstone persisten mencegah resume diam-diam.");
        job = 0;
        j2RunPassword = "";
        j2RunEmails.clear();
        resetPerRunState();
        if (scanOnly && scanOrigin != null && !scanOrigin.isEmpty()) {
            if (!EngineControl.openMain(this, scanOrigin)) {
                PanelService.showDone(this, msg, scanOrigin);
            }
        } else {
            PanelService.showDone(this, msg,
                    stoppedJob == 2 ? "job2" : stoppedJob == 1 ? "job1" : null);
        }
        PanelService.refresh(this);
    }

    /** Pilihan menunggu divalidasi menurut jenisnya; pilihan basi diabaikan. */
    public synchronized boolean onWaitingChoice(String choice) {
        return onWaitingChoice(choice, "internal", capturedRunId);
    }

    public synchronized boolean onWaitingChoice(String choice, String source,
                                                long runId) {
        if (choice == null) return false;
        if (runId != capturedRunId || store == null
                || store.isRunTombstoned(capturedRunId)) {
            safeLog("[kontrol] sumber=" + source
                    + " perintah=PilihanMenunggu:" + choice + " run=" + runId
                    + " hasil=ditolak-basi/tombstone.");
            PanelService.refresh(this);
            return false;
        }
        if ("stop".equals(choice)) { stopEngine(source, runId); return true; }
        if ("pause".equals(choice)) { pauseEngine(source, runId); return true; }
        // Pilihan waiting eksplisit sekaligus membuka jeda waiting+paused
        // (mis. paused persisten sesudah update/toggle). Tanpa ini Lanjut
        // kartu ditolak dan Lanjut bar hanya membuka jeda, sehingga user
        // terjebak dua langkah yang labelnya berubah. Pilihan tidak sah
        // di bawah tetap tidak membuka jeda.
        if (!running || !waiting) {
            safeLog("Pilihan menunggu basi diabaikan: " + choice);
            PanelService.refresh(this);
            return false;
        }
        boolean allowed;
        if (WAIT_MANUAL.equals(waitingKind)) {
            allowed = "saran".equals(choice) || "isianku".equals(choice)
                    || "periksa".equals(choice);
        } else if (WAIT_SKIP.equals(waitingKind) || WAIT_VERIFY.equals(waitingKind)
                || WAIT_VERIFY_CLONE.equals(waitingKind)
                || WAIT_VERIFY_SKIP.equals(waitingKind)
                || WAIT_FILL_PASS.equals(waitingKind)
                || WAIT_CAPTCHA.equals(waitingKind)
                || WAIT_CODE.equals(waitingKind)
                || WAIT_RETRY.equals(waitingKind) || WAIT_GENERIC.equals(waitingKind)) {
            allowed = "lanjut".equals(choice) || "periksa".equals(choice)
                    || "lewati".equals(choice);
        } else {
            allowed = false;
        }
        if (!allowed) {
            status("Pilihan itu tidak berlaku untuk keadaan menunggu ini, anata. "
                    + store.waitingMessage());
            PanelService.refresh(this);
            return false;
        }
        // Lanjut pada waiting login tanpa bukti ketukan sel exact
        // (mis. restore tahap persisten) tidak boleh langsung
        // mengisi dialog/email/kata sandi/MASUK clone yang tampil:
        // buktikan ulang exact dari grid dulu. Lewati tetap sah.
        if (job == 2 && "lanjut".equals(choice)
                && !j2TapPending && !j2TappedExactClone
                && (WAIT_SKIP.equals(waitingKind)
                        || WAIT_VERIFY.equals(waitingKind)
                        || WAIT_VERIFY_SKIP.equals(waitingKind)
                        || WAIT_FILL_PASS.equals(waitingKind)
                        || WAIT_CAPTCHA.equals(waitingKind)
                        || WAIT_CODE.equals(waitingKind)
                        || ((WAIT_GENERIC.equals(waitingKind)
                                        || WAIT_RETRY.equals(waitingKind))
                                && !S2_OPEN.equals(stage)
                                && !S2_FIND.equals(stage)))) {
            bumpGeneration();
            paused = false;
            waitUntil = 0L;
            clearWaitingState();
            recoveries = 0;
            if (j2PasswordSubmitted) j2ReopenVerify = true;
            beginJob2Number();
            launchCloneApp();
            status("Aku buktikan lagi VMOSCloud" + j2Current
                    + " dari grid Clone App dulu ya, anata, agar tidak "
                    + "salah clone.");
            scheduleTick();
            PanelService.refresh(this);
            return true;
        }
        bumpGeneration();
        paused = false;
        waitUntil = 0L;
        dialogAttempts = 0;
        dialogLastTapAt = 0L;
        dialogSignature = "";
        dialogNoneTicks = 0;
        clearClipboardIfPending();

        // Waiting error/skip lama dinilai dari halaman saat pilihan
        // diketuk: beranda exact sesudah submit/captcha lewat berarti
        // nomor ini sudah masuk, bukan dilewati/diperiksa ulang.
        // Captcha yang masih tampil menolak keputusan ini.
        if (job == 2 && completeJob2FromHome(snapshot(),
                "pilihan waiting " + choice)) {
            return true;
        }
        if (job == 2 && j2PasswordSubmitted
                && ("lanjut".equals(choice) || "periksa".equals(choice))) {
            Snapshot snap = snapshot();
            // Waiting lama 2.0.69 di halaman Magic Box/UNKNOWN:
            // MASUK sudah tertekan dan halaman sandi sudah berubah,
            // jadi ini sukses tanpa membuka ulang clone.
            if (loginNextPageEvidence(snap, classify(snap))
                    && !hasLoginError(snap)) {
                // Satu snapshot waiting tidak cukup: buktikan
                // menetap 2 tick di tahap verifikasi yang sama,
                // tanpa membuka ulang clone/MASUK ulang.
                clearWaitingState();
                verifyStartedAt = System.currentTimeMillis();
                verifyGoneTicks = 0;
                setStage(S2_VERIFY_LOGIN, 30000);
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
        }

        if (job == 2 && WAIT_CAPTCHA.equals(waitingKind)
                && ("lanjut".equals(choice) || "lewati".equals(choice))) {
            if ("lewati".equals(choice)) {
                clearWaitingState();
                skipJob2Number("atas pilihan eksplisit anata sesudah captcha.");
                PanelService.refresh(this);
                return true;
            }
            Snapshot snap = snapshot();
            if (hasCaptcha(snap) && packageMatches(snap)) {
                enterCaptchaWaiting();
                PanelService.refresh(this);
                return true;
            }
            // Captcha lewat lalu beranda tampil: itu hasil masuk
            // nomor ini, walau flag submit lama tidak terbawa.
            j2HomeApproved = true;
            if (completeJob2FromHome(snap, "captcha selesai")) {
                return true;
            }
            j2HomeApproved = false;
            clearWaitingState();
            recoveries = 0;
            fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
            j2FieldFocusAttempts = 0;
            j2EmailRepairCycles = 0;
            j2EmailExactVerified = false;
            // Captcha sesudah email salah tidak membuktikan email
            // terkirim benar. Halaman email dibaca/diperbaiki exact
            // lagi; halaman kata sandi/home dinilai tickWaitLogin.
            if (classify(snap) == CloneLogic.Page.LOGIN_EMAIL
                    && packageMatches(snap)) {
                j2EmailSubmitted = false;
                j2EmailSubmitAttempts = 0;
                saveContext();
                setStage(S2_FILL_EMAIL, 30000);
                status("Captcha sudah lewat. Kuperiksa dan perbaiki email VMOSCloud"
                        + j2Current + " sampai exact ya, anata.");
            } else {
                setStage(S2_WAIT_LOGIN, 45000);
                status("Captcha sudah lewat. Kubaca halaman VMOSCloud"
                        + j2Current + " lagi ya, anata.");
            }
            scheduleTick();
            PanelService.refresh(this);
            return true;
        }

        if (job == 2 && WAIT_CODE.equals(waitingKind)
                && ("lanjut".equals(choice) || "lewati".equals(choice))) {
            if ("lewati".equals(choice)) {
                clearWaitingState();
                skipJob2Number("atas pilihan eksplisit anata sesudah "
                        + "prompt kode verifikasi.");
                PanelService.refresh(this);
                return true;
            }
            Snapshot snap = snapshot();
            if (hasLoginError(snap) && packageMatches(snap)) {
                // Kode salah tetap error, bukan prompt lagi.
                enterWaiting(WAIT_SKIP,
                        "Kode verifikasi VMOSCloud" + j2Current
                                + " ditolak, anata. Aku tidak mengklik "
                                + "ulang; periksa layarnya ya, Lanjut "
                                + "berarti lewati nomor ini.",
                        "", 0, 0);
                PanelService.refresh(this);
                return true;
            }
            if (hasVerificationCodePrompt(snap) && packageMatches(snap)) {
                enterCodeWaiting();
                PanelService.refresh(this);
                return true;
            }
            // Kode selesai: nilai halaman berikutnya apa adanya.
            j2HomeApproved = true;
            if (completeJob2FromHome(snap, "kode verifikasi selesai")) {
                return true;
            }
            j2HomeApproved = false;
            clearWaitingState();
            recoveries = 0;
            if (j2PasswordSubmitted) {
                verifyStartedAt = System.currentTimeMillis();
                verifyGoneTicks = 0;
                setStage(S2_VERIFY_LOGIN, 30000);
            } else if (j2EmailSubmitted) {
                setStage(S2_WAIT_PASS, 45000);
            } else {
                setStage(S2_WAIT_LOGIN, 45000);
            }
            status("Kode verifikasi sudah lewat. Kubaca halaman VMOSCloud"
                    + j2Current + " lagi ya, anata.");
            scheduleTick();
            PanelService.refresh(this);
            return true;
        }

        if (job == 2 && "lanjut".equals(choice)
                && (WAIT_SKIP.equals(waitingKind)
                        || WAIT_GENERIC.equals(waitingKind)
                        || WAIT_RETRY.equals(waitingKind))) {
            Snapshot snap = snapshot();
            Node emailNode = emailField(snap);
            String targetEmail = runEmail();
            if (classify(snap) == CloneLogic.Page.LOGIN_EMAIL
                    && packageMatches(snap) && emailNode != null
                    && targetEmail != null
                    && CloneLogic.emailCorruptedTarget(
                            emailNode.text, targetEmail)) {
                clearWaitingState();
                recoveries = 0;
                j2EmailSubmitted = false;
                j2EmailSubmitAttempts = 0;
                j2EmailRepairCycles = 0;
                j2EmailExactVerified = false;
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                j2FieldFocusAttempts = 0;
                saveContext();
                store.addLog("Waiting lama VMOSCloud" + j2Current
                        + " dinilai ulang: email kolom rusak pola i->c ("
                        + CloneLogic.maskEmail(emailNode.text.trim())
                        + "), target exact "
                        + CloneLogic.maskEmail(targetEmail)
                        + "; kuperbaiki, bukan kulewati.");
                status("Email VMOSCloud" + j2Current
                        + " terisi salah. Kuperbaiki sampai exact ya, anata.");
                setStage(S2_FILL_EMAIL, 30000);
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
        }

        if (job == 2 && ("lanjut".equals(choice) || "lewati".equals(choice))
                && (WAIT_SKIP.equals(waitingKind)
                        || WAIT_VERIFY.equals(waitingKind)
                        || WAIT_VERIFY_SKIP.equals(waitingKind)
                        || WAIT_FILL_PASS.equals(waitingKind)
                        || WAIT_CODE.equals(waitingKind)
                        || WAIT_GENERIC.equals(waitingKind)
                        || WAIT_RETRY.equals(waitingKind))) {
            String kindBeforeChoice = waitingKind;
            String messageBeforeChoice = store.waitingMessage();
            boolean verifyOrigin = WAIT_VERIFY_SKIP.equals(kindBeforeChoice)
                    || S2_VERIFY_LOGIN.equals(stage)
                    || messageBeforeChoice.contains("masih di halaman masuk")
                    || messageBeforeChoice.contains(
                            "kembali ke halaman masuk sesudah MASUK")
                    || messageBeforeChoice.contains(
                            "ditolak atau ada verifikasi");
            Snapshot snap = snapshot();
            CloneLogic.Page page = classify(snap);
            Node field = passwordField(snap);
            boolean exactPassword = page == CloneLogic.Page.LOGIN_PASSWORD
                    && packageMatches(snap) && field != null;
            boolean emailOk = exactPassword && !displayedOtherEmail(snap)
                    && (displayedEmailMatches(snap)
                            || j2DirectPasswordApproved);
            boolean settledAuth = (page == CloneLogic.Page.LOGIN_EMAIL
                    || page == CloneLogic.Page.LOGIN_PASSWORD)
                    && packageMatches(snap);
            int route = CloneLogic.passwordWaitingChoiceRoute(
                    kindBeforeChoice, choice, verifyOrigin,
                    j2PasswordSubmitted, exactPassword, emailOk,
                    field != null
                            && CloneLogic.passwordFieldEmpty(field.text),
                    exactPassword && hasLoginError(snap),
                    j2StalePasswordSubmitCleared, settledAuth,
                    j2MaskedLatchProven(),
                    j2PasswordSubmitted
                            && loginNextPageEvidence(snap, page)
                            && !hasLoginError(snap));
            if (route == CloneLogic.WAIT_PASS_CHOICE_FILL) {
                clearWaitingState();
                if (j2PasswordSubmitted) {
                    j2PasswordSubmitted = false;
                    j2StalePasswordSubmitCleared = true;
                    saveContext();
                    store.addLog("Pilihan waiting VMOSCloud" + j2Current
                            + " dinilai ulang: halaman kata sandi exact"
                            + " beremail cocok dan kolom kosong, jadi flag"
                            + " MASUK lama basi; kata sandi kuisi, bukan"
                            + " kulewati.");
                }
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                resetFillDiagnostics();
                j2FieldFocusAttempts = 0;
                j2PasswordClearAttempts = 0;
                resetPasswordFillProgress();
                markProgress();
                status("Halaman kata sandi VMOSCloud" + j2Current
                        + " tampil dan kolomnya kosong. Aku isi ya, anata.");
                setStage(S2_FILL_PASS, 30000);
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
            if (route == CloneLogic.WAIT_PASS_CHOICE_VERIFY) {
                // MASUK + masked latch terbukti dan halaman sandi
                // sudah berubah: verifikasi menetap lalu sukses dan
                // lanjut nomor berikutnya. Jangan baca ulang sebagai
                // halaman login (akar Lanjut berputar di rentang 39).
                clearWaitingState();
                recoveries = 0;
                verifyStartedAt = System.currentTimeMillis();
                verifyGoneTicks = 0;
                status("Halaman kata sandi VMOSCloud" + j2Current
                        + " sudah berubah. Aku pastikan menetap ya, anata.");
                setStage(S2_VERIFY_LOGIN, 30000);
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
            if (route == CloneLogic.WAIT_PASS_CHOICE_READ) {
                // Belum ada bukti MASUK nyata + halaman menetap untuk
                // skip. Baca ulang halaman login exact; tahap ini
                // mengisi kolom kosong atau menunggu error/email lain,
                // tidak melewati nomor.
                clearWaitingState();
                recoveries = 0;
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                j2FieldFocusAttempts = 0;
                j2PasswordClearAttempts = 0;
                status("Aku baca lagi halaman masuk VMOSCloud" + j2Current
                        + " dulu ya, anata; belum kulewati.");
                setStage(S2_WAIT_LOGIN, 45000);
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
            if (route == CloneLogic.WAIT_PASS_CHOICE_SKIP) {
                clearWaitingState();
                skipJob2Number("lewati".equals(choice)
                        ? "atas pilihan eksplisit anata."
                        : "sesudah MASUK tertekan dan halaman masuk menetap.");
                PanelService.refresh(this);
                return true;
            }
        }

        if (job == 1 && WAIT_MANUAL.equals(waitingKind)
                && ("saran".equals(choice) || "isianku".equals(choice))) {
            int start = "saran".equals(choice)
                    ? store.waitingSuggestedStart() : j1ManualStart;
            int end = "saran".equals(choice)
                    ? store.waitingSuggestedEnd() : j1ManualEnd;
            if (start <= 0 || end < start) {
                int[] range = parseRange(store.waitingSuggestion());
                if (range != null) { start = range[0]; end = range[1]; }
            }
            if (start <= 0 || end < start) {
                status("Rentangnya belum jelas, anata. " + store.waitingMessage());
                scheduleTick();
                PanelService.refresh(this);
                return true;
            }
            // Jangan putuskan dari pindai lama: pindai ulang penuh dulu,
            // baru rentang pilihan divalidasi terhadap keadaan terbaru.
            pendingManualStart = start;
            pendingManualEnd = end;
            store.saveJob1PendingRange(start, end);
            clearWaitingState();
            beginScan();
            setStage(S1_OPEN, 30000);
            status("Baik, kuperiksa ulang dulu sebelum membuat VMOSCloud"
                    + start + " sampai VMOSCloud" + end + " ya, anata.");
            store.addLog("Rentang pilihan diterima untuk divalidasi ulang: "
                    + start + "–" + end + ".");
            launchCloneApp();
            scheduleTick();
            PanelService.refresh(this);
            return true;
        }

        if ("periksa".equals(choice)) {
            String kind = waitingKind;
            clearWaitingState();
            recoveries = 0;
            if (job == 1) {
                scanAutoRestarts = 0;
                if (WAIT_VERIFY_CLONE.equals(kind)) verifyRescans = 0;
                recoverJob1FromCurrentPage(WAIT_VERIFY_CLONE.equals(kind));
            } else if (job == 2 && WAIT_VERIFY.equals(kind)
                    && j2PasswordSubmitted) {
                // Periksa ulang sesudah MASUK berarti buka lagi nomor exact
                // yang sama dari Clone App, bukan menunggu halaman lama.
                // Submitted dipertahankan agar login yang kembali tidak
                // diisi/diklik ulang diam-diam.
                j2ReopenVerify = true;
                j2TappedExactClone = false;
                j2TapPending = false;
                j2VmPackage = "";
                beginJob2Number();
                launchCloneApp();
                status("Aku buka lagi VMOSCloud" + j2Current
                        + " dari grid untuk memeriksa hasil masuknya ya, anata.");
            } else if (job == 2) {
                beginJob2Number();
                launchCloneApp();
                status("Aku periksa ulang dari grid Clone App ya, anata.");
            }
            scheduleTick();
            PanelService.refresh(this);
            return true;
        }

        String kind = waitingKind;
        clearWaitingState();
        if (job == 1 && WAIT_VERIFY_CLONE.equals(kind)) {
            // "Buat ulang" hanya permintaan memeriksa bukti. Fase Klon,
            // target, dan baseline dipertahankan; decideJob1 baru boleh
            // membukanya sesudah pindai lengkap membuktikan inventory
            // persis baseline dan target/ekstra belum ada.
            int target = j1ExpectedNext;
            j1RecreateRequested = true;
            verifyRescans = 0;
            recoveries = 0;
            scanAutoRestarts = 0;
            beginScan();
            setStage(S1_OPEN, 30000);
            status("Baik, anata. Kupindai grid secara lengkap dulu; "
                    + "aku hanya membuat ulang"
                    + (target > 0 ? " VMOSCloud" + target : " clone")
                    + " bila terbukti hasil Klon sebelumnya belum ada "
                    + "dan tidak ada clone ekstra ya.");
            store.addLog("Anata memilih buat ulang sesudah verifikasi clone; "
                    + "fase Klon/target/baseline dipertahankan sampai "
                    + "pindai lengkap membuktikan target belum ada.");
            launchCloneApp();
            scheduleTick();
        } else if (job == 2 && WAIT_SKIP.equals(kind)) {
            skipJob2Number("atas pilihan anata.");
        } else if (job == 2 && WAIT_VERIFY.equals(kind)
                && (S2_WAIT_LOGIN.equals(stage)
                        || "home".equals(j2PendingApproval))) {
            // Sudah di beranda / kata sandi langsung: Lanjut adalah
            // persetujuan eksplisit user untuk keadaan yang ditanyakan.
            if ("home".equals(j2PendingApproval)) j2HomeApproved = true;
            else if ("direct-password".equals(j2PendingApproval)) {
                j2DirectPasswordApproved = true;
            }
            j2PendingApproval = "";
            status("Baik, kulanjutkan sesuai keadaan layarnya ya, anata.");
            scheduleTick();
        } else if (job == 2 && WAIT_VERIFY.equals(kind)
                && j2PasswordSubmitted) {
            j2ReopenVerify = true;
            j2TappedExactClone = false;
            j2TapPending = false;
            j2VmPackage = "";
            beginJob2Number();
            launchCloneApp();
            status("Aku buka lagi VMOSCloud" + j2Current
                    + " dari grid untuk memeriksa hasil masuknya ya, anata.");
            scheduleTick();
        } else if (job == 2 && WAIT_VERIFY.equals(kind)) {
            // MASUK belum terbukti tertekan: VERIFY tidak boleh dimasuki.
            // Baca halaman kata sandi dulu; kolom kosong exact diisi,
            // bukan diverifikasi lalu dilewati.
            fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
            j2FieldFocusAttempts = 0;
            j2PasswordClearAttempts = 0;
            setStage(S2_WAIT_PASS, 45000);
            status("Aku baca halaman kata sandi VMOSCloud" + j2Current
                    + " dulu ya, anata.");
            scheduleTick();
        } else if (job == 1 && (WAIT_RETRY.equals(kind)
                || WAIT_GENERIC.equals(kind))) {
            // Lanjut eksplisit sesudah waiting restart-habis harus
            // mendapat anggaran restart baru, sama seperti Periksa
            // ulang; tanpa ini kegagalan pertama langsung waiting
            // lagi walau user sudah memilih lanjut.
            recoveries = 0;
            scanAutoRestarts = 0;
            recoverJob1FromCurrentPage();
            scheduleTick();
        } else if (job == 2 && (WAIT_RETRY.equals(kind)
                || WAIT_GENERIC.equals(kind))
                && S2_WAIT_LOGIN.equals(stage)
                && !j2EmailSubmitted && !j2PasswordSubmitted) {
            // Waiting sesudah clone exact terbuka (mis. dialog izin
            // pertama) dilanjutkan dari halaman/dialog saat ini, bukan
            // dibuang kembali ke grid. Interrupter membaca ulang makna
            // dialog dan nomor yang disebut sebelum mengetuk apa pun.
            recoveries = 0;
            wrongTabAttempts = 0;
            j2TapPending = true;
            j2UnknownStableTicks = 0;
            j2GraceUntil = System.currentTimeMillis() + scaled(4000);
            stageDeadline = System.currentTimeMillis()
                    + CloneLogic.stageDeadlineMs(timingSpeed(), 45000L);
            stageStartedAt = System.currentTimeMillis();
            stageDeadlineCap = stageDeadline;
            saveEngineState();
            status("Lanjut lagi ya, anata. Kuperiksa halaman VMOSCloud"
                    + j2Current + " yang sedang terbuka.");
            scheduleTick();
        } else if (job == 2 && (WAIT_RETRY.equals(kind)
                || WAIT_GENERIC.equals(kind))
                && !j2EmailSubmitted && !j2PasswordSubmitted) {
            recoveries = 0;
            wrongTabAttempts = 0;
            beginJob2Number();
            status("Lanjut lagi ya, anata. Kucari lagi dari grid Clone App.");
            launchCloneApp();
            scheduleTick();
        } else if (WAIT_RETRY.equals(kind)) {
            recoveries = 0;
            j2KeyboardBacks = 0;
            j2KeyboardBackSent = false;
            fillAttempt = 0;
            fillStep = 0;
            fillVerifyPending = false;
            j2FieldFocusAttempts = 0;
            j2PasswordClearAttempts = 0;
            swipeFailures = 0;
            stageDeadline = System.currentTimeMillis()
                    + CloneLogic.stageDeadlineMs(timingSpeed(), 30000L);
            stageStartedAt = System.currentTimeMillis();
            stageDeadlineCap = stageDeadline;
            saveEngineState();
            status("Kucoba lagi ya, anata.");
            if (stage.endsWith(":open")) launchCloneApp();
            scheduleTick();
        } else {
            recoveries = 0;
            j2KeyboardBacks = 0;
            j2KeyboardBackSent = false;
            stageDeadline = System.currentTimeMillis()
                    + CloneLogic.stageDeadlineMs(timingSpeed(), 30000L);
            stageStartedAt = System.currentTimeMillis();
            stageDeadlineCap = stageDeadline;
            saveEngineState();
            status("Lanjut lagi ya, anata.");
            if (stage.endsWith(":open")) launchCloneApp();
            scheduleTick();
        }
        PanelService.refresh(this);
        return true;
    }

    /** Isian manual hanya untuk menunggu manual Pekerjaan 1. */
    public synchronized void onWaitingManualInput(String text) {
        onWaitingManualInput(text, "internal", capturedRunId);
    }

    public synchronized void onWaitingManualInput(String text, String source,
                                                  long runId) {
        if (runId != capturedRunId || store == null
                || store.isRunTombstoned(capturedRunId)) {
            safeLog("[kontrol] sumber=" + source
                    + " perintah=IsianManual run=" + runId
                    + " hasil=ditolak-basi/tombstone.");
            PanelService.refresh(this);
            return;
        }
        if (!running || job != 1 || !waiting || !WAIT_MANUAL.equals(waitingKind)) {
            safeLog("Isian manual diterima di luar menunggu manual; kuabaikan.");
            PanelService.refresh(this);
            return;
        }
        int highest;
        try {
            highest = Integer.parseInt(text == null ? "" : text.trim());
        } catch (NumberFormatException e) {
            status("Isian manualnya harus angka clone tertinggi, anata.");
            PanelService.refresh(this);
            return;
        }
        if (highest < 0 || highest > CloneLogic.AUTO_MAX) {
            status("Clone tertinggi harus 0 sampai " + CloneLogic.AUTO_MAX + ", anata.");
            PanelService.refresh(this);
            return;
        }
        bumpGeneration();
        paused = false;
        TreeSet<Integer> effective = new TreeSet<>();
        for (Integer n : scanNumbers) if (n != null && n <= highest) effective.add(n);
        if (highest > 0) effective.add(highest);
        scanNumbers = effective;
        // Koreksi user dicatat sebagai koreksi, bukan pindai penuh, dan
        // tidak membuka gerbang Pekerjaan 2. Keputusan tetap sesudah
        // pindai ulang penuh agar tidak membuat clone dari catatan lama.
        store.saveManualCorrection(scanBasic, scanNumbers);
        store.addLog("Anata mengoreksi clone tertinggi menjadi VMOSCloud" + highest + ".");
        pendingManualStart = j1ManualStart;
        pendingManualEnd = j1ManualEnd;
        store.saveJob1PendingRange(pendingManualStart, pendingManualEnd);
        clearWaitingState();
        beginScan();
        setStage(S1_OPEN, 30000);
        status("Baik, dengan koreksimu kuperiksa ulang gridnya dulu ya, anata.");
        launchCloneApp();
        scheduleTick();
        PanelService.refresh(this);
    }

    private void clearWaitingState() {
        waiting = false;
        waitingKind = WAIT_GENERIC;
        store.clearWaiting();
        saveEngineState();
    }

    /**
     * Pemulihan Pekerjaan 1 membaca halaman yang sedang tampil dulu.
     * Edit lanjut cek nama bawaan/Klon, Pilih APP lanjut PILIH, grid pindai
     * ulang. Ini mencegah loop FAB→waiting→FAB saat halaman lanjutan
     * sebenarnya sudah terbuka.
     */
    private void recoverJob1FromCurrentPage() {
        recoverJob1FromCurrentPage(false);
    }

    private void recoverJob1FromCurrentPage(boolean forceVerifyGridScan) {
        armResumeKlonHold();
        Snapshot snap = snapshot();
        CloneLogic.Page page = classify(snap);
        int previousStage = (S1_RENAME.equals(stage)
                || S1_CONFIRM.equals(stage))
                ? CloneLogic.JOB1_STAGE_RENAME_CONFIRM
                : (S1_ADD.equals(stage) || S1_CHOOSE.equals(stage))
                        ? CloneLogic.JOB1_STAGE_ADD_CHOOSE
                        : CloneLogic.JOB1_STAGE_OTHER;
        int decision = CloneLogic.job1RecoveryDecision(page, j1ExpectedNext,
                j1IntentPhase, j1VerifyOnly, previousStage);
        if (pendingManualStart > 0
                || ((decision == CloneLogic.JOB1_RECOVERY_RENAME
                        || decision == CloneLogic.JOB1_RECOVERY_CHOOSE)
                        && (!j1CreationScanProven
                                || !CloneLogic.job1TargetAllowed(j1ExpectedNext,
                                j1ManualStart, j1ManualEnd, j1VerifyOnly,
                                pendingManualStart > 0)))) {
            decision = CloneLogic.JOB1_RECOVERY_SCAN;
        }
        recoveries = 0;
        wrongTabAttempts = 0;
        forceVerifyGridScan = forceVerifyGridScan
                && decision == CloneLogic.JOB1_RECOVERY_VERIFY;
        if (decision == CloneLogic.JOB1_RECOVERY_RENAME) {
            addAttempts = 0;
            chooseAttempts = 0;
            resetRenameState();
            setStage(S1_RENAME, 30000);
            status(j1IntentPhase
                    >= CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED
                    ? "Nama bawaan VMOSCloud sudah terverifikasi, anata. "
                            + "Kulanjutkan ke tombol Klon dari halaman "
                            + "saat ini ya; Clone App yang memberi nomor "
                            + j1ExpectedNext + "."
                    : "Halaman Ubah nama/ikon masih terbuka, anata. "
                            + "Kupastikan nama bawaannya VMOSCloud, tanpa "
                            + "mengedit atau membuka keyboard ya.");
            store.addLog("Pemulihan Pekerjaan 1: halaman terbaca "
                    + CloneLogic.pageLabel(page)
                    + "; lanjut Ubah nama/ikon apa adanya untuk target "
                    + "VMOSCloud" + j1ExpectedNext
                    + ", tidak mengulang tombol tambah.");
        } else if (decision == CloneLogic.JOB1_RECOVERY_CHOOSE) {
            addAttempts = 0;
            chooseAttempts = 0;
            setStage(S1_CHOOSE, 30000);
            status("Halaman Pilih APP masih terbuka, anata. "
                    + "Kupilih VMOSCloud basic ya.");
            store.addLog("Pemulihan Pekerjaan 1: halaman Pilih APP dikenali; "
                    + "lanjut PILIH basic, tidak mengulang tombol tambah.");
        } else if (decision == CloneLogic.JOB1_RECOVERY_VERIFY
                && page == CloneLogic.Page.RENAME_CLONE
                && !forceVerifyGridScan) {
            setStage(S1_VERIFY, 45000);
            status("Aku tunggu bukti clone barunya ya, anata. "
                    + "Tidak kutekan Klon lagi.");
            store.addLog("Pemulihan Pekerjaan 1: clone pending-verify masih "
                    + "di Ubah nama/ikon; hanya verifikasi, Klon tidak diulang.");
        } else {
            addAttempts = 0;
            chooseAttempts = 0;
            attemptsForExpected = 0;
            blacklistedAddBounds.clear();
            beginScan();
            setStage(S1_OPEN, 30000);
            status("Lanjut lagi ya, anata. Kuperiksa ulang grid Clone App dulu.");
            store.addLog("Pemulihan Pekerjaan 1: halaman terbaca "
                    + CloneLogic.pageLabel(page) + "; pindai ulang grid.");
        }
        // Bila Clone App sudah di depan, jangan launch lagi: intent ke
        // activity utama dapat mengangkat grid menimpa Pilih/Edit yang
        // sedang dilanjutkan. Launch hanya bila user di aplikasi lain.
        if (!isCloneHostPackage(snap, snap.rootPackage)) launchCloneApp();
        saveEngineState();
        saveContext();
    }

    private static int[] parseRange(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+)\\D+(\\d+)").matcher(text);
        if (!m.find()) return null;
        try {
            int a = Integer.parseInt(m.group(1));
            int b = Integer.parseInt(m.group(2));
            if (a > 0 && b >= a) return new int[]{a, b};
        } catch (NumberFormatException ignored) { }
        return null;
    }

    // ------------------------------------------------------------ kecepatan

    private int speed() {
        int s = store != null ? store.speed() : 1;
        return Math.max(0, Math.min(2, s));
    }

    /**
     * Speed pilihan hanya untuk pembuatan. Verify-only dan fase
     * buka/pindai/putuskan/verifikasi grid selalu ritme Cepat:
     * sebelumnya tick Lambat 1500ms + wait pindai 900ms ter-skala 2x
     * membuat check-only 35-40 detik. Hold awal/batas/Lanjut sebelum
     * Klon tetap memakai speed() asli, jadi jendela Pause tidak hilang.
     */
    private boolean scanPhase() {
        return job == 1 && (j1VerifyOnly
                || S1_OPEN.equals(stage) || S1_SCAN.equals(stage)
                || S1_DECIDE.equals(stage) || S1_VERIFY.equals(stage));
    }

    private int timingSpeed() {
        return CloneLogic.timingSpeed(speed(), scanPhase());
    }

    private long tickMs() {
        return CloneLogic.tickMs(timingSpeed());
    }

    private long scaled(long ms) {
        return CloneLogic.scaledDelay(timingSpeed(), ms);
    }

    private void scheduleTick() {
        if (!running) return;
        // Selalu ganti jadwal lama: tidak ada tick generasi lama yang
        // bisa membunuh loop sesudah Pause/Lanjut/pilihan menunggu.
        handler.removeCallbacks(tickRunnable);
        loopScheduled = true;
        scheduledGeneration = generation;
        long delay;
        if (paused || waiting) {
            delay = 1500L;
        } else {
            long waitRemaining = waitUntil - System.currentTimeMillis();
            delay = Math.max(tickMs(), waitRemaining);
        }
        handler.postDelayed(tickRunnable, Math.max(0L, delay));
    }

    private void waitMs(long ms) {
        long until = System.currentTimeMillis() + scaled(ms);
        if (until > waitUntil) waitUntil = until;
    }

    private void waitRawMs(long ms) {
        long until = System.currentTimeMillis() + Math.max(0L, ms);
        if (until > waitUntil) waitUntil = until;
    }

    /**
     * Arm ulang hold sebelum Klon sesudah Lanjut/pilihan menunggu.
     * Pause selama tenggang/hold membatalkan tick+gesture (generasi baru);
     * Lanjut berikutnya meng-arm lagi, jadi Pause kedua selalu punya
     * jendela nyata sebelum Klon pertama terkirim.
     */
    private void armResumeKlonHold() {
        if (job != 1) return;
        long hold = CloneLogic.resumeBeforeKlonHoldMs(speed(), j1VerifyOnly,
                j1IntentPhase);
        if (hold <= 0L) return;
        resumeKlonHoldPending = true;
        creationBoundaryMask &= ~(1 << 4);
        long grace = CloneLogic.resumeGraceMs(speed(), j1VerifyOnly,
                j1IntentPhase);
        if (grace > 0L) waitRawMs(grace);
        extendDeadline(hold + grace + 5000L);
        store.addLog("[kontrol] sumber=Lanjut perintah=HoldSebelumKlon run="
                + capturedRunId + " target=" + j1ExpectedNext
                + " holdMs=" + hold + " graceMs=" + grace
                + " hasil=di-arm-ulang; Pause dapat menahan sebelum Klon.");
    }

    /** Konsumsi hold Lanjut tepat sebelum keputusan ketuk Klon. */
    private boolean resumeKlonHold() {
        if (!resumeKlonHoldPending) return false;
        resumeKlonHoldPending = false;
        long hold = CloneLogic.resumeBeforeKlonHoldMs(speed(), j1VerifyOnly,
                j1IntentPhase);
        if (hold <= 0L) return false;
        waitRawMs(hold);
        extendDeadline(hold + 5000L);
        status("Nama bawaan kubiarkan apa adanya, anata. Kutahan sebentar sebelum Klon; "
                + "ketuk Pause bila mau menahan, atau Berhenti.");
        store.addLog("[kontrol] sumber=mesin perintah=HoldSebelumKlon run="
                + capturedRunId + " target=" + j1ExpectedNext
                + " holdMs=" + hold + " hasil=menahan-sebelum-Klon.");
        return true;
    }

    /** Jeda batas tahap sekali per target; Pause selama jeda membatalkan aksi berikut. */
    private boolean creationBoundary(int kind, String label) {
        int bit = 1 << kind;
        if ((creationBoundaryMask & bit) != 0) return false;
        creationBoundaryMask |= bit;
        long delay = CloneLogic.creationBoundaryDelayMs(speed(), j1VerifyOnly, kind);
        if (delay <= 0) return false;
        waitRawMs(delay);
        extendDeadline(delay + 5000L);
        if (speed() >= 2) {
            status(label + " Kujeda sebentar di batas tahap ini, anata; "
                    + "ketuk Pause bila mau menahan sebelum lanjut.");
        }
        return true;
    }

    // --------------------------------------------------------- status/simpan

    private void status(String msg) {
        if (store != null && store.isRunTombstoned(capturedRunId)) return;
        if (msg == null) msg = "";
        if (!msg.equals(lastStatusSent) && (job == 1 || job == 2)) {
            store.setLastStatus(job, msg);
        }
        if (!msg.equals(lastStatusSent)) {
            lastStatusSent = msg;
            PanelService.refresh(this);
        }
    }

    private void logStatus(String msg) {
        store.addLog(msg);
        status(msg);
    }

    private void saveEngineState() {
        if (store == null) return;
        if (running && !CloneLogic.canPersistEngineRun(capturedRunId,
                store.engineRunId(), store.stoppedRunId(),
                capturedStopEpoch, store.stopEpoch())) return;
        String savedStage = stage;
        if (job == 1 && j1VerifyOnly) savedStage = stage + ":verify-only";
        store.saveEngineForRun(capturedRunId, capturedStopEpoch, running,
                paused, running ? job : 0, running ? savedStage : "");
    }

    private void setStage(String newStage, long timeoutMs) {
        String previousStage = stage;
        stage = newStage;
        if (store != null && job == 1 && !j1VerifyOnly
                && newStage != null && !newStage.equals(previousStage)
                && (S1_ADD.equals(newStage) || S1_CHOOSE.equals(newStage)
                        || S1_RENAME.equals(newStage)
                        || S1_CONFIRM.equals(newStage)
                        || S1_VERIFY.equals(newStage))) {
            store.addLog("Tahap Pekerjaan 1: " + humanStage(newStage)
                    + (j1ExpectedNext > 0
                            ? " untuk VMOSCloud" + j1ExpectedNext : "")
                    + ".");
        }
        stageStartedAt = System.currentTimeMillis();
        stageDeadline = stageStartedAt + CloneLogic.stageDeadlineMs(timingSpeed(), timeoutMs);
        // Perpanjangan hanya untuk progres terverifikasi dan dibatasi.
        stageDeadlineCap = stageStartedAt
                + CloneLogic.stageDeadlineMs(timingSpeed(), Math.max(timeoutMs * 3L, 60000L));
        saveEngineState();
        saveContext();
    }

    private void extendDeadline(long extraMs) {
        long candidate = System.currentTimeMillis()
                + CloneLogic.stageDeadlineMs(timingSpeed(), extraMs);
        stageDeadline = Math.min(stageDeadlineCap,
                Math.max(stageDeadline, candidate));
    }

    private void setCloneIntentPhase(int phase) {
        j1IntentPhase = Math.max(CloneLogic.CLONE_INTENT_NONE,
                Math.min(CloneLogic.CLONE_INTENT_CONFIRM_SENT, phase));
        j1ClonePendingVerify =
                j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT;
        confirmTapped = j1ClonePendingVerify;
        if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            store.addLog("[kontrol] sumber=mesin perintah=Klon run="
                    + capturedRunId + " target=" + j1ExpectedNext
                    + " hasil=dispatch-dicatat-sebelum-aksi.");
        }
        saveContext();
    }

    private void saveContext() {
        if (store == null || !running
                || !CloneLogic.canPersistEngineRun(capturedRunId,
                        store.engineRunId(), store.stoppedRunId(),
                        capturedStopEpoch, store.stopEpoch())) return;
        if (job == 1) {
            store.saveJob1Context(j1VerifyOnly, j1ManualValidated,
                    j1ExpectedNext, j1IntentPhase,
                    j1BaselineNumbers, j1BaselineKnown,
                    j1RecreateRequested);
        } else if (job == 2) {
            store.saveJob2Context(j2Current, j2Index, j2VmPackage,
                    j2EmailSubmitted, j2PasswordSubmitted,
                    j2TappedExactClone, j2PasswordFilledByUs,
                    j2PasswordFullDispatchAccepted,
                    j2PasswordMaskedVerified);
        }
    }

    static String humanStage(String stage) {
        if (stage == null) return "";
        switch (stage) {
            case S1_OPEN: return "membuka Clone App";
            case S1_SCAN: return "memindai grid Clone App";
            case S1_DECIDE: return "memutuskan clone berikutnya";
            case S1_ADD: return "mencari tombol tambah clone";
            case S1_CHOOSE: return "memilih VMOSCloud basic";
            case S1_RENAME: return "melewati Ubah nama/ikon apa adanya";
            case S1_CONFIRM: return "mengonfirmasi clone";
            case S1_VERIFY: return "membuktikan clone baru";
            case S2_OPEN: return "membuka Clone App";
            case S2_FIND: return "mencari clone di grid";
            case S2_WAIT_LOGIN: return "menunggu halaman masuk";
            case S2_FILL_EMAIL: case S2_PASTE_EMAIL: case S2_CLOSE_KB_EMAIL:
                return "mengisi email";
            case S2_WAIT_PASS: return "menunggu halaman kata sandi";
            case S2_FILL_PASS: case S2_PASTE_PASS: case S2_CLOSE_KB_PASS:
                return "mengisi kata sandi";
            case S2_VERIFY_LOGIN: return "memverifikasi hasil masuk";
            default: return "bekerja";
        }
    }

    private int waitingNumberForStore() {
        return job == 2 ? j2Current : (job == 1 ? j1ExpectedNext : 0);
    }

    private void enterWaiting(String kind, String message, String suggestion,
                              int suggestedStart, int suggestedEnd) {
        if (!running || store == null
                || store.isRunTombstoned(capturedRunId)) return;
        clearClipboardIfPending();
        // Scan berakhir ke waiting: pulihkan posisi home dan kartu
        // waiting penuh sebelum pesan waiting disimpan/ditampilkan.
        PanelService.setScanCompact(false);
        waiting = true;
        waitingKind = kind;
        store.saveWaitingContext(kind, job, waitingNumberForStore(), stage,
                suggestedStart, suggestedEnd, message,
                suggestion == null ? "" : suggestion);
        saveContext();
        saveEngineState();
        status(message);
        store.addLog("Menunggu keputusan anata: " + message);
        PanelService.refresh(this);
    }

    /** Menunggu manual dengan guard saran: -1 berarti tidak ada saran sah. */
    private void enterWaitingManual(CloneLogic.ManualCheck check, String prefix) {
        boolean hasSuggestion = check.suggestedStart >= 1
                && check.suggestedEnd >= check.suggestedStart
                && check.suggestedEnd <= CloneLogic.AUTO_MAX;
        String message = prefix + check.message
                + (hasSuggestion
                        ? " Saranku: buat VMOSCloud" + check.suggestedStart
                                + " sampai VMOSCloud" + check.suggestedEnd
                                + " (jumlahnya sama), anata."
                        : " Belum ada saran rentang yang aman, anata.");
        enterWaiting(WAIT_MANUAL, message,
                hasSuggestion ? check.suggestedStart + "-" + check.suggestedEnd : "",
                hasSuggestion ? check.suggestedStart : 0,
                hasSuggestion ? check.suggestedEnd : 0);
    }

    /**
     * Saran waiting otomatis menjaga Sampai pilihan anata. Berbeda dari
     * manual yang menjaga jumlah; otomatis tidak boleh diam-diam berubah
     * menjadi rentang jumlah-sama yang melewati Sampai awal.
     */
    private void enterWaitingAutoRange(int start, int end, String prefix) {
        int[] suggestion = CloneLogic.suggestedJob1Range(
                false, scanNumbers, true, start, end);
        boolean hasSuggestion = suggestion != null;
        String message = prefix
                + "Rentang otomatis " + start + "–" + end
                + " belum bisa kulanjutkan dengan aman dari clone terbaca "
                + CloneLogic.rangeText(scanNumbers)
                + (scanBasic ? " plus basic" : "")
                + ", anata. Nomor kosong hanya kucatat dan tidak kuisi "
                + "diam-diam. "
                + (hasSuggestion
                        ? (suggestion[1] <= end
                                ? "Saranku " + suggestion[0] + "–"
                                        + suggestion[1]
                                        + ", tetap berhenti tepat di Sampai "
                                        + end + " pilihanmu."
                                : "Saranku satu clone berikutnya "
                                        + suggestion[0] + "–" + suggestion[1]
                                        + " sebagai rentang baru yang jelas, "
                                        + "karena Sampai awal sudah terlewati.")
                        : "Belum ada saran otomatis yang aman.")
                + " Aku tidak membuat apa pun sebelum kamu memutuskan.";
        enterWaiting(WAIT_MANUAL, message,
                hasSuggestion ? suggestion[0] + "-" + suggestion[1] : "",
                hasSuggestion ? suggestion[0] : 0,
                hasSuggestion ? suggestion[1] : 0);
    }

    private void finishJob(String message) {
        bumpGeneration();
        resumeKlonHoldPending = false;
        int finishedJob = job;
        boolean scanOnly = finishedJob == 1 && j1VerifyOnly;
        String scanOrigin = scanOnly ? store.scanOrigin() : "";
        String returnScreen = scanOnly && scanOrigin != null && !scanOrigin.isEmpty()
                ? scanOrigin : finishedJob == 2 ? "job2" : "job1";
        running = false;
        paused = false;
        waiting = false;
        clearClipboardIfPending();
        if (finishedJob == 2) {
            for (Integer n : j2Queue) {
                if (CloneLogic.job2TransientStatus(store.job2Status(n))) {
                    store.setJob2Status(n, "");
                }
            }
        }
        store.clearEngineState(finishedJob, null, null);
        if (finishedJob > 0) {
            store.setLastStatus(finishedJob, message);
            store.addHistory(finishedJob, message);
        }
        store.addLog(message);
        job = 0;
        resetPerRunState();
        // Cek-saja dan pekerjaan selesai langsung kembali ke halaman asal;
        // info OK tidak menahan user di Clone App. Bila membuka aplikasi
        // gagal, bar DONE menjadi jalan kembali manual lewat Oke.
        if (finishedJob == 2) {
            // Satu clone selesai di halaman sesudah masuk; clone terakhir
            // dari banyak nomor juga tidak ditarik pulang. Panel DONE
            // memberi jalan kembali manual ke Pekerjaan 2.
            j2RunPassword = "";
            j2RunEmails.clear();
            PanelService.showDone(this, message, returnScreen);
        } else {
            boolean returned = EngineControl.openMain(this, returnScreen);
            if (!returned) {
                PanelService.showDone(this, message, returnScreen);
            } else if (!scanOnly) {
                PanelService.showDone(this, message, returnScreen);
            }
        }
        PanelService.refresh(this);
    }

    private void onTickException(Exception e) {
        tickErrors++;
        safeLog("Error mesin saat " + humanStage(stage) + " ("
                + e.getClass().getSimpleName() + "), anata. "
                + "Aku tidak lanjut membabi buta.");
        if (running && tickErrors >= 3 && !waiting) {
            enterWaiting(WAIT_RETRY,
                    "Mesinku kena error berulang saat " + humanStage(stage) + ", anata. "
                            + "Periksa layarnya ya; Lanjut berarti kucoba lagi, "
                            + "Berhenti berarti berhenti aman.",
                    "", 0, 0);
        } else {
            waitUntil = System.currentTimeMillis() + scaled(2000L);
        }
    }

    // ------------------------------------------------------------------ tick

    private void tick(int gen) {
        if (running && waiting && !paused && job == 2
                && gen == generation && store != null
                && CloneLogic.canPersistEngineRun(capturedRunId,
                        store.engineRunId(), store.stoppedRunId(),
                        capturedStopEpoch, store.stopEpoch())) {
            // Home/captcha dapat berubah di belakang waiting lama.
            // Nilai ulang labelnya saja; tetap tidak bertindak sebelum
            // pilihan eksplisit anata.
            reevaluateJob2WaitingLabel();
            return;
        }
        if (!running || paused || waiting || gen != generation
                || store == null
                || !CloneLogic.canDispatchEngineAction(running, paused,
                        waiting, capturedRunId, store.engineRunId(),
                        store.stoppedRunId(), capturedStopEpoch,
                        store.stopEpoch())) return;
        if (System.currentTimeMillis() < waitUntil) return;
        if (PanelService.isTouchingPanel()) {
            // Jari user di panel menang atas tick: tidak ada aksi/gesture
            // yang balapan dengan Pause/Berhenti yang sedang ditekan.
            stageDeadline += tickMs();
            stageDeadlineCap += tickMs();
            return;
        }
        Snapshot snap = snapshot();
        // Jendela aktif eksternal membuktikan flag aplikasi-sendiri
        // basi; tanpa ini halaman Tema Clone App dapat ditahan diam
        // dan panel Pause/Berhenti ikut hilang.
        if (!snap.activePackage.isEmpty()) {
            PanelService.setExternalForegroundProven();
        }
        // User kembali ke Tsuma untuk Pause/Berhenti: mesin tidak boleh
        // melawan dengan membuka Clone App lagi sebelum tap mendarat.
        // Tenggang 3 detik sesudah tahap mulai memberi launch awal waktu.
        if (PanelService.isOwnAppForeground()
                && System.currentTimeMillis() - stageStartedAt > 3000L) {
            long now = System.currentTimeMillis();
            if (!heldForOwnApp) {
                heldForOwnApp = true;
                heldForOwnAppSince = now;
                status("Aku tahan dulu di sini, anata. Ketuk Lanjut untuk "
                        + "kembali bekerja, atau Berhenti.");
                store.addLog("Mesin ditahan selama anata di aplikasi Tsuma; "
                        + "tidak membuka Clone App melawan kendali.");
            }
            if (CloneLogic.ownAppHoldExpired(heldForOwnAppSince, now)) {
                heldForOwnApp = false;
                heldForOwnAppSince = 0L;
                enterWaiting(WAIT_GENERIC,
                        "Aku masih kutahan karena aplikasi Tsuma di depan, "
                                + "anata. Ketuk Lanjut untuk kembali bekerja "
                                + "dari halaman saat ini, atau Berhenti.",
                        "", 0, 0);
                return;
            }
            stageDeadline += tickMs();
            stageDeadlineCap += tickMs();
            return;
        }
        heldForOwnApp = false;
        heldForOwnAppSince = 0L;
        if (gen != generation || paused || waiting || !actionAllowed(gen)) return;
        CloneLogic.Page page = classify(snap);
        if (page != lastPage || !snap.rootPackage.equals(lastPagePackage)) {
            lastPage = page;
            lastPagePackage = snap.rootPackage;
            long nowMs = System.currentTimeMillis();
            boolean importantCreationPage = job == 1 && !j1VerifyOnly
                    && (page == CloneLogic.Page.PICK_APP
                            || page == CloneLogic.Page.RENAME_CLONE
                            || page == CloneLogic.Page.CLONE_MAIN);
            if (importantCreationPage || nowMs - lastPageLogAt >= 5000L) {
                lastPageLogAt = nowMs;
                store.addLog("Halaman terbaca: " + CloneLogic.pageLabel(page)
                        + " saat " + humanStage(stage) + ".");
            }
        }
        if (handleKnownDialogs(snap, gen)) return;
        // ADD/CHOOSE/RENAME/CONFIRM/VERIFY memang mengharapkan halaman
        // lanjutan. UNKNOWN sesaat di sana bukan bukti tab salah dan
        // tidak boleh dipulihkan dengan Back yang membuang progres.
        boolean expectingGrid = job == 1
                ? (S1_OPEN.equals(stage) || S1_SCAN.equals(stage)
                        || S1_DECIDE.equals(stage))
                : (S2_OPEN.equals(stage) || S2_FIND.equals(stage));
        boolean contextualWrong = CloneLogic.wrongCloneTabDecision(
                isCloneHostPackage(snap, snap.rootPackage)
                        && !snap.hostAmbiguous,
                page == CloneLogic.Page.PICK_APP,
                page == CloneLogic.Page.RENAME_CLONE,
                page == CloneLogic.Page.CLONE_MAIN,
                page == CloneLogic.Page.CLONE_WRONG_TAB,
                expectingGrid,
                System.currentTimeMillis() - stageStartedAt
                        > Math.max(3000L, CloneLogic.stageDeadlineMs(timingSpeed(), 3000L)));
        if (contextualWrong && (job == 1 || S2_OPEN.equals(stage)
                || S2_FIND.equals(stage)
                || (page == CloneLogic.Page.CLONE_WRONG_TAB
                        && !j2EmailSubmitted && !j2PasswordSubmitted))) {
            recoverFromWrongCloneTab(snap, gen,
                    page == CloneLogic.Page.CLONE_WRONG_TAB);
            return;
        }
        if (page == CloneLogic.Page.CLONE_MAIN) {
            // Grid terbukti (termasuk grid tergulir): metode recovery
            // berikutnya boleh mulai lagi. Budget attempt tetap dijaga
            // sampai Pilih/Edit/user agar loop FAB→tab salah tidak bebas.
            wrongTabRecoveryMask = 0;
        }
        if (page == CloneLogic.Page.PICK_APP
                || page == CloneLogic.Page.RENAME_CLONE) {
            // Progres terverifikasi: budget tab salah boleh mulai lagi.
            wrongTabAttempts = 0;
            wrongTabRecoveryMask = 0;
            blacklistedAddBounds.clear();
        }
        if (job == 1) {
            tickJob1(snap, gen);
        } else if (job == 2) {
            tickJob2(snap, gen);
        }
    }

    private boolean timedOut() {
        return System.currentTimeMillis() > stageDeadline;
    }

    private String visibleButtonLabels(Snapshot snap) {
        TreeSet<String> labels = new TreeSet<>();
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()) continue;
            String label = n.label().trim();
            if ((n.clickable || label.length() <= 28) && !label.isEmpty()
                    && label.length() <= 40 && !label.contains("@")) {
                labels.add(label);
            }
            if (labels.size() >= 12) break;
        }
        return String.join(", ", labels);
    }

    /** Diagnosis halaman tak dikenal Job 1; label Job 2 tidak dicatat. */
    private void logUnknownJob1Page(Snapshot snap, String what) {
        if (job != 1 || j1VerifyOnly) return;
        long now = System.currentTimeMillis();
        if (now - unknownPageLogAt < 5000L) return;
        unknownPageLogAt = now;
        Node field = cloneNameField(snap);
        store.addLog("Halaman belum kukenali saat " + what
                + "; root=" + snap.rootPackage
                + ", tahap=" + stage
                + ", fase=" + j1IntentPhase
                + ", keyboard=" + (snap.keyboardVisible
                        ? "tampil y" + snap.keyboardTop : "tidak tampil")
                + ", judulEdit=" + (snap.findExact("Ubah nama/ikon") != null)
                + ", field=" + (field == null ? "tidak ada" : field.rawText)
                + ", Klon=" + (cloneButtonNode(snap) != null)
                + ", ikon=" + renameIconPair(snap)
                + ", terpotong=" + snap.truncated
                + "; teks/deskripsi terlihat: " + visibleButtonLabels(snap)
                + ".");
    }

    private void onStageTimeout(Snapshot snap, String what) {
        if (job == 1 && j1VerifyOnly) {
            if ("job2".equals(store.scanOrigin())) store.invalidateJob2Gate();
            if (scanHostStrongProven()) {
                store.mergeObservedCloneNumbers(
                        scanSource() + " (bukti parsial)",
                        scanBasic, scanNumbers);
            }
            store.addLog("Periksa clone gagal saat " + what
                    + "; tombol/teks terlihat: " + visibleButtonLabels(snap)
                    + ". Kembali ke " + scanOriginLabel() + ".");
            finishJob("Periksa clone belum selesai, anata: " + what
                    + ". Aku kembali ke halaman asal; periksa layarnya lalu coba lagi ya.");
            return;
        }
        if (job == 1) {
            store.addLog("Tahap Pekerjaan 1 belum selesai saat " + what
                    + "; teks/deskripsi terlihat: "
                    + visibleButtonLabels(snap) + ".");
        }
        if (hasForeignDialog(snap)) {
            enterWaiting(WAIT_GENERIC,
                    "Ada dialog yang tidak kukenali saat " + what + ", anata. "
                            + "Lihat layarnya ya; kalau sudah aman, ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        if (job == 1 && !j1VerifyOnly
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_TARGET
                && j1IntentPhase
                        < CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && (S1_ADD.equals(stage) || S1_CHOOSE.equals(stage)
                        || S1_RENAME.equals(stage)
                        || S1_CONFIRM.equals(stage))) {
            // Timeout tahap pembuatan tidak boleh pindai ulang generik
            // yang menutupi Pilih/Edit. Waiting Lanjut/Periksa ulang
            // memulihkan dari halaman saat ini menurut fase.
            enterWaiting(WAIT_GENERIC,
                    "Tahap membuat VMOSCloud" + j1ExpectedNext
                            + " belum selesai saat " + what + ", anata. "
                            + "Halaman terbaca "
                            + CloneLogic.pageLabel(classify(snap))
                            + "; teks terlihat: "
                            + visibleButtonLabels(snap)
                            + ". Aku belum menekan Klon; periksa layarnya "
                            + "ya, lalu ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        recover(what);
    }

    /**
     * Pemulihan dibatasi progres: recoveries hanya direset oleh progres
     * terverifikasi atau keputusan user, bukan oleh pergantian tahap.
     */
    private void recover(String what) {
        if (job == 1) {
            if (scanHostStrongProven()) {
                store.mergeObservedCloneNumbers(
                        scanSource() + " (bukti parsial)",
                        scanBasic, scanNumbers);
            }
        } else if (job == 2) {
            if (cloneHostLatchedStrong) {
                store.mergeObservedCloneNumbers(
                        "Pekerjaan 2 (bukti parsial)",
                        j2SeenBasic, j2SeenNumbers);
            }
        }
        recoveries++;
        if (recoveries > MAX_RECOVERIES) {
            if (job == 2) {
                store.setJob2Status(j2Current, "Gagal");
                enterWaiting(WAIT_SKIP,
                        "VMOSCloud" + j2Current + " gagal sesudah "
                                + MAX_RECOVERIES + " kali pemulihan saat " + what
                                + ", anata. Lanjut berarti lewati nomor ini.",
                        "", 0, 0);
            } else if (!j1VerifyOnly
                    && j1IntentPhase
                            >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                enterWaiting(WAIT_VERIFY_CLONE,
                        "Hasil Klon VMOSCloud" + j1ExpectedNext
                                + " belum pasti sesudah " + MAX_RECOVERIES
                                + " kali pemulihan saat " + what
                                + ", anata. Aku tidak mengakhiri atau "
                                + "membuat clone lain; Periksa ulang "
                                + "berarti pindai grid secara lengkap.",
                        "", 0, 0);
            } else {
                finishJob("Pekerjaan 1 berhenti jujur, anata: gagal saat " + what
                        + " sesudah " + MAX_RECOVERIES
                        + " kali pemulihan. Periksa Clone App lalu coba lagi ya.");
            }
            return;
        }
        long[] backoff = {2000L, 4000L, 8000L, 16000L, 30000L};
        long wait = backoff[Math.min(recoveries - 1, backoff.length - 1)];
        logStatus((job == 1 && j1VerifyOnly
                ? "Periksa clone belum selesai: " : "Pemulihan ke-" + recoveries + " saat ")
                + what + ", anata. Aku coba lagi sebentar lagi.");
        // waitMs memakai max: backoff panjang tidak ditimpa jeda buka app.
        waitMs(wait);
        swipeFailures = 0;
        if (job == 1) {
            addAttempts = 0;
            chooseAttempts = 0;
            // Clone yang mungkin sudah terkonfirmasi hanya dibuktikan
            // lewat pindai; pemulihan tidak pernah membuat clone lain
            // sebelum nasib clone pending jelas.
            beginScan();
            setStage(S1_OPEN, 30000);
            launchCloneApp();
        } else if (job == 2 && j2PasswordSubmitted) {
            verifyStartedAt = System.currentTimeMillis();
            verifyGoneTicks = 0;
            setStage(S2_VERIFY_LOGIN, 30000);
        } else if (job == 2 && j2EmailSubmitted) {
            setStage(S2_WAIT_PASS, 45000);
        } else if (job == 2) {
            beginJob2Number(true);
            launchCloneApp();
        }
        saveEngineState();
        saveContext();
    }

    private void markProgress() {
        recoveries = 0;
    }

    private boolean hasForeignDialog(Snapshot snap) {
        CloneLogic.Page page = classify(snap);
        if (page == CloneLogic.Page.CLONE_MAIN
                || page == CloneLogic.Page.CLONE_WRONG_TAB
                || page == CloneLogic.Page.PICK_APP
                || page == CloneLogic.Page.RENAME_CLONE
                || page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD
                || page == CloneLogic.Page.VMOS_HOME
                || getPackageName().equals(snap.rootPackage)) {
            return false;
        }
        return snap.findExact("Batal") != null
                || snap.findExact("Izinkan") != null
                || snap.findExact("Setuju") != null
                || snap.findExact("Beri Ulasan", "Rate now") != null
                || snap.findExact("Tolak") != null;
    }

    // --------------------------------------------------------- dialog dikenal

    private Node findExactInPackage(Snapshot snap, String pkg,
                                    String... candidates) {
        for (String c : candidates) {
            for (Node n : snap.nodes) {
                if (snap.isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()
                        || pkg == null || !pkg.equals(n.pkg)) continue;
                if (n.text.equalsIgnoreCase(c) || n.desc.equalsIgnoreCase(c)) {
                    return n;
                }
            }
        }
        return null;
    }

    private boolean containsInPackage(Snapshot snap, String pkg, String needle) {
        String q = needle.toLowerCase(Locale.ROOT);
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()
                    || pkg == null || !pkg.equals(n.pkg)) continue;
            if (n.text.toLowerCase(Locale.ROOT).contains(q)
                    || n.desc.toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    /**
     * Dialog dikenali dari maknanya dalam package jendelanya sendiri.
     * Sesudah sel exact diketuk, izin notifikasi selalu Nanti saja dan
     * kebijakan VMOS selalu Setuju, sekali/dua kali dan root apa pun yang
     * terbukti konteks clone itu. Di luar konteks exact, teks sama di
     * aplikasi lain tidak diketuk.
     */
    private boolean handleKnownDialogs(Snapshot snap, int gen) {
        java.util.LinkedHashSet<String> packages = new java.util.LinkedHashSet<>();
        if (snap.rootPackage != null && !snap.rootPackage.isEmpty()) {
            packages.add(snap.rootPackage);
        }
        for (Node n : snap.nodes) {
            if (n.pkg != null && !n.pkg.isEmpty() && !snap.isKeyboardNode(n)) {
                packages.add(n.pkg);
            }
        }
        CloneLogic.DialogKind kind = CloneLogic.DialogKind.NONE;
        String dialogPackage = "";
        // Konteks exact hanya dari ketukan sel exact; tahap persisten
        // saja tidak membuktikan clone yang tampil adalah nomor ini,
        // jadi dialog pun tidak disentuh sebelum bukti exact.
        boolean exactContext = job == 2 && (j2TapPending
                || j2TappedExactClone);
        for (String pkg : packages) {
            boolean inClone = isCloneHostPackage(snap, pkg);
            boolean trustedSystemWindow = pkg.contains("permissioncontroller");
            boolean guest = !inClone
                    && !isKnownOrBoundCloneHost(snap, pkg)
                    && !getPackageName().equals(pkg)
                    && !isSystemPackage(pkg);
            boolean boundGuest = guest && (j2VmPackage.isEmpty()
                    || j2VmPackage.equals(pkg));
            // Dialog sistem di clone virtualisasi dapat ber-root Clone
            // App, guest, android, atau permissioncontroller. Package
            // asing lain tetap ditolak; makna + nomor exact yang menang.
            boolean notificationPackageAcceptable = inClone || boundGuest
                    || trustedSystemWindow || "android".equals(pkg);
            // Makna dialog dinilai per jendela: teks grid di belakang
            // dialog (package sama, jendela lain) tidak boleh ikut
            // menentukan nomor clone yang disebut dialog.
            int dialogWindow = -1;
            for (Node n : snap.nodes) {
                if (!pkg.equals(n.pkg) || !n.visible) continue;
                String l = n.label().trim();
                if (l.equalsIgnoreCase("Nanti saja")
                        || l.equalsIgnoreCase("Later")
                        || l.equalsIgnoreCase("Izinkan")
                        || l.equalsIgnoreCase("Allow")) {
                    dialogWindow = n.windowIndex;
                    break;
                }
            }
            StringBuilder joined = new StringBuilder();
            for (Node n : snap.nodes) {
                if (!pkg.equals(n.pkg) || !n.visible || n.bounds.isEmpty()
                        || snap.isKeyboardNode(n)) continue;
                if (dialogWindow >= 0 && n.windowIndex != dialogWindow) {
                    continue;
                }
                if (!n.text.isEmpty()) joined.append(n.text).append('\n');
                if (!n.desc.isEmpty()) joined.append(n.desc).append('\n');
            }
            int notificationDecision = notificationPackageAcceptable
                    ? CloneLogic.notificationPermissionDecision(
                            joined.toString(),
                            findExactInPackage(snap, pkg,
                                    "Izinkan", "Allow") != null,
                            findExactInPackage(snap, pkg,
                                    "Nanti saja", "Later", "Jangan izinkan",
                                    "Deny", "Tolak") != null,
                            exactContext, trustedSystemWindow,
                            job == 2 ? j2Current : 0)
                    : CloneLogic.NOTIFICATION_PERMISSION_NONE;
            if (notificationDecision
                    == CloneLogic.NOTIFICATION_PERMISSION_WRONG_CLONE) {
                Integer mentioned = CloneLogic.cloneNumberMentioned(
                        joined.toString());
                enterWaiting(WAIT_GENERIC,
                        "Dialog izin menyebut VMOSCloud" + mentioned
                                + ", bukan VMOSCloud" + j2Current
                                + ", anata. Aku tidak mengetuknya; periksa "
                                + "layarnya ya, lalu ketuk Periksa ulang.",
                        "", 0, 0);
                return true;
            }
            boolean inAppNotification = boundGuest
                    && containsInPackage(snap, pkg, "Izin Notifikasi");
            boolean systemNotification = notificationDecision
                    == CloneLogic.NOTIFICATION_PERMISSION_HANDLE
                    && !inAppNotification;
            boolean rating = inClone
                    && (containsInPackage(snap, pkg, "menyukai Clone App")
                            || containsInPackage(snap, pkg, "Beri Ulasan")
                            || containsInPackage(snap, pkg, "beri nilai")
                            || containsInPackage(snap, pkg, "nilai aplikasi"))
                    && findExactInPackage(snap, pkg, "Nanti saja", "Later") != null;
            boolean cloneNotification = inClone && !exactContext
                    && (containsInPackage(snap, pkg, "Izin Notifikasi")
                            || containsInPackage(snap, pkg, "notifikasi"))
                    && findExactInPackage(snap, pkg, "Nanti saja", "Later") != null;
            boolean vmosNotification = notificationDecision
                    == CloneLogic.NOTIFICATION_PERMISSION_HANDLE
                    && inAppNotification;
            boolean policyText = containsInPackage(snap, pkg, "Kebijakan Layanan")
                    && containsInPackage(snap, pkg, "Kebijakan Privasi");
            boolean vmosPolicyContext = exactContext
                    && (boundGuest || inClone)
                    && findExactInPackage(snap, pkg, "Setuju") != null;
            CloneLogic.DialogKind candidate = CloneLogic.classifyDialog(
                    systemNotification, inClone, cloneNotification,
                    vmosNotification, rating, vmosPolicyContext, policyText,
                    findExactInPackage(snap, pkg, "Batal", "Cancel") != null);
            if (candidate != CloneLogic.DialogKind.NONE) {
                // Dialog VMOS/sistem sesudah ketukan exact menang atas
                // dialog Clone App lama yang mungkin masih terdaftar.
                if (kind == CloneLogic.DialogKind.NONE
                        || candidate == CloneLogic.DialogKind.SYSTEM_NOTIFICATION
                        || candidate == CloneLogic.DialogKind.VMOS_NOTIFICATION
                        || candidate == CloneLogic.DialogKind.VMOS_POLICY) {
                    kind = candidate;
                    dialogPackage = pkg;
                    if (candidate == CloneLogic.DialogKind.SYSTEM_NOTIFICATION
                            || candidate == CloneLogic.DialogKind.VMOS_NOTIFICATION
                            || candidate == CloneLogic.DialogKind.VMOS_POLICY) {
                        break;
                    }
                }
            }
        }
        if (kind == CloneLogic.DialogKind.NONE) {
            if (++dialogNoneTicks >= 2) {
                dialogAttempts = 0;
                dialogLastTapAt = 0L;
                dialogSignature = "";
                dialogNoneTicks = 0;
            }
            return false;
        }
        dialogNoneTicks = 0;

        Node target = null;
        String log;
        switch (kind) {
            case SYSTEM_NOTIFICATION: {
                Integer mentioned = null;
                int mentionedWindow = -1;
                for (Node n : snap.nodes) {
                    if (!dialogPackage.equals(n.pkg)) continue;
                    String l = n.label().trim();
                    if (l.equalsIgnoreCase("Nanti saja")
                            || l.equalsIgnoreCase("Later")
                            || l.equalsIgnoreCase("Izinkan")
                            || l.equalsIgnoreCase("Allow")) {
                        mentionedWindow = n.windowIndex;
                        break;
                    }
                }
                for (Node n : snap.nodes) {
                    if (!dialogPackage.equals(n.pkg)) continue;
                    if (mentionedWindow >= 0
                            && n.windowIndex != mentionedWindow) continue;
                    mentioned = CloneLogic.cloneNumberMentioned(n.label());
                    if (mentioned != null) break;
                }
                if (job == 2 && mentioned != null
                        && mentioned.intValue() != j2Current) {
                    enterWaiting(WAIT_GENERIC,
                            "Dialog izin menyebut VMOSCloud" + mentioned
                                    + ", bukan VMOSCloud" + j2Current
                                    + ", anata. Aku tidak mengetuknya; periksa "
                                    + "layarnya ya, lalu ketuk Periksa ulang.",
                            "", 0, 0);
                    return true;
                }
                if (job == 2 && mentioned != null && exactContext) {
                    j2TappedExactClone = true;
                    j2TapPending = false;
                    saveContext();
                }
                Node later = findExactInPackage(snap, dialogPackage,
                        "Nanti saja", "Later");
                if (later == null) {
                    later = findExactInPackage(snap, dialogPackage,
                            "Jangan izinkan", "Deny", "Tolak");
                }
                if (later != null) target = snap.clickableAncestor(later);
                log = "Dialog izin notifikasi sistem: kuketuk Nanti saja.";
                break;
            }
            case VMOS_NOTIFICATION: {
                Node later = findExactInPackage(snap, dialogPackage,
                        "Nanti saja", "Later");
                if (later != null) target = snap.clickableAncestor(later);
                log = "Dialog Izin Notifikasi VMOSCloud" + j2Current
                        + ": kuketuk Nanti saja.";
                break;
            }
            case CLONE_RATING: {
                Node later = findExactInPackage(snap, dialogPackage,
                        "Nanti saja", "Later");
                if (later != null) target = snap.clickableAncestor(later);
                log = "Dialog ulasan Clone App: kuketuk Nanti saja, lalu lanjut.";
                break;
            }
            case CLONE_NOTIFICATION: {
                Node later = findExactInPackage(snap, dialogPackage,
                        "Nanti saja", "Later");
                if (later != null) target = snap.clickableAncestor(later);
                log = "Dialog izin notifikasi Clone App: kuketuk Nanti saja.";
                break;
            }
            case VMOS_POLICY: {
                Node agree = findExactInPackage(snap, dialogPackage, "Setuju");
                if (agree != null) target = snap.clickableAncestor(agree);
                log = "Dialog Kebijakan Layanan dan Kebijakan Privasi "
                        + "VMOSCloud" + j2Current + ": kuketuk Setuju.";
                break;
            }
            case CLONE_POLICY_CANCEL: {
                Node cancel = findExactInPackage(snap, dialogPackage,
                        "Batal", "Cancel");
                if (cancel != null) target = snap.clickableAncestor(cancel);
                log = "Dialog kebijakan di Clone App saat periksa: kuketuk Batal agar kembali ke grid.";
                break;
            }
            default:
                return false;
        }
        String signature = kind.name() + "|" + dialogPackage + "|"
                + (target == null ? "none" : target.label());
        if (!signature.equals(dialogSignature)) {
            dialogSignature = signature;
            dialogAttempts = 0;
            dialogLastTapAt = 0L;
        }
        long now = System.currentTimeMillis();
        if (dialogLastTapAt > 0 && now - dialogLastTapAt < 2000L) {
            waitMs(700);
            return true;
        }
        int maxAttempts = 4;
        if (target == null || !target.visible || !target.enabled) {
            dialogAttempts++;
            dialogLastTapAt = now;
            if (dialogAttempts >= maxAttempts) {
                enterWaiting(WAIT_GENERIC,
                        "Dialog kukenali saat " + humanStage(stage)
                                + ", tapi tombol amannya tidak kutemukan, anata. "
                                + "Periksa layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            } else {
                waitMs(900);
            }
            return true;
        }
        if (dialogAttempts >= maxAttempts) {
            enterWaiting(WAIT_GENERIC,
                    "Dialog yang sama muncul berulang saat " + humanStage(stage)
                            + ", anata. Aku berhenti mengetuknya; periksa layarnya ya, "
                            + "lalu ketuk Lanjut.",
                    "", 0, 0);
            return true;
        }
        if (tapDialogNode(target, gen)) {
            dialogAttempts++;
            dialogLastTapAt = now;
            if (job == 2 && exactContext
                    && (kind == CloneLogic.DialogKind.VMOS_NOTIFICATION
                            || kind == CloneLogic.DialogKind.VMOS_POLICY)) {
                j2TappedExactClone = true;
                j2TapPending = false;
                if (!isKnownOrBoundCloneHost(snap, dialogPackage)
                        && !getPackageName().equals(dialogPackage)
                        && !isSystemPackage(dialogPackage)
                        && j2VmPackage.isEmpty()) {
                    j2VmPackage = dialogPackage;
                }
                saveContext();
            }
            store.addLog(log);
            waitMs(900);
            extendDeadline(8000);
            return true;
        }
        // Dispatch ditolak bukan dialog tak dikenal: hitung percobaan,
        // tunggu, lalu baca ulang label/bounds terbaru pada tick berikut.
        // Dialog yang berubah (sistem -> in-app -> kebijakan) mengganti
        // signature dan mereset counter; dialog sama yang menetap
        // berakhir waiting sesudah batas percobaan.
        dialogAttempts++;
        dialogLastTapAt = now;
        if (dialogAttempts >= maxAttempts) {
            enterWaiting(WAIT_GENERIC,
                    "Dialog kukenali saat " + humanStage(stage)
                            + ", tapi ketukan tombol amannya ditolak sistem, "
                            + "anata. Periksa layarnya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
        } else {
            waitMs(900);
            extendDeadline(8000);
        }
        return true;
    }

    /** Dialog ditindak lewat ACTION_CLICK dulu agar panel tidak menutupi tombol. */
    private boolean tapDialogNode(Node node, int gen) {
        if (!actionAllowed(gen) || node == null) return false;
        try {
            if (node.live != null && node.live.isClickable() && node.live.isEnabled()
                    && node.live.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        } catch (Exception ignored) { }
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (node.bounds.width() > screenW * 0.7f
                && node.bounds.height() > screenH * 0.35f) {
            return false;
        }
        return tapNode(node, gen);
    }

    // -------------------------------------------------------------- persepsi

    static final class Node {
        String text = "";
        String rawText = "";
        String desc = "";
        String hint = "";
        String resId = "";
        String pkg = "";
        Rect bounds = new Rect();
        boolean clickable;
        boolean scrollable;
        boolean editable;
        boolean password;
        boolean visible = true;
        boolean enabled = true;
        boolean selected = false;
        boolean checkable = false;
        boolean checked = false;
        boolean focused = false;
        String className = "";
        int collectionRow = -1;
        int collectionColumn = -1;
        int collectionRowCount = 0;
        int collectionColumnCount = 0;
        int parent = -1;
        int windowIndex = 0;
        AccessibilityNodeInfo live; // hanya hidup dalam satu tick

        String label() {
            return !text.isEmpty() ? text : desc;
        }
    }

    static final class Snapshot {
        final List<Node> nodes = new ArrayList<>();
        String rootPackage = "";
        String activePackage = "";
        String focusedPackage = "";
        /** Judul jendela aktif; dapat memuat nama activity guest. */
        String activeWindowTitle = "";
        /** Judul jendela fokus, terpisah agar host aktif tidak menimpanya. */
        String focusedWindowTitle = "";
        /** Metadata jendela terindeks sama dengan Node.windowIndex. */
        final List<String> windowPackages = new ArrayList<>();
        final List<String> windowTitles = new ArrayList<>();
        final List<Boolean> windowActive = new ArrayList<>();
        final List<Boolean> windowFocused = new ArrayList<>();
        final List<Integer> windowLayers = new ArrayList<>();
        /** Host Clone App terpilih snapshot ini; kosong bila belum terbukti. */
        String hostPackage = "";
        int hostProof = CloneLogic.CLONE_HOST_NONE;
        boolean hostAmbiguous = false;
        String hostConflictPackage = "";
        boolean hostWindowActive = false;
        boolean hostWindowFocused = false;
        int hostWindowLayer = 0;
        Rect hostWindowBounds = new Rect();
        boolean keyboardVisible = false;
        int keyboardTop = Integer.MAX_VALUE;
        boolean truncated = false;
        int windowCount = 0;
        int candidateWindowCount = 0;
        int screenW = 1080;
        int screenH = 1920;
        float density = 1f;

        boolean isKeyboardNode(Node n) {
            return n.pkg != null && (n.pkg.contains("inputmethod")
                    || n.pkg.contains("keyboard"));
        }

        Node findExact(String... candidates) {
            for (String c : candidates) {
                for (Node n : nodes) {
                    if (isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()) continue;
                    if (n.text.equalsIgnoreCase(c) || n.desc.equalsIgnoreCase(c)) {
                        return n;
                    }
                }
            }
            return null;
        }

        Node findContains(String... candidates) {
            for (String c : candidates) {
                String needle = c.toLowerCase(Locale.ROOT);
                for (Node n : nodes) {
                    if (isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()) continue;
                    if (n.text.toLowerCase(Locale.ROOT).contains(needle)
                            || n.desc.toLowerCase(Locale.ROOT).contains(needle)) {
                        return n;
                    }
                }
            }
            return null;
        }

        boolean containsText(String needle) {
            return findContains(needle) != null;
        }

        Node clickableAncestor(Node n) {
            if (n == null) return null;
            Node cur = n;
            int guard = 0;
            while (cur != null && guard++ < 12) {
                if (cur.clickable && cur.visible && cur.enabled
                        && !cur.bounds.isEmpty()
                        && CloneLogic.clickableAncestorAcceptable(
                                n.bounds.left, n.bounds.top,
                                n.bounds.right, n.bounds.bottom,
                                cur.bounds.left, cur.bounds.top,
                                cur.bounds.right, cur.bounds.bottom,
                                screenW, screenH, density)) return cur;
                cur = cur.parent >= 0 && cur.parent < nodes.size()
                        ? nodes.get(cur.parent) : null;
            }
            // Ancestor selebar layar/kontainer tab tidak mewakili node:
            // ketuk pusat node asal, bukan pusat ancestor (akar nyasar
            // Temukan pada FAB clickable=false).
            return n;
        }
    }

    /** Satu jendela kandidat beserta partisi node-nya sendiri. */
    private static final class WindowCandidate {
        AccessibilityNodeInfo root;
        String pkg = "";
        String title = "";
        boolean active;
        boolean focused;
        int layer;
        Rect bounds = new Rect();
        boolean permissionDialog;
        boolean androidDialog;
        Snapshot partition;
    }

    /** Bukti host teragregasi untuk satu package saja. */
    private static final class HostCandidate {
        String pkg = "";
        int proof = CloneLogic.CLONE_HOST_NONE;
        boolean fullWindow;
        boolean active;
        boolean focused;
        int layer;
        Rect bounds = new Rect();
    }

    private boolean fullWindow(Rect bounds, Snapshot snap) {
        return bounds != null && !bounds.isEmpty()
                && bounds.width() >= snap.screenW * 0.90f
                && bounds.height() >= snap.screenH * 0.75f;
    }

    private int preliminaryWindowScore(WindowCandidate candidate,
                                       Snapshot snap) {
        int score = 0;
        if (candidate.permissionDialog) score += 1000;
        else if (candidate.androidDialog) score += 900;
        if (candidate.pkg.equals(cloneHostPackage)) score += 500;
        if (CloneLogic.knownCloneAppVariant(candidate.pkg)) score += 300;
        if (fullWindow(candidate.bounds, snap)) score += 200;
        if (candidate.active) score += 20;
        if (candidate.focused) score += 10;
        score += Math.min(3, Math.max(0, candidate.layer));
        return score;
    }

    private void sortHostCandidatesForeground(
            List<HostCandidate> candidates) {
        candidates.sort((a, b) -> {
            if (a.fullWindow != b.fullWindow) {
                return a.fullWindow ? -1 : 1;
            }
            if (a.layer != b.layer) {
                return Integer.compare(b.layer, a.layer);
            }
            if (a.active != b.active) return a.active ? -1 : 1;
            if (a.focused != b.focused) return a.focused ? -1 : 1;
            return a.pkg.compareTo(b.pkg);
        });
    }

    /**
     * Kandidat yang jelas di depan: jendela penuh teratas, atau satu
     *-satunya kandidat kuat. Panel Tsuma sudah dikeluarkan, jadi
     * active/focused hanya membedakan dua aplikasi eksternal; panel
     * aktif tidak mengalahkan Clone App penuh yang tidak aktif.
     */
    private HostCandidate clearlyForegroundHost(
            List<HostCandidate> candidates, HostCandidate comparator) {
        if (candidates == null || candidates.isEmpty()) return null;
        sortHostCandidatesForeground(candidates);
        HostCandidate top = candidates.get(0);
        if (comparator != null) {
            if (!top.fullWindow) return null;
            if ((comparator.active || comparator.focused)
                    && !(top.active || top.focused)) return null;
            if (comparator.fullWindow && top.layer <= comparator.layer
                    && !(top.active || top.focused)) return null;
            return top;
        }
        if (candidates.size() == 1) return top;
        HostCandidate second = candidates.get(1);
        if (top.fullWindow && !second.fullWindow) return top;
        if (top.layer > second.layer) return top;
        if ((top.active || top.focused)
                && !(second.active || second.focused)) return top;
        return null;
    }

    /** Nilai bukti host hanya dari node-node package yang sama. */
    private int hostEvidenceForPackage(Snapshot snap, String pkg) {
        boolean cloneTitle = false;
        boolean tools = false;
        boolean basic = false;
        boolean add = false;
        boolean search = false;
        boolean bottomClone = false;
        boolean bottomDiscover = false;
        boolean bottomMine = false;
        boolean wrongSelected = false;
        boolean gameCenter = false;
        boolean pickTitle = false;
        boolean renameTitle = false;
        boolean themeTitle = false;
        boolean themeOption = false;
        boolean settingsTitle = false;
        boolean settingsDerivative = false;
        boolean discoverDerivative = false;
        boolean mineDerivative = false;
        TreeSet<Integer> numbered = new TreeSet<>();
        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg) || !n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)) continue;
            String label = n.label().trim();
            boolean upper = n.bounds.centerY() <= snap.screenH * 0.35f;
            boolean bottom = n.bounds.centerY() >= snap.screenH * 0.82f;
            if (upper && label.equalsIgnoreCase("Clone App")) {
                cloneTitle = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Alat")
                    || label.equalsIgnoreCase("Tools"))) tools = true;
            if (!bottom && CloneLogic.isBasicLabel(label)) basic = true;
            Integer num = CloneLogic.parseCloneNumber(label);
            if (!bottom && num != null && !n.editable) numbered.add(num);
            if (CloneLogic.exactAddCloneScore(label,
                    n.bounds.left, n.bounds.top, n.bounds.right,
                    n.bounds.bottom, snap.screenW, snap.screenH,
                    snap.density) >= 0) add = true;
            if (isCloneSearchNode(snap, n, pkg)) search = true;
            if (bottom && label.equalsIgnoreCase("Clone")) {
                bottomClone = true;
            }
            if (bottom && (label.equalsIgnoreCase("Temukan")
                    || label.equalsIgnoreCase("Discover"))) {
                bottomDiscover = true;
            }
            if (bottom && (label.equalsIgnoreCase("Saya")
                    || label.equalsIgnoreCase("Mine"))) bottomMine = true;
            if (n.selected && bottom
                    && (label.equalsIgnoreCase("Temukan")
                            || label.equalsIgnoreCase("Discover")
                            || label.equalsIgnoreCase("Saya")
                            || label.equalsIgnoreCase("Mine")
                            || label.equalsIgnoreCase("Alat")
                            || label.equalsIgnoreCase("Tools"))) {
                wrongSelected = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center"))) {
                gameCenter = true;
            }
            if (label.equalsIgnoreCase("Pilih APP")
                    || label.equalsIgnoreCase("Select APP")
                    || label.equalsIgnoreCase("Pilih Aplikasi")) {
                pickTitle = true;
            }
            if (label.equalsIgnoreCase("Ubah nama/ikon")
                    || label.equalsIgnoreCase("Edit name/icon")
                    || label.equalsIgnoreCase("Ubah nama")
                    || label.equalsIgnoreCase("Edit nama/ikon")
                    || label.equalsIgnoreCase("Edit nama")) {
                renameTitle = true;
            }
            if (upper && (label.equalsIgnoreCase("Tema saya")
                    || label.equalsIgnoreCase("My theme")
                    || label.equalsIgnoreCase("Tema aplikasi")
                    || label.equalsIgnoreCase("App theme"))) {
                themeTitle = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Default")
                    || label.equalsIgnoreCase("Warna")
                    || label.equalsIgnoreCase("Color")
                    || label.equalsIgnoreCase("Warna tema")
                    || label.equalsIgnoreCase("Theme color"))) {
                themeOption = true;
            }
            if (upper && (label.equalsIgnoreCase("Pengaturan")
                    || label.equalsIgnoreCase("Settings"))) {
                settingsTitle = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Tema saya")
                    || label.equalsIgnoreCase("Bahasa")
                    || label.equalsIgnoreCase("Language")
                    || label.equalsIgnoreCase("Tentang kami")
                    || label.equalsIgnoreCase("About us")
                    || label.equalsIgnoreCase("Bantuan")
                    || label.equalsIgnoreCase("Help")
                    || label.equalsIgnoreCase("Akun saya")
                    || label.equalsIgnoreCase("My account"))) {
                settingsDerivative = true;
            }
            if (upper && (label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center")
                    || label.equalsIgnoreCase("Permainan")
                    || label.equalsIgnoreCase("Games"))) {
                discoverDerivative = true;
            }
            if (upper && (label.equalsIgnoreCase("Akun saya")
                    || label.equalsIgnoreCase("My account")
                    || label.equalsIgnoreCase("Profil saya")
                    || label.equalsIgnoreCase("My profile")
                    || label.equalsIgnoreCase("Pusat saya")
                    || label.equalsIgnoreCase("My center"))) {
                mineDerivative = true;
            }
        }
        CloneGridEvidence grid = cloneGridEvidence(snap, pkg);
        boolean tabContext = cloneTabContext(snap, pkg);
        boolean bottomTabs = bottomClone && bottomDiscover && bottomMine;
        boolean basicPickPair = bestBasicPickScore(snap, pkg) >= 0;
        Node nameField = cloneNameField(snap, pkg);
        boolean defaultNameField = nameField != null
                && CloneLogic.cloneDefaultNameVerified(nameField.rawText);
        boolean cloneButton = cloneButtonNode(snap, pkg) != null;
        boolean iconPair = renameIconPair(snap, pkg);
        boolean wrongPage = CloneLogic.cloneWrongPageEvidence(
                themeTitle, themeOption, settingsTitle,
                settingsDerivative, discoverDerivative, mineDerivative);
        return CloneLogic.cloneHostEvidence(pkg, getPackageName(),
                cloneTitle || grid.cloneTitle, tools,
                basic || grid.basicVisible,
                Math.max(numbered.size(), grid.distinctNumbered),
                add || grid.addLabelVisible || grid.createFab,
                search || grid.searchVisible, tabContext, bottomTabs,
                grid.structuralGrid, grid.structuralTop,
                pickTitle, basicPickPair, renameTitle,
                defaultNameField, cloneButton, iconPair,
                wrongSelected, gameCenter, wrongPage);
    }

    /**
     * Baca semua jendela interaktif dalam dua fase. Fase pertama
     * mengumpulkan tiap root sebagai partisi terpisah dan membuktikan
     * host Clone App dari makna node satu package, mengabaikan panel
     * Tsuma sendiri yang dapat aktif/fokus. Fase kedua mengurutkan
     * dan menggabung root terpilih: dialog izin pertama, guest exact
     * sebelum host pada login, host penuh tidak aktif sebelum panel/
     * aplikasi lain pada tahap grid. Label dua package tidak pernah
     * digabung menjadi satu inventory.
     */
    private Snapshot snapshot() {
        Snapshot snap = new Snapshot();
        snap.screenW = getResources().getDisplayMetrics().widthPixels;
        snap.screenH = getResources().getDisplayMetrics().heightPixels;
        snap.density = getResources().getDisplayMetrics().density;
        loadCloneHostFromStore();
        List<WindowCandidate> candidates = new ArrayList<>();
        boolean cloneExpected = job == 1
                || S2_OPEN.equals(stage) || S2_FIND.equals(stage);
        boolean exactLogin = job2ExactLoginContext();
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                snap.windowCount = windows.size();
                for (AccessibilityWindowInfo window : windows) {
                    if (window == null) continue;
                    if (window.getType()
                            == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        try {
                            Rect kb = new Rect();
                            window.getBoundsInScreen(kb);
                            // Jendela IME dapat tetap terdaftar saat
                            // tersembunyi. Hanya bounds nyata yang
                            // menutupi layar bawah yang berarti keyboard
                            // tampil; Back tidak boleh dikirim untuk
                            // keyboard semu karena dapat membuang Edit.
                            if (!kb.isEmpty()
                                    && kb.height() > 48f * snap.density
                                    && kb.top < snap.screenH
                                            - 24f * snap.density) {
                                snap.keyboardVisible = true;
                                snap.keyboardTop = Math.min(
                                        snap.keyboardTop, kb.top);
                            }
                        } catch (Exception ignored) { }
                        continue;
                    }
                    String windowTitle = "";
                    try {
                        CharSequence title = window.getTitle();
                        windowTitle = title == null ? "" : title.toString();
                    } catch (Exception ignored) { }
                    // Judul fokus ditangkap walau root guest kosong:
                    // diagnostic promo fokus genius MainActivity,
                    // root pengyou. Host aktif tidak boleh menimpa
                    // bukti fokus guest ini.
                    if (window.isFocused() && !windowTitle.isEmpty()
                            && snap.focusedWindowTitle.isEmpty()) {
                        snap.focusedWindowTitle = windowTitle;
                    }
                    AccessibilityNodeInfo root = null;
                    try {
                        root = window.getRoot();
                    } catch (Exception ignored) { }
                    if (root == null) continue;
                    String pkg = packageOf(root);
                    if (!pkg.isEmpty()
                            && !pkg.equals(getPackageName())
                            && !isSystemPackage(pkg)) {
                        if (window.isActive()) {
                            snap.activePackage = pkg;
                            snap.activeWindowTitle = windowTitle;
                        }
                        if (window.isFocused()) {
                            snap.focusedPackage = pkg;
                            if (!windowTitle.isEmpty()) {
                                snap.focusedWindowTitle = windowTitle;
                            }
                        }
                    }
                    boolean permissionDialog =
                            pkg.contains("permissioncontroller");
                    // Dialog izin sistem clone virtualisasi kadang
                    // ber-root "android". Hanya dalam konteks exact
                    // Pekerjaan 2 jendela itu ikut dibaca; classifier
                    // makna tetap yang memutuskan boleh diketuk.
                    boolean androidDialog = "android".equals(pkg)
                            && job == 2 && (j2TapPending
                                    || j2TappedExactClone || exactLogin);
                    if (pkg.equals(getPackageName())
                            || (isSystemPackage(pkg) && !permissionDialog
                                    && !androidDialog)) {
                        continue;
                    }
                    WindowCandidate candidate = new WindowCandidate();
                    candidate.root = root;
                    candidate.pkg = pkg;
                    candidate.title = windowTitle;
                    candidate.active = window.isActive();
                    candidate.focused = window.isFocused();
                    try { candidate.layer = window.getLayer(); }
                    catch (Exception ignored) { }
                    try { window.getBoundsInScreen(candidate.bounds); }
                    catch (Exception ignored) { }
                    candidate.permissionDialog = permissionDialog;
                    candidate.androidDialog = androidDialog;
                    candidates.add(candidate);
                }
            }
        } catch (Exception ignored) { }
        if (candidates.isEmpty()) {
            try {
                AccessibilityNodeInfo active = getRootInActiveWindow();
                if (active != null) {
                    String pkg = packageOf(active);
                    if (!pkg.equals(getPackageName())
                            && (!isSystemPackage(pkg)
                                    || pkg.contains(
                                            "permissioncontroller"))) {
                        WindowCandidate candidate = new WindowCandidate();
                        candidate.root = active;
                        candidate.pkg = pkg;
                        candidate.active = true;
                        candidate.focused = true;
                        candidate.bounds.set(0, 0,
                                snap.screenW, snap.screenH);
                        candidate.permissionDialog =
                                pkg.contains("permissioncontroller");
                        candidates.add(candidate);
                        snap.windowCount = Math.max(snap.windowCount, 1);
                    }
                }
            } catch (Exception ignored) { }
        }
        if (candidates.isEmpty()) {
            snap.hostPackage = cloneHostPackage;
            return snap;
        }

        // Partisi terpisah: bukti host dinilai per package sebelum
        // root digabung, jadi grid varian tidak aktif tidak kalah oleh
        // panel aktif dan label package lain tidak ikut inventory.
        candidates.sort((a, b) -> Integer.compare(
                preliminaryWindowScore(b, snap),
                preliminaryWindowScore(a, snap)));
        int discoveryNodes = 0;
        for (WindowCandidate candidate : candidates) {
            Snapshot partition = new Snapshot();
            partition.screenW = snap.screenW;
            partition.screenH = snap.screenH;
            partition.density = snap.density;
            partition.rootPackage = candidate.pkg;
            if (discoveryNodes < 3600) {
                collect(candidate.root, partition,
                        Math.min(900, 3600 - discoveryNodes));
            } else {
                partition.truncated = true;
            }
            discoveryNodes += partition.nodes.size();
            candidate.partition = partition;
        }

        java.util.LinkedHashMap<String, HostCandidate> hostByPackage =
                new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<String, Snapshot> evidenceByPackage =
                new java.util.LinkedHashMap<>();
        for (WindowCandidate candidate : candidates) {
            if (!CloneLogic.cloneHostCandidateAcceptable(
                    candidate.pkg, getPackageName())) continue;
            HostCandidate host = hostByPackage.get(candidate.pkg);
            if (host == null) {
                host = new HostCandidate();
                host.pkg = candidate.pkg;
                hostByPackage.put(candidate.pkg, host);
                Snapshot evidence = new Snapshot();
                evidence.screenW = snap.screenW;
                evidence.screenH = snap.screenH;
                evidence.density = snap.density;
                evidence.rootPackage = candidate.pkg;
                evidenceByPackage.put(candidate.pkg, evidence);
            }
            host.fullWindow = host.fullWindow
                    || fullWindow(candidate.bounds, snap);
            host.active = host.active || candidate.active;
            host.focused = host.focused || candidate.focused;
            host.layer = Math.max(host.layer, candidate.layer);
            long area = (long) candidate.bounds.width()
                    * candidate.bounds.height();
            long oldArea = (long) host.bounds.width()
                    * host.bounds.height();
            if (area > oldArea) host.bounds.set(candidate.bounds);
            evidenceByPackage.get(candidate.pkg).nodes.addAll(
                    candidate.partition.nodes);
        }
        for (HostCandidate host : hostByPackage.values()) {
            host.proof = hostEvidenceForPackage(
                    evidenceByPackage.get(host.pkg), host.pkg);
        }

        HostCandidate remembered = cloneHostPackage.isEmpty()
                ? null : hostByPackage.get(cloneHostPackage);
        List<HostCandidate> strongOthers = new ArrayList<>();
        List<HostCandidate> provisionalOthers = new ArrayList<>();
        for (HostCandidate host : hostByPackage.values()) {
            if (host.pkg.equals(cloneHostPackage)) continue;
            if (host.proof >= CloneLogic.CLONE_HOST_STRONG) {
                strongOthers.add(host);
            } else if (host.proof
                    == CloneLogic.CLONE_HOST_PROVISIONAL) {
                provisionalOthers.add(host);
            }
        }
        boolean switchAllowed = cloneHostPackage.isEmpty()
                || cloneHostSwitchAllowedNow();
        String chosen = "";
        int chosenProof = CloneLogic.CLONE_HOST_NONE;
        boolean ambiguous = false;
        String conflict = "";
        if (remembered != null) {
            chosen = remembered.pkg;
            chosenProof = remembered.proof;
            HostCandidate foreground = clearlyForegroundHost(
                    strongOthers, remembered);
            if (switchAllowed && foreground != null) {
                chosen = foreground.pkg;
                chosenProof = foreground.proof;
            } else if (!strongOthers.isEmpty()
                    && remembered.proof < CloneLogic.CLONE_HOST_STRONG) {
                ambiguous = true;
                conflict = strongOthers.get(0).pkg;
            } else if (strongOthers.isEmpty()
                    && remembered.proof < CloneLogic.CLONE_HOST_STRONG
                    && switchAllowed) {
                HostCandidate provisional = clearlyForegroundHost(
                        provisionalOthers, remembered);
                if (provisional != null) {
                    chosen = provisional.pkg;
                    chosenProof = provisional.proof;
                }
            }
        } else if (!cloneHostPackage.isEmpty()) {
            chosen = cloneHostPackage;
            chosenProof = CloneLogic.CLONE_HOST_NONE;
            if (!strongOthers.isEmpty()) {
                HostCandidate foreground = clearlyForegroundHost(
                        strongOthers, null);
                if (switchAllowed && foreground != null) {
                    chosen = foreground.pkg;
                    chosenProof = foreground.proof;
                } else {
                    ambiguous = true;
                    conflict = strongOthers.get(0).pkg;
                }
            } else if (!provisionalOthers.isEmpty()) {
                HostCandidate foreground = clearlyForegroundHost(
                        provisionalOthers, null);
                if (switchAllowed && foreground != null) {
                    chosen = foreground.pkg;
                    chosenProof = foreground.proof;
                } else {
                    conflict = provisionalOthers.get(0).pkg;
                }
            }
        } else if (!strongOthers.isEmpty()) {
            HostCandidate foreground = clearlyForegroundHost(
                    strongOthers, null);
            if (foreground != null) {
                chosen = foreground.pkg;
                chosenProof = foreground.proof;
            } else {
                ambiguous = true;
                conflict = strongOthers.get(0).pkg;
            }
        } else if (!provisionalOthers.isEmpty()) {
            HostCandidate foreground = clearlyForegroundHost(
                    provisionalOthers, null);
            if (foreground != null) {
                chosen = foreground.pkg;
                chosenProof = foreground.proof;
            } else {
                ambiguous = true;
                conflict = provisionalOthers.get(0).pkg;
            }
        }

        snap.hostPackage = chosen;
        snap.hostProof = chosenProof;
        snap.hostAmbiguous = ambiguous;
        snap.hostConflictPackage = conflict;
        HostCandidate chosenCandidate = hostByPackage.get(chosen);
        if (chosenCandidate != null) {
            snap.hostWindowActive = chosenCandidate.active;
            snap.hostWindowFocused = chosenCandidate.focused;
            snap.hostWindowLayer = chosenCandidate.layer;
            snap.hostWindowBounds.set(chosenCandidate.bounds);
        }
        if (chosenProof >= CloneLogic.CLONE_HOST_STRONG
                && !ambiguous && !chosen.isEmpty()
                && (cloneHostPackage.isEmpty()
                        || chosen.equals(cloneHostPackage)
                        || switchAllowed)) {
            boolean changed = !chosen.equals(cloneHostPackage);
            cloneHostPackage = chosen;
            cloneHostLatchedStrong = true;
            if (store != null) store.saveCloneHostPackage(chosen);
            if (changed) {
                logCloneHostResolution("host-kuat|" + chosen,
                        "Host Clone App terbukti dari makna halamannya: "
                                + chosen + ". Panelku sendiri kuabaikan; "
                                + "inventory tetap hanya dari package itu.");
            }
        } else if (ambiguous) {
            logCloneHostResolution(
                    "host-ambigu|" + chosen + "|" + conflict,
                    "Dua kandidat Clone App belum bisa kubedakan dengan "
                            + "pasti (terikat=" + chosen
                            + ", konflik=" + conflict
                            + "), anata. Aku tidak menggabung labelnya "
                            + "dan tidak membuat/mengetuk clone dari "
                            + "keadaan ambigu ini.");
        }

        String hostForScore = chosen.isEmpty()
                ? cloneHostPackage : chosen;
        candidates.sort((a, b) -> {
            int scoreA = CloneLogic.snapshotWindowScore(a.pkg,
                    j2VmPackage, hostForScore, a.permissionDialog,
                    a.androidDialog, exactLogin, cloneExpected,
                    a.active, a.focused, a.layer);
            int scoreB = CloneLogic.snapshotWindowScore(b.pkg,
                    j2VmPackage, hostForScore, b.permissionDialog,
                    b.androidDialog, exactLogin, cloneExpected,
                    b.active, b.focused, b.layer);
            if (cloneExpected && a.pkg.equals(hostForScore)
                    && fullWindow(a.bounds, snap)) scoreA += 30;
            if (cloneExpected && b.pkg.equals(hostForScore)
                    && fullWindow(b.bounds, snap)) scoreB += 30;
            // Clone App tidak aktif di belakang aplikasi eksternal
            // aktif adalah stale, bukan grid yang boleh dipindai.
            // Panel sendiri tidak masuk activePackage, jadi keadaan
            // cloud panel aktif + Clone App penuh tidak kena penalti.
            if (cloneExpected && a.pkg.equals(hostForScore)
                    && !a.active && !a.focused
                    && !snap.activePackage.isEmpty()
                    && !snap.activePackage.equals(hostForScore)) {
                scoreA -= 90;
            }
            if (cloneExpected && b.pkg.equals(hostForScore)
                    && !b.active && !b.focused
                    && !snap.activePackage.isEmpty()
                    && !snap.activePackage.equals(hostForScore)) {
                scoreB -= 90;
            }
            return Integer.compare(scoreB, scoreA);
        });

        List<WindowCandidate> included = new ArrayList<>();
        WindowCandidate first = candidates.get(0);
        boolean includeHost = first.permissionDialog
                || first.androidDialog
                || first.pkg.equals(hostForScore)
                || snap.activePackage.isEmpty()
                || snap.activePackage.equals(hostForScore);
        for (WindowCandidate candidate : candidates) {
            if (job == 2 || included.isEmpty()
                    || candidate.pkg.equals(first.pkg)
                    || candidate.permissionDialog
                    || candidate.androidDialog
                    || (includeHost
                            && candidate.pkg.equals(hostForScore))) {
                included.add(candidate);
            }
        }
        snap.candidateWindowCount = included.size();
        snap.rootPackage = included.get(0).pkg;
        for (WindowCandidate candidate : included) {
            snap.windowPackages.add(candidate.pkg);
            snap.windowTitles.add(candidate.title);
            snap.windowActive.add(candidate.active);
            snap.windowFocused.add(candidate.focused);
            snap.windowLayers.add(candidate.layer);
        }
        // Jendela promo exact digabung lebih dulu dalam konteks
        // login exact agar cap node guest/grid besar tidak membuang
        // 11 node promo host; rootPackage tetap kandidat pertama.
        List<Integer> mergeOrder = new ArrayList<>();
        for (int i = 0; i < included.size(); i++) mergeOrder.add(i);
        mergeOrder.sort((a, b) -> {
            int pa = CloneLogic.promoWindowMergePriority(exactLogin,
                    partitionHasPromoIds(included.get(a).partition));
            int pb = CloneLogic.promoWindowMergePriority(exactLogin,
                    partitionHasPromoIds(included.get(b).partition));
            return pa != pb ? Integer.compare(pb, pa)
                    : Integer.compare(a, b);
        });
        for (int mergeIndex : mergeOrder) {
            int i = mergeIndex;
            WindowCandidate candidate = included.get(i);
            if (snap.nodes.size() >= 1600) {
                if (candidate.pkg.equals(snap.rootPackage)
                        || candidate.pkg.equals(hostForScore)) {
                    snap.truncated = true;
                }
                break;
            }
            int perRootCap = i == 0 ? 900 : 350;
            int take = Math.min(perRootCap,
                    Math.min(candidate.partition.nodes.size(),
                            1600 - snap.nodes.size()));
            int offset = snap.nodes.size();
            for (int j = 0; j < take; j++) {
                Node node = candidate.partition.nodes.get(j);
                node.windowIndex = i;
                if (node.parent >= 0) node.parent += offset;
                snap.nodes.add(node);
            }
            if ((candidate.pkg.equals(snap.rootPackage)
                    || candidate.pkg.equals(hostForScore))
                    && (candidate.partition.truncated
                            || take < candidate.partition.nodes.size())) {
                snap.truncated = true;
            }
        }
        return snap;
    }

    private String packageOf(AccessibilityNodeInfo node) {
        try {
            CharSequence pkg = node == null ? null : node.getPackageName();
            return pkg == null ? "" : pkg.toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static final class Frame {
        final AccessibilityNodeInfo info;
        final int parent;
        final int depth;
        Frame(AccessibilityNodeInfo info, int parent, int depth) {
            this.info = info;
            this.parent = parent;
            this.depth = depth;
        }
    }

    /**
     * Breadth-first, dibatasi, dan melewati subtree sistem/keyboard/sendiri.
     * BFS penting di Pilih APP: daftar aplikasi sangat panjang dan DFS lama
     * dapat menghabiskan cap 900 node sebelum judul/PILIH dangkal terbaca,
     * sehingga halaman yang sebenarnya tampil diklasifikasi UNKNOWN.
     */
    private void collect(AccessibilityNodeInfo root, Snapshot snap,
                         int maxTotalNodes) {
        ArrayDeque<Frame> stack = new ArrayDeque<>();
        stack.add(new Frame(root, -1, 0));
        while (!stack.isEmpty() && snap.nodes.size() < maxTotalNodes) {
            Frame frame = stack.poll();
            AccessibilityNodeInfo info = frame.info;
            if (info == null) continue;
            if (frame.depth > 32) { snap.truncated = true; continue; }
            Node n = new Node();
            try {
                n.parent = frame.parent;
                n.live = info;
                n.rawText = info.getText() != null ? info.getText().toString() : "";
                n.text = n.rawText.trim();
                n.desc = info.getContentDescription() != null
                        ? info.getContentDescription().toString().trim() : "";
                if (Build.VERSION.SDK_INT >= 26 && info.getHintText() != null) {
                    n.hint = info.getHintText().toString().trim();
                }
                n.resId = info.getViewIdResourceName() != null
                        ? info.getViewIdResourceName() : "";
                n.pkg = info.getPackageName() != null
                        ? info.getPackageName().toString() : "";
                if (n.pkg.equals(getPackageName())
                        || (isSystemPackage(n.pkg)
                                && !n.pkg.contains("permissioncontroller")
                                && !"android".equals(n.pkg))) {
                    // Node sistem/sendiri tidak masuk snapshot,
                    // tetapi subtree-nya tidak boleh dipangkas:
                    // virtualisasi dapat menaruh node host/guest
                    // (mis. struktur promo) di bawah wrapper sistem.
                    // Anak dinilai package-nya sendiri dan cap BFS
                    // tetap menjaga batas snapshot.
                    int filteredChildren = 0;
                    try {
                        filteredChildren = info.getChildCount();
                    } catch (Exception ignored) { }
                    for (int i = 0; i < filteredChildren; i++) {
                        if (snap.nodes.size() + stack.size()
                                >= maxTotalNodes + 300) {
                            snap.truncated = true;
                            break;
                        }
                        AccessibilityNodeInfo child = null;
                        try {
                            child = info.getChild(i);
                        } catch (Exception ignored) { }
                        if (child != null) {
                            stack.add(new Frame(child, frame.parent,
                                    frame.depth + 1));
                        }
                    }
                    continue;
                }
                info.getBoundsInScreen(n.bounds);
                n.clickable = info.isClickable();
                try { n.scrollable = info.isScrollable(); }
                catch (Exception ignored) { }
                n.editable = info.isEditable();
                n.password = info.isPassword();
                try { n.visible = info.isVisibleToUser(); } catch (Exception ignored) { }
                try { n.enabled = info.isEnabled(); } catch (Exception ignored) { }
                try { n.selected = info.isSelected(); } catch (Exception ignored) { }
                try { n.checkable = info.isCheckable(); } catch (Exception ignored) { }
                try { n.checked = info.isChecked(); } catch (Exception ignored) { }
                try { n.focused = info.isFocused(); } catch (Exception ignored) { }
                try {
                    n.className = info.getClassName() == null ? ""
                            : info.getClassName().toString();
                } catch (Exception ignored) { }
                try {
                    AccessibilityNodeInfo.CollectionItemInfo item =
                            info.getCollectionItemInfo();
                    if (item != null) {
                        n.collectionRow = item.getRowIndex();
                        n.collectionColumn = item.getColumnIndex();
                    }
                } catch (Exception ignored) { }
                try {
                    AccessibilityNodeInfo.CollectionInfo collection =
                            info.getCollectionInfo();
                    if (collection != null) {
                        n.collectionRowCount = collection.getRowCount();
                        n.collectionColumnCount =
                                collection.getColumnCount();
                    }
                } catch (Exception ignored) { }
            } catch (Exception e) {
                continue;
            }
            int myIndex = snap.nodes.size();
            snap.nodes.add(n);
            int children = 0;
            try {
                children = info.getChildCount();
            } catch (Exception ignored) { }
            for (int i = 0; i < children; i++) {
                if (snap.nodes.size() + stack.size() >= maxTotalNodes + 300) {
                    snap.truncated = true;
                    break;
                }
                AccessibilityNodeInfo child = null;
                try {
                    child = info.getChild(i);
                } catch (Exception ignored) { }
                if (child != null) {
                    stack.add(new Frame(child, myIndex, frame.depth + 1));
                }
            }
        }
        if (!stack.isEmpty()) snap.truncated = true;
    }

    // ----------------------------------------------------------------- aksi

    private boolean actionAllowed(int gen) {
        return gen == generation && instance == this && store != null
                && CloneLogic.canDispatchEngineAction(running, paused,
                        waiting, capturedRunId, store.engineRunId(),
                        store.stoppedRunId(), capturedStopEpoch,
                        store.stopEpoch());
    }

    private AccessibilityService.GestureResultCallback gestureCallback() {
        return gestureCallback(0L, false);
    }

    private AccessibilityService.GestureResultCallback gestureCallback(
            final long gestureSeq) {
        return gestureCallback(gestureSeq, false);
    }

    private AccessibilityService.GestureResultCallback gestureCallback(
            final long gestureSeq, final boolean scanGesture) {
        final long runId = capturedRunId;
        final String stageAtDispatch = stage;
        return new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                lastGestureCompletedAt = System.currentTimeMillis();
                if (gestureSeq > 0L) {
                    lastGestureCompletedSeq = gestureSeq;
                }
                if (scanGesture) {
                    boolean restored = PanelService
                            .setScanGesturePassthrough(false);
                    android.util.Log.i("TsumaScan",
                            "[scan-gesture] seq=" + gestureSeq
                                    + " callback=completed"
                                    + " panel-pasang="
                                    + (restored ? "dipulihkan"
                                            : PanelService
                                                    .isScanGesturePassthroughActive()
                                                    ? "ditahan-durasi-settle"
                                                    : "dipulihkan-watchdog"));
                }
                if (S1_CONFIRM.equals(stageAtDispatch)) {
                    safeLog("[kontrol] sumber=gesture perintah=Klon run="
                            + runId + " tahap=" + stageAtDispatch
                            + " hasil=gesture-selesai-di-sistem.");
                }
            }
            @Override public void onCancelled(GestureDescription gesture) {
                lastGestureCancelledAt = System.currentTimeMillis();
                if (gestureSeq > 0L) {
                    lastGestureCancelledSeq = gestureSeq;
                }
                if (scanGesture) {
                    boolean restored = PanelService
                            .setScanGesturePassthrough(false);
                    android.util.Log.i("TsumaScan",
                            "[scan-gesture] seq=" + gestureSeq
                                    + " callback=cancelled"
                                    + " panel-pasang="
                                    + (restored ? "dipulihkan"
                                            : PanelService
                                                    .isScanGesturePassthroughActive()
                                                    ? "ditahan-durasi-settle"
                                                    : "dipulihkan-watchdog"));
                }
                safeLog("Gerakan mesin dibatalkan sistem run=" + runId
                        + " tahap=" + stageAtDispatch
                        + "; aku periksa halamannya lagi.");
            }
        };
    }

    private boolean dispatchGestureAfterPanelMove(GestureDescription gesture,
                                                  boolean panelMoved, int gen) {
        return dispatchGestureAfterPanelMove(gesture, panelMoved, gen, null);
    }

    private boolean dispatchGestureAfterPanelMove(GestureDescription gesture,
                                                  boolean panelMoved, int gen,
                                                  Runnable onDispatch) {
        return dispatchGestureAfterPanelMove(
                gesture, panelMoved, gen, onDispatch, 0L, false);
    }

    private boolean dispatchGestureAfterPanelMove(GestureDescription gesture,
                                                  boolean panelMoved, int gen,
                                                  Runnable onDispatch,
                                                  long gestureSeq) {
        return dispatchGestureAfterPanelMove(
                gesture, panelMoved, gen, onDispatch, gestureSeq, false);
    }

    private static long gestureDurationMs(GestureDescription gesture) {
        long duration = 0L;
        try {
            for (int i = 0; i < gesture.getStrokeCount(); i++) {
                GestureDescription.StrokeDescription stroke =
                        gesture.getStroke(i);
                duration = Math.max(duration,
                        stroke.getStartTime() + stroke.getDuration());
            }
        } catch (Exception ignored) { }
        return duration;
    }

    /**
     * Gesture scan/locate: panel ringkas dilepas total dari
     * WindowManager, diberi jeda pra-dispatch, baru gesture
     * dikirim sekali. Callback cloud dapat tiba ~1ms sesudah
     * dispatch; panel tetap lepas sepanjang durasi stroke +
     * settle dan watchdog Overlay memasang kembali
     * Pause/Berhenti/waiting penuh sesudahnya. Force-restore
     * hanya bila gesture terbukti tidak terkirim.
     */
    private boolean dispatchGestureAfterPanelMove(GestureDescription gesture,
                                                  boolean panelMoved, int gen,
                                                  Runnable onDispatch,
                                                  long gestureSeq,
                                                  boolean scanGesture) {
        if (!actionAllowed(gen) || PanelService.isTouchingPanel()) {
            return false;
        }
        if (scanGesture) {
            if (!CloneLogic.scanGestureScheduleAllowed(
                    scheduledScanGestureSeq, gestureSeq)) {
                android.util.Log.i("TsumaScan",
                        "[scan-gesture] seq=" + gestureSeq
                                + " dispatch=duplikat-ditolak"
                                + " terjadwal-seq="
                                + scheduledScanGestureSeq);
                return true;
            }
            long durationMs = gestureDurationMs(gesture);
            long preMs = Math.max(panelMoved ? 260L : 0L,
                    CloneLogic.SCAN_GESTURE_PASSTHROUGH_PRE_MS);
            long holdMs = CloneLogic.scanGesturePassthroughHoldMs(
                    preMs, durationMs);
            long token = PanelService.beginScanGesturePassthrough(holdMs);
            if (token == 0L) return false;
            scheduledScanGestureSeq = gestureSeq;
            scheduledScanGestureDueAt =
                    System.currentTimeMillis() + preMs;
            scheduledScanGesture = gesture;
            scheduledScanGestureGen = gen;
            scheduledScanGestureOnDispatch = onDispatch;
            scheduledScanGestureToken = token;
            scheduledScanGestureDurationMs = durationMs;
            final long seq = gestureSeq;
            scheduledScanGestureRunnable = () ->
                    dispatchScheduledScanGesture(seq, true);
            android.util.Log.i("TsumaScan",
                    "[scan-gesture] seq=" + gestureSeq
                            + " panel-lepas=" + PanelService.isScanGesturePanelDetached()
                            + " pra-dispatch-ms=" + preMs
                            + " durasi-ms=" + durationMs
                            + " tahan-ms=" + holdMs
                            + " dispatch=dijadwalkan-sekali");
            gestureHandler.postDelayed(
                    scheduledScanGestureRunnable, preMs);
            return true;
        }
        if (!panelMoved) {
            return dispatchGestureNow(gesture, gen, onDispatch,
                    gestureSeq, false, 0L, false);
        }
        gestureHandler.postDelayed(() -> dispatchGestureNow(
                gesture, gen, onDispatch, gestureSeq, false,
                0L, true), 260L);
        return true;
    }

    /**
     * Dispatch tepat sekali untuk seq terjadwal. Dipanggil
     * callback pra-dispatch; evaluateScanPending juga
     * memanggilnya sebagai fallback pada tick pertama
     * sesudah jatuh tempo bila callback hilang.
     */
    private boolean dispatchScheduledScanGesture(long seq,
                                                 boolean fromCallback) {
        int decision = CloneLogic.scanGestureDispatchDecision(
                scheduledScanGestureSeq, dispatchedScanGestureSeq,
                System.currentTimeMillis(),
                scheduledScanGestureDueAt);
        if (seq != scheduledScanGestureSeq
                || decision == CloneLogic
                        .SCAN_GESTURE_DISPATCH_DONE) {
            return false;
        }
        if (decision == CloneLogic.SCAN_GESTURE_DISPATCH_WAIT) {
            if (!fromCallback) return true;
            // Callback dini tidak menggeser jatuh tempo.
            gestureHandler.postDelayed(
                    scheduledScanGestureRunnable,
                    Math.max(1L, scheduledScanGestureDueAt
                            - System.currentTimeMillis()));
            return true;
        }
        GestureDescription gesture = scheduledScanGesture;
        int gen = scheduledScanGestureGen;
        Runnable onDispatch = scheduledScanGestureOnDispatch;
        long token = scheduledScanGestureToken;
        long durationMs = scheduledScanGestureDurationMs;
        // Kunci sebelum dispatch: callback/fallback lain untuk
        // seq ini tidak dapat mengirim gesture kedua.
        dispatchedScanGestureSeq = seq;
        clearScheduledScanGesture(false);
        PanelService.extendScanGesturePassthrough(token,
                durationMs
                        + CloneLogic
                                .SCAN_GESTURE_PASSTHROUGH_SETTLE_MS);
        boolean dispatched = dispatchGestureNow(gesture, gen,
                onDispatch, seq, true, token, true);
        if (!dispatched) lastGestureDispatchRejectedSeq = seq;
        android.util.Log.i("TsumaScan",
                "[scan-gesture] seq=" + seq
                        + " dispatch-sekali=" + dispatched);
        return dispatched;
    }

    /**
     * Gesture Klon tertunda tidak terkirim (ditolak/dibatalkan
     * sebelum dispatch): tahap VERIFY tanpa fase CONFIRM_SENT
     * berarti clone belum dibuat. Kembali ke CONFIRM dan waiting
     * jujur segera, bukan terjebak verifikasi clone yang tidak ada.
     */
    private void delayedKlonNotSent() {
        if (!CloneLogic.delayedKlonRejectedNeedsConfirm(job == 1,
                S1_VERIFY.equals(stage),
                j1IntentPhase
                        >= CloneLogic.CLONE_INTENT_CONFIRM_SENT)) {
            return;
        }
        if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            setCloneIntentPhase(
                    CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
        }
        setStage(S1_CONFIRM, 30000);
        store.addLog("Gesture Klon tertunda untuk target VMOSCloud"
                + j1ExpectedNext + " tidak terkirim; tahap kukembalikan "
                + "ke konfirmasi Klon, bukan verifikasi.");
        if (!paused && !waiting) {
            enterWaiting(WAIT_GENERIC,
                    "Ketukan tombol Klon untuk target VMOSCloud"
                            + j1ExpectedNext + " tidak terkirim, anata. "
                            + "Nama bawaannya VMOSCloud dan clone belum "
                            + "dibuat. Periksa layarnya ya, lalu ketuk "
                            + "Lanjut.",
                    "", 0, 0);
        } else {
            status("Ketukan Klon belum terkirim, anata. Aku kembali ke "
                    + "tahap konfirmasi Klon.");
        }
    }

    private boolean dispatchGestureNow(GestureDescription gesture,
                                       int gen, Runnable onDispatch,
                                       long gestureSeq,
                                       boolean scanGesture,
                                       long passthroughToken,
                                       boolean delayed) {
        if (!actionAllowed(gen) || PanelService.isTouchingPanel()) {
            if (scanGesture) {
                PanelService.forceRestoreScanGesturePassthrough(
                        passthroughToken);
            }
            if (delayed && onDispatch != null) delayedKlonNotSent();
            return false;
        }
        try {
            if (!actionAllowed(gen)) {
                if (scanGesture) {
                    PanelService.forceRestoreScanGesturePassthrough(
                            passthroughToken);
                }
                return false;
            }
            lastGestureDispatchAt = System.currentTimeMillis();
            boolean dispatched = dispatchGesture(gesture,
                    gestureCallback(gestureSeq, scanGesture),
                    gestureHandler);
            // Flag submit/Klon hanya dicatat sesudah dispatch diterima
            // sistem; gesture ditolak tidak boleh meninggalkan flag.
            if (dispatched && onDispatch != null) onDispatch.run();
            if (scanGesture) {
                android.util.Log.i("TsumaScan",
                        "[scan-gesture] seq=" + gestureSeq
                                + " dispatch=" + dispatched
                                + " panel-lepas=" + PanelService.isScanGesturePanelDetached()
                                + (delayed ? "-tertunda" : ""));
                if (!dispatched) {
                    PanelService.forceRestoreScanGesturePassthrough(
                            passthroughToken);
                }
            }
            if (!dispatched && delayed && onDispatch != null) {
                if (j1IntentPhase
                        >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                    setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
                    safeLog("Gesture Klon tertunda ditolak sistem sebelum "
                            + "terkirim; fase Klon kukembalikan, anata.");
                }
                delayedKlonNotSent();
            }
            if (!dispatched && delayed && onDispatch != null
                    && job == 2 && S2_WAIT_PASS.equals(stage)
                    && !j2EmailSubmitted) {
                // Gesture MASUK / DAFTAR tertunda tidak terkirim:
                // kembali ke tahap submit, bukan mengklaim ketukan.
                setStage(S2_CLOSE_KB_EMAIL, 30000);
                safeLog("Gesture submit email tertunda ditolak sistem "
                        + "sebelum terkirim; tahap kukembalikan, anata.");
            }
            if (!dispatched && delayed && onDispatch != null
                    && job == 2 && S2_VERIFY_LOGIN.equals(stage)
                    && !j2PasswordSubmitted) {
                setStage(S2_CLOSE_KB_PASS, 30000);
                safeLog("Gesture MASUK tertunda ditolak sistem sebelum "
                        + "terkirim; tahap kukembalikan, anata.");
            }
            return dispatched;
        } catch (Exception e) {
            if (scanGesture) {
                PanelService.forceRestoreScanGesturePassthrough(
                        passthroughToken);
            }
            if (delayed && onDispatch != null) {
                if (j1IntentPhase
                        >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                    setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
                }
                delayedKlonNotSent();
            }
            return false;
        }
    }

    private boolean tapPoint(int x, int y, int gen) {
        return tapPoint(x, y, gen, false);
    }

    private boolean tapPoint(int x, int y, int gen, boolean alreadyMoved) {
        return tapPoint(x, y, gen, alreadyMoved, null);
    }

    private boolean tapPoint(int x, int y, int gen, boolean alreadyMoved,
                             Runnable onDispatch) {
        if (!actionAllowed(gen)) return false;
        boolean moved = alreadyMoved || PanelService.moveAwayFromRect(
                x - dp(12), y - dp(12), x + dp(12), y + dp(12));
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 90))
                .build();
        boolean ok = dispatchGestureAfterPanelMove(gesture, moved, gen, onDispatch);
        if (!ok) store.addLog("Ketukan mesin ditolak sistem; aku tunggu dan periksa lagi.");
        return ok;
    }

    private boolean longPressPoint(int x, int y, int gen) {
        return longPressPoint(x, y, gen, false);
    }

    private boolean longPressPoint(int x, int y, int gen,
                                   boolean alreadyMoved) {
        if (!actionAllowed(gen)) return false;
        boolean moved = alreadyMoved || PanelService.moveAwayFrom(x, y);
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 600))
                .build();
        return dispatchGestureAfterPanelMove(gesture, moved, gen);
    }

    private boolean tapNode(Node node, int gen) {
        if (node == null || node.bounds.isEmpty() || !actionAllowed(gen)) return false;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = getResources().getDisplayMetrics().heightPixels;
        if (node.bounds.width() > sw * 0.70f
                && node.bounds.height() > sh * 0.35f) return false;
        // ACTION_CLICK dulu: tidak bergantung koordinat/panel dan tidak
        // bisa meleset ke tab bawah. Panel hanya digeser untuk gesture
        // cadangan, bukan untuk aksi semantik yang sudah berhasil.
        try {
            if (node.live != null && node.clickable && node.enabled
                    && node.live.isClickable() && node.live.isEnabled()
                    && node.live.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK)) {
                return true;
            }
        } catch (Exception ignored) { }
        boolean moved = PanelService.moveAwayFromRect(node.bounds.left,
                node.bounds.top, node.bounds.right, node.bounds.bottom);
        return tapPoint(node.bounds.centerX(), node.bounds.centerY(), gen, moved);
    }

    /**
     * Layar nyasar ke tab Temukan/Pusat permainan/Saya bukan grid dan
     * bukan alasan diam. Metode dicoba bergantian dan diingat melewati
     * waiting: Back, node tab Clone, segmen kiri navigasi bawah (hanya
     * bila tab salah terbukti eksplisit), lalu relaunch. Pilihan
     * Lanjut/Periksa ulang mereset budget attempt, tetapi tidak membuat
     * Tsuma mengulang Back yang sama tanpa bukti halaman berubah.
     * Sesudah metode apa pun, tahap berjalan tetap wajib membuktikan
     * grid sebelum bertindak lagi. Percobaan tambah yang ternyata
     * mengenai tab salah tidak dihitung sebagai kegagalan tombol tambah.
     */
    private void recoverFromWrongCloneTab(Snapshot snap, int gen,
                                          boolean explicitWrongTab) {
        if (wrongTabAttempts >= 3) {
            String diagnostic = "root=" + snap.rootPackage
                    + ", eksplisit=" + explicitWrongTab
                    + ", terpotong=" + snap.truncated
                    + ", jendela=" + snap.candidateWindowCount + "/"
                    + snap.windowCount
                    + ", metodeMask=" + wrongTabRecoveryMask
                    + ", teks terlihat: " + visibleButtonLabels(snap);
            store.addLog("Pemulihan tab salah Clone App belum membuktikan "
                    + "grid; " + diagnostic + ".");
            enterWaiting(WAIT_GENERIC,
                    "Clone App masih di halaman yang salah, bukan grid clone, anata. "
                            + "Aku sudah mencoba kembali ke tab Clone dengan "
                            + "cara bergantian; periksa layarnya ya, lalu ketuk "
                            + "Periksa ulang. Teks terlihat: "
                            + visibleButtonLabels(snap) + ".",
                    "", 0, 0);
            return;
        }
        Node cloneTab = null;
        for (Node n : snap.nodes) {
            if (!isCloneHostPackage(snap, n.pkg) || !n.visible || n.bounds.isEmpty()) {
                continue;
            }
            if (!"Clone".equalsIgnoreCase(n.label().trim())) continue;
            if (n.bounds.centerY() < snap.screenH * 0.82f) continue;
            Node anc = snap.clickableAncestor(n);
            // Ancestor raksasa (kontainer tab) tidak boleh diketuk:
            // pusatnya bisa jatuh di tab lain.
            if (anc.bounds.height() > snap.screenH * 0.18f
                    || anc.bounds.width() > snap.screenW * 0.45f
                    || anc.bounds.centerY() < snap.screenH * 0.82f) {
                anc = n;
            }
            cloneTab = anc;
            break;
        }
        wrongTabAttempts++;
        if (!lastAddBounds.isEmpty()) {
            blacklistedAddBounds.add(lastAddBounds);
            store.addLog("Kandidat tambah di " + lastAddBounds
                    + " membawa ke tab salah; tidak kupakai lagi untuk target ini.");
            lastAddBounds = "";
        }
        status("Layar Clone App nyasar ke halaman lain, anata. "
                + "Kukembalikan ke grid Clone dulu ya.");
        // Geometri cloud: tab bawah tidak selalu terekspos sebagai node
        // teks/clickable, sedangkan Back dari Temukan pernah terbukti
        // kembali grid. Karena itu Back pertama; kegagalan halaman
        // berubah tidak dijawab Back lagi, melainkan metode berikutnya.
        int method = CloneLogic.nextWrongTabRecovery(wrongTabRecoveryMask,
                cloneTab != null, explicitWrongTab);
        wrongTabRecoveryMask |= method;
        boolean recovered;
        String methodLabel;
        switch (method) {
            case CloneLogic.WRONG_TAB_CLONE_NODE:
                methodLabel = "node tab Clone";
                recovered = cloneTab != null && tapNode(cloneTab, gen);
                break;
            case CloneLogic.WRONG_TAB_CLONE_SEGMENT:
                methodLabel = "segmen kiri navigasi bawah";
                // Tab Clone adalah segmen kiri navigasi bawah Clone App.
                // Titik diturunkan dari ukuran layar saat ini dan hanya
                // dipakai sesudah Pusat permainan/tab terpilih/tab bawah
                // membuktikan ini memang tab salah, bukan UNKNOWN/dialog.
                recovered = tapPoint(snap.screenW / 6,
                        Math.round(snap.screenH * 0.94f), gen);
                break;
            case CloneLogic.WRONG_TAB_RELAUNCH:
                methodLabel = "buka ulang Clone App";
                launchCloneApp();
                recovered = true;
                break;
            case CloneLogic.WRONG_TAB_BACK:
            default:
                methodLabel = "Back";
                recovered = globalBack(gen);
                break;
        }
        store.addLog("Halaman salah Clone App dikenali (eksplisit="
                + explicitWrongTab + ", terpotong=" + snap.truncated
                + "); pemulihan " + methodLabel
                + (recovered ? " terkirim" : " ditolak sistem")
                + ", belum membuat/mengetuk clone apa pun.");
        if (recovered) {
            waitMs(1200);
            if (job == 1) {
                // Sesudah tab salah, keadaan grid dibuktikan ulang dari
                // pindai penuh sebelum decide/tambah; pending-verify
                // tetap verifikasi saja di decideJob1.
                beginScan();
                setStage(S1_OPEN, 30000);
            } else if (!S2_OPEN.equals(stage) && !S2_FIND.equals(stage)) {
                // Halaman turunan sebelum submit bukan sesi clone:
                // buktikan grid lagi dari tahap buka, tanpa mengisi.
                j2TapPending = false;
                j2TappedExactClone = false;
                setStage(S2_OPEN, 30000);
            } else {
                extendDeadline(15000);
            }
        } else {
            waitMs(1000);
            extendDeadline(12000);
        }
    }

    private boolean swipe(Snapshot snap, boolean up, int gen) {
        return swipe(snap, up, gen, 0);
    }

    /**
     * Swipe pindai memakai koridor bergantian bila jendela tidak
     * bergerak. Satu koridor tengah yang tertutup panel/FAB tidak boleh
     * disimpulkan sebagai ujung grid; koridor kiri/kanan memberi bukti
     * gerak atau ketiadaan gerak yang independen.
     */
    private boolean swipe(Snapshot snap, boolean up, int gen, int corridor) {
        return swipe(snap, up, gen, corridor, false);
    }

    private boolean swipe(Snapshot snap, boolean up, int gen, int corridor,
                          boolean small) {
        if (!actionAllowed(gen)) return false;
        float[] fractions = {0.50f, 0.25f, 0.75f};
        int x = Math.round(snap.screenW
                * fractions[Math.floorMod(corridor, fractions.length)]);
        float low = small ? 0.68f : 0.78f;
        float high = small ? 0.42f : 0.30f;
        int y1 = up ? (int) (snap.screenH * low) : (int) (snap.screenH * high);
        int y2 = up ? (int) (snap.screenH * high) : (int) (snap.screenH * low);
        boolean moved = false;
        Rect panel = PanelService.overlayBounds();
        if (panel != null && x >= panel.left - dp(24)
                && x <= panel.right + dp(24)) {
            // Koridor swipe bukan target/dialog: persingkat swipe di
            // sisi panel yang luas, jangan geser Pause/Berhenti.
            int[] segment = CloneLogic.swipeSegmentAvoidingPanel(
                    snap.screenH, panel.top, panel.bottom, up, dp(8));
            if (segment != null) {
                y1 = segment[0];
                y2 = segment[1];
            } else {
                moved = PanelService.moveAwayFromRect(
                        x - dp(24), Math.min(y1, y2),
                        x + dp(24), Math.max(y1, y2));
            }
        }
        Path path = new Path();
        path.moveTo(x, y1);
        path.lineTo(x, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350))
                .build();
        return dispatchGestureAfterPanelMove(gesture, moved, gen);
    }

    /**
     * Scroll semantik grid Clone App: 1 bergerak, 0 ditolak/di ujung,
     * -1 tidak ada node scrollable besar yang meyakinkan. Hasil 0 hanya
     * bukti ujung bila node yang sama pernah menerima scroll; selain
     * itu pemanggil tetap memakai gesture koridor bergantian.
     */
    /**
     * Kandidat node grid Clone App untuk aksi semantik. Bukti exact
     * GridView scrollable adalah pilihan pertama, tetapi flag
     * scrollable virtualisasi dapat hilang walau node yang sama
     * mengekspos aksi scroll/koleksi. Kandidat cadangan tetap wajib
     * package Clone App, id/kelas grid, bounds besar, dan aksi yang
     * diminta benar-benar ada; scrollable terbesar sembarangan tidak
     * pernah dipakai.
     */
    private List<Node> cloneGridActionCandidates(Snapshot snap) {
        List<Node> candidates = new ArrayList<>();
        for (Node n : snap.nodes) {
            if (!isCloneHostPackage(snap, n.pkg)
                    || n.live == null || n.bounds.isEmpty()
                    || n.bounds.width() < snap.screenW * 0.55f
                    || n.bounds.height() < snap.screenH * 0.35f) {
                continue;
            }
            boolean exact = CloneLogic.cloneScrollableGridEvidence(
                    n.resId, n.className, n.scrollable,
                    n.bounds.left, n.bounds.top,
                    n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH);
            boolean gridIdentity = n.resId.endsWith("recyclerView")
                    || n.className.endsWith("GridView")
                    || n.className.endsWith("RecyclerView");
            // Exact tetap kandidat walau tertutup panel
            // (visible=false); cadangan identitas wajib terlihat.
            if (!exact && !(gridIdentity && n.visible)) continue;
            candidates.add(n);
        }
        candidates.sort((a, b) -> {
            int scoreA = cloneGridActionScore(snap, a);
            int scoreB = cloneGridActionScore(snap, b);
            if (scoreA != scoreB) return Integer.compare(scoreB, scoreA);
            long areaA = (long) a.bounds.width() * a.bounds.height();
            long areaB = (long) b.bounds.width() * b.bounds.height();
            return Long.compare(areaB, areaA);
        });
        return candidates;
    }

    private int cloneGridActionScore(Snapshot snap, Node n) {
        int score = 0;
        if (CloneLogic.cloneScrollableGridEvidence(
                n.resId, n.className, n.scrollable,
                n.bounds.left, n.bounds.top,
                n.bounds.right, n.bounds.bottom,
                snap.screenW, snap.screenH)) score += 100;
        if (n.resId.endsWith("recyclerView")) score += 50;
        if (n.className.endsWith("GridView")
                || n.className.endsWith("RecyclerView")) score += 30;
        if (n.scrollable) score += 20;
        if (n.collectionRowCount > 0) score += 10;
        return score;
    }

    private Node exactCloneGridNode(Snapshot snap) {
        List<Node> candidates = cloneGridActionCandidates(snap);
        return candidates.isEmpty() ? null : candidates.get(0);
    }

    private boolean liveHasAction(AccessibilityNodeInfo live, int actionId) {
        try {
            for (AccessibilityNodeInfo.AccessibilityAction action
                    : live.getActionList()) {
                if (action != null && action.getId() == actionId) {
                    return true;
                }
            }
        } catch (Exception ignored) { }
        return false;
    }

    /**
     * Gesture scan di dalam bounds grid exact. Profilnya berbeda per
     * metode: fling koridor, gesture kecil, drag tengah lambat, dan
     * fling tengah versi awal. Panel diringkas ke bar tepi atas
     * selama scan lalu segmen terpanjang yang bebas panel dipakai;
     * kartu waiting/scan raksasa tidak boleh membuat semua koridor
     * ditolak sebelum dispatch. Pause/Berhenti tetap di bar ringkas.
     */
    private boolean swipeScanGrid(Snapshot snap, boolean up, int gen,
                                  int corridor, boolean small) {
        return swipeScanGrid(snap, up, gen, corridor, small, 0);
    }

    private boolean swipeScanGrid(Snapshot snap, boolean up, int gen,
                                  int corridor, boolean small,
                                  int methodBit) {
        if (!actionAllowed(gen)) return false;
        CloneGridEvidence evidence = cloneGridEvidence(snap);
        Rect grid = evidence.gridBounds;
        int left = grid == null ? 0 : grid.left;
        int right = grid == null ? snap.screenW : grid.right;
        int top = grid == null ? (int) (snap.screenH * 0.16f) : grid.top;
        int bottom = grid == null ? (int) (snap.screenH * 0.86f)
                : grid.bottom;
        int[] endpoints = CloneLogic.cloneScanGestureEndpoints(
                methodBit, corridor, up, left, top, right, bottom,
                snap.screenW, snap.screenH);
        int x = endpoints[0];
        int y1 = endpoints[1];
        int y2 = endpoints[2];
        long durationMs = endpoints[3];
        int low = Math.max(y1, y2);
        int high = Math.min(y1, y2);
        // Akar cloud 2.0.54: panel waiting/scan [16,160][656,1039]
        // menutup semua koridor, segmen aman null, dan tiap metode
        // gesture ditolak sebelum dispatch. Ringkas panel ke bar
        // tepi atas dulu; bila geometri baru berubah, dispatch
        // ditunda sampai layout ringkas benar-benar terpasang.
        boolean panelMoved = PanelService.setScanCompact(true);
        Rect panel = PanelService.overlayBounds();
        if (panel != null && CloneLogic.scanPanelBlocksVerticalGesture(
                panel.left, panel.top, panel.right, panel.bottom,
                x, y1, y2, dp(24))) {
            int[] segment = CloneLogic.swipeSegmentAvoidingPanel(
                    snap.screenH, panel.top, panel.bottom, up, dp(8));
            if (segment != null) {
                y1 = Math.max(top + dp(12), Math.min(bottom - dp(12),
                        segment[0]));
                y2 = Math.max(top + dp(12), Math.min(bottom - dp(12),
                        segment[1]));
            }
            if (segment == null || Math.abs(y2 - y1) < dp(80)) {
                // Jalan terakhir yang tetap di luar panel: koridor
                // sempit di sisi grid yang tidak tertutup panel.
                int rightX = panel.right + dp(24);
                int leftX = panel.left - dp(24);
                if (rightX <= right - dp(12)) {
                    x = rightX;
                } else if (leftX >= left + dp(12)) {
                    x = leftX;
                } else {
                    return false;
                }
                y1 = up ? low : high;
                y2 = up ? high : low;
            }
        }
        long gestureSeq = ++scanGestureSeq;
        lastScanGestureSeq = gestureSeq;
        boolean multi = methodBit
                == CloneLogic.SCAN_METHOD_MULTI_RIGHT;
        lastScanGestureDiagnostic = "target=gesture["
                + x + "," + y1 + "][" + x + "," + y2 + "]"
                + " durasi=" + durationMs + " seq=" + gestureSeq
                + " metode-bit=" + methodBit
                + " multi=" + multi;
        GestureDescription.Builder builder =
                new GestureDescription.Builder();
        if (multi) {
            // Mekanisme berbeda dari satu stroke: jari tetap
            // menempel di koridor kanan-bawah lewat willContinue,
            // lalu stroke lanjutan menyelesaikan perjalanan.
            int mid = (y1 + y2) / 2;
            Path firstPath = new Path();
            firstPath.moveTo(x, y1);
            firstPath.lineTo(x, mid);
            GestureDescription.StrokeDescription first =
                    new GestureDescription.StrokeDescription(
                            firstPath, 0, durationMs / 2, true);
            Path secondPath = new Path();
            secondPath.moveTo(x, mid);
            secondPath.lineTo(x, y2);
            GestureDescription.StrokeDescription second =
                    first.continueStroke(secondPath,
                            durationMs / 2,
                            durationMs - durationMs / 2, false);
            builder.addStroke(first).addStroke(second);
        } else {
            // Path satu segmen persis versi awal/input-swipe.
            Path path = new Path();
            path.moveTo(x, y1);
            path.lineTo(x, y2);
            builder.addStroke(new GestureDescription.StrokeDescription(
                    path, 0, durationMs));
        }
        GestureDescription gesture = builder.build();
        return dispatchGestureAfterPanelMove(
                gesture, panelMoved, gen, null, gestureSeq, true);
    }

    private boolean globalBack(int gen) {
        if (!actionAllowed(gen)) return false;
        try {
            return performGlobalAction(GLOBAL_ACTION_BACK);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean cloneAppInstalled(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return true;
        }
    }

    /**
     * Buka host yang sudah terbukti/terikat, host yang sedang tampil,
     * atau satu-satunya varian dikenal terpasang. Dua varian terpasang
     * tanpa ikatan/bukti foreground tidak ditebak, karena membuka
     * inventory yang salah dapat membuat clone yang salah.
     */
    private void launchCloneApp() {
        if (!running || store == null
                || store.isRunTombstoned(capturedRunId)
                || store.stopEpoch() != capturedStopEpoch) {
            safeLog("[kontrol] sumber=mesin perintah=BukaCloneApp run="
                    + capturedRunId + " hasil=ditolak-basi/tombstone.");
            return;
        }
        loadCloneHostFromStore();
        Snapshot current = null;
        try {
            current = snapshot();
        } catch (Exception ignored) { }
        String target = "";
        if (current != null && !current.hostAmbiguous
                && !current.hostPackage.isEmpty()
                && cloneAppInstalled(current.hostPackage)) {
            target = current.hostPackage;
        } else if (current != null && !current.hostAmbiguous
                && CloneLogic.knownCloneAppVariant(current.rootPackage)
                && cloneAppInstalled(current.rootPackage)
                && (cloneHostPackage.isEmpty()
                        || cloneHostPackage.equals(current.rootPackage)
                        || cloneHostSwitchAllowedNow())) {
            target = current.rootPackage;
        }
        boolean pengyouInstalled = cloneAppInstalled(
                CloneLogic.CLONE_PACKAGE_PENGYOU);
        boolean polestarInstalled = cloneAppInstalled(
                CloneLogic.CLONE_PACKAGE_POLESTAR);
        if (target.isEmpty()) {
            String chosen = CloneLogic.cloneLaunchPackage(
                    cloneHostPackage, pengyouInstalled,
                    polestarInstalled);
            if (chosen != null && cloneAppInstalled(chosen)
                    && (cloneHostPackage.isEmpty()
                            || chosen.equals(cloneHostPackage)
                            || cloneHostSwitchAllowedNow())) {
                target = chosen;
            }
        }
        if (target.isEmpty()) {
            boolean anyInstalled = pengyouInstalled
                    || polestarInstalled
                    || cloneAppInstalled(cloneHostPackage);
            enterWaiting(WAIT_GENERIC,
                    anyInstalled
                            ? "Clone App yang benar belum bisa kubuktikan "
                                    + "dari layarnya, anata, dan aku tidak "
                                    + "menebak varian/inventory-nya. Buka "
                                    + "Clone App yang benar sampai gridnya "
                                    + "tampil, lalu ketuk Periksa ulang ya."
                            : "Clone App tidak kutemukan di perangkat ini, "
                                    + "anata. Pasang/buka Clone App dulu, "
                                    + "lalu ketuk Lanjut ya.",
                    "", 0, 0);
            return;
        }
        try {
            Intent launch = getPackageManager()
                    .getLaunchIntentForPackage(target);
            if (launch != null) {
                // Jangan CLEAR_TOP/REORDER_TO_FRONT: keduanya dapat
                // mengangkat grid menimpa Pilih APP/Ubah nama/ikon yang
                // masih terbuka. Flag launcher membawa task yang ada ke
                // depan dengan tumpukannya; tick berikutnya mengadopsi
                // halaman nyata yang tampil.
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                startActivity(launch);
            } else {
                String[] activities = CloneLogic.CLONE_PACKAGE_POLESTAR
                        .equals(target)
                        ? new String[]{target + ".MainActivity",
                                target + ".SplashActivity"}
                        : CloneLogic.CLONE_PACKAGE_PENGYOU.equals(target)
                                ? new String[]{target + ".SplashActivity",
                                        target + ".MainActivity"}
                                : new String[]{target + ".MainActivity",
                                        target + ".SplashActivity"};
                Exception last = null;
                boolean started = false;
                for (String activity : activities) {
                    try {
                        Intent fallback = new Intent(Intent.ACTION_MAIN);
                        fallback.setComponent(
                                new ComponentName(target, activity));
                        fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        startActivity(fallback);
                        started = true;
                        break;
                    } catch (Exception e) {
                        last = e;
                    }
                }
                if (!started && last != null) throw last;
            }
        } catch (Exception e) {
            store.addLog("Clone App belum bisa dibuka otomatis ("
                    + e.getClass().getSimpleName() + ").");
        }
        waitMs(1200);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------- kenali halaman

    private boolean inCloneApp(Snapshot snap) {
        return isCloneHostPackage(snap, snap.rootPackage)
                && !snap.hostAmbiguous;
    }

    private boolean isCloneGrid(Snapshot snap) {
        return classify(snap) == CloneLogic.Page.CLONE_MAIN;
    }

    private boolean rootNode(Snapshot snap, Node n) {
        return packageNode(snap, n, snap.rootPackage);
    }

    /** Node terlihat dalam package jendela tertentu, bukan hanya root. */
    private boolean packageNode(Snapshot snap, Node n, String pkg) {
        return n != null && pkg != null && pkg.equals(n.pkg) && n.visible
                && !n.bounds.isEmpty() && !snap.isKeyboardNode(n)
                && n.bounds.right > 0 && n.bounds.bottom > 0
                && n.bounds.left < snap.screenW && n.bounds.top < snap.screenH;
    }

    private Node findExactInRoot(Snapshot snap, String... candidates) {
        return findExactInPackageNodes(snap, snap.rootPackage, candidates);
    }

    private Node findExactInPackageNodes(Snapshot snap, String pkg,
                                         String... candidates) {
        for (String c : candidates) {
            for (Node n : snap.nodes) {
                if (packageNode(snap, n, pkg)
                        && (n.text.equalsIgnoreCase(c)
                                || n.desc.equalsIgnoreCase(c))) return n;
            }
        }
        return null;
    }

    private boolean containsInRoot(Snapshot snap, String needle) {
        return containsInPackageNodes(snap, snap.rootPackage, needle);
    }

    private boolean containsInPackageNodes(Snapshot snap, String pkg,
                                           String needle) {
        String q = needle.toLowerCase(Locale.ROOT);
        for (Node n : snap.nodes) {
            if (packageNode(snap, n, pkg)
                    && (n.text.toLowerCase(Locale.ROOT).contains(q)
                            || n.desc.toLowerCase(Locale.ROOT).contains(q))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Konteks clone exact untuk halaman login: hanya ketukan sel
     * exact yang sedang menunggu bukti transisi atau sudah terbukti
     * membuka clone ini. Tahap persisten saja bukan bukti exact —
     * restore tanpa ketukan exact wajib membuktikan ulang dari grid
     * sebelum dialog/email/kata sandi/MASUK disentuh.
     */
    private boolean job2ExactLoginContext() {
        return job == 2 && CloneLogic.job2ExactLoginContextEvidence(
                j2TapPending, j2TappedExactClone);
    }

    /** Latch masked/dispatch terbukti untuk nomor ini. */
    private boolean j2MaskedLatchProven() {
        return j2PasswordMaskedVerified
                || (j2PasswordFilledByUs
                        && j2PasswordFullDispatchAccepted);
    }

    /**
     * Lewati nomor ini atas pilihan eksplisit anata: status Dilewati
     * terpusat di sini agar tidak tertinggal Dikerjakan dan tidak
     * diantrekan lagi pada restore.
     */
    private void skipJob2Number(String reason) {
        store.setJob2Status(j2Current, CloneLogic.job2SkippedStatus());
        store.addLog("VMOSCloud" + j2Current + " dilewati " + reason);
        nextJob2Number();
    }

    private boolean fieldLike(Node n) {
        String cls = n.className == null ? ""
                : n.className.toLowerCase(Locale.ROOT);
        return n.editable || cls.contains("edittext")
                || n.resId.endsWith("et_email")
                || n.resId.endsWith("et_password");
    }

    private Node emailField(Snapshot snap) {
        if (!job2ExactLoginContext()) {
            String pkg = loginSessionPackage(snap);
            return emailFieldIn(snap, pkg.isEmpty() ? snap.rootPackage : pkg);
        }
        // Lintas root dalam sesi exact, sama seperti kolom kata sandi:
        // kolom dapat ber-package guest sementara root/tombol host,
        // atau sebaliknya. Package asing/sistem tetap ditolak.
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !fieldLike(n) || n.password
                    || !loginSessionAdoptable(snap, n.pkg, true)) continue;
            String hint = (n.hint + " " + n.text + " " + n.desc)
                    .toLowerCase(Locale.ROOT);
            boolean emailId = n.resId.endsWith("et_email");
            boolean exactHint = hint.contains("masukkan alamat email anda");
            String targetEmail = runEmail();
            boolean exactTarget = targetEmail != null
                    && CloneLogic.emailTextMatches(n.text, targetEmail);
            boolean validEmailText = CloneLogic.validEmail(n.text);
            if (!emailId && !exactHint && !hint.contains("email")
                    && !validEmailText) continue;
            int score = CloneLogic.emailFieldScore(emailId, exactHint,
                    n.editable, n.focused,
                    n.visible && n.enabled && nodeOnScreen(snap, n),
                    exactTarget, validEmailText);
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return best;
    }

    private Node emailFieldIn(Snapshot snap, String pkg) {
        Node fallback = null;
        for (Node n : snap.nodes) {
            if (!fieldLike(n) || n.password || !packageNode(snap, n, pkg)
                    || !n.visible || !n.enabled
                    || !nodeOnScreen(snap, n)) {
                continue;
            }
            String hint = (n.hint + " " + n.text + " " + n.desc)
                    .toLowerCase(Locale.ROOT);
            if (n.resId.endsWith("et_email")
                    || hint.contains("masukkan alamat email anda")) return n;
            if (hint.contains("email") && fallback == null) fallback = n;
        }
        return fallback;
    }

    private Node passwordField(Snapshot snap) {
        // Lintas root dalam konteks exact: field dapat ber-package
        // guest sementara root/tombol host, atau sebaliknya. Package
        // asing/sistem tetap ditolak loginSessionAdoptable.
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n)) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n, snap.rootPackage);
            if (!adoptable) continue;
            int score = passwordFieldNodeScore(snap, n);
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return best;
    }

    private int passwordFieldNodeScore(Snapshot snap, Node n) {
        String hint = (n.hint + " " + n.text + " " + n.desc)
                .toLowerCase(Locale.ROOT);
        boolean exactHint = hint.contains("masukkan kata sandi anda");
        boolean passwordId = n.resId.endsWith("et_password");
        if (!exactHint && !passwordId && !n.password
                && !hint.contains("kata sandi")
                && !hint.contains("password")) return -1;
        String cls = n.className == null ? ""
                : n.className.toLowerCase(Locale.ROOT);
        return CloneLogic.passwordFieldScore(n.editable, n.password,
                cls.contains("edittext"), passwordId, exactHint,
                n.visible, n.enabled, n.bounds.width(), n.bounds.height(),
                snap.screenW, snap.density);
    }

    private Node passwordFieldIn(Snapshot snap, String pkg) {
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (!packageNode(snap, n, pkg)) continue;
            int score = passwordFieldNodeScore(snap, n);
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return best;
    }

    /** Tombol lanjut email dari makna label; Dapatkan kode tidak pernah ini. */
    private Node emailSubmitButton(Snapshot snap) {
        if (!job2ExactLoginContext()) {
            String pkg = loginSessionPackage(snap);
            return emailSubmitButtonIn(snap,
                    pkg.isEmpty() ? snap.rootPackage : pkg);
        }
        // Tombol dapat ber-root berbeda dari kolom dalam clone
        // virtualisasi. Dalam sesi exact keduanya diadopsi menurut
        // ikatan package, bukan kesamaan package semata.
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !n.visible || !n.enabled
                    || n.bounds.isEmpty()
                    || !loginSessionAdoptable(snap, n.pkg, true)) continue;
            int score = CloneLogic.emailSubmitButtonScore(n.label(),
                    n.resId, n.clickable,
                    n.className != null && n.className.toLowerCase(Locale.ROOT)
                            .contains("button"),
                    n.bounds.width());
            if (score > bestScore) {
                bestScore = score;
                best = n;
            }
        }
        return best;
    }

    private Node emailSubmitButtonIn(Snapshot snap, String pkg) {
        Node exact = findExactInPackageNodes(snap, pkg, "MASUK / DAFTAR",
                "Masuk / Daftar", "MASUK/DAFTAR");
        if (exact != null) return exact;
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (!packageNode(snap, n, pkg) || !n.enabled || !n.visible
                    || n.bounds.isEmpty()) continue;
            int score = CloneLogic.emailSubmitButtonScore(n.label(),
                    n.resId, n.clickable,
                    n.className != null && n.className.toLowerCase(Locale.ROOT)
                            .contains("button"),
                    n.bounds.width());
            if (score > bestScore) {
                bestScore = score;
                best = n;
            }
        }
        return best;
    }

    /** Tombol MASUK halaman kata sandi, bukan MASUK / DAFTAR email. */
    private Node passwordSubmitButton(Snapshot snap) {
        Node best = null;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !n.visible || !n.enabled
                    || n.bounds.isEmpty()) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n, snap.rootPackage);
            if (!adoptable) continue;
            String label = n.label().trim().toLowerCase(Locale.ROOT);
            if (!label.equals("masuk") && !label.equals("login")) continue;
            if (best == null || n.bounds.width() > best.bounds.width()) {
                best = n;
            }
        }
        return best;
    }

    private Node passwordSubmitButtonIn(Snapshot snap, String pkg) {
        Node exact = findExactInPackageNodes(snap, pkg,
                "MASUK", "Masuk", "Login");
        if (exact != null) return exact;
        for (Node n : snap.nodes) {
            if (!packageNode(snap, n, pkg) || !n.enabled) continue;
            String label = n.label().trim().toLowerCase(Locale.ROOT);
            if (label.equals("masuk") || label.equals("login")) return n;
        }
        return null;
    }

    private int loginEmailSupportingSigns(Snapshot snap, String pkg) {
        int signs = 0;
        if (containsInPackageNodes(snap, pkg, "menyetujui")
                && (containsInPackageNodes(snap, pkg, "Perjanjian Pengguna")
                        || containsInPackageNodes(snap, pkg,
                                "Kebijakan Privasi"))) signs++;
        if (consentCheckboxIn(snap, pkg) != null) signs++;
        if (containsInPackageNodes(snap, pkg, "Google")) signs++;
        if (containsInPackageNodes(snap, pkg, "Facebook")) signs++;
        if (containsInPackageNodes(snap, pkg, "VMOS Cloud")
                || containsInPackageNodes(snap, pkg, "Kontrol cerdas")
                || containsInPackageNodes(snap, pkg, "Masuk ke akun")
                || containsInPackageNodes(snap, pkg,
                        "Masuk atau daftar menggunakan email")
                || containsInPackageNodes(snap, pkg, "Metode masuk")
                || containsInPackageNodes(snap, pkg, "Metode login")) signs++;
        return signs;
    }

    private int loginPasswordSupportingSigns(Snapshot snap, String pkg) {
        int signs = 0;
        if (containsInPackageNodes(snap, pkg, "Selamat datang kembali")) signs++;
        if (containsInPackageNodes(snap, pkg, "Masukkan kata sandi")) signs++;
        if (containsInPackageNodes(snap, pkg, "Masuk dengan Kode")) signs++;
        return signs;
    }

    /**
     * Package sesi login terbaik dari makna halaman se-package. Root
     * jendela terpilih dalam clone virtualisasi dapat host Clone App
     * sementara node login guest, atau sebaliknya; keduanya diterima
     * hanya dalam konteks exact dan menurut ikatan sesi CloneLogic.
     * Di luar konteks exact hanya root lama yang dipakai.
     */
    private String loginSessionPackage(Snapshot snap) {
        if (!job2ExactLoginContext()) return "";
        java.util.LinkedHashSet<String> packages =
                new java.util.LinkedHashSet<>();
        if (snap.rootPackage != null && !snap.rootPackage.isEmpty()) {
            packages.add(snap.rootPackage);
        }
        for (Node n : snap.nodes) {
            if (n.pkg != null && !n.pkg.isEmpty()
                    && !snap.isKeyboardNode(n)) packages.add(n.pkg);
        }
        String best = "";
        int bestScore = -1;
        for (String pkg : packages) {
            if (!loginSessionAdoptable(snap, pkg, true)) continue;
            boolean emailMeaning = CloneLogic.loginEmailMeaning(
                    emailFieldIn(snap, pkg) != null,
                    emailSubmitButtonIn(snap, pkg) != null,
                    loginEmailSupportingSigns(snap, pkg));
            boolean passwordMeaning = CloneLogic.loginPasswordMeaning(
                    passwordFieldIn(snap, pkg) != null,
                    passwordSubmitButtonIn(snap, pkg) != null,
                    loginPasswordSupportingSigns(snap, pkg));
            if (!emailMeaning && !passwordMeaning) continue;
            int score = (emailMeaning ? 10 : 0) + (passwordMeaning ? 10 : 0)
                    + loginEmailSupportingSigns(snap, pkg)
                    + loginPasswordSupportingSigns(snap, pkg);
            if (pkg.equals(j2VmPackage)) score += 5;
            if (pkg.equals(snap.rootPackage)) score += 2;
            if (score > bestScore) {
                bestScore = score;
                best = pkg;
            }
        }
        return best;
    }

    private Node consentCheckbox(Snapshot snap) {
        if (!job2ExactLoginContext()) {
            String pkg = loginSessionPackage(snap);
            return consentCheckboxIn(snap,
                    pkg.isEmpty() ? snap.rootPackage : pkg);
        }
        Node best = null;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n)
                    || !loginSessionAdoptable(snap, n.pkg, true)) continue;
            String label = n.label().toLowerCase(Locale.ROOT);
            boolean consentText = label.contains("menyetujui")
                    && (label.contains("perjanjian")
                            || label.contains("kebijakan privasi"));
            boolean checkLike = n.checkable
                    || n.className.toLowerCase(Locale.ROOT).contains("checkbox")
                    || n.className.toLowerCase(Locale.ROOT).contains("switch");
            if (consentText && checkLike) return n;
            if (best == null && consentText) {
                best = n;
            }
        }
        return best;
    }

    private Node consentCheckboxIn(Snapshot snap, String pkg) {
        Node fallback = null;
        for (Node n : snap.nodes) {
            if (!packageNode(snap, n, pkg)) continue;
            String label = n.label().toLowerCase(Locale.ROOT);
            boolean consentText = label.contains("menyetujui")
                    && (label.contains("perjanjian")
                            || label.contains("kebijakan privasi"));
            if (consentText && (n.checkable
                    || n.className.toLowerCase(Locale.ROOT).contains("checkbox")
                    || n.className.toLowerCase(Locale.ROOT).contains("switch"))) {
                return n;
            }
            if (consentText && fallback == null) fallback = n;
        }
        return fallback;
    }

    private boolean consentTextPresent(Snapshot snap) {
        if (!job2ExactLoginContext()) {
            String pkg = loginSessionPackage(snap);
            String use = pkg.isEmpty() ? snap.rootPackage : pkg;
            return containsInPackageNodes(snap, use, "menyetujui")
                    && (containsInPackageNodes(snap, use, "Perjanjian Pengguna")
                            || containsInPackageNodes(snap, use,
                                    "Kebijakan Privasi"));
        }
        boolean agree = false;
        boolean terms = false;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n)
                    || !loginSessionAdoptable(snap, n.pkg, true)) continue;
            String label = n.label().toLowerCase(Locale.ROOT);
            if (label.contains("menyetujui")) agree = true;
            if (label.contains("perjanjian pengguna")
                    || label.contains("kebijakan privasi")) terms = true;
        }
        return agree && terms;
    }

    /**
     * Bukti beranda VMOS lintas root dalam sesi clone exact. Sapaan
     * "Senang bertemu denganmu" (bukti cloud VMOSCloud15) adalah
     * bukti kuat; selain itu perlu dua penanda home berbeda. Di luar
     * konteks exact hanya node root yang dinilai, agar home clone
     * lama tidak diadopsi saat masih mencari grid.
     */
    private boolean nodeOnScreen(Snapshot snap, Node n) {
        return n != null && !n.bounds.isEmpty()
                && n.bounds.right > 0 && n.bounds.bottom > 0
                && n.bounds.left < snap.screenW
                && n.bounds.top < snap.screenH;
    }

    /**
     * Node judul daftar perangkat VMOS ("Semua Perangkat (0)")
     * dalam sesi clone exact. Root dapat host Clone App karena
     * virtualisasi; package asing/sistem dan node tak terlihat/
     * di luar layar/keyboard tetap ditolak. Di luar konteks exact
     * hanya root yang dinilai agar halaman clone lama tidak
     * diadopsi saat masih mencari grid.
     */
    private Node deviceListMarkerNode(Snapshot snap) {
        if (job != 2) return null;
        for (Node n : snap.nodes) {
            if (!n.visible || n.editable || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || !nodeOnScreen(snap, n)) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : snap.rootPackage.equals(n.pkg);
            if (!adoptable) continue;
            boolean sessionNode = n.pkg.equals(snap.rootPackage)
                    || isKnownOrBoundCloneHost(snap, n.pkg)
                    || (!j2VmPackage.isEmpty()
                            && j2VmPackage.equals(n.pkg))
                    || n.pkg.equals(snap.activePackage)
                    || n.pkg.equals(snap.focusedPackage)
                    || snapshotWindowActive(snap, n.windowIndex)
                    || snapshotWindowFocused(snap, n.windowIndex);
            if (sessionNode
                    && (CloneLogic.vmosDeviceListMarkerText(n.text)
                            || CloneLogic.vmosDeviceListMarkerText(n.desc))) {
                return n;
            }
        }
        return null;
    }

    private boolean deviceListMarkerPresent(Snapshot snap) {
        return deviceListMarkerNode(snap) != null;
    }

    private boolean homeEvidence(Snapshot snap) {
        if (job != 2) return false;
        boolean greeting = false;
        java.util.TreeSet<String> markers = new java.util.TreeSet<>();
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || n.bounds.right <= 0 || n.bounds.bottom <= 0
                    || n.bounds.left >= snap.screenW
                    || n.bounds.top >= snap.screenH) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : snap.rootPackage.equals(n.pkg);
            if (!adoptable) continue;
            if (CloneLogic.vmosHomeGreetingText(n.text)
                    || CloneLogic.vmosHomeGreetingText(n.desc)) {
                greeting = true;
            }
            if (CloneLogic.vmosHomeMarkerText(n.text)) {
                markers.add(n.text.trim().toLowerCase(Locale.ROOT));
            }
            if (CloneLogic.vmosHomeMarkerText(n.desc)) {
                markers.add(n.desc.trim().toLowerCase(Locale.ROOT));
            }
        }
        Node email = emailField(snap);
        Node password = passwordField(snap);
        boolean authField = (email != null
                && CloneLogic.authFieldBlocksHome(email.visible,
                        email.enabled, nodeOnScreen(snap, email)))
                || (password != null
                        && CloneLogic.authFieldBlocksHome(password.visible,
                                password.enabled,
                                nodeOnScreen(snap, password)));
        return CloneLogic.vmosHomeEvidence(greeting, markers.size(),
                authField, false);
    }

    private int homeMarkerCount(Snapshot snap) {
        return homeEvidence(snap) ? 2 : 0;
    }

    /**
     * Keputusan home-selesai dari keadaan nyata snapshot. Captcha
     * yang masih tampil menolak selesai; teks error lama tidak
     * menolak home sesudah submit/captcha lewat.
     */
    /**
     * Bukti sukses historis nomor ini untuk pasangan email run ini:
     * latch run atau bukti persisten Store yang selamat dari
     * penimpaan Menunggu/Dikerjakan/Gagal oleh recheck gagal (akar
     * cloud 2.0.74). Dismiss promo bukan bukti historis: promo
     * close-only yang ditutup tanpa riwayat Selesai tidak boleh
     * mengubah halaman UNKNOWN menetap menjadi selesai palsu.
     */
    private boolean j2HistoricalCompleted() {
        return CloneLogic.historicalCompletedEvidence(
                j2PreviouslyCompleted.contains(j2Current),
                store.job2PreviouslyCompleted(j2Current, runEmail()));
    }

    private int homeCompletion(Snapshot snap) {
        CloneLogic.Page page = classify(snap);
        boolean authPage = page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD;
        return CloneLogic.homeCompletionDecision(
                job2ExactLoginContext() && packageMatches(snap),
                homeEvidence(snap), hasCaptcha(snap), authPage,
                page == CloneLogic.Page.CLONE_MAIN,
                j2EmailSubmitted, j2PasswordSubmitted,
                displayedEmailMatches(snap), j2HomeApproved,
                j2HistoricalCompleted(),
                CloneLogic.validEmail(runEmail())
                        && !displayedOtherEmail(snap),
                deviceListMarkerPresent(snap));
    }

    /**
     * Halaman akun VMOS exact-email (cloud 2.0.81 VMOSCloud16):
     * email pasangan tampil exact non-editable dan penanda akun
     * berada se-jendela foreground/root. Package akun boleh beda
     * dari package login terikat; transisi sel exact + email exact
     * adalah bukti sesi nomor ini. Jendela basi tidak diadopsi.
     */
    private boolean accountSessionEvidence(Snapshot snap) {
        boolean exact = job2ExactLoginContext();
        String email = runEmail();
        boolean pairing = CloneLogic.validEmail(email);
        boolean exactEmail = false;
        boolean exactEmailEditable = false;
        boolean marker = false;
        boolean otherEmail = false;
        boolean emailForeground = false;
        int emailWindow = -1;
        if (exact && pairing) {
            for (Node n : snap.nodes) {
                if (!n.visible || n.bounds.isEmpty()
                        || snap.isKeyboardNode(n) || !nodeOnScreen(snap, n)
                        || getPackageName().equals(n.pkg)
                        || isSystemPackage(n.pkg)
                        || !loginSessionAdoptable(snap, n.pkg, true)) continue;
                boolean foreground = n.pkg.equals(snap.rootPackage)
                        || n.pkg.equals(snap.activePackage)
                        || n.pkg.equals(snap.focusedPackage)
                        || snapshotWindowActive(snap, n.windowIndex)
                        || snapshotWindowFocused(snap, n.windowIndex);
                if (!n.editable && CloneLogic.emailTextMatches(
                        n.label(), email)) {
                    // Jendela akun guest dalam virtualisasi sering
                    // kalah foreground oleh host/panel (cloud 2.0.82
                    // Milik Saya16 stuck): foreground bukan syarat
                    // bila transisi sel exact + email exact + penanda
                    // se-jendela + tanpa blocker. Package tetap wajib
                    // adoptable sesi exact, bukan asing/sistem.
                    exactEmail = true;
                    emailWindow = n.windowIndex;
                    emailForeground = foreground;
                } else if (n.editable && CloneLogic.emailTextMatches(
                        n.label(), email)) {
                    exactEmailEditable = true;
                } else if (!n.editable && CloneLogic.validEmail(n.label())) {
                    otherEmail = true;
                }
            }
            if (exactEmail) {
                for (Node n : snap.nodes) {
                    if (n.windowIndex == emailWindow && n.visible
                            && nodeOnScreen(snap, n)
                            && (CloneLogic.vmosAccountMarkerText(n.text)
                                    || CloneLogic.vmosAccountMarkerText(n.desc))) {
                        marker = true;
                        break;
                    }
                }
            }
        }
        CloneLogic.Page page = classify(snap);
        Node emailField = emailField(snap);
        Node passwordField = passwordField(snap);
        boolean authVisible = page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD
                || (emailField != null && emailField.visible
                        && emailField.enabled
                        && nodeOnScreen(snap, emailField))
                || (passwordField != null && passwordField.visible
                        && passwordField.enabled
                        && nodeOnScreen(snap, passwordField));
        boolean grid = page == CloneLogic.Page.CLONE_MAIN;
        boolean captcha = hasCaptcha(snap);
        boolean error = hasLoginError(snap);
        boolean result = CloneLogic.vmosAccountSessionEvidence(exact,
                exactEmail, marker, authVisible, grid, captcha, error,
                otherEmail);
        // Reason-code aman (tanpa teks node/email/password), sekali
        // per signature, hanya saat kandidat akun masuk akal.
        if (exact && (exactEmail || exactEmailEditable || marker)) {
            String line = "[akun] page=" + page.name()
                    + " stage=" + stage
                    + " exact=" + (exact ? 1 : 0)
                    + " pairing=" + (pairing ? 1 : 0)
                    + " emailExact=" + (exactEmail ? 1 : 0)
                    + " emailEditable=" + (exactEmailEditable ? 1 : 0)
                    + " marker=" + (marker ? 1 : 0)
                    + " foreground=" + (emailForeground ? 1 : 0)
                    + " root=" + promoPackageKind(snap, snap.rootPackage)
                    + " active=" + promoPackageKind(snap, snap.activePackage)
                    + " focused=" + promoPackageKind(snap, snap.focusedPackage)
                    + " windows=" + snap.candidateWindowCount + "/"
                    + snap.windowCount + " nodes=" + snap.nodes.size()
                    + " auth=" + (authVisible ? 1 : 0)
                    + " grid=" + (grid ? 1 : 0)
                    + " captcha=" + (captcha ? 1 : 0)
                    + " error=" + (error ? 1 : 0)
                    + " otherEmail=" + (otherEmail ? 1 : 0)
                    + " decision=" + (result ? 1 : 0);
            if (!line.equals(lastAccountDiagnosticSignature)) {
                lastAccountDiagnosticSignature = line;
                android.util.Log.i("TsumaAkun", line);
                safeLog(line);
            }
        }
        return result;
    }

    /** Catat nomor ini selesai dari bukti home/akun exact, lalu lanjut. */
    private boolean completeJob2FromHome(Snapshot snap, String reason) {
        if (accountSessionEvidence(snap)) {
            return completeJob2AlreadyLoggedIn(snap,
                    "halaman akun VMOS beremail pasangan exact dalam "
                            + "sesi clone exact (" + reason + ")");
        }
        if (homeCompletion(snap) != CloneLogic.HOME_COMPLETION_DONE) {
            return false;
        }
        return completeJob2AlreadyLoggedIn(snap,
                "beranda VMOS dalam sesi clone exact (" + reason + ")");
    }

    private boolean completeJob2AlreadyLoggedIn(Snapshot snap,
                                                String evidence) {
        if (waiting) clearWaitingState();
        rememberVmPackage(snap);
        j2PendingApproval = "";
        j2UnknownLoggedInSignature = "";
        j2UnknownLoggedInTicks = 0;
        j2UnknownLoggedInFirstSeenAt = 0L;
        j2PromoDismissedFor = -1;
        j2PromoDismissedAt = 0L;
        store.markCloneNumber("Pekerjaan 2", j2Current, true);
        store.setJob2Status(j2Current, "Selesai");
        markProgress();
        logStatus("VMOSCloud" + j2Current + " sudah masuk, anata.");
        store.addHistory(2, "VMOSCloud" + j2Current + " sudah masuk.");
        store.addLog("VMOSCloud" + j2Current
                + " diakui sudah masuk dari " + evidence
                + "; bukan error/skip.");
        nextJob2Number();
        PanelService.refresh(this);
        return true;
    }

    /**
     * Sudah-login yang halamannya UNKNOWN/OTHER_APP: beranda
     * WebView/canvas tanpa teks aksesibilitas atau Magic Box
     * ber-root host tidak punya sapaan/penanda home. Keputusan murni
     * CloneLogic yang menjaga exactness; di sini snapshot dibedakan
     * root guest terikat vs host, konten terlihat, auth basi tak
     * tampil vs auth tampil, grid/halaman host, dialog/error/
     * captcha, dan email lain. Return true berarti kandidat sedang
     * ditunggu menetap atau sudah selesai, jadi timeout/recovery
     * generik tidak boleh mengambil alih.
     */
    private static boolean resIdEndsWith(Node n, String name) {
        return n != null && n.resId != null
                && (n.resId.equals(name)
                        || n.resId.endsWith("/" + name)
                        || n.resId.endsWith(":" + name));
    }

    private static int[] boundsArray(Node n) {
        return n == null ? null : new int[]{n.bounds.left, n.bounds.top,
                n.bounds.right, n.bounds.bottom};
    }

    /** 0 operate, 1 image, 2 pager, 3 close; -1 bukan id promo. */
    private static int promoIdKind(Node n) {
        if (resIdEndsWith(n, "operate_container")) return 0;
        if (resIdEndsWith(n, "activity_img")) return 1;
        // Varian id tombol tutup popup image-only; geometri, teks
        // kosong, sesi exact, dan blocker tetap wajib membuktikan
        // ini promo, id semata tidak pernah cukup untuk mengetuk.
        if (resIdEndsWith(n, "close_activity")
                || resIdEndsWith(n, "iv_close_activity")
                || resIdEndsWith(n, "iv_close")
                || resIdEndsWith(n, "img_close")
                || resIdEndsWith(n, "btn_close")
                || resIdEndsWith(n, "close_btn")
                || resIdEndsWith(n, "close_button")) return 3;
        if (resIdEndsWith(n, "viewPager")) return 2;
        return -1;
    }

    private static boolean partitionHasPromoIds(Snapshot partition) {
        if (partition == null) return false;
        for (Node n : partition.nodes) {
            if (promoIdKind(n) >= 0) return true;
        }
        return false;
    }

    private boolean promoIdsPresent(Snapshot snap) {
        for (Node n : snap.nodes) {
            if (promoIdKind(n) >= 0) return true;
        }
        return false;
    }

    /**
     * Popup promo image-only di tengah tahap login exact (cloud
     * 2.0.85 rentang 39: kreatif Exclusive Rewards/Join Now tanpa
     * node teks sesudah fill-email exact/close-kb, stuck tidak
     * selesai dan tidak lanjut 40). Jalur promo already-login lama
     * hanya dinilai sebelum submit, jadi popup sesudah email exact
     * tidak pernah ditutup/diverifikasi. Di sini struktur penuh
     * operate/image/pager/close, rewards tanpa pager (wadah/gambar
     * besar + close bawah-tengah/kanan-atas), gambar besar generik
     * + close, dan close-only dinilai sama; keputusan tahap di
     * CloneLogic.promoStageDecision: sebelum MASUK dismiss tepat
     * sekali lalu tahap asal lanjut tanpa refill/submit ulang,
     * sesudah MASUK halaman berubah adalah sukses lanjut nomor
     * berikutnya tanpa dismiss/refill/MASUK ulang.
     */
    private boolean tickJob2StagePromo(Snapshot snap, int gen,
                                       CloneLogic.Page page) {
        boolean stageAllowed = S2_CLOSE_KB_EMAIL.equals(stage)
                || S2_PASTE_EMAIL.equals(stage)
                || S2_WAIT_PASS.equals(stage)
                || S2_FILL_PASS.equals(stage)
                || S2_PASTE_PASS.equals(stage)
                || S2_CLOSE_KB_PASS.equals(stage)
                || S2_VERIFY_LOGIN.equals(stage)
                || (S2_WAIT_LOGIN.equals(stage)
                        && (j2EmailSubmitted || j2PasswordSubmitted));
        boolean emailEvidence = j2EmailExactVerified
                || j2EmailSubmitted || j2PasswordSubmitted;
        String targetEmail = runEmail();
        if (job != 2 || !stageAllowed || !emailEvidence
                || !job2ExactLoginContext()
                || !CloneLogic.validEmail(targetEmail)) {
            return false;
        }
        Node operate = null;
        Node image = null;
        Node pager = null;
        Node largeImage = null;
        java.util.List<Node> closes = new ArrayList<>();
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n) || !nodeOnScreen(snap, n)
                    || getPackageName().equals(n.pkg)
                    || isSystemPackage(n.pkg)
                    || !loginSessionAdoptable(snap, n.pkg, true)) {
                continue;
            }
            boolean sessionNode = n.pkg.equals(snap.rootPackage)
                    || isKnownOrBoundCloneHost(snap, n.pkg)
                    || (!j2VmPackage.isEmpty()
                            && j2VmPackage.equals(n.pkg))
                    || n.pkg.equals(snap.activePackage)
                    || n.pkg.equals(snap.focusedPackage)
                    || snapshotWindowActive(snap, n.windowIndex)
                    || snapshotWindowFocused(snap, n.windowIndex);
            if (!sessionNode) continue;
            int kind = promoIdKind(n);
            if (kind == 3 && n.enabled) {
                closes.add(n);
            } else if (kind == 0 && operate == null) {
                operate = n;
            } else if (kind == 1 && image == null) {
                image = n;
            } else if (kind == 2 && pager == null) {
                pager = n;
            } else if (kind < 0 && n.label().trim().isEmpty()
                    && (n.className.endsWith("ImageView")
                            || n.className.endsWith("WebView"))
                    && n.bounds.width() >= snap.screenW / 2
                    && n.bounds.height() >= snap.screenH / 3
                    && (largeImage == null
                            || n.bounds.width() * n.bounds.height()
                                    > largeImage.bounds.width()
                                            * largeImage.bounds.height())) {
                largeImage = n;
            }
        }
        // Tepat satu close yang dinilai: close jendela aktif/fokus
        // menang atas close basi jendela lain; ambigu tidak ditebak.
        Node close = null;
        for (Node candidate : closes) {
            if (snapshotWindowActive(snap, candidate.windowIndex)
                    || snapshotWindowFocused(snap, candidate.windowIndex)) {
                if (close != null) return false;
                close = candidate;
            }
        }
        if (close == null) {
            if (closes.size() != 1) return false;
            close = closes.get(0);
        }
        int promoWindow = close.windowIndex;
        if (operate != null && (operate.windowIndex != promoWindow
                || !operate.pkg.equals(close.pkg))) operate = null;
        if (image != null && (image.windowIndex != promoWindow
                || !image.pkg.equals(close.pkg))) image = null;
        if (pager != null && (pager.windowIndex != promoWindow
                || !pager.pkg.equals(close.pkg))) pager = null;
        if (largeImage != null
                && (largeImage.windowIndex != promoWindow
                        || !largeImage.pkg.equals(close.pkg))) {
            largeImage = null;
        }
        Node rewardsImage = image != null ? image : largeImage;
        boolean fullStructure = operate != null && image != null
                && pager != null
                && CloneLogic.promoActivityStructureEvidence(
                        snap.screenW, snap.screenH,
                        boundsArray(operate), boundsArray(image),
                        boundsArray(pager), boundsArray(close));
        boolean rewardsStructure = !fullStructure
                && CloneLogic.promoRewardsStructureEvidence(
                        snap.screenW, snap.screenH,
                        boundsArray(operate), boundsArray(rewardsImage),
                        boundsArray(close));
        boolean closeOnly = !fullStructure && !rewardsStructure
                && operate == null && image == null && pager == null
                && largeImage == null
                && (snapshotWindowActive(snap, promoWindow)
                        || snapshotWindowFocused(snap, promoWindow)
                        || close.pkg.equals(snap.rootPackage)
                        || close.pkg.equals(snap.activePackage)
                        || close.pkg.equals(snap.focusedPackage))
                && CloneLogic.promoCloseOnlyStructureEvidence(
                        snap.screenW, snap.screenH, boundsArray(close),
                        0, 0, 0, 1, 1, 1);
        if (!fullStructure && !rewardsStructure && !closeOnly) {
            j2PromoStageSignature = "";
            j2PromoStageTicks = 0;
            j2PromoStageFirstSeenAt = 0L;
            return false;
        }
        boolean textEmpty = true;
        boolean gridScoped = false;
        boolean captchaScoped = false;
        boolean errorScoped = false;
        boolean foreignScoped = false;
        boolean otherEmailScoped = false;
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n) || !nodeOnScreen(snap, n)
                    || !loginSessionAdoptable(snap, n.pkg, true)) {
                continue;
            }
            if (n.windowIndex == promoWindow
                    && close.pkg.equals(n.pkg)
                    && (CloneLogic.promoTextBlocksDismiss(n.text)
                            || CloneLogic.promoTextBlocksDismiss(n.desc))) {
                textEmpty = false;
            }
            if (!CloneLogic.promoBlockerInScope(n.windowIndex,
                    promoWindow,
                    snapshotWindowActive(snap, n.windowIndex),
                    snapshotWindowFocused(snap, n.windowIndex))) {
                continue;
            }
            String label = n.label().trim();
            if (isKnownOrBoundCloneHost(snap, n.pkg)
                    && (CloneLogic.isBasicLabel(label)
                            || CloneLogic.parseCloneNumber(label) != null
                            || label.equalsIgnoreCase("Clone App")
                            || label.equalsIgnoreCase("Tambah clone"))) {
                gridScoped = true;
            }
            if (CloneLogic.captchaText(n.text)
                    || CloneLogic.captchaText(n.desc)) {
                captchaScoped = true;
            } else if (CloneLogic.loginErrorText(n.text)
                    || CloneLogic.loginErrorText(n.desc)
                    || CloneLogic.verificationCodePromptText(n.text)
                    || CloneLogic.verificationCodePromptText(n.desc)) {
                errorScoped = true;
            }
            if (label.equalsIgnoreCase("Batal")
                    || label.equalsIgnoreCase("Izinkan")
                    || label.equalsIgnoreCase("Setuju")
                    || label.equalsIgnoreCase("Tolak")
                    || label.equalsIgnoreCase("Beri Ulasan")
                    || label.equalsIgnoreCase("Rate now")) {
                foreignScoped = true;
            }
            if (!n.editable && CloneLogic.validEmail(label)
                    && !CloneLogic.emailTextMatches(label, targetEmail)) {
                otherEmailScoped = true;
            }
        }
        String structureKind = fullStructure ? "full"
                : rewardsStructure ? "rewards" : "close-only";
        String signature = stage + "|" + structureKind + "|"
                + promoPackageKind(snap, close.pkg);
        long now = System.currentTimeMillis();
        if (!signature.equals(j2PromoStageSignature)) {
            j2PromoStageSignature = signature;
            j2PromoStageTicks = 1;
            j2PromoStageFirstSeenAt = now;
        } else {
            j2PromoStageTicks++;
        }
        boolean alreadyDismissed = j2PromoDismissedFor == j2Current;
        boolean stillAuth = page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD;
        int decision = CloneLogic.promoStageDecision(
                j2PasswordSubmitted, true, true, true, textEmpty,
                stillAuth, gridScoped, captchaScoped, errorScoped,
                foreignScoped, otherEmailScoped, alreadyDismissed,
                j2PromoStageTicks, now - j2PromoStageFirstSeenAt,
                alreadyDismissed ? now - j2PromoDismissedAt : 0L);
        String promoLog = "[promo-stage] stage=" + stage
                + " page=" + page.name()
                + " structure=" + structureKind
                + " root=" + promoPackageKind(snap, snap.rootPackage)
                + " closePkg=" + promoPackageKind(snap, close.pkg)
                + " textEmpty=" + (textEmpty ? 1 : 0)
                + " stillAuth=" + (stillAuth ? 1 : 0)
                + " grid=" + (gridScoped ? 1 : 0)
                + " captcha=" + (captchaScoped ? 1 : 0)
                + " error=" + (errorScoped ? 1 : 0)
                + " foreign=" + (foreignScoped ? 1 : 0)
                + " otherEmail=" + (otherEmailScoped ? 1 : 0)
                + " dismissed=" + (alreadyDismissed ? 1 : 0)
                + " decision=" + decision;
        logPromoDiagnostic(promoLog,
                promoLog + " ticks=" + j2PromoStageTicks);
        if (decision == CloneLogic.PROMO_STAGE_WAIT) {
            status("Ada popup promo di VMOSCloud" + j2Current
                    + ", anata. Aku pastikan menetap dulu ya.");
            extendDeadline(8000);
            return true;
        }
        if (decision == CloneLogic.PROMO_STAGE_DISMISS) {
            status("Aku tutup popup promo VMOSCloud" + j2Current
                    + " sekali ya, anata, lalu lanjut tahap ini.");
            if (tapNode(close, gen)) {
                j2PromoDismissedFor = j2Current;
                j2PromoDismissedAt = now;
                j2PromoDismissRejects = 0;
                store.addLog("Popup promo VMOSCloud" + j2Current
                        + " ditutup sekali di tahap " + stage
                        + "; lanjut halaman bawah tanpa refill/"
                        + "submit ulang.");
                extendDeadline(15000);
            } else {
                j2PromoDismissRejects++;
                if (CloneLogic.promoDismissRejectDecision(
                        j2PromoDismissRejects)
                        == CloneLogic.PROMO_DISMISS_WAITING) {
                    enterWaiting(WAIT_GENERIC,
                            "Ketukan tutup popup promo VMOSCloud"
                                    + j2Current + " ditolak sistem "
                                    + "berulang kali, anata. Aku tidak "
                                    + "mengisi atau menekan apa pun "
                                    + "lagi; periksa layarnya ya, lalu "
                                    + "ketuk Lanjut.",
                            "", 0, 0);
                } else {
                    waitMs(700);
                }
            }
            return true;
        }
        if (decision == CloneLogic.PROMO_STAGE_SUCCESS) {
            rememberVmPackage(snap);
            j2ReopenVerify = false;
            store.markCloneNumber("Pekerjaan 2", j2Current, true);
            store.setJob2Status(j2Current, "Selesai");
            markProgress();
            logStatus("VMOSCloud" + j2Current + " berhasil masuk, anata.");
            store.addHistory(2, "VMOSCloud" + j2Current + " selesai masuk.");
            store.addLog("Popup promo image-only VMOSCloud" + j2Current
                    + " sesudah MASUK adalah halaman berubah; "
                    + "selesai tanpa dismiss/refill/MASUK ulang.");
            nextJob2Number();
            return true;
        }
        return false;
    }

    private static boolean snapshotWindowActive(Snapshot snap, int index) {
        return index >= 0 && index < snap.windowActive.size()
                && Boolean.TRUE.equals(snap.windowActive.get(index));
    }

    private static boolean snapshotWindowFocused(Snapshot snap, int index) {
        return index >= 0 && index < snap.windowFocused.size()
                && Boolean.TRUE.equals(snap.windowFocused.get(index));
    }

    private String promoPackageKind(Snapshot snap, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "none";
        if (isKnownOrBoundCloneHost(snap, pkg)) return "host";
        if (!j2VmPackage.isEmpty() && j2VmPackage.equals(pkg)) {
            return "guest-bound";
        }
        if (getPackageName().equals(pkg)) return "own";
        if (isSystemPackage(pkg)) return "system";
        return "guest-other";
    }

    /**
     * Log reason-code promo aman: hanya page/jenis package/count id/
     * flag keputusan. Tidak ada teks node, email, atau password.
     */
    private void logPromoDiagnostic(String signature, String line) {
        if (signature.equals(lastPromoDiagnosticSignature)) return;
        lastPromoDiagnosticSignature = signature;
        android.util.Log.i("TsumaPromo", line);
        safeLog(line);
    }

    private boolean tickAlreadyLoggedInUnknownPage(
            Snapshot snap, int gen, CloneLogic.Page page) {
        if (page != CloneLogic.Page.UNKNOWN
                && page != CloneLogic.Page.OTHER_APP) {
            j2UnknownLoggedInSignature = "";
            j2UnknownLoggedInTicks = 0;
            j2UnknownLoggedInFirstSeenAt = 0L;
            return false;
        }
        boolean rootHost = isKnownOrBoundCloneHost(
                snap, snap.rootPackage);
        boolean rootBoundGuest = !j2VmPackage.isEmpty()
                && j2VmPackage.equals(snap.rootPackage);
        Node deviceMarkerNode = deviceListMarkerNode(snap);
        boolean deviceListMarker = deviceMarkerNode != null;
        int deviceWindowIndex = deviceListMarker
                ? deviceMarkerNode.windowIndex : -1;
        boolean deviceForeground = deviceListMarker
                && (snapshotWindowActive(snap, deviceWindowIndex)
                        || snapshotWindowFocused(snap, deviceWindowIndex)
                        || deviceMarkerNode.pkg.equals(snap.activePackage)
                        || deviceMarkerNode.pkg.equals(snap.focusedPackage));
        boolean visibleContent = false;
        boolean postLoginMarker = false;
        boolean hostPage = false;
        boolean otherEmail = false;
        Node promoOperate = null;
        Node promoImage = null;
        Node promoPager = null;
        Node promoClose = null;
        String targetEmail = runEmail();
        int[] promoRawCounts = new int[4];
        int[] promoVisibleCounts = new int[4];
        int[] promoEnabledCounts = new int[4];
        for (Node n : snap.nodes) {
            int kind = promoIdKind(n);
            if (kind < 0) continue;
            promoRawCounts[kind]++;
            if (n.visible && !n.bounds.isEmpty()
                    && nodeOnScreen(snap, n)) promoVisibleCounts[kind]++;
            if (n.enabled) promoEnabledCounts[kind]++;
        }
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || !nodeOnScreen(snap, n)) continue;
            boolean adoptable = loginSessionAdoptable(
                    snap, n.pkg, true);
            if (!adoptable) continue;
            // Konten/penanda/email hanya dari root, host, guest
            // terikat, atau jendela guest aktif; jendela asing basi
            // dalam snapshot gabungan tidak membuktikan sesi ini.
            boolean sessionNode = n.pkg.equals(snap.rootPackage)
                    || isKnownOrBoundCloneHost(snap, n.pkg)
                    || (!j2VmPackage.isEmpty()
                            && j2VmPackage.equals(n.pkg))
                    || n.pkg.equals(snap.activePackage)
                    || n.pkg.equals(snap.focusedPackage)
                    || (promoIdKind(n) >= 0
                            && (snapshotWindowActive(snap, n.windowIndex)
                                    || snapshotWindowFocused(
                                            snap, n.windowIndex)));
            if (!sessionNode) continue;
            String label = n.label().trim();
            boolean largeContent = n.bounds.width() >= snap.screenW / 2
                    && n.bounds.height() >= snap.screenH / 3;
            if (!label.isEmpty() || largeContent) {
                visibleContent = true;
            }
            if (CloneLogic.vmosPostLoginMarkerText(n.text)
                    || CloneLogic.vmosPostLoginMarkerText(n.desc)) {
                postLoginMarker = true;
            }
            if (!n.editable && CloneLogic.validEmail(label)
                    && !CloneLogic.emailTextMatches(label, targetEmail)) {
                otherEmail = true;
            }
            // Dialog promo image-only ber-root host/guest terikat:
            // id struktur exact, dinilai geometri+makna di CloneLogic.
            // Container/gambar/pager tidak wajib enabled (dapat false
            // di virtualisasi); hanya close yang wajib enabled agar
            // ketukan tutup aman.
            if (n.pkg.equals(snap.rootPackage)
                    || isKnownOrBoundCloneHost(snap, n.pkg)
                    || (!j2VmPackage.isEmpty()
                            && j2VmPackage.equals(n.pkg))
                    || snapshotWindowActive(snap, n.windowIndex)
                    || snapshotWindowFocused(snap, n.windowIndex)) {
                if (promoOperate == null
                        && resIdEndsWith(n, "operate_container")) {
                    promoOperate = n;
                } else if (promoImage == null
                        && resIdEndsWith(n, "activity_img")) {
                    promoImage = n;
                } else if (promoClose == null && n.enabled
                        && resIdEndsWith(n, "close_activity")) {
                    promoClose = n;
                } else if (promoPager == null
                        && (resIdEndsWith(n, "viewPager")
                                || n.className.endsWith("ViewPager")
                                || n.className.endsWith("RecyclerView"))
                        && n.bounds.width() >= snap.screenW / 2
                        && n.bounds.height() >= snap.screenH / 3) {
                    promoPager = n;
                }
            }
            if (isKnownOrBoundCloneHost(snap, n.pkg)) {
                boolean bottom = n.bounds.centerY()
                        >= snap.screenH * 0.82f;
                if (CloneLogic.isBasicLabel(label)
                        || CloneLogic.parseCloneNumber(label) != null
                        || label.equalsIgnoreCase("Clone App")
                        || label.equalsIgnoreCase("Tambah clone")
                        || label.equalsIgnoreCase("Pilih APP")
                        || label.equalsIgnoreCase("Ubah nama/ikon")
                        || label.equalsIgnoreCase("Tema saya")
                        || label.equalsIgnoreCase("Pengaturan")
                        || label.equalsIgnoreCase("Pusat permainan")
                        || label.equalsIgnoreCase("Akun saya")
                        || (bottom && (label.equalsIgnoreCase("Clone")
                                || label.equalsIgnoreCase("Saya")
                                || label.equalsIgnoreCase("Temukan")
                                || label.equalsIgnoreCase("Alat")))) {
                    hostPage = true;
                }
            }
        }
        Node email = emailField(snap);
        Node password = passwordField(snap);
        Node emailButton = emailSubmitButton(snap);
        Node passwordButton = passwordSubmitButton(snap);
        boolean authVisible =
                (email != null && CloneLogic.authFieldBlocksHome(
                        email.visible, email.enabled,
                        nodeOnScreen(snap, email)))
                || (password != null && CloneLogic.authFieldBlocksHome(
                        password.visible, password.enabled,
                        nodeOnScreen(snap, password)))
                || (emailButton != null && emailButton.visible
                        && emailButton.enabled
                        && nodeOnScreen(snap, emailButton))
                || (passwordButton != null && passwordButton.visible
                        && passwordButton.enabled
                        && nodeOnScreen(snap, passwordButton));
        boolean promoSameWindow = promoOperate != null
                && promoImage != null && promoPager != null
                && promoClose != null
                && promoOperate.pkg.equals(promoImage.pkg)
                && promoOperate.pkg.equals(promoPager.pkg)
                && promoOperate.pkg.equals(promoClose.pkg)
                && promoOperate.windowIndex == promoImage.windowIndex
                && promoOperate.windowIndex == promoPager.windowIndex
                && promoOperate.windowIndex == promoClose.windowIndex;
        boolean promoStructure = promoSameWindow
                && CloneLogic.promoActivityStructureEvidence(
                        snap.screenW, snap.screenH,
                        boundsArray(promoOperate), boundsArray(promoImage),
                        boundsArray(promoPager), boundsArray(promoClose));
        int promoWindowIndex = promoOperate != null
                ? promoOperate.windowIndex
                : promoClose == null ? -1 : promoClose.windowIndex;
        boolean promoWindowActive = snapshotWindowActive(
                snap, promoWindowIndex);
        boolean promoWindowFocused = snapshotWindowFocused(
                snap, promoWindowIndex);
        // Cloud 2.0.76 close-only: operate/image/pager hilang dari
        // pohon aksesibilitas, hanya close_activity host visible/
        // enabled. Ini bukti terpisah, bukan struktur penuh.
        boolean promoCloseOnly = !promoStructure && promoClose != null
                && rootHost
                && promoClose.pkg.equals(snap.rootPackage)
                && isKnownOrBoundCloneHost(snap, promoClose.pkg)
                && (promoWindowActive || promoWindowFocused)
                && CloneLogic.promoCloseOnlyStructureEvidence(
                        snap.screenW, snap.screenH,
                        boundsArray(promoClose),
                        promoRawCounts[0], promoRawCounts[1],
                        promoRawCounts[2], promoRawCounts[3],
                        promoVisibleCounts[3], promoEnabledCounts[3]);
        Node promoTextAnchor = promoStructure ? promoOperate
                : promoCloseOnly ? promoClose : null;
        boolean promoTextEmpty = promoTextAnchor != null;
        if (promoTextAnchor != null) {
            for (Node n : snap.nodes) {
                if (n.visible && !n.bounds.isEmpty()
                        && promoTextAnchor.pkg.equals(n.pkg)
                        && n.windowIndex == promoTextAnchor.windowIndex
                        && (CloneLogic.promoTextBlocksDismiss(n.text)
                                || CloneLogic.promoTextBlocksDismiss(
                                        n.desc))) {
                    promoTextEmpty = false;
                    break;
                }
            }
        }
        // Blocker promo hanya dari jendela promo/foreground. Grid,
        // auth, captcha, error, dialog, atau email lain dari jendela
        // basi tidak aktif di snapshot gabungan tidak menolak promo.
        boolean authScoped = false;
        boolean hostPageScoped = false;
        boolean captchaScoped = false;
        boolean loginErrorScoped = false;
        boolean foreignDialogScoped = false;
        boolean otherEmailScoped = false;
        if (promoStructure || promoCloseOnly) {
            for (Node n : snap.nodes) {
                if (!n.visible || n.bounds.isEmpty()
                        || snap.isKeyboardNode(n)
                        || !nodeOnScreen(snap, n)
                        || !CloneLogic.promoBlockerInScope(
                                n.windowIndex, promoWindowIndex,
                                snapshotWindowActive(snap, n.windowIndex),
                                snapshotWindowFocused(snap, n.windowIndex))
                        || !loginSessionAdoptable(snap, n.pkg, true)) {
                    continue;
                }
                String label = n.label().trim();
                if (n.enabled && (n.password
                        || resIdEndsWith(n, "et_email")
                        || resIdEndsWith(n, "et_password")
                        || label.equalsIgnoreCase("MASUK")
                        || label.equalsIgnoreCase("MASUK / DAFTAR"))) {
                    authScoped = true;
                }
                if (isKnownOrBoundCloneHost(snap, n.pkg)) {
                    boolean bottom = n.bounds.centerY()
                            >= snap.screenH * 0.82f;
                    if (CloneLogic.isBasicLabel(label)
                            || CloneLogic.parseCloneNumber(label) != null
                            || label.equalsIgnoreCase("Clone App")
                            || label.equalsIgnoreCase("Tambah clone")
                            || label.equalsIgnoreCase("Pilih APP")
                            || label.equalsIgnoreCase("Ubah nama/ikon")
                            || label.equalsIgnoreCase("Tema saya")
                            || label.equalsIgnoreCase("Pengaturan")
                            || (bottom && (label.equalsIgnoreCase("Clone")
                                    || label.equalsIgnoreCase("Saya")
                                    || label.equalsIgnoreCase("Temukan")
                                    || label.equalsIgnoreCase("Alat")))) {
                        hostPageScoped = true;
                    }
                }
                if (CloneLogic.captchaText(n.text)
                        || CloneLogic.captchaText(n.desc)) {
                    captchaScoped = true;
                } else if (CloneLogic.loginErrorText(n.text)
                        || CloneLogic.loginErrorText(n.desc)
                        || CloneLogic.verificationCodePromptText(n.text)
                        || CloneLogic.verificationCodePromptText(n.desc)) {
                    loginErrorScoped = true;
                }
                if (label.equalsIgnoreCase("Batal")
                        || label.equalsIgnoreCase("Izinkan")
                        || label.equalsIgnoreCase("Setuju")
                        || label.equalsIgnoreCase("Tolak")
                        || label.equalsIgnoreCase("Beri Ulasan")
                        || label.equalsIgnoreCase("Rate now")) {
                    foreignDialogScoped = true;
                }
                if (!n.editable && CloneLogic.validEmail(label)
                        && !CloneLogic.emailTextMatches(
                                label, targetEmail)) {
                    otherEmailScoped = true;
                }
            }
        }
        boolean focusedGuestAdoptable = !snap.focusedPackage.isEmpty()
                && !isKnownOrBoundCloneHost(snap, snap.focusedPackage)
                && !getPackageName().equals(snap.focusedPackage)
                && !isSystemPackage(snap.focusedPackage)
                && loginSessionAdoptable(snap, snap.focusedPackage, true);
        boolean activeGuestFocus = focusedGuestAdoptable
                || (!snap.activePackage.isEmpty()
                        && !isKnownOrBoundCloneHost(
                                snap, snap.activePackage)
                        && !getPackageName().equals(snap.activePackage)
                        && !isSystemPackage(snap.activePackage)
                        && loginSessionAdoptable(
                                snap, snap.activePackage, true));
        boolean promoFocus = activeGuestFocus || rootBoundGuest
                || promoWindowActive || promoWindowFocused
                || snap.hostWindowFocused
                || snap.activePackage.equals(snap.rootPackage)
                || snap.focusedPackage.equals(snap.rootPackage)
                || isKnownOrBoundCloneHost(snap, snap.activePackage)
                || isKnownOrBoundCloneHost(snap, snap.focusedPackage);
        // Fallback bila bukti Selesai historis sudah hilang sebelum
        // perbaikan ini (cloud 2.0.74/75): fokus guest MainActivity
        // dinilai dari package/judul fokus terpisah, bukan active
        // host yang menimpanya; root guest kosong tetap terbaca.
        boolean guestMainActivityFocus =
                CloneLogic.promoGuestMainFocusEvidence(
                        focusedGuestAdoptable,
                        snap.focusedWindowTitle.contains("MainActivity"),
                        snap.activeWindowTitle.contains("MainActivity"),
                        rootBoundGuest,
                        promoWindowFocused && promoOperate != null
                                && isKnownOrBoundCloneHost(
                                        snap, promoOperate.pkg)
                                && (snap.focusedWindowTitle
                                                .contains("MainActivity")
                                        || focusedGuestAdoptable));
        boolean promoRootEvidence = rootHost || rootBoundGuest
                || (promoOperate != null
                        && (isKnownOrBoundCloneHost(
                                        snap, promoOperate.pkg)
                                || promoOperate.pkg.equals(snap.rootPackage)
                                || (!j2VmPackage.isEmpty()
                                        && j2VmPackage.equals(
                                                promoOperate.pkg))));
        // Root dapat berpindah host<->guest dalam sesi virtualisasi
        // yang sama; itu bukan halaman baru dan tidak mereset waktu
        // menetap. Penanda Magic Box/promo yang baru muncul memang
        // bukti baru, jadi signature berubah untuk jalur menetapnya.
        // Halaman perangkat exact yang menetap tidak boleh reset
        // hanya karena struktur promo flicker antar-snapshot
        // gabungan (akar overlay "Aku buka" >2 menit di 39):
        // waktu menetap sesi perangkat tetap dihitung, promo exact
        // tetap dinilai blocker/keputusan dismiss sekali di bawah.
        String signature = "unknown-logged-in|" + postLoginMarker
                + "|" + deviceListMarker
                + "|" + (deviceListMarker ? "device"
                        : promoStructure + "|" + promoCloseOnly);
        long now = System.currentTimeMillis();
        if (!signature.equals(j2UnknownLoggedInSignature)) {
            j2UnknownLoggedInSignature = signature;
            j2UnknownLoggedInTicks = 1;
            j2UnknownLoggedInFirstSeenAt = now;
        } else {
            j2UnknownLoggedInTicks++;
        }
        if (promoStructure || promoCloseOnly) {
            boolean exactTransition = j2TapPending || j2TappedExactClone;
            boolean previouslyCompleted = j2HistoricalCompleted();
            boolean pairingExact = CloneLogic.validEmail(targetEmail)
                    && !otherEmailScoped;
            boolean alreadyDismissed = j2PromoDismissedFor == j2Current;
            int promoDecision = promoCloseOnly
                    ? CloneLogic.promoCloseOnlyDecision(
                            exactTransition, pairingExact, rootHost,
                            promoFocus, promoCloseOnly,
                            promoTextEmpty, authScoped,
                            hostPageScoped, captchaScoped,
                            loginErrorScoped, foreignDialogScoped,
                            otherEmailScoped, alreadyDismissed,
                            j2UnknownLoggedInTicks,
                            now - j2UnknownLoggedInFirstSeenAt,
                            alreadyDismissed
                                    ? now - j2PromoDismissedAt : 0L)
                    : CloneLogic.promoActivityDecision(
                            exactTransition, previouslyCompleted,
                            pairingExact, promoRootEvidence, promoFocus,
                            promoStructure, promoTextEmpty, authScoped,
                            hostPageScoped, captchaScoped,
                            loginErrorScoped, foreignDialogScoped,
                            otherEmailScoped, alreadyDismissed,
                            j2UnknownLoggedInTicks,
                            now - j2UnknownLoggedInFirstSeenAt,
                            alreadyDismissed
                                    ? now - j2PromoDismissedAt : 0L,
                            guestMainActivityFocus, deviceListMarker);
            String promoLog = "[promo] page=" + page.name()
                    + " root=" + promoPackageKind(snap, snap.rootPackage)
                    + " active=" + promoPackageKind(snap, snap.activePackage)
                    + " focused=" + promoPackageKind(
                            snap, snap.focusedPackage)
                    + " titleMain=" + (snap.focusedWindowTitle
                                    .contains("MainActivity")
                            || snap.activeWindowTitle
                                    .contains("MainActivity") ? 1 : 0)
                    + " windows=" + snap.candidateWindowCount + "/"
                    + snap.windowCount + " nodes=" + snap.nodes.size()
                    + " truncated=" + (snap.truncated ? 1 : 0)
                    + " idsRaw=" + promoRawCounts[0] + ":"
                    + promoRawCounts[1] + ":" + promoRawCounts[2] + ":"
                    + promoRawCounts[3]
                    + " idsVisible=" + promoVisibleCounts[0] + ":"
                    + promoVisibleCounts[1] + ":" + promoVisibleCounts[2]
                    + ":" + promoVisibleCounts[3]
                    + " idsEnabled=" + promoEnabledCounts[0] + ":"
                    + promoEnabledCounts[1] + ":" + promoEnabledCounts[2]
                    + ":" + promoEnabledCounts[3]
                    + " promoWindow=" + promoWindowIndex
                    + " promoActive=" + (promoWindowActive ? 1 : 0)
                    + " promoFocused=" + (promoWindowFocused ? 1 : 0)
                    + " sameWindow=" + (promoSameWindow ? 1 : 0)
                    + " structure=" + (promoStructure ? 1 : 0)
                    + " closeOnly=" + (promoCloseOnly ? 1 : 0)
                    + " textEmpty="
                    + (promoTextEmpty ? 1 : 0)
                    + " exact=" + (exactTransition ? 1 : 0)
                    + " hist=" + (previouslyCompleted ? 1 : 0)
                    + " pairing=" + (pairingExact ? 1 : 0)
                    + " rootEvidence=" + (promoRootEvidence ? 1 : 0)
                    + " focus=" + (promoFocus ? 1 : 0)
                    + " guestMain=" + (guestMainActivityFocus ? 1 : 0)
                    + " device=" + (deviceListMarker ? 1 : 0)
                    + " authScoped=" + (authScoped ? 1 : 0)
                    + " hostScoped=" + (hostPageScoped ? 1 : 0)
                    + " captchaScoped=" + (captchaScoped ? 1 : 0)
                    + " errorScoped=" + (loginErrorScoped ? 1 : 0)
                    + " foreignScoped=" + (foreignDialogScoped ? 1 : 0)
                    + " otherEmailScoped=" + (otherEmailScoped ? 1 : 0)
                    + " dismissed=" + (alreadyDismissed ? 1 : 0)
                    + " decision=" + promoDecision;
            // Signature tanpa ticks: log reason-code sekali per
            // keadaan, bukan berulang tiap tick menetap.
            logPromoDiagnostic(promoLog,
                    promoLog + " ticks=" + j2UnknownLoggedInTicks);
            if (promoDecision == CloneLogic.PROMO_ACTIVITY_DISMISS) {
                status("VMOSCloud" + j2Current
                        + " sudah masuk, anata. Aku tutup dialog "
                        + "promonya sekali ya.");
                if (tapNode(promoClose, gen)) {
                    j2PromoDismissedFor = j2Current;
                    j2PromoDismissedAt = now;
                    j2PromoDismissRejects = 0;
                    store.addLog("Dialog promo VMOSCloud" + j2Current
                            + " ditutup sekali dari close_activity; "
                            + "halaman bawahnya tetap diverifikasi, "
                            + "tanpa refill/MASUK.");
                } else {
                    // Tap dismiss ditolak sistem tidak boleh berputar
                    // tanpa batas: counter terbatas lalu waiting jujur.
                    j2PromoDismissRejects++;
                    if (CloneLogic.promoDismissRejectDecision(
                            j2PromoDismissRejects)
                            == CloneLogic.PROMO_DISMISS_WAITING) {
                        enterWaiting(WAIT_GENERIC,
                                "Ketukan tutup dialog promo VMOSCloud"
                                        + j2Current + " ditolak sistem "
                                        + "berulang kali, anata. Aku tidak "
                                        + "mengisi atau menekan apa pun "
                                        + "lagi; periksa layarnya ya, lalu "
                                        + "ketuk Lanjut.",
                                "", 0, 0);
                    } else {
                        waitMs(700);
                    }
                }
                return true;
            }
            if (promoDecision == CloneLogic.PROMO_ACTIVITY_WAIT) {
                status("VMOSCloud" + j2Current
                        + " membuka dialog promo sesudah masuk, anata. "
                        + "Aku pastikan dulu ya.");
                return true;
            }
            if (exactTransition) {
                // Promo exact tampil tetapi keputusan menolak:
                // waiting jujur, bukan unknown-selesai, dismiss
                // ulang, refill, MASUK, atau recovery berputar.
                enterWaiting(WAIT_GENERIC,
                        "Ada dialog promo di VMOSCloud" + j2Current
                                + " yang belum bisa kupastikan aman "
                                + "kututup, anata. Aku tidak mengisi "
                                + "atau menekan apa pun lagi; periksa "
                                + "layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
                return true;
            }
        }
        int promoKindsPresent = 0;
        for (int count : promoRawCounts) {
            if (count > 0) promoKindsPresent++;
        }
        if (promoKindsPresent > 0 && !promoStructure
                && !promoCloseOnly) {
            String promoLog = "[promo] page=" + page.name()
                    + " root=" + promoPackageKind(snap, snap.rootPackage)
                    + " active=" + promoPackageKind(snap, snap.activePackage)
                    + " focused=" + promoPackageKind(
                            snap, snap.focusedPackage)
                    + " titleMain=" + (snap.focusedWindowTitle
                                    .contains("MainActivity")
                            || snap.activeWindowTitle
                                    .contains("MainActivity") ? 1 : 0)
                    + " windows=" + snap.candidateWindowCount + "/"
                    + snap.windowCount + " nodes=" + snap.nodes.size()
                    + " truncated=" + (snap.truncated ? 1 : 0)
                    + " idsRaw=" + promoRawCounts[0] + ":"
                    + promoRawCounts[1] + ":" + promoRawCounts[2] + ":"
                    + promoRawCounts[3]
                    + " idsVisible=" + promoVisibleCounts[0] + ":"
                    + promoVisibleCounts[1] + ":" + promoVisibleCounts[2]
                    + ":" + promoVisibleCounts[3]
                    + " idsEnabled=" + promoEnabledCounts[0] + ":"
                    + promoEnabledCounts[1] + ":" + promoEnabledCounts[2]
                    + ":" + promoEnabledCounts[3]
                    + " sameWindow=" + (promoSameWindow ? 1 : 0)
                    + " structure=0 decision=none"
                    + " exact=" + ((j2TapPending || j2TappedExactClone)
                            ? 1 : 0)
                    + " hist=" + (j2HistoricalCompleted() ? 1 : 0)
                    + " device=" + (deviceListMarker ? 1 : 0);
            logPromoDiagnostic(promoLog, promoLog);
        }
        if (promoStructure || promoCloseOnly) return false;
        if (deviceListMarker) {
            // Blocker halaman perangkat hanya dari jendela perangkat
            // itu sendiri atau jendela foreground aktif/fokus. Grid/
            // auth/captcha/error/dialog/email basi dari jendela lain
            // dalam snapshot gabungan dan id promo parsial tidak
            // boleh menahan already-login exact 39 sampai overlay
            // berputar; promo utuh sudah ditangani/dismiss di atas.
            boolean deviceAuth = false;
            boolean deviceHostPage = false;
            boolean deviceCaptcha = false;
            boolean deviceError = false;
            boolean deviceForeign = false;
            boolean deviceOtherEmail = false;
            for (Node n : snap.nodes) {
                if (!n.visible || n.bounds.isEmpty()
                        || snap.isKeyboardNode(n)
                        || !nodeOnScreen(snap, n)
                        || !CloneLogic.promoBlockerInScope(
                                n.windowIndex, deviceWindowIndex,
                                snapshotWindowActive(snap, n.windowIndex),
                                snapshotWindowFocused(snap, n.windowIndex))
                        || !loginSessionAdoptable(snap, n.pkg, true)) {
                    continue;
                }
                String label = n.label().trim();
                if (n.enabled && (n.password
                        || resIdEndsWith(n, "et_email")
                        || resIdEndsWith(n, "et_password")
                        || label.equalsIgnoreCase("MASUK")
                        || label.equalsIgnoreCase("MASUK / DAFTAR"))) {
                    deviceAuth = true;
                }
                if (isKnownOrBoundCloneHost(snap, n.pkg)) {
                    boolean bottom = n.bounds.centerY()
                            >= snap.screenH * 0.82f;
                    if (CloneLogic.isBasicLabel(label)
                            || CloneLogic.parseCloneNumber(label) != null
                            || label.equalsIgnoreCase("Clone App")
                            || label.equalsIgnoreCase("Tambah clone")
                            || label.equalsIgnoreCase("Pilih APP")
                            || label.equalsIgnoreCase("Ubah nama/ikon")
                            || label.equalsIgnoreCase("Tema saya")
                            || label.equalsIgnoreCase("Pengaturan")
                            || (bottom && (label.equalsIgnoreCase("Clone")
                                    || label.equalsIgnoreCase("Saya")
                                    || label.equalsIgnoreCase("Temukan")
                                    || label.equalsIgnoreCase("Alat")))) {
                        deviceHostPage = true;
                    }
                }
                if (CloneLogic.captchaText(n.text)
                        || CloneLogic.captchaText(n.desc)) {
                    deviceCaptcha = true;
                } else if (CloneLogic.loginErrorText(n.text)
                        || CloneLogic.loginErrorText(n.desc)
                        || CloneLogic.verificationCodePromptText(n.text)
                        || CloneLogic.verificationCodePromptText(n.desc)) {
                    deviceError = true;
                }
                if (label.equalsIgnoreCase("Batal")
                        || label.equalsIgnoreCase("Izinkan")
                        || label.equalsIgnoreCase("Setuju")
                        || label.equalsIgnoreCase("Tolak")
                        || label.equalsIgnoreCase("Beri Ulasan")
                        || label.equalsIgnoreCase("Rate now")) {
                    deviceForeign = true;
                }
                if (!n.editable && CloneLogic.validEmail(label)
                        && !CloneLogic.emailTextMatches(
                                label, targetEmail)) {
                    deviceOtherEmail = true;
                }
            }
            int deviceDecision =
                    CloneLogic.alreadyLoggedInDevicePageDecision(
                            j2TapPending || j2TappedExactClone,
                            CloneLogic.validEmail(targetEmail)
                                    && !deviceOtherEmail,
                            rootHost || rootBoundGuest
                                    || deviceForeground,
                            deviceListMarker, visibleContent,
                            deviceAuth, deviceHostPage, deviceCaptcha,
                            deviceError, deviceForeign, deviceOtherEmail,
                            j2UnknownLoggedInTicks,
                            now - j2UnknownLoggedInFirstSeenAt);
            if (deviceDecision == CloneLogic.ALREADY_LOGGED_IN_DONE) {
                return completeJob2AlreadyLoggedIn(snap,
                        "halaman daftar perangkat VMOS sesudah login "
                                + "dalam sesi clone exact ber-root "
                                + "host/guest, pasangan email exact, "
                                + "tanpa refill/MASUK");
            }
            if (deviceDecision == CloneLogic.ALREADY_LOGGED_IN_WAIT) {
                status("VMOSCloud" + j2Current
                        + " membuka halaman perangkat sesudah masuk, "
                        + "anata. Aku pastikan menetap dulu ya.");
                return true;
            }
        }
        int decision = CloneLogic.alreadyLoggedInUnknownPageDecision(
                j2TapPending || j2TappedExactClone,
                j2HistoricalCompleted(),
                CloneLogic.validEmail(targetEmail) && !otherEmail,
                rootHost || rootBoundGuest,
                visibleContent, postLoginMarker, authVisible,
                hostPage || promoKindsPresent > 0,
                hasCaptcha(snap), hasLoginError(snap),
                hasForeignDialog(snap), otherEmail,
                j2UnknownLoggedInTicks,
                now - j2UnknownLoggedInFirstSeenAt);
        if (decision == CloneLogic.ALREADY_LOGGED_IN_DONE) {
            return completeJob2AlreadyLoggedIn(snap,
                    postLoginMarker
                            ? "halaman Magic Box sesudah login dalam sesi"
                                    + " clone exact, status Selesai lama,"
                                    + " dan pasangan email exact"
                            : "halaman sesudah login yang menetap tanpa"
                                    + " auth/dialog dalam sesi clone exact,"
                                    + " status Selesai lama, dan pasangan"
                                    + " email exact");
        }
        if (decision == CloneLogic.ALREADY_LOGGED_IN_WAIT) {
            status("VMOSCloud" + j2Current
                    + " membuka halaman sesudah masuk, anata. "
                    + "Aku pastikan menetap dulu ya.");
            return true;
        }
        j2UnknownLoggedInSignature = "";
        j2UnknownLoggedInTicks = 0;
        j2UnknownLoggedInFirstSeenAt = 0L;
        return false;
    }

    /** Skor pasangan basic+PILIH terbaik; PILIH cloud adalah content-desc. */
    private int bestBasicPickScore(Snapshot snap) {
        return bestBasicPickScore(snap, hostOrKnownRootPackage(snap));
    }

    private int bestBasicPickScore(Snapshot snap, String pkg) {
        int best = -1;
        for (Node basic : snap.nodes) {
            if (!pkg.equals(basic.pkg) || !basic.visible
                    || basic.bounds.isEmpty() || snap.isKeyboardNode(basic)
                    || !CloneLogic.isBasicLabel(basic.label())) continue;
            for (Node pickNode : snap.nodes) {
                if (!pkg.equals(pickNode.pkg) || !pickNode.visible
                        || pickNode.bounds.isEmpty()
                        || snap.isKeyboardNode(pickNode)) continue;
                int score = CloneLogic.pickAppBasicScore(basic.label(),
                        basic.bounds.left, basic.bounds.top,
                        basic.bounds.right, basic.bounds.bottom,
                        pickNode.label(), pickNode.bounds.left,
                        pickNode.bounds.top, pickNode.bounds.right,
                        pickNode.bounds.bottom, snap.screenW, snap.screenH);
                if (score > best) best = score;
            }
        }
        return best;
    }

    private Node cloneButtonNode(Snapshot snap) {
        return cloneButtonNode(snap, hostOrKnownRootPackage(snap));
    }

    private Node cloneButtonNode(Snapshot snap, String pkg) {
        Node best = null;
        for (Node button : snap.nodes) {
            if (!pkg.equals(button.pkg) || !button.visible
                    || !button.enabled || button.bounds.isEmpty()
                    || snap.isKeyboardNode(button)
                    || !((S1_RENAME.equals(stage)
                                    || S1_CONFIRM.equals(stage)
                                    || j1IntentPhase
                                            >= CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED)
                            ? CloneLogic.cloneConfirmButtonAcceptableInEdit(
                                    button.label(), button.bounds.left,
                                    button.bounds.top, button.bounds.right,
                                    button.bounds.bottom, snap.screenW,
                                    snap.screenH, snap.density)
                            : CloneLogic.cloneConfirmButtonAcceptable(
                                    button.label(), button.bounds.left,
                                    button.bounds.top, button.bounds.right,
                                    button.bounds.bottom, snap.screenW,
                                    snap.screenH, snap.density))) {
                continue;
            }
            if (best == null
                    || button.bounds.width() > best.bounds.width()
                    || (button.bounds.width() == best.bounds.width()
                            && button.bounds.bottom > best.bounds.bottom)) {
                best = button;
            }
        }
        return best;
    }

    /** Pasangan khas Edit yang tersisa saat keyboard menutupi Klon. */
    private boolean renameIconPair(Snapshot snap) {
        return renameIconPair(snap, hostOrKnownRootPackage(snap));
    }

    private boolean renameIconPair(Snapshot snap, String pkg) {
        Node icon = null;
        Node change = null;
        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg) || !n.visible
                    || n.bounds.isEmpty() || snap.isKeyboardNode(n)
                    || n.bounds.centerY() > snap.screenH * 0.68f) continue;
            if ("Ikon".equalsIgnoreCase(n.label().trim())) icon = n;
            if ("Ganti ikon".equalsIgnoreCase(n.label().trim())) change = n;
        }
        return icon != null && change != null
                && change.bounds.left >= icon.bounds.left
                && Math.abs(change.bounds.centerY()
                        - icon.bounds.centerY()) < snap.screenH * 0.18f;
    }

    /**
     * Pencarian grid Clone App: label exact “Cari” (terbukti di cloud)
     * atau varian lama, hanya di area atas package Clone App. Batas
     * area mencegah kata “Cari” di isi/tab lain menjadi bukti atas.
     */
    private boolean isCloneSearchNode(Snapshot snap, Node n) {
        String host = hostOrKnownRootPackage(snap);
        return isCloneSearchNode(snap, n,
                host.isEmpty() && n != null
                        && CloneLogic.knownCloneAppVariant(n.pkg)
                        ? n.pkg : host);
    }

    private boolean isCloneSearchNode(Snapshot snap, Node n, String pkg) {
        return n != null && pkg != null && pkg.equals(n.pkg)
                && readableCloneEvidenceNode(n)
                && !n.bounds.isEmpty() && !snap.isKeyboardNode(n)
                && n.bounds.centerY() <= snap.screenH * 0.35f
                && CloneLogic.cloneSearchLabel(n.text, n.desc, n.hint);
    }

    /**
     * Konteks tab Clone pada snapshot yang sama: trio tab bawah
     * Clone/Temukan/Saya atau Clone terpilih, tanpa tab lain terpilih
     * dan tanpa Pusat permainan. Konteks ini hanya menggantikan FAB
     * sebagai bukti posisi atas bersama basic+pencarian; ia tidak
     * pernah cukup sendirian untuk inventory/keputusan membuat clone.
     */
    private boolean cloneTabContext(Snapshot snap) {
        return cloneTabContext(snap, hostOrKnownRootPackage(snap));
    }

    private boolean cloneTabContext(Snapshot snap, String pkg) {
        boolean cloneTab = false;
        boolean discoverTab = false;
        boolean mineTab = false;
        boolean cloneSelected = false;
        boolean wrongSelected = false;
        boolean gameCenter = false;
        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg) || !n.visible
                    || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            String label = n.label().trim();
            boolean bottom = n.bounds.centerY() >= snap.screenH * 0.82f;
            if (bottom && label.equalsIgnoreCase("Clone")) {
                cloneTab = true;
                if (n.selected) cloneSelected = true;
            } else if (bottom && (label.equalsIgnoreCase("Temukan")
                    || label.equalsIgnoreCase("Discover"))) {
                discoverTab = true;
                if (n.selected) wrongSelected = true;
            } else if (bottom && (label.equalsIgnoreCase("Saya")
                    || label.equalsIgnoreCase("Mine"))) {
                mineTab = true;
                if (n.selected) wrongSelected = true;
            } else if (!bottom && (label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center"))) {
                gameCenter = true;
            }
        }
        return !wrongSelected && !gameCenter
                && (cloneSelected || (cloneTab && discoverTab && mineTab));
    }

    /** Bukti struktur grid Clone App dalam satu snapshot. */
    private static final class CloneGridEvidence {
        boolean cloneTitle;
        boolean basicToolsFirstRow;
        boolean basicVisible;
        int distinctNumbered;
        boolean addLabelVisible;
        boolean searchVisible;
        boolean tabContextVisible;
        boolean scrollableGrid;
        boolean createFab;
        boolean structuralGrid;
        boolean structuralTop;
        boolean topProof;
        int collectionRowCount;
        int minVisibleCollectionRow = -1;
        int maxVisibleCollectionRow = -1;
        Rect gridBounds;
        Node createFabNode;
    }

    /**
     * Baca bukti grid dari makna/struktur snapshot yang sama. Snapshot
     * cloud exact dapat tanpa node Cari/tab dan FAB tanpa desc, tetapi
     * tetap punya judul Clone App, Alat/basic sebaris pertama, GridView
     * scrollable {@code recyclerView}, dan FAB {@code iv_btn_create}.
     * Bukti ini tidak bergantung jumlah clone; tab salah/Pusat
     * permainan tetap menolak struktur/top proof.
     */
    /**
     * Label grid exact tetap terbaca bila satu-satunya sebab
     * isVisibleToUser=false adalah tertutup panel ringkas scan
     * sendiri dan bounds-nya substansial di dalam grid. Di luar
     * lease ringkas, node tidak terlihat tetap ditolak seperti
     * sebelumnya; node basi/offscreen juga ditolak helper.
     */
    private boolean readableCloneGridLabel(Node n, Rect gridBounds) {
        if (n.visible) return true;
        if (!PanelService.isScanCompactLeaseActive()) return false;
        Rect panel = PanelService.overlayBounds();
        if (panel == null || gridBounds == null) {
            return panel != null && gridBounds == null
                    && CloneLogic.cloneLabelOccludedByScanPanel(
                            n.bounds.left, n.bounds.top,
                            n.bounds.right, n.bounds.bottom,
                            panel.left, panel.top,
                            panel.right, panel.bottom);
        }
        return CloneLogic.cloneLabelReadableInGrid(
                false, n.bounds.left, n.bounds.top,
                n.bounds.right, n.bounds.bottom,
                gridBounds.left, gridBounds.top,
                gridBounds.right, gridBounds.bottom,
                panel.left, panel.top, panel.right, panel.bottom);
    }

    /** Node header/bukti grid yang tertutup panel ringkas scan. */
    private boolean readableCloneEvidenceNode(Node n) {
        if (n.visible) return true;
        if (!PanelService.isScanCompactLeaseActive()) return false;
        Rect panel = PanelService.overlayBounds();
        return panel != null
                && CloneLogic.cloneLabelOccludedByScanPanel(
                        n.bounds.left, n.bounds.top,
                        n.bounds.right, n.bounds.bottom,
                        panel.left, panel.top,
                        panel.right, panel.bottom);
    }

    private CloneGridEvidence cloneGridEvidence(Snapshot snap) {
        return cloneGridEvidence(snap, hostOrKnownRootPackage(snap));
    }

    private CloneGridEvidence cloneGridEvidence(Snapshot snap, String pkg) {
        CloneGridEvidence evidence = new CloneGridEvidence();
        Node tools = null;
        Node basic = null;
        TreeSet<Integer> numbered = new TreeSet<>();
        boolean wrongSelected = false;
        boolean gameCenter = false;

        // Grid bounds dicari dulu agar label di dalam GridView tidak
        // dibuang hanya karena pusatnya melewati garis tetap 82%.
        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg)
                    || (!n.visible && !readableCloneEvidenceNode(n))
                    || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            if (CloneLogic.cloneScrollableGridEvidence(n.resId, n.className,
                    n.scrollable, n.bounds.left, n.bounds.top,
                    n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH)) {
                evidence.scrollableGrid = true;
                evidence.gridBounds = new Rect(n.bounds);
                if (n.collectionRowCount > evidence.collectionRowCount) {
                    evidence.collectionRowCount = n.collectionRowCount;
                }
            }
            if (evidence.gridBounds == null
                    && n.collectionRowCount > 0
                    && (n.resId.endsWith("recyclerView")
                            || n.className.endsWith("GridView")
                            || n.className.endsWith("RecyclerView"))
                    && n.bounds.width() >= snap.screenW * 0.55f
                    && n.bounds.height() >= snap.screenH * 0.35f) {
                evidence.collectionRowCount = Math.max(
                        evidence.collectionRowCount, n.collectionRowCount);
                evidence.gridBounds = new Rect(n.bounds);
            }
            if (CloneLogic.cloneCreateFabEvidence(n.resId, n.className,
                    n.clickable, n.bounds.left, n.bounds.top,
                    n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH, snap.density)) {
                evidence.createFab = true;
                evidence.createFabNode = n;
            }
        }

        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg)
                    || (!n.visible && !readableCloneEvidenceNode(n))
                    || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            String label = n.label().trim();
            boolean bottom = n.bounds.centerY() >= snap.screenH * 0.82f;
            if (label.equalsIgnoreCase("Clone App")
                    && n.bounds.centerY() <= snap.screenH * 0.35f) {
                evidence.cloneTitle = true;
            }
            if ((label.equalsIgnoreCase("Alat")
                    || label.equalsIgnoreCase("Tools")) && !bottom) {
                tools = n;
            }
            boolean insideGrid = evidence.gridBounds != null
                    && CloneLogic.cloneLabelIntersectsGrid(
                            n.bounds.left, n.bounds.top,
                            n.bounds.right, n.bounds.bottom,
                            evidence.gridBounds.left,
                            evidence.gridBounds.top,
                            evidence.gridBounds.right,
                            evidence.gridBounds.bottom);
            boolean labelArea = evidence.gridBounds != null
                    ? insideGrid && readableCloneGridLabel(
                            n, evidence.gridBounds)
                    : !bottom;
            if (insideGrid && n.collectionRow >= 0) {
                if (evidence.minVisibleCollectionRow < 0
                        || n.collectionRow
                                < evidence.minVisibleCollectionRow) {
                    evidence.minVisibleCollectionRow = n.collectionRow;
                }
                evidence.maxVisibleCollectionRow = Math.max(
                        evidence.maxVisibleCollectionRow, n.collectionRow);
            }
            if (labelArea && CloneLogic.isBasicLabel(label)) {
                evidence.basicVisible = true;
                basic = n;
            }
            Integer num = CloneLogic.parseCloneNumber(label);
            if (labelArea && num != null && !n.editable) {
                numbered.add(num);
            }
            if (CloneLogic.exactAddCloneScore(label,
                    n.bounds.left, n.bounds.top, n.bounds.right,
                    n.bounds.bottom, snap.screenW, snap.screenH,
                    snap.density) >= 0) {
                evidence.addLabelVisible = true;
            }
            if (isCloneSearchNode(snap, n, pkg)) {
                evidence.searchVisible = true;
            }
            if (n.selected && bottom
                    && (label.equalsIgnoreCase("Temukan")
                            || label.equalsIgnoreCase("Discover")
                            || label.equalsIgnoreCase("Saya")
                            || label.equalsIgnoreCase("Mine")
                            || label.equalsIgnoreCase("Alat")
                            || label.equalsIgnoreCase("Tools"))) {
                wrongSelected = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center"))) {
                gameCenter = true;
            }
        }
        evidence.distinctNumbered = numbered.size();
        if (tools != null && basic != null) {
            int overlap = Math.min(tools.bounds.bottom, basic.bounds.bottom)
                    - Math.max(tools.bounds.top, basic.bounds.top);
            int minHeight = Math.min(tools.bounds.height(),
                    basic.bounds.height());
            boolean insideGrid = evidence.gridBounds == null
                    || (CloneLogic.cloneLabelIntersectsGrid(
                                    tools.bounds.left, tools.bounds.top,
                                    tools.bounds.right, tools.bounds.bottom,
                                    evidence.gridBounds.left,
                                    evidence.gridBounds.top,
                                    evidence.gridBounds.right,
                                    evidence.gridBounds.bottom)
                            && CloneLogic.cloneLabelIntersectsGrid(
                                    basic.bounds.left, basic.bounds.top,
                                    basic.bounds.right, basic.bounds.bottom,
                                    evidence.gridBounds.left,
                                    evidence.gridBounds.top,
                                    evidence.gridBounds.right,
                                    evidence.gridBounds.bottom));
            evidence.basicToolsFirstRow = insideGrid && minHeight > 0
                    && overlap >= minHeight * 0.45f
                    && tools.bounds.centerX() < basic.bounds.centerX();
        }
        evidence.tabContextVisible = cloneTabContext(snap, pkg);
        evidence.structuralGrid = CloneLogic.cloneGridStructureEvidence(
                evidence.basicVisible, evidence.distinctNumbered,
                evidence.scrollableGrid, evidence.createFab,
                wrongSelected, gameCenter);
        evidence.structuralTop = CloneLogic.cloneStructuralTopProof(
                evidence.cloneTitle, evidence.basicToolsFirstRow,
                evidence.scrollableGrid, evidence.createFab,
                wrongSelected, gameCenter);
        evidence.topProof = CloneLogic.cloneScanTopProof(
                evidence.basicVisible, evidence.searchVisible,
                evidence.addLabelVisible || evidence.createFab,
                evidence.tabContextVisible, evidence.structuralTop);
        return evidence;
    }

    private CloneLogic.Page classify(Snapshot snap) {
        boolean inClone = inCloneApp(snap);
        String host = hostOrKnownRootPackage(snap);
        boolean cloneTitle = findExactInPackageNodes(
                snap, host, "Clone App") != null;
        boolean tools = findExactInPackageNodes(
                snap, host, "Alat", "Tools") != null;
        boolean pickTitle = findExactInPackageNodes(snap, host,
                "Pilih APP", "Select APP", "Pilih Aplikasi") != null;
        boolean creationContext = job == 1 && !j1VerifyOnly
                && (S1_ADD.equals(stage) || S1_CHOOSE.equals(stage)
                        || S1_RENAME.equals(stage) || S1_CONFIRM.equals(stage)
                        || S1_VERIFY.equals(stage)
                        || ((S1_OPEN.equals(stage) || S1_SCAN.equals(stage))
                                && j1IntentPhase
                                        >= CloneLogic.CLONE_INTENT_TARGET));
        boolean pick = inClone && CloneLogic.pickAppEvidence(
                pickTitle, bestBasicPickScore(snap), creationContext);
        boolean renameTitle = findExactInPackageNodes(snap, host,
                "Ubah nama/ikon", "Edit name/icon", "Ubah nama",
                "Edit nama/ikon", "Edit nama") != null;
        boolean nameField = cloneNameField(snap) != null;
        boolean cloneButton = cloneButtonNode(snap) != null;
        // Pasangan ikon saja hanya bukti Edit pada tahap cek bawaan/confirm
        // (atau adopsi sesudah nama bawaan terverifikasi), bukan di semua tahap
        // pembuatan: jendela Edit basi tidak boleh menelan grid/Pilih.
        boolean iconPairContext = job == 1 && !j1VerifyOnly
                && (S1_RENAME.equals(stage) || S1_CONFIRM.equals(stage)
                        || ((S1_OPEN.equals(stage) || S1_SCAN.equals(stage))
                                && j1IntentPhase
                                        >= CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED));
        boolean rename = inClone && CloneLogic.renameCloneEvidence(
                renameTitle, nameField, cloneButton,
                renameIconPair(snap) && iconPairContext,
                creationContext);
        Node email = emailField(snap);
        Node password = passwordField(snap);
        boolean loginButton = emailSubmitButton(snap) != null;
        boolean passwordButton = passwordSubmitButton(snap) != null
                && (containsInRoot(snap, "Selamat datang kembali")
                        || containsInRoot(snap, "kata sandi")
                        || password != null);
        boolean bottomCloneTab = false;
        boolean bottomMineTab = false;
        boolean bottomDiscoverTab = false;
        boolean cloneTabSelected = false;
        boolean wrongSelected = false;
        boolean anyCloneLabel = false;
        boolean basicEvidence = false;
        TreeSet<Integer> numberedEvidence = new TreeSet<>();
        boolean addEvidence = false;
        boolean searchEvidence = false;
        boolean gameCenter = false;
        boolean themeTitle = false;
        boolean themeOption = false;
        boolean settingsTitle = false;
        boolean settingsDerivative = false;
        boolean discoverDerivative = false;
        boolean mineDerivative = false;
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || !host.equals(n.pkg)) continue;
            String label = n.label().trim();
            boolean bottom = n.bounds.centerY() >= snap.screenH * 0.82f;
            if (bottom && label.equalsIgnoreCase("Clone")) {
                bottomCloneTab = true;
                if (n.selected) cloneTabSelected = true;
            }
            if (bottom && (label.equalsIgnoreCase("Saya")
                    || label.equalsIgnoreCase("Mine"))) {
                bottomMineTab = true;
            }
            if (bottom && (label.equalsIgnoreCase("Temukan")
                    || label.equalsIgnoreCase("Discover"))) {
                bottomDiscoverTab = true;
            }
            if (n.selected && bottom
                    && (label.equalsIgnoreCase("Temukan")
                            || label.equalsIgnoreCase("Discover")
                            || label.equalsIgnoreCase("Saya")
                            || label.equalsIgnoreCase("Mine")
                            || label.equalsIgnoreCase("Alat")
                            || label.equalsIgnoreCase("Tools"))) {
                wrongSelected = true;
            }
            if (!bottom && label.startsWith("VMOSCloud")) {
                anyCloneLabel = true;
            }
            if (CloneLogic.isBasicLabel(label) && !bottom) {
                basicEvidence = true;
            }
            Integer numbered = CloneLogic.parseCloneNumber(label);
            if (numbered != null && !bottom && !n.editable) {
                numberedEvidence.add(numbered);
            }
            if (CloneLogic.exactAddCloneScore(label,
                    n.bounds.left, n.bounds.top, n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH, snap.density) >= 0) {
                addEvidence = true;
            }
            if (isCloneSearchNode(snap, n, host)) {
                searchEvidence = true;
            }
            if ((label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center"))
                    && !bottom) {
                gameCenter = true;
            }
            boolean upper = n.bounds.centerY() <= snap.screenH * 0.35f;
            if (upper && (label.equalsIgnoreCase("Tema saya")
                    || label.equalsIgnoreCase("My theme")
                    || label.equalsIgnoreCase("Tema aplikasi")
                    || label.equalsIgnoreCase("App theme"))) {
                themeTitle = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Default")
                    || label.equalsIgnoreCase("Warna")
                    || label.equalsIgnoreCase("Color")
                    || label.equalsIgnoreCase("Warna tema")
                    || label.equalsIgnoreCase("Theme color"))) {
                themeOption = true;
            }
            if (upper && (label.equalsIgnoreCase("Pengaturan")
                    || label.equalsIgnoreCase("Settings"))) {
                settingsTitle = true;
            }
            if (!bottom && (label.equalsIgnoreCase("Tema saya")
                    || label.equalsIgnoreCase("Bahasa")
                    || label.equalsIgnoreCase("Language")
                    || label.equalsIgnoreCase("Tentang kami")
                    || label.equalsIgnoreCase("About us")
                    || label.equalsIgnoreCase("Bantuan")
                    || label.equalsIgnoreCase("Help")
                    || label.equalsIgnoreCase("Akun saya")
                    || label.equalsIgnoreCase("My account"))) {
                settingsDerivative = true;
            }
            if (upper && (label.equalsIgnoreCase("Pusat permainan")
                    || label.equalsIgnoreCase("Game center")
                    || label.equalsIgnoreCase("Permainan")
                    || label.equalsIgnoreCase("Games"))) {
                discoverDerivative = true;
            }
            if (upper && (label.equalsIgnoreCase("Akun saya")
                    || label.equalsIgnoreCase("My account")
                    || label.equalsIgnoreCase("Profil saya")
                    || label.equalsIgnoreCase("My profile")
                    || label.equalsIgnoreCase("Pusat saya")
                    || label.equalsIgnoreCase("My center"))) {
                mineDerivative = true;
            }
        }
        boolean wrongPageEvidence = CloneLogic.cloneWrongPageEvidence(
                themeTitle, themeOption, settingsTitle,
                settingsDerivative, discoverDerivative, mineDerivative);
        boolean bottomTabs = bottomCloneTab && bottomMineTab
                && bottomDiscoverTab;
        // Grid dengan banyak clone dapat terbuka tergulir: basic/judul/
        // Alat/search di luar layar. Beberapa nomor exact + FAB adalah
        // makna grid yang cukup untuk mulai pindai ke atas; keputusan
        // membuat clone tetap menunggu pindai lengkap membuktikan
        // basic/FAB/search. Tab lain terpilih/Pusat permainan menolak
        // bukti ini agar daftar di tab Saya/Temukan tidak diadopsi.
        CloneGridEvidence structure = cloneGridEvidence(snap, host);
        boolean gridEvidence = CloneLogic.cloneGridEvidence(
                basicEvidence, numberedEvidence.size(),
                addEvidence || structure.createFab,
                searchEvidence, bottomCloneTab, cloneTabSelected,
                wrongSelected, gameCenter, structure.structuralGrid);
        if (wrongPageEvidence && !pick && !rename) {
            // Halaman turunan foreground (mis. Tema saya) menang atas
            // bukti grid basi dari jendela gabungan di belakangnya.
            gridEvidence = false;
            cloneTitle = false;
            tools = false;
        }
        if (gridEvidence && !renameTitle && !nameField && !cloneButton) {
            // Grid nyata menang atas bukti ikon/PILIH dari jendela lama
            // se-package yang masih terdaftar di snapshot gabungan.
            rename = false;
            if (!pickTitle) pick = false;
        }
        if (wrongSelected && !anyCloneLabel && !pick && !rename) {
            cloneTitle = false;
            tools = false;
        }
        // Header Clone App/Alat dapat tetap terlihat di Temukan. Penanda
        // Pusat permainan/tab terpilih menang kecuali grid terbukti dari
        // maknanya, termasuk grid tergulir tanpa header/basic terlihat.
        boolean wrongTab = inClone && !pick && !rename && !gridEvidence
                && (wrongPageEvidence
                        || gameCenter
                        || wrongSelected
                        || (bottomTabs && !cloneTitle));
        boolean home = homeMarkerCount(snap) >= 2;
        boolean other = !inClone && !getPackageName().equals(snap.rootPackage)
                && !isSystemPackage(snap.rootPackage) && !snap.rootPackage.isEmpty();
        // Dalam konteks clone exact, makna login se-package menang atas
        // root host Clone App. Tanpa ini halaman email sah di clone
        // virtualisasi jatuh UNKNOWN/CLONE_MAIN hanya karena root
        // jendela terpilih adalah host, lalu email tidak pernah diisi.
        String loginPkg = loginSessionPackage(snap);
        boolean exactLoginStage = job2ExactLoginContext()
                && !S2_OPEN.equals(stage) && !S2_FIND.equals(stage);
        if (!loginPkg.isEmpty() && (!gridEvidence || exactLoginStage)) {
            boolean emailMeaning = CloneLogic.loginEmailMeaning(
                    email != null, loginButton,
                    loginEmailSupportingSigns(snap, loginPkg));
            boolean passwordMeaning = CloneLogic.loginPasswordMeaning(
                    password != null, passwordButton,
                    loginPasswordSupportingSigns(snap, loginPkg));
            // Snapshot gabungan: makna email jendela lama tidak
            // otomatis menang atas halaman kata sandi kini.
            // Jendela foreground, lalu tahap yang diharapkan.
            int choice = CloneLogic.loginPageChoice(emailMeaning,
                    passwordMeaning,
                    email != null && (snapshotWindowActive(
                                    snap, email.windowIndex)
                            || snapshotWindowFocused(
                                    snap, email.windowIndex)),
                    password != null && (snapshotWindowActive(
                                    snap, password.windowIndex)
                            || snapshotWindowFocused(
                                    snap, password.windowIndex)),
                    S2_FILL_EMAIL.equals(stage)
                            || S2_PASTE_EMAIL.equals(stage)
                            || S2_CLOSE_KB_EMAIL.equals(stage)
                            || (S2_WAIT_LOGIN.equals(stage)
                                    && !j2EmailSubmitted),
                    S2_WAIT_PASS.equals(stage)
                            || S2_FILL_PASS.equals(stage)
                            || S2_PASTE_PASS.equals(stage)
                            || S2_CLOSE_KB_PASS.equals(stage)
                            || S2_VERIFY_LOGIN.equals(stage)
                            || j2EmailSubmitted
                            || j2PasswordSubmitted);
            if (choice == CloneLogic.LOGIN_PAGE_EMAIL) {
                return CloneLogic.Page.LOGIN_EMAIL;
            }
            if (choice == CloneLogic.LOGIN_PAGE_PASSWORD) {
                return CloneLogic.Page.LOGIN_PASSWORD;
            }
        }
        // Beranda guest dalam clone virtualisasi dapat ber-root host
        // Clone App, sama seperti halaman login. Dalam konteks exact
        // bukti home menang atas root host; grid/Pilih/Edit nyata
        // tetap menang atas home agar Pekerjaan 1 tidak terganggu.
        if (job2ExactLoginContext() && !gridEvidence && !pick && !rename
                && homeEvidence(snap)) {
            return CloneLogic.Page.VMOS_HOME;
        }
        int pageChoice = CloneLogic.loginPageChoice(
                email != null && loginButton,
                password != null && passwordButton,
                email != null && (snapshotWindowActive(snap, email.windowIndex)
                        || snapshotWindowFocused(snap, email.windowIndex)),
                password != null && (snapshotWindowActive(
                                snap, password.windowIndex)
                        || snapshotWindowFocused(snap, password.windowIndex)),
                S2_FILL_EMAIL.equals(stage) || S2_PASTE_EMAIL.equals(stage)
                        || S2_CLOSE_KB_EMAIL.equals(stage),
                S2_WAIT_PASS.equals(stage) || S2_FILL_PASS.equals(stage)
                        || S2_PASTE_PASS.equals(stage)
                        || S2_CLOSE_KB_PASS.equals(stage)
                        || S2_VERIFY_LOGIN.equals(stage)
                        || j2EmailSubmitted || j2PasswordSubmitted);
        return CloneLogic.classifyPage(inClone, cloneTitle, tools, pick, rename,
                wrongTab, gridEvidence,
                pageChoice == CloneLogic.LOGIN_PAGE_EMAIL, loginButton,
                pageChoice == CloneLogic.LOGIN_PAGE_PASSWORD, passwordButton,
                home, other);
    }

    private boolean isLoginPage(Snapshot snap) {
        return classify(snap) == CloneLogic.Page.LOGIN_EMAIL;
    }

    private boolean isPasswordPage(Snapshot snap) {
        return classify(snap) == CloneLogic.Page.LOGIN_PASSWORD;
    }

    // ============================================================ PEKERJAAN 1

    private static final int SCAN_LEASE_READY = 1;
    private static final int SCAN_LEASE_HOLD = 2;
    private static final int SCAN_LEASE_FAILED = 3;

    /**
     * Gerbang transisi waiting -> scan/locate. Permintaan lease
     * saja tidak cukup: panel ringkas harus terbukti aktif sebelum
     * dispatch, mask metode, kredit ujung, atau ketuk sel exact.
     * Selama sentuhan/layout/pesan waiting masih bertransisi,
     * tahan terbatas tanpa mengubah mask/restart; sesudah batas,
     * pemanggil waiting parsial, bukan menyimpulkan grid macet.
     */
    private int scanCompactLeaseGate() {
        PanelService.setScanCompact(true);
        if (PanelService.isScanCompactLeaseActive()) {
            scanLeaseHoldTicks = 0;
            return SCAN_LEASE_READY;
        }
        if (CloneLogic.scanCompactLeaseHoldAllowed(
                false, scanLeaseHoldTicks)) {
            scanLeaseHoldTicks++;
            waitRawMs(250L);
            extendDeadline(1000L);
            return SCAN_LEASE_HOLD;
        }
        return SCAN_LEASE_FAILED;
    }

    private void beginScan() {
        beginScan(false);
    }

    private void beginScan(boolean preserveAbsoluteDeadline) {
        if (!preserveAbsoluteDeadline || scanAbsoluteStartedAt == 0L) {
            scanAbsoluteStartedAt = System.currentTimeMillis();
        }
        scanTopMethodCycles = 0;
        // Panel ringkas tepi atas selama scan: kartu waiting/scan
        // yang mengembang tidak boleh menutup koridor swipe.
        // Waiting yang masih tampil tidak diringkas; tickScan
        // mengaktifkan lease ini sesudah waiting dibersihkan.
        PanelService.setScanCompact(true);
        scanNumbers = new TreeSet<>();
        scanBasic = false;
        scanScrolls = 0;
        scanPhase = 0;
        scanComplete = false;
        scanGridLogged = false;
        scanDuplicate = false;
        scanSawAddClone = false;
        scanSawSearch = false;
        scanSawCloneTabContext = false;
        scanSawGridStructure = false;
        scanSawTopContext = false;
        scanTopProof = false;
        scanBottomProof = false;
        scanWindowGap = false;
        scanPhaseVisible = new TreeSet<>();
        scanSameVisibleTicks = 0;
        scanDownAttempts = 0;
        // Sesudah Klon, transisi rename/grid tidak boleh memberi jatah
        // restart baru tanpa batas. Pilihan Periksa ulang manual dan
        // awal run mereset hitungan ini secara eksplisit.
        if (j1IntentPhase < CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && j1ExpectedNext <= 0) {
            scanAutoRestarts = 0;
        }
        scanBacks = 0;
        // Union teramati hanya label yang benar-benar terlihat
        // live pada run ini (bukti target parsial). Snapshot lama
        // tidak pernah menjadi benih: penghapusan manual di luar
        // Tsuma harus terbaca menyusut pada pindai berikutnya.
        if (capturedRunId == 0L || capturedRunId != scanObservedRunId) {
            scanObservedNumbers = new TreeSet<>();
            scanObservedBasic = false;
            scanTargetProven = false;
            scanObservedRunId = capturedRunId;
        }
        scanNoNewTicks = 0;
        scanDownProgressed = false;
        scanShortGridSignature = "";
        scanShortGridStableTicks = 0;
        scanShortGridFirstSeenAt = 0L;
        scanJourneyNumbers = new TreeSet<>();
        scanJourneyBasic = false;
        scanJourneyLastVisible = new TreeSet<>();
        scanJourneyStarted = false;
        scanTopBestVisible = Integer.MAX_VALUE;
        scanNoTopProgressTicks = 0;
        scanDownSwipesExact = 0;
        scanGridContext = false;
        swipeFailures = 0;
        scanHostPackage = "";
        scanHostStrongSeen = false;
        lastScanDiagnostic = "";
        scanLastSwipeAt = 0L;
        scanSwipeSinceReading = false;
        scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
        scanPendingSemanticExactRejected = false;
        scanPendingSignature = "";
        scanPendingStableReadings = 0;
        scanVisibleSignature = "";
        scanWindowMoved = false;
        scanWindowMovedUp = false;
        scanWindowMovedDown = false;
        scanNoMoveMethodMask = 0;
        scanMovedUp = false;
        scanExactEdgeUp = false;
        scanExactEdgeDown = false;
        scanLeaseHoldTicks = 0;
        scanSemanticNoCandidateTicks = 0;
        scanLastTruncated = false;
        clearScheduledScanGesture(true);
        scanGestureCancelMethod = 0;
        scanGestureCancelSignature = "";
        scanGestureCancelCount = 0;
    }

    /** Adopsi halaman lanjutan yang masih sah menurut fase niat. */
    private boolean adoptAdvancedJob1Page(CloneLogic.Page page) {
        if (j1VerifyOnly || j1ExpectedNext <= 0
                || pendingManualStart > 0) return false;
        if (j1IntentPhase < CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && !CloneLogic.job1TargetAllowed(j1ExpectedNext,
                        j1ManualStart, j1ManualEnd, false, false)) {
            return false;
        }
        if (page == CloneLogic.Page.RENAME_CLONE
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            if (forceVerifyGridScan) return false;
            setStage(S1_VERIFY, 45000);
            return true;
        }
        if (page == CloneLogic.Page.RENAME_CLONE
                && j1CreationScanProven
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_TARGET) {
            resetRenameState();
            setStage(S1_RENAME, 30000);
            store.addLog("Halaman Ubah nama/ikon diadopsi untuk target "
                    + "VMOSCloud" + j1ExpectedNext
                    + "; cek nama bawaan lalu Klon, tanpa edit/keyboard.");
            return true;
        }
        if (page == CloneLogic.Page.PICK_APP
                && j1CreationScanProven
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_TARGET
                && j1IntentPhase
                        <= CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED) {
            chooseAttempts = 0;
            setStage(S1_CHOOSE, 30000);
            store.addLog("Halaman Pilih APP diadopsi untuk VMOSCloud"
                    + j1ExpectedNext + "; lanjut PILIH basic.");
            return true;
        }
        return false;
    }

    private void tickJob1(Snapshot snap, int gen) {
        switch (stage) {
            case S1_OPEN: {
                CloneLogic.Page page = classify(snap);
                if (adoptAdvancedJob1Page(page)) {
                    break;
                } else if (page == CloneLogic.Page.CLONE_MAIN) {
                    forceVerifyGridScan = false;
                    beginScan();
                    scanGridLogged = true;
                    if (j1VerifyOnly) {
                        store.addLog("Periksa clone: grid Clone App terlihat, "
                                + "mulai pindai lengkap.");
                    }
                    status("Aku pindai clone yang ada dari atas ya, anata.");
                    setStage(S1_SCAN, 90000);
                } else if ((page == CloneLogic.Page.PICK_APP
                        || page == CloneLogic.Page.RENAME_CLONE) && scanBacks < 2) {
                    scanBacks++;
                    globalBack(gen);
                    waitMs(1000);
                    extendDeadline(8000);
                } else if (timedOut()) {
                    onStageTimeout(snap, "membuka halaman utama Clone App (terbaca: "
                            + CloneLogic.pageLabel(page) + ")");
                }
                break;
            }
            case S1_SCAN:
                tickScan(snap, gen);
                break;
            case S1_DECIDE:
                decideJob1();
                break;
            case S1_ADD:
                tickAdd(snap, gen);
                break;
            case S1_CHOOSE:
                tickChooseApp(snap, gen);
                break;
            case S1_RENAME:
                tickRenameClone(snap, gen);
                break;
            case S1_CONFIRM:
                tickConfirmClone(snap, gen);
                break;
            case S1_VERIFY: {
                CloneLogic.Page page = classify(snap);
                if (page == CloneLogic.Page.CLONE_MAIN) {
                    beginScan();
                    status("Aku buktikan clone barunya di grid ya, anata.");
                    setStage(S1_SCAN, 90000);
                } else if (page == CloneLogic.Page.RENAME_CLONE) {
                    // Pembuatan mungkin sedang berjalan; jangan Back dan
                    // jangan ketuk Klon lagi.
                    if (timedOut()) {
                        enterWaiting(WAIT_VERIFY_CLONE,
                                "Sesudah konfirmasi, halaman Ubah nama/ikon masih tampil, anata. "
                                        + "Aku tidak menekan Klon lagi. Periksa layarnya ya; "
                                        + "Periksa ulang berarti kupindai gridnya.",
                                "", 0, 0);
                    }
                } else if (timedOut()) {
                    onStageTimeout(snap, "menunggu grid Clone App (terbaca: "
                            + CloneLogic.pageLabel(page) + ")");
                }
                break;
            }
            default:
                setStage(S1_OPEN, 30000);
                launchCloneApp();
                break;
        }
    }

    private String collectCloneLabels(Snapshot snap, TreeSet<Integer> into,
                                      Rect gridBounds) {
        TreeSet<String> visible = new TreeSet<>();
        scanVisibleNumbers = new TreeSet<>();
        scanVisibleBasic = false;
        scanVisibleBasicTop = -1;
        scanVisibleBasicBottom = -1;
        scanVisibleMinNumberedTop = -1;
        scanVisibleMaxLabelBottom = -1;
        java.util.Map<Integer, java.util.List<Rect>> boundsByNumber =
                new java.util.HashMap<>();
        for (Node n : snap.nodes) {
            // Baris tepi yang baru sebagian terlihat tetap dihitung:
            // pusat label nomor terakhir dapat berada di bawah grid
            // sesudah Klon, dan aturan pusat-di-dalam membuangnya.
            boolean insideGrid = gridBounds != null
                    && CloneLogic.cloneLabelIntersectsGrid(
                            n.bounds.left, n.bounds.top,
                            n.bounds.right, n.bounds.bottom,
                            gridBounds.left, gridBounds.top,
                            gridBounds.right, gridBounds.bottom);
            if (!isCloneHostPackage(snap, n.pkg)
                    || !readableCloneGridLabel(n, gridBounds)
                    || n.bounds.isEmpty()
                    || (gridBounds != null && !insideGrid)
                    || (gridBounds == null
                            && n.bounds.centerY() > snap.screenH * 0.82f)) {
                continue;
            }
            String label = n.label();
            if (CloneLogic.isBasicLabel(label)) {
                scanBasic = true;
                scanVisibleBasic = true;
                if (scanVisibleBasicTop < 0
                        || n.bounds.top < scanVisibleBasicTop) {
                    scanVisibleBasicTop = n.bounds.top;
                    scanVisibleBasicBottom = n.bounds.bottom;
                }
                visible.add("basic@" + n.bounds.top);
                scanVisibleMaxLabelBottom = Math.max(
                        scanVisibleMaxLabelBottom, n.bounds.bottom);
            }
            Integer num = CloneLogic.parseCloneNumber(label);
            if (num != null && !n.editable) {
                into.add(num);
                scanVisibleNumbers.add(num);
                if (scanVisibleMinNumberedTop < 0
                        || n.bounds.top < scanVisibleMinNumberedTop) {
                    scanVisibleMinNumberedTop = n.bounds.top;
                }
                visible.add(num + "@" + n.bounds.top);
                scanVisibleMaxLabelBottom = Math.max(
                        scanVisibleMaxLabelBottom, n.bounds.bottom);
                java.util.List<Rect> seen = boundsByNumber.get(num);
                if (seen == null) {
                    seen = new ArrayList<>();
                    boundsByNumber.put(num, seen);
                }
                boolean overlapsExisting = false;
                for (Rect old : seen) {
                    if (Rect.intersects(old, n.bounds)) {
                        overlapsExisting = true;
                        break;
                    }
                }
                // Duplikat hanya bila kedua label substansial di grid;
                // salinan tepi/basi yang baru mengintip bukan dua clone.
                float overlapFraction = gridBounds == null ? 1f
                        : CloneLogic.cloneLabelGridOverlapFraction(
                                n.bounds.top, n.bounds.bottom,
                                gridBounds.top, gridBounds.bottom);
                if (!seen.isEmpty() && !overlapsExisting
                        && overlapFraction >= 0.5f) scanDuplicate = true;
                seen.add(new Rect(n.bounds));
            }
        }
        return String.join(",", visible);
    }


    private static String rectForLog(Rect r) {
        return r == null ? "-" : "[" + r.left + "," + r.top
                + "][" + r.right + "," + r.bottom + "]";
    }

    /** Diagnostik aman satu metode gulir; tanpa teks bebas/field. */
    private void logScanMethod(Snapshot snap, int method,
                               boolean fingerUp, String outcome) {
        Rect panel = PanelService.overlayBounds();
        Rect grid = snap == null ? null
                : cloneGridEvidence(snap).gridBounds;
        lastScanMethodDiagnostic = "metode=" + method
                + " jari=" + (fingerUp ? "naik" : "turun")
                + " hasil=" + outcome
                + " lease=" + PanelService.isScanCompactLeaseActive()
                + " panel=" + rectForLog(panel)
                + " grid=" + rectForLog(grid)
                + " mask=" + scanNoMoveMethodMask
                + " terlihat-sig=" + scanVisibleSignature
                + (lastScanGestureDiagnostic.isEmpty() ? ""
                        : " " + lastScanGestureDiagnostic);
        Log.i("TsumaScan", "[scan-metode] tahap=" + stage
                + " fase=" + scanPhase + " "
                + lastScanMethodDiagnostic);
    }

    /** Label mentah basic/1/2 untuk membedakan filter vs absen. */
    private String rawTopLabelsForLog(Snapshot snap) {
        if (snap == null) return "mentah-atas=-";
        Rect grid = cloneGridEvidence(snap).gridBounds;
        StringBuilder out = new StringBuilder("mentah-atas=");
        boolean any = false;
        for (int wanted = 0; wanted <= 2; wanted++) {
            for (Node n : snap.nodes) {
                if (!isCloneHostPackage(snap, n.pkg)) continue;
                String label = n.label().trim();
                boolean match = wanted == 0
                        ? CloneLogic.isBasicLabel(label)
                        : Integer.valueOf(wanted).equals(
                                CloneLogic.parseCloneNumber(label));
                if (!match) continue;
                if (any) out.append(';');
                any = true;
                out.append(wanted == 0 ? "basic" : wanted)
                        .append(":visible=").append(n.visible)
                        .append(",bounds=").append(rectForLog(n.bounds))
                        .append(",terbaca=")
                        .append(readableCloneGridLabel(n, grid));
                break;
            }
        }
        if (!any) out.append("tidak-ada");
        return out.toString();
    }

    private static final int PENDING_NONE = 0;
    private static final int PENDING_HOLD = 1;
    private static final int PENDING_MOVED = 2;
    private static final int PENDING_NO_MOVE = 3;
    private static final int PENDING_CANCELLED = 4;

    /**
     * Nilai swipe pending dari signature segar. Satu snapshot
     * basi tidak memask metode dan tidak mengkreditkan tepi:
     * signature sama ditahan sampai dua bacaan menetap. Gesture
     * dibatalkan sistem juga bukan tidak-bergerak.
     */
    private int evaluateScanPending(String signature) {
        scanWindowMoved = false;
        scanWindowMovedUp = false;
        scanWindowMovedDown = false;
        if (scanPendingMethod == 0) return PENDING_NONE;
        long dispatchedAt = scanLastSwipeAt;
        if (lastGestureDispatchAt >= scanLastSwipeAt) {
            dispatchedAt = lastGestureDispatchAt;
        }
        long age = System.currentTimeMillis() - dispatchedAt;
        if (scanPendingGestureSeq > 0L
                && scheduledScanGestureSeq
                        == scanPendingGestureSeq) {
            // Belum dispatch: jangan jadwalkan metode baru.
            // Pada/sesudah jatuh tempo dispatch fallback
            // tepat sekali dari tick ini.
            dispatchScheduledScanGesture(
                    scanPendingGestureSeq, false);
            Log.i("TsumaScan", "[scan-pending] metode="
                    + scanPendingMethod + " seq="
                    + scanPendingGestureSeq
                    + " hasil=menunggu-dispatch-sekali umur="
                    + age + " mask=" + scanNoMoveMethodMask);
            waitRawMs(900L);
            return PENDING_HOLD;
        }
        if (scanPendingGestureSeq > 0L
                && lastGestureDispatchRejectedSeq
                        == scanPendingGestureSeq) {
            scanNoMoveMethodMask |= scanPendingMethod;
            Log.i("TsumaScan", "[scan-pending] metode="
                    + scanPendingMethod + " seq="
                    + scanPendingGestureSeq
                    + " hasil=dispatch-ditolak-rotasi umur="
                    + age + " mask=" + scanNoMoveMethodMask);
            scanPendingMethod = 0;
            scanPendingGestureSeq = 0L;
            scanPendingSemanticExactRejected = false;
            scanPendingSignature = "";
            scanPendingStableReadings = 0;
            scanPendingBounceSeen = false;
            scanSwipeSinceReading = false;
            return PENDING_NO_MOVE;
        }
        if (scanPendingGestureSeq > 0L
                && lastGestureCancelledSeq == scanPendingGestureSeq) {
            scanPendingStableReadings++;
            if (!CloneLogic.cloneScanPendingSettled(
                    age, scanPendingStableReadings)) {
                Log.i("TsumaScan", "[scan-pending] metode="
                        + scanPendingMethod + " seq="
                        + scanPendingGestureSeq
                        + " hasil=dibatalkan-tahan-settle umur="
                        + age + " stabil="
                        + scanPendingStableReadings
                        + " mask=" + scanNoMoveMethodMask);
                waitRawMs(900L);
                return PENDING_HOLD;
            }
            if (scanGestureCancelMethod != scanPendingMethod
                    || !scanPendingSignature.equals(
                            scanGestureCancelSignature)) {
                scanGestureCancelMethod = scanPendingMethod;
                scanGestureCancelSignature = scanPendingSignature;
                scanGestureCancelCount = 0;
            }
            scanGestureCancelCount++;
            boolean mask = CloneLogic
                    .scanGestureCancelShouldMask(
                            scanGestureCancelCount);
            if (mask) scanNoMoveMethodMask |= scanPendingMethod;
            Log.i("TsumaScan", "[scan-pending] metode="
                    + scanPendingMethod + " seq=" + scanPendingGestureSeq
                    + " hasil=dibatalkan umur="
                    + age + " cancel-ke=" + scanGestureCancelCount
                    + " mask=" + scanNoMoveMethodMask
                    + " sig=" + signature);
            scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
            scanPendingSemanticExactRejected = false;
            scanPendingSignature = "";
            scanPendingStableReadings = 0;
            scanPendingBounceSeen = false;
            scanSwipeSinceReading = false;
            return mask ? PENDING_NO_MOVE : PENDING_CANCELLED;
        }
        scanWindowMoved = CloneLogic.cloneScanWindowMoved(
                scanPendingSignature, signature);
        scanWindowMovedUp = !scanPendingFingerUp
                && CloneLogic.cloneScanWindowMovedUp(
                        scanPendingSignature, signature);
        scanWindowMovedDown = scanPendingFingerUp
                && CloneLogic.cloneScanWindowMovedDown(
                        scanPendingSignature, signature);
        boolean directionalProgress =
                CloneLogic.cloneScanPendingDirectionalProgress(
                        scanPendingFingerUp, scanPendingSignature,
                        signature);
        if (scanWindowMoved && !directionalProgress) {
            // Bounce/overscroll: grid tersentuh tetapi ekstrem
            // label tidak maju. Jangan reset mask/rotasi.
            scanPendingBounceSeen = true;
        }
        if (directionalProgress) {
            if (scanWindowMovedUp) scanMovedUp = true;
            scanNoMoveMethodMask = 0;
            scanExactEdgeUp = false;
            scanExactEdgeDown = false;
            scanSemanticNoCandidateTicks = 0;
            scanGestureCancelMethod = 0;
            scanGestureCancelSignature = "";
            scanGestureCancelCount = 0;
            Log.i("TsumaScan", "[scan-pending] metode="
                    + scanPendingMethod + " seq=" + scanPendingGestureSeq
                    + " selesai-seq=" + lastGestureCompletedSeq
                    + " hasil=bergerak umur="
                    + age + " naik=" + scanWindowMovedUp
                    + " turun=" + scanWindowMovedDown
                    + " sig=" + signature);
            scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
            scanPendingSemanticExactRejected = false;
            scanPendingSignature = "";
            scanPendingStableReadings = 0;
            scanPendingBounceSeen = false;
            return PENDING_MOVED;
        }
        scanPendingStableReadings++;
        if (!CloneLogic.cloneScanPendingSettled(
                age, scanPendingStableReadings)) {
            Log.i("TsumaScan", "[scan-pending] metode="
                    + scanPendingMethod + " hasil=tahan-settle umur="
                    + age + " stabil=" + scanPendingStableReadings
                    + " mask=" + scanNoMoveMethodMask
                    + " sig=" + signature);
            waitRawMs(900L);
            return PENDING_HOLD;
        }
        scanNoMoveMethodMask |= scanPendingMethod;
        if (scanPendingSemanticExactRejected) {
            if (scanPendingFingerUp) scanExactEdgeDown = true;
            else scanExactEdgeUp = true;
        }
        scanWindowMoved = scanWindowMoved || scanPendingBounceSeen;
        Log.i("TsumaScan", "[scan-pending] metode="
                + scanPendingMethod + " seq=" + scanPendingGestureSeq
                + " selesai-seq=" + lastGestureCompletedSeq
                + " hasil=tidak-bergerak bounce=" + scanPendingBounceSeen
                + " umur=" + age + " stabil=" + scanPendingStableReadings
                + " mask=" + scanNoMoveMethodMask
                + " tepi-atas=" + scanExactEdgeUp
                + " tepi-bawah=" + scanExactEdgeDown
                + " sig=" + signature);
        scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
        scanPendingSemanticExactRejected = false;
        scanPendingSignature = "";
        scanPendingStableReadings = 0;
            scanPendingBounceSeen = false;
        return PENDING_NO_MOVE;
    }

    private boolean scanSwipe(Snapshot snap, boolean up, int gen, String what) {
        return scanSwipe(snap, up, gen, what, scanScrolls);
    }

    /**
     * Scroll semantik pada node grid Clone App exact. Aksi ini
     * tidak bergantung koridor/panel. Node exact (package host,
     * id recyclerView, kelas grid, scrollable, bounds grid) tetap
     * dicoba walau isVisibleToUser false karena panel menutupinya
     * atau daftar aksi tidak mengekspos scroll; performAction
     * pada node scrollable exact yang menilai dispatch-nya.
     * Kandidat cadangan identitas grid tetap wajib terlihat dan
     * mengekspos aksi yang diminta. fingerUp=true berarti konten
     * turun (ACTION_SCROLL_FORWARD), false konten naik
     * (ACTION_SCROLL_BACKWARD). Hasil tri-state: dispatched hanya
     * berarti aksi diterima dan gerak dinilai bacaan berikut;
     * exact-rejected adalah bukti tepi/tidak-bergerak; tidak ada
     * kandidat exact (snapshot basi/host belum cocok/node belum
     * terekspos) atau kandidat cadangan ditolak bukan bukti ujung.
     */
    private int semanticScanScroll(Snapshot snap, boolean fingerUp,
                                   int gen) {
        if (!actionAllowed(gen)) {
            return CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE;
        }
        int action = CloneLogic.cloneScanSemanticAction(fingerUp);
        lastScanGestureDiagnostic = "target=semantik aksi="
                + (fingerUp ? "FORWARD" : "BACKWARD")
                + "(" + action + ")";
        boolean exactCandidateSeen = false;
        boolean exactCandidateRejected = false;
        boolean exactActionExposed = false;
        for (Node candidate : cloneGridActionCandidates(snap)) {
            if (candidate.live == null) continue;
            boolean exact = CloneLogic.cloneScrollableGridEvidence(
                    candidate.resId, candidate.className,
                    candidate.scrollable,
                    candidate.bounds.left, candidate.bounds.top,
                    candidate.bounds.right, candidate.bounds.bottom,
                    snap.screenW, snap.screenH);
            boolean gridIdentity = candidate.resId.endsWith("recyclerView")
                    || candidate.className.endsWith("GridView")
                    || candidate.className.endsWith("RecyclerView");
            boolean hasAction = liveHasAction(candidate.live, action);
            if (!CloneLogic.cloneSemanticGridCandidate(exact, gridIdentity,
                    candidate.visible, candidate.scrollable,
                    hasAction)) {
                continue;
            }
            if (exact) {
                if (!exactCandidateSeen) {
                    lastScanGestureDiagnostic += " node="
                            + candidate.className + "/" + candidate.resId
                            + " scrollable=" + candidate.scrollable
                            + " aksi-ada=" + hasAction
                            + " bounds=" + rectForLog(candidate.bounds);
                }
                exactCandidateSeen = true;
                if (hasAction) exactActionExposed = true;
            }
            boolean dispatched = false;
            try {
                dispatched = candidate.live.performAction(action);
            } catch (Exception ignored) { }
            if (dispatched) {
                return CloneLogic.cloneSemanticScrollOutcome(
                        true, exactCandidateSeen,
                        exactCandidateRejected, exactActionExposed);
            }
            if (exact) exactCandidateRejected = true;
        }
        return CloneLogic.cloneSemanticScrollOutcome(
                false, exactCandidateSeen, exactCandidateRejected,
                exactActionExposed);
    }

    /**
     * Satu swipe scan: metode berbeda berikutnya yang belum
     * terbukti tidak menggerakkan jendela ini. Drag lambat koridor
     * bergilir lebih dulu agar jendela berurutan tumpang tindih;
     * bila dispatch diterima tetapi signature jendela berikutnya
     * sama persis, metode itu dicatat tidak-bergerak dan swipe
     * berikutnya memakai koridor/gesture kecil/fling versi awal/
     * semantik, bukan mengulang metode yang sama sampai
     * jendela atas dikreditkan sebagai bawah. Sesudah dispatch
     * tunggu 900ms agar bacaan berikutnya bukan snapshot basi.
     */
    private boolean scanSwipe(Snapshot snap, boolean up, int gen, String what,
                              int corridorHint) {
        // Pertahanan terakhir: tick scan/locate sudah menahan di
        // gerbang lease, tetapi dispatch/mask tidak boleh lahir
        // bila lease gugur di antara tick dan swipe.
        if (!PanelService.isScanCompactLeaseActive()) {
            waitRawMs(250L);
            return false;
        }
        if (scheduledScanGestureSeq > 0L) {
            // Satu jadwal terkunci; tick tidak membuat lease/
            // seq baru sebelum dispatch seq ini terbukti.
            waitRawMs(250L);
            return true;
        }
        int[] methods = CloneLogic.cloneScanSwipeMethodOrder();
        for (int method : methods) {
            if ((scanNoMoveMethodMask & method) != 0) continue;
            boolean dispatched;
            if (method == CloneLogic.SCAN_METHOD_SEMANTIC) {
                int outcome = semanticScanScroll(snap, up, gen);
                if (outcome
                        == CloneLogic.SEMANTIC_NO_EXACT_CANDIDATE) {
                    // Bukan tepi dan bukan tidak-bergerak: jangan
                    // kredit ujung. Beri snapshot segar kesempatan
                    // terbatas; sesudah itu mask semantic untuk
                    // jendela ini dan lanjut metode scroll
                    // berikutnya, bukan membuang metode lain.
                    if (CloneLogic.cloneScanSemanticNoCandidateDecision(
                            scanSemanticNoCandidateTicks)
                            == CloneLogic.SEMANTIC_NO_CANDIDATE_WAIT) {
                        scanSemanticNoCandidateTicks++;
                        waitRawMs(500L);
                        return true;
                    }
                    scanSemanticNoCandidateTicks = 0;
                    scanNoMoveMethodMask |= method;
                    logScanMethod(snap, method, up,
                            "semantik-tanpa-kandidat-dimask-jendela-ini");
                    continue;
                }
                dispatched = outcome
                        == CloneLogic.SEMANTIC_DISPATCHED;
                if (!dispatched) {
                    // Exact-rejected (aksi diekspos) adalah calon
                    // tepi; unavailable (aksi tidak diekspos) hanya
                    // metode tidak tersedia. Keduanya dimask, tetapi
                    // hanya exact-rejected boleh menjadi tepi dan
                    // itu pun sesudah dua bacaan menetap.
                    scanNoMoveMethodMask =
                            CloneLogic.cloneScanSemanticNoMoveMask(
                                    scanNoMoveMethodMask, outcome);
                    swipeFailures = 0;
                    scanScrolls++;
                    scanLastSwipeAt = System.currentTimeMillis();
                    scanSwipeSinceReading = true;
                    scanPendingMethod = method;
                    scanPendingGestureSeq = 0L;
                    scanPendingFingerUp = up;
                    scanPendingSemanticExactRejected = outcome
                            == CloneLogic.SEMANTIC_EXACT_REJECTED;
                    scanPendingSignature = scanVisibleSignature;
                    scanPendingStableReadings = 0;
                    scanPendingBounceSeen = false;
                    logScanMethod(snap, method, up,
                            outcome == CloneLogic.SEMANTIC_EXACT_REJECTED
                                    ? "semantik-exact-ditolak"
                                    : "semantik-tidak-tersedia");
                    waitRawMs(700L);
                    return true;
                }
                scanSemanticNoCandidateTicks = 0;
            } else {
                boolean small = method == CloneLogic.SCAN_METHOD_SMALL_0
                        || method == CloneLogic.SCAN_METHOD_SMALL_1
                        || method == CloneLogic.SCAN_METHOD_SMALL_2;
                int corridor = method == CloneLogic.SCAN_METHOD_GESTURE_0
                        || method == CloneLogic.SCAN_METHOD_SMALL_0 ? 0
                        : method == CloneLogic.SCAN_METHOD_GESTURE_1
                                || method == CloneLogic.SCAN_METHOD_SMALL_1 ? 1
                        : method == CloneLogic.SCAN_METHOD_GESTURE_2
                                || method == CloneLogic.SCAN_METHOD_SMALL_2
                                || method
                                        == CloneLogic.SCAN_METHOD_MULTI_RIGHT
                                ? 2 : 1;
                dispatched = swipeScanGrid(snap, up, gen, corridor,
                        small, method);
            }
            if (dispatched) {
                swipeFailures = 0;
                scanScrolls++;
                scanLastSwipeAt = System.currentTimeMillis();
                scanSwipeSinceReading = true;
                scanPendingMethod = method;
                scanPendingGestureSeq =
                        method == CloneLogic.SCAN_METHOD_SEMANTIC
                                ? 0L : lastScanGestureSeq;
                scanPendingFingerUp = up;
                scanPendingSemanticExactRejected = false;
                scanPendingSignature = scanVisibleSignature;
                scanPendingStableReadings = 0;
                    scanPendingBounceSeen = false;
                logScanMethod(snap, method, up, "terkirim");
                waitRawMs(700L);
                return true;
            }
            logScanMethod(snap, method, up, "dispatch-ditolak");
            // Gesture ditolak tidak dimask: gesture itu tidak
            // pernah mencapai grid. Metode berbeda berikutnya
            // dicoba; semantik no-candidate sudah ditangani di atas.
        }
        swipeFailures++;
        waitRawMs(500L);
        return false;
    }

    /**
     * Ulangi scan lengkap dari grid saat ini tanpa campur tangan.
     * Hanya bukti scan parsial yang dibuang; target, baseline, dan
     * fase Klon dipertahankan persis. Mask metode gagal pass lama
     * tidak diwarisi: posisi grid dapat sudah berubah dan warisan itu
     * membuat restart langsung mengulang kegagalan yang sama sampai
     * waiting. Strategi urutan metode berganti tiap restart.
     */
    private boolean restartIncompleteScan(String what) {
        if (!CloneLogic.cloneScanAutoRestartAllowed(scanAutoRestarts)) {
            return false;
        }
        int nextRestart = scanAutoRestarts + 1;
        String partial = CloneLogic.rangeText(scanJourneyNumbers)
                + (scanJourneyBasic ? " + basic" : "");
        TreeSet<Integer> observed = new TreeSet<>(scanObservedNumbers);
        observed.addAll(scanJourneyNumbers);
        boolean observedBasic = scanObservedBasic || scanJourneyBasic;
        boolean targetProven = scanTargetProven;
        String diagnostic = lastScanDiagnostic;
        beginScan(true);
        scanObservedNumbers = observed;
        scanObservedBasic = observedBasic;
        scanTargetProven = targetProven;
        // Restart adalah perjalanan segar dari posisi grid saat
        // ini: naik kontinu ke basic/atas lalu turun ke bawah.
        // Union lama hanya bukti teramati/target, bukan inventory
        // perjalanan baru; mempertahankannya dapat meracuni hasil
        // sesudah penghapusan manual/jendela lompat/host berubah.
        scanJourneyNumbers = new TreeSet<>();
        scanJourneyBasic = false;
        scanJourneyLastVisible = new TreeSet<>();
        scanJourneyStarted = false;
        scanAutoRestarts = nextRestart;
        scanGridLogged = true;
        setStage(S1_SCAN, 90000);
        status("Grid belum terbaca lengkap, anata. Kupindai ulang "
                + "otomatis dari atas agar buktinya pasti.");
        Log.i("TsumaScan", "Pindai belum lengkap saat " + what
                + " parsial=" + partial + " " + diagnostic);
        store.addLog("Pindai grid belum lengkap saat " + what
                + "; terbaca parsial " + partial
                + ". Diulang otomatis ke-" + nextRestart
                + " dari jangkar atas; target/baseline/fase "
                + "Klon dipertahankan dan hasil parsial tidak dipakai "
                + "sebagai inventory."
                + (diagnostic.isEmpty() ? "" : " " + diagnostic));
        waitMs(500);
        extendDeadline(30000);
        return true;
    }

    /**
     * Scan belum lengkap hanya menghasilkan bukti parsial. Snapshot
     * bersama tidak ditimpa sebagai inventory, fase Klon/baseline tidak
     * dibuka, dan tidak ada keputusan membuat clone dari hasil ini.
     */
    private TreeSet<Integer> missingFromPass(TreeSet<Integer> known) {
        TreeSet<Integer> missing = new TreeSet<>(known);
        missing.removeAll(scanJourneyNumbers);
        return missing;
    }

    private void enterIncompleteScanWaiting(String what) {
        enterIncompleteScanWaiting(what, true);
    }

    private void enterIncompleteScanWaiting(String what,
                                            boolean allowRestart) {
        if (allowRestart && restartIncompleteScan(what)) return;
        TreeSet<Integer> observed = new TreeSet<>(scanObservedNumbers);
        observed.addAll(scanNumbers);
        // Union perjalanan live adalah bukti parsial yang sama:
        // sesudah restart fase atas pass dapat terbaca 1-18 padahal
        // perjalanan sudah mengumpulkan 1-23; waiting/log tidak
        // boleh mengecilkan bacaan itu.
        observed.addAll(scanJourneyNumbers);
        boolean observedBasic = scanObservedBasic || scanBasic
                || scanJourneyBasic;
        // Bukti parsial tidak menimpa snapshot inventory; ia hanya
        // dicatat di log/waiting sampai pindai lengkap membuktikan.
        String proof = "atas=" + scanTopProof
                + ", bawah=" + scanBottomProof
                + ", jendela-lompat=" + scanWindowGap
                + ", target-terbukti=" + scanTargetProven
                + (j1BaselineKnown
                        ? ", hilang-baseline="
                                + CloneLogic.rangeText(
                                        missingFromPass(j1BaselineNumbers))
                        : "");
        refreshScanDiagnostic(null);
        Log.i("TsumaScan", "Pindai belum lengkap saat " + what
                + " bukti " + proof + " " + lastScanDiagnostic);
        store.addLog("Pindai grid belum lengkap saat " + what
                + "; union teramati parsial "
                + CloneLogic.rangeText(observed)
                + (observedBasic ? " + basic" : "") + "; bukti " + proof
                + ". Tidak disimpan sebagai inventory dan tidak dipakai "
                + "untuk Klon/Buat ulang."
                + (lastScanDiagnostic.isEmpty() ? ""
                        : " " + lastScanDiagnostic));
        if (j1VerifyOnly) {
            if ("job2".equals(store.scanOrigin())) store.invalidateJob2Gate();
            finishJob("Periksa clone belum lengkap, anata: yang terbaca "
                    + "baru " + CloneLogic.rangeText(observed)
                    + ". Catatan lama tidak kutimpa sebagai inventory; "
                    + "aku kembali ke " + scanOriginLabel() + ".");
        } else if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            enterWaiting(WAIT_VERIFY_CLONE,
                    "Pindai grid belum lengkap, anata: yang terbaca baru "
                            + CloneLogic.rangeText(observed)
                            + ". "
                            + (scanTargetProven
                                    ? "VMOSCloud" + j1ExpectedNext
                                            + " sudah terbukti dibuat, jadi "
                                            + "tidak akan kubuat ulang; "
                                    : "")
                            + "aku belum bisa membuktikan ketiadaan "
                            + "clone ekstra, jadi aku tidak membuat clone "
                            + "lain. Periksa ulang berarti pindai lengkap "
                            + "lagi; Buat ulang hanya dinilai sesudah "
                            + "pindai lengkap membuktikan target belum ada.",
                    "", 0, 0);
        } else {
            enterWaiting(WAIT_GENERIC,
                    "Pindai grid belum lengkap, anata: yang terbaca baru "
                            + CloneLogic.rangeText(observed)
                            + ". Aku berhenti agar tidak membuat clone "
                            + "dari grid yang belum pasti; periksa layarnya "
                            + "ya, lalu ketuk Periksa ulang.",
                    "", 0, 0);
        }
    }

    /**
     * Pindai lengkap cara versi awal: jangkar atas, union label
     * selama swipe turun kontinu, selesai di bawah no-new-number.
     * Hasil parsial tidak menjadi inventory/baseline/Klon.
     */
    /** Basic terbukti ada hanya bila terlihat live perjalanan ini. */
    private boolean scanBasicProven() {
        return scanJourneyBasic;
    }

    private boolean scanJourneyComplete() {
        return CloneLogic.cloneScanJourneyCompleteProof(
                scanTopProof, scanBottomProof,
                scanJourneyBasic, scanJourneyNumbers,
                scanGridContext, scanDuplicate, scanLastTruncated,
                scanWindowGap);
    }

    private void refreshScanDiagnostic(Snapshot snap) {
        TreeSet<Integer> observed = new TreeSet<>(scanObservedNumbers);
        observed.addAll(scanNumbers);
        boolean observedBasic = scanObservedBasic || scanBasic;
        TreeSet<Integer> missing = j1BaselineKnown
                ? missingFromPass(j1BaselineNumbers)
                : new TreeSet<>();
        lastScanDiagnostic = CloneLogic.cloneScanDiagnostic(
                snap == null ? "" : snap.rootPackage,
                snap == null ? scanHostPackage : hostPackageFor(snap),
                getPackageName(),
                snap == null ? (scanHostStrongSeen
                        ? CloneLogic.CLONE_HOST_STRONG
                        : CloneLogic.CLONE_HOST_NONE)
                        : snap.hostProof,
                scanPhase, scanJourneyBasic, scanJourneyNumbers,
                observedBasic, observed, missing, scanNoNewTicks,
                scanTopProof, scanBottomProof,
                snap != null && snap.hostWindowActive,
                snap != null && snap.hostWindowFocused,
                scanVisibleBasic, scanVisibleNumbers,
                scanWindowGap, scanDuplicate,
                snap != null ? snap.truncated : scanLastTruncated)
                + " lease=" + PanelService.isScanCompactLeaseActive()
                + " panel=" + rectForLog(PanelService.overlayBounds())
                + " mask=" + scanNoMoveMethodMask
                + " tepi-atas=" + scanExactEdgeUp
                + " tepi-bawah=" + scanExactEdgeDown
                + " " + rawTopLabelsForLog(snap)
                + (lastScanMethodDiagnostic.isEmpty() ? ""
                        : " " + lastScanMethodDiagnostic);
    }

    private void logScanDiagnostic(Snapshot snap, String what) {
        refreshScanDiagnostic(snap);
        if (!lastScanDiagnostic.isEmpty()) {
            String line = "Diagnostik pindai " + what + ": "
                    + lastScanDiagnostic;
            store.addLog(line);
            Log.i("TsumaScan", line);
        }
    }

    private boolean scanHostStrongProven() {
        return scanHostStrongSeen
                || (cloneHostLatchedStrong
                        && !scanHostPackage.isEmpty()
                        && scanHostPackage.equals(cloneHostPackage));
    }

    private void tickScan(Snapshot snap, int gen) {
        // Lease ringkas dipastikan tiap tick scan (panel dapat
        // dibuat ulang / waiting baru dibersihkan sesudah beginScan).
        PanelService.setScanCompact(true);
        if (snap.hostAmbiguous) {
            logScanDiagnostic(snap, "host ambigu");
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (host Clone App ambigu)");
            return;
        }
        CloneLogic.Page page = classify(snap);
        if (page != CloneLogic.Page.CLONE_MAIN) {
            if (adoptAdvancedJob1Page(page)) {
                return;
            } else if ((page == CloneLogic.Page.PICK_APP
                    || page == CloneLogic.Page.RENAME_CLONE) && scanBacks < 2) {
                scanBacks++;
                globalBack(gen);
                waitMs(1000);
                extendDeadline(8000);
            } else if (timedOut()) {
                onStageTimeout(snap, "memindai grid Clone App (terbaca: "
                        + CloneLogic.pageLabel(page) + ")");
            }
            return;
        }
        String currentHost = hostPackageFor(snap);
        if (snap.hostAmbiguous || currentHost.isEmpty()) {
            logScanDiagnostic(snap, "host ambigu/belum terbukti");
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (host Clone App ambigu)");
            return;
        }
        if (!scanHostPackage.isEmpty()
                && !scanHostPackage.equals(currentHost)) {
            boolean liveEvidence = scanPhase > 0 || scanDownSwipesExact > 0
                    || scanJourneyStarted;
            logScanDiagnostic(snap, "host berubah di tengah pindai");
            if (!liveEvidence && cloneHostSwitchAllowedNow()
                    && restartIncompleteScan(
                            "host Clone App berubah sebelum bukti live")) {
                return;
            }
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (host berubah di tengah pindai)");
            return;
        }
        scanHostPackage = currentHost;
        if (snap.hostProof >= CloneLogic.CLONE_HOST_STRONG) {
            scanHostStrongSeen = true;
        }
        if (!scanGridLogged) {
            scanGridLogged = true;
            logScanDiagnostic(snap, "grid terlihat");
            if (j1VerifyOnly) {
                store.addLog("Periksa clone: grid Clone App terlihat, "
                        + "mulai pindai lengkap.");
            }
        }
        if (snap.truncated) {
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (layar belum terbaca utuh)");
            return;
        }
        if (CloneLogic.cloneScanAbsoluteDeadlineExceeded(
                scanAbsoluteStartedAt, System.currentTimeMillis())) {
            // Deadline absolut termasuk restart: waiting parsial
            // panel penuh, bukan restart/siklus lagi.
            logScanDiagnostic(snap, "deadline absolut scan");
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (batas waktu absolut pindai)",
                    false);
            return;
        }
        if (timedOut()) {
            // Deadline tahap berlaku juga di grid: osilasi jendela
            // tidak boleh mereset anggaran kemajuan tanpa batas.
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (batas waktu tahap)");
            return;
        }
        int leaseGate = scanCompactLeaseGate();
        if (leaseGate == SCAN_LEASE_HOLD) {
            // Transisi waiting/sentuhan/layout: belum dispatch,
            // belum mask, belum kredit jangkar/ujung, belum restart.
            return;
        }
        if (leaseGate == SCAN_LEASE_FAILED) {
            enterIncompleteScanWaiting(
                    "memindai grid Clone App (panel ringkas scan "
                            + "belum aktif sesudah ditahan terbatas)",
                    false);
            return;
        }
        int before = scanNumbers.size();
        boolean basicBefore = scanBasic;
        CloneGridEvidence gridEvidence = cloneGridEvidence(snap);
        // Union pass hanya dikumpulkan sesudah jangkar atas (fase 1).
        // Label fase atas masuk union teramati/journey live;
        // union turun pass dimulai di jangkar atas.
        TreeSet<Integer> collectInto = scanPhase == 1
                ? scanNumbers : new TreeSet<>();
        String signature = collectCloneLabels(snap, collectInto,
                gridEvidence.gridBounds);
        scanVisibleSignature = signature;
        if (scanDuplicate) {
            logScanDiagnostic(snap, "label duplikat");
            if (restartIncompleteScan(
                    "memindai grid Clone App (label duplikat sesaat)")) {
                return;
            }
            enterWaiting(!j1VerifyOnly
                            && j1IntentPhase
                                    >= CloneLogic.CLONE_INTENT_CONFIRM_SENT
                            ? WAIT_VERIFY_CLONE : WAIT_GENERIC,
                    "Ada label nomor clone yang sama di dua tempat di grid, anata. "
                            + "Aku berhenti agar tidak salah hitung; periksa gridnya ya, "
                            + "lalu ketuk Periksa ulang.",
                    "", 0, 0);
            return;
        }
        int pendingOutcome = evaluateScanPending(signature);
        boolean pendingHold = pendingOutcome == PENDING_HOLD;
        boolean scanMethodsExhausted =
                CloneLogic.cloneScanMethodsExhausted(
                        scanNoMoveMethodMask);
        if (hostConsequentialAllowed(snap)) {
            scanObservedNumbers.addAll(scanVisibleNumbers);
            if (scanVisibleBasic) scanObservedBasic = true;
        }
        boolean grew = scanPhase == 1
                ? scanNumbers.size() != before || scanBasic != basicBefore
                : !scanNumbers.containsAll(scanVisibleNumbers)
                        || (scanVisibleBasic && !scanBasic);
        if (!scanTargetProven
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && CloneLogic.cloneScanTargetProven(j1BaselineKnown,
                        j1BaselineNumbers, scanObservedNumbers,
                        j1ExpectedNext)) {
            scanTargetProven = true;
            store.addLog("VMOSCloud" + j1ExpectedNext
                    + " terbukti dibuat dari label grid; bukti target ini "
                    + "terpisah dari inventory lengkap dan nomor itu tidak "
                    + "akan dibuat ulang.");
        }
        boolean addVisible = gridEvidence.addLabelVisible
                || gridEvidence.createFab;
        boolean searchVisible = gridEvidence.searchVisible;
        if (addVisible) scanSawAddClone = true;
        if (searchVisible) scanSawSearch = true;
        boolean tabContextVisible = gridEvidence.tabContextVisible;
        if (tabContextVisible) scanSawCloneTabContext = true;
        if (gridEvidence.structuralGrid) scanSawGridStructure = true;
        if (searchVisible || gridEvidence.structuralTop) {
            scanSawTopContext = true;
        }
        TreeSet<Integer> currentVisible = new TreeSet<>(scanVisibleNumbers);
        if (scanVisibleBasic) currentVisible.add(0);
        boolean basicFirstRowProof =
                CloneLogic.cloneBasicFirstRowProof(
                        scanVisibleBasic, scanVisibleBasicTop,
                        scanVisibleBasicBottom,
                        gridEvidence.gridBounds == null ? 0
                                : gridEvidence.gridBounds.top,
                        scanVisibleMinNumberedTop);
        boolean topProofNow = gridEvidence.topProof
                && basicFirstRowProof;
        scanGridContext = gridEvidence.structuralGrid
                || gridEvidence.searchVisible
                || gridEvidence.tabContextVisible
                || gridEvidence.addLabelVisible || gridEvidence.createFab
                || gridEvidence.cloneTitle;
        if (scanGridContext) scanSawGridStructure = true;
        if (scanVisibleBasic && scanGridContext) scanSawTopContext = true;
        scanLastTruncated = snap.truncated;
        // Bacaan ujung hanya dikreditkan sesudah swipe terkirim dan
        // grid menetap; tick basi cloud tidak menjadi bukti atas/bawah.
        boolean endCredited = CloneLogic.cloneScanEndReadingCredited(
                false, scanSwipeSinceReading,
                System.currentTimeMillis() - scanLastSwipeAt);
        if (currentVisible.equals(scanPhaseVisible)) {
            if (endCredited && (scanWindowMovedUp
                    || scanWindowMovedDown
                    || scanMethodsExhausted)) {
                scanSameVisibleTicks++;
            } else if (scanSameVisibleTicks < 1) {
                scanSameVisibleTicks = 1;
            }
        } else {
            scanPhaseVisible = new TreeSet<>(currentVisible);
            scanSameVisibleTicks = 1;
        }
        // Union perjalanan live: setiap jendela grid host kuat
        // tahap scan ini, naik maupun turun, asalkan rantainya
        // kontinu. Lompatan jendela dapat melewati nomor, jadi
        // perjalanan ini parsial dan diulang; union live yang
        // sudah terlihat tidak dibuang oleh restart.
        if (hostConsequentialAllowed(snap) && !currentVisible.isEmpty()) {
            if (scanJourneyStarted
                    && !scanJourneyLastVisible.isEmpty()
                    && !scanJourneyLastVisible.equals(currentVisible)
                    && !CloneLogic.cloneScanWindowContinuous(
                            scanJourneyLastVisible, currentVisible)) {
                scanWindowGap = true;
                enterIncompleteScanWaiting(
                        "memindai grid Clone App (jendela grid melompat)");
                return;
            }
            scanJourneyNumbers.addAll(scanVisibleNumbers);
            if (scanVisibleBasic) scanJourneyBasic = true;
            scanJourneyLastVisible = new TreeSet<>(currentVisible);
            scanJourneyStarted = true;
        }

        // Baseline sebelum Klon membuktikan nomor tertentu pasti
        // ada. Bila union perjalanan belum memuatnya, jendela sama
        // tidak pernah menjadi bawah walau semua metode habis:
        // hasil parsial waiting, bukan inventory/baseline/Klon.
        // Target saja tidak membuktikan keberadaan (dapat memang
        // belum tercipta), jadi target tidak masuk syarat ini.
        boolean scanKnownMoreMustExist = j1BaselineKnown
                && !scanJourneyNumbers.containsAll(j1BaselineNumbers);

        // Grid pendek utuh satu jendela (basic-only atau basic +
        // sedikit nomor kontinu): atas dan bawah terbukti
        // bersamaan, jadi inventory live otoritatif walau snapshot
        // lama masih 1-40 sesudah penghapusan manual atau masih
        // kosong sesudah Klon membuat VMOSCloud1. Ini bukan
        // anti-subset dari grid panjang: nomor terkumpul melebihi
        // jendela terlihat, celah nomor, basic bukan baris pertama,
        // geometri bawah tidak terbukti, duplikat, truncasi, atau
        // lompatan jendela tetap parsial. Baseline sesudah Klon
        // tidak menahan scan lengkap ini; decideJob1 tetap menilai
        // exact sole addition/mismatch dari inventory tersebut.
        boolean shortGridBottomWindowProof =
                gridEvidence.gridBounds != null
                && CloneLogic.cloneScanBottomWindowProof(
                        scanDownProgressed, scanVisibleBasic,
                        scanVisibleMaxLabelBottom,
                        gridEvidence.gridBounds.bottom,
                        dp(16),
                        gridEvidence.collectionRowCount > 0
                                && gridEvidence.maxVisibleCollectionRow
                                        >= gridEvidence.collectionRowCount - 1,
                        true);
        boolean shortGridCandidate =
                CloneLogic.cloneShortGridCompleteProof(
                        scanHostStrongProven(), scanGridContext,
                        basicFirstRowProof, scanVisibleNumbers,
                        scanJourneyNumbers,
                        shortGridBottomWindowProof,
                        scanDuplicate, snap.truncated, scanWindowGap,
                        2, 900L);
        if (shortGridCandidate && !pendingHold) {
            String shortGridSignature = currentHost + "|basic@"
                    + scanVisibleBasicTop + "-" + scanVisibleBasicBottom
                    + "|nomor=" + scanVisibleNumbers
                    + "|labelBawah=" + scanVisibleMaxLabelBottom
                    + "|grid=" + gridEvidence.gridBounds.toShortString();
            long shortGridNow = System.currentTimeMillis();
            if (!shortGridSignature.equals(scanShortGridSignature)) {
                scanShortGridSignature = shortGridSignature;
                scanShortGridStableTicks = 1;
                scanShortGridFirstSeenAt = shortGridNow;
            } else {
                scanShortGridStableTicks++;
            }
            if (CloneLogic.cloneShortGridCompleteProof(
                    scanHostStrongProven(), scanGridContext,
                    basicFirstRowProof, scanVisibleNumbers,
                    scanJourneyNumbers, shortGridBottomWindowProof,
                    scanDuplicate, snap.truncated, scanWindowGap,
                    scanShortGridStableTicks,
                    shortGridNow - scanShortGridFirstSeenAt)) {
                scanTopProof = true;
                scanBottomProof = true;
                scanJourneyBasic = true;
                scanJourneyNumbers = new TreeSet<>(scanVisibleNumbers);
                scanNumbers = new TreeSet<>(scanVisibleNumbers);
                scanBasic = true;
                logScanDiagnostic(snap,
                        "grid pendek lengkap satu jendela");
                store.addLog("Pindai grid pendek lengkap: VMOSCloud "
                        + "basic"
                        + (scanNumbers.isEmpty()
                                ? ", tanpa nomor"
                                : " + nomor "
                                        + CloneLogic.rangeText(scanNumbers))
                        + "; catatan lama diganti inventory live ini.");
                finishOriginalScan();
                return;
            }
            status(scanVisibleNumbers.isEmpty()
                    ? "Grid hanya VMOSCloud basic, anata. "
                            + "Aku pastikan menetap dulu ya."
                    : "Grid pendek VMOSCloud basic + nomor "
                            + CloneLogic.rangeText(scanVisibleNumbers)
                            + ", anata. Aku pastikan menetap dulu ya.");
            waitRawMs(500L);
            return;
        }
        scanShortGridSignature = "";
        scanShortGridStableTicks = 0;
        scanShortGridFirstSeenAt = 0L;
        if (pendingHold) return;

        if (scanPhase == 0) {
            int smallestVisible = currentVisible.isEmpty()
                    ? Integer.MAX_VALUE : currentVisible.first();
            if (smallestVisible < scanTopBestVisible) {
                scanTopBestVisible = smallestVisible;
                scanNoTopProgressTicks = 0;
            } else if (endCredited && (scanWindowMovedUp
                    || scanMethodsExhausted)) {
                scanNoTopProgressTicks++;
            }
            scanSwipeSinceReading = false;
            // Bukti atas sejati, bukan label basic saja: node basic
            // tetap terekspos pada jendela bawah cloud 2.0.49.
            boolean topAnchor = CloneLogic.cloneScanTopAnchorProof(
                    scanGridContext, topProofNow,
                    scanSameVisibleTicks, scanNoTopProgressTicks,
                    scanDuplicate, snap.truncated,
                    scanMethodsExhausted, scanMovedUp,
                    scanExactEdgeUp);
            if (!topAnchor && scanMethodsExhausted) {
                // Gerakan cloud dapat muncul sesudah semua metode
                // terlanjur dimask dari snapshot basi (11-23 lalu
                // 3-23). Satu siklus ulang terbatas; sesudah itu
                // terminal waiting parsial panel penuh, bukan
                // berputar tanpa deadline (cloud 2.0.63).
                if (scanTopMethodCycles >= 1 || scanScrolls >= 60) {
                    logScanDiagnostic(snap,
                            "metode habis tanpa bukti atas, terminal");
                    enterIncompleteScanWaiting(
                            "kembali ke atas grid Clone App "
                                    + "(semua metode gulir tidak "
                                    + "menggerakkan jendela ke basic)",
                            false);
                    return;
                }
                scanTopMethodCycles++;
                scanNoMoveMethodMask = 0;
                scanExactEdgeUp = false;
                scanExactEdgeDown = false;
                logScanDiagnostic(snap,
                        "metode habis tanpa bukti atas, siklus ulang");
            }
            if (!topAnchor) {
                if (!scanSwipe(snap, false, gen,
                        "kembali ke atas grid Clone App")) {
                    enterIncompleteScanWaiting(
                            "kembali ke atas grid Clone App "
                                    + "(swipe ditolak sistem/panel)");
                }
                return;
            }
            scanTopProof = true;
            scanPhase = 1;
            scanScrolls = 0;
            scanPhaseVisible = new TreeSet<>(currentVisible);
            scanSameVisibleTicks = 1;
            scanDownAttempts = 0;
            scanNoNewTicks = 0;
            scanDownProgressed = false;
            scanDownSwipesExact = 0;
            scanNoMoveMethodMask = 0;
            scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
            scanPendingSemanticExactRejected = false;
            scanPendingSignature = "";
            scanPendingStableReadings = 0;
            scanWindowMoved = false;
            scanWindowMovedUp = false;
            scanWindowMovedDown = false;
            scanExactEdgeUp = false;
            scanExactEdgeDown = false;
            scanSemanticNoCandidateTicks = 0;
                // Union turun dimulai persis di jangkar atas, seperti
            // versi awal. Keputusan lengkap memakai union perjalanan
            // live, bukan seed/basic teramati sesi ini.
            scanNumbers = new TreeSet<>(scanVisibleNumbers);
            scanBasic = scanVisibleBasic;
            logScanDiagnostic(snap, "jangkar atas");
            status("Sudah di atas grid. Aku pindai turun ya, anata.");
            if (!scanSwipe(snap, true, gen,
                    "memindai turun grid Clone App")) {
                enterIncompleteScanWaiting(
                        "memindai turun grid Clone App "
                                + "(swipe ditolak sistem/panel)");
                return;
            }
            scanDownAttempts++;
            scanDownSwipesExact++;
            return;
        }

        if (scanPhase == 1) {
            if (grew || scanWindowMovedDown) scanDownProgressed = true;
            // Bounce/metode habis hanya bukti bawah pada jendela
            // bawah geometris; jangkar atas/tengah yang macet
            // tidak pernah menjadi inventory lengkap.
            boolean bottomWindowProof =
                    CloneLogic.cloneScanBottomWindowProof(
                            scanDownProgressed, scanVisibleBasic,
                            scanVisibleMaxLabelBottom,
                            gridEvidence.gridBounds == null ? 0
                                    : gridEvidence.gridBounds.bottom,
                            dp(16),
                            gridEvidence.collectionRowCount > 0
                                    && gridEvidence.maxVisibleCollectionRow
                                            >= gridEvidence.collectionRowCount - 1,
                            gridEvidence.gridBounds != null);
            if (grew) scanNoNewTicks = 0;
            else if (bottomWindowProof
                    && CloneLogic.cloneScanNoNewCredited(
                    false, scanSwipeSinceReading,
                    System.currentTimeMillis() - scanLastSwipeAt,
                    scanWindowMoved, scanExactEdgeDown,
                    scanKnownMoreMustExist)) {
                scanNoNewTicks++;
            }
            scanSwipeSinceReading = false;
            boolean bottomProof =
                    CloneLogic.cloneScanOriginalBottomProof(
                            scanTopProof, scanNoNewTicks,
                            scanDuplicate, snap.truncated,
                            scanMethodsExhausted
                                    && !scanKnownMoreMustExist,
                            scanExactEdgeDown);
            if (!bottomProof && scanMethodsExhausted) {
                // Terminal, bukan siklus mask-reset: union lengkap
                // selesai di bawah; union parsial waiting panel
                // penuh (cloud 2.0.63 mask 8190 berulang).
                int terminal = CloneLogic.cloneScanBottomTerminal(
                        scanTopProof, true,
                        scanKnownMoreMustExist || !bottomWindowProof,
                        scanJourneyBasic, scanJourneyNumbers.size(),
                        scanGridContext, scanDuplicate,
                        snap.truncated, scanWindowGap);
                if (terminal == CloneLogic.SCAN_BOTTOM_FINISH) {
                    scanBottomProof = true;
                    logScanDiagnostic(snap,
                            "bawah metode habis union lengkap");
                    finishOriginalScan();
                    return;
                }
                logScanDiagnostic(snap,
                        "metode habis union parsial, terminal");
                enterIncompleteScanWaiting(
                        "memindai turun grid Clone App "
                                + "(semua metode gulir tidak "
                                + "menggerakkan jendela dan union "
                                + "belum lengkap)",
                        false);
                return;
            }
            if (!bottomProof && scanDownAttempts >= 60) {
                logScanDiagnostic(snap, "batas percobaan turun");
                enterIncompleteScanWaiting(
                        "memindai turun grid Clone App "
                                + "(batas percobaan gulir turun)",
                        false);
                return;
            }
            if (!bottomProof) {
                if (!scanSwipe(snap, true, gen,
                        "memindai turun grid Clone App",
                        scanDownAttempts)) {
                    enterIncompleteScanWaiting(
                            "memindai turun grid Clone App "
                                    + "(swipe ditolak sistem/panel)");
                    return;
                }
                scanDownAttempts++;
                scanDownSwipesExact++;
                return;
            }
            scanBottomProof = true;
            logScanDiagnostic(snap, "bawah no-new");
            // Selesai di bawah seperti versi awal. Swipe balik
            // hanya navigasi dan bukan gerbang bukti; tahap
            // berikutnya (Tambah clone/periksa selesai/scan baru
            // dari fase atas) menangani posisi grid apa adanya.
            finishOriginalScan();
        }
    }

    /**
     * Selesai perjalanan sederhana versi awal: jangkar atas +
     * union live jendela kontinu + bawah no-new-number adalah
     * lengkap, dan union itu inventory-nya. Exact sole addition
     * sesudah Klon dinilai terpisah di decideJob1.
     */
    private void finishOriginalScan() {
        if (!scanHostStrongProven()) {
            enterIncompleteScanWaiting(
                    "menyelesaikan pindai grid Clone App"
                            + " (host belum terbukti kuat)");
            return;
        }
        scanComplete = scanJourneyComplete();
        if (!scanComplete) {
            enterIncompleteScanWaiting(
                    "menyelesaikan pindai grid Clone App"
                            + " (jangkar atas/bawah/konteks grid"
                            + " belum terbukti)");
            return;
        }
        // Scan lengkap selesai: panel pulih ke home sebelum
        // keputusan/tahap berikutnya. Inventory yang diputuskan
        // adalah union perjalanan live, bukan viewport bawah.
        PanelService.setScanCompact(false);
        scanNumbers = new TreeSet<>(scanJourneyNumbers);
        scanBasic = scanJourneyBasic;
        if (!lastScanDiagnostic.isEmpty()) {
            store.addLog("Diagnostik pindai selesai: "
                    + lastScanDiagnostic);
        }
        if (j1VerifyOnly) {
            store.addLog("Periksa clone: pindai lengkap selesai, "
                    + "menyimpan snapshot bersama lalu kembali ke "
                    + scanOriginLabel() + ".");
        }
        // Cloud 2.0.67: union lengkap atas/bawah tetapi UI
        // kembali waiting dan tidak ada resume/create. Hasil
        // lengkap wajib diteruskan eksplisit ke DECIDE pada
        // tick berikut: waiting lama yang sudah dipilih untuk
        // Periksa ulang dibersihkan, sisa wait swipe tidak
        // menahan keputusan, dan tick dijadwalkan ulang dari
        // transisi ini (bukan mengandalkan loop lama/panel).
        if (CloneLogic.cloneScanCompleteResumeAllowed(
                scanComplete, running, paused)) {
            clearWaitingState();
            waitUntil = 0L;
            setStage(S1_DECIDE, 10000);
            store.addLog("Pindai lengkap diteruskan ke keputusan "
                    + "resume: union "
                    + CloneLogic.rangeText(scanNumbers)
                    + (scanBasic ? " + basic" : "")
                    + "; nomor yang sudah ada tidak dibuat ulang.");
            scheduleTick();
            PanelService.refresh(this);
            return;
        }
        setStage(S1_DECIDE, 10000);
    }

    private String scanOriginLabel() {
        String origin = store == null ? "" : store.scanOrigin();
        if ("job1".equals(origin)) return "Pekerjaan 1";
        if ("job2".equals(origin)) return "Pekerjaan 2";
        if ("clone".equals(origin)) return "tab Clone";
        return "halaman asal";
    }

    private String scanSource() {
        if (j1VerifyOnly) {
            String origin = store.scanOrigin();
            if ("job1".equals(origin)) return "Periksa Pekerjaan 1";
            if ("job2".equals(origin)) return "Periksa ulang Pekerjaan 2";
            return "Tab Clone";
        }
        return "Pekerjaan 1";
    }

    private void decideJob1() {
        if (!scanHostStrongProven()) {
            enterIncompleteScanWaiting(
                    "memutuskan clone dari pindai"
                            + " (host belum terbukti kuat)");
            return;
        }
        boolean completeProof = scanComplete && scanJourneyComplete();
        if (!completeProof) {
            enterIncompleteScanWaiting(
                    "memutuskan clone dari pindai yang belum lengkap"
                            + " (union perjalanan "
                            + CloneLogic.rangeText(scanJourneyNumbers)
                            + ")");
            return;
        }
        if (!j1VerifyOnly
                && j1IntentPhase < CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && !scanBasicProven()
                && restartIncompleteScan(
                        "membuktikan VMOSCloud basic sebelum membuat clone")) {
            // Basic dapat berkedip hilang dari snapshot virtualisasi.
            // Pindai ulang otomatis dari jangkar atas sebelum
            // snapshot basic=false menimpa catatan atau waiting manual.
            return;
        }
        int recordedHighest = store.cloneHighest();
        // Inventory live apa adanya: clone yang dihapus manual di
        // luar Tsuma (mis. 10 lalu tinggal 5) tercatat menyusut
        // dan nomor berikutnya menyesuaikan, bukan ditolak karena
        // snapshot lama lebih besar.
        String source = scanSource();
        // Sesudah Klon, snapshot hanya ditimpa bila exact sole
        // addition terbukti (atau target memang belum ada persis
        // baseline). Mismatch/belum lengkap menunggu tanpa
        // menimpa catatan dengan hasil yang belum pasti.
        boolean verifyPending = j1IntentPhase
                >= CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && j1ExpectedNext > 0;
        int earlyVerify = verifyPending
                ? CloneLogic.cloneVerifyDecision(j1BaselineNumbers,
                        j1BaselineKnown, scanNumbers, j1ExpectedNext)
                : CloneLogic.CLONE_VERIFY_EXACT;
        boolean recreateOk = verifyPending && j1RecreateRequested
                && CloneLogic.cloneCreationAllowedAfterScan(true,
                        j1IntentPhase, true, j1BaselineKnown,
                        j1BaselineNumbers, scanNumbers, j1ExpectedNext);
        if (!verifyPending
                || earlyVerify == CloneLogic.CLONE_VERIFY_EXACT
                || earlyVerify == CloneLogic.CLONE_VERIFY_NONE_YET
                || recreateOk) {
            store.saveCloneScan(scanBasicProven(), scanNumbers,
                    System.currentTimeMillis(), source, true);
        }
        int highest = CloneLogic.highest(scanNumbers);
        TreeSet<Integer> gaps = CloneLogic.gaps(scanNumbers);
        store.addLog("Pindai lengkap (" + source + "): "
                + CloneLogic.rangeText(scanNumbers)
                + (scanBasicProven() ? " + basic" : " (basic tidak ada)")
                + (gaps.isEmpty() ? "." : "; kosong dicatat: "
                        + CloneLogic.rangeText(gaps) + "."));

        if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT
                && j1ExpectedNext > 0) {
            int verifyDecision = CloneLogic.cloneVerifyDecision(
                    j1BaselineNumbers, j1BaselineKnown, scanNumbers,
                    j1ExpectedNext);
            if (verifyDecision == CloneLogic.CLONE_VERIFY_EXACT) {
                store.addLog("VMOSCloud" + j1ExpectedNext
                        + " terbukti satu-satunya clone baru dari baseline "
                        + CloneLogic.rangeText(j1BaselineNumbers)
                        + ", anata; tidak ada nomor ekstra.");
                markProgress();
                j1ExpectedNext = 0;
                j1BaselineNumbers = new TreeSet<>();
                j1BaselineKnown = false;
                verifyRescans = 0;
                j1RecreateRequested = false;
                        setCloneIntentPhase(CloneLogic.CLONE_INTENT_NONE);
            } else if (verifyDecision
                    == CloneLogic.CLONE_VERIFY_MISMATCH) {
                j1RecreateRequested = false;
                        enterWaiting(WAIT_VERIFY_CLONE,
                        "Sesudah Klon kukirim, pindai lengkap membuktikan "
                                + "hasil grid tidak persis VMOSCloud"
                                + j1ExpectedNext
                                + " sebagai satu-satunya clone baru, anata. "
                                + "Terbaca sekarang: "
                                + CloneLogic.rangeText(scanNumbers)
                                + ". Target/ekstra yang sudah ada tidak "
                                + "kubuat lagi dan aku tidak lanjut ke "
                                + "nomor berikutnya. Periksa ulang berarti "
                                + "pindai lengkap lagi; Buat ulang hanya "
                                + "dinilai bila pindai lengkap membuktikan "
                                + "target belum ada dan tidak ada ekstra.",
                        "", 0, 0);
                return;
            } else if (verifyDecision
                    == CloneLogic.CLONE_VERIFY_INCOMPLETE) {
                j1RecreateRequested = false;
                        enterWaiting(WAIT_VERIFY_CLONE,
                        "Hasil Klon VMOSCloud" + j1ExpectedNext
                                + " belum bisa kubuktikan dari baseline, "
                                + "anata. Pindai lengkap terbaca "
                                + CloneLogic.rangeText(scanNumbers)
                                + ", tetapi baseline sebelum Klon "
                                + (j1BaselineKnown
                                        ? CloneLogic.rangeText(
                                                j1BaselineNumbers)
                                        : "tidak diketahui")
                                + ". Aku tidak maju dan tidak membuat "
                                + "ulang; periksa ulang gridnya ya.",
                        "", 0, 0);
                return;
            } else if (j1RecreateRequested
                    && CloneLogic.cloneCreationAllowedAfterScan(true,
                            j1IntentPhase, true, j1BaselineKnown,
                            j1BaselineNumbers, scanNumbers,
                            j1ExpectedNext)) {
                // Satu-satunya jalan membuka fase Klon lama: scan
                // lengkap persis baseline, target belum ada, tertinggi
                // target-1, dan tidak ada tambahan/ekstra.
                store.addLog("Buat ulang VMOSCloud" + j1ExpectedNext
                        + " diizinkan oleh pindai lengkap: inventory "
                        + "persis baseline "
                        + CloneLogic.rangeText(j1BaselineNumbers)
                        + ", target belum ada dan tidak ada ekstra.");
                markProgress();
                j1ExpectedNext = 0;
                j1BaselineNumbers = new TreeSet<>();
                j1BaselineKnown = false;
                verifyRescans = 0;
                j1RecreateRequested = false;
                        setCloneIntentPhase(CloneLogic.CLONE_INTENT_NONE);
            } else if (verifyRescans < 1) {
                verifyRescans++;
                status("VMOSCloud" + j1ExpectedNext
                        + " belum terbukti. Aku pindai ulang, belum membuat clone lain ya, anata.");
                beginScan();
                setStage(S1_OPEN, 30000);
                launchCloneApp();
                return;
            } else {
                enterWaiting(WAIT_VERIFY_CLONE,
                        "VMOSCloud" + j1ExpectedNext
                                + " belum terbukti ada sesudah pindai "
                                + "lengkap, anata. Periksa ulang berarti "
                                + "pindai lengkap lagi; Buat ulang hanya "
                                + "berjalan bila pindai itu membuktikan "
                                + "target belum ada dan tidak ada ekstra.",
                        "", 0, 0);
                return;
            }
        }

        if (!j1VerifyOnly
                && j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            enterWaiting(WAIT_VERIFY_CLONE,
                    "Hasil Klon sebelumnya belum pasti, anata, jadi aku "
                            + "tidak membuat clone lain dari pindai ini. "
                            + "Periksa ulang berarti pindai lengkap lagi.",
                    "", 0, 0);
            return;
        }

        if (j1VerifyOnly) {
            finishJob("Periksa selesai, anata. Clone yang ada: "
                    + CloneLogic.rangeText(scanNumbers)
                    + (scanBasicProven() ? ", plus basic."
                            : ", basic tidak ada.")
                    + (gaps.isEmpty() ? "" : " Kosong dicatat: "
                            + CloneLogic.rangeText(gaps) + "."));
            return;
        }

        if (pendingManualStart > 0) {
            int pendingContinuation = CloneLogic.job1Continuation(
                    scanNumbers, pendingManualStart, pendingManualEnd);
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    scanNumbers, pendingManualStart, pendingManualEnd);
            // Rentang yang sebagian sudah terbukti ada secara
            // kontinu (mis. manual 23-24, scan lengkap 1-23)
            // adalah resume ke 24, bukan waiting manual baru.
            boolean pendingOk = CloneLogic.job1PendingRangeAdoptable(
                            pendingContinuation)
                    || CloneLogic.job1RangeResumeAllowed(
                            scanNumbers, pendingManualStart,
                            pendingManualEnd);
            if (!pendingOk) {
                int pendingStart = pendingManualStart;
                int pendingEnd = pendingManualEnd;
                pendingManualStart = 0;
                pendingManualEnd = 0;
                store.saveJob1PendingRange(0, 0);
                if (j1Manual) enterWaitingManual(check, "");
                else enterWaitingAutoRange(pendingStart, pendingEnd, "");
                return;
            }
            j1ManualStart = pendingManualStart;
            j1ManualEnd = pendingManualEnd;
            j1TargetEnd = j1ManualEnd;
            j1ManualValidated = true;
            pendingManualStart = 0;
            pendingManualEnd = 0;
            store.saveJob1PendingRange(0, 0);
            store.setJob1Manual(j1Manual);
            if (j1Manual) store.setManual(j1ManualStart, j1ManualEnd);
            else store.setAutoRange(j1ManualStart, j1ManualEnd);
            store.saveJob1Range(j1Manual, j1ManualStart, j1ManualEnd);
            saveContext();
        }

        if (CloneLogic.job1Continuation(scanNumbers,
                j1ManualStart, j1ManualEnd) == 0) {
            finishJob("Selesai, anata. Rentang "
                    + (j1Manual ? "manual " : "otomatis ")
                    + j1ManualStart + "–" + j1ManualEnd
                    + " sudah terbukti ada semua; tidak kubuat clone lain."
                    + (scanBasicProven() ? ""
                            : " Catatan: VMOSCloud basic tidak terlihat "
                                    + "di grid."));
            return;
        }
        if (!scanBasicProven()) {
            enterWaiting(WAIT_GENERIC,
                    "VMOSCloud basic belum kutemukan di grid, anata. Aku tidak "
                            + "membuat clone tanpa basic yang jelas; periksa gridnya ya, "
                            + "lalu ketuk Periksa ulang.",
                    "", 0, 0);
            return;
        }
        if (!j1ManualValidated) {
            int continuation = CloneLogic.job1Continuation(
                    scanNumbers, j1ManualStart, j1ManualEnd);
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    scanNumbers, j1ManualStart, j1ManualEnd);
            // Validasi awal manual menuntut start=tertinggi+1;
            // resume sesudah scan lengkap boleh start sudah ada
            // asalkan start..tertinggi kontinu dan berikutnya
            // persis di dalam Sampai (23 ada -> buat 24 saja).
            boolean rangeOk = continuation > 0
                    || CloneLogic.job1RangeResumeAllowed(
                            scanNumbers, j1ManualStart,
                            j1ManualEnd);
            if (!rangeOk) {
                if (j1Manual) enterWaitingManual(check, "");
                else enterWaitingAutoRange(j1ManualStart, j1ManualEnd, "");
                return;
            }
            j1ManualValidated = true;
            j1TargetEnd = j1ManualEnd;
            saveContext();
        }

        if (recordedHighest != highest) {
            store.addLog("Catatan tertinggi disinkronkan dari VMOSCloud"
                    + recordedHighest + " ke VMOSCloud" + highest
                    + " dari pindai sebenarnya.");
        }
        int next = CloneLogic.job1Continuation(
                scanNumbers, j1ManualStart, j1ManualEnd);
        if (next == 0) {
            finishJob("Selesai, anata. Rentang "
                    + (j1Manual ? "manual " : "otomatis ")
                    + j1ManualStart + "–" + j1ManualEnd
                    + " semuanya terbukti ada; aku berhenti tepat di "
                    + j1ManualEnd + ".");
            return;
        }
        if (next < 0) {
            if (j1Manual) {
                CloneLogic.ManualCheck check = CloneLogic.validateManual(
                        scanNumbers, j1ManualStart, j1ManualEnd);
                enterWaitingManual(check,
                        "Rentang manualmu belum bisa kulanjutkan dengan "
                                + "aman, anata. Nomor kosong hanya kucatat "
                                + "dan tidak kuisi diam-diam. ");
            } else {
                enterWaitingAutoRange(j1ManualStart, j1ManualEnd, "");
            }
            return;
        }
        if (scanNumbers.contains(next) || next != highest + 1
                || !CloneLogic.cloneCreationAllowedAfterScan(true,
                        j1IntentPhase, j1RecreateRequested,
                        j1BaselineKnown, j1BaselineNumbers, scanNumbers,
                        next)) {
            enterWaiting(WAIT_GENERIC,
                    "Pindai lengkap terbaca "
                            + CloneLogic.rangeText(scanNumbers)
                            + ", anata, jadi VMOSCloud" + next
                            + " bukan target berikutnya yang aman. Aku "
                            + "tidak membuat clone dari keadaan ini; "
                            + "periksa ulang rentang/gridnya ya.",
                    "", 0, 0);
            return;
        }
        j1ExpectedNext = next;

        if (j1ExpectedNext > j1TargetEnd) {
            finishJob("Selesai, anata. Target clone sudah tercapai.");
            return;
        }
        j1BaselineNumbers = new TreeSet<>(scanNumbers);
        j1BaselineKnown = true;
        j1CreationScanProven = true;
        status("Aku buat VMOSCloud" + j1ExpectedNext + " ya, anata.");
        chooseScrolls = 0;
        resetRenameState();
        if (attemptsForExpected != j1ExpectedNext
                || j1IntentPhase
                        >= CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED) {
            // Grid terbukti belum punya target dan Klon belum terkirim:
            // target yang sama mendapat budget FAB/PILIH segar, bukan
            // waiting “Pilih APP belum tampil” dari attempt lama.
            attemptsForExpected = j1ExpectedNext;
            addAttempts = 0;
            chooseAttempts = 0;
            blacklistedAddBounds.clear();
            lastAddBounds = "";
        }
        confirmAttempts = 0;
        scanAutoRestarts = 0;
        creationBoundaryMask = 0;
        lastCloneButtonX = 0;
        lastCloneButtonY = 0;
        creationBoundaryMask = 0;
        setCloneIntentPhase(CloneLogic.CLONE_INTENT_TARGET);
        setStage(S1_ADD, 30000);
        creationBoundary(1, "Target VMOSCloud" + j1ExpectedNext + " terkunci.");
    }

    private boolean job1CreationTargetGuard() {
        if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
            enterWaiting(WAIT_VERIFY_CLONE,
                    "Hasil Klon VMOSCloud" + j1ExpectedNext
                            + " sebelumnya belum pasti, anata. Aku tidak "
                            + "menekan Tambah/PILIH/Klon lagi; Periksa "
                            + "ulang berarti pindai grid secara lengkap.",
                    "", 0, 0);
            return false;
        }
        if (!j1CreationScanProven) {
            beginScan();
            setStage(S1_OPEN, 30000);
            status("Kupindai grid secara lengkap dulu sebelum membuat "
                    + "VMOSCloud" + j1ExpectedNext + " ya, anata.");
            store.addLog("Pembuatan VMOSCloud" + j1ExpectedNext
                    + " ditahan: baseline belum berasal dari scan "
                    + "lengkap segar dalam run ini.");
            launchCloneApp();
            return false;
        }
        if (CloneLogic.job1TargetAllowed(j1ExpectedNext,
                j1ManualStart, j1ManualEnd, j1VerifyOnly,
                pendingManualStart > 0)) return true;
        enterWaiting(WAIT_GENERIC,
                "Target VMOSCloud" + j1ExpectedNext
                        + " berada di luar rentang terkunci "
                        + j1ManualStart + "–" + j1ManualEnd
                        + ", anata. Aku tidak melanjutkan pembuatan di "
                        + "luar rentang itu; periksa ulang atau berhenti ya.",
                "", 0, 0);
        return false;
    }

    private void tickAdd(Snapshot snap, int gen) {
        if (!job1CreationTargetGuard()) return;
        CloneLogic.Page page = classify(snap);
        if (page == CloneLogic.Page.PICK_APP) {
            setStage(S1_CHOOSE, 30000);
            return;
        }
        if (page == CloneLogic.Page.RENAME_CLONE) {
            setStage(S1_RENAME, 20000);
            return;
        }
        if (page != CloneLogic.Page.CLONE_MAIN) {
            if (timedOut()) onStageTimeout(snap, "mencari halaman utama Clone App (terbaca: "
                    + CloneLogic.pageLabel(page) + ")");
            return;
        }
        if (!hostConsequentialAllowed(snap)) {
            // Grid provisional/ambigu tidak boleh diketuk Tambah.
            // Pindai ulang dari grid ini untuk bukti host kuat;
            // baseline/target tidak diubah oleh gerbang ini.
            beginScan();
            setStage(S1_SCAN, 90000);
            status("Kupastikan dulu grid Clone App-nya ya, anata.");
            return;
        }
        if (addAttempts >= 2) {
            enterWaiting(WAIT_GENERIC,
                    "Aku masih di grid Clone App, anata; ketukan tombol "
                            + "tambah belum membuka Pilih APP (panel mungkin "
                            + "menutupinya). Teks terlihat: "
                            + visibleButtonLabels(snap)
                            + ". Geser panelnya ya, lalu ketuk Periksa ulang.",
                    "", 0, 0);
            return;
        }
        // Id eksplisit iv_btn_create menang atas label/geometri: snapshot
        // cloud exact menaruhnya di [548,888][660,1000] tanpa desc,
        // sedangkan iv_btn_game di bawahnya bukan tombol tambah.
        CloneGridEvidence gridEvidence = cloneGridEvidence(snap);
        Node createFab = gridEvidence.createFabNode;
        if (createFab != null && createFab.enabled) {
            String boundsKey = createFab.bounds.left + ","
                    + createFab.bounds.top + "," + createFab.bounds.right
                    + "," + createFab.bounds.bottom;
            if (!blacklistedAddBounds.contains(boundsKey)) {
                lastAddBounds = boundsKey;
                boolean tapped = tapNode(createFab, gen);
                addAttempts++;
                if (tapped) {
                    store.addLog("Tombol buat clone kuketuk dari id "
                            + "iv_btn_create di pusat node "
                            + createFab.bounds.centerX() + ","
                            + createFab.bounds.centerY()
                            + " (percobaan " + addAttempts + ").");
                    addTapAtMs = System.currentTimeMillis();
                    waitMs(1200);
                    setStage(S1_CHOOSE, 30000);
                } else waitMs(900);
                return;
            }
        }
        // Node eksplisit “Tambah clone” dapat duplikat dan clickable=false.
        // Pilih yang valid paling bawah dulu (terbukti membuka Pilih APP);
        // percobaan kedua memakai duplikat berikutnya. Ancestor besar
        // ditolak clickableAncestor(), jadi gesture jatuh di pusat FAB,
        // bukan pusat kontainer/tab Temukan.
        java.util.List<Node> exactAdds = new ArrayList<>();
        java.util.Map<Node, Integer> exactScores = new java.util.HashMap<>();
        java.util.Set<String> seenBounds = new java.util.HashSet<>();
        boolean explicitAddSeen = false;
        for (Node n : snap.nodes) {
            if (!isCloneHostPackage(snap, n.pkg) || !n.visible || !n.enabled
                    || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            String label = n.label().trim().toLowerCase(Locale.ROOT);
            if (label.equals("tambah clone") || label.equals("add clone")
                    || label.equals("tambah klon") || label.equals("add a clone")) {
                explicitAddSeen = true;
            }
            int score = CloneLogic.exactAddCloneScore(n.label(),
                    n.bounds.left, n.bounds.top, n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH, snap.density);
            String boundsKey = n.bounds.left + "," + n.bounds.top + ","
                    + n.bounds.right + "," + n.bounds.bottom;
            if (score >= 0 && seenBounds.add(boundsKey)
                    && !blacklistedAddBounds.contains(boundsKey)) {
                exactAdds.add(n);
                exactScores.put(n, score);
            }
        }
        exactAdds.sort((a, b) -> Integer.compare(
                exactScores.get(b), exactScores.get(a)));
        if (!exactAdds.isEmpty()) {
            Node add = exactAdds.get(Math.min(addAttempts, exactAdds.size() - 1));
            lastAddBounds = add.bounds.left + "," + add.bounds.top + ","
                    + add.bounds.right + "," + add.bounds.bottom;
            // Ketuk node FAB sendiri: pusat log = pusat gesture persis.
            boolean tapped = tapNode(add, gen);
            addAttempts++;
            if (tapped) {
                store.addLog("Tombol Tambah clone kuketuk di pusat node "
                        + add.bounds.centerX() + "," + add.bounds.centerY()
                        + " (percobaan " + addAttempts + ").");
                addTapAtMs = System.currentTimeMillis();
                waitMs(1200);
                setStage(S1_CHOOSE, 30000);
            } else waitMs(900);
            return;
        }
        if (explicitAddSeen) {
            // Label eksplisit ada tetapi geometri/blacklist menolak semua:
            // jangan jatuh ke heuristik buta yang bisa mengenai sel clone.
            if (timedOut() || addAttempts >= 2) {
                enterWaiting(WAIT_GENERIC,
                        "Tombol Tambah clone terlihat tetapi posisinya tidak aman "
                                + "untuk kuketuk, anata. Aku berhenti daripada "
                                + "mengetuk tab/sel yang salah; periksa layarnya ya.",
                        "", 0, 0);
            } else waitMs(900);
            return;
        }
        Node plus = snap.findExact("+");
        if (plus != null && isCloneHostPackage(snap, plus.pkg)
                && CloneLogic.addCloneCandidateScore(plus.label(),
                        plus.bounds.left, plus.bounds.top,
                        plus.bounds.right, plus.bounds.bottom,
                        snap.screenW, snap.screenH, snap.density) >= 0) {
            boolean tappedPlus = tapNode(plus, gen);
            addAttempts++;
            if (tappedPlus) {
                addTapAtMs = System.currentTimeMillis();
                waitMs(1200);
                setStage(S1_CHOOSE, 30000);
            } else waitMs(900);
            return;
        }
        Node best = null;
        int bestScore = -1;
        float density = getResources().getDisplayMetrics().density;
        for (Node n : snap.nodes) {
            if (!isCloneHostPackage(snap, n.pkg) || !n.clickable || !n.visible
                    || !n.enabled || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            String label = n.label();
            if (n.resId != null && (n.resId.endsWith("/iv_btn_game")
                    || n.resId.equals("iv_btn_game"))) continue;
            if (CloneLogic.isBasicLabel(label)
                    || CloneLogic.parseCloneNumber(label) != null) continue;
            int score = CloneLogic.addCloneCandidateScore(label,
                    n.bounds.left, n.bounds.top, n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH, density);
            if (score > bestScore) { bestScore = score; best = n; }
        }
        if (best != null) {
            boolean tappedBest = tapNode(best, gen);
            addAttempts++;
            if (tappedBest) {
                store.addLog("Tombol tambah kuketuk dari posisinya di kanan bawah grid, "
                        + "di atas tab navigasi Clone App.");
                addTapAtMs = System.currentTimeMillis();
                waitMs(1200);
                setStage(S1_CHOOSE, 30000);
            } else waitMs(900);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari tombol tambah clone");
    }

    private void tickChooseApp(Snapshot snap, int gen) {
        if (!job1CreationTargetGuard()) return;
        CloneLogic.Page page = classify(snap);
        if (page == CloneLogic.Page.RENAME_CLONE) {
            setStage(S1_RENAME, 20000);
            return;
        }
        if (page == CloneLogic.Page.CLONE_MAIN) {
            if (!CloneLogic.creationTransitionSettled(addTapAtMs,
                    System.currentTimeMillis())) {
                // Pilih APP mungkin masih membuka; jangan ketuk FAB lagi.
                waitMs(700);
                return;
            }
            if (addAttempts < 2) {
                status("Masih di grid, anata. Aku coba tombol tambah lagi ya.");
                setStage(S1_ADD, 30000);
            } else {
                enterWaiting(WAIT_GENERIC,
                        "Aku masih di grid Clone App, anata; ketukan tombol "
                                + "tambah belum membuka Pilih APP (panel mungkin "
                                + "menutupinya). Teks terlihat: "
                                + visibleButtonLabels(snap)
                                + ". Geser panelnya ya, lalu ketuk Periksa ulang.",
                        "", 0, 0);
            }
            return;
        }
        if (page != CloneLogic.Page.PICK_APP) {
            logUnknownJob1Page(snap, "menunggu halaman Pilih APP");
            if (timedOut()) onStageTimeout(snap, "menunggu halaman Pilih APP (terbaca: "
                    + CloneLogic.pageLabel(page) + ")");
            return;
        }
        if (!hostConsequentialAllowed(snap)) {
            if (timedOut()) {
                enterWaiting(WAIT_GENERIC,
                        "Halaman Pilih APP belum terbukti berasal dari "
                                + "Clone App yang sama, anata. Aku tidak "
                                + "menekan PILIH; periksa layarnya ya, "
                                + "lalu ketuk Lanjut.",
                        "", 0, 0);
            } else waitMs(700);
            return;
        }
        if (creationBoundary(2, "Halaman Pilih APP terbaca.")) return;
        if (chooseAttempts >= 2) {
            enterWaiting(WAIT_GENERIC,
                    "VMOSCloud basic sudah kupilih tetapi halaman Ubah nama/ikon belum tampil, anata. "
                            + "Teks terlihat: " + visibleButtonLabels(snap)
                            + ". Aku berhenti mengetuk ulang; periksa layarnya ya.",
                    "", 0, 0);
            return;
        }
        // Pasangkan label basic dengan PILIH pada baris yang sama.
        // Geometri cloud: PILIH basic y235–331, PILIH Clone App y611–707;
        // pasangan beda baris ditolak CloneLogic.
        Node bestPick = null;
        int bestPickScore = -1;
        Node basicLabel = null;
        for (Node basic : snap.nodes) {
            if (!isCloneHostPackage(snap, basic.pkg) || !basic.visible
                    || snap.isKeyboardNode(basic)
                    || !CloneLogic.isBasicLabel(basic.label())) continue;
            if (basicLabel == null) basicLabel = basic;
            for (Node pickNode : snap.nodes) {
                if (!isCloneHostPackage(snap, pickNode.pkg) || !pickNode.visible
                        || snap.isKeyboardNode(pickNode)) continue;
                int score = CloneLogic.pickAppBasicScore(basic.label(),
                        basic.bounds.left, basic.bounds.top,
                        basic.bounds.right, basic.bounds.bottom,
                        pickNode.label(), pickNode.bounds.left,
                        pickNode.bounds.top, pickNode.bounds.right,
                        pickNode.bounds.bottom, snap.screenW, snap.screenH);
                if (score > bestPickScore) {
                    bestPickScore = score;
                    bestPick = pickNode;
                    basicLabel = basic;
                }
            }
        }
        if (bestPick != null) {
            boolean tappedPick = tapNode(bestPick, gen);
            chooseAttempts++;
            if (tappedPick) {
                status("Aku pilih VMOSCloud basic untuk diklon ya, anata.");
                store.addLog("PILIH sebaris VMOSCloud basic kuketuk di "
                        + bestPick.bounds.centerX() + ","
                        + bestPick.bounds.centerY() + ".");
                chooseTapAtMs = System.currentTimeMillis();
                waitMs(1400);
                confirmBacks = 0;
                resetRenameState();
                setStage(S1_RENAME, 20000);
            } else waitMs(900);
            return;
        }
        if (basicLabel != null) {
            // Cadangan lama hanya bila PILIH tidak terekspos: sisi kanan
            // baris basic yang terikat label, bukan baris lain.
            Node row = null;
            Node cur = basicLabel;
            int guard = 0;
            while (cur != null && guard++ < 12) {
                if (cur.clickable && cur.visible && cur.enabled
                        && cur.bounds.width() > snap.screenW * 0.55f
                        && cur.bounds.height() < snap.screenH * 0.45f
                        && basicLabel.bounds.centerY() >= cur.bounds.top
                        && basicLabel.bounds.centerY() <= cur.bounds.bottom) {
                    row = cur;
                    break;
                }
                cur = cur.parent >= 0 && cur.parent < snap.nodes.size()
                        ? snap.nodes.get(cur.parent) : null;
            }
            int x = row != null
                    ? Math.max(row.bounds.left + dp(24), row.bounds.right - dp(28))
                    : Math.min(snap.screenW - dp(28),
                            basicLabel.bounds.right + dp(72));
            int y = basicLabel.bounds.centerY();
            boolean tappedRow = tapPoint(x, y, gen);
            chooseAttempts++;
            if (tappedRow) {
                status("Aku pilih VMOSCloud basic untuk diklon ya, anata.");
                chooseTapAtMs = System.currentTimeMillis();
                waitMs(1400);
                confirmBacks = 0;
                resetRenameState();
                setStage(S1_RENAME, 20000);
            } else waitMs(900);
            return;
        }
        if (chooseScrolls < 8) {
            if (swipe(snap, true, gen)) {
                chooseScrolls++;
                swipeFailures = 0;
                extendDeadline(12000);
            } else {
                swipeFailures++;
                if (swipeFailures >= 3) recover("mencari VMOSCloud basic (guliran ditolak)");
            }
            waitMs(900);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari VMOSCloud basic di daftar aplikasi");
    }

    private void resetRenameState() {
        defaultNameVerifiedLogged = false;
        defaultNameUnexpectedSinceMs = 0L;
        confirmFallbackStableTicks = 0;
    }

    private Node cloneNameField(Snapshot snap) {
        return cloneNameField(snap, hostOrKnownRootPackage(snap));
    }

    private Node cloneNameField(Snapshot snap, String pkg) {
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (!pkg.equals(n.pkg) || !n.editable || !n.visible
                    || !n.enabled || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)) continue;
            String label = (n.text + " " + n.hint + " " + n.desc)
                    .toLowerCase(Locale.ROOT);
            int score = 0;
            if (label.contains("vmoscloud")) score += 40;
            if (label.contains("nama") || label.contains("name")) score += 20;
            // Field cloud [150,180][590,276] pada 720×1280.
            if (n.bounds.width() >= snap.screenW * 0.45f) score += 25;
            if (n.bounds.centerY() < snap.screenH * 0.35f) score += 20;
            if (n.bounds.left >= snap.screenW * 0.12f
                    && n.bounds.left <= snap.screenW * 0.32f) score += 10;
            if (score >= 45 && score > bestScore) {
                best = n;
                bestScore = score;
            }
        }
        return best;
    }

    /**
     * Tahap Ubah nama/ikon persis Tsuma awal: halaman dilewati apa
     * adanya. Nama bawaan harus persis VMOSCloud; field tidak difokuskan,
     * tidak diedit, keyboard tidak dibuka, dan clipboard tidak dipakai.
     * Clone App memberi nomor target sesudah Klon. Nama lain adalah
     * keadaan tak terduga: menunggu aman, jangan diperbaiki sendiri.
     */
    private void tickRenameClone(Snapshot snap, int gen) {
        if (!job1CreationTargetGuard()) return;
        CloneLogic.Page page = classify(snap);
        if (page == CloneLogic.Page.CLONE_MAIN) {
            beginScan();
            setStage(S1_SCAN, 90000);
            return;
        }
        if (page == CloneLogic.Page.PICK_APP) {
            if (!CloneLogic.creationTransitionSettled(chooseTapAtMs,
                    System.currentTimeMillis())) {
                // Edit mungkin masih membuka; jangan ketuk PILIH lagi.
                waitMs(700);
                return;
            }
            if (chooseAttempts < 2) setStage(S1_CHOOSE, 30000);
            else enterWaiting(WAIT_GENERIC,
                    "Masih di halaman Pilih APP sesudah VMOSCloud basic kupilih, anata. "
                            + "Periksa layarnya ya; aku tidak mengetuk ulang membabi buta.",
                    "", 0, 0);
            return;
        }
        if (page != CloneLogic.Page.RENAME_CLONE) {
            logUnknownJob1Page(snap, "menunggu halaman Ubah nama/ikon");
            if (timedOut()) onStageTimeout(snap, "menunggu halaman Ubah nama/ikon (terbaca: "
                    + CloneLogic.pageLabel(page) + ")");
            return;
        }
        if (creationBoundary(3, "Halaman Ubah nama/ikon terbaca.")) return;
        Node field = cloneNameField(snap);
        if (field == null) {
            logUnknownJob1Page(snap, "mencari kolom nama bawaan clone");
            if (timedOut()) {
                enterWaiting(WAIT_GENERIC,
                        "Kolom nama belum kutemukan di halaman Ubah nama/ikon, anata. "
                                + "Teks terlihat: " + visibleButtonLabels(snap)
                                + ". Aku tidak menekan Klon; periksa layarnya ya.",
                        "", 0, 0);
            } else waitMs(700);
            return;
        }
        String value = field.rawText;
        if (CloneLogic.cloneDefaultNameVerified(value)) {
            defaultNameUnexpectedSinceMs = 0L;
            if (!defaultNameVerifiedLogged) {
                defaultNameVerifiedLogged = true;
                store.addLog("Halaman Ubah nama/ikon dikenali; nama bawaan "
                        + "persis VMOSCloud. Kubiarkan apa adanya tanpa "
                        + "fokus/edit/keyboard; Clone App memberi nomor "
                        + j1ExpectedNext + " sesudah Klon.");
            }
            if (!hostConsequentialAllowed(snap)) {
                if (timedOut()) {
                    enterWaiting(WAIT_GENERIC,
                            "Halaman Ubah nama/ikon belum terbukti "
                                    + "berasal dari Clone App yang sama, "
                                    + "anata. Nama bawaannya VMOSCloud, "
                                    + "tetapi aku belum menekan Klon; "
                                    + "periksa layarnya ya, lalu ketuk Lanjut.",
                            "", 0, 0);
                } else waitMs(700);
                return;
            }
            setCloneIntentPhase(
                    CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
            setStage(S1_CONFIRM, 30000);
            return;
        }
        // Beri transisi halaman kesempatan singkat, lalu waiting aman.
        // Nama target yang sudah tertulis pun tak terduga di alur awal:
        // jangan Klon dan jangan mengubahnya kembali sendiri.
        if (defaultNameUnexpectedSinceMs <= 0L) {
            defaultNameUnexpectedSinceMs = System.currentTimeMillis();
        }
        if (CloneLogic.creationTransitionSettled(
                defaultNameUnexpectedSinceMs, System.currentTimeMillis())
                || timedOut()) {
            enterWaiting(WAIT_GENERIC,
                    "Nama di halaman Ubah nama/ikon terbaca "
                            + (value.isEmpty() ? "kosong" : value)
                            + ", bukan nama bawaan VMOSCloud, anata. "
                            + "Aku tidak mengeditnya, tidak membuka keyboard, "
                            + "dan belum menekan Klon. Periksa layarnya ya; "
                            + "kembalikan ke VMOSCloud bila memang mau "
                            + "dilanjutkan, lalu ketuk Lanjut.",
                    "", 0, 0);
        } else waitMs(700);
    }

    private void tickConfirmClone(Snapshot snap, int gen) {
        if (!job1CreationTargetGuard()) return;
        CloneLogic.Page page = classify(snap);
        if (page == CloneLogic.Page.CLONE_MAIN) {
            beginScan();
            setStage(S1_SCAN, 90000);
            return;
        }
        if (page == CloneLogic.Page.PICK_APP) {
            addAttempts = 0;
            chooseAttempts = 0;
            setStage(S1_CHOOSE, 30000);
            return;
        }
        if (page != CloneLogic.Page.RENAME_CLONE) {
            logUnknownJob1Page(snap, "menunggu tombol Klon");
            if (timedOut()) {
                enterWaiting(WAIT_GENERIC,
                        "Sesudah nama bawaan VMOSCloud terverifikasi, "
                                + "halaman terbaca "
                                + CloneLogic.pageLabel(page)
                                + ", anata. Teks terlihat: "
                                + visibleButtonLabels(snap)
                                + ". Aku belum menekan Klon; periksa "
                                + "layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            } else waitMs(700);
            return;
        }
        if (confirmTapped) {
            setStage(S1_VERIFY, 45000);
            return;
        }
        Node field = cloneNameField(snap);
        String value = field == null ? "" : field.rawText;
        boolean defaultNameNow = CloneLogic.cloneConfirmAllowedForRun(
                value, j1ExpectedNext, confirmTapped, capturedStopEpoch,
                store.stopEpoch(), running, paused, waiting, capturedRunId,
                store.engineRunId(), store.stoppedRunId());
        if (!defaultNameNow) {
            // Field hilang/nama berubah sesudah cek awal: kembali ke cek
            // bawaan yang akan waiting aman bila bukan VMOSCloud.
            // Tidak ada fokus, edit, Back keyboard, atau clipboard.
            resetRenameState();
            setStage(S1_RENAME, 30000);
            return;
        }
        if (!hostConsequentialAllowed(snap)) {
            if (timedOut()) {
                enterWaiting(WAIT_GENERIC,
                        "Tombol Klon belum terbukti berasal dari Clone "
                                + "App yang sama, anata. Nama bawaannya "
                                + "VMOSCloud dan aku belum menekan Klon; "
                                + "periksa layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            } else waitMs(700);
            return;
        }
        Node button = cloneButtonNode(snap);
        if (button != null) {
            lastCloneButtonX = button.bounds.centerX();
            lastCloneButtonY = button.bounds.centerY();
        }
        int decision = CloneLogic.cloneConfirmDecision(true, true,
                button != null,
                button == null ? CloneLogic.cloneConfirmFallbackY(snap.screenH)
                        : button.bounds.centerY(),
                snap.keyboardVisible, snap.keyboardTop,
                confirmTapped, snap.screenW, snap.screenH);
        if (decision == CloneLogic.CLONE_CONFIRM_KEYBOARD_BLOCKED) {
            int x = CloneLogic.cloneConfirmFallbackX(snap.screenW);
            int y = CloneLogic.cloneConfirmFallbackY(snap.screenH);
            PanelService.moveAwayFromRect(x - dp(48), y - dp(24),
                    x + dp(48), y + dp(24));
            enterWaiting(WAIT_GENERIC,
                    "Keyboard tak terduga menutupi titik Klon untuk target "
                            + "VMOSCloud" + j1ExpectedNext
                            + ", anata. Nama bawaannya VMOSCloud dan aku "
                            + "belum menekan Klon; aku tidak mengedit nama. "
                            + "Turunkan keyboardnya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        if ((decision == CloneLogic.CLONE_CONFIRM_TAP_BUTTON
                || decision == CloneLogic.CLONE_CONFIRM_TAP_FALLBACK)
                && resumeKlonHold()) {
            return;
        }
        if ((decision == CloneLogic.CLONE_CONFIRM_TAP_BUTTON
                || decision == CloneLogic.CLONE_CONFIRM_TAP_FALLBACK)
                && creationBoundary(4, "Nama bawaan VMOSCloud apa adanya "
                        + "dan tombol Klon siap.")) {
            return;
        }
        if (decision == CloneLogic.CLONE_CONFIRM_TAP_BUTTON
                && button != null) {
            boolean tapped = false;
            if (button.live != null && button.clickable && button.enabled
                    && actionAllowed(gen)) {
                setCloneIntentPhase(CloneLogic.CLONE_INTENT_CONFIRM_SENT);
                try {
                    tapped = button.live.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK);
                } catch (Exception ignored) {
                    tapped = false;
                }
            }
            if (!tapped && button.bounds.centerY() < snap.keyboardTop) {
                if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                    setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
                }
                boolean panelMoved = PanelService.moveAwayFromRect(
                        button.bounds.left, button.bounds.top,
                        button.bounds.right, button.bounds.bottom);
                tapped = tapPoint(button.bounds.centerX(),
                        button.bounds.centerY(), gen, panelMoved,
                        () -> setCloneIntentPhase(
                                CloneLogic.CLONE_INTENT_CONFIRM_SENT));
            }
            confirmAttempts++;
            if (!tapped) {
                // ACTION_CLICK/gesture yang ditolak sinkron berarti Klon
                // belum terkirim. Fase tidak boleh tetap CONFIRM_SENT dan
                // pekerjaan tidak boleh masuk verify/Buat ulang palsu.
                if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                    setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
                }
                boolean keyboardCovers = snap.keyboardVisible
                        && button.bounds.centerY() >= snap.keyboardTop;
                store.addLog("Ketukan Klon untuk target VMOSCloud"
                        + j1ExpectedNext + " ditolak sistem sebelum "
                        + "terkirim; fase Klon kukembalikan ke nama bawaan "
                        + "terverifikasi dan aku menunggu, bukan verify.");
                enterWaiting(WAIT_GENERIC,
                        keyboardCovers
                                ? "Keyboard tak terduga menutupi tombol Klon "
                                        + "untuk target VMOSCloud"
                                        + j1ExpectedNext
                                        + ", anata, dan ketukan semantiknya "
                                        + "ditolak. Nama bawaannya VMOSCloud, "
                                        + "aku belum menekan Klon dan tidak "
                                        + "mengedit nama. Turunkan "
                                        + "keyboardnya ya, lalu ketuk Lanjut."
                                : "Ketukan tombol Klon untuk target "
                                        + "VMOSCloud" + j1ExpectedNext
                                        + " ditolak sistem sebelum terkirim, "
                                        + "anata. Nama bawaannya VMOSCloud "
                                        + "dan clone belum dibuat. Periksa "
                                        + "layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
                return;
            }
            store.addLog("Tombol Klon terlihat untuk target VMOSCloud"
                    + j1ExpectedNext + "; kuketuk sekali di "
                    + button.bounds.centerX() + ","
                    + button.bounds.centerY()
                    + " dengan nama bawaan VMOSCloud apa adanya.");
            waitMs(1800);
            confirmBacks = 0;
            setStage(S1_VERIFY, 45000);
            return;
        }
        if (decision == CloneLogic.CLONE_CONFIRM_TAP_FALLBACK) {
            if (hasForeignDialog(snap)) {
                confirmFallbackStableTicks = 0;
                enterWaiting(WAIT_GENERIC,
                        "Ada dialog yang tidak kukenali di halaman Ubah "
                                + "nama/ikon, anata. Nama bawaannya "
                                + "VMOSCloud tetapi aku belum menekan Klon; "
                                + "periksa layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
                return;
            }
            confirmFallbackStableTicks++;
            if (confirmFallbackStableTicks < 2) {
                waitMs(700);
                return;
            }
            int x = lastCloneButtonX > 0 ? lastCloneButtonX
                    : CloneLogic.cloneConfirmFallbackX(snap.screenW);
            int y = lastCloneButtonY > 0 ? lastCloneButtonY
                    : CloneLogic.cloneConfirmFallbackY(snap.screenH);
            boolean tapped = tapPoint(x, y, gen, false,
                    () -> setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_CONFIRM_SENT));
            confirmAttempts++;
            if (!tapped) {
                if (j1IntentPhase >= CloneLogic.CLONE_INTENT_CONFIRM_SENT) {
                    setCloneIntentPhase(
                            CloneLogic.CLONE_INTENT_DEFAULT_NAME_VERIFIED);
                }
                store.addLog("Gesture titik Klon untuk target VMOSCloud"
                        + j1ExpectedNext + " ditolak sistem sebelum "
                        + "terkirim; fase Klon kukembalikan dan aku "
                        + "menunggu, bukan verify.");
                enterWaiting(WAIT_GENERIC,
                        "Ketukan titik Klon untuk target VMOSCloud"
                                + j1ExpectedNext
                                + " ditolak sistem sebelum terkirim, anata. "
                                + "Nama bawaannya VMOSCloud dan clone belum "
                                + "dibuat. Periksa layarnya ya, lalu ketuk "
                                + "Lanjut.",
                        "", 0, 0);
                return;
            }
            store.addLog("Node tombol Klon tidak terbaca, tetapi halaman "
                    + "Ubah nama/ikon dan nama bawaan VMOSCloud terbukti; "
                    + "kuketuk titik Klon terukur sekali di "
                    + x + "," + y + " untuk target VMOSCloud"
                    + j1ExpectedNext + ".");
            waitMs(1800);
            confirmBacks = 0;
            setStage(S1_VERIFY, 45000);
            return;
        }
        logUnknownJob1Page(snap, "mencari tombol Klon");
        if (timedOut()) {
            enterWaiting(WAIT_GENERIC,
                    "Tombol Klon untuk target VMOSCloud" + j1ExpectedNext
                            + " belum terbaca sesudah nama bawaan "
                            + "terverifikasi, anata. Teks terlihat: "
                            + visibleButtonLabels(snap)
                            + ". Aku belum menekan Klon; periksa layarnya "
                            + "ya, lalu ketuk Lanjut.",
                    "", 0, 0);
        } else waitMs(700);
    }

    // ============================================================ PEKERJAAN 2

    /**
     * Locate Pekerjaan 2 memakai keadaan gerak scan yang sama
     * (metode pending/mask tidak-bergerak/settle) agar satu
     * primitif gerak melayani Pekerjaan 1 dan 2. Reset di awal
     * nomor/retry agar mask jendela lama tidak mewarisi kegagalan
     * ke target berikutnya.
     */
    private void resetFindMovement() {
        scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
        scanPendingSemanticExactRejected = false;
        scanPendingSignature = "";
        scanPendingStableReadings = 0;
        scanNoMoveMethodMask = 0;
        scanWindowMoved = false;
        scanWindowMovedUp = false;
        scanWindowMovedDown = false;
        scanSwipeSinceReading = false;
        scanExactEdgeUp = false;
        scanExactEdgeDown = false;
        scanLeaseHoldTicks = 0;
        scanSemanticNoCandidateTicks = 0;
        clearScheduledScanGesture(true);
        scanGestureCancelMethod = 0;
        scanGestureCancelSignature = "";
        scanGestureCancelCount = 0;
        j2FindEdgeScrolls = 0;
    }

    /** Satu guliran locate lewat primitif scan 2.0.55. */
    private boolean locateSwipe(Snapshot snap, boolean up, int gen,
                                String signature) {
        scanVisibleSignature = signature;
        return scanSwipe(snap, up, gen,
                "mencari VMOSCloud" + j2Current + " di grid",
                j2FindScrolls);
    }

    private void beginJob2Number() {
        beginJob2Number(false);
    }

    private void beginJob2Number(boolean recoveryReopen) {
        resetFindMovement();
        j2FindScrolls = 0;
        j2FindReturn = 0;
        j2FindPhase = 0;
        j2FindSignature = "";
        j2FindStable = 0;
        j2SeenNumbers = new TreeSet<>();
        j2SeenBasic = false;
        j2OpenAttempts = 0;
        j2TapAttempts = 0;
        j2TappedExactClone = false;
        j2TapPending = false;
        j2TapDispatchedAt = 0L;
        j2EmailSubmitAttempts = 0;
        j2KeyboardBacks = 0;
        j2KeyboardBackSent = false;
        j2CheckboxAttempts = 0;
        j2EmailRepairCycles = 0;
        j2EmailExactVerified = false;
        j2FieldFocusAttempts = 0;
        j2PageSignature = "";
        j2PageStableTicks = 0;
        j2PageFirstSeenAt = 0L;
        j2LoginMeaningPage = "";
        j2LoginMeaningFirstSeenAt = 0L;
        j2UnknownStableTicks = 0;
        j2FindGridProven = false;
        j2FindSawSignatureChange = false;
        j2FindDownProgressed = false;
        j2FindTopProof = false;
        j2FindWindowGap = false;
        j2FindLastVisible = new TreeSet<>();
        resetPasswordFillProgress();
        j2PasswordClearAttempts = 0;
        j2StalePasswordSubmitCleared = false;
        wrongTabAttempts = 0;
        wrongTabRecoveryMask = 0;
        recoveries = CloneLogic.recoveryBudgetAfterBegin(
                recoveries, recoveryReopen);
        dialogAttempts = 0;
        dialogLastTapAt = 0L;
        dialogSignature = "";
        dialogNoneTicks = 0;
        j2DirectPasswordApproved = false;
        j2HomeApproved = false;
        j2PendingApproval = "";
        j2UnknownLoggedInSignature = "";
        j2UnknownLoggedInTicks = 0;
        j2UnknownLoggedInFirstSeenAt = 0L;
        j2PromoStageSignature = "";
        j2PromoStageTicks = 0;
        j2PromoStageFirstSeenAt = 0L;
        j2ReopenSignature = "";
        j2ReopenStableTicks = 0;
        j2ReopenFirstSeenAt = 0L;
        // Nomor baru = konteks akun baru; package/submitted nomor lama
        // tidak boleh terbawa.
        if (store.job2Current() != j2Current) {
            j2VmPackage = "";
            j2EmailSubmitted = false;
            j2PasswordSubmitted = false;
        }
        fillAttempt = 0;
        fillStep = 0;
        fillVerifyPending = false;
        resetFillDiagnostics();
        j2FieldFocusAttempts = 0;
        verifyGoneTicks = 0;
        swipeFailures = 0;
        if (j2Current > 0) store.setJob2Status(j2Current, "Dikerjakan");
        saveContext();
        setStage(S2_OPEN, 30000);
    }

    private void nextJob2Number() {
        j2Index = CloneLogic.job2NextQueueIndex(j2Index, j2Queue.size());
        markProgress();
        if (j2Index < 0) {
            int done = 0;
            for (Integer n : j2Queue) {
                if ("Selesai".equals(store.job2Status(n))) done++;
            }
            finishJob("Pekerjaan 2 selesai, anata. " + done + " dari "
                    + j2Queue.size() + " nomor berhasil masuk.");
            return;
        }
        j2Current = j2Queue.get(j2Index);
        j2VmPackage = "";
        j2EmailSubmitted = false;
        j2PasswordSubmitted = false;
        j2ReopenVerify = false;
        status("Lanjut VMOSCloud" + j2Current + " ya, anata.");
        beginJob2Number();
        launchCloneApp();
        scheduleTick();
        PanelService.refresh(this);
    }

    private void tickJob2(Snapshot snap, int gen) {
        CloneLogic.Page page = classify(snap);
        if (hasCaptcha(snap) && packageMatches(snap)) {
            enterCaptchaWaiting();
            return;
        }
        if (job2ExactLoginContext() && packageMatches(snap)
                && hasVerificationCodePrompt(snap)
                && !hasLoginError(snap)) {
            enterCodeWaiting();
            return;
        }
        if (completeJob2FromHome(snap, "tahap " + humanStage(stage))) {
            return;
        }
        // Popup promo exact di tengah tahap login dinilai sebelum
        // tahap asal: dismiss sekali sebelum MASUK, sukses halaman
        // berubah sesudah MASUK, tanpa refill/submit ulang.
        if (tickJob2StagePromo(snap, gen, page)) {
            return;
        }
        switch (stage) {
            case S2_OPEN:
                if (page == CloneLogic.Page.CLONE_MAIN) {
                    status("Aku cari VMOSCloud" + j2Current + " di grid ya, anata.");
                    setStage(S2_FIND, 90000);
                } else if (page == CloneLogic.Page.LOGIN_EMAIL
                        || page == CloneLogic.Page.LOGIN_PASSWORD
                        || page == CloneLogic.Page.VMOS_HOME) {
                    if (loginPackageAdoptable(snap, snap.rootPackage)
                            && !isSystemPackage(snap.rootPackage)) {
                        setStage(S2_WAIT_LOGIN, 45000);
                    } else if (j2OpenAttempts < 3) {
                        j2OpenAttempts++;
                        status("Halaman login clone lain masih terbuka, anata. "
                                + "Aku kembali ke grid dan tidak mengisinya.");
                        launchCloneApp();
                        extendDeadline(10000);
                    } else {
                        enterWaiting(WAIT_GENERIC,
                                "Halaman login clone lain masih terbuka dan grid "
                                        + "Clone App belum bisa kubuktikan untuk "
                                        + "VMOSCloud" + j2Current + ", anata. Aku tidak "
                                        + "mengisi form itu. Kembali ke grid Clone App "
                                        + "ya, lalu ketuk Lanjut.",
                                "", 0, 0);
                    }
                } else if ((page == CloneLogic.Page.PICK_APP
                        || page == CloneLogic.Page.RENAME_CLONE) && j2OpenAttempts < 2) {
                    j2OpenAttempts++;
                    globalBack(gen);
                    waitMs(1000);
                    extendDeadline(8000);
                } else if (timedOut()) {
                    onStageTimeout(snap, "membuka halaman utama Clone App (terbaca: "
                            + CloneLogic.pageLabel(page) + ")");
                }
                break;
            case S2_FIND:
                tickFindClone(snap, gen);
                break;
            case S2_WAIT_LOGIN:
                tickWaitLogin(snap, gen, page);
                break;
            case S2_FILL_EMAIL:
                tickFillEmail(snap, gen);
                break;
            case S2_PASTE_EMAIL:
                tickPaste(snap, true, gen);
                break;
            case S2_CLOSE_KB_EMAIL:
                tickCloseKbEmail(snap, gen);
                break;
            case S2_WAIT_PASS:
                if (completeJob2FromHome(snap,
                        "menunggu halaman kata sandi")) {
                    break;
                } else if (routeEmptyPasswordPageToFill(snap)) {
                    // Flag basi dibersihkan; isi dulu, jangan verify.
                } else if (page == CloneLogic.Page.LOGIN_PASSWORD
                        && packageMatches(snap)) {
                    fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                    resetFillDiagnostics();
                    j2FieldFocusAttempts = 0;
                    j2PasswordClearAttempts = 0;
                    resetPasswordFillProgress();
                    markProgress();
                    status("Halaman kata sandi VMOSCloud" + j2Current
                            + " tampil. Aku isi ya, anata.");
                    setStage(S2_FILL_PASS, 30000);
                } else if (hasLoginError(snap) && packageMatches(snap)) {
                    enterWaiting(WAIT_SKIP,
                            "Ada pesan error di VMOSCloud" + j2Current
                                    + ", anata. Aku tidak klik ulang. Periksa "
                                    + "layarnya ya; Lanjut berarti lewati nomor ini.",
                            "", 0, 0);
                } else if (page == CloneLogic.Page.LOGIN_EMAIL
                        && packageMatches(snap)) {
                    // MASUK / DAFTAR hanya sekali. Halaman email yang
                    // menetap sesudahnya ditunggu, bukan diklik lagi.
                    if (timedOut()) {
                        enterWaiting(WAIT_SKIP,
                                "VMOSCloud" + j2Current + " tetap di halaman email sesudah "
                                        + "tombol MASUK / DAFTAR kuketuk, anata. Aku tidak klik "
                                        + "berulang; Lanjut berarti lewati nomor ini.",
                                "", 0, 0);
                    }
                } else if (page == CloneLogic.Page.VMOS_HOME && packageMatches(snap)) {
                    // Beranda tanpa dispatch MASUK bukan verifikasi:
                    // sukses hanya bila email cocok/ disetujui anata.
                    if (displayedEmailMatches(snap) || j2HomeApproved) {
                        store.markCloneNumber("Pekerjaan 2", j2Current, true);
                        store.setJob2Status(j2Current, "Selesai");
                        markProgress();
                        logStatus("VMOSCloud" + j2Current + " sudah masuk, anata.");
                        store.addHistory(2, "VMOSCloud" + j2Current + " sudah masuk.");
                        nextJob2Number();
                    } else {
                        j2PendingApproval = "home";
                        enterWaiting(WAIT_VERIFY,
                                "VMOSCloud" + j2Current + " langsung membuka halaman utama, anata. "
                                        + "Aku belum bisa memastikan akunnya dari layar. Bila memang sudah "
                                        + "masuk akun yang benar, ketuk Lanjut; bila belum, Periksa ulang.",
                                "", 0, 0);
                    }
                } else if (page == CloneLogic.Page.CLONE_MAIN) {
                    enterWaiting(WAIT_RETRY,
                            "Clone VMOSCloud" + j2Current + " kembali ke grid sebelum halaman "
                                    + "kata sandi tampil, anata. Periksa layarnya ya; Lanjut "
                                    + "berarti kucoba lagi dari grid.",
                            "", 0, 0);
                } else if (page == CloneLogic.Page.OTHER_APP) {
                    enterWaiting(WAIT_GENERIC,
                            "Layar berpindah ke aplikasi lain saat menunggu kata sandi VMOSCloud"
                                    + j2Current + ", anata. Aku berhenti mengetuk; kembali ke "
                                    + "clone-nya ya, lalu ketuk Lanjut.",
                            "", 0, 0);
                } else if (timedOut()) {
                    onStageTimeout(snap, "menunggu halaman kata sandi VMOSCloud" + j2Current
                            + " (terbaca: " + CloneLogic.pageLabel(page) + ")");
                }
                break;
            case S2_FILL_PASS:
                tickFillPassword(snap, gen);
                break;
            case S2_PASTE_PASS:
                tickPaste(snap, false, gen);
                break;
            case S2_CLOSE_KB_PASS:
                tickCloseKbPass(snap, gen);
                break;
            case S2_VERIFY_LOGIN:
                tickVerifyLogin(snap);
                break;
            default:
                beginJob2Number();
                launchCloneApp();
                break;
        }
    }

    private boolean packageMatches(Snapshot snap) {
        String loginPkg = loginSessionPackage(snap);
        if (!loginPkg.isEmpty()) {
            return loginSessionAdoptable(snap, loginPkg,
                    job2ExactLoginContext());
        }
        // Halaman sesudah MASUK tidak lagi punya makna login, tetapi
        // root host Clone App dalam tahap exact yang sama tetap sesi
        // clone itu (grid nyata tetap dibedakan classifier sebagai
        // CLONE_MAIN dan tidak dianggap sukses).
        if (isKnownOrBoundCloneHost(snap, snap.rootPackage)
                && job2ExactLoginContext()) return true;
        return loginPackageAdoptable(snap, snap.rootPackage)
                && !isSystemPackage(snap.rootPackage);
    }

    private String runEmail() {
        String email = j2RunEmails.get(j2Current);
        return email == null ? store.emailFor(j2Current) : email;
    }

    /**
     * Halaman login harus menetap: tanda makna yang sama pada dua tick dan
     * jeda singkat, atau makna yang sama tampil terus 3 detik. Bacaan
     * transien sesudah Setuju tidak diisi/diketuk, tetapi getaran
     * signature node di snapshot gabungan tidak boleh membuat gerbang
     * ini diam melewati deadline. Checkbox tidak masuk signature:
     * keadaannya urusan tahap submit, bukan bukti halaman menetap.
     */
    private boolean loginPageSettled(Snapshot snap, CloneLogic.Page page) {
        Node email = emailField(snap);
        Node password = passwordField(snap);
        Node button = page == CloneLogic.Page.LOGIN_EMAIL
                ? emailSubmitButton(snap) : passwordSubmitButton(snap);
        String loginPkg = loginSessionPackage(snap);
        String signature = (loginPkg.isEmpty() ? snap.rootPackage : loginPkg)
                + "|" + page.name() + "|"
                + (email == null ? "-" : "email") + "|"
                + (password == null ? "-" : "password") + "|"
                + (button == null ? "-" : button.label());
        long now = System.currentTimeMillis();
        if (!page.name().equals(j2LoginMeaningPage)) {
            j2LoginMeaningPage = page.name();
            j2LoginMeaningFirstSeenAt = now;
        }
        if (!signature.equals(j2PageSignature)) {
            j2PageSignature = signature;
            j2PageStableTicks = 1;
            j2PageFirstSeenAt = now;
        } else {
            j2PageStableTicks++;
        }
        return CloneLogic.loginPageSettledDecision(j2PageStableTicks,
                now - j2PageFirstSeenAt,
                now - j2LoginMeaningFirstSeenAt);
    }

    private void rememberVmPackage(Snapshot snap) {
        if (!packageMatches(snap)) return;
        String loginPkg = loginSessionPackage(snap);
        // Host Clone App bukan identitas guest; ikatan guest yang sudah
        // ada dipertahankan, dan host tidak disimpan sebagai guest.
        if (j2VmPackage.isEmpty() && !loginPkg.isEmpty()
                && !isKnownOrBoundCloneHost(snap, loginPkg)
                && !getPackageName().equals(loginPkg)
                && !isSystemPackage(loginPkg)) {
            j2VmPackage = loginPkg;
            saveContext();
        } else if (j2VmPackage.isEmpty() && loginPkg.isEmpty()
                && !isKnownOrBoundCloneHost(snap, snap.rootPackage)
                && !getPackageName().equals(snap.rootPackage)
                && !isSystemPackage(snap.rootPackage)
                && !snap.rootPackage.isEmpty()) {
            j2VmPackage = snap.rootPackage;
            saveContext();
        }
    }

    private boolean displayedEmailMatches(Snapshot snap) {
        String email = runEmail();
        if (email == null || email.isEmpty()) return false;
        String loginPkg = loginSessionPackage(snap);
        for (Node n : snap.nodes) {
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n,
                            loginPkg.isEmpty() ? snap.rootPackage : loginPkg);
            if (adoptable && !n.editable
                    && CloneLogic.emailTextMatches(n.label(), email)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Email lain hanya dari baris akun halaman kata sandi atau isi kolom
     * email yang sudah terisi. Saran email VMOS/keyboard diabaikan.
     */
    private boolean displayedOtherEmail(Snapshot snap) {
        String email = runEmail();
        CloneLogic.Page page = classify(snap);
        Node field = emailField(snap);
        if (page == CloneLogic.Page.LOGIN_EMAIL && field != null
                && CloneLogic.validEmail(field.text)
                && !CloneLogic.emailTextMatches(field.text, email)
                && !CloneLogic.emailCorruptedTarget(field.text, email)) {
            return true;
        }
        if (page != CloneLogic.Page.LOGIN_PASSWORD) return false;
        Node password = passwordField(snap);
        String loginPkg = loginSessionPackage(snap);
        for (Node n : snap.nodes) {
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n,
                            loginPkg.isEmpty() ? snap.rootPackage : loginPkg);
            if (!adoptable || n.editable) continue;
            String label = n.label().trim();
            if (!CloneLogic.validEmail(label)
                    || CloneLogic.emailTextMatches(label, email)) continue;
            // Baris email akun berada di atas kolom kata sandi; saran di
            // bawah/keyboard tidak menentukan akun.
            if (password == null || n.bounds.bottom <= password.bounds.top + dp(8)) {
                return true;
            }
        }
        return false;
    }

    private void tickWaitLogin(Snapshot snap, int gen, CloneLogic.Page page) {
        boolean rootHost = isKnownOrBoundCloneHost(
                snap, snap.rootPackage);
        boolean rootGuest = !rootHost
                && !getPackageName().equals(snap.rootPackage)
                && !isSystemPackage(snap.rootPackage)
                && !snap.rootPackage.isEmpty();
        boolean loginMeaning = page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD
                || page == CloneLogic.Page.VMOS_HOME
                || deviceListMarkerPresent(snap);
        if (j2TapPending && page != CloneLogic.Page.CLONE_MAIN
                && (rootGuest || loginMeaning)) {
            // Grid exact ditinggalkan menuju sesi clone: root guest
            // atau makna login/home ber-root host sama-sama bukti
            // transisi. Host tidak pernah disimpan sebagai guest.
            j2TappedExactClone = true;
            j2TapPending = false;
            if (rootGuest && j2VmPackage.isEmpty()) {
                j2VmPackage = snap.rootPackage;
            }
            saveContext();
            store.addLog("VMOSCloud" + j2Current
                    + " terbukti terbuka dari sel exact-nya.");
        }
        if ((page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD
                || page == CloneLogic.Page.VMOS_HOME)
                && !packageMatches(snap)) {
            enterWaiting(WAIT_GENERIC,
                    "Halaman login yang tampil belum terbukti milik VMOSCloud"
                            + j2Current + ", anata. Aku tidak mengisinya; "
                            + "kembali ke grid Clone App ya, lalu ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        if (completeJob2FromHome(snap, "menunggu halaman masuk")) {
            return;
        }
        if (hasLoginError(snap) && packageMatches(snap)) {
            enterWaiting(WAIT_SKIP,
                    "Ada verifikasi/error di VMOSCloud" + j2Current + ", anata. "
                            + "Aku tidak mengisi/mengklik ulang; Lanjut berarti "
                            + "lewati nomor ini.",
                    "", 0, 0);
            return;
        }
        if (j2ReopenVerify && j2PasswordSubmitted
                && packageMatches(snap)
                && page != CloneLogic.Page.LOGIN_EMAIL
                && page != CloneLogic.Page.LOGIN_PASSWORD
                && page != CloneLogic.Page.CLONE_MAIN) {
            // Splash sesaat bukan bukti. Halaman berikutnya apa pun harus
            // menetap dulu; bila login kembali, cabang di bawah menunggu.
            String reopenSignature = snap.rootPackage + "|" + page.name();
            long reopenNow = System.currentTimeMillis();
            if (!reopenSignature.equals(j2ReopenSignature)) {
                j2ReopenSignature = reopenSignature;
                j2ReopenStableTicks = 1;
                j2ReopenFirstSeenAt = reopenNow;
                return;
            }
            j2ReopenStableTicks++;
            if (j2ReopenStableTicks < 3
                    || reopenNow - j2ReopenFirstSeenAt < scaled(1800L)) {
                return;
            }
            j2ReopenVerify = false;
            store.markCloneNumber("Pekerjaan 2", j2Current, true);
            store.setJob2Status(j2Current, "Selesai");
            markProgress();
            logStatus("VMOSCloud" + j2Current + " berhasil masuk, anata.");
            store.addHistory(2, "VMOSCloud" + j2Current + " selesai masuk.");
            nextJob2Number();
            return;
        }
        if (routeEmptyPasswordPageToFill(snap)) return;
        if (j2PasswordSubmitted && loginNextPageEvidence(snap, page)
                && !hasLoginError(snap)) {
            verifyStartedAt = System.currentTimeMillis();
            verifyGoneTicks = 0;
            setStage(S2_VERIFY_LOGIN, 30000);
            return;
        }
        if (j2PasswordSubmitted
                && (page == CloneLogic.Page.LOGIN_EMAIL
                        || page == CloneLogic.Page.LOGIN_PASSWORD)) {
            enterWaiting(WAIT_VERIFY_SKIP,
                    "VMOSCloud" + j2Current + " kembali ke halaman masuk "
                            + "sesudah MASUK kuketuk, anata. Aku tidak "
                            + "mengisi/mengklik ulang; Lanjut berarti lewati "
                            + "nomor ini.",
                    "", 0, 0);
            return;
        }
        boolean promoIds = promoIdsPresent(snap);
        if (promoIds && !CloneLogic.promoPageGateAllowsTick(
                page == CloneLogic.Page.UNKNOWN
                        || page == CloneLogic.Page.OTHER_APP,
                page == CloneLogic.Page.CLONE_MAIN, promoIds,
                j2EmailSubmitted || j2PasswordSubmitted)) {
            String promoLog = "[promo] page=" + page.name()
                    + " root=" + promoPackageKind(snap, snap.rootPackage)
                    + " active=" + promoPackageKind(snap, snap.activePackage)
                    + " focused=" + promoPackageKind(
                            snap, snap.focusedPackage)
                    + " windows=" + snap.candidateWindowCount + "/"
                    + snap.windowCount + " nodes=" + snap.nodes.size()
                    + " structure=not-called decision=page-gate";
            logPromoDiagnostic(promoLog, promoLog);
        }
        if (CloneLogic.promoPageGateAllowsTick(
                page == CloneLogic.Page.UNKNOWN
                        || page == CloneLogic.Page.OTHER_APP,
                page == CloneLogic.Page.CLONE_MAIN, promoIds,
                j2EmailSubmitted || j2PasswordSubmitted)
                && tickAlreadyLoggedInUnknownPage(snap, gen,
                        page == CloneLogic.Page.CLONE_MAIN
                                ? CloneLogic.Page.UNKNOWN : page)) {
            return;
        }
        if (page == CloneLogic.Page.LOGIN_EMAIL) {
            if (!loginPageSettled(snap, page)) {
                if (timedOut()) {
                    enterWaiting(WAIT_RETRY,
                            "Halaman login email VMOSCloud" + j2Current
                                    + " belum menetap sesudah kutunggu, anata. "
                                    + "Aku belum mengisi apa pun; periksa "
                                    + "layarnya ya, lalu ketuk Lanjut.",
                            "", 0, 0);
                }
                return;
            }
            rememberVmPackage(snap);
            if (displayedOtherEmail(snap)) {
                enterWaiting(WAIT_SKIP,
                        "Halaman login VMOSCloud" + j2Current + " menampilkan email lain, anata. "
                                + "Aku tidak mengisi akun yang salah; Lanjut berarti lewati nomor ini.",
                        "", 0, 0);
                return;
            }
            Node exactField = emailField(snap);
            String targetEmail = runEmail();
            if (exactField != null && targetEmail != null
                    && fieldMatches(exactField, targetEmail, true)) {
                j2EmailExactVerified = true;
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                j2FieldFocusAttempts = 0;
                j2KeyboardBackSent = false;
                j2KeyboardBacks = 0;
                markProgress();
                status("Email VMOSCloud" + j2Current
                        + " sudah exact. Aku langsung lanjut ya, anata.");
                setStage(S2_CLOSE_KB_EMAIL, 20000);
                return;
            }
            fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                    j2FieldFocusAttempts = 0;
            markProgress();
            status("Halaman login email VMOSCloud" + j2Current
                    + " tampil. Aku isi emailnya ya, anata.");
            setStage(S2_FILL_EMAIL, 30000);
            return;
        }
        if (page == CloneLogic.Page.LOGIN_PASSWORD) {
            if (!loginPageSettled(snap, page)) {
                if (timedOut()) {
                    enterWaiting(WAIT_RETRY,
                            "Halaman kata sandi VMOSCloud" + j2Current
                                    + " belum menetap sesudah kutunggu, anata. "
                                    + "Aku belum mengisi apa pun; periksa "
                                    + "layarnya ya, lalu ketuk Lanjut.",
                            "", 0, 0);
                }
                return;
            }
            rememberVmPackage(snap);
            if (displayedOtherEmail(snap)) {
                enterWaiting(WAIT_SKIP,
                        "Halaman kata sandi VMOSCloud" + j2Current + " untuk email lain, anata. "
                                + "Aku tidak memasukkan kata sandi ke akun yang salah; "
                                + "Lanjut berarti lewati nomor ini.",
                        "", 0, 0);
                return;
            }
            if (j2EmailSubmitted || displayedEmailMatches(snap)
                    || j2DirectPasswordApproved) {
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                resetFillDiagnostics();
                j2FieldFocusAttempts = 0;
                j2PasswordClearAttempts = 0;
                resetPasswordFillProgress();
                markProgress();
                status("Halaman kata sandi VMOSCloud" + j2Current + " tampil. Aku isi ya, anata.");
                setStage(S2_FILL_PASS, 30000);
            } else {
                j2PendingApproval = "direct-password";
                enterWaiting(WAIT_VERIFY,
                        "VMOSCloud" + j2Current + " langsung membuka halaman kata sandi tanpa "
                                + "email yang bisa kupastikan, anata. Pastikan ini akun yang benar ya; "
                                + "Lanjut berarti isi kata sandi, Periksa ulang berarti kembali memeriksa.",
                        "", 0, 0);
            }
            return;
        }
        if (page == CloneLogic.Page.VMOS_HOME) {
            rememberVmPackage(snap);
            if (displayedEmailMatches(snap) || j2HomeApproved) {
                store.markCloneNumber("Pekerjaan 2", j2Current, true);
                store.setJob2Status(j2Current, "Selesai");
                markProgress();
                logStatus("VMOSCloud" + j2Current + " sudah masuk, anata.");
                store.addHistory(2, "VMOSCloud" + j2Current + " sudah masuk.");
                nextJob2Number();
            } else {
                j2PendingApproval = "home";
                enterWaiting(WAIT_VERIFY,
                        "VMOSCloud" + j2Current + " langsung membuka halaman utama, anata. "
                                + "Aku belum bisa memastikan akunnya dari layar. Bila memang sudah "
                                + "masuk akun yang benar, ketuk Lanjut; bila belum, Periksa ulang.",
                        "", 0, 0);
            }
            return;
        }
        if (page == CloneLogic.Page.CLONE_MAIN) {
            if (System.currentTimeMillis() < j2GraceUntil) return;
            if (j2TapAttempts < 2) {
                status("Masih di grid, anata. Ketukan ikon VMOSCloud" + j2Current
                        + " belum membuka clone; aku cari lagi ya.");
                j2FindPhase = 0;
                j2FindSignature = "";
                j2FindStable = 0;
                j2FindScrolls = 0;
                resetFindMovement();
                setStage(S2_FIND, 90000);
            } else {
                enterWaiting(WAIT_RETRY,
                        "Ikon VMOSCloud" + j2Current + " sudah kuketuk tetapi clone belum terbuka, anata. "
                                + "Periksa gridnya ya; Lanjut berarti kucoba lagi.",
                        "", 0, 0);
            }
            return;
        }
        if (page == CloneLogic.Page.OTHER_APP) {
            if (packageMatches(snap) && !timedOut()) return;
            enterWaiting(WAIT_GENERIC,
                    "Layar berpindah ke aplikasi lain sesudah membuka VMOSCloud" + j2Current
                            + ", anata. Aku berhenti mengetuk; kembali ke clone-nya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        if (System.currentTimeMillis() < j2GraceUntil) return;
        if (hasForeignDialog(snap)) {
            if (++j2UnknownStableTicks >= 3) {
                enterWaiting(WAIT_GENERIC,
                        "Ada dialog yang tidak kukenali sesudah membuka "
                                + "VMOSCloud" + j2Current + ", anata. Aku "
                                + "tidak menebak tombolnya; periksa layarnya "
                                + "ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            }
            return;
        }
        j2UnknownStableTicks = 0;
        if (timedOut()) {
            onStageTimeout(snap, "menunggu halaman masuk VMOSCloud" + j2Current
                    + " (terbaca: " + CloneLogic.pageLabel(page) + ")");
        }
    }

    private void tickFindClone(Snapshot snap, int gen) {
        CloneLogic.Page page = classify(snap);
        if (page != CloneLogic.Page.CLONE_MAIN) {
            if (timedOut()) onStageTimeout(snap, "mencari clone di grid (terbaca: "
                    + CloneLogic.pageLabel(page) + ")");
            return;
        }
        if (snap.truncated) {
            recover("mencari VMOSCloud" + j2Current + " (grid belum terbaca utuh)");
            return;
        }
        // Lease panel ringkas yang sama dengan scan: kartu expanded
        // tidak boleh menutup koridor gulir maupun sel target.
        // Waiting yang tampil tidak diringkas oleh lease ini.
        // Selama lease belum terbukti aktif, tahan terbatas tanpa
        // dispatch/mask/ketuk sel exact.
        String wanted = "VMOSCloud" + j2Current;
        int leaseGate = scanCompactLeaseGate();
        if (leaseGate == SCAN_LEASE_HOLD) return;
        if (leaseGate == SCAN_LEASE_FAILED) {
            enterWaiting(WAIT_RETRY,
                    "Pencarian " + wanted + " belum bisa kugulir "
                            + "dengan aman, anata: panel ringkas "
                            + "belum aktif sesudah ditahan terbatas. "
                            + "Aku tidak menyimpulkan nomornya tidak "
                            + "ada; periksa gridnya ya, lalu ketuk "
                            + "Lanjut.",
                    "", 0, 0);
            return;
        }
        boolean panelChanged = false;
        java.util.List<Node> labels = new ArrayList<>();
        java.util.List<Node> allLabels = new ArrayList<>();
        TreeSet<Integer> visible = new TreeSet<>();
        TreeSet<String> visibleSignature = new TreeSet<>();
        boolean addSeen = false;
        boolean searchSeen = false;
        int locateBasicTop = -1;
        int locateBasicBottom = -1;
        int locateMinNumberedTop = -1;
        int locateMaxLabelBottom = -1;
        boolean hostStrong = hostConsequentialAllowed(snap);
        CloneGridEvidence gridEvidence = cloneGridEvidence(snap);
        for (Node n : snap.nodes) {
            if (!isCloneHostPackage(snap, n.pkg) || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || n.bounds.centerY() >= snap.screenH * 0.90f) continue;
            boolean readableEvidence = readableCloneEvidenceNode(n);
            boolean readableLabel = readableCloneGridLabel(
                    n, gridEvidence.gridBounds);
            if (!readableEvidence && !readableLabel) continue;
            if (readableEvidence && CloneLogic.exactAddCloneScore(n.label(), n.bounds.left,
                    n.bounds.top, n.bounds.right, n.bounds.bottom,
                    snap.screenW, snap.screenH, snap.density) >= 0) {
                addSeen = true;
            }
            if (readableEvidence && isCloneSearchNode(snap, n)) {
                searchSeen = true;
            }
            if (readableLabel && CloneLogic.isBasicLabel(n.label())) {
                if (hostStrong) j2SeenBasic = true;
                if (locateBasicTop < 0
                        || n.bounds.top < locateBasicTop) {
                    locateBasicTop = n.bounds.top;
                    locateBasicBottom = n.bounds.bottom;
                }
                visible.add(0);
                visibleSignature.add("basic@" + n.bounds.top);
                locateMaxLabelBottom = Math.max(
                        locateMaxLabelBottom, n.bounds.bottom);
                allLabels.add(n);
            }
            Integer num = readableLabel
                    ? CloneLogic.parseCloneNumber(n.label()) : null;
            if (num != null) {
                if (hostStrong) j2SeenNumbers.add(num);
                if (locateMinNumberedTop < 0
                        || n.bounds.top < locateMinNumberedTop) {
                    locateMinNumberedTop = n.bounds.top;
                }
                visible.add(num);
                visibleSignature.add(num + "@" + n.bounds.top);
                locateMaxLabelBottom = Math.max(
                        locateMaxLabelBottom, n.bounds.bottom);
                allLabels.add(n);
                if (num == j2Current) labels.add(n);
            }
        }
        boolean tabContextSeen = gridEvidence.tabContextVisible;
        if (CloneLogic.scanGridProven(j2SeenBasic, !j2SeenNumbers.isEmpty(),
                addSeen || gridEvidence.createFab, searchSeen,
                gridEvidence.structuralGrid)
                || (visible.contains(0) && searchSeen && tabContextSeen
                        && !j2SeenNumbers.isEmpty())) {
            j2FindGridProven = true;
        }
        String signature = String.join(",", visibleSignature);
        if (!j2FindSignature.isEmpty()
                && CloneLogic.cloneScanWindowMoved(
                        j2FindSignature, signature)) {
            j2FindSawSignatureChange = true;
            if (j2FindPhase == 1 && !j2FindLastVisible.isEmpty()
                    && !CloneLogic.cloneScanWindowContinuous(
                            j2FindLastVisible, visible)) {
                j2FindWindowGap = true;
            }
        }
        boolean topProofNow = gridEvidence.topProof
                && CloneLogic.cloneBasicFirstRowProof(
                        visible.contains(0), locateBasicTop,
                        locateBasicBottom,
                        gridEvidence.gridBounds == null ? 0
                                : gridEvidence.gridBounds.top,
                        locateMinNumberedTop);
        int pendingOutcome = evaluateScanPending(signature);
        boolean findWindowMoved = scanWindowMoved;
        boolean findWindowMovedDown = scanWindowMovedDown;
        if (pendingOutcome == PENDING_HOLD) return;
        boolean findMethodsExhausted =
                CloneLogic.cloneScanMethodsExhausted(
                        scanNoMoveMethodMask);
        boolean findKnownMore =
                CloneLogic.cloneLocateKnownMoreMustExist(
                        j2SeenNumbers, store.cloneNumbers(),
                        j2Current);
        if (!hostStrong) {
            // Label provisional tidak diketuk dan duplikatnya tidak
            // dinyatakan sebagai duplikat inventory. Kembali mencari
            // jangkar atas untuk bukti host kuat.
            if (findMethodsExhausted && j2FindScrolls < 90) {
                scanNoMoveMethodMask = 0;
                scanExactEdgeUp = false;
                scanExactEdgeDown = false;
                findMethodsExhausted = false;
            }
            if (timedOut() || findMethodsExhausted) {
                enterWaiting(WAIT_GENERIC,
                        "Grid Clone App belum terbukti kuat untuk "
                                + "membuka " + wanted + ", anata. Aku "
                                + "tidak mengetuk labelnya; periksa "
                                + "gridnya ya, lalu ketuk Periksa ulang.",
                        "", 0, 0);
                return;
            }
            j2FindPhase = 0;
            j2FindStable = 0;
            if (!topProofNow && locateSwipe(snap, false, gen,
                    signature)) {
                j2FindScrolls++;
                swipeFailures = 0;
                extendDeadline(15000);
            }
            waitMs(700);
            return;
        }
        if (labels.size() > 1) {
            enterWaiting(WAIT_GENERIC,
                    "Label " + wanted + " terbaca lebih dari satu di grid, "
                            + "anata. Aku tidak menebak selnya; periksa "
                            + "gridnya ya, lalu ketuk Periksa ulang.",
                    "", 0, 0);
            return;
        }
        if (!labels.isEmpty()) {
            Node label = labels.get(0);
            Node cell = snap.clickableAncestor(label);
            Rect cellBounds;
            if (cell != null && cell != label && !cell.bounds.isEmpty()
                    && cell.bounds.contains(label.bounds.centerX(),
                            label.bounds.centerY())) {
                cellBounds = cell.bounds;
            } else {
                // Tanpa ancestor sel yang meyakinkan, wilayah ikon adalah
                // kolom label itu sendiri di atas teksnya.
                cellBounds = new Rect(label.bounds.left,
                        Math.max(0, label.bounds.top - dp(96)),
                        label.bounds.right, label.bounds.bottom);
            }
            int x = label.bounds.centerX();
            int y = Math.max(cellBounds.top + dp(8),
                    label.bounds.top - dp(40));
            boolean otherLabelAtTap = false;
            for (Node other : allLabels) {
                if (other == label) continue;
                Rect expanded = new Rect(other.bounds);
                expanded.inset(-dp(4), -dp(4));
                if (expanded.contains(x, y)) otherLabelAtTap = true;
            }
            if (otherLabelAtTap || !CloneLogic.exactCloneTapAcceptable(
                    label.bounds.left, label.bounds.top,
                    label.bounds.right, label.bounds.bottom,
                    cellBounds.left, cellBounds.top,
                    cellBounds.right, cellBounds.bottom,
                    x, y, snap.screenW, snap.screenH)) {
                // Target exact di tepi bawah: gulir masuk penuh dulu
                // dengan primitif yang sama, lalu nilai label yang
                // sama ulang. Geometri lain tetap waiting aman.
                int edgeDirection = otherLabelAtTap ? 0
                        : CloneLogic.cloneLocateEdgeScrollDirection(
                                label.bounds.bottom,
                                cellBounds.bottom, snap.screenH);
                if (edgeDirection > 0 && j2FindEdgeScrolls < 3
                        && locateSwipe(snap, true, gen, signature)) {
                    j2FindEdgeScrolls++;
                    j2FindScrolls++;
                    swipeFailures = 0;
                    extendDeadline(15000);
                    status(wanted + " di tepi bawah grid, anata. "
                            + "Kugulir masuk penuh dulu ya.");
                    return;
                }
                enterWaiting(WAIT_GENERIC,
                        "Sel ikon " + wanted + " belum bisa kupastikan "
                                + "tanpa mengenai clone lain, anata. Aku "
                                + "tidak mengetuknya; periksa gridnya ya, "
                                + "lalu ketuk Periksa ulang.",
                        "", 0, 0);
                return;
            }
            if (panelChanged) {
                // Panel baru diringkas tick ini; ketuk sel exact
                // sesudah geometri ringkas terpasang, bukan menembus
                // kartu expanded yang sedang menyusut.
                waitMs(350);
                return;
            }
            boolean dispatched = tapPoint(x, y, gen, false, () -> {
                j2TapPending = true;
                j2TapDispatchedAt = System.currentTimeMillis();
            });
            if (dispatched) {
                j2TapAttempts++;
                // Belum exact-proven: bukti baru ada bila grid benar-benar
                // ditinggalkan menuju sesi clone/dialog/login nomor ini.
                j2TappedExactClone = false;
                store.mergeObservedCloneNumbers("Pekerjaan 2",
                        j2SeenBasic, j2SeenNumbers);
                store.addLog("Ikon " + wanted
                        + " kuketuk dari sel grid exact-nya; kutunggu bukti "
                        + "clone itu yang terbuka.");
                status("Aku buka " + wanted + " ya, anata.");
                j2GraceUntil = System.currentTimeMillis() + scaled(4000);
                waitMs(1600);
                // Locate selesai: panel pulih normal untuk dialog/
                // login; bila ketukan meleset dan kembali ke grid,
                // locate berikutnya merapatkan panel lagi.
                PanelService.setScanCompact(false);
                resetFindMovement();
                setStage(S2_WAIT_LOGIN, 45000);
            } else {
                j2TapPending = false;
                waitMs(900);
            }
            return;
        }
        if (j2FindPhase == 0) {
            // Penolakan semantik exact bukan tepi atas locate.
            if (topProofNow) {
                j2FindTopProof = true;
                if (!j2FindSignature.isEmpty()
                        && !CloneLogic.cloneScanWindowMoved(
                                j2FindSignature, signature)) {
                    j2FindStable++;
                } else {
                    j2FindSignature = signature;
                    j2FindStable = 1;
                }
                if (j2FindStable >= 2) {
                    j2FindPhase = 1;
                    j2FindDownProgressed = false;
                    j2FindScrolls = 0;
                    j2FindStable = 0;
                    j2FindLastVisible = visible;
                    // Arah berubah: mask tidak-bergerak arah naik
                    // tidak mewarisi kegagalan ke pencarian turun.
                    scanNoMoveMethodMask = 0;
                    scanPendingMethod = 0;
        scanPendingGestureSeq = 0L;
                    scanPendingSemanticExactRejected = false;
                    scanPendingSignature = "";
                    scanPendingStableReadings = 0;
                    scanExactEdgeUp = false;
                    scanExactEdgeDown = false;
                    scanSemanticNoCandidateTicks = 0;
                    scanSwipeSinceReading = false;
                    status("Sudah di atas grid. Aku cari " + wanted + " turun ya, anata.");
                } else {
                    waitMs(500);
                    extendDeadline(8000);
                }
                return;
            }
            if (!j2FindSignature.isEmpty()
                    && !CloneLogic.cloneScanWindowMoved(
                            j2FindSignature, signature)) {
                j2FindStable++;
            } else {
                j2FindSignature = signature;
                j2FindStable = 0;
            }
            if (findMethodsExhausted && j2FindScrolls < 90) {
                scanNoMoveMethodMask = 0;
                scanExactEdgeUp = false;
                scanExactEdgeDown = false;
                findMethodsExhausted = false;
            }
            if (j2FindScrolls >= 90 || findMethodsExhausted) {
                store.mergeObservedCloneNumbers(
                        "Pekerjaan 2 (bukti parsial)",
                        j2SeenBasic, j2SeenNumbers);
                enterWaiting(WAIT_RETRY,
                        "Pencarian " + wanted + " belum mencapai atas "
                                + "grid yang terbukti, anata. Aku tidak "
                                + "menyimpulkan nomornya tidak ada; periksa "
                                + "gridnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
                return;
            }
            if (locateSwipe(snap, false, gen, signature)) {
                j2FindScrolls++; swipeFailures = 0; extendDeadline(15000);
            } else if (++swipeFailures >= 3) {
                recover("kembali ke atas grid mencari " + wanted);
            }
            waitMs(900);
            return;
        }
        // Bacaan stabil hanya dikreditkan sesudah guliran terkirim,
        // grid menetap, dan jendela benar-benar bergerak (atau
        // semua metode berbeda habis). Swipe diterima tetapi
        // jendela diam di tengah mengganti metode, bukan menumpuk
        // bukti bawah sampai target disimpulkan tidak ada.
        if (findWindowMovedDown) j2FindDownProgressed = true;
        boolean locateBottomWindowProof =
                CloneLogic.cloneScanBottomWindowProof(
                        j2FindDownProgressed, visible.contains(0),
                        locateMaxLabelBottom,
                        gridEvidence.gridBounds == null ? 0
                                : gridEvidence.gridBounds.bottom,
                        dp(16),
                        gridEvidence.collectionRowCount > 0
                                && gridEvidence.maxVisibleCollectionRow
                                        >= gridEvidence.collectionRowCount - 1,
                        gridEvidence.gridBounds != null);
        if (!j2FindLastVisible.isEmpty()
                && visible.equals(j2FindLastVisible)) {
            // Label sama + baris bergeser substansial adalah bounce
            // dasar yang nyata; label sama tanpa gerak bukan bukti.
            // Bounce di jangkar atas/tengah juga bukan bawah.
            if (locateBottomWindowProof
                    && CloneLogic.cloneScanNoNewCredited(false,
                    scanSwipeSinceReading,
                    System.currentTimeMillis() - scanLastSwipeAt,
                    findWindowMoved, scanExactEdgeDown,
                    findKnownMore)) {
                j2FindStable++;
            }
            j2FindSignature = signature;
        } else {
            j2FindSignature = signature;
            j2FindStable = 0;
            j2FindLastVisible = visible;
        }
        scanSwipeSinceReading = false;
        if (CloneLogic.cloneLocateBottomProof(j2FindTopProof,
                j2FindGridProven, j2FindWindowGap,
                j2FindSawSignatureChange, j2FindScrolls,
                j2SeenNumbers.size(), j2FindStable,
                findMethodsExhausted && scanExactEdgeDown,
                findKnownMore)) {
            // Tidak ditemukan hanya sesudah semua metode + bawah
            // terbukti dari jangkar atas perjalanan kontinu.
            PanelService.setScanCompact(false);
            resetFindMovement();
            store.saveCloneScan(j2SeenBasic, j2SeenNumbers,
                    System.currentTimeMillis(), "Pekerjaan 2", true);
            store.setJob2Status(j2Current, "Tidak ditemukan");
            logStatus(wanted + " tidak ditemukan sesudah pencarian grid penuh, anata. Aku lewati ya.");
            nextJob2Number();
            return;
        }
        if (findMethodsExhausted && j2FindScrolls < 90) {
            scanNoMoveMethodMask = 0;
            scanExactEdgeUp = false;
            scanExactEdgeDown = false;
            findMethodsExhausted = false;
        }
        if (findMethodsExhausted) {
            store.mergeObservedCloneNumbers(
                    "Pekerjaan 2 (bukti parsial)",
                    j2SeenBasic, j2SeenNumbers);
            enterWaiting(WAIT_RETRY,
                    findKnownMore
                            ? "Pencarian " + wanted + " macet di tengah "
                                    + "grid, anata: semua cara gulir "
                                    + "sudah kucoba dan nomor yang "
                                    + "kuketahui ada belum terkumpul. "
                                    + "Aku tidak menyimpulkan nomornya "
                                    + "tidak ada; periksa gridnya ya, "
                                    + "lalu ketuk Lanjut."
                            : "Pencarian " + wanted + " belum membuktikan grid "
                                    + "tergulir penuh, anata. Aku tidak "
                                    + "menyimpulkan nomornya tidak ada; periksa "
                                    + "gridnya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
            return;
        }
        if (j2FindScrolls >= 90) {
            recover("mencari " + wanted + " di grid (pencarian belum lengkap)");
            return;
        }
        if (locateSwipe(snap, true, gen, signature)) {
            j2FindScrolls++; swipeFailures = 0; extendDeadline(15000);
        } else if (++swipeFailures >= 3) {
            recover("mencari " + wanted + " di grid (guliran ditolak)");
        }
        waitMs(900);
    }

    /** Error login nyata per node; pilihan kode normal bukan error. */
    private boolean hasLoginError(Snapshot snap) {
        // Home exact sesudah submit/captcha lewat adalah bukti sudah
        // masuk; teks error lama di snapshot gabungan tidak boleh
        // mengubahnya menjadi waiting error/skip. Error sungguhan
        // tanpa bukti home tetap dinilai di bawah.
        if (homeCompletion(snap) == CloneLogic.HOME_COMPLETION_DONE) {
            return false;
        }
        String loginPkg = loginSessionPackage(snap);
        for (Node n : snap.nodes) {
            // Node tersembunyi/di luar layar dari jendela lama bukan
            // pesan error yang sedang tampil.
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || n.bounds.right <= 0 || n.bounds.bottom <= 0
                    || n.bounds.left >= snap.screenW
                    || n.bounds.top >= snap.screenH) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n,
                            loginPkg.isEmpty() ? snap.rootPackage : loginPkg);
            if (!adoptable) continue;
            if (CloneLogic.captchaText(n.text)
                    || CloneLogic.captchaText(n.desc)) continue;
            if (CloneLogic.loginErrorText(n.text)
                    || CloneLogic.loginErrorText(n.desc)) return true;
        }
        return false;
    }

    private boolean hasCaptcha(Snapshot snap) {
        String loginPkg = loginSessionPackage(snap);
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()
                    || n.bounds.right <= 0 || n.bounds.bottom <= 0
                    || n.bounds.left >= snap.screenW
                    || n.bounds.top >= snap.screenH) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n,
                            loginPkg.isEmpty() ? snap.rootPackage : loginPkg);
            if (adoptable && (CloneLogic.captchaText(n.text)
                    || CloneLogic.captchaText(n.desc))) return true;
        }
        return false;
    }

    private void enterCaptchaWaiting() {
        enterWaiting(WAIT_CAPTCHA,
                "Ada captcha di VMOSCloud" + j2Current + ", anata. "
                        + "Tolong selesaikan captchanya di layar clone ya; "
                        + "aku tidak menebak/menggesernya dan tidak "
                        + "melewati nomor ini. Sesudah selesai ketuk "
                        + "Sudah kuselesaikan, periksa ya.",
                "", 0, 0);
    }

    /** Prompt kode verifikasi tampil dalam sesi clone exact ini. */
    private boolean hasVerificationCodePrompt(Snapshot snap) {
        String loginPkg = loginSessionPackage(snap);
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n) || !n.visible || n.bounds.isEmpty()
                    || n.bounds.right <= 0 || n.bounds.bottom <= 0
                    || n.bounds.left >= snap.screenW
                    || n.bounds.top >= snap.screenH) continue;
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, n.pkg, true)
                    : packageNode(snap, n,
                            loginPkg.isEmpty() ? snap.rootPackage : loginPkg);
            if (adoptable
                    && (CloneLogic.verificationCodePromptText(n.text)
                            || CloneLogic.verificationCodePromptText(
                                    n.desc))) {
                return true;
            }
        }
        return false;
    }

    private void enterCodeWaiting() {
        enterWaiting(WAIT_CODE,
                "Ada prompt kode verifikasi di VMOSCloud" + j2Current
                        + ", anata. Tolong masukkan kodenya di layar "
                        + "clone ya; aku tidak menebak kode dan tidak "
                        + "melewati nomor ini. Sesudah selesai ketuk "
                        + "Sudah kuselesaikan, periksa ya, atau Lewati "
                        + "nomor ini bila memang mau dilewati.",
                "", 0, 0);
    }

    private boolean hasLoginSuccessMarker(Snapshot snap) {
        return homeMarkerCount(snap) >= 2;
    }

    /**
     * Submit dicatat pada dispatch nyata. ACTION_CLICK sinkron dicatat
     * sesudah diterima; gesture panel-move dicatat di onDispatch.
     */
    private boolean tapSubmitNode(Node node, int gen, Runnable onDispatch) {
        if (node == null || node.bounds.isEmpty() || !actionAllowed(gen)) {
            return false;
        }
        try {
            if (node.live != null && node.clickable && node.enabled
                    && node.live.isClickable() && node.live.isEnabled()
                    && node.live.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK)) {
                if (onDispatch != null) onDispatch.run();
                return true;
            }
        } catch (Exception ignored) { }
        boolean moved = PanelService.moveAwayFromRect(node.bounds.left,
                node.bounds.top, node.bounds.right, node.bounds.bottom);
        return tapPoint(node.bounds.centerX(), node.bounds.centerY(),
                gen, moved, onDispatch);
    }

    // ------------------------------------------------------------ isi kolom

    private static final int FILL_DONE = 1;
    private static final int FILL_PROGRESS = 0;
    private static final int FILL_FAILED = -1;

    /**
     * Workflow imperatif satu keputusan (pelajaran APK rujukan, tanpa
     * menyalin kodenya): tap/focus kolom target sekali, cari node
     * FOCUS_INPUT editable dalam sesi clone exact, direct
     * ACTION_SET_TEXT penuh sekali, verifikasi exact/masked, dan
     * clipboard+ACTION_PASTE hanya bila set-text false. Keunggulan
     * Tsuma dipertahankan: exact clone, verifikasi exact/masked,
     * clipboard dibersihkan, dan latch membuat snapshot sesaat tidak
     * membuka focus/fill/paste lagi. Tidak ada prefix per karakter,
     * set-text kedua, long-press, atau menu Tempel.
     */
    private int fillField(Snapshot snap, Node field, String value,
                          boolean isEmail, int gen) {
        fillRootPresent = snap != null && snap.candidateWindowCount > 0;
        if (field == null) {
            fillCandidatePresent = false;
            fillCandidateEditable = false;
            clearClipboardIfPending();
            return FILL_PROGRESS;
        }
        fillCandidatePresent = true;
        fillCandidateEditable = fieldLike(field);
        if (field.focused) fillFocusProven = true;
        boolean latchProven = isEmail
                ? j2EmailExactVerified
                : CloneLogic.passwordLatchDecision(
                        j2PasswordFilledByUs, j2PasswordMaskedVerified,
                        j2PasswordFullDispatchAccepted,
                        j2PasswordSubmitted)
                        == CloneLogic.PASS_LATCH_SUBMIT;
        if (latchProven) {
            clearClipboardIfPending();
            fillVerifyPending = false;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = 0L;
            return FILL_DONE;
        }
        if (!isEmail && CloneLogic.passwordFieldEmpty(field.text)
                && !passwordFillStarted()) {
            j2PasswordSawEmptyBeforeFill = true;
        }
        // Clipboard hanya hidup selama satu dispatch paste; tick
        // verifikasi berikutnya membersihkannya sebelum keputusan apa
        // pun, berhasil maupun gagal.
        clearClipboardIfPending();
        if (fieldMatches(field, value, isEmail)) {
            fillVerifyPending = false;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = 0L;
            if (isEmail) {
                j2EmailExactVerified = true;
            } else {
                j2PasswordFullDispatchAccepted = true;
                saveContext();
                j2PasswordMaskedVerified = true;
                saveContext();
                j2PasswordFilledByUs = true;
                j2PasswordEmptyTicks = 0;
            }
            return FILL_DONE;
        }

        if ((isEmail || fillVerifyPending)
                && liveFieldMatches(snap, field, value, isEmail)) {
            // Node hidup exact/masked menang atas duplikat placeholder
            // basi di snapshot, juga sesudah latch sempat dibatalkan
            // oleh mismatch snapshot. Tidak ada refill/repaste.
            fillVerifyPending = false;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = 0L;
            if (isEmail) {
                j2EmailExactVerified = true;
            } else {
                j2PasswordFullDispatchAccepted = true;
                saveContext();
                j2PasswordMaskedVerified = true;
                saveContext();
                j2PasswordFilledByUs = true;
                j2PasswordEmptyTicks = 0;
            }
            return FILL_DONE;
        }
        if (fillVerifyPending && fillVerifyStartedAt <= 0L) {
            fillVerifyStartedAt = System.currentTimeMillis();
        }
        boolean verifyReady = fillVerifyPending
                && CloneLogic.fillVerifyReady(
                        System.currentTimeMillis() - fillVerifyStartedAt,
                        isEmail);
        int decision = CloneLogic.fillDispatchDecision(false, false,
                field.focused, j2FieldFocusAttempts >= 1,
                fillAttempt, fillSetTextAccepted, verifyReady);

        if (decision == CloneLogic.FILL_DECISION_FOCUS_ONCE) {
            j2FieldFocusAttempts = 1;
            PanelService.refresh(this);
            AccessibilityNodeInfo actionNode =
                    resolveLiveField(snap, field, isEmail);
            boolean alreadyFocused = false;
            try {
                alreadyFocused = actionNode != null
                        && actionNode.isFocused();
            } catch (Exception ignored) { }
            if (alreadyFocused) {
                fillFocusProven = true;
            } else {
                try {
                    if (actionNode != null) {
                        actionNode.performAction(
                                AccessibilityNodeInfo.ACTION_FOCUS);
                        if (actionNode.isClickable()) {
                            actionNode.performAction(
                                    AccessibilityNodeInfo.ACTION_CLICK);
                        }
                    }
                } catch (Exception ignored) { }
                int x = field.bounds.left + Math.max(dp(24),
                        (int) (field.bounds.width()
                                * (isEmail ? 0.28f : 0.40f)));
                boolean moved = PanelService.moveAwayFromRect(
                        field.bounds.left, field.bounds.top,
                        field.bounds.right, field.bounds.bottom);
                tapPoint(Math.min(field.bounds.right - dp(24), x),
                        field.bounds.centerY(), gen, moved);
            }
            if (!isEmail) extendFillDeadline();
            waitMs(900);
            return FILL_PROGRESS;
        }

        if (decision == CloneLogic.FILL_DECISION_SET_TEXT_ONCE) {
            fillSetTextAttempted = true;
            fillSetTextAccepted = false;
            boolean accepted = setNodeText(snap, field, value, isEmail, gen);
            fillSetTextAccepted = accepted;
            if (!isEmail && accepted) {
                j2PasswordFullDispatchAccepted = true;
                saveContext();
            }
            fillAttempt = CloneLogic.FILL_PHASE_SET_TEXT_VERIFY;
            fillStep = 0;
            fillVerifyPending = true;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = System.currentTimeMillis();
            if (isEmail) extendDeadline(10000);
            else extendFillDeadline();
            waitMs(800);
            return FILL_PROGRESS;
        }

        if (decision == CloneLogic.FILL_DECISION_VERIFY_WAIT) {
            fillVerifyTicks++;
            if (isEmail) extendDeadline(10000);
            else extendFillDeadline();
            waitMs(800);
            return FILL_PROGRESS;
        }

        if (decision
                == CloneLogic.FILL_DECISION_CLIPBOARD_PASTE_ONCE) {
            fillPasteAttempted = true;
            fillPasteAccepted = false;
            // Flag persisten ditulis sebelum clipboard disentuh, agar
            // proses mati di tengah tetap membersihkannya saat restore.
            clipboardClearPending = true;
            store.setClipboardSensitivePending(true);
            if (!putClipboardSensitive(value)) {
                fillClipboardAvailable = false;
                clearClipboardIfPending();
                fillAttempt = CloneLogic.FILL_PHASE_FINISHED;
                fillVerifyPending = false;
                return FILL_FAILED;
            }
            fillClipboardAvailable = true;
            AccessibilityNodeInfo actionNode =
                    resolveLiveField(snap, field, isEmail);
            boolean pasteAccepted = false;
            if (actionNode != null) {
                try {
                    actionNode.refresh();
                    if (actionNode.isFocused()) fillFocusProven = true;
                    // Pilih isi lama agar ACTION_PASTE menimpa, bukan
                    // menyisip di tengah. Tanpa refocus/long-press/menu.
                    try {
                        CharSequence shown = actionNode.getText();
                        int shownLen = shown == null ? 0 : shown.length();
                        Bundle selection = new Bundle();
                        selection.putInt(
                                AccessibilityNodeInfo
                                        .ACTION_ARGUMENT_SELECTION_START_INT, 0);
                        selection.putInt(
                                AccessibilityNodeInfo
                                        .ACTION_ARGUMENT_SELECTION_END_INT,
                                shownLen);
                        actionNode.performAction(
                                AccessibilityNodeInfo.ACTION_SET_SELECTION,
                                selection);
                    } catch (Exception ignored) { }
                    pasteAccepted = actionNode.performAction(
                            AccessibilityNodeInfo.ACTION_PASTE);
                } catch (Exception ignored) { }
            }
            fillPasteAccepted = pasteAccepted;
            if (!isEmail && pasteAccepted) {
                j2PasswordFullDispatchAccepted = true;
                saveContext();
            }
            fillAttempt = CloneLogic.FILL_PHASE_PASTE_VERIFY;
            fillVerifyPending = true;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = System.currentTimeMillis();
            if (isEmail) extendDeadline(10000);
            else extendFillDeadline();
            waitMs(900);
            return FILL_PROGRESS;
        }

        // FILL_DECISION_FAILED_CODED: dispatch diterima tetapi isi
        // tidak terbukti, atau paste sudah diverifikasi mismatch.
        // Berhenti berkode/waiting; tidak submit, tidak loop.
        if (fillSetTextAccepted || fillPasteAccepted) {
            fillDispatchAcceptedButUnverified = true;
        }
        clearClipboardIfPending();
        fillAttempt = CloneLogic.FILL_PHASE_FINISHED;
        fillVerifyPending = false;
        fillVerifyTicks = 0;
        fillVerifyStartedAt = 0L;
        return FILL_FAILED;
    }

    private boolean fieldMatches(Node field, String value, boolean isEmail) {
        return fieldTextMatches(field.text, value, isEmail);
    }

    private boolean fieldTextMatches(String shown, String value,
                                     boolean isEmail) {
        String text = shown == null ? "" : shown;
        if (isEmail) return CloneLogic.emailTextMatches(text, value);
        if (text.equals(value) && passwordFillStarted()) return true;
        boolean masked = CloneLogic.passwordMaskedFilled(text,
                value.length(), j2PasswordFullDispatchAccepted);
        return CloneLogic.passwordFillDone(masked,
                j2PasswordFullDispatchAccepted,
                j2PasswordSawEmptyBeforeFill, passwordFillStarted());
    }

    /**
     * Snapshot gabungan clone virtualisasi dapat memilih duplikat
     * placeholder basi walau kolom exact yang difokus/dispatch sudah
     * terisi. Selama fase verifikasi, baca ulang node hidup yang
     * sama (sesi exact + bounds beririsan lewat resolveLiveField)
     * tanpa focus/fill/paste lagi. Isi kata sandi tidak dilog.
     */
    private boolean liveFieldMatches(Snapshot snap, Node field,
                                     String value, boolean isEmail) {
        try {
            AccessibilityNodeInfo live =
                    resolveLiveField(snap, field, isEmail);
            if (live == null) return false;
            live.refresh();
            CharSequence shown = live.getText();
            return fieldTextMatches(
                    shown == null ? "" : shown.toString(), value, isEmail);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * Node hidup target dicari imperatif dengan urutan tegas:
     * FOCUS_INPUT editable dari root aktif, lalu FOCUS_INPUT editable
     * dari windows lain, baru kandidat snapshot exact yang di-refresh
     * (EditText turunan/ancestor-nya). Semua wajib sesi clone exact,
     * terlihat, enabled, dan bounds beririsan kolom target; panel
     * sendiri, keyboard, dan package asing tidak pernah dipilih.
     * Fokus yang sudah terbukti tidak diklik/difokus ulang.
     */
    private AccessibilityNodeInfo resolveLiveField(Snapshot snap, Node field,
                                                   boolean isEmail) {
        if (field == null || field.live == null) return null;
        try {
            AccessibilityNodeInfo activeRoot = getRootInActiveWindow();
            AccessibilityNodeInfo focused = focusedInputFromRoot(
                    snap, field, activeRoot, isEmail);
            if (focused != null) return focused;
        } catch (Exception ignored) { }
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) {
                for (AccessibilityWindowInfo window : windows) {
                    if (window == null || window.getType()
                            == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        continue;
                    }
                    AccessibilityNodeInfo root = null;
                    try { root = window.getRoot(); }
                    catch (Exception ignored) { }
                    AccessibilityNodeInfo focused = focusedInputFromRoot(
                            snap, field, root, isEmail);
                    if (focused != null) return focused;
                }
            }
        } catch (Exception ignored) { }

        AccessibilityNodeInfo best = null;
        int bestScore = -1;
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        queue.add(field.live);
        depths.add(0);
        int seen = 0;
        while (!queue.isEmpty() && seen++ < 220) {
            AccessibilityNodeInfo node = queue.poll();
            int depth = depths.poll();
            if (node == null) continue;
            try { node.refresh(); } catch (Exception ignored) { }
            int score = liveFieldScore(snap, field, node, isEmail);
            if (score > bestScore) {
                bestScore = score;
                best = node;
            }
            if (depth < 6) {
                int children = 0;
                try { children = node.getChildCount(); }
                catch (Exception ignored) { }
                for (int i = 0; i < children; i++) {
                    try {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) {
                            queue.add(child);
                            depths.add(depth + 1);
                        }
                    } catch (Exception ignored) { }
                }
            }
        }
        try {
            AccessibilityNodeInfo parent = field.live.getParent();
            int guard = 0;
            while (parent != null && guard++ < 6) {
                try { parent.refresh(); } catch (Exception ignored) { }
                int score = liveFieldScore(snap, field, parent, isEmail);
                if (score > bestScore) {
                    bestScore = score;
                    best = parent;
                }
                parent = parent.getParent();
            }
        } catch (Exception ignored) { }
        if (best != null && bestScore >= 0) {
            try {
                if (best.isFocused()) fillFocusProven = true;
                fillCandidateEditable = liveFieldLike(best);
            } catch (Exception ignored) { }
            return best;
        }
        // Tidak ada kandidat hidup yang lolos sesi/bounds/skor exact:
        // berhenti berkode pada dispatch, jangan paste ke wrapper
        // snapshot sembarangan seperti editable-pertama rujukan.
        fillCandidateEditable = false;
        return null;
    }

    private boolean liveFieldLike(AccessibilityNodeInfo node) {
        try {
            String cls = node.getClassName() == null ? ""
                    : node.getClassName().toString()
                            .toLowerCase(Locale.ROOT);
            String resId = node.getViewIdResourceName() == null ? ""
                    : node.getViewIdResourceName();
            return node.isEditable() || cls.contains("edittext")
                    || resId.endsWith("et_email")
                    || resId.endsWith("et_password");
        } catch (Exception ignored) {
            return false;
        }
    }

    private AccessibilityNodeInfo focusedInputFromRoot(
            Snapshot snap, Node field, AccessibilityNodeInfo root,
            boolean isEmail) {
        if (root == null) return null;
        try {
            AccessibilityNodeInfo focused = root.findFocus(
                    AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused == null) return null;
            try { focused.refresh(); } catch (Exception ignored) { }
            if (!focused.isEditable()) return null;
            if (liveFieldScore(snap, field, focused, isEmail) < 0) {
                return null;
            }
            fillFocusProven = true;
            fillCandidateEditable = true;
            return focused;
        } catch (Exception ignored) {
            return null;
        }
    }

    private int liveFieldScore(Snapshot snap, Node field,
                               AccessibilityNodeInfo node, boolean isEmail) {
        try {
            String pkg = packageOf(node);
            boolean adoptable = job2ExactLoginContext()
                    ? loginSessionAdoptable(snap, pkg, true)
                    : pkg.equals(snap.rootPackage);
            if (!adoptable || !node.isVisibleToUser() || !node.isEnabled()) {
                return -1;
            }
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty() || !CloneLogic.rectsOverlap(
                    field.bounds.left, field.bounds.top,
                    field.bounds.right, field.bounds.bottom,
                    bounds.left, bounds.top, bounds.right, bounds.bottom)) {
                return -1;
            }
            String cls = node.getClassName() == null ? ""
                    : node.getClassName().toString().toLowerCase(Locale.ROOT);
            String resId = node.getViewIdResourceName() == null ? ""
                    : node.getViewIdResourceName();
            CharSequence hintCs = node.getHintText();
            CharSequence textCs = node.getText();
            String hint = ((hintCs == null ? "" : hintCs.toString()) + " "
                    + (textCs == null ? "" : textCs.toString()))
                    .toLowerCase(Locale.ROOT);
            boolean editText = cls.contains("edittext");
            if (isEmail) {
                if (!node.isEditable() && !editText
                        && !resId.endsWith("et_email")) return -1;
                int score = 0;
                if (node.isEditable()) score += 40;
                if (editText) score += 20;
                if (resId.endsWith("et_email")) score += 15;
                if (hint.contains("email")) score += 10;
                if (node.isFocused()) score += 10;
                return score;
            }
            boolean exactHint = hint.contains("masukkan kata sandi anda");
            if (!exactHint && !resId.endsWith("et_password")
                    && !node.isPassword() && !hint.contains("kata sandi")
                    && !hint.contains("password")) return -1;
            int score = CloneLogic.passwordFieldScore(node.isEditable(),
                    node.isPassword(), editText,
                    resId.endsWith("et_password"), exactHint, true, true,
                    bounds.width(), bounds.height(), snap.screenW,
                    snap.density);
            if (score >= 0 && node.isFocused()) score += 10;
            return score;
        } catch (Exception ignored) {
            return -1;
        }
    }

    private boolean setNodeText(Snapshot snap, Node field, String value,
                                boolean isEmail, int gen) {
        if (field == null || !actionAllowed(gen)) return false;
        AccessibilityNodeInfo actionNode =
                resolveLiveField(snap, field, isEmail);
        if (actionNode == null) return false;
        try {
            actionNode.refresh();
            // Fokus hanya dilakukan sekali di fillField; dispatch ini
            // tidak refocus, termasuk sesudah exact/masked terbukti.
            if (actionNode.isFocused()) fillFocusProven = true;
            Bundle args = new Bundle();
            args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    value);
            return actionNode.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } catch (Exception ignored) { return false; }
    }

    /** Kode alasan aman; tidak memuat isi/panjang kata sandi. */
    private String fillReasonCode(boolean secretAvailable) {
        return CloneLogic.passwordFillReason(secretAvailable,
                fillRootPresent, fillCandidatePresent,
                fillCandidateEditable, fillFocusProven,
                fillSetTextAttempted, fillSetTextAccepted,
                fillPasteAttempted, fillPasteAccepted,
                fillClipboardAvailable, fillPasteMenuSeen,
                fillDispatchAcceptedButUnverified);
    }

    private String snapshotDiagnostic(Snapshot snap) {
        return "root=" + (snap.rootPackage.isEmpty() ? "-" : snap.rootPackage)
                + " host=" + (hostPackageFor(snap).isEmpty()
                        ? "-" : hostPackageFor(snap))
                + " bukti-host=" + snap.hostProof
                + " host-ambigu=" + snap.hostAmbiguous
                + " host-konflik=" + (snap.hostConflictPackage.isEmpty()
                        ? "-" : snap.hostConflictPackage)
                + " jendela=" + snap.windowCount
                + " kandidatJendela=" + snap.candidateWindowCount
                + " node=" + snap.nodes.size()
                + " terpotong=" + snap.truncated
                + " keyboard=" + snap.keyboardVisible;
    }

    private boolean putClipboardSensitive(String value) {
        try {
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            ClipData clip = ClipData.newPlainText("tsuma-sensitive", value);
            if (Build.VERSION.SDK_INT >= 33) {
                PersistableBundle extras = new PersistableBundle();
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** True hanya bila clip sensitif terbukti sudah tidak ada. */
    private boolean clearClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            ClipData current = cm.getPrimaryClip();
            if (current == null || current.getDescription() == null) {
                // Akses background dapat ditolak/null: belum terbukti
                // bersih, flag wajib dipertahankan untuk retry.
                return false;
            }
            CharSequence label = current.getDescription().getLabel();
            // Jangan hapus clipboard baru milik user; label lain yang
            // terbaca membuktikan clip sensitif kita sudah terganti.
            if (label == null) return false;
            if (!"tsuma-sensitive".contentEquals(label)) return true;
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
            else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void clearClipboardIfPending() {
        if (clipboardClearPending || (store != null
                && store.clipboardSensitivePending())) {
            if (clearClipboard()) {
                clipboardClearPending = false;
                if (store != null) store.setClipboardSensitivePending(false);
            }
        }
    }

    private void tickPaste(Snapshot snap, boolean isEmail, int gen) {
        if ((isEmail && j2EmailExactVerified)
                || (!isEmail && CloneLogic.passwordLatchDecision(
                        j2PasswordFilledByUs, j2PasswordMaskedVerified,
                        j2PasswordFullDispatchAccepted,
                        j2PasswordSubmitted)
                        == CloneLogic.PASS_LATCH_SUBMIT)) {
            // Latch exact/masked mengalahkan menu paste basi.
            clearClipboardIfPending();
            fillVerifyPending = false;
            setStage(isEmail ? S2_CLOSE_KB_EMAIL : S2_CLOSE_KB_PASS, 20000);
            return;
        }
        CloneLogic.Page page = classify(snap);
        if ((isEmail && page != CloneLogic.Page.LOGIN_EMAIL)
                || (!isEmail && page != CloneLogic.Page.LOGIN_PASSWORD)
                || !packageMatches(snap)) {
            clearClipboardIfPending();
            fillAttempt = 3;
            fillVerifyPending = false;
            setStage(isEmail ? S2_FILL_EMAIL : S2_FILL_PASS, 30000);
            return;
        }
        Node paste = null;
        String loginPkg = loginSessionPackage(snap);
        String[] pastePackages = {loginPkg, snap.rootPackage,
                hostPackageFor(snap), "android"};
        for (String pkg : pastePackages) {
            if (pkg == null || pkg.isEmpty()) continue;
            paste = findExactInPackage(snap, pkg, "Tempel", "Paste");
            if (paste != null) break;
        }
        if (paste != null) {
            fillPasteMenuSeen = true;
            boolean tapped = tapNode(snap.clickableAncestor(paste), gen);
            if (tapped) fillPasteAccepted = true;
            if (!isEmail && tapped) {
                j2PasswordFullDispatchAccepted = true;
                saveContext();
            }
            // Tahap menu paste hanya sisa restore versi lama; hasil
            // tap-nya masuk fase verifikasi paste yang sama.
            fillAttempt = CloneLogic.FILL_PHASE_PASTE_VERIFY;
            fillVerifyPending = true;
            fillVerifyTicks = 0;
            fillVerifyStartedAt = System.currentTimeMillis();
            if (!isEmail) extendFillDeadline();
            waitMs(900);
            setStage(isEmail ? S2_FILL_EMAIL : S2_FILL_PASS, 30000);
            return;
        }
        if (timedOut()) {
            fillPasteMenuSeen = false;
            clearClipboardIfPending();
            fillAttempt = 3;
            fillVerifyPending = false;
            setStage(isEmail ? S2_FILL_EMAIL : S2_FILL_PASS, 30000);
        }
    }

    private void tickFillEmail(Snapshot snap, int gen) {
        String email = runEmail();
        if (email == null || !CloneLogic.validEmail(email)) {
            enterWaiting(WAIT_RETRY,
                    "Email untuk VMOSCloud" + j2Current
                            + " kosong atau belum benar, anata. Aku tidak pakai "
                            + "email lain. Isi dulu di Tsuma 2, lalu ketuk Lanjut ya.",
                    "", 0, 0);
            return;
        }
        if (j2EmailExactVerified) {
            Node latchedField = emailField(snap);
            boolean latchedExact = latchedField != null
                    && (fieldMatches(latchedField, email, true)
                            || liveFieldMatches(snap, latchedField,
                                    email, true));
            int latchDecision = CloneLogic.emailLatchDecision(true,
                    latchedField != null, latchedExact,
                    j2EmailRepairCycles);
            if (latchDecision == CloneLogic.EMAIL_SUBMIT_READY) {
                // Exact sudah terbukti sekali: jangan focus/fill/paste
                // lagi hanya karena snapshot sesaat tidak terbaca.
                clearClipboardIfPending();
                fillVerifyPending = false;
                setStage(S2_CLOSE_KB_EMAIL, 20000);
                return;
            }
            // Mismatch nyata membatalkan latch; perbaikan terbatas
            // dinilai tahap submit sebelum kembali ke sini.
            j2EmailExactVerified = false;
            if (latchDecision == CloneLogic.EMAIL_SUBMIT_WAIT) {
                setStage(S2_CLOSE_KB_EMAIL, 20000);
                return;
            }
        }
        if (classify(snap) != CloneLogic.Page.LOGIN_EMAIL || !packageMatches(snap)) {
            clearClipboardIfPending();
            if (timedOut()) onStageTimeout(snap, "menunggu halaman login email (terbaca: "
                    + CloneLogic.pageLabel(classify(snap)) + ")");
            return;
        }
        if (!loginPageSettled(snap, CloneLogic.Page.LOGIN_EMAIL)) {
            if (timedOut()) {
                enterWaiting(WAIT_RETRY,
                        "Halaman login email VMOSCloud" + j2Current
                                + " belum menetap sesudah kutunggu, anata. "
                                + "Email belum kuisi; periksa layarnya ya, "
                                + "lalu ketuk Lanjut.",
                        "", 0, 0);
            }
            return;
        }
        rememberVmPackage(snap);
        if (displayedOtherEmail(snap)) {
            enterWaiting(WAIT_SKIP,
                    "Kolom login VMOSCloud" + j2Current
                            + " sudah berisi email lain, anata. Aku tidak "
                            + "menimpanya; Lanjut berarti lewati nomor ini.",
                    "", 0, 0);
            return;
        }
        Node field = emailField(snap);
        if (field == null) {
            if (timedOut()) onStageTimeout(snap, "mencari kolom email");
            return;
        }
        int result = fillField(snap, field, email, true, gen);
        if (result == FILL_DONE) {
            store.addLog("Email VMOSCloud" + j2Current + " terisi persis: "
                    + CloneLogic.maskEmail(email) + ".");
            markProgress();
            fillAttempt = 0;
            fillStep = 0;
            j2FieldFocusAttempts = 0;
            j2KeyboardBackSent = false;
            j2KeyboardBacks = 0;
            if (snap.keyboardVisible) {
                j2KeyboardBackSent = globalBack(gen);
                j2KeyboardBacks = j2KeyboardBackSent ? 1 : 0;
            }
            waitMs(900);
            setStage(S2_CLOSE_KB_EMAIL, 20000);
        } else if (result == FILL_FAILED) {
            j2EmailExactVerified = false;
            String shown = field.text == null ? "" : field.text.trim();
            String reason = fillReasonCode(true);
            store.addLog("Isi email VMOSCloud" + j2Current
                    + " berhenti exact: terbaca="
                    + CloneLogic.maskEmail(shown)
                    + " target=" + CloneLogic.maskEmail(email)
                    + " metode=focus-sekali,direct-set-text-sekali"
                    + (fillPasteAttempted
                            ? ",clipboard-paste-sekali" : "")
                    + " alasan=" + reason
                    + " hasil=mismatch; MASUK / DAFTAR tidak ditekan.");
            enterWaiting(WAIT_RETRY,
                    "Email VMOSCloud" + j2Current + " belum exact, anata: "
                            + "kolom terbaca " + CloneLogic.maskEmail(shown)
                            + ", targetnya " + CloneLogic.maskEmail(email)
                            + " (alasan aman: " + reason + "). "
                            + "Aku berhenti sesudah satu keputusan isi, "
                            + "tidak bolak-balik paste dan tidak menekan "
                            + "MASUK / DAFTAR. Periksa layarnya ya, lalu "
                            + "ketuk Lanjut untuk kucoba lagi.",
                    "", 0, 0);
            fillAttempt = 0;
            fillStep = 0;
            j2EmailRepairCycles = 0;
        }
    }

    private void tickCloseKbEmail(Snapshot snap, int gen) {
        String email = runEmail();
        Node field = emailField(snap);
        Node button = emailSubmitButton(snap);
        CloneLogic.Page page = classify(snap);
        boolean exactNow = field != null && email != null
                && (fieldMatches(field, email, true)
                        || liveFieldMatches(snap, field, email, true));
        if (exactNow) j2EmailExactVerified = true;
        // Sesudah latch exact, klasifikasi transien/snapshot kolom
        // tidak terbaca tidak boleh mengembalikan tahap ke isi/paste
        // atau pemulihan grid. Tombol submit exact dalam sesi yang
        // sama cukup untuk melanjutkan; grid/password/home/captcha
        // tetap dinilai pemanggil/tahap lain.
        boolean latchedSubmitPage = j2EmailExactVerified
                && packageMatches(snap) && button != null
                && page != CloneLogic.Page.CLONE_MAIN
                && page != CloneLogic.Page.LOGIN_PASSWORD
                && page != CloneLogic.Page.VMOS_HOME;
        if ((page != CloneLogic.Page.LOGIN_EMAIL || !packageMatches(snap))
                && !latchedSubmitPage) {
            if (timedOut()) {
                if (j2EmailExactVerified) {
                    enterWaiting(WAIT_RETRY,
                            "Email VMOSCloud" + j2Current
                                    + " sudah terbukti exact, anata, tetapi tombol "
                                    + "MASUK / DAFTAR belum terbaca jelas. Aku tidak "
                                    + "mengisi/paste ulang; periksa layarnya ya, lalu "
                                    + "ketuk Lanjut untuk submit sekali.",
                            "", 0, 0);
                } else {
                    onStageTimeout(snap, "menunggu halaman login email (terbaca: "
                            + CloneLogic.pageLabel(page) + ")");
                }
            }
            return;
        }
        int submitDecision = CloneLogic.emailLatchDecision(
                j2EmailExactVerified, field != null, exactNow,
                j2EmailRepairCycles);
        if (submitDecision == CloneLogic.EMAIL_SUBMIT_WAIT) {
            String shown = field == null || field.text == null
                    ? "(kolom tidak terbaca)" : field.text.trim();
            store.addLog("Submit email VMOSCloud" + j2Current
                    + " ditahan exact: terbaca="
                    + CloneLogic.maskEmail(shown)
                    + " target=" + CloneLogic.maskEmail(email)
                    + " siklusPerbaikan="
                    + j2EmailRepairCycles
                    + "; MASUK / DAFTAR tidak ditekan.");
            enterWaiting(WAIT_RETRY,
                    "Email VMOSCloud" + j2Current + " belum terbukti exact, "
                            + "anata: kolom terbaca "
                            + CloneLogic.maskEmail(shown)
                            + ", targetnya " + CloneLogic.maskEmail(email)
                            + ". Aku tidak "
                            + "menekan MASUK / DAFTAR. Periksa layarnya ya, "
                            + "lalu ketuk Lanjut untuk kuperbaiki.",
                    "", 0, 0);
            j2EmailExactVerified = false;
            j2EmailRepairCycles = 0;
            return;
        }
        if (submitDecision == CloneLogic.EMAIL_SUBMIT_REPAIR) {
            j2EmailExactVerified = false;
            j2EmailRepairCycles++;
            store.addLog("Email VMOSCloud" + j2Current
                    + " berubah sesudah terisi exact: terbaca="
                    + CloneLogic.maskEmail(field.text.trim())
                    + " target=" + CloneLogic.maskEmail(email)
                    + "; kuperbaiki siklus " + j2EmailRepairCycles
                    + ", belum submit.");
            fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
            j2FieldFocusAttempts = 0;
            setStage(S2_FILL_EMAIL, 30000);
            return;
        }
        Node consent = consentCheckbox(snap);
        if (consentTextPresent(snap) && consent != null && !consent.checked) {
            if (j2CheckboxAttempts < 2) {
                j2CheckboxAttempts++;
                tapNode(snap.clickableAncestor(consent), gen);
                waitMs(800);
                extendDeadline(6000);
            } else {
                enterWaiting(WAIT_RETRY,
                        "Checkbox persetujuan VMOSCloud" + j2Current
                                + " belum tercentang, anata. Aku tidak "
                                + "menekan MASUK / DAFTAR; periksa layarnya "
                                + "ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            }
            return;
        }
        if (consentTextPresent(snap) && consent == null) {
            // Checkbox tidak terbaca bukan bukti tercentang:
            // tunggu, jangan submit menebak.
            if (timedOut()) {
                enterWaiting(WAIT_RETRY,
                        "Teks persetujuan tampil tetapi checkbox VMOSCloud"
                                + j2Current + " tidak terbaca, anata. Aku tidak "
                                + "menebak; periksa layarnya ya, lalu ketuk Lanjut.",
                        "", 0, 0);
            } else waitMs(800);
            return;
        }
        boolean usable = button != null
                && loginSessionAdoptable(snap, button.pkg, job2ExactLoginContext())
                && CloneLogic.submitButtonUsable(button.visible, button.enabled,
                        button.bounds.top, button.bounds.bottom,
                        snap.keyboardVisible, snap.keyboardTop);
        int keyboardDecision = CloneLogic.keyboardCloseDecision(
                snap.keyboardVisible, j2KeyboardBackSent,
                j2KeyboardBacks, usable, timedOut());
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_BACK) {
            j2KeyboardBacks++;
            j2KeyboardBackSent = globalBack(gen);
            if (!j2KeyboardBackSent && j2KeyboardBacks < 2) {
                j2KeyboardBackSent = false;
            }
            waitMs(800);
            extendDeadline(6000);
            return;
        }
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_WAIT) {
            waitMs(800);
            return;
        }
        if (usable) {
            if (j2EmailSubmitAttempts >= 1 || j2EmailSubmitted) {
                enterWaiting(WAIT_SKIP,
                        "Tombol MASUK / DAFTAR VMOSCloud" + j2Current
                                + " sudah kuketuk sekali tetapi halaman kata "
                                + "sandi belum tampil, anata. Aku tidak klik "
                                + "lagi; Lanjut berarti lewati nomor ini.",
                        "", 0, 0);
                return;
            }
            Node target = snap.clickableAncestor(button);
            boolean tapped = tapSubmitNode(target, gen, () -> {
                j2EmailSubmitAttempts = 1;
                j2EmailSubmitted = true;
                saveContext();
            });
            if (tapped) {
                store.addLog("Tombol MASUK / DAFTAR VMOSCloud" + j2Current
                        + " kuketuk sekali"
                        + (snap.keyboardVisible
                                ? "; keyboard masih tampil tetapi tombol "
                                        + "jelas di atasnya." : "."));
                waitMs(1600);
                setStage(S2_WAIT_PASS, 45000);
            } else waitMs(900);
            return;
        }
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_WAITING) {
            enterWaiting(WAIT_RETRY,
                    "Tombol MASUK / DAFTAR VMOSCloud" + j2Current
                            + " belum terlihat jelas di atas keyboard, anata. "
                            + "Aku tidak mengetuk membabi buta; turunkan "
                            + "keyboardnya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
        }
    }

    /**
     * Bukti halaman mengalahkan flag submitted persisten: halaman kata
     * sandi exact, email cocok, kolom kosong/placeholder berarti MASUK
     * belum terbukti tertekan dengan kata sandi terisi. Flag basi
     * dibersihkan sekali (persisten) dan routing wajib ke isi kata
     * sandi, dari jalur resume/recover/waiting/restore mana pun.
     * Mengembalikan true bila tick ini sudah diarahkan ke FILL_PASS.
     */
    /**
     * Nilai ulang label waiting lama terhadap halaman saat restore/
     * rebind. Snapshot sendiri tidak bertindak: bila halaman kata
     * sandi exact beremail cocok, kolom kosong, dan tanpa error,
     * waiting verifikasi/skip lama diubah persisten menjadi
     * fill-pass berlabel Isi kata sandi. Pilihan eksplisit anata
     * tetap yang membuka waiting.
     */
    private boolean reevaluateJob2WaitingLabel() {
        if (job != 2 || !waiting) {
            return false;
        }
        Snapshot snap = snapshot();
        if (packageMatches(snap) && hasCaptcha(snap)) {
            if (!WAIT_CAPTCHA.equals(waitingKind)) {
                enterCaptchaWaiting();
            }
            return true;
        }
        if (packageMatches(snap) && hasVerificationCodePrompt(snap)
                && !hasLoginError(snap)) {
            if (!WAIT_CODE.equals(waitingKind)) {
                enterCodeWaiting();
            }
            return true;
        }
        // Beranda exact sesudah submit, atau sesudah waiting captcha
        // yang captchanya sudah lewat, bukan waiting error/skip.
        // Tetap ditahan sampai pilihan eksplisit; pilihan itu lalu
        // dicatat selesai oleh completeJob2FromHome.
        int homeDecision = homeCompletion(snap);
        if (homeDecision == CloneLogic.HOME_COMPLETION_DONE
                || (WAIT_CAPTCHA.equals(waitingKind)
                        && homeDecision
                                == CloneLogic.HOME_COMPLETION_ASK)) {
            if (WAIT_GENERIC.equals(waitingKind)
                    && store.waitingMessage().contains("sudah masuk")) {
                return true;
            }
            j2PendingApproval = "home";
            j2HomeApproved = true;
            enterWaiting(WAIT_GENERIC,
                    "VMOSCloud" + j2Current + " sudah masuk, anata: "
                            + "beranda VMOS tampil dalam sesi clone ini. "
                            + "Ketuk Lanjut ya, kucatat selesai dan "
                            + "lanjut ke nomor berikutnya; nomor ini "
                            + "tidak kulewati.",
                    "", 0, 0);
            store.addLog("Waiting lama VMOSCloud" + j2Current
                    + " dinilai ulang dari beranda VMOS exact; label "
                    + "menjadi sudah masuk, bukan error/Lewati.");
            return true;
        }
        Node emailNode = emailField(snap);
        String targetEmail = runEmail();
        if (classify(snap) == CloneLogic.Page.LOGIN_EMAIL
                && packageMatches(snap) && emailNode != null
                && targetEmail != null
                && CloneLogic.emailCorruptedTarget(
                        emailNode.text, targetEmail)) {
            if (WAIT_RETRY.equals(waitingKind)
                    && store.waitingMessage().contains("terisi salah")) {
                return true;
            }
            enterWaiting(WAIT_RETRY,
                    "Email VMOSCloud" + j2Current + " terisi salah, anata: "
                            + "kolom terbaca "
                            + CloneLogic.maskEmail(emailNode.text.trim())
                            + ", target exactnya "
                            + CloneLogic.maskEmail(targetEmail)
                            + ". Ketuk Lanjut ya, kuperbaiki sampai exact "
                            + "sebelum MASUK / DAFTAR; nomor ini tidak "
                            + "kulewati.",
                    "", 0, 0);
            store.addLog("Waiting lama VMOSCloud" + j2Current
                    + " dinilai ulang dari email rusak pola i->c; label "
                    + "menjadi Lanjut perbaiki, bukan Lewati.");
            return true;
        }
        return reevaluatePasswordWaitingLabel(snap);
    }

    private boolean reevaluatePasswordWaitingLabel(Snapshot snap) {
        if (job != 2 || !waiting || WAIT_FILL_PASS.equals(waitingKind)
                || !(WAIT_SKIP.equals(waitingKind)
                        || WAIT_VERIFY.equals(waitingKind)
                        || WAIT_VERIFY_SKIP.equals(waitingKind)
                        || WAIT_GENERIC.equals(waitingKind)
                        || WAIT_RETRY.equals(waitingKind))) {
            return false;
        }
        if (classify(snap) != CloneLogic.Page.LOGIN_PASSWORD
                || !packageMatches(snap) || hasLoginError(snap)) {
            return false;
        }
        Node field = passwordField(snap);
        boolean emailOk = !displayedOtherEmail(snap)
                && (displayedEmailMatches(snap)
                        || j2DirectPasswordApproved);
        if (field == null || !emailOk
                || !CloneLogic.passwordFieldEmpty(field.text)
                || j2StalePasswordSubmitCleared
                || (j2PasswordSubmitted && j2MaskedLatchProven())) {
            return false;
        }
        enterWaiting(WAIT_FILL_PASS,
                "Halaman kata sandi VMOSCloud" + j2Current
                        + " masih tampil, emailnya cocok, dan kolomnya"
                        + " kosong, anata. MASUK belum terbukti tertekan;"
                        + " ketuk Isi kata sandi ya, Tsuma, atau Lewati"
                        + " nomor ini bila memang mau dilewati.",
                "", 0, 0);
        store.addLog("Waiting VMOSCloud" + j2Current
                + " dinilai ulang dari halaman exact berkolom kosong;"
                + " label utama menjadi Isi kata sandi, bukan Lewati.");
        return true;
    }

    private boolean routeEmptyPasswordPageToFill(Snapshot snap) {
        if (classify(snap) != CloneLogic.Page.LOGIN_PASSWORD
                || !packageMatches(snap)) return false;
        Node field = passwordField(snap);
        if (field == null) return false;
        boolean emailOk = !displayedOtherEmail(snap)
                && (displayedEmailMatches(snap)
                        || j2DirectPasswordApproved);
        int route = CloneLogic.passwordResumeRoute(j2PasswordSubmitted,
                true, emailOk,
                CloneLogic.passwordFieldEmpty(field.text),
                j2StalePasswordSubmitCleared, j2MaskedLatchProven());
        if (route != CloneLogic.PASS_ROUTE_FILL) return false;
        if (j2PasswordMaskedVerified) {
            // Masked sudah terverifikasi dari dispatch kita. Snapshot
            // placeholder sesaat di tahap keyboard bukan bukti MASUK
            // basi dan tidak boleh mereset latch/progres; tahap
            // keyboard menilai kestabilan kosongnya sendiri.
            return false;
        }
        if (!j2PasswordSubmitted && S2_FILL_PASS.equals(stage)) {
            return false; // sudah di tahap isi; jangan reset counter
        }
        if (j2PasswordSubmitted) {
            j2PasswordSubmitted = false;
            j2StalePasswordSubmitCleared = true;
            saveContext();
            store.addLog("Flag MASUK VMOSCloud" + j2Current
                    + " basi: halaman kata sandi exact masih tampil dan"
                    + " kolomnya kosong, jadi kata sandi kuisi dulu,"
                    + " bukan kulewati.");
        }
        fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
        resetFillDiagnostics();
        j2FieldFocusAttempts = 0;
        j2PasswordClearAttempts = 0;
        resetPasswordFillProgress();
        markProgress();
        status("Halaman kata sandi VMOSCloud" + j2Current
                + " tampil dan kolomnya kosong. Aku isi ya, anata.");
        setStage(S2_FILL_PASS, 30000);
        return true;
    }

    private void tickFillPassword(Snapshot snap, int gen) {
        String password = j2RunPassword;
        if (password == null || password.isEmpty()) {
            String reason = fillReasonCode(false);
            store.addLog("Isi kata sandi VMOSCloud" + j2Current
                    + " berhenti: alasan=" + reason + " "
                    + snapshotDiagnostic(snap) + ".");
            enterWaiting(WAIT_RETRY,
                    "Kata sandi belum bisa kubaca dari simpanan tertanam "
                            + "(alasan aman: " + reason + "), anata. "
                            + "Tanam lagi di Tsuma 2, lalu ketuk Lanjut ya.",
                    "", 0, 0);
            return;
        }
        if (CloneLogic.passwordLatchDecision(j2PasswordFilledByUs,
                j2PasswordMaskedVerified,
                j2PasswordFullDispatchAccepted, j2PasswordSubmitted)
                == CloneLogic.PASS_LATCH_SUBMIT) {
            clearClipboardIfPending();
            fillVerifyPending = false;
            setStage(S2_CLOSE_KB_PASS, 20000);
            return;
        }
        if (classify(snap) != CloneLogic.Page.LOGIN_PASSWORD || !packageMatches(snap)) {
            clearClipboardIfPending();
            if (timedOut()) {
                // Timeout tahap isi tidak dipulihkan diam-diam ke grid:
                // progres parsial dipertahankan sampai waiting, dan
                // alasan aman wajib tampil.
                enterPasswordFillWaiting(snap,
                        "menunggu halaman kata sandi (terbaca: "
                                + CloneLogic.pageLabel(classify(snap)) + ")");
            }
            return;
        }
        if (!loginPageSettled(snap, CloneLogic.Page.LOGIN_PASSWORD)) {
            if (timedOut()) {
                enterPasswordFillWaiting(snap,
                        "menunggu halaman kata sandi menetap");
            }
            return;
        }
        rememberVmPackage(snap);
        if (displayedOtherEmail(snap)) {
            enterWaiting(WAIT_SKIP,
                    "Halaman kata sandi VMOSCloud" + j2Current + " untuk email lain, anata. "
                            + "Aku tidak memasukkan kata sandi; Lanjut berarti lewati nomor ini.",
                    "", 0, 0);
            return;
        }
        if (!displayedEmailMatches(snap) && !j2EmailSubmitted
                && !j2DirectPasswordApproved) {
            // Restore tahap sandi tanpa bukti email exact positif
            // tidak boleh mengisi kata sandi.
            if (timedOut()) {
                enterPasswordFillWaiting(snap,
                        "memastikan email tampil exact di halaman kata sandi");
            }
            return;
        }
        Node field = passwordField(snap);
        if (field == null) {
            fillRootPresent = snap.candidateWindowCount > 0;
            fillCandidatePresent = false;
            fillCandidateEditable = false;
            if (timedOut()) {
                enterPasswordFillWaiting(snap, "mencari kolom kata sandi");
            }
            return;
        }
        if (CloneLogic.passwordFieldEmpty(field.text)
                && !passwordFillStarted()) {
            j2PasswordSawEmptyBeforeFill = true;
        }
        // Masked lama tidak dikosongkan terpisah: satu direct
        // set-text penuh menimpanya, atau clipboard paste select-all
        // hanya bila set-text false. Masked lama sendiri tidak pernah
        // dianggap bukti terisi oleh kita.
        int result = fillField(snap, field, password, false, gen);
        if (result == FILL_DONE) {
            store.addLog("Kata sandi VMOSCloud" + j2Current
                    + " terisi dan terverifikasi tertutup.");
            markProgress();
            j2PasswordFilledByUs = true;
            j2PasswordMaskedVerified = true;
            saveContext();
            j2PasswordEmptyTicks = 0;
            j2FieldFocusAttempts = 0;
            j2KeyboardBackSent = false;
            j2KeyboardBacks = 0;
            if (snap.keyboardVisible) {
                j2KeyboardBackSent = globalBack(gen);
                j2KeyboardBacks = j2KeyboardBackSent ? 1 : 0;
            }
            waitMs(900);
            setStage(S2_CLOSE_KB_PASS, 20000);
        } else if (result == FILL_FAILED) {
            enterPasswordFillWaiting(snap, "mengisi kolom kata sandi");
        } else if (timedOut()) {
            enterPasswordFillWaiting(snap,
                    "mengisi kolom kata sandi sampai batas tahap");
        }
    }

    private void tickCloseKbPass(Snapshot snap, int gen) {
        boolean maskedLatch = CloneLogic.passwordLatchDecision(
                j2PasswordFilledByUs, j2PasswordMaskedVerified,
                j2PasswordFullDispatchAccepted, j2PasswordSubmitted)
                == CloneLogic.PASS_LATCH_SUBMIT;
        CloneLogic.Page page = classify(snap);
        Node latchButton = passwordSubmitButton(snap);
        boolean latchedSubmitPage = maskedLatch && packageMatches(snap)
                && latchButton != null
                && page != CloneLogic.Page.CLONE_MAIN
                && page != CloneLogic.Page.LOGIN_EMAIL
                && page != CloneLogic.Page.VMOS_HOME;
        if ((page != CloneLogic.Page.LOGIN_PASSWORD
                || !packageMatches(snap)) && !latchedSubmitPage) {
            if (timedOut()) {
                fillDispatchAcceptedButUnverified =
                        j2PasswordFullDispatchAccepted;
                enterPasswordFillWaiting(snap,
                        "menunggu halaman kata sandi sesudah masked "
                                + "terverifikasi (terbaca: "
                                + CloneLogic.pageLabel(page) + ")");
            }
            return;
        }
        if (!maskedLatch && routeEmptyPasswordPageToFill(snap)) return;
        if (displayedOtherEmail(snap) && !j2PasswordSubmitted) {
            enterWaiting(WAIT_SKIP,
                    "Halaman kata sandi VMOSCloud" + j2Current
                            + " berubah untuk email lain, anata. Aku tidak "
                            + "menekan MASUK; Lanjut berarti lewati nomor ini.",
                    "", 0, 0);
            return;
        }
        if (j2PasswordSubmitted) {
            verifyStartedAt = System.currentTimeMillis();
            verifyGoneTicks = 0;
            setStage(S2_VERIFY_LOGIN, 30000);
            return;
        }
        String password = j2RunPassword;
        Node field = passwordField(snap);
        boolean fieldMatchesNow = field != null && password != null
                && !password.isEmpty()
                && fieldMatches(field, password, false);
        if (fieldMatchesNow) {
            j2PasswordEmptyTicks = 0;
            j2PasswordMaskedVerified = true;
            saveContext();
            j2PasswordFilledByUs = true;
        } else if (!maskedLatch && field != null && password != null
                && !password.isEmpty()) {
            // Snapshot placeholder/masked parsial sesudah verifikasi
            // tidak langsung mereset progres. Nilai kestabilannya:
            // tunggu, isi ulang sekali bila kosong menetap, lalu
            // waiting beralasan. Tanpa latch, kembali ke isi dengan
            // attempt/step dipertahankan.
            j2PasswordEmptyTicks++;
            int emptyDecision = CloneLogic.passwordEmptySnapshotDecision(
                    j2PasswordMaskedVerified, j2PasswordEmptyTicks,
                    j2PasswordRefillCycles);
            if (emptyDecision == CloneLogic.PASS_EMPTY_WAIT) {
                extendFillDeadline();
                waitMs(800);
                return;
            }
            if (emptyDecision == CloneLogic.PASS_EMPTY_WAITING) {
                fillDispatchAcceptedButUnverified = true;
                enterPasswordFillWaiting(snap,
                        "memverifikasi masked sesudah keyboard");
                return;
            }
            if (j2PasswordMaskedVerified) {
                int refillCycles = j2PasswordRefillCycles + 1;
                resetPasswordFillProgress();
                j2PasswordRefillCycles = refillCycles;
                j2PasswordSawEmptyBeforeFill = true;
                fillAttempt = 0; fillStep = 0; fillVerifyPending = false;
                fillVerifyTicks = 0;
                resetFillDiagnostics();
                j2FieldFocusAttempts = 0;
            }
            setStage(S2_FILL_PASS, 30000);
            return;
        }
        if (!CloneLogic.passwordSubmitGate(j2PasswordFilledByUs,
                j2PasswordMaskedVerified, j2PasswordFullDispatchAccepted,
                fieldMatchesNow || maskedLatch, j2PasswordSubmitted)) {
            if (timedOut()) {
                fillDispatchAcceptedButUnverified =
                        j2PasswordFullDispatchAccepted;
                enterPasswordFillWaiting(snap,
                        "menunggu bukti masked penuh sebelum MASUK");
            }
            return;
        }
        Node button = passwordSubmitButton(snap);
        boolean usable = button != null
                && loginSessionAdoptable(snap, button.pkg, job2ExactLoginContext())
                && CloneLogic.submitButtonUsable(button.visible, button.enabled,
                        button.bounds.top, button.bounds.bottom,
                        snap.keyboardVisible, snap.keyboardTop);
        int keyboardDecision = CloneLogic.keyboardCloseDecision(
                snap.keyboardVisible, j2KeyboardBackSent,
                j2KeyboardBacks, usable, timedOut());
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_BACK) {
            j2KeyboardBacks++;
            j2KeyboardBackSent = globalBack(gen);
            waitMs(800);
            extendDeadline(6000);
            return;
        }
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_WAIT) {
            waitMs(800);
            return;
        }
        if (usable) {
            Node target = snap.clickableAncestor(button);
            boolean tapped = tapSubmitNode(target, gen, () -> {
                j2PasswordSubmitted = true;
                saveContext();
            });
            if (tapped) {
                store.addLog("Tombol MASUK VMOSCloud" + j2Current
                        + " kuketuk sekali (tahap terakhir)"
                        + (snap.keyboardVisible
                                ? "; keyboard masih tampil tetapi tombol "
                                        + "jelas di atasnya." : "."));
                status("Aku tunggu hasil masuk VMOSCloud" + j2Current + " ya, anata.");
                verifyStartedAt = System.currentTimeMillis();
                verifyGoneTicks = 0;
                waitMs(1500);
                setStage(S2_VERIFY_LOGIN, 30000);
            } else waitMs(900);
            return;
        }
        if (keyboardDecision == CloneLogic.KEYBOARD_CLOSE_WAITING) {
            enterWaiting(WAIT_RETRY,
                    "Tombol MASUK VMOSCloud" + j2Current
                            + " belum terlihat jelas di atas keyboard, anata. "
                            + "Aku tidak mengetuk membabi buta; turunkan "
                            + "keyboardnya ya, lalu ketuk Lanjut.",
                    "", 0, 0);
        }
    }

    private boolean sessionWindowPackage(Snapshot snap, String pkg) {
        return pkg != null && !pkg.isEmpty()
                && !getPackageName().equals(pkg)
                && !isSystemPackage(pkg)
                && loginSessionAdoptable(snap, pkg, true);
    }

    /**
     * Halaman apa pun sesudah MASUK dalam konteks clone exact.
     * Konten tidak wajib label root: halaman image-only/WebView
     * (promo/Magic Box) dapat hanya bidang gambar besar atau id
     * promo dari jendela sesi. Kontinuitas sesi juga tidak wajib
     * root guest terikat; jendela aktif/fokus adoptable dalam
     * virtualisasi adalah sesi yang sama. Auth/grid/captcha/kode/
     * dialog asing/email lain tetap blocker.
     */
    private boolean loginNextPageEvidence(Snapshot snap,
                                          CloneLogic.Page page) {
        if (accountSessionEvidence(snap)) return true;
        boolean visibleSessionContent = false;
        boolean otherEmail = false;
        String targetEmail = runEmail();
        for (Node n : snap.nodes) {
            if (!n.visible || n.bounds.isEmpty()
                    || snap.isKeyboardNode(n)
                    || !nodeOnScreen(snap, n)
                    || !sessionWindowPackage(snap, n.pkg)) continue;
            boolean sessionNode = n.pkg.equals(snap.rootPackage)
                    || isKnownOrBoundCloneHost(snap, n.pkg)
                    || (!j2VmPackage.isEmpty()
                            && j2VmPackage.equals(n.pkg))
                    || n.pkg.equals(snap.activePackage)
                    || n.pkg.equals(snap.focusedPackage)
                    || snapshotWindowActive(snap, n.windowIndex)
                    || snapshotWindowFocused(snap, n.windowIndex);
            if (!sessionNode) continue;
            boolean largeContent = n.bounds.width() >= snap.screenW / 2
                    && n.bounds.height() >= snap.screenH / 3;
            if (!n.label().trim().isEmpty() || largeContent
                    || promoIdKind(n) >= 0) {
                visibleSessionContent = true;
            }
            if (!n.editable && CloneLogic.validEmail(n.label())
                    && !CloneLogic.emailTextMatches(
                            n.label(), targetEmail)) {
                otherEmail = true;
            }
        }
        boolean sessionContinuity =
                isKnownOrBoundCloneHost(snap, snap.rootPackage)
                        || (!j2VmPackage.isEmpty()
                                && j2VmPackage.equals(snap.rootPackage))
                        || sessionWindowPackage(snap, snap.activePackage)
                        || sessionWindowPackage(snap, snap.focusedPackage);
        if (!sessionContinuity) {
            for (int i = 0; i < snap.windowPackages.size(); i++) {
                if ((snapshotWindowActive(snap, i)
                                || snapshotWindowFocused(snap, i))
                        && sessionWindowPackage(
                                snap, snap.windowPackages.get(i))) {
                    sessionContinuity = true;
                    break;
                }
            }
        }
        boolean rootOwnSystemOrEmpty = !sessionContinuity
                && (snap.rootPackage == null || snap.rootPackage.isEmpty()
                        || getPackageName().equals(snap.rootPackage)
                        || isSystemPackage(snap.rootPackage));
        return CloneLogic.loginNextPageEvidence(
                job2ExactLoginContext(), visibleSessionContent,
                rootOwnSystemOrEmpty,
                page == CloneLogic.Page.LOGIN_EMAIL
                        || page == CloneLogic.Page.LOGIN_PASSWORD,
                page == CloneLogic.Page.CLONE_MAIN,
                sessionContinuity,
                hasCaptcha(snap) || hasVerificationCodePrompt(snap),
                hasForeignDialog(snap), otherEmail);
    }

    private void tickVerifyLogin(Snapshot snap) {
        // VERIFY hanya sah sesudah dispatch MASUK nyata. Halaman kata
        // sandi exact berkolom kosong membuktikan sebaliknya.
        if (routeEmptyPasswordPageToFill(snap)) return;
        if (completeJob2FromHome(snap, "verifikasi sesudah MASUK")) {
            return;
        }
        CloneLogic.Page page = classify(snap);
        boolean stillAuth = page == CloneLogic.Page.LOGIN_EMAIL
                || page == CloneLogic.Page.LOGIN_PASSWORD;
        boolean cloneGrid = page == CloneLogic.Page.CLONE_MAIN;
        // Aturan Joshua: sesudah clone/email/kata sandi exact dan
        // MASUK sekali terbukti, halaman kata sandi yang berubah ke
        // halaman apa pun adalah sukses. VMOS Magic Box/UNKNOWN
        // ber-root host tidak wajib dikenali sebagai guest/home.
        boolean exactContextNextPage = loginNextPageEvidence(snap, page);
        boolean error = hasLoginError(snap);
        if (exactContextNextPage && !error) {
            verifyGoneTicks++;
        } else {
            verifyGoneTicks = 0;
        }
        long elapsed = verifyStartedAt > 0
                ? System.currentTimeMillis() - verifyStartedAt : 0L;
        int decision = CloneLogic.loginVerifyDecision(
                j2PasswordSubmitted, stillAuth, cloneGrid,
                exactContextNextPage, error,
                verifyGoneTicks, elapsed, timedOut());
        if (decision == CloneLogic.LOGIN_VERIFY_SUCCESS) {
            rememberVmPackage(snap);
            j2ReopenVerify = false;
            store.markCloneNumber("Pekerjaan 2", j2Current, true);
            store.setJob2Status(j2Current, "Selesai");
            markProgress();
            logStatus("VMOSCloud" + j2Current + " berhasil masuk, anata.");
            store.addHistory(2, "VMOSCloud" + j2Current + " selesai masuk.");
            nextJob2Number();
            return;
        }
        if (decision == CloneLogic.LOGIN_VERIFY_FAILED) {
            store.setJob2Status(j2Current, "Gagal");
            enterWaiting(WAIT_VERIFY_SKIP,
                    error
                            ? "Masuk VMOSCloud" + j2Current
                                    + " ditolak atau ada verifikasi, anata. "
                                    + "Aku tidak klik ulang. Lanjut berarti "
                                    + "lewati nomor ini."
                            : "VMOSCloud" + j2Current
                                    + " masih di halaman masuk sesudah "
                                    + "kutunggu, anata. Aku tidak klik ulang. "
                                    + "Lanjut berarti lewati nomor ini.",
                    "", 0, 0);
            return;
        }
        if (decision == CloneLogic.LOGIN_VERIFY_ASK) {
            if (page == CloneLogic.Page.CLONE_MAIN) {
                enterWaiting(WAIT_VERIFY,
                        "Clone VMOSCloud" + j2Current
                                + " kembali ke grid sesudah MASUK kuketuk, "
                                + "anata. Itu belum bukti berhasil masuk; "
                                + "Periksa ulang berarti kubuka lagi nomor ini.",
                        "", 0, 0);
            } else {
                enterWaiting(WAIT_VERIFY,
                        "Halaman kata sandi VMOSCloud" + j2Current
                                + " sudah berubah, tetapi sesi clone-nya "
                                + "belum bisa kupastikan, anata. Periksa "
                                + "ulang berarti kubuka lagi nomor ini dari grid.",
                        "", 0, 0);
            }
        }
    }
}
