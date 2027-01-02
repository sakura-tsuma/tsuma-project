package id.tsuma.assistant2;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Pemilik panel aktual + notifikasi kendali.
 *
 * Satu jalur rekonsiliasi: keinginan user (Store) + izin overlay +
 * aplikasi-sendiri-di-depan diputuskan di sini, lalu Overlay dipasang
 * hanya pada transisi tampil dan dilepas hanya pada transisi sembunyi.
 * Tidak ada jalur yang memasang panel sebelum cek boleh-tampil.
 * Service berhenti sendiri bila panel tidak diinginkan dan mesin mati.
 */
public class PanelService extends Service implements Overlay.Callbacks {

    public static final String ACTION_SHOW = "id.tsuma.assistant2.PANEL_SHOW";
    public static final String ACTION_HIDE = "id.tsuma.assistant2.PANEL_HIDE";
    public static final String ACTION_REFRESH = "id.tsuma.assistant2.PANEL_REFRESH";
    public static final String ACTION_DONE = "id.tsuma.assistant2.PANEL_DONE";
    public static final String ACTION_STOP = "id.tsuma.assistant2.PANEL_STOP";
    public static final String ACTION_PAUSE = "id.tsuma.assistant2.PANEL_PAUSE";
    public static final String ACTION_RESUME = "id.tsuma.assistant2.PANEL_RESUME";
    public static final String EXTRA_DONE_STATUS = "done_status";
    public static final String EXTRA_RUN_ID = "run_id";
    public static final String EXTRA_STOP_EPOCH = "stop_epoch";

    private static final String CHANNEL_ID = "tsuma_panel";
    private static final int NOTIFICATION_ID = 2002;
    // ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34).

    public static volatile PanelService instance;
    /** Dilaporkan MainActivity (utama) dan event a11y terfilter (pelengkap). */
    private static volatile boolean ownAppForeground = false;
    private static volatile boolean mainActivityResumed = false;
    private static volatile String pendingDoneStatus = null;
    private static volatile String pendingDoneReturn = null;

    private Store store;
    private Overlay overlay;
    private boolean foregroundStarted = false;
    private long lastControlAt = 0L;
    private int lastControlRequest = CloneLogic.CONTROL_NONE;
    private long lastControlRunId = 0L;
    private String lastNotificationSignature = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            try {
                reconcile();
            } catch (Exception ignored) { }
            if (instance == PanelService.this) {
                handler.postDelayed(this, 30000L);
            }
        }
    };

    // ------------------------------------------------------------ statis API

    public static boolean isOwnAppForeground() {
        return ownAppForeground;
    }

    /**
     * Jendela aktif/fokus eksternal adalah bukti foreground nyata dan
     * membersihkan flag MainActivity basi yang dapat menahan mesin
     * serta menyembunyikan Pause/Berhenti di halaman Clone App.
     */
    public static void setExternalForegroundProven() {
        if (!ownAppForeground && !mainActivityResumed) return;
        mainActivityResumed = false;
        ownAppForeground = false;
        PanelService svc = instance;
        if (svc != null) svc.reconcile();
    }

    /** Dipanggil hanya MainActivity onResume/onPause: otoritatif. */
    public static void setMainActivityResumed(boolean resumed) {
        mainActivityResumed = resumed;
        ownAppForeground = resumed;
        PanelService svc = instance;
        // Selalu rekonsiliasi, termasuk flag yang sama: overlay dapat
        // terpasang sesudah flag true (service dibuat belakangan atau
        // transisi DONE/waiting), dan di aplikasi sendiri panel tidak
        // boleh menutupi/menelan sentuhan kontrol MainActivity.
        if (svc != null) svc.reconcile();
    }

    /**
     * Event window aplikasi lain hanya pelengkap. Bila MainActivity
     * sedang resumed, event terlambat dari Clone App/aplikasi lain tidak
     * boleh memasang bar panel (jangkar y180dp) di atas kontrol utama.
     */
    public static void setOwnAppForegroundFromAccessibility(
            boolean foreground) {
        ownAppForeground = foreground
                || CloneLogic.ownAppForegroundAfterAccessibilityEvent(
                        mainActivityResumed);
        PanelService svc = instance;
        if (svc != null) svc.reconcile();
    }

    /** Rekonsiliasi bila service jalan; mulai hanya bila memang dibutuhkan. */
    public static void refresh(Context ctx) {
        PanelService svc = instance;
        if (svc != null) {
            svc.reconcile();
            return;
        }
        Store store = new Store(ctx);
        boolean wanted = store.panelRequested() && !store.panelHidden()
                && EngineControl.canOverlay(ctx);
        if (wanted || store.engineActive()) {
            start(ctx, ACTION_REFRESH, null);
        }
    }

    public static void show(Context ctx) {
        EngineControl.showPanel(ctx);
    }

    public static void hide(Context ctx) {
        EngineControl.hidePanel(ctx);
    }

    /** Status selesai diteruskan utuh, termasuk bila service belum jalan. */
    public static void showDone(Context ctx, String status) {
        showDone(ctx, status, null);
    }

    public static void showDone(Context ctx, String status, String returnScreen) {
        pendingDoneStatus = status;
        pendingDoneReturn = returnScreen;
        PanelService svc = instance;
        if (svc != null) {
            svc.applyPendingDone();
            svc.reconcile();
            return;
        }
        // Konfirmasi Berhenti/selesai tetap ditampilkan walau panel
        // biasa disembunyikan; tanpa ini panel hilang tanpa bukti.
        if (EngineControl.canOverlay(ctx)) {
            start(ctx, ACTION_DONE, status);
        }
    }

    public static boolean moveAwayFrom(int x, int y) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.moveAwayFrom(x, y);
    }

    public static boolean moveAwayFromRect(int left, int top, int right, int bottom) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.moveAwayFromRect(left, top, right, bottom);
    }

    public static boolean isTouchingPanel() {
        PanelService svc = instance;
        return svc != null && svc.overlay != null && svc.overlay.isTouchingPanel();
    }

    public static android.graphics.Rect overlayBounds() {
        PanelService svc = instance;
        return svc != null && svc.overlay != null ? svc.overlay.bounds() : null;
    }

    /**
     * Panel ringkas khusus scan grid. True berarti geometri baru
     * berubah dan gesture berikutnya wajib ditunda sesaat.
     */
    public static boolean setScanCompact(boolean compact) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.setScanCompact(compact);
    }

    /** Panel dilepas total sepanjang gesture scan + settle. */
    public static boolean setScanGesturePassthrough(
            boolean passthrough) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.setScanGesturePassthrough(passthrough);
    }

    public static long beginScanGesturePassthrough(long holdMs) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                ? svc.overlay.beginScanGesturePassthrough(holdMs) : 0L;
    }

    public static boolean extendScanGesturePassthrough(
            long token, long holdMs) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.extendScanGesturePassthrough(
                        token, holdMs);
    }

    public static boolean forceRestoreScanGesturePassthrough(
            long token) {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.forceRestoreScanGesturePassthrough(token);
    }

    public static boolean isScanGesturePanelDetached() {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.isScanGesturePanelDetached();
    }

    public static boolean isScanGesturePassthroughActive() {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.isScanGesturePassthroughActive();
    }

    /** True hanya bila lease ringkas terbukti terpasang aktif. */
    public static boolean isScanCompactLeaseActive() {
        PanelService svc = instance;
        return svc != null && svc.overlay != null
                && svc.overlay.isScanCompactLeaseActive();
    }

    private static void start(Context ctx, String action, String doneStatus) {
        try {
            Intent i = new Intent(ctx, PanelService.class);
            i.setAction(action);
            if (doneStatus != null) i.putExtra(EXTRA_DONE_STATUS, doneStatus);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Exception e) {
            try {
                new Store(ctx).addLog("Panel belum bisa dimulai sistem ("
                        + e.getClass().getSimpleName() + "), anata.");
            } catch (Exception ignored) { }
        }
    }

    // --------------------------------------------------------------- service

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        store = new Store(this);
        overlay = new Overlay(this, store, this);
        createChannel();
        if (!startForegroundWithNotification()) {
            // Tanpa foreground, FGS tidak boleh hidup diam-diam.
            stopSelf();
            return;
        }
        handler.removeCallbacks(heartbeat);
        handler.postDelayed(heartbeat, 30000L);
        reconcile();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (store == null) store = new Store(this);
            if (overlay == null) overlay = new Overlay(this, store, this);
            if (!foregroundStarted && !startForegroundWithNotification()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            String action = intent != null ? intent.getAction() : null;
            if (ACTION_STOP.equals(action) || ACTION_PAUSE.equals(action)
                    || ACTION_RESUME.equals(action)) {
                long runId = intent.getLongExtra(EXTRA_RUN_ID, 0L);
                long epoch = intent.getLongExtra(EXTRA_STOP_EPOCH, -1L);
                if (runId <= 0 || epoch != store.stopEpoch()) {
                    store.addLog("[kontrol] sumber=notifikasi perintah="
                            + action + " run=" + runId + " epoch=" + epoch
                            + " hasil=ditolak-basi/tombstone.");
                } else if (ACTION_STOP.equals(action)) {
                    EngineControl.stop(this, "notifikasi", runId);
                } else if (ACTION_PAUSE.equals(action)) {
                    EngineControl.pause(this, "notifikasi", runId);
                } else {
                    EngineControl.resume(this, "notifikasi", runId);
                }
            } else if (ACTION_HIDE.equals(action)) {
                store.setPanelHidden(true);
            } else if (ACTION_SHOW.equals(action)) {
                store.setPanelRequested(true);
                store.setPanelHidden(false);
            } else if (ACTION_DONE.equals(action)) {
                String status = intent.getStringExtra(EXTRA_DONE_STATUS);
                if (status != null) pendingDoneStatus = status;
            }
            // Intent null (restart sistem) = rekonsiliasi dari keinginan
            // tersimpan, tanpa membalik panelHidden/panelRequested.
            applyPendingDone();
            reconcile();
        } catch (Exception e) {
            logFailure("menangani perintah panel", e);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(heartbeat);
        if (overlay != null) overlay.destroy();
        overlay = null;
        foregroundStarted = false;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ----------------------------------------------------------- rekonsiliasi

    private boolean waitingShowing() {
        String waiting = store.waitingMessage();
        return store.engineActive() && waiting != null && !waiting.trim().isEmpty();
    }

    /**
     * Panel boleh tampil bila diinginkan, tidak disembunyikan, dan izin ada;
     * pengecualian: bar kendali Pekerjaan 1 aktif di luar Tsuma selalu
     * tampil agar Pause/Berhenti dapat ditekan seketika.
     * Di aplikasi sendiri panel selalu mengumpet: MainActivity sudah
     * menyediakan kartu menunggu/Pause/Berhenti, dan panel keputusan
     * tengah-bawah terbukti dapat menutupi kontrol utama. Begitu user
     * meninggalkan aplikasi sendiri, panel keputusan tampil lagi.
     */
    private boolean shouldShowOverlay() {
        boolean decision = waitingShowing()
                || (overlay != null && overlay.isDoneShowing());
        return CloneLogic.activeControlBarVisible(ownAppForeground,
                store.panelRequested(), store.panelHidden(),
                EngineControl.canOverlay(this), store.engineActive(),
                store.engineJob(), decision);
    }

    private void applyPendingDone() {
        if (pendingDoneStatus == null || overlay == null) return;
        String status = pendingDoneStatus;
        String target = pendingDoneReturn;
        pendingDoneStatus = null;
        pendingDoneReturn = null;
        if (EngineControl.canOverlay(this)) {
            overlay.setDone(status, target);
        }
    }

    /**
     * Satu-satunya jalur tampil/sembunyi. Idempoten: keadaan sama berarti
     * tidak membongkar-pasang jendela.
     */
    private synchronized void reconcile() {
        try {
            if (store == null) store = new Store(this);
            if (overlay == null) overlay = new Overlay(this, store, this);

            if (overlay != null) overlay.setOwnAppForeground(ownAppForeground);
            boolean show = shouldShowOverlay();
            if (show) {
                overlay.refresh(false);
            } else if (overlay.isAttached()) {
                overlay.hide();
            }
            updateNotification();

            boolean decision = waitingShowing()
                    || (overlay != null && overlay.isDoneShowing())
                    || pendingDoneStatus != null;
            boolean needed = store.engineActive()
                    || (store.panelRequested() && EngineControl.canOverlay(this)
                            && (!store.panelHidden() || decision));
            if (!needed) {
                handler.removeCallbacks(heartbeat);
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                } catch (Exception ignored) { }
                foregroundStarted = false;
                stopSelf();
            }
        } catch (Exception e) {
            logFailure("merekonsiliasi panel", e);
        }
    }

    private void logFailure(String what, Exception e) {
        try {
            if (store == null) store = new Store(this);
            store.addLog("Panel gagal " + what + " ("
                    + e.getClass().getSimpleName() + "), anata.");
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------- notifikasi

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Panel Tsuma", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Panel melayang dan status pekerjaan Tsuma");
        nm.createNotificationChannel(channel);
    }

    private boolean startForegroundWithNotification() {
        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, 0);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            foregroundStarted = true;
            lastNotificationSignature = notificationSignature();
            return true;
        } catch (Exception e) {
            foregroundStarted = false;
            logFailure("menjadi layanan latar depan", e);
            return false;
        }
    }

    private String notificationSignature() {
        return store.engineActive() + "|" + store.enginePaused() + "|"
                + store.engineJob() + "|" + store.engineRunId() + "|"
                + store.stoppedRunId() + "|" + store.stopEpoch() + "|"
                + latestStatus() + "|" + store.waitingMessage() + "|"
                + store.panelHidden();
    }

    private void updateNotification() {
        if (!foregroundStarted) return;
        String signature = notificationSignature();
        if (signature.equals(lastNotificationSignature)) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFICATION_ID, buildNotification());
                lastNotificationSignature = signature;
            } catch (Exception e) {
                logFailure("memperbarui notifikasi", e);
            }
        }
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
        if (s1 != null && !s1.trim().isEmpty()) return s1;
        return "Aku di sini menemanimu, anata.";
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent i = new Intent(this, PanelService.class);
        i.setAction(action);
        i.putExtra(EXTRA_RUN_ID, store.engineRunId());
        i.putExtra(EXTRA_STOP_EPOCH, store.stopEpoch());
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent contentIntent = PendingIntent.getActivity(this, 1, open, flags);

        // minSdk 26: channel selalu tersedia.
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Tsuma 妻")
                .setContentText(latestStatus())
                .setStyle(new Notification.BigTextStyle().bigText(latestStatus()))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (store.engineActive()) {
            if (store.enginePaused()) {
                builder.addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                                this, android.R.drawable.ic_media_play),
                        "Lanjut",
                        serviceIntent(ACTION_RESUME, 3)).build());
            } else {
                builder.addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                                this, android.R.drawable.ic_media_pause),
                        "Pause",
                        serviceIntent(ACTION_PAUSE, 2)).build());
            }
            builder.addAction(new Notification.Action.Builder(
                        android.graphics.drawable.Icon.createWithResource(
                                this, android.R.drawable.ic_menu_close_clear_cancel),
                        "Berhenti",
                    serviceIntent(ACTION_STOP, 4)).build());
        }
        return builder.build();
    }

    // ------------------------------------------------------- Overlay.Callbacks

    @Override
    public void onOpenJob(int job) {
        EngineControl.openMain(this, job == 2 ? "job2" : "job1");
    }

    @Override
    public void onOpenMain() {
        EngineControl.openMain(this, "jobs");
    }

    @Override
    public void onWelcome() {
        EngineControl.openMain(this, "welcome");
    }

    @Override
    public void onHide() {
        EngineControl.hidePanel(this);
    }

    private boolean controlAccepted(int request, long runId, String source) {
        long now = System.currentTimeMillis();
        boolean accepted = CloneLogic.controlDebounceAccept(lastControlAt,
                lastControlRequest, lastControlRunId, request, runId, now);
        if (!accepted) {
            store.addLog("[kontrol] sumber=" + source + " perintah="
                    + request + " run=" + runId
                    + " hasil=ditolak-debounce; Berhenti tidak pernah "
                    + "ter-debounce.");
            return false;
        }
        lastControlAt = now;
        lastControlRequest = request;
        lastControlRunId = runId;
        return true;
    }

    @Override
    public void onPause(long runId, String source) {
        if (controlAccepted(CloneLogic.CONTROL_PAUSE, runId, source)) {
            EngineControl.pause(this, source, runId);
        }
    }

    @Override
    public void onResume(long runId, String source) {
        if (controlAccepted(CloneLogic.CONTROL_RESUME, runId, source)) {
            EngineControl.resume(this, source, runId);
        }
    }

    @Override
    public void onStop(long runId, String source) {
        // Berhenti selalu diteruskan, bahkan <700ms sesudah Pause/Lanjut.
        controlAccepted(CloneLogic.CONTROL_STOP, runId, source);
        EngineControl.stop(this, source, runId);
    }

    @Override
    public void onControlDown(long runId, String source, String control) {
        // DOWN tidak masuk debounce dan tidak mengubah label/state;
        // ia hanya membatalkan tick/gesture yang masih tertunda.
        EngineControl.controlTouchDown(this, source, runId, control);
    }

    @Override
    public void onWaitingChoiceDown(String choice, long runId, String source,
                                    long waitingRevision) {
        EngineControl.waitingChoiceTouchDown(this, choice, source, runId,
                waitingRevision);
    }

    @Override
    public void onWaitingChoice(String choice, long runId, String source,
                                long waitingRevision) {
        EngineControl.waitingChoice(this, choice, source, runId,
                waitingRevision);
    }

    @Override
    public void onWaitingManualInput(String text, long runId, String source,
                                     long waitingRevision) {
        EngineControl.waitingManualInput(this, text, source, runId,
                waitingRevision);
    }

    @Override
    public void onDoneOk(String returnScreen) {
        EngineControl.openMain(this, returnScreen);
    }
}
