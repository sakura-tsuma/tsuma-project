package id.tsuma.assistant2;

import android.app.AppOpsManager;
import android.content.ComponentName;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.TreeSet;

/**
 * Satu pintu perintah untuk mesin dan panel Tsuma 2.
 *
 * Kepemilikan state (hasil audit stabilitas):
 * - TsumaService pemilik state mesin yang berjalan; Store cermin persistennya.
 * - PanelService pemilik panel aktual; Store menyimpan keinginan user
 *   (panelRequested/panelHidden/posisi).
 * Kelas ini hanya mengirim perintah idempoten dan melaporkan kegagalan
 * dengan jujur; ia tidak menulis state pekerjaan sebelum perintah terbukti
 * bisa dijalankan.
 */
public final class EngineControl {

    /** Aksesibilitas mati di Pengaturan. */
    public static final int A11Y_OFF = 0;
    /** Menyala di Pengaturan tetapi service belum terikat sistem. */
    public static final int A11Y_ENABLED_NOT_BOUND = 1;
    /** Service benar-benar terikat dan siap bekerja. */
    public static final int A11Y_BOUND = 2;

    /** Satu kunci perintah: start/pause/resume/stop/waiting tidak balapan. */
    private static final Object CONTROL_LOCK = new Object();

    private EngineControl() { }

    private static String safeSource(String source) {
        return source == null || source.trim().isEmpty()
                ? "tidak-diketahui" : source.trim();
    }

    private static void logControl(Store store, String source, String command,
                                   long runId, String result) {
        // Diagnostik aman ke logcat: hanya kode sumber/perintah/hasil,
        // run/epoch/tahap/fase/target. Tidak ada teks bebas, email,
        // kata sandi, atau isi kolom.
        Log.i("TsumaControl", "sumber=" + safeSource(source)
                + " perintah=" + command + " run=" + runId
                + " runAktif=" + store.engineRunId()
                + " tombstone=" + store.stoppedRunId()
                + " epoch=" + store.stopEpoch()
                + " tahap=" + (store.engineStage().isEmpty()
                        ? store.stoppedStage() : store.engineStage())
                + " fase=" + (store.engineActive()
                        ? store.job1IntentPhase() : store.stoppedPhase())
                + " target=" + (store.engineActive()
                        ? store.job1ExpectedNext() : store.stoppedTarget())
                + " hasil=" + result);
        store.addLog("[kontrol] sumber=" + safeSource(source)
                + " perintah=" + command + " run=" + runId
                + " runAktif=" + store.engineRunId()
                + " tombstone=" + store.stoppedRunId()
                + " epoch=" + store.stopEpoch()
                + " tahap=" + (store.engineStage().isEmpty()
                        ? store.stoppedStage() : store.engineStage())
                + " fase=" + (store.engineActive()
                        ? store.job1IntentPhase() : store.stoppedPhase())
                + " target=" + (store.engineActive()
                        ? store.job1ExpectedNext() : store.stoppedTarget())
                + " hasil=" + result + ".");
    }

    private static boolean commandRunValid(Store store, String source,
                                           String command, long runId) {
        long active = store.engineRunId();
        long stopped = store.stoppedRunId();
        boolean valid = runId > 0 && runId == active && runId != stopped
                && store.engineActive();
        if (!valid) {
            logControl(store, source, command, runId,
                    "ditolak-basi/tombstone");
        }
        return valid;
    }

    // ------------------------------------------------------------------ izin

    /** True bila TsumaService tercantum aktif di Pengaturan Aksesibilitas. */
    public static boolean isA11yEnabled(Context ctx) {
        try {
            String enabled = Settings.Secure.getString(
                    ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) return false;
            ComponentName mine = new ComponentName(ctx, TsumaService.class);
            String flat = mine.flattenToString();
            String flatShort = mine.flattenToShortString();
            for (String part : enabled.split(":")) {
                String p = part.trim();
                if (p.equalsIgnoreCase(flat) || p.equalsIgnoreCase(flatShort)) return true;
                ComponentName cn = ComponentName.unflattenFromString(p);
                if (cn != null
                        && cn.getPackageName().equals(ctx.getPackageName())
                        && cn.getClassName().equals(TsumaService.class.getName())) {
                    return true;
                }
            }
        } catch (Exception ignored) {
            // Anggap belum menyala; pemanggil memberi bimbingan ke user.
        }
        return false;
    }

    /** True hanya bila service benar-benar terikat (siap menerima perintah). */
    public static boolean isA11yBound() {
        return TsumaService.instance != null;
    }

    /** Tiga keadaan aksesibilitas yang jujur untuk UI. */
    public static int a11yState(Context ctx) {
        if (isA11yBound()) return A11Y_BOUND;
        return isA11yEnabled(ctx) ? A11Y_ENABLED_NOT_BOUND : A11Y_OFF;
    }

    /**
     * Kompatibilitas call site lama: "terhubung" berarti terikat, bukan
     * sekadar menyala di Pengaturan. UI status memakai a11yState().
     */
    public static boolean isA11yConnected(Context ctx) {
        return isA11yBound();
    }

    public static boolean canOverlay(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            if (!Settings.canDrawOverlays(ctx)) return false;
            // Cek AppOps seperti v1.2: izin bisa dicabut di lapisan ini
            // walau Settings masih melaporkan boleh.
            AppOpsManager ops = (AppOpsManager)
                    ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return true;
            int mode;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                mode = ops.unsafeCheckOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        android.os.Process.myUid(), ctx.getPackageName());
            } else {
                mode = ops.checkOpNoThrow(
                        AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW,
                        android.os.Process.myUid(), ctx.getPackageName());
            }
            return mode == AppOpsManager.MODE_ALLOWED
                    || mode == AppOpsManager.MODE_DEFAULT;
        } catch (Exception e) {
            return false;
        }
    }

    // ----------------------------------------------------------------- panel

    /**
     * Pastikan PanelService hidup bila panel memang diinginkan user atau
     * mesin sedang aktif (notifikasi kendali). Idempoten: service yang
     * sudah jalan hanya direkonsiliasi, tidak diberi start command baru.
     * Tidak pernah memulai FGS hanya untuk menyembunyikan panel.
     */
    public static boolean ensurePanel(Context ctx) {
        Store store = new Store(ctx);
        boolean wanted = store.panelRequested() && !store.panelHidden();
        boolean engine = store.engineActive();
        if (!wanted && !engine) return true;
        if (wanted && !canOverlay(ctx)) {
            store.addLog("Panel diminta tetapi izin tampil di atas aplikasi "
                    + "lain belum ada, anata.");
            return false;
        }
        if (PanelService.instance != null) {
            PanelService.refresh(ctx);
            return true;
        }
        return startPanelService(ctx, PanelService.ACTION_REFRESH);
    }

    /** Tampilkan panel (keinginan user) lalu rekonsiliasi sekali. */
    public static boolean showPanel(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelRequested(true);
        store.setPanelHidden(false);
        if (!canOverlay(ctx)) {
            store.addLog("Panel belum bisa tampil: izin overlay belum ada, anata.");
            return false;
        }
        if (PanelService.instance != null) {
            PanelService.refresh(ctx);
            return true;
        }
        return startPanelService(ctx, PanelService.ACTION_SHOW);
    }

    /** Sembunyikan panel. Tanpa service yang jalan, cukup catat keinginan. */
    public static void hidePanel(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelHidden(true);
        if (PanelService.instance != null) {
            PanelService.refresh(ctx);
        }
    }

    /**
     * MainActivity melaporkan foreground/background secara eksplisit.
     * Ini sumber utama flag aplikasi-sendiri; event aksesibilitas hanya
     * pelengkap yang sudah difilter di TsumaService.
     */
    public static void setOwnAppForeground(Context ctx, boolean foreground) {
        PanelService.setMainActivityResumed(foreground);
        if (!foreground) ensurePanel(ctx);
    }

    private static boolean startPanelService(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, PanelService.class);
            i.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
            return true;
        } catch (Exception e) {
            // Kegagalan start (mis. batasan FGS background Android 12+)
            // dilaporkan jujur, tidak ditelan diam-diam.
            try {
                new Store(ctx).addLog("Panel belum bisa dimulai sistem ("
                        + e.getClass().getSimpleName()
                        + "). Buka Tsuma 2 lalu ketuk Munculkan ya, anata.");
            } catch (Exception ignored) { }
            return false;
        }
    }

    // ------------------------------------------------------------- pekerjaan

    private static boolean a11yReadyOrReport(Context ctx, Store store, int job) {
        int state = a11yState(ctx);
        if (state == A11Y_BOUND) return true;
        String msg = state == A11Y_ENABLED_NOT_BOUND
                ? "Aksesibilitas Tsuma 2 sudah menyala tetapi belum terhubung "
                        + "ke sistem, anata. Tunggu sebentar, atau matikan lalu "
                        + "nyalakan lagi di Pengaturan > Aksesibilitas > Tsuma 2."
                : "Aksesibilitas Tsuma 2 belum menyala, anata. Nyalakan dulu "
                        + "di Pengaturan > Aksesibilitas > Tsuma 2, lalu coba lagi ya.";
        store.setLastStatus(job, msg);
        store.addLog("Pekerjaan " + job + " belum bisa mulai: " + msg);
        return false;
    }

    /**
     * Mulai Pekerjaan 1. Validasi dulu; pengaturan ditulis mesin hanya bila
     * perintah diterima, supaya permintaan ditolak tidak menimpa keadaan
     * pekerjaan yang sedang berjalan.
     */
    public static boolean startJob1(Context ctx, boolean manual, int start, int end,
                                    boolean verifyOnly) {
        Store store = new Store(ctx);
        if (isRunning(ctx)) {
            store.addLog("Permintaan Pekerjaan 1 ditolak: pekerjaan lain "
                    + "sedang berjalan.");
            return false;
        }
        if (!a11yReadyOrReport(ctx, store, 1)) return false;
        TsumaService svc = TsumaService.instance;
        if (svc == null) return false;
        synchronized (CONTROL_LOCK) {
            if (isRunning(ctx)) return false;
            long runId = store.beginExplicitEngineRun(1, start, end, 0,
                    verifyOnly);
            if (runId <= 0) return false;
            boolean ok = svc.startJob1(manual, start, end, verifyOnly);
            if (!ok) store.cancelExplicitEngineRun(runId);
            if (ok && !verifyOnly) store.clearScanRequest();
            logControl(store, verifyOnly ? "periksa-eksplisit"
                    : "mulai-eksplisit", "MulaiPekerjaan1", runId,
                    ok ? "diterima" : "ditolak-mesin");
            if (ok) ensurePanel(ctx);
            return ok;
        }
    }

    /** Mulai Pekerjaan 2 untuk nomor terpilih (urut naik, unik, 1..40). */
    public static boolean startJob2(Context ctx, List<Integer> numbers) {
        Store store = new Store(ctx);
        TreeSet<Integer> clean = new TreeSet<>();
        boolean invalid = numbers == null || numbers.isEmpty();
        if (numbers != null) {
            for (Integer n : numbers) {
                if (n == null || n < 1 || n > CloneLogic.AUTO_MAX
                        || !clean.add(n)) {
                    invalid = true;
                }
            }
        }
        if (invalid || clean.isEmpty()) {
            store.setLastStatus(2, "Nomor Pekerjaan 2 belum benar, anata. "
                    + "Pilih nomor 1–" + CloneLogic.AUTO_MAX
                    + " tanpa pengulangan ya.");
            return false;
        }
        long gateAge = System.currentTimeMillis() - store.job2GateAt();
        if (store.job2Gate() == 0 || store.job2GateAt() <= 0
                || gateAge < 0 || gateAge > 30L * 60L * 1000L) {
            store.setLastStatus(2, "Gerbang Pekerjaan 2 belum terbuka atau "
                    + "sudah kedaluwarsa, anata. Periksa ulang atau ketuk "
                    + "Sudah sesuai dulu ya.");
            return false;
        }
        for (int n : clean) {
            String email = store.emailFor(n);
            if (email == null || !CloneLogic.validEmail(email)) {
                store.setLastStatus(2, "Email VMOSCloud" + n
                        + " belum siap, anata.");
                return false;
            }
        }
        if (!new SecretStore(ctx).hasPassword()) {
            store.setLastStatus(2, "Kata sandi belum tertanam, anata.");
            return false;
        }
        if (isRunning(ctx)) {
            store.addLog("Permintaan Pekerjaan 2 ditolak: pekerjaan lain "
                    + "sedang berjalan.");
            return false;
        }
        if (!a11yReadyOrReport(ctx, store, 2)) return false;
        TsumaService svc = TsumaService.instance;
        if (svc == null) return false;
        List<Integer> sorted = new ArrayList<>(clean);
        Collections.sort(sorted);
        synchronized (CONTROL_LOCK) {
            if (isRunning(ctx)) return false;
            long runId = store.beginExplicitEngineRun(2, sorted.get(0),
                    sorted.get(sorted.size() - 1), sorted.get(0), false);
            if (runId <= 0) return false;
            boolean ok = svc.startJob2(sorted);
            if (!ok) store.cancelExplicitEngineRun(runId);
            if (ok) store.clearScanRequest();
            logControl(store, "mulai-eksplisit", "MulaiPekerjaan2", runId,
                    ok ? "diterima" : "ditolak-mesin");
            if (ok) ensurePanel(ctx);
            return ok;
        }
    }

    /** Periksa saja dari tab Clone: selesai kembali ke tab Clone. */
    public static boolean startScanOnly(Context ctx) {
        return startScanOnly(ctx, "clone");
    }

    /**
     * Periksa saja: buka Clone App, pindai, sinkronkan snapshot bersama,
     * lalu langsung kembali ke halaman asal (job1/job2/clone). Origin
     * disimpan sebelum mesin mulai; bila mesin menolak mulai, permintaan
     * dibersihkan agar tidak ada pengembalian basi.
     */
    public static boolean startScanOnly(Context ctx, String origin) {
        Store store = new Store(ctx);
        // Permintaan yang ditolak tidak boleh menimpa/menghapus origin
        // pemeriksaan aktif yang sedang berjalan.
        if (isRunning(ctx)) {
            store.addLog("Permintaan periksa clone ditolak: pekerjaan lain sedang berjalan.");
            return false;
        }
        if (!a11yReadyOrReport(ctx, store, "job2".equals(origin) ? 2 : 1)) return false;
        String safeOrigin = "job1".equals(origin) || "job2".equals(origin)
                ? origin : "clone";
        long requestId = store.setScanRequest(safeOrigin);
        boolean manual = store.job1Manual();
        boolean ok = startJob1(ctx, manual,
                manual ? store.manualStart() : store.autoStart(),
                manual ? store.manualEnd() : store.autoEnd(), true);
        if (!ok) store.clearScanRequestIf(requestId);
        return ok;
    }

    // --------------------------------------------------------------- kendali

    /**
     * Sentuhan DOWN pada Pause/Lanjut/Berhenti membatalkan tick dan
     * gesture tertunda seketika. Ini bukan perintah state dan tidak
     * pernah di-debounce; click UP berikutnya tetap menentukan arti.
     */
    public static void controlTouchDown(Context ctx, String source,
                                        long runId, String control) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            if (!commandRunValid(store, source,
                    "DOWN-" + safeSource(control), runId)) return;
            TsumaService svc = TsumaService.instance;
            if (svc != null) {
                svc.controlTouchDown(source, runId, control);
            } else {
                logControl(store, source, "DOWN-" + safeSource(control),
                        runId, "mesin-belum-terhubung");
            }
        }
    }

    public static void pause(Context ctx) {
        pause(ctx, "internal", new Store(ctx).engineRunId());
    }

    public static void pause(Context ctx, String source, long runId) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            if (!commandRunValid(store, source, "Pause", runId)) {
                PanelService.refresh(ctx);
                return;
            }
            TsumaService svc = TsumaService.instance;
            if (svc != null) {
                svc.pauseEngine(source, runId);
            } else if (isA11yEnabled(ctx)) {
                store.saveEngine(true, true, store.engineJob(),
                        store.engineStage());
                if (!store.hasWaiting()) store.setEnginePauseReason("user");
                store.addLog("Mesin dijeda; aksesibilitas sedang tidak terhubung.");
                logControl(store, source, "Pause", runId, "dijeda-tanpa-service");
            } else {
                store.addLog("Pause tidak mengabadikan state basi; "
                        + "aksesibilitas mati, anata.");
                logControl(store, source, "Pause", runId,
                        "ditolak-aksesibilitas-mati");
            }
            PanelService.refresh(ctx);
        }
    }

    public static void resume(Context ctx) {
        resume(ctx, "internal", new Store(ctx).engineRunId());
    }

    public static void resume(Context ctx, String source, long runId) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            // Bar/footer/notifikasi berlabel Lanjut saat waiting generik
            // adalah keputusan waiting yang sama dengan kartu/panel, bukan
            // sekadar membuka jeda lalu tetap waiting. Kind skip/manual
            // dikecualikan agar Lanjut generik tidak berarti lewati/saran.
            // Paused: "Lanjut dari jeda" hanya membuka jeda, kartu
            // waiting tetap; bukan menjalankan pilihan waiting
            // (verify-clone berarti Buat ulang!).
            if (!store.enginePaused() && store.hasWaiting()
                    && CloneLogic.resumeRoutesToWaitingChoice(
                            store.waitingKind())) {
                waitingChoice(ctx, "lanjut", source, runId,
                        store.waitingAt());
                return;
            }
            if (!commandRunValid(store, source, "Lanjut", runId)) {
                PanelService.refresh(ctx);
                return;
            }
            TsumaService svc = TsumaService.instance;
            if (svc != null) {
                svc.resumeEngine(source, runId);
            } else {
                // Jangan membuka jeda diam-diam saat aksesibilitas putus.
                store.setLastStatus(store.engineJob(),
                        "Aksesibilitas belum terhubung, anata. Sesudah terhubung, "
                                + "ketuk Lanjut lagi ya; aku tidak lanjut sendiri.");
                store.addLog("Lanjut ditunda: aksesibilitas belum terhubung.");
                logControl(store, source, "Lanjut", runId,
                        "ditunda-aksesibilitas-putus");
            }
            PanelService.refresh(ctx);
        }
    }

    public static boolean stop(Context ctx) {
        return stop(ctx, "internal", new Store(ctx).engineRunId());
    }

    /**
     * Berhenti idempoten dan terikat runId tombol yang menampilkannya.
     * Tombstone ditulis atomik sebelum delegasi; sesudah itu callback,
     * restore, reconnect, panel recreate, dan MainActivity tidak dapat
     * menghidupkan run yang sama. Perintah basi untuk run lama tidak
     * menghentikan run baru.
     */
    public static boolean stop(Context ctx, String source, long runId) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            TsumaService svc = TsumaService.instance;
            long activeRun = store.engineRunId();
            long serviceRun = svc != null ? svc.currentRunId() : 0L;
            long effectiveRun = runId > 0 ? runId : activeRun;
            boolean serviceRunning = svc != null && svc.isRunningState();
            boolean wasActive = store.engineActive() || serviceRunning;

            if (effectiveRun > 0 && effectiveRun == store.stoppedRunId()
                    && !wasActive) {
                logControl(store, source, "Berhenti", effectiveRun,
                        "duplikat-idempoten");
                PanelService.refresh(ctx);
                return true;
            }
            if (effectiveRun <= 0
                    || (wasActive && effectiveRun != activeRun
                        && effectiveRun != serviceRun)) {
                logControl(store, source, "Berhenti", effectiveRun,
                        "ditolak-basi/tombstone");
                PanelService.refresh(ctx);
                return !store.engineActive() && !store.hasWaiting();
            }
            if (!wasActive) {
                // Stop saat idle tetap menombstone run terakhir agar sisa
                // konteks/saved-job tidak bangkit pada reconnect.
                int idleJob = store.engineRunJob();
                String idleMsg = idleJob == 1
                        ? CloneLogic.stoppedCloneMessage(
                                store.job1IntentPhase(),
                                store.job1ExpectedNext(),
                                store.job1VerifyOnly())
                        : "Dihentikan, anata. Tidak ada yang kulanjutkan diam-diam.";
                long epoch = store.writeStopTombstone(effectiveRun, idleJob,
                        store.engineRunStart(), store.engineRunEnd(),
                        store.engineRunTarget(), store.job1IntentPhase(),
                        store.job1VerifyOnly(), safeSource(source),
                        store.engineStage(), idleMsg, null);
                logControl(store, source, "Berhenti", effectiveRun,
                        epoch > 0 ? "idle-ditombstone"
                                : "tombstone-gagal-commit");
                PanelService.refresh(ctx);
                return epoch > 0;
            }

            int job = serviceRunning ? svc.currentJobState() : store.engineJob();
            if (job != 1 && job != 2) job = store.engineRunJob();
            int start = job == 1 ? store.job1RangeStart()
                    : store.engineRunStart();
            int end = job == 1 ? store.job1RangeEnd() : store.engineRunEnd();
            int phase = job == 1 ? store.job1IntentPhase() : 0;
            int target = job == 1 ? store.job1ExpectedNext()
                    : store.engineRunTarget();
            boolean verifyOnly = job == 1 && store.job1VerifyOnly();
            String stage = store.engineStage();
            String scanOrigin = store.scanOrigin();
            String stoppedMessage = job == 1
                    ? CloneLogic.stoppedCloneMessage(phase, target, verifyOnly)
                    : "Dihentikan, anata. Tidak ada yang kulanjutkan diam-diam.";

            store.writeStopTombstone(effectiveRun, job, start, end, target,
                    phase, verifyOnly, safeSource(source), stage,
                    serviceRunning ? null : stoppedMessage,
                    serviceRunning ? null : stoppedMessage);
            if (svc != null) svc.stopEngine(source, effectiveRun);
            boolean verified = !store.engineActive() && !store.hasWaiting()
                    && store.stoppedRunId() == effectiveRun
                    && store.stoppedEpoch() == store.stopEpoch();
            logControl(store, source, "Berhenti", effectiveRun,
                    verified ? "tombstone-terverifikasi"
                            : "tombstone-belum-terverifikasi");
            if (!serviceRunning && scanOrigin != null
                    && !scanOrigin.isEmpty()) {
                openMain(ctx, scanOrigin);
            }
            PanelService.refresh(ctx);
            return verified;
        }
    }

    /**
     * State aktif di Store tetapi service terikat dan idle adalah basi,
     * kecuali tombstone sudah membuktikan run itu dihentikan. Rekonsiliasi
     * menulis tombstone juga agar reconnect berikutnya tidak bangkit.
     */
    public static boolean reconcileStaleEngine(Context ctx) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            TsumaService svc = TsumaService.instance;
            if (!store.engineActive() || svc == null || svc.isRunningState()) {
                return false;
            }
            if (store.hasWaiting()
                    && !store.isRunTombstoned(store.engineRunId())) {
                // Waiting sah bukan state basi: MainActivity dibuka sesudah
                // update tidak boleh menombstone keputusan yang belum
                // diambil user. Ikat ulang (tetap HOLD) atau pertahankan.
                boolean bound = svc.ensureSavedWaitingBound(
                        store.engineRunId());
                logControl(store, "rekonsiliasi-main", "RestoreWaiting",
                        store.engineRunId(), bound
                                ? "waiting-diikat-ulang-ditahan"
                                : "waiting-dipertahankan");
                PanelService.refresh(ctx);
                return false;
            }
            int job = store.engineJob();
            long runId = store.engineRunId();
            String msg = "Pekerjaan tersimpan sudah tidak berjalan, anata. "
                    + "Kubersihkan agar tidak macet.";
            store.writeStopTombstone(runId, job,
                    job == 1 ? store.job1RangeStart() : store.engineRunStart(),
                    job == 1 ? store.job1RangeEnd() : store.engineRunEnd(),
                    job == 1 ? store.job1ExpectedNext()
                            : store.engineRunTarget(),
                    job == 1 ? store.job1IntentPhase() : 0,
                    job == 1 && store.job1VerifyOnly(),
                    "rekonsiliasi-main", store.engineStage(), msg,
                    "Pekerjaan tersimpan dibersihkan karena mesin tidak berjalan.");
            logControl(store, "rekonsiliasi-main", "Berhenti", runId,
                    "state-basi-ditombstone");
            PanelService.refresh(ctx);
            return true;
        }
    }

    /**
     * DOWN pilihan waiting hanya dicatat aman dan membatalkan tick/
     * gesture tertunda bila service terikat exact. DOWN tidak mengikat
     * ulang, tidak membuka waiting, dan tidak auto-resume; click UP
     * berikutnya yang menentukan pilihan.
     */
    public static void waitingChoiceTouchDown(Context ctx, String choice,
                                              String source, long runId,
                                              long waitingRevision) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            TsumaService svc = TsumaService.instance;
            int decision = CloneLogic.waitingChoiceDecision(runId,
                    store.engineRunId(), store.stoppedRunId(),
                    store.engineActive(), store.hasWaiting(),
                    waitingRevision, store.waitingAt(), svc != null);
            String safeChoice = safeSource(choice);
            String result = decision
                    == CloneLogic.WAITING_CHOICE_REJECT_STALE
                    ? "ditolak-revisi-basi/tombstone"
                    : svc == null
                            ? "sentuhan-diterima-mesin-belum-terhubung"
                            : "sentuhan-diterima";
            logControl(store, source,
                    "DOWN-PilihanMenunggu:" + safeChoice, runId, result);
            if (decision
                    == CloneLogic.WAITING_CHOICE_ACCEPT_BIND_START
                    && svc != null) {
                svc.controlTouchDown(source, runId,
                        "PilihanMenunggu:" + safeChoice);
            }
        }
    }

    /** Pilihan menunggu dari panel/aplikasi, terikat runId render-nya. */
    public static boolean waitingChoice(Context ctx, String choice) {
        return waitingChoice(ctx, choice, "internal",
                new Store(ctx).engineRunId());
    }

    public static boolean waitingChoice(Context ctx, String choice,
                                        String source, long runId) {
        return waitingChoice(ctx, choice, source, runId, 0L);
    }

    public static boolean waitingChoice(Context ctx, String choice,
                                        String source, long runId,
                                        long waitingRevision) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            if ("stop".equals(choice)) {
                return stop(ctx, source + "-waiting", runId);
            }
            if ("pause".equals(choice)) {
                pause(ctx, source + "-waiting", runId);
                return true;
            }
            TsumaService svc = TsumaService.instance;
            int choiceDecision = CloneLogic.waitingChoiceDecision(runId,
                    store.engineRunId(), store.stoppedRunId(),
                    store.engineActive(), store.hasWaiting(),
                    waitingRevision, store.waitingAt(), svc != null);
            if (choiceDecision
                    == CloneLogic.WAITING_CHOICE_REJECT_STALE) {
                logControl(store, source, "PilihanMenunggu:" + choice, runId,
                        "ditolak-revisi-basi/tombstone");
                PanelService.refresh(ctx);
                return false;
            }
            if (svc == null) {
                store.addLog("Pilihan menunggu diterima, tetapi mesin "
                        + "belum terhubung: " + choice);
                logControl(store, source, "PilihanMenunggu:" + choice, runId,
                        "mesin-belum-terhubung");
                PanelService.refresh(ctx);
                return false;
            }
            // Keputusan eksplisit user adalah saat yang sah untuk mengikat
            // ulang saved waiting bila update/toggle meninggalkan service
            // idle/divergen. Rebind sendiri tetap HOLD; pilihan inilah
            // yang kemudian membuka waiting dan membaca halaman exact.
            if (!svc.ensureSavedWaitingBound(runId)) {
                logControl(store, source, "PilihanMenunggu:" + choice, runId,
                        "waiting-gagal-diikat-ulang");
                PanelService.refresh(ctx);
                return false;
            }
            boolean accepted = svc.onWaitingChoice(choice, source, runId);
            logControl(store, source, "PilihanMenunggu:" + choice, runId,
                    accepted ? "diterima-tick-dimulai"
                            : "ditolak-jenis-waiting");
            PanelService.refresh(ctx);
            return accepted;
        }
    }

    /** Isian manual panel/aplikasi, terikat runId render-nya. */
    public static boolean waitingManualInput(Context ctx, String text) {
        return waitingManualInput(ctx, text, "internal",
                new Store(ctx).engineRunId());
    }

    public static boolean waitingManualInput(Context ctx, String text,
                                             String source, long runId) {
        return waitingManualInput(ctx, text, source, runId, 0L);
    }

    public static boolean waitingManualInput(Context ctx, String text,
                                             String source, long runId,
                                             long waitingRevision) {
        synchronized (CONTROL_LOCK) {
            Store store = new Store(ctx);
            if (!CloneLogic.waitingChoiceAllowedForRun(runId,
                    store.engineRunId(), store.stoppedRunId(),
                    store.engineActive(), store.hasWaiting())
                    || (waitingRevision > 0
                        && waitingRevision != store.waitingAt())) {
                logControl(store, source, "IsianManual", runId,
                        "ditolak-basi/tombstone");
                PanelService.refresh(ctx);
                return false;
            }
            TsumaService svc = TsumaService.instance;
            if (svc == null) {
                store.addLog("Isian manual diterima, tetapi mesin "
                        + "belum terhubung.");
                logControl(store, source, "IsianManual", runId,
                        "mesin-belum-terhubung");
                PanelService.refresh(ctx);
                return false;
            }
            if (!svc.ensureSavedWaitingBound(runId)) {
                logControl(store, source, "IsianManual", runId,
                        "waiting-gagal-diikat-ulang");
                PanelService.refresh(ctx);
                return false;
            }
            svc.onWaitingManualInput(text, source, runId);
            // Hanya kode hasil; isi manual tidak pernah masuk logcat.
            logControl(store, source, "IsianManual", runId,
                    "diterima-tick-dimulai");
            return true;
        }
    }

    public static boolean isRunning() {
        TsumaService svc = TsumaService.instance;
        return svc != null && svc.isRunningState();
    }

    public static boolean isRunning(Context ctx) {
        TsumaService svc = TsumaService.instance;
        if (svc != null) return svc.isRunningState();
        Store store = new Store(ctx);
        return store.engineActive()
                && !store.isRunTombstoned(store.engineRunId());
    }

    public static boolean isPaused() {
        TsumaService svc = TsumaService.instance;
        return svc != null && svc.isPausedState();
    }

    public static boolean isPaused(Context ctx) {
        TsumaService svc = TsumaService.instance;
        if (svc != null) return svc.isPausedState();
        Store store = new Store(ctx);
        return store.engineActive() && store.enginePaused() && !store.hasWaiting();
    }

    public static boolean isWaiting() {
        TsumaService svc = TsumaService.instance;
        return svc != null && svc.isWaitingState();
    }

    public static boolean isWaiting(Context ctx) {
        TsumaService svc = TsumaService.instance;
        if (svc != null) return svc.isWaitingState();
        Store store = new Store(ctx);
        return store.engineActive() && store.hasWaiting();
    }

    public static int currentJob() {
        TsumaService svc = TsumaService.instance;
        return svc != null ? svc.currentJobState() : 0;
    }

    public static int currentJob(Context ctx) {
        int job = currentJob();
        return job != 0 ? job : new Store(ctx).engineJob();
    }

    // -------------------------------------------------------------- navigasi

    public static boolean openMain(Context ctx, String screen) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            if (screen != null) i.putExtra("screen", screen);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            try {
                new Store(ctx).addLog("Tsuma 2 belum bisa dibuka otomatis ("
                        + e.getClass().getSimpleName() + ").");
            } catch (Exception ignored) { }
            return false;
        }
    }

    public static boolean openA11ySettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            if (!(ctx instanceof Activity)) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(i);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean openOverlaySettings(Context ctx) {
        try {
            Intent i;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName()));
            } else {
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName()));
            }
            if (!(ctx instanceof Activity)) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            ctx.startActivity(i);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
