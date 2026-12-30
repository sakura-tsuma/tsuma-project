package id.tsuma.assistant2;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Mesin Tsuma 2: state machine di main thread, digerakkan tick Handler.
 * Persepsi disalin ke struktur sendiri tiap tick; tidak ada referensi node
 * yang disimpan antar tick. Semua ketukan memakai bounds saat itu juga.
 */
public class TsumaService extends AccessibilityService {

    public static volatile TsumaService instance;

    private static final String CLONE_PACKAGE = "com.pengyou.cloneapp";

    // Tahap Pekerjaan 1
    private static final String S1_OPEN = "job1:open";
    private static final String S1_SCAN = "job1:scan";
    private static final String S1_DECIDE = "job1:decide";
    private static final String S1_ADD = "job1:add";
    private static final String S1_CHOOSE = "job1:choose";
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

    // Jenis menunggu (menentukan arti pilihan "Lanjut")
    private static final String WAIT_MANUAL = "manual";
    private static final String WAIT_SKIP = "skip";
    private static final String WAIT_RETRY = "retry";
    private static final String WAIT_GENERIC = "generic";

    private Store store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean loopScheduled = false;

    private boolean running = false;
    private boolean paused = false;
    private boolean waiting = false;
    private String waitingKind = WAIT_GENERIC;
    private int job = 0;
    private String stage = "";
    private long stageDeadline = 0L;
    private long waitUntil = 0L;
    private int recoveries = 0;
    private String frontPackage = "";

    // Keadaan Pekerjaan 1
    private boolean j1VerifyOnly = false;
    private boolean j1Manual = false;
    private int j1ManualStart = 0;
    private int j1ManualEnd = 0;
    private int j1TargetEnd = 0;
    private int j1ExpectedNext = 0;
    private boolean j1ManualValidated = false;
    private TreeSet<Integer> scanNumbers = new TreeSet<>();
    private boolean scanBasic = false;
    private int scanScrolls = 0;
    private int scanStable = 0;
    private int scanReturn = 0;
    private int chooseScrolls = 0;
    private int confirmBacks = 0;

    // Keadaan Pekerjaan 2
    private List<Integer> j2Queue = new ArrayList<>();
    private int j2Index = 0;
    private int j2Current = 0;
    private int j2FindScrolls = 0;
    private int j2FindReturn = 0;
    private long j2GraceUntil = 0L;
    private int fillAttempt = 0;
    private int fillStep = 0;
    private long verifyStartedAt = 0L;
    private int verifyGoneTicks = 0;

    private final Runnable tickRunnable = new Runnable() {
        @Override public void run() {
            loopScheduled = false;
            tick();
            if (running) scheduleTick();
        }
    };

    // ------------------------------------------------------------- lifecycle

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        store = new Store(this);
        store.setA11yBound(true);
        store.addLog("Aksesibilitas Tsuma 2 terhubung.");
        EngineControl.ensurePanel(this);
        restoreFromStore();
        PanelService.refresh(this);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (store == null) store = new Store(this);
        store.setA11yBound(false);
        store.addLog("Aksesibilitas Tsuma 2 terputus.");
        if (instance == this) instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        if (store == null) store = new Store(this);
        store.setA11yBound(false);
        handler.removeCallbacks(tickRunnable);
        loopScheduled = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
        // Tidak bertindak di sini; tick yang bekerja.
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getPackageName() == null) return;
        frontPackage = event.getPackageName().toString();
        PanelService.setOwnAppForeground(frontPackage.equals(getPackageName()));
    }

    /** Lanjut aman sesudah aksesibilitas terhubung lagi. */
    private void restoreFromStore() {
        if (running) return;
        if (!store.engineActive()) return;
        job = store.engineJob();
        if (job != 1 && job != 2) {
            store.saveEngine(false, false, 0, "");
            return;
        }
        running = true;
        paused = store.enginePaused();
        String waitingMsg = store.waitingMessage();
        waiting = waitingMsg != null && !waitingMsg.trim().isEmpty();
        waitingKind = WAIT_GENERIC;
        recoveries = 0;

        if (job == 1) {
            j1Manual = store.job1Manual();
            j1ManualStart = store.manualStart();
            j1ManualEnd = store.manualEnd();
            String saved = store.engineStage();
            j1VerifyOnly = saved != null && saved.contains("verify-only");
            j1ManualValidated = false;
            j1TargetEnd = j1Manual ? j1ManualEnd : CloneLogic.AUTO_MAX;
            setStage(S1_OPEN, 30000);
            status("Aku lanjutkan Pekerjaan 1 dari pindai ulang ya, anata.");
        } else {
            j2Queue = new ArrayList<>();
            for (Integer n : store.job2Selected()) {
                String s = store.job2Status(n);
                if (!"Selesai".equals(s) && !"Tidak ditemukan".equals(s)
                        && !"Gagal".equals(s)) {
                    j2Queue.add(n);
                }
            }
            if (j2Queue.isEmpty()) {
                finishJob("Pekerjaan 2 selesai, anata. Semua nomor terpilih sudah beres.");
                return;
            }
            j2Index = 0;
            j2Current = j2Queue.get(0);
            setStage(S2_OPEN, 30000);
            status("Aku lanjutkan Pekerjaan 2 dari VMOSCloud" + j2Current + " ya, anata.");
        }
        if (waiting) {
            // Tetap menunggu keputusan user; pilihan panel tetap berfungsi.
            saveEngineState();
        }
        scheduleTick();
    }

    // ------------------------------------------------------------- API publik

    public boolean isRunningState() {
        return running;
    }

    public boolean isPausedState() {
        return running && (paused || waiting);
    }

    public int currentJobState() {
        return running ? job : 0;
    }

    public synchronized boolean startJob1(boolean manual, int start, int end,
                                          boolean verifyOnly) {
        if (running) return false;
        if (store == null) store = new Store(this);
        job = 1;
        running = true;
        paused = false;
        waiting = false;
        recoveries = 0;
        j1Manual = manual;
        j1ManualStart = start;
        j1ManualEnd = end;
        j1VerifyOnly = verifyOnly;
        j1ManualValidated = false;
        j1TargetEnd = manual ? end : CloneLogic.AUTO_MAX;
        store.clearWaiting();
        store.setJob1Manual(manual);
        store.setManual(start, end);
        status(verifyOnly
                ? "Aku periksa clone yang ada dulu ya, anata."
                : "Pekerjaan 1 mulai, anata. Aku buka Clone App dulu.");
        store.addLog(verifyOnly ? "Periksa clone dimulai."
                : "Pekerjaan 1 dimulai (" + (manual
                        ? "manual " + start + "–" + end : "otomatis") + ").");
        setStage(S1_OPEN, 30000);
        launchCloneApp();
        scheduleTick();
        PanelService.refresh(this);
        return true;
    }

    public synchronized boolean startJob2(List<Integer> numbers) {
        if (running || numbers == null || numbers.isEmpty()) return false;
        if (store == null) store = new Store(this);
        job = 2;
        running = true;
        paused = false;
        waiting = false;
        recoveries = 0;
        j2Queue = new ArrayList<>(numbers);
        java.util.Collections.sort(j2Queue);
        j2Index = 0;
        j2Current = j2Queue.get(0);
        store.clearWaiting();
        store.setJob2Selected(j2Queue);
        for (Integer n : j2Queue) store.setJob2Status(n, "Menunggu giliran");
        status("Pekerjaan 2 mulai, anata. Pertama VMOSCloud" + j2Current + ".");
        store.addLog("Pekerjaan 2 dimulai: " + j2Queue.size() + " nomor.");
        beginJob2Number();
        scheduleTick();
        PanelService.refresh(this);
        return true;
    }

    public synchronized void pauseEngine() {
        if (!running || paused) return;
        paused = true;
        saveEngineState();
        status("Dijeda dulu ya, anata. Aku tunggu di sini.");
        store.addLog("Mesin dijeda.");
        PanelService.refresh(this);
    }

    public synchronized void resumeEngine() {
        if (!running) return;
        if (waiting && !paused) {
            onWaitingChoice("lanjut");
            return;
        }
        paused = false;
        stageDeadline = System.currentTimeMillis() + 30000L;
        saveEngineState();
        status("Lanjut lagi ya, anata.");
        store.addLog("Mesin dilanjutkan.");
        scheduleTick();
        PanelService.refresh(this);
    }

    public synchronized void stopEngine() {
        if (!running) {
            if (store == null) store = new Store(this);
            store.saveEngine(false, false, 0, "");
            store.clearWaiting();
            PanelService.refresh(this);
            return;
        }
        int stoppedJob = job;
        running = false;
        paused = false;
        waiting = false;
        handler.removeCallbacks(tickRunnable);
        loopScheduled = false;
        store.clearWaiting();
        store.saveEngine(false, false, 0, "");
        if (stoppedJob == 2 && j2Current > 0
                && "Dikerjakan".equals(store.job2Status(j2Current))) {
            store.setJob2Status(j2Current, "Menunggu giliran");
        }
        String msg = "Dihentikan, anata. Tidak ada yang kulanjutkan diam-diam.";
        if (stoppedJob > 0) {
            store.setLastStatus(stoppedJob, msg);
            store.addHistory(stoppedJob, "Dihentikan oleh anata.");
        }
        store.addLog("Mesin dihentikan oleh anata.");
        job = 0;
        PanelService.showDone(this, msg);
        PanelService.refresh(this);
    }

    /** Pilihan dari panel saat menunggu: saran/isianku/periksa/lanjut/pause/stop. */
    public synchronized void onWaitingChoice(String choice) {
        if (choice == null) return;
        if ("stop".equals(choice)) {
            stopEngine();
            return;
        }
        if ("pause".equals(choice)) {
            pauseEngine();
            return;
        }
        if (!running) return;
        paused = false;

        if (job == 1 && WAIT_MANUAL.equals(waitingKind)) {
            if ("saran".equals(choice)) {
                int[] range = parseRange(store.waitingSuggestion());
                if (range != null) {
                    j1ManualStart = range[0];
                    j1ManualEnd = range[1];
                    j1TargetEnd = range[1];
                    store.setManual(range[0], range[1]);
                    j1ManualValidated = true;
                    clearWaitingState();
                    status("Baik, aku ikuti saranku: buat VMOSCloud" + range[0]
                            + " sampai VMOSCloud" + range[1] + ", anata.");
                    store.addLog("Anata mengikuti saran rentang " + range[0] + "–" + range[1] + ".");
                    decideJob1();
                    return;
                }
            } else if ("isianku".equals(choice)) {
                int highest = CloneLogic.highest(scanNumbers);
                if (j1ManualStart > highest && j1ManualEnd <= CloneLogic.AUTO_MAX
                        && j1ManualStart <= j1ManualEnd) {
                    j1TargetEnd = j1ManualEnd;
                    j1ManualValidated = true;
                    clearWaitingState();
                    status("Baik, aku pakai isianmu ya, anata: VMOSCloud" + j1ManualStart
                            + " sampai VMOSCloud" + j1ManualEnd + ".");
                    store.addLog("Anata memaksa rentang manual " + j1ManualStart
                            + "–" + j1ManualEnd + ".");
                    decideJob1();
                    return;
                }
                store.addLog("Isian manual belum masuk akal terhadap hasil pindai; tetap menunggu.");
                status("Isianmu belum bisa kupakai, anata: mulai harus di atas VMOSCloud"
                        + highest + " dan akhir paling tinggi " + CloneLogic.AUTO_MAX + ".");
                PanelService.refresh(this);
                return;
            } else if ("periksa".equals(choice) || "lanjut".equals(choice)) {
                clearWaitingState();
                j1ManualValidated = false;
                status("Aku periksa ulang clone-nya ya, anata.");
                beginScan();
                setStage(S1_OPEN, 30000);
                launchCloneApp();
                scheduleTick();
                return;
            }
        }

        if ("periksa".equals(choice)) {
            clearWaitingState();
            recoveries = 0;
            if (job == 1) {
                beginScan();
                setStage(S1_OPEN, 30000);
            } else if (job == 2) {
                beginJob2Number();
            }
            launchCloneApp();
            status("Aku periksa ulang dari awal tahap ini ya, anata.");
            scheduleTick();
            PanelService.refresh(this);
            return;
        }

        // "lanjut" umum
        String kind = waitingKind;
        clearWaitingState();
        recoveries = 0;
        if (job == 2 && WAIT_SKIP.equals(kind)) {
            store.addLog("VMOSCloud" + j2Current + " dilewati atas pilihan anata.");
            nextJob2Number();
        } else {
            stageDeadline = System.currentTimeMillis() + 30000L;
            saveEngineState();
            status("Lanjut lagi ya, anata.");
            if (stage.endsWith(":open")) launchCloneApp();
            scheduleTick();
        }
        PanelService.refresh(this);
    }

    private void clearWaitingState() {
        waiting = false;
        waitingKind = WAIT_GENERIC;
        store.clearWaiting();
        saveEngineState();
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

    private long tickMs() {
        switch (speed()) {
            case 0: return 350L;
            case 2: return 1800L;
            default: return 700L;
        }
    }

    private double factor() {
        switch (speed()) {
            case 0: return 0.5;
            case 2: return 2.5;
            default: return 1.0;
        }
    }

    private long scaled(long ms) {
        return Math.max(120L, (long) (ms * factor()));
    }

    private void scheduleTick() {
        if (!loopScheduled && running) {
            loopScheduled = true;
            handler.postDelayed(tickRunnable, tickMs());
        }
    }

    private void waitMs(long ms) {
        waitUntil = System.currentTimeMillis() + scaled(ms);
    }

    // --------------------------------------------------------- status/simpan

    private void status(String msg) {
        if (job == 1 || job == 2) store.setLastStatus(job, msg);
        PanelService.refresh(this);
    }

    private void logStatus(String msg) {
        store.addLog(msg);
        status(msg);
    }

    private void saveEngineState() {
        String savedStage = stage;
        if (job == 1 && j1VerifyOnly) savedStage = stage + ":verify-only";
        store.saveEngine(running, paused || waiting, running ? job : 0,
                running ? savedStage : "");
    }

    private void setStage(String newStage, long timeoutMs) {
        stage = newStage;
        stageDeadline = System.currentTimeMillis() + Math.max(scaled(timeoutMs), timeoutMs / 2);
        saveEngineState();
    }

    private void extendDeadline(long extraMs) {
        stageDeadline = Math.max(stageDeadline,
                System.currentTimeMillis() + scaled(extraMs));
    }

    private void enterWaiting(String kind, String message, String suggestion) {
        waiting = true;
        waitingKind = kind;
        store.setWaiting(message, suggestion == null ? "" : suggestion);
        saveEngineState();
        status(message);
        store.addLog("Menunggu keputusan anata: " + message);
        PanelService.refresh(this);
    }

    private void finishJob(String message) {
        int finishedJob = job;
        running = false;
        paused = false;
        waiting = false;
        handler.removeCallbacks(tickRunnable);
        loopScheduled = false;
        store.clearWaiting();
        store.saveEngine(false, false, 0, "");
        if (finishedJob > 0) {
            store.setLastStatus(finishedJob, message);
            store.addHistory(finishedJob, message);
        }
        store.addLog(message);
        job = 0;
        PanelService.showDone(this, message);
        PanelService.refresh(this);
    }

    // ------------------------------------------------------------------ tick

    private void tick() {
        if (!running || paused || waiting) return;
        if (System.currentTimeMillis() < waitUntil) return;
        Snapshot snap = snapshot();
        if (handleKnownDialogs(snap)) return;

        if (job == 1) {
            tickJob1(snap);
        } else if (job == 2) {
            tickJob2(snap);
        }
    }

    private boolean timedOut() {
        return System.currentTimeMillis() > stageDeadline;
    }

    /** Deadline lewat: dialog asing -> menunggu; selain itu pemulihan terbatas. */
    private void onStageTimeout(Snapshot snap, String what) {
        if (hasForeignDialog(snap)) {
            enterWaiting(WAIT_GENERIC,
                    "Ada dialog yang tidak kukenali saat " + what + ", anata. "
                            + "Lihat layarnya ya; kalau sudah aman, ketuk Lanjut.",
                    "");
            return;
        }
        recover(what);
    }

    private void recover(String what) {
        recoveries++;
        if (recoveries > 5) {
            if (job == 2) {
                store.setJob2Status(j2Current, "Gagal");
                enterWaiting(WAIT_SKIP,
                        "VMOSCloud" + j2Current + " gagal sesudah 5 kali pemulihan saat "
                                + what + ", anata. Lanjut ke nomor berikut atau Berhenti?",
                        "");
            } else {
                finishJob("Pekerjaan 1 berhenti jujur, anata: gagal saat " + what
                        + " sesudah 5 kali pemulihan. Periksa Clone App lalu coba lagi ya.");
            }
            return;
        }
        long[] backoff = {2000L, 4000L, 8000L, 16000L, 30000L};
        long wait = scaled(backoff[Math.min(recoveries - 1, backoff.length - 1)]);
        logStatus("Pemulihan ke-" + recoveries + " saat " + what
                + ", anata. Aku coba lagi sebentar lagi.");
        waitUntil = System.currentTimeMillis() + wait;
        if (recoveries % 2 == 1) {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } else {
            launchCloneApp();
        }
        if (job == 1) {
            beginScan();
            setStage(S1_OPEN, 30000);
        } else if (job == 2) {
            beginJob2Number();
        }
        saveEngineState();
    }

    private boolean hasForeignDialog(Snapshot snap) {
        boolean hasButton = snap.findExact("Batal") != null
                || snap.findExact("Izinkan") != null
                || snap.findExact("Setuju") != null
                || snap.findExact("Tolak") != null;
        boolean expected = isCloneGrid(snap) || isLoginPage(snap) || isPasswordPage(snap);
        return hasButton && !expected;
    }

    // --------------------------------------------------------- dialog dikenal

    /** Lapisan dialog dikenal di tahap mana pun. True bila sudah bertindak. */
    private boolean handleKnownDialogs(Snapshot snap) {
        // Izin notifikasi aplikasi target: "Nanti saja".
        if (snap.containsText("Izin Notifikasi")) {
            Node later = snap.findExact("Nanti saja");
            if (later != null) {
                tapNode(later);
                store.addLog("Dialog izin notifikasi: kuketuk Nanti saja.");
                waitMs(900);
                extendDeadline(6000);
                return true;
            }
        }
        // Kebijakan layanan & privasi: "Setuju".
        if (snap.containsText("Kebijakan Layanan") && snap.containsText("Kebijakan Privasi")) {
            Node agree = snap.findExact("Setuju");
            if (agree != null) {
                tapNode(agree);
                store.addLog("Dialog kebijakan: kuketuk Setuju.");
                waitMs(900);
                extendDeadline(6000);
                return true;
            }
        }
        // Dialog izin sistem Android khusus notifikasi aplikasi target: tolak.
        if (snap.rootPackage != null
                && snap.rootPackage.contains("permissioncontroller")
                && (snap.containsText("notifikasi") || snap.containsText("notification"))) {
            Node deny = snap.findExact("Jangan izinkan");
            if (deny == null) deny = snap.findExact("Deny");
            if (deny == null) deny = snap.findExact("Tidak");
            if (deny != null) {
                tapNode(deny);
                store.addLog("Dialog izin notifikasi sistem: kuketuk penolakan.");
                waitMs(900);
                extendDeadline(6000);
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------- persepsi

    static final class Node {
        String text = "";
        String desc = "";
        String hint = "";
        String resId = "";
        String pkg = "";
        Rect bounds = new Rect();
        boolean clickable;
        boolean editable;
        boolean password;
        int parent = -1;
        AccessibilityNodeInfo live; // hanya hidup dalam satu tick

        String label() {
            return !text.isEmpty() ? text : desc;
        }
    }

    static final class Snapshot {
        final List<Node> nodes = new ArrayList<>();
        String rootPackage = "";
        int screenW = 1080;
        int screenH = 1920;

        boolean isKeyboardNode(Node n) {
            return n.pkg != null && (n.pkg.contains("inputmethod")
                    || n.pkg.contains("keyboard"));
        }

        Node findExact(String... candidates) {
            for (String c : candidates) {
                for (Node n : nodes) {
                    if (isKeyboardNode(n)) continue;
                    if (n.text.equalsIgnoreCase(c) || n.desc.equalsIgnoreCase(c)) return n;
                }
            }
            return null;
        }

        Node findContains(String... candidates) {
            for (String c : candidates) {
                String needle = c.toLowerCase(Locale.ROOT);
                for (Node n : nodes) {
                    if (isKeyboardNode(n)) continue;
                    if (n.text.toLowerCase(Locale.ROOT).contains(needle)
                            || n.desc.toLowerCase(Locale.ROOT).contains(needle)) return n;
                }
            }
            return null;
        }

        boolean containsText(String needle) {
            return findContains(needle) != null;
        }

        Node clickableAncestor(Node n) {
            Node cur = n;
            int guard = 0;
            while (cur != null && guard++ < 12) {
                if (cur.clickable && !cur.bounds.isEmpty()) return cur;
                cur = cur.parent >= 0 && cur.parent < nodes.size()
                        ? nodes.get(cur.parent) : null;
            }
            return n;
        }
    }

    private Snapshot snapshot() {
        Snapshot snap = new Snapshot();
        snap.screenW = getResources().getDisplayMetrics().widthPixels;
        snap.screenH = getResources().getDisplayMetrics().heightPixels;
        AccessibilityNodeInfo root = null;
        try {
            root = getRootInActiveWindow();
        } catch (Exception ignored) { }
        if (root == null) return snap;
        if (root.getPackageName() != null) snap.rootPackage = root.getPackageName().toString();
        collect(root, snap, -1, 0);
        return snap;
    }

    private void collect(AccessibilityNodeInfo info, Snapshot snap, int parent, int depth) {
        if (info == null || snap.nodes.size() >= 1200 || depth > 40) return;
        Node n = new Node();
        n.parent = parent;
        n.live = info;
        n.text = info.getText() != null ? info.getText().toString().trim() : "";
        n.desc = info.getContentDescription() != null
                ? info.getContentDescription().toString().trim() : "";
        if (android.os.Build.VERSION.SDK_INT >= 26 && info.getHintText() != null) {
            n.hint = info.getHintText().toString().trim();
        }
        n.resId = info.getViewIdResourceName() != null ? info.getViewIdResourceName() : "";
        n.pkg = info.getPackageName() != null ? info.getPackageName().toString() : "";
        info.getBoundsInScreen(n.bounds);
        n.clickable = info.isClickable();
        n.editable = info.isEditable();
        n.password = info.isPassword();
        int myIndex = snap.nodes.size();
        snap.nodes.add(n);
        int children = info.getChildCount();
        for (int i = 0; i < children; i++) {
            if (snap.nodes.size() >= 1200) break;
            AccessibilityNodeInfo child = null;
            try {
                child = info.getChild(i);
            } catch (Exception ignored) { }
            if (child != null) collect(child, snap, myIndex, depth + 1);
        }
    }

    // ----------------------------------------------------------------- aksi

    private void tapPoint(int x, int y) {
        PanelService.moveAwayFrom(x, y);
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 90))
                .build();
        dispatchGesture(gesture, null, null);
    }

    private void longPressPoint(int x, int y) {
        PanelService.moveAwayFrom(x, y);
        Path path = new Path();
        path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 600))
                .build();
        dispatchGesture(gesture, null, null);
    }

    private void tapNode(Node node) {
        if (node == null) return;
        Rect b = node.bounds;
        if (b.isEmpty()) return;
        tapPoint(b.centerX(), b.centerY());
    }

    /** Ketuk teks kandidat: node persis/mengandung, lewat ancestor clickable. */
    private boolean tapText(Snapshot snap, String... candidates) {
        Node n = snap.findExact(candidates);
        if (n == null) n = snap.findContains(candidates);
        if (n == null) return false;
        tapNode(snap.clickableAncestor(n));
        return true;
    }

    private void swipe(Snapshot snap, boolean up) {
        int x = snap.screenW / 2;
        int y1 = up ? (int) (snap.screenH * 0.78f) : (int) (snap.screenH * 0.30f);
        int y2 = up ? (int) (snap.screenH * 0.30f) : (int) (snap.screenH * 0.78f);
        PanelService.moveAwayFrom(x, (y1 + y2) / 2);
        Path path = new Path();
        path.moveTo(x, y1);
        path.lineTo(x, y2);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350))
                .build();
        dispatchGesture(gesture, null, null);
    }

    private void launchCloneApp() {
        try {
            Intent launch = getPackageManager().getLaunchIntentForPackage(CLONE_PACKAGE);
            if (launch == null) {
                launch = new Intent(Intent.ACTION_MAIN);
                launch.setComponent(new ComponentName(CLONE_PACKAGE,
                        CLONE_PACKAGE + ".SplashActivity"));
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(launch);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_MAIN);
                fallback.setComponent(new ComponentName(CLONE_PACKAGE,
                        CLONE_PACKAGE + ".MainActivity"));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(fallback);
            } catch (Exception ignored) {
                store.addLog("Clone App tidak bisa dibuka otomatis.");
            }
        }
        waitMs(1200);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------- kenali halaman

    private boolean isCloneGrid(Snapshot snap) {
        if (snap.findExact("Clone App") != null) return true;
        for (Node n : snap.nodes) {
            if (CloneLogic.isBasicLabel(n.label())
                    || CloneLogic.parseCloneNumber(n.label()) != null) return true;
        }
        return snap.findContains("Tambah clone") != null;
    }

    private Node emailField(Snapshot snap) {
        for (Node n : snap.nodes) {
            if (!n.editable || snap.isKeyboardNode(n)) continue;
            if (n.resId.endsWith("et_email")
                    || n.hint.contains("Masukkan alamat email Anda")
                    || n.text.contains("Masukkan alamat email Anda")) return n;
        }
        return null;
    }

    private Node passwordField(Snapshot snap) {
        for (Node n : snap.nodes) {
            if (!n.editable || snap.isKeyboardNode(n)) continue;
            if (n.password
                    || n.hint.contains("Masukkan kata sandi Anda")
                    || n.text.contains("Masukkan kata sandi Anda")) return n;
        }
        return null;
    }

    private boolean isLoginPage(Snapshot snap) {
        return emailField(snap) != null
                && snap.findExact("MASUK / DAFTAR") != null;
    }

    private boolean isPasswordPage(Snapshot snap) {
        return (snap.containsText("Selamat datang kembali")
                || passwordField(snap) != null)
                && snap.findExact("MASUK") != null;
    }

    // ============================================================ PEKERJAAN 1

    private void beginScan() {
        scanNumbers = new TreeSet<>();
        scanBasic = false;
        scanScrolls = 0;
        scanStable = 0;
        scanReturn = 0;
    }

    private void tickJob1(Snapshot snap) {
        switch (stage) {
            case S1_OPEN:
                if (isCloneGrid(snap)) {
                    recoveries = 0;
                    beginScan();
                    status("Aku pindai clone yang ada ya, anata.");
                    setStage(S1_SCAN, 60000);
                } else if (timedOut()) {
                    onStageTimeout(snap, "membuka Clone App");
                }
                break;
            case S1_SCAN:
                tickScan(snap);
                break;
            case S1_DECIDE:
                decideJob1();
                break;
            case S1_ADD:
                tickAdd(snap);
                break;
            case S1_CHOOSE:
                tickChooseApp(snap);
                break;
            case S1_CONFIRM:
                tickConfirmClone(snap);
                break;
            case S1_VERIFY:
                if (isCloneGrid(snap)) {
                    beginScan();
                    status("Aku buktikan clone barunya di grid ya, anata.");
                    setStage(S1_SCAN, 60000);
                } else if (confirmBacks < 3) {
                    confirmBacks++;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    waitMs(1000);
                    extendDeadline(8000);
                } else if (timedOut()) {
                    onStageTimeout(snap, "kembali ke grid Clone App");
                }
                break;
            default:
                setStage(S1_OPEN, 30000);
                launchCloneApp();
                break;
        }
    }

    /** Pindai grid: gulir sampai himpunan nomor stabil (maks 6 gulir), kembali atas. */
    private void tickScan(Snapshot snap) {
        if (scanReturn > 0) {
            swipe(snap, false);
            scanReturn--;
            waitMs(700);
            if (scanReturn == 0) setStage(S1_DECIDE, 10000);
            return;
        }
        int before = scanNumbers.size();
        boolean basicBefore = scanBasic;
        for (Node n : snap.nodes) {
            String label = n.label();
            if (CloneLogic.isBasicLabel(label)) scanBasic = true;
            Integer num = CloneLogic.parseCloneNumber(label);
            if (num != null) scanNumbers.add(num);
        }
        boolean grew = scanNumbers.size() != before || scanBasic != basicBefore;
        if (!grew && scanScrolls > 0) {
            scanStable++;
        } else {
            scanStable = 0;
        }
        if (scanStable >= 2 || scanScrolls >= 6) {
            scanReturn = scanScrolls;
            if (scanReturn == 0) {
                setStage(S1_DECIDE, 10000);
            } else {
                waitMs(400);
            }
            return;
        }
        swipe(snap, true);
        scanScrolls++;
        waitMs(900);
        extendDeadline(15000);
    }

    private void decideJob1() {
        recoveries = 0;
        store.saveCloneScan(scanBasic, scanNumbers, System.currentTimeMillis());
        int highest = CloneLogic.highest(scanNumbers);
        store.addLog("Pindai selesai: " + CloneLogic.rangeText(scanNumbers)
                + (scanBasic ? " + basic" : "") + ".");

        if (j1VerifyOnly) {
            finishJob("Periksa selesai, anata. Clone yang ada: "
                    + CloneLogic.rangeText(scanNumbers)
                    + (scanBasic ? ", plus basic." : "."));
            return;
        }

        if (j1Manual && !j1ManualValidated) {
            CloneLogic.ManualCheck check = CloneLogic.validateManual(
                    scanNumbers, j1ManualStart, j1ManualEnd);
            if (!check.ok) {
                String suggestion = check.suggestedStart + "-" + check.suggestedEnd;
                enterWaiting(WAIT_MANUAL,
                        check.message + " Saranku: buat VMOSCloud" + check.suggestedStart
                                + " sampai VMOSCloud" + check.suggestedEnd
                                + " (jumlahnya sama), anata.",
                        suggestion);
                return;
            }
            j1ManualValidated = true;
            j1TargetEnd = j1ManualEnd;
        }

        if (!j1Manual) {
            j1TargetEnd = CloneLogic.AUTO_MAX;
            int recorded = store.cloneHighest();
            if (recorded != highest) {
                store.addLog("Catatan lama tertinggi VMOSCloud" + recorded
                        + ", pindai sekarang VMOSCloud" + highest
                        + ". Aku sinkronkan dan lanjut dari keadaan sebenarnya.");
            }
        }

        if (highest >= j1TargetEnd) {
            finishJob(j1Manual
                    ? "Selesai, anata. VMOSCloud sampai " + highest + " sudah ada."
                    : "Selesai, anata. Sudah sampai VMOSCloud" + CloneLogic.AUTO_MAX + ".");
            return;
        }

        j1ExpectedNext = highest + 1;
        if (j1ExpectedNext != 0 && j1ExpectedNext <= j1TargetEnd
                && j1Manual && j1ExpectedNext < j1ManualStart) {
            // Nomor di bawah awal manual belum ada; buat berurutan sampai target.
            store.addLog("Aku buat berurutan mulai VMOSCloud" + j1ExpectedNext + ".");
        }
        status("Aku buat VMOSCloud" + j1ExpectedNext + " ya, anata.");
        chooseScrolls = 0;
        setStage(S1_ADD, 30000);
    }

    private void tickAdd(Snapshot snap) {
        Node add = snap.findContains("Tambah clone");
        if (add == null) add = snap.findExact("+");
        if (add != null) {
            tapNode(snap.clickableAncestor(add));
            waitMs(1200);
            setStage(S1_CHOOSE, 30000);
            return;
        }
        // Heuristik geometri: elemen clickable persegi di kanan bawah area grid.
        Node best = null;
        int bestScore = -1;
        for (Node n : snap.nodes) {
            if (!n.clickable || n.bounds.isEmpty() || snap.isKeyboardNode(n)) continue;
            int w = n.bounds.width();
            int h = n.bounds.height();
            if (w < dp(36) || w > dp(130) || h < dp(36) || h > dp(130)) continue;
            if (Math.abs(w - h) > dp(28)) continue;
            if (n.bounds.centerX() < snap.screenW * 0.58f) continue;
            if (n.bounds.centerY() < snap.screenH * 0.55f) continue;
            int score = n.bounds.centerX() + n.bounds.centerY();
            if (score > bestScore) {
                bestScore = score;
                best = n;
            }
        }
        if (best != null) {
            tapNode(best);
            store.addLog("Tombol tambah kuketuk dari posisinya di kanan bawah grid.");
            waitMs(1200);
            setStage(S1_CHOOSE, 30000);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari tombol tambah clone");
    }

    private void tickChooseApp(Snapshot snap) {
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n)) continue;
            if (CloneLogic.isBasicLabel(n.label())) {
                tapNode(snap.clickableAncestor(n));
                status("Aku pilih VMOSCloud basic untuk diklon ya, anata.");
                waitMs(1400);
                confirmBacks = 0;
                setStage(S1_CONFIRM, 12000);
                return;
            }
        }
        if (chooseScrolls < 4) {
            chooseScrolls++;
            swipe(snap, true);
            waitMs(900);
            extendDeadline(12000);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari VMOSCloud basic di daftar aplikasi");
    }

    private void tickConfirmClone(Snapshot snap) {
        boolean nameSeen = snap.containsText("VMOSCloud" + j1ExpectedNext);
        Node button = snap.findExact("Klon", "Clone", "Buat", "OK", "Selesai");
        if (button != null && (nameSeen || timedOut())) {
            tapNode(snap.clickableAncestor(button));
            store.addLog("Konfirmasi clone VMOSCloud" + j1ExpectedNext + " kuketuk.");
            waitMs(1800);
            confirmBacks = 0;
            setStage(S1_VERIFY, 45000);
            return;
        }
        if (button != null && !nameSeen) {
            // Nama bawaan belum terbaca; tunggu sebentar, jangan edit apa pun.
            waitMs(700);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "menunggu halaman konfirmasi clone");
    }

    // ============================================================ PEKERJAAN 2

    private void beginJob2Number() {
        j2FindScrolls = 0;
        j2FindReturn = 2;
        fillAttempt = 0;
        fillStep = 0;
        verifyGoneTicks = 0;
        if (j2Current > 0) store.setJob2Status(j2Current, "Dikerjakan");
        setStage(S2_OPEN, 30000);
    }

    private void nextJob2Number() {
        j2Index++;
        recoveries = 0;
        if (j2Index >= j2Queue.size()) {
            int done = 0;
            for (Integer n : j2Queue) {
                if ("Selesai".equals(store.job2Status(n))) done++;
            }
            finishJob("Pekerjaan 2 selesai, anata. " + done + " dari "
                    + j2Queue.size() + " nomor berhasil masuk.");
            return;
        }
        j2Current = j2Queue.get(j2Index);
        status("Lanjut VMOSCloud" + j2Current + " ya, anata.");
        beginJob2Number();
        launchCloneApp();
        scheduleTick();
        PanelService.refresh(this);
    }

    private void tickJob2(Snapshot snap) {
        switch (stage) {
            case S2_OPEN:
                if (isCloneGrid(snap)) {
                    recoveries = 0;
                    status("Aku cari VMOSCloud" + j2Current + " di grid ya, anata.");
                    setStage(S2_FIND, 45000);
                } else if (timedOut()) {
                    onStageTimeout(snap, "membuka Clone App");
                }
                break;
            case S2_FIND:
                tickFindClone(snap);
                break;
            case S2_WAIT_LOGIN:
                if (isLoginPage(snap)) {
                    fillAttempt = 0;
                    fillStep = 0;
                    status("Halaman login VMOSCloud" + j2Current
                            + " tampil. Aku isi emailnya ya, anata.");
                    setStage(S2_FILL_EMAIL, 30000);
                } else if (isPasswordPage(snap)) {
                    fillAttempt = 0;
                    fillStep = 0;
                    setStage(S2_FILL_PASS, 30000);
                } else if (System.currentTimeMillis() < j2GraceUntil) {
                    // Dialog opsional mungkin belum muncul; tunggu masa tenggang.
                } else if (timedOut()) {
                    onStageTimeout(snap, "menunggu halaman login VMOSCloud" + j2Current);
                }
                break;
            case S2_FILL_EMAIL:
                tickFillEmail(snap);
                break;
            case S2_PASTE_EMAIL:
                tickPaste(snap, true);
                break;
            case S2_CLOSE_KB_EMAIL:
                tickCloseKbEmail(snap);
                break;
            case S2_WAIT_PASS:
                if (isPasswordPage(snap)) {
                    fillAttempt = 0;
                    fillStep = 0;
                    status("Aku isi kata sandinya ya, anata.");
                    setStage(S2_FILL_PASS, 30000);
                } else if (hasLoginError(snap)) {
                    enterWaiting(WAIT_SKIP,
                            "Ada pesan error di VMOSCloud" + j2Current
                                    + ", anata. Aku tidak klik ulang. Periksa layarnya ya; "
                                    + "Lanjut berarti lewati nomor ini.",
                            "");
                } else if (timedOut()) {
                    onStageTimeout(snap, "menunggu halaman kata sandi VMOSCloud" + j2Current);
                }
                break;
            case S2_FILL_PASS:
                tickFillPassword(snap);
                break;
            case S2_PASTE_PASS:
                tickPaste(snap, false);
                break;
            case S2_CLOSE_KB_PASS:
                tickCloseKbPass(snap);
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

    private void tickFindClone(Snapshot snap) {
        String wanted = "VMOSCloud" + j2Current;
        Node label = null;
        for (Node n : snap.nodes) {
            if (snap.isKeyboardNode(n)) continue;
            Integer num = CloneLogic.parseCloneNumber(n.label());
            if (num != null && num == j2Current) {
                label = n;
                break;
            }
        }
        if (label != null && !label.bounds.isEmpty()) {
            // Ikon berada di atas label: ketuk titik 40dp di atas tepi atas label.
            int x = label.bounds.centerX();
            int y = Math.max(dp(8), label.bounds.top - dp(40));
            tapPoint(x, y);
            store.addLog("Ikon " + wanted + " kuketuk.");
            status("Aku buka " + wanted + " ya, anata.");
            j2GraceUntil = System.currentTimeMillis() + scaled(4000);
            waitMs(1600);
            setStage(S2_WAIT_LOGIN, 30000);
            return;
        }
        if (j2FindReturn > 0) {
            j2FindReturn--;
            swipe(snap, false);
            waitMs(700);
            extendDeadline(10000);
            return;
        }
        if (j2FindScrolls < 6) {
            j2FindScrolls++;
            swipe(snap, true);
            waitMs(900);
            extendDeadline(12000);
            return;
        }
        store.setJob2Status(j2Current, "Tidak ditemukan");
        logStatus(wanted + " tidak ditemukan di grid, anata. Aku lewati ya.");
        nextJob2Number();
    }

    private boolean hasLoginError(Snapshot snap) {
        String[] words = {"salah", "gagal", "tidak valid", "captcha",
                "kode verifikasi", "verifikasi keamanan"};
        for (String w : words) {
            if (snap.containsText(w)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ isi kolom

    /**
     * Isi kolom bertahap: 1) ACTION_SET_TEXT, 2) tempel clipboard,
     * 3) setText per karakter. Return true bila teks terverifikasi persis.
     * Untuk kata sandi verifikasi dari panjang titik/teks.
     */
    private boolean fillField(Snapshot snap, Node field, String value,
                              boolean isEmail) {
        if (field == null) return false;
        if (fieldMatches(field, value, isEmail)) return true;

        if (fillAttempt == 0) {
            fillAttempt = 1;
            setNodeText(field, value);
            waitMs(800);
            return false;
        }
        if (fillAttempt == 1) {
            // Verifikasi gagal sekali: coba tempel.
            fillAttempt = 2;
            try {
                ClipboardManager cm = (ClipboardManager)
                        getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("tsuma", value));
                }
            } catch (Exception ignored) { }
            if (field.live != null) {
                field.live.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            }
            longPressPoint(field.bounds.centerX(), field.bounds.centerY());
            waitMs(1000);
            setStage(isEmail ? S2_PASTE_EMAIL : S2_PASTE_PASS, 20000);
            return false;
        }
        if (fillAttempt == 2) {
            // Tempel gagal: setText bertahap per karakter sebagai jalan terakhir.
            fillAttempt = 3;
            fillStep = 0;
            setNodeText(field, "");
            waitMs(400);
            return false;
        }
        if (fillAttempt == 3) {
            fillStep++;
            int len = Math.min(fillStep, value.length());
            setNodeText(field, value.substring(0, len));
            if (len >= value.length()) {
                fillAttempt = 4;
                waitMs(800);
            } else {
                waitMs(160);
            }
            extendDeadline(10000);
            return false;
        }
        return fieldMatches(field, value, isEmail);
    }

    private boolean fieldMatches(Node field, String value, boolean isEmail) {
        String text = field.text == null ? "" : field.text;
        if (text.equals(value)) return true;
        if (!isEmail) {
            // Kata sandi tampil sebagai titik: cocokkan panjangnya.
            String stripped = text.replace("•", "").replace("●", "")
                    .replace("*", "").trim();
            boolean dotsOnly = stripped.isEmpty() && !text.trim().isEmpty();
            return dotsOnly && text.trim().length() == value.length();
        }
        return false;
    }

    private void setNodeText(Node field, String value) {
        if (field == null || field.live == null) return;
        try {
            field.live.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            Bundle args = new Bundle();
            args.putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
            field.live.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } catch (Exception ignored) { }
    }

    private void tickPaste(Snapshot snap, boolean isEmail) {
        Node paste = snap.findExact("Tempel", "Paste");
        if (paste != null) {
            tapNode(snap.clickableAncestor(paste));
            waitMs(900);
            setStage(isEmail ? S2_FILL_EMAIL : S2_FILL_PASS, 30000);
            return;
        }
        if (timedOut()) {
            // Menu tempel tidak muncul: kembali ke pengisian, lanjut percobaan berikut.
            setStage(isEmail ? S2_FILL_EMAIL : S2_FILL_PASS, 30000);
        }
    }

    private void tickFillEmail(Snapshot snap) {
        String email = store.emailFor(j2Current);
        if (email == null || !CloneLogic.validEmail(email)) {
            enterWaiting(WAIT_RETRY,
                    "Email untuk VMOSCloud" + j2Current
                            + " kosong atau belum benar, anata. Aku tidak pakai email lain. "
                            + "Isi dulu di Tsuma 2, lalu ketuk Lanjut ya.",
                    "");
            return;
        }
        Node field = emailField(snap);
        if (field == null) {
            if (timedOut()) onStageTimeout(snap, "mencari kolom email");
            return;
        }
        if (fillField(snap, field, email, true)) {
            store.addLog("Email VMOSCloud" + j2Current + " terisi persis: "
                    + CloneLogic.maskEmail(email) + ".");
            fillAttempt = 0;
            fillStep = 0;
            performGlobalAction(GLOBAL_ACTION_BACK);
            waitMs(900);
            setStage(S2_CLOSE_KB_EMAIL, 20000);
            return;
        }
        if (fillAttempt >= 4) {
            enterWaiting(WAIT_RETRY,
                    "Email VMOSCloud" + j2Current + " belum bisa kuisi persis, anata. "
                            + "Periksa layarnya ya, lalu ketuk Lanjut untuk kucoba lagi.",
                    "");
            fillAttempt = 0;
        }
    }

    private void tickCloseKbEmail(Snapshot snap) {
        String email = store.emailFor(j2Current);
        Node field = emailField(snap);
        Node button = snap.findExact("MASUK / DAFTAR");
        if (field != null && email != null && !fieldMatches(field, email, true)) {
            fillAttempt = 0;
            setStage(S2_FILL_EMAIL, 30000);
            return;
        }
        if (button != null) {
            tapNode(snap.clickableAncestor(button));
            store.addLog("Tombol MASUK / DAFTAR VMOSCloud" + j2Current + " kuketuk.");
            waitMs(1600);
            setStage(S2_WAIT_PASS, 30000);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari tombol MASUK / DAFTAR");
    }

    private void tickFillPassword(Snapshot snap) {
        String password = new SecretStore(this).password();
        if (password == null || password.isEmpty()) {
            enterWaiting(WAIT_RETRY,
                    "Kata sandi belum tersimpan, anata. Simpan dulu di Tsuma 2, "
                            + "lalu ketuk Lanjut ya.",
                    "");
            return;
        }
        Node field = passwordField(snap);
        if (field == null) {
            if (timedOut()) onStageTimeout(snap, "mencari kolom kata sandi");
            return;
        }
        if (fillField(snap, field, password, false)) {
            store.addLog("Kata sandi VMOSCloud" + j2Current + " terisi (panjang cocok).");
            fillAttempt = 0;
            fillStep = 0;
            performGlobalAction(GLOBAL_ACTION_BACK);
            waitMs(900);
            setStage(S2_CLOSE_KB_PASS, 20000);
            return;
        }
        if (fillAttempt >= 4) {
            enterWaiting(WAIT_RETRY,
                    "Kata sandi VMOSCloud" + j2Current + " belum bisa kuisi, anata. "
                            + "Periksa layarnya ya, lalu ketuk Lanjut untuk kucoba lagi.",
                    "");
            fillAttempt = 0;
        }
    }

    private void tickCloseKbPass(Snapshot snap) {
        Node button = snap.findExact("MASUK");
        if (button != null) {
            tapNode(snap.clickableAncestor(button));
            store.addLog("Tombol MASUK VMOSCloud" + j2Current + " kuketuk (tahap terakhir).");
            status("Aku tunggu hasil masuk VMOSCloud" + j2Current + " ya, anata.");
            verifyStartedAt = System.currentTimeMillis();
            verifyGoneTicks = 0;
            waitMs(1500);
            setStage(S2_VERIFY_LOGIN, 8000);
            return;
        }
        if (timedOut()) onStageTimeout(snap, "mencari tombol MASUK");
    }

    private void tickVerifyLogin(Snapshot snap) {
        boolean stillAuth = isLoginPage(snap) || isPasswordPage(snap);
        if (stillAuth && hasLoginError(snap)) {
            store.setJob2Status(j2Current, "Gagal");
            enterWaiting(WAIT_SKIP,
                    "Masuk VMOSCloud" + j2Current + " ditolak atau ada verifikasi, anata. "
                            + "Aku tidak klik ulang. Lanjut berarti lewati nomor ini.",
                    "");
            return;
        }
        if (!stillAuth) {
            verifyGoneTicks++;
            long elapsed = System.currentTimeMillis() - verifyStartedAt;
            if (verifyGoneTicks >= 2 && elapsed >= scaled(1500)) {
                store.setJob2Status(j2Current, "Selesai");
                recoveries = 0;
                logStatus("VMOSCloud" + j2Current + " berhasil masuk, anata.");
                store.addHistory(2, "VMOSCloud" + j2Current + " selesai masuk.");
                nextJob2Number();
            }
            return;
        }
        verifyGoneTicks = 0;
        if (timedOut()) {
            store.setJob2Status(j2Current, "Gagal");
            enterWaiting(WAIT_SKIP,
                    "VMOSCloud" + j2Current + " masih di halaman masuk sesudah kutunggu, "
                            + "anata. Aku tidak klik ulang. Lanjut berarti lewati nomor ini.",
                    "");
        }
    }
}
