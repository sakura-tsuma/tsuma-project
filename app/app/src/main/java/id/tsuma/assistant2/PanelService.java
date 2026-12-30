package id.tsuma.assistant2;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/**
 * Layanan latar depan pemilik panel melayang + notifikasi pendamping.
 * Panel tampil bila diminta, tidak disembunyikan, izin overlay ada,
 * dan aplikasi Tsuma 2 sendiri tidak sedang di depan.
 */
public class PanelService extends Service implements Overlay.Callbacks {

    public static final String ACTION_SHOW = "id.tsuma.assistant2.PANEL_SHOW";
    public static final String ACTION_HIDE = "id.tsuma.assistant2.PANEL_HIDE";
    public static final String ACTION_REFRESH = "id.tsuma.assistant2.PANEL_REFRESH";
    public static final String ACTION_STOP = "id.tsuma.assistant2.PANEL_STOP";
    public static final String ACTION_PAUSE = "id.tsuma.assistant2.PANEL_PAUSE";
    public static final String ACTION_RESUME = "id.tsuma.assistant2.PANEL_RESUME";

    private static final String CHANNEL_ID = "tsuma_panel";
    private static final int NOTIFICATION_ID = 2002;
    // ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34), literal agar
    // tetap terkompilasi dengan compileSdk lebih lama.
    private static final int FGS_TYPE_SPECIAL_USE = 0x40000000;

    public static volatile PanelService instance;

    private Store store;
    private Overlay overlay;
    private boolean ownAppForeground = false;
    private String lastNotificationSignature = "";

    // ------------------------------------------------------------ statis API

    public static void refresh(Context ctx) {
        PanelService svc = instance;
        if (svc != null) {
            svc.refreshInternal(false);
            return;
        }
        Store store = new Store(ctx);
        if (store.panelRequested() && EngineControl.canOverlay(ctx)) {
            start(ctx, ACTION_REFRESH);
        }
    }

    public static void show(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelRequested(true);
        store.setPanelHidden(false);
        if (instance != null) {
            instance.refreshInternal(true);
        } else if (EngineControl.canOverlay(ctx)) {
            start(ctx, ACTION_SHOW);
        }
    }

    public static void hide(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelHidden(true);
        if (instance != null) instance.refreshInternal(true);
    }

    /** Panel selesai (auto-hide 8 detik di Overlay). */
    public static void showDone(Context ctx, String status) {
        PanelService svc = instance;
        if (svc != null) {
            svc.applyVisibility();
            if (svc.overlay != null && svc.shouldShowOverlay()) {
                svc.overlay.setDone(status);
            }
            svc.updateNotification(true);
        } else {
            Store store = new Store(ctx);
            if (store.panelRequested() && EngineControl.canOverlay(ctx)) {
                start(ctx, ACTION_SHOW);
            }
        }
    }

    public static void moveAwayFrom(int x, int y) {
        PanelService svc = instance;
        if (svc != null && svc.overlay != null) {
            svc.overlay.moveAwayFrom(x, y);
        }
    }

    public static void setOwnAppForeground(boolean foreground) {
        PanelService svc = instance;
        if (svc != null && svc.ownAppForeground != foreground) {
            svc.ownAppForeground = foreground;
            svc.refreshInternal(true);
        }
    }

    private static void start(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, PanelService.class);
            i.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Exception ignored) { }
    }

    // --------------------------------------------------------------- service

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        store = new Store(this);
        overlay = new Overlay(this, store, this);
        createChannel();
        startForegroundWithNotification();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (store == null) store = new Store(this);
        if (overlay == null) overlay = new Overlay(this, store, this);
        startForegroundWithNotification();

        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            EngineControl.stop(this);
        } else if (ACTION_PAUSE.equals(action)) {
            EngineControl.pause(this);
        } else if (ACTION_RESUME.equals(action)) {
            EngineControl.resume(this);
        } else if (ACTION_HIDE.equals(action)) {
            store.setPanelHidden(true);
        } else if (ACTION_SHOW.equals(action)) {
            store.setPanelRequested(true);
            store.setPanelHidden(false);
            if (overlay != null) overlay.show();
        }
        refreshInternal(ACTION_SHOW.equals(action) || ACTION_HIDE.equals(action));
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (overlay != null) overlay.destroy();
        overlay = null;
        if (instance == this) instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // -------------------------------------------------------------- internal

    private boolean shouldShowOverlay() {
        return store.panelRequested()
                && !store.panelHidden()
                && EngineControl.canOverlay(this)
                && !ownAppForeground;
    }

    private void applyVisibility() {
        if (overlay == null) return;
        if (shouldShowOverlay()) {
            if (!overlay.isAttached()) overlay.show();
        } else {
            overlay.hide();
        }
    }

    private void refreshInternal(boolean force) {
        if (store == null) store = new Store(this);
        if (overlay == null) overlay = new Overlay(this, store, this);
        applyVisibility();
        if (shouldShowOverlay()) {
            overlay.refresh(force);
        }
        updateNotification(force);
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Panel Tsuma 2", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Panel melayang dan status pekerjaan Tsuma 2");
        nm.createNotificationChannel(channel);
    }

    private void startForegroundWithNotification() {
        Notification notification = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, FGS_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, 0);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Exception e) {
            try {
                startForeground(NOTIFICATION_ID, notification);
            } catch (Exception ignored) { }
        }
        lastNotificationSignature = notificationSignature();
    }

    private String notificationSignature() {
        return store.engineActive() + "|" + store.enginePaused() + "|"
                + store.engineJob() + "|" + latestStatus() + "|" + store.waitingMessage();
    }

    private void updateNotification(boolean force) {
        String signature = notificationSignature();
        if (!force && signature.equals(lastNotificationSignature)) return;
        lastNotificationSignature = signature;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFICATION_ID, buildNotification());
            } catch (Exception ignored) { }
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

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        builder.setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setContentTitle("Tsuma 2 妻 — Aku menemanimu, anata.")
                .setContentText(latestStatus())
                .setStyle(new Notification.BigTextStyle().bigText(latestStatus()))
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (store.engineActive()) {
            if (store.enginePaused()) {
                builder.addAction(android.R.drawable.ic_media_play, "Lanjut",
                        serviceIntent(ACTION_RESUME, 3));
            } else {
                builder.addAction(android.R.drawable.ic_media_pause, "Pause",
                        serviceIntent(ACTION_PAUSE, 2));
            }
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Berhenti",
                    serviceIntent(ACTION_STOP, 4));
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

    @Override
    public void onPauseResume() {
        if (store.enginePaused()) {
            EngineControl.resume(this);
        } else {
            EngineControl.pause(this);
        }
    }

    @Override
    public void onStop() {
        EngineControl.stop(this);
    }

    @Override
    public void onWaitingChoice(String choice) {
        if ("stop".equals(choice)) {
            EngineControl.stop(this);
            return;
        }
        if ("pause".equals(choice)) {
            EngineControl.pause(this);
            return;
        }
        TsumaService svc = TsumaService.instance;
        if (svc != null) {
            svc.onWaitingChoice(choice);
        } else {
            store.addLog("Pilihan panel diterima, tapi mesin belum terhubung: " + choice);
            refreshInternal(true);
        }
    }
}
