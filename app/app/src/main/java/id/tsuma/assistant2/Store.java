package id.tsuma.assistant2;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Cermin persisten state Tsuma 2 (satu proses, SharedPreferences "tsuma2").
 *
 * Kontrak:
 * - Getter membaca SharedPreferences setiap kali dipanggil; tidak ada cache
 *   per-instance, jadi instance baru di komponen mana pun selalu melihat
 *   nilai terbaru. Satu-satunya cache adalah dekode log (divalidasi dengan
 *   identitas string mentahnya) karena log dibaca berulang saat refresh.
 * - Getter String tidak pernah mengembalikan null ("" bila kosong) dan
 *   getter koleksi tidak pernah null (koleksi kosong).
 * - Transisi kritis (panelRequested/panelHidden, waiting, engine termasuk
 *   stop/selesai, onboarding, riwayat) ditulis dengan commit() agar proses
 *   yang mati tidak menghidupkan state lama. Tulisan rutin (log, status,
 *   pengaturan tampilan, posisi panel) memakai apply().
 * - Log dibatasi {@link #MAX_LOG_LINES} baris, riwayat
 *   {@link #MAX_HISTORY_ROWS} baris, catatan {@link #MAX_NOTES} butir.
 * - Daftar teks disimpan dengan format length-prefix sehingga teks berisi
 *   newline atau pemisah apa pun aman.
 * - Kunci langsung milik MainActivity ("notifAsked", "job2Bulk") tidak
 *   disentuh class ini.
 * - Kata sandi TIDAK pernah disimpan di sini (lihat SecretStore). Email
 *   per nomor disimpan apa adanya di prefs sesuai desain saat ini.
 *
 * Semua operasi read-modify-write dilindungi kunci statis yang sama untuk
 * semua instance, jadi aman dipanggil dari thread mana pun.
 */
public final class Store {

    public static final String PREFS_NAME = "tsuma2";

    static final int MAX_LOG_LINES = 300;
    static final int MAX_LOG_LINE_CHARS = 1000;
    static final int MAX_HISTORY_ROWS = 200;
    static final int MAX_HISTORY_TEXT_CHARS = 1000;
    static final int MAX_NOTES = 500;

    /** Kunci bersama semua instance untuk read-modify-write yang atomik. */
    private static final Object LOCK = new Object();

    // Cache dekode log: hanya valid selama string mentah di prefs adalah
    // objek yang sama (SharedPreferences mengembalikan objek yang sama
    // sampai nilainya diganti).
    private static String cachedLogRaw;
    private static List<String> cachedLogLines;
    private static String lastLogText;
    private static long lastLogAt;

    private final SharedPreferences prefs;

    public Store(Context context) {
        Context app = context.getApplicationContext();
        this.prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** Akses prefs mentah untuk kunci langsung MainActivity (notifAsked, job2Bulk). */
    public SharedPreferences prefs() {
        return prefs;
    }

    // ------------------------------------------------------------------
    // Tampilan
    // ------------------------------------------------------------------

    public boolean night() {
        return prefs.getBoolean("night", false);
    }

    public void setNight(boolean night) {
        prefs.edit().putBoolean("night", night).apply();
    }

    public boolean showRomaji() {
        return prefs.getBoolean("showRomaji", true);
    }

    public void setShowRomaji(boolean show) {
        prefs.edit().putBoolean("showRomaji", show).apply();
    }

    public boolean showArti() {
        return prefs.getBoolean("showArti", true);
    }

    public void setShowArti(boolean show) {
        prefs.edit().putBoolean("showArti", show).apply();
    }

    /** Indeks kutipan lama (terus naik; Quotes mengambil modulo). */
    public int quoteIndex() {
        return prefs.getInt("quoteIndex", 0);
    }

    public void setQuoteIndex(int index) {
        prefs.edit().putInt("quoteIndex", index).apply();
    }

    /**
     * Indeks kutipan layar utama (paritas v1 yang punya dua indeks).
     * Selama belum pernah ditulis, mengikuti quoteIndex lama.
     */
    public int quoteMain() {
        return prefs.getInt("quoteMain", quoteIndex());
    }

    public void setQuoteMain(int index) {
        prefs.edit().putInt("quoteMain", index).apply();
    }

    /** Indeks kutipan layar sambutan; mengikuti quoteIndex selama belum ditulis. */
    public int quoteWelcome() {
        return prefs.getInt("quoteWelcome", quoteIndex());
    }

    public void setQuoteWelcome(int index) {
        prefs.edit().putInt("quoteWelcome", index).apply();
    }

    /** v1: kutipan sambutan hanya maju bila sambutan pernah dibuka. */
    public boolean quoteWelcomeSeen() {
        return prefs.getBoolean("quoteWelcomeSeen", prefs.contains("quoteWelcome"));
    }

    public void setQuoteWelcomeSeen(boolean seen) {
        prefs.edit().putBoolean("quoteWelcomeSeen", seen).apply();
    }

    // ------------------------------------------------------------------
    // Onboarding & panel
    // ------------------------------------------------------------------

    public boolean onboarded() {
        return prefs.getBoolean("onboarded", false);
    }

    public void setOnboarded(boolean onboarded) {
        if (onboarded() == onboarded) return;
        prefs.edit().putBoolean("onboarded", onboarded).commit();
    }

    public boolean panelRequested() {
        return prefs.getBoolean("panelRequested", false);
    }

    /** Idempoten: menulis nilai yang sama tidak menyentuh disk. */
    public void setPanelRequested(boolean requested) {
        if (panelRequested() == requested) return;
        prefs.edit().putBoolean("panelRequested", requested).commit();
    }

    public boolean panelHidden() {
        return prefs.getBoolean("panelHidden", false);
    }

    /** Idempoten: menulis nilai yang sama tidak menyentuh disk. */
    public void setPanelHidden(boolean hidden) {
        if (panelHidden() == hidden) return;
        prefs.edit().putBoolean("panelHidden", hidden).commit();
    }

    /** -1 berarti belum pernah digeser (Overlay menentukan posisi awal). */
    public int panelX() {
        return prefs.getInt("panelX", -1);
    }

    public int panelY() {
        return prefs.getInt("panelY", -1);
    }

    public void setPanelPos(int x, int y) {
        prefs.edit().putInt("panelX", x).putInt("panelY", y).apply();
    }

    // ------------------------------------------------------------------
    // Kecepatan mesin: 0 cepat, 1 normal, 2 lambat
    // ------------------------------------------------------------------

    public int speed() {
        return clamp(prefs.getInt("speed", 1), 0, 2);
    }

    public void setSpeed(int speed) {
        prefs.edit().putInt("speed", clamp(speed, 0, 2)).apply();
    }

    // ------------------------------------------------------------------
    // Pekerjaan 1: mode manual
    // ------------------------------------------------------------------

    public boolean job1Manual() {
        return prefs.getBoolean("job1Manual", false);
    }

    public void setJob1Manual(boolean manual) {
        prefs.edit().putBoolean("job1Manual", manual).apply();
    }

    public int manualStart() {
        return Math.max(1, Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("manualStart", 1)));
    }

    public int manualEnd() {
        return Math.max(manualStart(), Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("manualEnd", 5)));
    }

    public void setManual(int start, int end) {
        int s = Math.max(1, Math.min(CloneLogic.AUTO_MAX, start));
        int e = Math.max(s, Math.min(CloneLogic.AUTO_MAX, end));
        prefs.edit().putInt("manualStart", s).putInt("manualEnd", e).apply();
    }

    /** Rentang otomatis eksplisit; migrasi aman mulai satu clone, bukan 1–40. */
    public int autoStart() {
        return Math.max(1, Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("autoStart", 1)));
    }

    public int autoEnd() {
        return Math.max(autoStart(), Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("autoEnd", 1)));
    }

    public void setAutoRange(int start, int end) {
        int s = Math.max(1, Math.min(CloneLogic.AUTO_MAX, start));
        int e = Math.max(s, Math.min(CloneLogic.AUTO_MAX, end));
        prefs.edit().putInt("autoStart", s).putInt("autoEnd", e).apply();
    }

    /** Rentang pekerjaan yang benar-benar dimulai, terpisah dari field UI. */
    public void saveJob1Range(boolean manual, int start, int end) {
        int s = Math.max(1, Math.min(CloneLogic.AUTO_MAX, start));
        int e = Math.max(s, Math.min(CloneLogic.AUTO_MAX, end));
        prefs.edit().putBoolean("j1RangeManual", manual)
                .putInt("j1RangeStart", s).putInt("j1RangeEnd", e).commit();
    }

    public boolean hasJob1Range() {
        return prefs.contains("j1RangeStart") && prefs.contains("j1RangeEnd");
    }

    public boolean job1RangeManual() {
        return prefs.getBoolean("j1RangeManual", job1Manual());
    }

    public int job1RangeStart() {
        return Math.max(1, Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("j1RangeStart",
                        job1RangeManual() ? manualStart() : autoStart())));
    }

    public int job1RangeEnd() {
        return Math.max(job1RangeStart(), Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("j1RangeEnd",
                        job1RangeManual() ? manualEnd() : autoEnd())));
    }

    // ------------------------------------------------------------------
    // Catatan clone hasil pindai terakhir
    // ------------------------------------------------------------------

    /**
     * Package Clone App yang pernah terbukti kuat dari makna halamannya
     * di perangkat ini. Ini ikatan host, bukan bukti inventory: scan
     * lengkap dan exact sole addition tetap wajib sebelum membuat
     * clone. Kosong pada data lama sebelum 2.0.48.
     */
    public String cloneHostPackage() {
        return nz(prefs.getString("cloneHostPackage", ""));
    }

    public long cloneHostProvenAt() {
        return prefs.getLong("cloneHostProvenAt", 0L);
    }

    /** Simpan ikatan host kuat; package kosong tidak menghapus ikatan. */
    public void saveCloneHostPackage(String pkg) {
        String value = pkg == null ? "" : pkg.trim();
        if (value.isEmpty() || value.equals(cloneHostPackage())) return;
        synchronized (LOCK) {
            prefs.edit()
                    .putString("cloneHostPackage", value)
                    .putLong("cloneHostProvenAt",
                            System.currentTimeMillis())
                    .commit();
        }
    }

    /** Nomor clone yang ada pada pindai terakhir; tidak pernah null. */
    public TreeSet<Integer> cloneNumbers() {
        return parseNumbers(prefs.getString("cloneNumbers", ""));
    }

    public boolean cloneBasic() {
        return prefs.getBoolean("cloneBasic", false);
    }

    /** Epoch millis pindai terakhir, 0 bila belum pernah. */
    public long cloneCheckedAt() {
        return prefs.getLong("cloneCheckedAt", 0L);
    }

    /** Nomor tertinggi pada pindai terakhir (keadaan sebenarnya), 0 bila kosong. */
    public int cloneHighest() {
        return prefs.getInt("cloneHighest", 0);
    }

    /** Siapa yang terakhir menyinkronkan status clone bersama. */
    public String cloneSyncSource() {
        return nz(prefs.getString("cloneSyncSource", ""));
    }

    /** Waktu bukti clone terakhir (pindai penuh atau bukti satu nomor). */
    public long cloneObservedAt() {
        return Math.max(cloneCheckedAt(), prefs.getLong("cloneObservedAt", 0L));
    }

    public long cloneRevision() {
        return prefs.getLong("cloneRevision", 0L);
    }

    /**
     * Generasi incarnation satu nomor clone. Naik setiap nomor itu
     * terbukti hilang dari inventory otoritatif atau muncul lagi
     * sesudah tercatat tidak ada; status/bukti Pekerjaan 2 dicap
     * generasi ini agar status clone lama tidak diwarisi clone
     * murni hasil buat ulang bernomor sama (cloud 2.0.80: sesudah
     * hapus massal lalu buat ulang 1-40, clone murni masih tampil
     * Selesai/Dikerjakan/Menunggu dari incarnation sebelumnya).
     */
    /**
     * Inventory otoritatif terakhir (scan lengkap/koreksi manual/
     * bukti satu nomor), terpisah dari cloneNumbers yang dapat
     * dicemari union parsial selama pembuatan ulang. Cloud 2.0.81:
     * union parsial memasukkan lagi nomor hasil buat ulang sebelum
     * scan lengkap, sehingga diff terhadap cloneNumbers kosong dan
     * status lama (mis. Selesai 13) tidak tereset. Diff generasi
     * wajib terhadap baseline otoritatif ini.
     */
    private TreeSet<Integer> cloneAuthoritativeNumbers() {
        String raw = prefs.getString("cloneAuthoritativeNumbers", null);
        return raw == null ? cloneNumbers() : parseNumbers(raw);
    }

    public long cloneGeneration(int number) {
        return prefs.getLong("cloneGen_" + number, 0L);
    }

    /**
     * Reset status/progress tampil dan bukti done-email nomor yang
     * incarnation-nya berubah, atomik dalam editor transaksi
     * inventory yang sama. Pasangan email per nomor sengaja tidak
     * dihapus: pairing memang melekat pada nomor, bukan clone.
     */
    private void resetJob2IncarnationLocked(
            SharedPreferences.Editor e, TreeSet<Integer> numbers) {
        for (Integer n : numbers) {
            if (n == null || n < 1) continue;
            e.remove("job2Status_" + n)
                    .remove("job2StatusGen_" + n)
                    .remove("job2DoneEmail_" + n)
                    .remove("job2DoneGen_" + n)
                    .putLong("cloneGen_" + n, cloneGeneration(n) + 1L);
        }
    }

    /** True hanya bila snapshot berasal dari pindai penuh/koreksi eksplisit. */
    public boolean cloneRecordKnown() {
        return prefs.getBoolean("cloneRecordKnown", cloneCheckedAt() > 0);
    }

    /**
     * Simpan hasil pindai sebagai satu snapshot atomik bersama untuk tab
     * Clone, Pekerjaan 1, dan Pekerjaan 2. Pindai penuh yang berhasil juga
     * membuka gerbang Pekerjaan 2 pada transaksi yang sama: siapa pun yang
     * terakhir memeriksa clone (cek saja atau bekerja) menjadi sumber
     * kebenaran jumlah clone untuk semuanya.
     */
    public void saveCloneScan(boolean basic, TreeSet<Integer> numbers, long checkedAt) {
        saveCloneScan(basic, numbers, checkedAt, "Pemeriksaan clone");
    }

    public void saveCloneScan(boolean basic, TreeSet<Integer> numbers,
                              long checkedAt, String source) {
        saveCloneScan(basic, numbers, checkedAt, source, true);
    }

    /**
     * Hanya pindai penuh yang lengkap boleh mengganti snapshot dan membuka
     * gerbang. Pindai sebagian tidak ditulis sebagai kebenaran bersama.
     */
    public void saveCloneScan(boolean basic, TreeSet<Integer> numbers,
                              long checkedAt, String source, boolean complete) {
        if (!complete) return;
        TreeSet<Integer> clean = cleanNumbers(numbers);
        int highest = clean.isEmpty() ? 0 : clean.last();
        long at = checkedAt > 0 ? checkedAt : System.currentTimeMillis();
        synchronized (LOCK) {
            noteStoppedTargetObservedLocked(clean);
            SharedPreferences.Editor e = prefs.edit();
            // Pindai lengkap otoritatif: nomor yang hilang (dihapus)
            // atau muncul lagi (dibuat ulang) adalah incarnation
            // baru; status Pekerjaan 2 lama nomor itu direset pada
            // transaksi yang sama. Nomor yang tetap ada tidak
            // disentuh, jadi sync biasa tidak menghapus Selesai.
            resetJob2IncarnationLocked(e, CloneLogic.job2ResetNumbers(
                    cloneAuthoritativeNumbers(), clean,
                    cloneRecordKnown()));
            // Resync otoritatif saat Pekerjaan 2 tidak berjalan:
            // Menunggu giliran/Dikerjakan sisa run lama (mis. status16
            // sesudah Berhenti lalu resync) adalah basi, bukan antrean
            // hidup. Selesai/Gagal/Dilewati/Menunggu pemeriksaan tetap.
            if (!(engineActive() && engineJob() == 2)) {
                for (int n = 1; n <= CloneLogic.AUTO_MAX; n++) {
                    if (CloneLogic.job2TransientStatus(job2Status(n))) {
                        e.remove("job2Status_" + n)
                                .remove("job2StatusGen_" + n);
                    }
                }
            }
            e.putString("cloneNumbers", joinNumbers(clean))
                    .putString("cloneAuthoritativeNumbers",
                            joinNumbers(clean))
                    .putBoolean("cloneBasic", basic)
                    .putLong("cloneCheckedAt", at)
                    .putInt("cloneHighest", highest)
                    .putString("cloneSyncSource",
                            source == null || source.trim().isEmpty()
                                    ? "Pemeriksaan clone" : source.trim())
                    .putInt("job2Gate", 1)
                    .putLong("job2GateRevision", cloneRevision() + 1L)
                    .putLong("job2GateAt", at)
                    .putLong("job2GateCheckedAt", at)
                    .putLong("cloneObservedAt", at)
                    .putBoolean("cloneRecordKnown", true)
                    .putLong("cloneRevision", cloneRevision() + 1L)
                    .commit();
        }
    }

    /**
     * Bukti satu nomor dari pekerjaan yang sedang berurusan dengan clone
     * (mis. Pekerjaan 2 menemukan/membuka nomor, atau membuktikan nomor
     * tidak ada sesudah pencarian penuh). Snapshot bersama, waktu, sumber,
     * dan gerbang diperbarui atomik agar tab Clone/Job1/Job2 tidak beda.
     */
    public void markCloneNumber(String source, int number, boolean exists) {
        if (number < 1 || number > CloneLogic.AUTO_MAX) return;
        synchronized (LOCK) {
            TreeSet<Integer> numbers = cloneNumbers();
            TreeSet<Integer> authoritative =
                    cloneAuthoritativeNumbers();
            boolean already = authoritative.contains(number);
            if (already == exists && numbers.contains(number) == exists) {
                return;
            }
            if (exists) {
                numbers.add(number);
                authoritative.add(number);
            } else {
                numbers.remove(number);
                authoritative.remove(number);
            }
            long at = System.currentTimeMillis();
            if (exists) noteStoppedTargetObservedLocked(numbers);
            int highest = numbers.isEmpty() ? 0 : numbers.last();
            // Bukti satu nomor menyinkronkan jumlah bersama, tetapi tidak
            // berpura-pura menjadi pindai penuh: cloneCheckedAt dan gerbang
            // Pekerjaan 2 tidak diperbarui oleh bukti sebagian ini.
            // Nomor ini terbukti berubah incarnation (hilang/muncul
            // lagi), jadi status Pekerjaan 2 lamanya direset; pemanggil
            // yang sedang menyelesaikan nomor ini menulis status baru
            // sesudahnya pada generasi yang baru.
            SharedPreferences.Editor e = prefs.edit();
            TreeSet<Integer> one = new TreeSet<>();
            one.add(number);
            if (already != exists) {
                resetJob2IncarnationLocked(e, one);
            }
            e.putString("cloneNumbers", joinNumbers(numbers))
                    .putString("cloneAuthoritativeNumbers",
                            joinNumbers(authoritative))
                    .putInt("cloneHighest", highest)
                    .putString("cloneSyncSource",
                            source == null || source.trim().isEmpty()
                                    ? "Pekerjaan clone" : source.trim())
                    .putLong("cloneObservedAt", at)
                    .putInt("job2Gate", job2Gate() == 2 ? 0 : job2Gate())
                    .putLong("cloneRevision", cloneRevision() + 1L)
                    .commit();
        }
    }

    /**
     * Bukti parsial dari grid live: union saja, tidak menghapus nomor,
     * tidak membuka gerbang, dan tidak berpura-pura pindai penuh.
     */
    public void mergeObservedCloneNumbers(String source, boolean basicSeen,
                                          TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = cleanNumbers(numbers);
        if (!basicSeen && clean.isEmpty()) return;
        synchronized (LOCK) {
            TreeSet<Integer> before = cloneNumbers();
            TreeSet<Integer> merged = CloneLogic.unionObserved(before, clean);
            boolean changed = !merged.equals(before);
            boolean basic = cloneBasic() || basicSeen;
            if (!changed && basic == cloneBasic()) return;
            noteStoppedTargetObservedLocked(merged);
            int highest = merged.isEmpty() ? 0 : merged.last();
            prefs.edit()
                    .putString("cloneNumbers", joinNumbers(merged))
                    .putBoolean("cloneBasic", basic)
                    .putInt("cloneHighest", highest)
                    .putString("cloneSyncSource",
                            source == null || source.trim().isEmpty()
                                    ? "Bukti grid terakhir" : source.trim())
                    .putLong("cloneObservedAt", System.currentTimeMillis())
                    .putInt("job2Gate", job2Gate() == 2 ? 0 : job2Gate())
                    .putLong("cloneRevision", cloneRevision() + 1L)
                    .commit();
        }
    }

    /** Koreksi manual user: sumbernya dicatat jujur, bukan pindai penuh. */
    public void saveManualCorrection(boolean basic, TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = cleanNumbers(numbers);
        int highest = clean.isEmpty() ? 0 : clean.last();
        long at = System.currentTimeMillis();
        synchronized (LOCK) {
            SharedPreferences.Editor e = prefs.edit();
            resetJob2IncarnationLocked(e, CloneLogic.job2ResetNumbers(
                    cloneAuthoritativeNumbers(), clean,
                    cloneRecordKnown()));
            e.putString("cloneNumbers", joinNumbers(clean))
                    .putString("cloneAuthoritativeNumbers",
                            joinNumbers(clean))
                    .putBoolean("cloneBasic", basic)
                    .putInt("cloneHighest", highest)
                    .putString("cloneSyncSource", "Koreksi manual anata")
                    .putBoolean("cloneRecordKnown", true)
                    .putLong("cloneObservedAt", at)
                    .putInt("job2Gate", 2)
                    .putLong("job2GateAt", at)
                    .putLong("job2GateCheckedAt", cloneCheckedAt())
                    .putLong("job2GateRevision", cloneRevision() + 1L)
                    .putLong("cloneRevision", cloneRevision() + 1L)
                    .commit();
        }
    }

    /**
     * Pilihan "Sudah sesuai": membuka pilihan nomor tanpa mengarang
     * snapshot. Bila record memang sudah dikenal, sumber/waktu sinkron
     * diperbarui; bila belum pernah diperiksa, record tetap belum diketahui
     * dan UI hanya membuka pilihan manual dengan peringatan.
     */
    public void confirmJob2Gate() {
        long at = System.currentTimeMillis();
        synchronized (LOCK) {
            SharedPreferences.Editor e = prefs.edit()
                    .putInt("job2Gate", 2)
                    .putLong("job2GateAt", at)
                    .putLong("job2GateCheckedAt", cloneCheckedAt())
                    .putLong("job2GateRevision", cloneRevision() + 1L)
                    .putLong("cloneRevision", cloneRevision() + 1L);
            if (cloneRecordKnown()) {
                e.putString("cloneSyncSource", "Sudah sesuai menurut anata");
            }
            e.commit();
        }
    }

    public long job2GateAt() {
        return prefs.getLong("job2GateAt", 0L);
    }

    public long job2GateCheckedAt() {
        return prefs.getLong("job2GateCheckedAt", -1L);
    }

    public long job2GateRevision() {
        return prefs.getLong("job2GateRevision", 0L);
    }

    public void invalidateJob2Gate() {
        synchronized (LOCK) {
            prefs.edit().putInt("job2Gate", 0).commit();
        }
    }

    // Permintaan cek-saja yang sedang berjalan: halaman asal harus
    // diingat persisten karena Activity pengirim sedang di latar.
    public long setScanRequest(String origin) {
        long id = System.currentTimeMillis();
        synchronized (LOCK) {
            id = Math.max(id, prefs.getLong("scanRequestId", 0L) + 1L);
            prefs.edit()
                    .putString("scanOrigin", origin == null ? "" : origin)
                    .putLong("scanRequestedAt", System.currentTimeMillis())
                    .putLong("scanRequestId", id)
                    .commit();
        }
        return id;
    }

    public String scanOrigin() {
        return nz(prefs.getString("scanOrigin", ""));
    }

    public long scanRequestedAt() {
        return prefs.getLong("scanRequestedAt", 0L);
    }

    public long scanRequestId() {
        return prefs.getLong("scanRequestId", 0L);
    }

    public void clearScanRequest() {
        prefs.edit().remove("scanOrigin").remove("scanRequestedAt")
                .remove("scanRequestId").commit();
    }

    /** Hapus hanya permintaan yang sama; penolakan baru tidak menghapus aktif. */
    public void clearScanRequestIf(long id) {
        synchronized (LOCK) {
            if (id > 0 && scanRequestId() == id) clearScanRequest();
        }
    }

    // ------------------------------------------------------------------
    // Pekerjaan 2: gerbang, mode, pilihan nomor, email, status per nomor
    // ------------------------------------------------------------------

    /** 0 terkunci, 1 terbuka oleh sinkronisasi clone, 2 terbuka oleh "Sudah sesuai". */
    public int job2Gate() {
        int gate = clamp(prefs.getInt("job2Gate", 0), 0, 2);
        return CloneLogic.job2GateStillValid(gate, job2GateRevision(),
                cloneRevision(), false) ? gate : 0;
    }

    public void setJob2Gate(int gate) {
        prefs.edit().putInt("job2Gate", clamp(gate, 0, 2)).apply();
    }

    /** 0 satu nomor, 1 rentang, 2 pilihan bebas, 3 tempel massal. */
    public int job2Mode() {
        return clamp(prefs.getInt("job2Mode", 0), 0, 3);
    }

    public void setJob2Mode(int mode) {
        prefs.edit().putInt("job2Mode", clamp(mode, 0, 3)).apply();
    }

    public int job2One() {
        return Math.max(1, prefs.getInt("job2One", 1));
    }

    public void setJob2One(int number) {
        prefs.edit().putInt("job2One", Math.max(1, number)).apply();
    }

    public int job2From() {
        return Math.max(1, prefs.getInt("job2From", 1));
    }

    public int job2To() {
        return Math.max(job2From(), prefs.getInt("job2To", 5));
    }

    public void setJob2Range(int from, int to) {
        int f = Math.max(1, Math.min(CloneLogic.AUTO_MAX, from));
        int t = Math.max(f, Math.min(CloneLogic.AUTO_MAX, to));
        prefs.edit().putInt("job2From", f).putInt("job2To", t)
                .putInt("job2DraftFrom", f).putInt("job2DraftTo", t).commit();
    }

    /** Draft rentang Job 2 belum mengubah target Mulai sampai dipakai. */
    public int job2DraftFrom() {
        return Math.max(1, Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("job2DraftFrom", job2From())));
    }

    public int job2DraftTo() {
        return Math.max(job2DraftFrom(), Math.min(CloneLogic.AUTO_MAX,
                prefs.getInt("job2DraftTo", job2To())));
    }

    public void setJob2DraftRange(int from, int to) {
        int f = Math.max(1, Math.min(CloneLogic.AUTO_MAX, from));
        int t = Math.max(f, Math.min(CloneLogic.AUTO_MAX, to));
        prefs.edit().putInt("job2DraftFrom", f)
                .putInt("job2DraftTo", t).commit();
    }

    /** Nomor terpilih Pekerjaan 2; tidak pernah null. */
    public TreeSet<Integer> job2Selected() {
        return parseNumbers(prefs.getString("job2Selected", ""));
    }

    public void setJob2Selected(Collection<Integer> selected) {
        prefs.edit().putString("job2Selected", joinNumbers(cleanNumbers(selected))).apply();
    }

    /** Antrean pekerjaan berjalan terpisah dari pilihan bebas user. */
    public TreeSet<Integer> job2Queue() {
        TreeSet<Integer> queue = parseNumbers(prefs.getString("job2Queue", ""));
        return queue.isEmpty() ? job2Selected() : queue;
    }

    public void setJob2Queue(Collection<Integer> queue) {
        prefs.edit().putString("job2Queue", joinNumbers(cleanNumbers(queue))).commit();
    }

    /** Email untuk satu nomor; "" bila belum diisi. Disimpan apa adanya di prefs. */
    public String emailFor(int number) {
        return nz(prefs.getString("email_" + number, ""));
    }

    public void setEmail(int number, String email) {
        String value = CloneLogic.normalizedEmailInput(email);
        if (value.equals(emailFor(number))) return;
        SharedPreferences.Editor e = prefs.edit();
        if (value.isEmpty()) {
            e.remove("email_" + number);
        } else {
            e.putString("email_" + number, value);
        }
        // Pasangan berubah: status Selesai/Gagal lama nomor ini tidak
        // boleh hidup lagi seolah email baru sudah dikerjakan.
        e.remove("job2Status_" + number);
        e.remove("job2StatusGen_" + number);
        e.remove("job2DoneEmail_" + number);
        e.remove("job2DoneGen_" + number);
        e.apply();
    }

    /**
     * Status per nomor Pekerjaan 2; "" bila belum ada atau status itu
     * milik incarnation clone sebelumnya (generasi tidak cocok).
     * Status lama tanpa cap generasi dibaca sebagai generasi 0 agar
     * clone yang tetap ada tidak kehilangan statusnya saat update.
     */
    public String job2Status(int number) {
        if (prefs.getLong("job2StatusGen_" + number, 0L)
                != cloneGeneration(number)) return "";
        return nz(prefs.getString("job2Status_" + number, ""));
    }

    public void setJob2Status(int number, String status) {
        String value = status == null ? "" : status;
        SharedPreferences.Editor e = prefs.edit();
        // Bukti sukses historis terikat pasangan email nomor ini tidak
        // boleh hilang hanya karena recheck berikutnya menimpa status
        // tampil menjadi Menunggu/Dikerjakan/Gagal sebelum halaman
        // dinilai (akar cloud 2.0.74: gate promo menolak karena
        // Selesai lama sudah tertimpa recheck gagal sebelumnya).
        // Catat saat Selesai ditetapkan, dan selamatkan juga saat
        // Selesai lama akan ditimpa status lain.
        String pairing = emailFor(number);
        if (CloneLogic.validEmail(pairing)
                && ("Selesai".equals(value)
                        || "Selesai".equals(job2Status(number)))) {
            e.putString("job2DoneEmail_" + number,
                    CloneLogic.normalizedEmailInput(pairing)
                            .toLowerCase(Locale.ROOT));
            e.putLong("job2DoneGen_" + number, cloneGeneration(number));
        }
        if (value.isEmpty()) {
            e.remove("job2Status_" + number);
            e.remove("job2StatusGen_" + number);
        } else {
            e.putString("job2Status_" + number, value);
            e.putLong("job2StatusGen_" + number, cloneGeneration(number));
        }
        e.apply();
    }

    /**
     * Nomor ini pernah terbukti Selesai untuk pasangan email yang
     * sama persis (kapitalisasi saja boleh beda), walau status tampil
     * sesudahnya tertimpa Menunggu/Dikerjakan/Gagal oleh recheck.
     * Pasangan berubah menghapus bukti ini di setEmail.
     */
    public boolean job2PreviouslyCompleted(int number, String email) {
        if (!CloneLogic.validEmail(email)) return false;
        if ("Selesai".equals(job2Status(number))
                && CloneLogic.emailTextMatches(emailFor(number), email)) {
            return true;
        }
        if (prefs.getLong("job2DoneGen_" + number, 0L)
                != cloneGeneration(number)) return false;
        String done = nz(prefs.getString("job2DoneEmail_" + number, ""));
        return !done.isEmpty()
                && CloneLogic.emailTextMatches(done, email);
    }

    // ------------------------------------------------------------------
    // Mesin: cermin persisten untuk pemulihan sesudah putus-nyambung
    // ------------------------------------------------------------------

    public boolean engineActive() {
        return prefs.getBoolean("engineActive", false);
    }

    public boolean enginePaused() {
        return prefs.getBoolean("enginePaused", false);
    }

    /** "", "user", atau "accessibility": jeda sistem tidak sama dengan Pause user. */
    public String enginePauseReason() {
        return nz(prefs.getString("enginePauseReason", ""));
    }

    public void setEnginePauseReason(String reason) {
        if (isRunTombstoned(engineRunId())
                || (engineRunId() <= 0 && stoppedRunId() > 0)) return;
        String value = reason == null ? "" : reason.trim();
        if (!value.equals(enginePauseReason())) {
            prefs.edit().putString("enginePauseReason", value).commit();
        }
    }

    /** 0 tidak ada, 1 Pekerjaan 1, 2 Pekerjaan 2. */
    public int engineJob() {
        return prefs.getInt("engineJob", 0);
    }

    public String engineStage() {
        return nz(prefs.getString("engineStage", ""));
    }

    /** Epoch millis transisi mesin terakhir yang benar-benar berubah. */
    public long engineUpdatedAt() {
        return prefs.getLong("engineUpdatedAt", 0L);
    }

    /** Epoch Berhenti: callback lama tidak boleh menghidupkan mesin lagi. */
    public long stopEpoch() {
        return prefs.getLong("engineStopEpoch", 0L);
    }

    public long bumpStopEpoch() {
        synchronized (LOCK) {
            long next = stopEpoch() + 1L;
            prefs.edit().putLong("engineStopEpoch", next).commit();
            return next;
        }
    }

    // Identitas run + tombstone Berhenti. Tombstone dipertahankan sampai
    // user memulai pekerjaan baru secara eksplisit dengan runId lebih besar;
    // restore/reconnect/panel recreate tidak boleh menghapusnya.
    public long engineRunId() { return prefs.getLong("engineRunId", 0L); }
    public int engineRunJob() { return prefs.getInt("engineRunJob", 0); }
    public int engineRunStart() { return prefs.getInt("engineRunStart", 0); }
    public int engineRunEnd() { return prefs.getInt("engineRunEnd", 0); }
    public int engineRunTarget() { return prefs.getInt("engineRunTarget", 0); }
    public long stoppedRunId() { return prefs.getLong("stoppedRunId", 0L); }
    public long stoppedEpoch() { return prefs.getLong("stoppedEpoch", 0L); }
    public int stoppedJob() { return prefs.getInt("stoppedJob", 0); }
    public int stoppedRangeStart() { return prefs.getInt("stoppedRangeStart", 0); }
    public int stoppedRangeEnd() { return prefs.getInt("stoppedRangeEnd", 0); }
    public int stoppedTarget() { return prefs.getInt("stoppedTarget", 0); }
    public int stoppedPhase() { return prefs.getInt("stoppedPhase", 0); }
    public boolean stoppedVerifyOnly() {
        return prefs.getBoolean("stoppedVerifyOnly", false);
    }
    public String stoppedSource() { return nz(prefs.getString("stoppedSource", "")); }
    public String stoppedStage() { return nz(prefs.getString("stoppedStage", "")); }
    public long stoppedAt() { return prefs.getLong("stoppedAt", 0L); }
    public boolean isRunTombstoned(long runId) {
        return runId > 0 && runId == stoppedRunId();
    }

    /**
     * Terbitkan runId baru hanya untuk start eksplisit user. Tombstone lama
     * tetap tercatat untuk diagnostik, tetapi run baru selalu lebih besar
     * sehingga perintah/tombstone lama tidak dapat mengenainya.
     */
    public long beginExplicitEngineRun(int job, int start, int end,
                                       int target, boolean verifyOnly) {
        synchronized (LOCK) {
            long next = Math.max(engineRunId(), stoppedRunId()) + 1L;
            boolean recreatesStoppedTarget = job == 1 && !verifyOnly
                    && stoppedTarget() >= start && stoppedTarget() <= end
                    && stoppedPhase() < CloneLogic.CLONE_INTENT_CONFIRM_SENT;
            SharedPreferences.Editor e = prefs.edit()
                    .putLong("engineRunId", next)
                    .putInt("engineRunJob", job)
                    .putInt("engineRunStart", Math.max(0, start))
                    .putInt("engineRunEnd", Math.max(0, end))
                    .putInt("engineRunTarget", Math.max(0, target))
                    .putBoolean("engineActive", true)
                    .putBoolean("enginePaused", false)
                    .putInt("engineJob", job)
                    .putString("engineStage", "")
                    .putLong("engineUpdatedAt", System.currentTimeMillis())
                    .remove("enginePauseReason");
            if (recreatesStoppedTarget) {
                e.putBoolean("stoppedTargetAcknowledged", true);
            }
            return e.commit() ? next : 0L;
        }
    }

    /** Batalkan run eksplisit yang ditolak mesin sebelum benar-benar jalan. */
    public void cancelExplicitEngineRun(long runId) {
        synchronized (LOCK) {
            if (runId <= 0 || engineRunId() != runId || isRunTombstoned(runId)) return;
            prefs.edit().putBoolean("engineActive", false)
                    .putBoolean("enginePaused", false)
                    .putInt("engineJob", 0).putString("engineStage", "")
                    .putLong("engineUpdatedAt", System.currentTimeMillis())
                    .remove("enginePauseReason").commit();
        }
    }

    /**
     * State aktif lama (sebelum runId) hanya diadopsi bila belum ada
     * tombstone. Bila tombstone ada, restore wajib menolaknya.
     */
    public long adoptRestoredEngineRun() {
        synchronized (LOCK) {
            long current = engineRunId();
            if (current > 0 || !engineActive() || stoppedRunId() > 0) {
                return current;
            }
            long next = stoppedRunId() + 1L;
            prefs.edit().putLong("engineRunId", next)
                    .putInt("engineRunJob", engineJob())
                    .putInt("engineRunStart",
                            engineJob() == 1 ? job1RangeStart() : job2Current())
                    .putInt("engineRunEnd",
                            engineJob() == 1 ? job1RangeEnd() : job2Current())
                    .putInt("engineRunTarget",
                            engineJob() == 1 ? job1ExpectedNext() : job2Current())
                    .commit();
            return next;
        }
    }

    /**
     * Tulis tombstone + naikkan epoch + bersihkan state aktif dalam satu
     * commit. Inilah postcondition Berhenti; delegasi ke service sesudahnya
     * hanya membersihkan callback dan memberi konfirmasi visual/log.
     * Mengembalikan epoch tombstone, atau epoch lama bila duplikat.
     */
    public long writeStopTombstone(long runId, int job, int start, int end,
                                   int target, int phase, boolean verifyOnly,
                                   String source, String stage,
                                   String statusText, String historyText) {
        synchronized (LOCK) {
            long effectiveRun = runId > 0 ? runId : engineRunId();
            if (effectiveRun > 0 && effectiveRun == stoppedRunId()
                    && !engineActive()) {
                return stoppedEpoch();
            }
            long epoch = stopEpoch() + 1L;
            long now = System.currentTimeMillis();
            SharedPreferences.Editor e = prefs.edit()
                    .putLong("engineStopEpoch", epoch)
                    .putLong("stoppedRunId", effectiveRun)
                    .putLong("stoppedEpoch", epoch)
                    .putInt("stoppedJob", job)
                    .putInt("stoppedRangeStart", Math.max(0, start))
                    .putInt("stoppedRangeEnd", Math.max(0, end))
                    .putInt("stoppedTarget", Math.max(0, target))
                    .putInt("stoppedPhase", Math.max(0, Math.min(3, phase)))
                    .putBoolean("stoppedVerifyOnly", verifyOnly)
                    .putString("stoppedSource",
                            source == null || source.trim().isEmpty()
                                    ? "tidak-diketahui" : source.trim())
                    .putString("stoppedStage", stage == null ? "" : stage)
                    .putLong("stoppedAt", now)
                    .putBoolean("stoppedTargetAcknowledged", false)
                    .putBoolean("stoppedTargetFlagged", false)
                    .putBoolean("engineActive", false)
                    .putBoolean("enginePaused", false)
                    .putInt("engineJob", 0)
                    .putString("engineStage", "")
                    .putLong("engineUpdatedAt", now)
                    .remove("enginePauseReason")
                    .remove("waitingKind").remove("waitingJob")
                    .remove("waitingNumber").remove("waitingStage")
                    .remove("waitingSuggestedStart").remove("waitingSuggestedEnd")
                    .remove("waitingMessage").remove("waitingSuggestion")
                    .remove("waitingAt")
                    .remove("scanOrigin").remove("scanRequestedAt")
                    .remove("scanRequestId")
                    .remove("j1VerifyOnly").remove("j1ManualValidated")
                    .remove("j1ExpectedNext").remove("j1PendingVerify")
                    .remove("j1PendingStart").remove("j1PendingEnd")
                    .remove("j1IntentPhase").remove("j1BaselineNumbers")
                    .remove("j1RecreateRequested")
                    .remove("j2Current").remove("j2Index")
                    .remove("j2VmPackage").remove("j2EmailSubmitted")
                    .remove("j2PasswordSubmitted");
            if ((job == 1 || job == 2) && statusText != null
                    && !statusText.trim().isEmpty()) {
                e.putString("lastStatus" + job, statusText.trim());
            }
            if ((job == 1 || job == 2) && historyText != null
                    && !historyText.trim().isEmpty()) {
                List<String[]> rows = history();
                rows.add(0, new String[]{String.valueOf(job),
                        String.valueOf(now), historyText.trim()});
                while (rows.size() > MAX_HISTORY_ROWS) {
                    rows.remove(rows.size() - 1);
                }
                List<String> encoded = new ArrayList<>(rows.size());
                for (String[] row : rows) {
                    List<String> fields = new ArrayList<>(3);
                    fields.add(row[0]); fields.add(row[1]); fields.add(row[2]);
                    encoded.add(encodeList(fields));
                }
                e.putString("history", encodeList(encoded));
            }
            return e.commit() ? epoch : -1L;
        }
    }

    /**
     * Tandai sekali bila target yang dihentikan sebelum Klon belakangan
     * teramati ada. Snapshot kebenaran tetap disimpan pemanggil; ini hanya
     * log penyimpangan agar tidak terserap diam-diam menjadi saran +1.
     * Pemanggil wajib memegang LOCK.
     */
    private void noteStoppedTargetObservedLocked(TreeSet<Integer> observed) {
        if (prefs.getBoolean("stoppedTargetFlagged", false)
                || prefs.getBoolean("stoppedTargetAcknowledged", false)) return;
        // Pembuatan baru yang eksplisit atas target sama bukan penyimpangan.
        if (engineActive() && engineJob() == 1 && !job1VerifyOnly()
                && engineRunId() != stoppedRunId()) return;
        if (!CloneLogic.stoppedTargetObserved(stoppedTarget(), stoppedPhase(),
                observed)) return;
        String text = "Penyimpangan sesudah Berhenti: VMOSCloud"
                + stoppedTarget() + " teramati ada padahal run "
                + stoppedRunId() + " dihentikan sebelum Klon dari "
                + stoppedSource() + " (fase " + stoppedPhase()
                + ", epoch " + stoppedEpoch() + "). Snapshot tetap "
                + "kucatat apa adanya; periksa Clone App ya, anata.";
        SharedPreferences.Editor meta = prefs.edit()
                .putBoolean("stoppedTargetFlagged", true);
        appendLogLocked(text, meta);
    }

    /**
     * Bersihkan seluruh state mesin dalam satu commit. Dipakai Berhenti
     * dan rekonsiliasi state basi; snapshot clone/email/sandi tidak disentuh.
     */
    public void clearEngineState(int job, String statusText, String historyText) {
        synchronized (LOCK) {
            SharedPreferences.Editor e = prefs.edit()
                    .putBoolean("engineActive", false)
                    .putBoolean("enginePaused", false)
                    .putInt("engineJob", 0)
                    .putString("engineStage", "")
                    .putLong("engineUpdatedAt", System.currentTimeMillis())
                    .remove("enginePauseReason")
                    .remove("waitingKind").remove("waitingJob")
                    .remove("waitingNumber").remove("waitingStage")
                    .remove("waitingSuggestedStart").remove("waitingSuggestedEnd")
                    .remove("waitingMessage").remove("waitingSuggestion")
                    .remove("waitingAt")
                    .remove("scanOrigin").remove("scanRequestedAt")
                    .remove("scanRequestId")
                    .remove("j1VerifyOnly").remove("j1ManualValidated")
                    .remove("j1ExpectedNext").remove("j1PendingVerify")
                    .remove("j1PendingStart").remove("j1PendingEnd")
                    .remove("j1IntentPhase").remove("j1BaselineNumbers")
                    .remove("j1RecreateRequested")
                    .remove("j2Current").remove("j2Index")
                    .remove("j2VmPackage").remove("j2EmailSubmitted")
                    .remove("j2PasswordSubmitted");
            if ((job == 1 || job == 2) && statusText != null
                    && !statusText.trim().isEmpty()) {
                e.putString("lastStatus" + job, statusText.trim());
            }
            if ((job == 1 || job == 2) && historyText != null
                    && !historyText.trim().isEmpty()) {
                List<String[]> rows = history();
                rows.add(0, new String[]{String.valueOf(job),
                        String.valueOf(System.currentTimeMillis()),
                        historyText.trim()});
                while (rows.size() > MAX_HISTORY_ROWS) {
                    rows.remove(rows.size() - 1);
                }
                List<String> encoded = new ArrayList<>(rows.size());
                for (String[] row : rows) {
                    List<String> fields = new ArrayList<>(3);
                    fields.add(row[0]); fields.add(row[1]); fields.add(row[2]);
                    encoded.add(encodeList(fields));
                }
                e.putString("history", encodeList(encoded));
            }
            e.commit();
        }
    }

    /**
     * Simpan snapshot mesin secara atomik dengan commit() (stop/selesai
     * tidak boleh bangkit lagi sesudah proses mati). Idempoten: snapshot
     * yang sama persis tidak ditulis ulang.
     */
    public void saveEngine(boolean active, boolean paused, int job, String stage) {
        // Callback lama/onUnbind tidak boleh menghidupkan run tombstone,
        // termasuk state aktif warisan tanpa runId sesudah ada tombstone.
        if (active && (isRunTombstoned(engineRunId())
                || (engineRunId() <= 0 && stoppedRunId() > 0))) {
            active = false;
            paused = false;
            job = 0;
            stage = "";
        }
        String s = stage == null ? "" : stage;
        int j = active ? job : 0;
        boolean p = active && paused;
        if (!active) s = "";
        synchronized (LOCK) {
            if (engineActive() == active && enginePaused() == p
                    && engineJob() == j && engineStage().equals(s)) {
                return;
            }
            SharedPreferences.Editor e = prefs.edit()
                    .putBoolean("engineActive", active)
                    .putBoolean("enginePaused", p)
                    .putInt("engineJob", j)
                    .putString("engineStage", s)
                    .putLong("engineUpdatedAt", System.currentTimeMillis());
            if (!p) e.remove("enginePauseReason");
            e.commit();
        }
    }

    /** Simpan state hanya bila run pemanggil masih run aktif yang sah. */
    public boolean saveEngineForRun(long runId, long capturedEpoch,
                                    boolean active, boolean paused,
                                    int job, String stage) {
        synchronized (LOCK) {
            if (active && !CloneLogic.canPersistEngineRun(runId,
                    engineRunId(), stoppedRunId(), capturedEpoch,
                    stopEpoch())) {
                return false;
            }
            saveEngine(active, paused, job, stage);
            return true;
        }
    }

    // ------------------------------------------------------------------
    // Konteks menunggu keputusan pengguna (dipersist penuh)
    // ------------------------------------------------------------------

    public String waitingMessage() {
        return nz(prefs.getString("waitingMessage", ""));
    }

    public String waitingSuggestion() {
        return nz(prefs.getString("waitingSuggestion", ""));
    }

    /** Jenis menunggu, mis. "manual"/"skip"/"retry"/"generic"; "" bila tidak ada. */
    public String waitingKind() {
        return nz(prefs.getString("waitingKind", ""));
    }

    /** Pekerjaan yang menunggu: 0 tidak ada, 1, atau 2. */
    public int waitingJob() {
        return prefs.getInt("waitingJob", 0);
    }

    /** Nomor clone terkait (Pekerjaan 2), 0 bila tidak terkait. */
    public int waitingNumber() {
        return prefs.getInt("waitingNumber", 0);
    }

    /** Tahap mesin saat mulai menunggu; "" bila tidak dicatat. */
    public String waitingStage() {
        return nz(prefs.getString("waitingStage", ""));
    }

    /** Awal rentang saran (Pekerjaan 1 manual), 0 bila tidak ada saran rentang. */
    public int waitingSuggestedStart() {
        return prefs.getInt("waitingSuggestedStart", 0);
    }

    /** Akhir rentang saran (Pekerjaan 1 manual), 0 bila tidak ada saran rentang. */
    public int waitingSuggestedEnd() {
        return prefs.getInt("waitingSuggestedEnd", 0);
    }

    /** Epoch millis mulai menunggu, 0 bila tidak menunggu. */
    public long waitingAt() {
        return prefs.getLong("waitingAt", 0L);
    }

    public boolean hasWaiting() {
        return !waitingMessage().trim().isEmpty();
    }

    /**
     * Cara lama: hanya pesan + saran teks. Konteks lain dikosongkan karena
     * tidak diketahui pemanggil ini — pemulihan tidak boleh mewarisi jenis
     * menunggu lama yang sudah tidak relevan. Kode baru sebaiknya memakai
     * {@link #saveWaitingContext}.
     */
    public void setWaiting(String message, String suggestion) {
        saveWaitingContext("", 0, 0, "", 0, 0, message, suggestion);
    }

    /**
     * Simpan konteks menunggu lengkap secara atomik dengan commit(), agar
     * putus-nyambung aksesibilitas/proses tidak mengubah arti pilihan
     * pengguna (saran manual tetap saran, lewati nomor tetap lewati).
     */
    public void saveWaitingContext(String kind, int job, int number, String stage,
                                   int suggestedStart, int suggestedEnd,
                                   String message, String suggestion) {
        if (message != null && !message.trim().isEmpty()
                && (isRunTombstoned(engineRunId())
                    || (engineRunId() <= 0 && stoppedRunId() > 0))) return;
        prefs.edit()
                .putString("waitingKind", kind == null ? "" : kind)
                .putInt("waitingJob", job)
                .putInt("waitingNumber", number)
                .putString("waitingStage", stage == null ? "" : stage)
                .putInt("waitingSuggestedStart", suggestedStart)
                .putInt("waitingSuggestedEnd", suggestedEnd)
                .putString("waitingMessage", message == null ? "" : message)
                .putString("waitingSuggestion", suggestion == null ? "" : suggestion)
                .putLong("waitingAt", System.currentTimeMillis())
                .commit();
    }

    /** Hapus seluruh konteks menunggu (semua kunci) dengan commit(). */
    public void clearWaiting() {
        prefs.edit()
                .remove("waitingKind")
                .remove("waitingJob")
                .remove("waitingNumber")
                .remove("waitingStage")
                .remove("waitingSuggestedStart")
                .remove("waitingSuggestedEnd")
                .remove("waitingMessage")
                .remove("waitingSuggestion")
                .remove("waitingAt")
                .commit();
    }

    // Konteks mesin yang harus selamat dari putus-nyambung/proses mati.
    public void saveJob1Context(boolean verifyOnly, boolean manualValidated,
                                int expectedNext, int intentPhase) {
        saveJob1Context(verifyOnly, manualValidated, expectedNext,
                intentPhase, null, false);
    }

    /**
     * Baseline nomor sebelum Klon ikut dipersist agar verifikasi
     * sesudah Klon dapat membuktikan tambahan persis satu nomor target,
     * termasuk sesudah proses mati. Baseline tak diketahui dibedakan
     * dari baseline kosong yang sah (belum ada clone bernomor).
     */
    public void saveJob1Context(boolean verifyOnly, boolean manualValidated,
                                int expectedNext, int intentPhase,
                                TreeSet<Integer> baseline,
                                boolean baselineKnown) {
        saveJob1Context(verifyOnly, manualValidated, expectedNext,
                intentPhase, baseline, baselineKnown,
                job1RecreateRequested());
    }

    public void saveJob1Context(boolean verifyOnly, boolean manualValidated,
                                int expectedNext, int intentPhase,
                                TreeSet<Integer> baseline,
                                boolean baselineKnown,
                                boolean recreateRequested) {
        if (isRunTombstoned(engineRunId())) return;
        int phase = Math.max(0, Math.min(3, intentPhase));
        StringBuilder encoded = new StringBuilder();
        if (baselineKnown && baseline != null) {
            for (Integer n : baseline) {
                if (n == null || n < 1) continue;
                if (encoded.length() > 0) encoded.append(',');
                encoded.append(n.intValue());
            }
        }
        prefs.edit()
                .putBoolean("j1VerifyOnly", verifyOnly)
                .putBoolean("j1ManualValidated", manualValidated)
                .putInt("j1ExpectedNext", Math.max(0, expectedNext))
                .putInt("j1IntentPhase", phase)
                .putBoolean("j1PendingVerify", phase >= 3)
                .putString("j1BaselineNumbers",
                        baselineKnown ? encoded.toString() : null)
                .putBoolean("j1RecreateRequested", recreateRequested)
                .commit();
    }
    /** Rentang pilihan waiting yang belum divalidasi pindai segar. */
    public void saveJob1PendingRange(int start, int end) {
        if (isRunTombstoned(engineRunId())) return;
        prefs.edit().putInt("j1PendingStart", Math.max(0, start))
                .putInt("j1PendingEnd", Math.max(0, end)).commit();
    }
    public int job1PendingStart() { return prefs.getInt("j1PendingStart", 0); }
    public int job1PendingEnd() { return prefs.getInt("j1PendingEnd", 0); }

    public boolean job1VerifyOnly() { return prefs.getBoolean("j1VerifyOnly", false); }
    public boolean job1ManualValidated() { return prefs.getBoolean("j1ManualValidated", false); }
    public int job1ExpectedNext() { return prefs.getInt("j1ExpectedNext", 0); }
    public int job1IntentPhase() {
        int phase = prefs.getInt("j1IntentPhase", -1);
        if (phase >= 0) return Math.min(3, phase);
        // Migrasi 2.0.4: pending lama berarti Klon mungkin sudah terkirim.
        return prefs.getBoolean("j1PendingVerify", false) ? 3 : 0;
    }
    public boolean job1PendingVerify() { return job1IntentPhase() >= 3; }
    public boolean job1BaselineKnown() {
        return prefs.contains("j1BaselineNumbers")
                && prefs.getString("j1BaselineNumbers", null) != null;
    }
    /**
     * Permintaan Buat ulang hanya permintaan memeriksa bukti, bukan
     * izin menghapus fase Klon. Ia dipersist agar update/restore tidak
     * mengubahnya menjadi pembuatan tanpa pindai lengkap.
     */
    public boolean job1RecreateRequested() {
        return prefs.getBoolean("j1RecreateRequested", false);
    }

    public TreeSet<Integer> job1BaselineNumbers() {
        TreeSet<Integer> out = new TreeSet<>();
        String raw = prefs.getString("j1BaselineNumbers", null);
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(",")) {
            try {
                int n = Integer.parseInt(part.trim());
                if (n >= 1) out.add(n);
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    public void saveJob2Context(int current, int index, String vmPackage,
                                boolean emailSubmitted, boolean passwordSubmitted) {
        saveJob2Context(current, index, vmPackage, emailSubmitted,
                passwordSubmitted, job2ExactCloneProven());
    }

    public void saveJob2Context(int current, int index, String vmPackage,
                                boolean emailSubmitted, boolean passwordSubmitted,
                                boolean exactCloneProven) {
        saveJob2Context(current, index, vmPackage, emailSubmitted,
                passwordSubmitted, exactCloneProven,
                job2PasswordFilledByUs(), job2PasswordDispatchAccepted(),
                job2PasswordMaskedVerified());
    }

    /**
     * Konteks Pekerjaan 2 termasuk latch masked/dispatch kata sandi:
     * sesudah proses mati, latch ini membuktikan kata sandi sudah
     * terisi masked oleh kita sehingga kolom kosong sesudah MASUK
     * tidak memicu isi + MASUK kedua.
     */
    public void saveJob2Context(int current, int index, String vmPackage,
                                boolean emailSubmitted, boolean passwordSubmitted,
                                boolean exactCloneProven,
                                boolean passwordFilledByUs,
                                boolean passwordDispatchAccepted,
                                boolean passwordMaskedVerified) {
        if (isRunTombstoned(engineRunId())) return;
        prefs.edit()
                .putInt("j2Current", Math.max(0, current))
                .putInt("j2Index", Math.max(0, index))
                .putString("j2VmPackage", vmPackage == null ? "" : vmPackage)
                .putBoolean("j2EmailSubmitted", emailSubmitted)
                .putBoolean("j2PasswordSubmitted", passwordSubmitted)
                .putBoolean("j2ExactCloneProven", exactCloneProven)
                .putBoolean("j2PasswordFilledByUs", passwordFilledByUs)
                .putBoolean("j2PasswordDispatchAccepted",
                        passwordDispatchAccepted)
                .putBoolean("j2PasswordMaskedVerified",
                        passwordMaskedVerified)
                .commit();
    }
    public int job2Current() { return prefs.getInt("j2Current", 0); }
    public int job2Index() { return prefs.getInt("j2Index", 0); }
    public String job2VmPackage() { return nz(prefs.getString("j2VmPackage", "")); }
    public boolean job2EmailSubmitted() { return prefs.getBoolean("j2EmailSubmitted", false); }
    public boolean job2PasswordSubmitted() { return prefs.getBoolean("j2PasswordSubmitted", false); }
    public boolean job2ExactCloneProven() {
        return prefs.getBoolean("j2ExactCloneProven", false);
    }
    public boolean job2PasswordFilledByUs() {
        return prefs.getBoolean("j2PasswordFilledByUs", false);
    }
    public boolean job2PasswordDispatchAccepted() {
        return prefs.getBoolean("j2PasswordDispatchAccepted", false);
    }
    public boolean job2PasswordMaskedVerified() {
        return prefs.getBoolean("j2PasswordMaskedVerified", false);
    }

    /** Clipboard sensitif Tsuma masih perlu dibersihkan sesudah proses mati. */
    public boolean clipboardSensitivePending() {
        return prefs.getBoolean("clipboardSensitivePending", false);
    }

    public void setClipboardSensitivePending(boolean pending) {
        prefs.edit().putBoolean("clipboardSensitivePending", pending).commit();
    }

    /**
     * Hapus semua data lokal Tsuma 2 (kata sandi dihapus terpisah).
     * True hanya bila commit berhasil dan prefs terbukti kosong.
     */
    public boolean clearAllLocalData() {
        synchronized (LOCK) {
            boolean committed = prefs.edit().clear().commit();
            cachedLogRaw = null;
            cachedLogLines = null;
            return committed && prefs.getAll().isEmpty();
        }
    }

    // ------------------------------------------------------------------
    // Status terakhir per pekerjaan
    // ------------------------------------------------------------------

    public String lastStatus(int job) {
        if (job != 1 && job != 2) return "";
        return nz(prefs.getString("lastStatus" + job, ""));
    }

    public void setLastStatus(int job, String status) {
        if (job != 1 && job != 2) return;
        prefs.edit().putString("lastStatus" + job, status == null ? "" : status).apply();
    }

    // ------------------------------------------------------------------
    // Log (ring buffer terbatas, berstempel waktu)
    // ------------------------------------------------------------------

    /**
     * Tambah satu baris log berstempel [HH:mm:ss]. Jangan pernah memasukkan
     * kata sandi atau rahasia lain ke log. apply(): log rutin tidak perlu
     * memblokir thread menunggu disk.
     */
    public void addLog(String message) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) return;
        if (text.length() > MAX_LOG_LINE_CHARS) {
            text = text.substring(0, MAX_LOG_LINE_CHARS) + "…";
        }
        synchronized (LOCK) {
            long now = System.currentTimeMillis();
            if (!CloneLogic.shouldAppendLog(lastLogText, lastLogAt, text, now)) {
                return;
            }
            lastLogText = text;
            lastLogAt = now;
            appendLogLocked(text, prefs.edit());
        }
    }

    /**
     * Catat transisi aksesibilitas hanya bila keadaan benar-benar berubah
     * dan bukan pasangan putus/sambung singkat di luar pekerjaan.
     * Keadaan terakhir dipersist agar rebind proses/panel tidak mengarang
     * transisi baru. Putus di tengah pekerjaan selalu dicatat.
     */
    public void logConnectionTransition(boolean connected, boolean duringJob,
                                        String message) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) return;
        long now = System.currentTimeMillis();
        synchronized (LOCK) {
            int lastState = prefs.getInt("a11yLogState", -1);
            long lastAt = prefs.getLong("a11yLogStateAt", 0L);
            int suppressed = prefs.getInt("a11yLogSuppressed", 0);
            int decision = CloneLogic.connectionLogDecision(
                    lastState, lastAt, suppressed, connected, duringJob, now);
            int state = connected ? 1 : 0;
            boolean sameState = lastState == state;
            SharedPreferences.Editor meta = prefs.edit()
                    .putInt("a11yLogState", state)
                    .putLong("a11yLogStateAt", sameState ? lastAt : now);
            if (decision == CloneLogic.CONNECTION_LOG_SILENT) {
                if (!sameState && lastState >= 0) {
                    meta.putInt("a11yLogSuppressed", suppressed + 1);
                }
                meta.apply();
                return;
            }
            if (decision == CloneLogic.CONNECTION_LOG_WRITE_SUMMARY
                    && suppressed > 0) {
                text += " (+" + suppressed
                        + " transisi sambung/putus singkat diringkas)";
            }
            meta.putInt("a11yLogSuppressed", 0);
            appendLogLocked(text, meta);
        }
    }

    /** Tulis satu baris; pemanggil wajib memegang LOCK. */
    private void appendLogLocked(String text, SharedPreferences.Editor meta) {
        String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        List<String> lines = decodeList(prefs.getString("log", ""));
        lines.add("[" + stamp + "] " + text);
        while (lines.size() > MAX_LOG_LINES) lines.remove(0);
        String raw = encodeList(lines);
        meta.putString("log", raw).apply();
        cachedLogRaw = raw;
        cachedLogLines = lines;
    }

    /** Baris log dari yang terlama ke terbaru; tidak pernah null. */
    public List<String> logLines() {
        String raw = prefs.getString("log", "");
        synchronized (LOCK) {
            if (raw != null && raw == cachedLogRaw && cachedLogLines != null) {
                return new ArrayList<>(cachedLogLines);
            }
            List<String> lines = decodeList(raw);
            cachedLogRaw = raw;
            cachedLogLines = lines;
            return new ArrayList<>(lines);
        }
    }

    /** Seluruh log sebagai teks; "" bila kosong. */
    public String logText() {
        List<String> lines = logLines();
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    public void clearLog() {
        synchronized (LOCK) {
            prefs.edit().remove("log").apply();
            cachedLogRaw = null;
            cachedLogLines = null;
        }
    }

    // ------------------------------------------------------------------
    // Riwayat: baris [job, epochMillis, teks], terbaru di depan
    // ------------------------------------------------------------------

    public void addHistory(int job, String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) return;
        if (value.length() > MAX_HISTORY_TEXT_CHARS) {
            value = value.substring(0, MAX_HISTORY_TEXT_CHARS) + "…";
        }
        synchronized (LOCK) {
            List<String[]> rows = history();
            rows.add(0, new String[]{
                    String.valueOf(job),
                    String.valueOf(System.currentTimeMillis()),
                    value});
            while (rows.size() > MAX_HISTORY_ROWS) rows.remove(rows.size() - 1);
            List<String> encoded = new ArrayList<>(rows.size());
            for (String[] row : rows) {
                List<String> fields = new ArrayList<>(3);
                fields.add(row[0]);
                fields.add(row[1]);
                fields.add(row[2]);
                encoded.add(encodeList(fields));
            }
            // Riwayat adalah catatan selesai/dihentikan: commit agar tidak hilang.
            prefs.edit().putString("history", encodeList(encoded)).commit();
        }
    }

    /** Riwayat terbaru di depan; tiap baris [job, epochMillis, teks]. Tidak pernah null. */
    public List<String[]> history() {
        List<String> encoded = decodeList(prefs.getString("history", ""));
        List<String[]> rows = new ArrayList<>(encoded.size());
        for (String entry : encoded) {
            List<String> fields = decodeList(entry);
            if (fields.size() < 3) continue;
            rows.add(new String[]{fields.get(0), fields.get(1), fields.get(2)});
        }
        return rows;
    }

    // ------------------------------------------------------------------
    // Catatan pengguna
    // ------------------------------------------------------------------

    /** Catatan dari yang terlama ke terbaru; tidak pernah null. */
    public List<String> notes() {
        return decodeList(prefs.getString("notes", ""));
    }

    public void addNote(String text) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) return;
        synchronized (LOCK) {
            List<String> notes = notes();
            notes.add(value);
            while (notes.size() > MAX_NOTES) notes.remove(0);
            prefs.edit().putString("notes", encodeList(notes)).apply();
        }
    }

    /** Hapus catatan pada indeks tampilan; indeks di luar rentang diabaikan. */
    public void deleteNote(int index) {
        synchronized (LOCK) {
            List<String> notes = notes();
            if (index < 0 || index >= notes.size()) return;
            notes.remove(index);
            prefs.edit().putString("notes", encodeList(notes)).apply();
        }
    }

    // ------------------------------------------------------------------
    // Aksesibilitas terikat (cermin terakhir; bisa basi sesudah proses mati,
    // jadi UI tetap harus menggabungkannya dengan keadaan sistem)
    // ------------------------------------------------------------------

    public void setA11yBound(boolean bound) {
        if (prefs.getBoolean("a11yBound", false) == bound
                && prefs.contains("a11yBound")) return;
        prefs.edit()
                .putBoolean("a11yBound", bound)
                .putLong("a11yBoundAt", System.currentTimeMillis())
                .apply();
    }

    public boolean a11yBound() {
        return prefs.getBoolean("a11yBound", false);
    }

    /** Epoch millis perubahan a11yBound terakhir, 0 bila belum pernah. */
    public long a11yBoundAt() {
        return prefs.getLong("a11yBoundAt", 0L);
    }

    // ------------------------------------------------------------------
    // Helper format
    // ------------------------------------------------------------------

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static int clamp(int value, int lo, int hi) {
        return Math.max(lo, Math.min(hi, value));
    }

    private static TreeSet<Integer> cleanNumbers(Collection<Integer> numbers) {
        TreeSet<Integer> clean = new TreeSet<>();
        if (numbers != null) {
            for (Integer n : numbers) {
                if (n != null && n > 0) clean.add(n);
            }
        }
        return clean;
    }

    private static String joinNumbers(TreeSet<Integer> numbers) {
        StringBuilder sb = new StringBuilder();
        for (Integer n : numbers) {
            if (sb.length() > 0) sb.append(',');
            sb.append(n.intValue());
        }
        return sb.toString();
    }

    private static TreeSet<Integer> parseNumbers(String raw) {
        TreeSet<Integer> out = new TreeSet<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(",")) {
            try {
                int n = Integer.parseInt(part.trim());
                if (n > 0) out.add(n);
            } catch (NumberFormatException ignored) {
                // Lewati potongan rusak; sisa daftar tetap terbaca.
            }
        }
        return out;
    }

    /**
     * Format daftar teks: tiap butir ditulis "&lt;panjang&gt;:&lt;teks&gt;"
     * berurutan. Aman untuk newline, titik dua, dan pemisah apa pun di teks.
     */
    private static String encodeList(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (String item : items) {
            String value = item == null ? "" : item;
            sb.append(value.length()).append(':').append(value);
        }
        return sb.toString();
    }

    /** Kebalikan encodeList; data rusak berhenti di butir terakhir yang utuh. */
    private static List<String> decodeList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        int i = 0;
        int len = raw.length();
        while (i < len) {
            int colon = raw.indexOf(':', i);
            if (colon < 0) break;
            int itemLen;
            try {
                itemLen = Integer.parseInt(raw.substring(i, colon));
            } catch (NumberFormatException e) {
                break;
            }
            int start = colon + 1;
            if (itemLen < 0 || start + itemLen > len) break;
            out.add(raw.substring(start, start + itemLen));
            i = start + itemLen;
        }
        return out;
    }
}
