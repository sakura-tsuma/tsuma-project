package id.tsuma.assistant2;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.util.ArrayList;
import java.util.List;

/**
 * Fasad statis mesin Tsuma 2. Dipakai MainActivity dan Panel.
 * Semua keputusan keadaan disimpan di Store; pelaksanaan ada di TsumaService.
 */
public final class EngineControl {

    private EngineControl() { }

    // ------------------------------------------------------------------ izin

    /** True bila layanan aksesibilitas TsumaService aktif di Pengaturan. */
    public static boolean isA11yConnected(Context ctx) {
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
            // Anggap belum terhubung; pemanggil memberi bimbingan ke user.
        }
        return false;
    }

    public static boolean canOverlay(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true;
        try {
            return Settings.canDrawOverlays(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    // ----------------------------------------------------------------- panel

    /** Nyalakan PanelService bila panel memang diminta dan izin overlay ada. */
    public static void ensurePanel(Context ctx) {
        Store store = new Store(ctx);
        if (store.panelRequested() && canOverlay(ctx)) {
            startPanelService(ctx, PanelService.ACTION_SHOW);
        }
    }

    public static void showPanel(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelRequested(true);
        store.setPanelHidden(false);
        if (canOverlay(ctx)) {
            startPanelService(ctx, PanelService.ACTION_SHOW);
        }
        PanelService.refresh(ctx);
    }

    public static void hidePanel(Context ctx) {
        Store store = new Store(ctx);
        store.setPanelHidden(true);
        if (PanelService.instance != null) {
            startPanelService(ctx, PanelService.ACTION_HIDE);
        }
        PanelService.refresh(ctx);
    }

    private static void startPanelService(Context ctx, String action) {
        try {
            Intent i = new Intent(ctx, PanelService.class);
            i.setAction(action);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Exception ignored) {
            // Panel gagal start (mis. batasan latar belakang); status tetap di Store.
        }
    }

    // ------------------------------------------------------------- pekerjaan

    /**
     * Mulai Pekerjaan 1. False bila aksesibilitas mati, mesin sudah jalan,
     * atau TsumaService belum terhubung (status bimbingan ditulis ke Store).
     */
    public static boolean startJob1(Context ctx, boolean manual, int start, int end,
                                    boolean verifyOnly) {
        Store store = new Store(ctx);
        store.setJob1Manual(manual);
        store.setManual(start, end);
        if (isRunning()) {
            store.setLastStatus(1, "Pekerjaan sedang berjalan, anata. Tunggu atau hentikan dulu ya.");
            return false;
        }
        if (!isA11yConnected(ctx) || TsumaService.instance == null) {
            store.setLastStatus(1, "Aksesibilitas Tsuma 2 belum menyala, anata. "
                    + "Nyalakan dulu di Pengaturan > Aksesibilitas > Tsuma 2, lalu coba lagi ya.");
            store.addLog("Pekerjaan 1 belum bisa mulai: aksesibilitas belum terhubung.");
            return false;
        }
        ensurePanel(ctx);
        return TsumaService.instance.startJob1(manual, start, end, verifyOnly);
    }

    /** Mulai Pekerjaan 2 untuk nomor-nomor terpilih (urut naik, snapshot). */
    public static boolean startJob2(Context ctx, List<Integer> numbers) {
        Store store = new Store(ctx);
        if (numbers == null || numbers.isEmpty()) {
            store.setLastStatus(2, "Belum ada nomor clone yang dipilih, anata.");
            return false;
        }
        if (isRunning()) {
            store.setLastStatus(2, "Pekerjaan sedang berjalan, anata. Tunggu atau hentikan dulu ya.");
            return false;
        }
        List<Integer> sorted = new ArrayList<>(numbers);
        java.util.Collections.sort(sorted);
        store.setJob2Selected(sorted);
        if (!isA11yConnected(ctx) || TsumaService.instance == null) {
            store.setLastStatus(2, "Aksesibilitas Tsuma 2 belum menyala, anata. "
                    + "Nyalakan dulu di Pengaturan > Aksesibilitas > Tsuma 2, lalu coba lagi ya.");
            store.addLog("Pekerjaan 2 belum bisa mulai: aksesibilitas belum terhubung.");
            return false;
        }
        ensurePanel(ctx);
        return TsumaService.instance.startJob2(sorted);
    }

    /** Periksa saja: buka Clone App, pindai, simpan hasil, selesai. */
    public static boolean startScanOnly(Context ctx) {
        Store store = new Store(ctx);
        return startJob1(ctx, store.job1Manual(), store.manualStart(), store.manualEnd(), true);
    }

    // --------------------------------------------------------------- kendali

    public static void pause(Context ctx) {
        if (TsumaService.instance != null) {
            TsumaService.instance.pauseEngine();
        } else {
            Store store = new Store(ctx);
            if (store.engineActive()) {
                store.saveEngine(true, true, store.engineJob(), store.engineStage());
            }
        }
        PanelService.refresh(ctx);
    }

    public static void resume(Context ctx) {
        if (TsumaService.instance != null) {
            TsumaService.instance.resumeEngine();
        } else {
            Store store = new Store(ctx);
            if (store.engineActive()) {
                store.saveEngine(true, false, store.engineJob(), store.engineStage());
                store.setLastStatus(store.engineJob(),
                        "Aku lanjutkan begitu aksesibilitas terhubung lagi, anata.");
            }
        }
        PanelService.refresh(ctx);
    }

    public static void stop(Context ctx) {
        if (TsumaService.instance != null) {
            TsumaService.instance.stopEngine();
        } else {
            Store store = new Store(ctx);
            int job = store.engineJob();
            store.saveEngine(false, false, 0, "");
            store.clearWaiting();
            if (job > 0) {
                store.setLastStatus(job, "Dihentikan, anata.");
                store.addHistory(job, "Dihentikan oleh anata.");
            }
            store.addLog("Mesin dihentikan.");
        }
        PanelService.refresh(ctx);
    }

    public static boolean isRunning() {
        if (TsumaService.instance != null) return TsumaService.instance.isRunningState();
        return false;
    }

    public static boolean isRunning(Context ctx) {
        if (TsumaService.instance != null) return TsumaService.instance.isRunningState();
        return new Store(ctx).engineActive();
    }

    public static boolean isPaused() {
        return TsumaService.instance != null && TsumaService.instance.isPausedState();
    }

    public static int currentJob() {
        if (TsumaService.instance != null) return TsumaService.instance.currentJobState();
        return 0;
    }

    // -------------------------------------------------------------- navigasi

    public static void openMain(Context ctx, String screen) {
        try {
            Intent i = new Intent(ctx, MainActivity.class);
            if (screen != null) i.putExtra("screen", screen);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(i);
        } catch (Exception ignored) { }
    }

    public static void openA11ySettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) { }
    }

    public static void openOverlaySettings(Context ctx) {
        try {
            Intent i;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName()));
            } else {
                i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName()));
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception ignored) { }
    }
}
