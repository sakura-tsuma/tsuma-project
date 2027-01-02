package id.tsuma.assistant2;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Logika murni nomor clone VMOSCloud dan email Pekerjaan 2.
 * Tanpa Android API agar bisa diuji unit test JVM.
 *
 * Keputusan yang dikunci di sini:
 * - Nomor bolong hanya dicatat, tidak diisi diam-diam; clone berikutnya
 *   selalu tertinggi + 1 (penomoran ditentukan Clone App sendiri).
 * - Target manual hanya aman bila mulai persis di tertinggi + 1, karena
 *   hanya rentang itulah yang bisa dibuat tanpa menciptakan clone ekstra
 *   di luar jumlah yang diminta. Bila tidak aman, validasi berhenti dan
 *   meminta keputusan; saran (bila ada) selalu mulai di tertinggi + 1 dan
 *   menjaga jumlah target persis sama, tidak pernah memperluas rentang.
 */
public final class CloneLogic {

    /** Batas tertinggi nomor clone yang dibuat otomatis/manual. */
    public static final int AUTO_MAX = 40;

    private static final String BASIC_LABEL = "VMOSCloud";

    private CloneLogic() {
    }

    /** Hasil validasi target manual; suggestedStart/End = -1 bila tidak ada saran. */
    public static final class ManualCheck {
        public final boolean ok;
        public final String message;
        public final int suggestedStart;
        public final int suggestedEnd;
        /** Nomor tertinggi yang sudah ada saat validasi (0 bila belum ada). */
        public final int highest;
        /** Jumlah target yang diminta (0 bila urutan rentang tidak masuk akal). */
        public final int targetCount;

        public ManualCheck(boolean ok, String message,
                           int suggestedStart, int suggestedEnd) {
            this(ok, message, suggestedStart, suggestedEnd, 0, 0);
        }

        public ManualCheck(boolean ok, String message,
                           int suggestedStart, int suggestedEnd,
                           int highest, int targetCount) {
            this.ok = ok;
            this.message = message == null ? "" : message;
            this.suggestedStart = suggestedStart;
            this.suggestedEnd = suggestedEnd;
            this.highest = highest;
            this.targetCount = targetCount;
        }
    }

    // ------------------------------------------------------------ nomor clone

    /** Salinan bersih: buang null dan nomor < 1; input tidak diubah. */
    private static TreeSet<Integer> clean(TreeSet<Integer> numbers) {
        TreeSet<Integer> out = new TreeSet<>();
        if (numbers != null) {
            for (Integer n : numbers) {
                if (n != null && n >= 1) out.add(n);
            }
        }
        return out;
    }

    /** Nomor tertinggi yang sudah ada, atau 0 bila belum ada. */
    public static int highest(TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = clean(numbers);
        return clean.isEmpty() ? 0 : clean.last();
    }

    /**
     * Nomor berikutnya yang akan dibuat Clone App: tertinggi + 1.
     * Bolong di bawah tertinggi tidak diisi; bisa melebihi AUTO_MAX
     * (artinya sudah penuh) dan pemanggil wajib memeriksanya.
     */
    public static int nextNumber(TreeSet<Integer> numbers) {
        return highest(numbers) + 1;
    }

    /**
     * Nomor bolong di antara 1 dan tertinggi (dibatasi AUTO_MAX),
     * untuk dicatat/ditampilkan jujur — bukan untuk diisi diam-diam.
     */
    public static TreeSet<Integer> gaps(TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = clean(numbers);
        TreeSet<Integer> out = new TreeSet<>();
        int top = Math.min(highest(clean), AUTO_MAX);
        for (int n = 1; n <= top; n++) {
            if (!clean.contains(n)) out.add(n);
        }
        return out;
    }

    /**
     * Nomor yang status Pekerjaan 2-nya wajib direset karena
     * incarnation clone-nya berubah: hilang dari inventory
     * otoritatif (dihapus) atau muncul lagi sesudah tercatat tidak
     * ada (dibuat ulang/manual addition/sole addition Pekerjaan 1).
     * Status Selesai/Dikerjakan/Menunggu dan bukti done-email milik
     * clone lama tidak boleh diwarisi clone murni bernomor sama.
     * Nomor yang tetap ada pada kedua inventory tidak disentuh, dan
     * snapshot sebelum yang belum dikenal (belum pernah pindai
     * lengkap) bukan bukti ketiadaan, jadi tidak mereset apa pun.
     */
    public static TreeSet<Integer> job2ResetNumbers(
            TreeSet<Integer> before, TreeSet<Integer> after,
            boolean beforeKnown) {
        TreeSet<Integer> out = new TreeSet<>();
        if (!beforeKnown) return out;
        TreeSet<Integer> oldSet = clean(before);
        TreeSet<Integer> newSet = clean(after);
        for (Integer n : oldSet) if (!newSet.contains(n)) out.add(n);
        for (Integer n : newSet) if (!oldSet.contains(n)) out.add(n);
        return out;
    }

    /** Status antrean sesaat; basi bila mesin Pekerjaan 2 tidak aktif. */
    public static boolean job2TransientStatus(String status) {
        return "Menunggu giliran".equals(status)
                || "Dikerjakan".equals(status);
    }

    /** Teks rentang ringkas, mis. "1–3, 5, 7–9"; kosong -> "belum ada nomor". */
    public static String rangeText(TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = clean(numbers);
        if (clean.isEmpty()) return "belum ada nomor";
        StringBuilder sb = new StringBuilder();
        int runStart = -1;
        int prev = -1;
        for (int n : clean) {
            if (runStart < 0) {
                runStart = n;
            } else if (n != prev + 1) {
                appendRun(sb, runStart, prev);
                runStart = n;
            }
            prev = n;
        }
        appendRun(sb, runStart, prev);
        return sb.toString();
    }

    private static void appendRun(StringBuilder sb, int start, int end) {
        if (sb.length() > 0) sb.append(", ");
        sb.append(start);
        if (end > start) sb.append('–').append(end);
    }

    /**
     * Kelanjutan rentang manual yang sudah divalidasi/dikerjakan sebagian.
     * Return 0 bila seluruh rentang sudah ada, nomor berikutnya bila
     * start..tertinggi berurutan lengkap dan tertinggi masih di dalam
     * rentang, atau -1 bila keadaan tidak aman untuk dilanjutkan.
     */
    public static int manualContinuation(TreeSet<Integer> existing, int start, int end) {
        if (start < 1 || end < start || end > AUTO_MAX) return -1;
        TreeSet<Integer> clean = clean(existing);
        boolean all = true;
        for (int n = start; n <= end; n++) if (!clean.contains(n)) { all = false; break; }
        if (all) return 0;
        int highest = highest(clean);
        if (highest < start - 1 || highest >= end) return -1;
        for (int n = start; n <= highest; n++) if (!clean.contains(n)) return -1;
        return highest + 1;
    }

    // ------------------------------------------------------------ label clone

    /** Label basic persis "VMOSCloud" (spasi tepi diabaikan). */
    public static boolean isBasicLabel(String label) {
        return label != null && BASIC_LABEL.equals(label.trim());
    }

    /**
     * Nomor dari label persis "VMOSCloud<angka>", atau null bila bukan.
     * Substring tidak diterima ("xVMOSCloud3", "VMOSCloud3x", "VMOSCloud 3"),
     * begitu pula angka nol di depan ("VMOSCloud03") dan "VMOSCloud0",
     * agar VMOSCloud1 tidak pernah tertukar dengan VMOSCloud10.
     * Nomor di atas AUTO_MAX tetap dikembalikan apa adanya supaya keadaan
     * sebenarnya tercatat jujur; batas target urusan pemanggil/validasi.
     */
    public static Integer parseCloneNumber(String label) {
        if (label == null) return null;
        String s = label.trim();
        if (!s.startsWith(BASIC_LABEL)) return null;
        String digits = s.substring(BASIC_LABEL.length());
        if (digits.isEmpty() || digits.length() > 9) return null;
        if (digits.charAt(0) == '0') return null;
        for (int i = 0; i < digits.length(); i++) {
            char ch = digits.charAt(i);
            if (ch < '0' || ch > '9') return null;
        }
        return Integer.valueOf(digits);
    }

    // ------------------------------------------------------------ manual

    /**
     * Validasi target manual terhadap nomor yang sudah ada.
     *
     * Semantik aman (jumlah target dijaga persis, tidak ada clone ekstra
     * yang dibuat diam-diam):
     * - Rentang harus 1..AUTO_MAX dan start <= end.
     * - Aman (ok) hanya bila start == tertinggi + 1: rentang persis itulah
     *   yang akan dibuat Clone App berurutan.
     * - start melompat di atas tertinggi + 1: tidak ok, karena mencapai
     *   start memaksa membuat nomor di antaranya lebih dulu (ekstra di
     *   luar jumlah diminta). Saran: jumlah sama mulai tertinggi + 1
     *   (pada kasus lompat saran ini memang di bawah start yang diminta,
     *   sebab itulah nomor berikutnya yang benar-benar bisa dibuat;
     *   pesan menjelaskannya dan keputusan tetap di tangan pengguna).
     * - start <= tertinggi: tidak ok. Nomor target yang sudah ada tidak
     *   dibuat ulang, dan yang bolong di bawah tertinggi hanya dicatat,
     *   tidak diisi diam-diam. Saran: jumlah sama mulai tertinggi + 1
     *   bila masih muat sampai AUTO_MAX; bila tidak muat, tanpa saran.
     * - Saran tidak pernah memperluas/mengurangi jumlah target.
     */
    public static ManualCheck validateManual(TreeSet<Integer> existing,
                                             int start, int end) {
        TreeSet<Integer> clean = clean(existing);
        int highest = highest(clean);

        if (start > end) {
            return new ManualCheck(false,
                    "Rentangnya terbalik, anata: dari nomor " + start
                            + " sampai nomor " + end
                            + ". Perbaiki urutannya dulu ya, aku tidak "
                            + "membuat apa pun sebelum jelas.",
                    -1, -1, highest, 0);
        }
        int count = end - start + 1;
        if (start < 1 || end > AUTO_MAX) {
            return new ManualCheck(false,
                    "Rentang " + start + "–" + end + " di luar batas 1–"
                            + AUTO_MAX + ", anata. Aku hanya bisa membuat "
                            + "sampai VMOSCloud" + AUTO_MAX + ".",
                    -1, -1, highest, count);
        }

        if (start == highest + 1) {
            return new ManualCheck(true,
                    "Rentang ini aman, anata: berikutnya memang VMOSCloud"
                            + start + ", jadi kubuatkan " + count
                            + " clone persis seperti permintaanmu.",
                    start, end, highest, count);
        }

        int sugStart = highest + 1;
        int sugEnd = highest + count;
        boolean hasSuggestion = sugEnd <= AUTO_MAX;
        int sStart = hasSuggestion ? sugStart : -1;
        int sEnd = hasSuggestion ? sugEnd : -1;

        if (start > highest + 1) {
            // Melompat: nomor di antara tertinggi+1..start-1 terpaksa
            // dibuat lebih dulu oleh Clone App — itu clone ekstra.
            TreeSet<Integer> skipped = new TreeSet<>();
            for (int n = highest + 1; n < start; n++) skipped.add(n);
            return new ManualCheck(false,
                    "Belum bisa persis begitu, anata. Tertinggi sekarang "
                            + (highest == 0 ? "belum ada nomor"
                                    : "VMOSCloud" + highest)
                            + ", jadi berikutnya VMOSCloud" + (highest + 1)
                            + ". VMOSCloud" + start + " tidak bisa dibuat "
                            + "tanpa membuat nomor " + rangeText(skipped)
                            + " lebih dulu, dan itu clone ekstra di luar "
                            + count + " target yang kamu minta. Aku berhenti "
                            + "dan tidak membuat apa pun diam-diam; pilih "
                            + "saranku (jumlahnya sama) atau ubah rentangnya ya.",
                    sStart, sEnd, highest, count);
        }

        // start <= tertinggi: sebagian/seluruh target sudah ada atau bolong.
        TreeSet<Integer> alreadyThere = new TreeSet<>();
        TreeSet<Integer> missing = new TreeSet<>();
        for (int n = start; n <= end; n++) {
            if (clean.contains(n)) alreadyThere.add(n);
            else missing.add(n);
        }
        StringBuilder msg = new StringBuilder();
        if (missing.isEmpty()) {
            msg.append("Nomor ").append(rangeText(alreadyThere))
                    .append(" sudah ada semua, anata, jadi tidak ada yang "
                            + "perlu kubuat dari rentang ").append(start)
                    .append("–").append(end).append(".");
        } else if (alreadyThere.isEmpty()) {
            msg.append("Nomor ").append(rangeText(missing))
                    .append(" itu bolong di bawah tertinggi VMOSCloud")
                    .append(highest)
                    .append(", anata. Bolong hanya kucatat, tidak kuisi "
                            + "diam-diam, dan berikutnya tetap VMOSCloud")
                    .append(highest + 1).append(".");
        } else {
            msg.append("Rentang ").append(start).append("–").append(end)
                    .append(" tidak bisa kubuat persis, anata: nomor ")
                    .append(rangeText(alreadyThere))
                    .append(" sudah ada, dan nomor ")
                    .append(rangeText(missing))
                    .append(" bolong/belum ada. Bolong di bawah tertinggi "
                            + "VMOSCloud").append(highest)
                    .append(" hanya kucatat, tidak kuisi diam-diam.");
        }
        if (hasSuggestion) {
            msg.append(" Kalau mau tetap membuat ").append(count)
                    .append(" clone, saranku mulai dari VMOSCloud")
                    .append(sugStart).append(" (jumlahnya sama persis).");
        } else {
            msg.append(" Tidak ada saran jumlah sama yang muat, karena "
                    + "berikutnya VMOSCloud").append(highest + 1)
                    .append(" dan batasnya ").append(AUTO_MAX).append(".");
        }
        msg.append(" Aku tidak membuat apa pun sebelum kamu memutuskan.");
        return new ManualCheck(false, msg.toString(),
                sStart, sEnd, highest, count);
    }

    /** Jumlah target rentang sah; 0 bila rentang tidak masuk akal. */
    public static int job1RangeCount(int start, int end) {
        return start >= 1 && end >= start && end <= AUTO_MAX
                ? end - start + 1 : 0;
    }

    /** Label Mulai selalu menyebut mode, rentang persis, dan jumlah. */
    public static String job1StartLabel(boolean manual, int start, int end) {
        int count = job1RangeCount(start, end);
        return "妻 Mulai " + (manual ? "manual " : "otomatis ")
                + start + "–" + end + " (" + count + " clone), anata";
    }

    /** Rentang lebih dari satu clone wajib konfirmasi eksplisit. */
    public static boolean job1StartNeedsConfirmation(int start, int end) {
        return job1RangeCount(start, end) > 1;
    }

    /**
     * Saran satu clone berikutnya dari snapshot terbukti. Return null
     * bila snapshot belum diketahui atau sudah penuh; saran lama tidak
     * boleh diterapkan membabi buta sesudah snapshot berubah.
     */
    public static int suggestedSingleNext(TreeSet<Integer> existing,
                                          boolean recordKnown) {
        if (!recordKnown) return -1;
        int next = nextNumber(existing);
        return next <= AUTO_MAX ? next : -1;
    }

    /** Saran hanya masih segar bila snapshot kini memberi saran sama. */
    public static boolean suggestionStillFresh(TreeSet<Integer> existing,
                                               boolean recordKnown,
                                               int suggestedStart,
                                               int suggestedEnd) {
        if (!recordKnown || suggestedStart < 1
                || suggestedEnd < suggestedStart
                || suggestedEnd > AUTO_MAX) return false;
        ManualCheck check = validateManual(existing,
                suggestedStart, suggestedEnd);
        return check.ok;
    }

    /**
     * Saran rentang mode-aware, dikembalikan sebagai {start,end} atau null.
     * Manual menjaga jumlah; otomatis menjaga Sampai pilihan user dan
     * tidak pernah memperluasnya. Rentang valid multi tidak ditawari
     * saran tunggal yang dapat mengecilkan intent diam-diam.
     */
    public static int[] suggestedJob1Range(boolean manual,
                                           TreeSet<Integer> existing,
                                           boolean recordKnown,
                                           int start, int end) {
        if (!recordKnown || job1RangeCount(start, end) <= 0) return null;
        ManualCheck check = validateManual(existing, start, end);
        int next = nextNumber(existing);
        if (check.ok) {
            return start == end && start == next
                    ? new int[]{start, end} : null;
        }
        if (manual) {
            return check.suggestedStart >= 1
                    ? new int[]{check.suggestedStart, check.suggestedEnd}
                    : null;
        }
        if (next > AUTO_MAX) return null;
        return next <= end ? new int[]{next, end} : new int[]{next, next};
    }

    /** Saran hanya dari pindai penuh segar, selaras gerbang Job 2. */
    public static boolean suggestionSnapshotFresh(boolean recordKnown,
                                                  long checkedAt,
                                                  long now) {
        return recordKnown && checkedAt > 0 && now >= checkedAt
                && now - checkedAt <= 30L * 60L * 1000L;
    }

    /**
     * Target berikutnya dalam rentang exact sesudah pindai lengkap:
     * 0 selesai tepat di Sampai, -1 tidak aman, selain itu nomor target.
     * Dipakai manual dan otomatis agar keduanya berhenti persis di end.
     */
    public static int job1Continuation(TreeSet<Integer> existing,
                                       int start, int end) {
        return manualContinuation(existing, start, end);
    }

    /**
     * Resume rentang sesudah scan lengkap. Cloud 2.0.67:
     * union basic+1-23 lengkap atas/bawah, tetapi rentang
     * manual 23-24 yang dibuka ulang saat 23 sudah ada masuk
     * waiting manual karena validasi awal menuntut
     * start == tertinggi+1. Itu bukan keadaan parsial:
     * start..tertinggi kontinu di dalam rentang dan target
     * berikutnya persis tertinggi+1 <= Sampai, jadi resume
     * tanpa membuat ulang start dan tanpa clone ekstra.
     * Lompat/bolong/tertinggi melewati Sampai tetap waiting.
     */
    public static boolean job1RangeResumeAllowed(
            TreeSet<Integer> existing, int start, int end) {
        return job1Continuation(existing, start, end) > 0;
    }

    /**
     * Transisi scan lengkap wajib diteruskan ke keputusan
     * engine pada tick berikutnya. Waiting lama yang sudah
     * dipilih user untuk Periksa ulang tidak boleh hidup lagi
     * hanya karena panel lease dipulihkan; scan parsial tetap
     * waiting dan tidak memakai jalur ini.
     */
    public static boolean cloneScanCompleteResumeAllowed(
            boolean scanComplete, boolean running,
            boolean paused) {
        return scanComplete && running && !paused;
    }

    /**
     * Pindai hanya boleh menimpa snapshot bersama bila grid Clone App
     * terbukti, bukan sekadar header/tab lain yang stabil. Bukti kuat:
     * tombol Tambah clone valid + (basic/nomor) + (nomor/search).
     * Grid kosong sah bila basic + Tambah + search terlihat.
     */
    public static boolean scanGridProven(boolean basicSeen,
                                         boolean numberedSeen,
                                         boolean addCloneSeen,
                                         boolean searchSeen) {
        return scanGridProven(basicSeen, numberedSeen, addCloneSeen,
                searchSeen, false);
    }

    /**
     * Bukti grid yang sama untuk snapshot cloud tanpa node pencarian/tab:
     * struktur GridView scrollable + FAB buat clone yang terbukti dapat
     * menggantikan label Tambah/pencarian. Jumlah clone tidak ikut
     * menentukan; basic saja, satu, beberapa, dan banyak memakai bukti
     * struktur yang sama, sedangkan perjalanan scan tetap wajib lengkap.
     */
    public static boolean scanGridProven(boolean basicSeen,
                                         boolean numberedSeen,
                                         boolean addCloneSeen,
                                         boolean searchSeen,
                                         boolean structuralGridSeen) {
        return (basicSeen || numberedSeen)
                && ((addCloneSeen && (numberedSeen || searchSeen))
                        || structuralGridSeen);
    }

    private static boolean resourceIdEndsWith(String resId, String name) {
        if (resId == null || name == null) return false;
        String id = resId.trim();
        return id.equals(name) || id.endsWith("/" + name)
                || id.endsWith(":" + name);
    }

    /**
     * Node grid scrollable Clone App dari id/kelas/geometri, bukan dari
     * jumlah label di dalamnya. Bukti cloud: GridView
     * {@code com.pengyou.cloneapp:id/recyclerView}, scrollable,
     * [0,150][720,1098] pada layar 720×1280.
     */
    public static boolean cloneScrollableGridEvidence(
            String resId, String className, boolean scrollable,
            int left, int top, int right, int bottom,
            int screenW, int screenH) {
        if (!scrollable || screenW <= 0 || screenH <= 0
                || right <= left || bottom <= top
                || !resourceIdEndsWith(resId, "recyclerView")) {
            return false;
        }
        String cls = className == null ? "" : className;
        if (!cls.endsWith("GridView") && !cls.endsWith("RecyclerView")) {
            return false;
        }
        return right - left >= screenW * 0.55f
                && bottom - top >= screenH * 0.35f
                && top <= screenH * 0.30f
                && bottom >= screenH * 0.60f
                && left <= screenW * 0.20f
                && right >= screenW * 0.80f;
    }

    /**
     * Kandidat scroll semantik grid. Node exact (id recyclerView +
     * kelas grid + scrollable + geometri grid) tetap kandidat walau
     * {@code isVisibleToUser} false karena panel waiting/scan raksasa
     * menutupinya, dan walau daftar aksi tidak mengekspos scroll:
     * {@code performAction} pada node scrollable exact adalah bukti
     * dispatch-nya. Kandidat cadangan identitas grid tetap wajib
     * terlihat dan benar-benar mengekspos aksi yang diminta, agar
     * scrollable sembarangan tidak pernah dipakai.
     */
    public static boolean cloneSemanticGridCandidate(
            boolean exactGrid, boolean gridIdentity, boolean visible,
            boolean scrollable, boolean hasRequestedAction) {
        if (exactGrid) return scrollable || hasRequestedAction;
        return gridIdentity && visible && hasRequestedAction;
    }

    /**
     * FAB buat clone dari id eksplisit {@code iv_btn_create}, kelas,
     * clickable, dan geometri kanan grid. Id {@code iv_btn_game} di
     * bawahnya bukan tombol tambah dan selalu ditolak oleh pencocokan
     * id exact ini. Label/desc tidak diwajibkan karena snapshot cloud
     * exact tidak mengekspos desc Tambah clone.
     */
    public static boolean cloneCreateFabEvidence(
            String resId, String className, boolean clickable,
            int left, int top, int right, int bottom,
            int screenW, int screenH, float density) {
        if (!clickable || screenW <= 0 || screenH <= 0
                || right <= left || bottom <= top
                || !resourceIdEndsWith(resId, "iv_btn_create")) {
            return false;
        }
        String cls = className == null ? "" : className;
        if (!cls.endsWith("ImageView") && !cls.endsWith("ImageButton")) {
            return false;
        }
        float d = density <= 0f ? 1f : density;
        int w = right - left;
        int h = bottom - top;
        int cx = (left + right) / 2;
        int cy = (top + bottom) / 2;
        return w >= 40f * d && w <= 84f * d
                && h >= 40f * d && h <= 84f * d
                && Math.abs(w - h) <= 20f * d
                && cx >= screenW * 0.62f && cx <= screenW * 0.96f
                && cy >= screenH * 0.45f && cy <= screenH * 0.92f
                && bottom <= screenH * 0.95f;
    }

    /**
     * Struktur grid umum: GridView scrollable + FAB buat clone, bersama
     * basic atau label nomor exact, tanpa tab salah/Pusat permainan.
     * Ini bukti halaman grid untuk semua jumlah clone, bukan bukti
     * posisi atas/bawah dan bukan izin membuat clone dari scan parsial.
     */
    public static boolean cloneGridStructureEvidence(
            boolean basicVisible, int distinctNumbered,
            boolean scrollableGrid, boolean createFab,
            boolean wrongTabSelected, boolean gameCenter) {
        return !wrongTabSelected && !gameCenter
                && scrollableGrid && createFab
                && (basicVisible || distinctNumbered >= 1);
    }

    /**
     * Bukti atas struktural: judul Clone App, sel Alat dan basic sebaris
     * pertama, GridView scrollable, dan FAB buat clone terlihat dalam
     * satu snapshot. Basic/Alat yang sebaris membuktikan baris pertama
     * grid terlihat; aturan ini sama untuk basic saja sampai clone
     * sebanyak apa pun dan tidak menanam angka inventory tertentu.
     */
    public static boolean cloneStructuralTopProof(
            boolean cloneTitle, boolean basicToolsFirstRow,
            boolean scrollableGrid, boolean createFab,
            boolean wrongTabSelected, boolean gameCenter) {
        return cloneTitle && basicToolsFirstRow && scrollableGrid
                && createFab && !wrongTabSelected && !gameCenter;
    }

    /**
     * Label pencarian Clone App yang terbukti di cloud adalah teks
     * singkat “Cari”, bukan “Cari aplikasi”. Pencocokan tetap exact
     * (text/desc/hint) agar kata pencarian di isi halaman lain tidak
     * menjadi bukti grid; pemanggil juga membatasi node ke area atas
     * package Clone App.
     */
    public static boolean cloneSearchLabel(String text, String desc,
                                           String hint) {
        return isCloneSearchText(text) || isCloneSearchText(desc)
                || isCloneSearchText(hint);
    }

    private static boolean isCloneSearchText(String value) {
        if (value == null) return false;
        String v = value.trim();
        return v.equalsIgnoreCase("Cari")
                || v.equalsIgnoreCase("Search")
                || v.equalsIgnoreCase("Cari aplikasi")
                || v.equalsIgnoreCase("Search apps");
    }

    /**
     * Bukti posisi atas grid harus terlihat dalam satu snapshot yang
     * sama: basic, pencarian, dan Tambah clone. Union dari beberapa
     * jendela tergulir (mis. basic pernah terlihat, lalu nomor 3–16)
     * bukan bukti bahwa pindai pernah mencapai atas.
     */
    public static boolean cloneScanTopProof(boolean basicVisible,
                                            boolean searchVisible,
                                            boolean addCloneVisible) {
        return cloneScanTopProof(basicVisible, searchVisible,
                addCloneVisible, false);
    }

    /**
     * Bukti atas yang sama, tetapi konteks tab Clone yang terbukti
     * (trio Clone/Temukan/Saya atau Clone terpilih, tanpa tab lain
     * terpilih/Pusat permainan) dapat menggantikan FAB Tambah clone
     * yang sesaat tidak terekspos/tervalidasi pada snapshot atas.
     * Ini hanya bukti posisi atas: pindai tetap wajib turun melalui
     * jendela kontinu, membuktikan bawah, dan kembali ke atas sebelum
     * hasilnya boleh menjadi inventory/baseline/keputusan Klon.
     */
    public static boolean cloneScanTopProof(boolean basicVisible,
                                            boolean searchVisible,
                                            boolean addCloneVisible,
                                            boolean cloneTabContext) {
        return cloneScanTopProof(basicVisible, searchVisible,
                addCloneVisible, cloneTabContext, false);
    }

    /**
     * Bukti atas dapat berasal dari varian pencarian/tab atau dari
     * struktur grid exact cloud. Snapshot exact basic+1–14 tidak punya
     * node Cari/tab dan FAB-nya tidak berdesc Tambah clone, tetapi
     * judul + Alat/basic sebaris pertama + GridView scrollable + FAB
     * {@code iv_btn_create} membuktikan posisi atas secara umum.
     */
    public static boolean cloneScanTopProof(boolean basicVisible,
                                            boolean searchVisible,
                                            boolean addCloneVisible,
                                            boolean cloneTabContext,
                                            boolean structuralTopProof) {
        return basicVisible && ((searchVisible
                && (addCloneVisible || cloneTabContext))
                || structuralTopProof);
    }

    /**
     * Jangkar atas sejati (cloud 2.0.63): node basic tetap
     * terekspos di tree saat grid di jendela bawah 11-23 dan
     * konteks Cari/FAB/tab selalu ada, sehingga basicVisible +
     * konteks mengjangkar fase 0 di bawah lalu fase 1 berputar
     * no-new dengan union parsial. Basic hanya bukti atas bila
     * labelnya benar-benar terkumpul di signature jendela ini
     * dan bounds-nya sebaris pertama dengan label nomor
     * teratas jendela (atau dekat tepi atas grid bila belum ada
     * nomor). Node basic basi di luar/atas grid ditolak.
     */
    public static boolean cloneBasicFirstRowProof(
            boolean basicCollected, int basicTop, int basicBottom,
            int gridTop, int minNumberedTop) {
        if (!basicCollected || basicBottom <= basicTop) return false;
        if (basicTop < gridTop - 72) return false;
        if (minNumberedTop >= 0) {
            return Math.abs(basicTop - minNumberedTop) <= 72;
        }
        return basicTop - gridTop <= 260;
    }

    // Terminal fase turun sesudah semua metode berbeda habis
    // pada jendela yang sama: tidak ada siklus mask-reset.
    public static final int SCAN_BOTTOM_NONE = 0;
    public static final int SCAN_BOTTOM_FINISH = 1;
    public static final int SCAN_BOTTOM_PARTIAL_WAITING = 2;

    /**
     * Semua metode habis adalah keputusan terminal, bukan
     * siklus ulang (cloud 2.0.63: mask 8190 berulang, panel
     * ringkas tertinggal, tanpa selesai/waiting/deadline).
     * Union perjalanan lengkap dari jangkar atas sejati
     * (baseline yang diketahui pasti ada sudah terkumpul)
     * selesai sebagai bawah; union parsial waiting panel
     * penuh. Hasil parsial tidak menjadi inventory/Klon.
     */
    public static int cloneScanBottomTerminal(
            boolean topProof, boolean methodsExhausted,
            boolean knownMoreMustExist, boolean journeyBasic,
            int journeyCount, boolean gridContext,
            boolean duplicate, boolean truncated,
            boolean windowGap) {
        if (!methodsExhausted) return SCAN_BOTTOM_NONE;
        boolean complete = topProof && !knownMoreMustExist
                && (journeyBasic || journeyCount > 0)
                && gridContext && !duplicate && !truncated
                && !windowGap;
        return complete ? SCAN_BOTTOM_FINISH
                : SCAN_BOTTOM_PARTIAL_WAITING;
    }

    /** Deadline absolut satu perjalanan scan termasuk restart. */
    public static final long CLONE_SCAN_ABSOLUTE_MS = 240000L;

    public static boolean cloneScanAbsoluteDeadlineExceeded(
            long startedAtMs, long nowMs) {
        return startedAtMs > 0L
                && nowMs - startedAtMs > CLONE_SCAN_ABSOLUTE_MS;
    }

    /**
     * Scan sejati cara Tsuma awal, tanpa gerbang mask metode.
     * Jangkar atas adalah bukti atas sejati (basic + konteks
     * pencarian/tab atau struktur baris pertama), bukan sekadar
     * label basic terekspos: bukti cloud 2.0.49, node basic tetap
     * terbaca pada jendela bawah 11–23 sehingga basic-saja
     * mengjangkar pass subset di bawah. Empat bacaan sama/tanpa
     * kemajuan bukan jangkar: cloud 2.0.57 mulai di 11–23 lalu
     * retry 3–23, dan bacaan tanpa kemajuan di tengah grid
     * mengakhiri perjalanan naik sebelum basic/1/2 terkumpul.
     * Bila bukti atas tidak terekspos, jalan sahnya hanya semua
     * metode habis sesudah gerak naik nyata atau semantik exact
     * menolak arah naik (cloneScanTopAnchorProof).
     */
    public static boolean cloneScanOriginalTopAnchor(
            boolean gridContext, boolean topProofVisible,
            int sameSignatureReadings, int noTopProgressReadings,
            boolean duplicate, boolean truncated) {
        return gridContext && topProofVisible
                && !duplicate && !truncated;
    }

    /**
     * Jangkar atas sesudah perjalanan naik terbukti: semua metode
     * berbeda habis tanpa gerak pada jendela atas yang sama hanya
     * menjadi bukti atas bila jendela memang pernah bergerak naik
     * dalam fase ini. Tanpa gerak naik, jendela bawah yang macet
     * (basic dapat tetap terekspos di sana) tidak disimpulkan atas.
     */
    public static boolean cloneScanTopAnchorProof(
            boolean gridContext, boolean topProofVisible,
            int sameSignatureReadings, int noTopProgressReadings,
            boolean duplicate, boolean truncated,
            boolean distinctMethodsExhausted, boolean movedUp) {
        return cloneScanTopAnchorProof(gridContext, topProofVisible,
                sameSignatureReadings, noTopProgressReadings,
                duplicate, truncated, distinctMethodsExhausted,
                movedUp, false);
    }

    /**
     * Jangkar atas juga terbukti bila scan memang mulai persis di
     * tepi atas: semua metode berbeda habis tanpa gerak dan scroll
     * semantik pada node grid exact secara eksplisit menolak arah
     * naik. Itu bukti tepi, bukan sekadar jendela macet. Tanpa
     * penolakan exact tersebut, metode habis di jendela bawah yang
     * macet tetap bukan atas. Cloud 2.0.56 mulai di basic+1-18;
     * mensyaratkan gerak naik atau empat bacaan terredit membuat
     * jangkar mustahil karena kredit baru lahir sesudah metode
     * habis, lalu swipe berikutnya langsung gagal/restart.
     */
    public static boolean cloneScanTopAnchorProof(
            boolean gridContext, boolean topProofVisible,
            int sameSignatureReadings, int noTopProgressReadings,
            boolean duplicate, boolean truncated,
            boolean distinctMethodsExhausted, boolean movedUp,
            boolean exactSemanticEdgeUp) {
        // Cloud 2.0.58 mengulang log 2.0.57 persis: perjalanan
        // naik sempat bergerak (11-23 -> 3-23), lalu semua metode
        // tampak habis di tengah dan movedUp mengubahnya menjadi
        // jangkar atas palsu. Gerak naik hanya kemajuan, bukan
        // bukti tepi. Tanpa bukti atas sejati, hanya penolakan
        // semantik exact yang mengekspos aksi naik yang sah.
        // Cloud 2.0.59: lease benar dan grid bawah 11-23, tetapi
        // semua metode tampak tidak bergerak lalu jangkar dinyatakan
        // dan gesture berikutnya jari naik di dasar grid. Penolakan
        // semantik exact di tengah/bawah bukan bukti tepi atas:
        // node dapat menolak aksi walau arah sebaliknya masih dapat
        // menggerakkan grid. Hanya bukti atas yang benar-benar
        // terlihat (basic + konteks atas) yang menjadi jangkar.
        return cloneScanOriginalTopAnchor(gridContext,
                topProofVisible, sameSignatureReadings,
                noTopProgressReadings, duplicate, truncated);
    }

    // Hasil scroll semantik grid. Hanya penolakan node exact yang
    // merupakan bukti tepi/tidak-bergerak. Tidak ada kandidat exact
    // (snapshot basi, host belum cocok, node belum terekspos) dan
    // penolakan kandidat cadangan bukan bukti ujung.
    public static final int SEMANTIC_DISPATCHED = 1;
    public static final int SEMANTIC_EXACT_REJECTED = 2;
    public static final int SEMANTIC_NO_EXACT_CANDIDATE = 3;
    public static final int SEMANTIC_UNAVAILABLE = 4;

    public static int cloneSemanticScrollOutcome(
            boolean dispatched, boolean exactCandidateSeen,
            boolean exactCandidateRejected) {
        return cloneSemanticScrollOutcome(dispatched,
                exactCandidateSeen, exactCandidateRejected, true);
    }

    /**
     * Penolakan node exact hanya bukti tepi bila aksi scroll yang
     * diminta benar-benar diekspos node itu. Node GridView
     * scrollable yang tidak mengekspos ACTION_SCROLL_* dapat
     * menolak performAction di tengah grid; itu metode tidak
     * tersedia (dimask agar tidak diulang), bukan atas/bawah.
     */
    public static int cloneSemanticScrollOutcome(
            boolean dispatched, boolean exactCandidateSeen,
            boolean exactCandidateRejected,
            boolean exactActionExposed) {
        if (dispatched) return SEMANTIC_DISPATCHED;
        if (exactCandidateSeen && exactCandidateRejected) {
            return exactActionExposed
                    ? SEMANTIC_EXACT_REJECTED
                    : SEMANTIC_UNAVAILABLE;
        }
        return SEMANTIC_NO_EXACT_CANDIDATE;
    }

    /**
     * Metode pending hanya boleh dimask/dikreditkan ujung sesudah
     * dua bacaan signature sama yang benar-benar menetap. Cloud
     * 2.0.57/58: satu bacaan 900ms sesudah dispatch (drag 600ms,
     * snapshot virtualisasi lag) menandai metode tidak bergerak,
     * gerakan terlambat baru tampak pada restart berikutnya.
     */
    public static final long CLONE_SCAN_PENDING_SETTLE_MS = 2500L;

    public static boolean cloneScanPendingSettled(
            long ageMs, int stableReadings) {
        return ageMs >= CLONE_SCAN_PENDING_SETTLE_MS
                && stableReadings >= 2;
    }

    /**
     * Arah tunggal scan/locate. {@code fingerUp=true} berarti jari
     * bergerak ke y lebih kecil, konten naik, nomor lebih besar
     * terungkap, dan aksi semantiknya ACTION_SCROLL_FORWARD
     * (4096). {@code fingerUp=false} berarti jari bergerak ke y
     * lebih besar, konten turun, basic/nomor lebih kecil
     * terungkap, dan aksinya ACTION_SCROLL_BACKWARD (8192).
     * Nama fase tidak boleh membalik pasangan ini.
     */
    public static int cloneScanSemanticAction(boolean fingerUp) {
        return fingerUp ? 4096 : 8192;
    }

    /**
     * Endpoint gesture scan exact dari bounds grid. Mengembalikan
     * {x,yAwal,yAkhir,durasiMs}. Profil versi awal tetap tengah
     * layar 38%->72% untuk kembali ke basic dan 72%->38% untuk
     * pindai turun; profil lain relatif terhadap grid exact.
     * Semua endpoint berada di dalam grid dan arah y selalu sesuai
     * fingerUp, termasuk sesudah panel ringkas di tepi atas.
     */
    public static int[] cloneScanGestureEndpoints(
            int method, int corridor, boolean fingerUp,
            int gridLeft, int gridTop, int gridRight, int gridBottom,
            int screenW, int screenH) {
        int left = Math.max(0, gridLeft);
        int right = Math.max(left + 1, gridRight);
        int top = Math.max(0, gridTop);
        int bottom = Math.max(top + 1, gridBottom);
        boolean original = method == SCAN_METHOD_ORIGINAL_CENTER;
        boolean drag = method == SCAN_METHOD_DRAG_CENTER;
        boolean multi = method == SCAN_METHOD_MULTI_RIGHT;
        boolean small = method == SCAN_METHOD_SMALL_0
                || method == SCAN_METHOD_SMALL_1
                || method == SCAN_METHOD_SMALL_2;
        // Cloud 2.0.60: fase naik sampai basic+1-18, lalu semua
        // koridor lama (x173/360/490) diam saat jari naik. Ketiganya
        // berada di bawah rentang horizontal panel ringkas
        // [16,16][613,186]; versi awal menjauhkan panel dari titik
        // swipe. Koridor ketiga kini benar-benar di kanan panel
        // (x662 pada grid 720) agar mekanisme gerak punya jalur yang
        // tidak bergantung pada daerah panel sama sekali.
        float[] fractions = {0.24f, 0.50f, 0.92f};
        // Drag tengah benar-benar tengah; koridor kanan/kiri hanya
        // milik metode koridor/multi agar urutan metode tidak
        // menyamar menjadi varian tengah yang sama.
        int x = original || drag ? screenW / 2
                : multi ? left + Math.round((right - left) * 0.92f)
                : left + Math.round((right - left)
                        * fractions[Math.floorMod(corridor,
                                fractions.length)]);
        int low;
        int high;
        int durationMs;
        if (original) {
            low = Math.round(screenH * 0.72f);
            high = Math.round(screenH * 0.38f);
            // Bytecode Tsuma 1.2 swipe(): satu Path moveTo->lineTo,
            // StrokeDescription(path, 0, 380), callback/handler
            // null. Angka 90ms adalah tap, bukan swipe original.
            durationMs = 380;
        } else if (multi) {
            // Dua stroke bersambung willContinue di koridor kanan
            // bawah: mulai lebih rendah daripada gesture koridor
            // biasa, berhenti sebelum FAB bawah, total 360ms.
            low = top + (bottom - top) * 82 / 100;
            high = top + (bottom - top) * 42 / 100;
            durationMs = 360;
        } else if (drag) {
            low = top + (bottom - top) * 70 / 100;
            high = top + (bottom - top) * 38 / 100;
            durationMs = 600;
        } else if (small) {
            low = top + (bottom - top) * 62 / 100;
            high = top + (bottom - top) * 44 / 100;
            durationMs = 450;
        } else {
            low = top + (bottom - top) * 72 / 100;
            high = top + (bottom - top) * 38 / 100;
            // Profil input-swipe: 350ms memberi rangkaian gerak yang
            // terbaca grid virtualisasi; 180ms cloud 2.0.60 diam.
            durationMs = 350;
        }
        low = clamp(low, top, bottom);
        high = clamp(high, top, bottom);
        return fingerUp
                ? new int[]{x, low, high, durationMs}
                : new int[]{x, high, low, durationMs};
    }

    /**
     * Lease panel ringkas hanya aktif bila geometri ringkas benar-
     * benar terpasang dan layout bar selesai. Nilai berubah/tidak
     * berubah dari permintaan lease tidak cukup: permintaan dapat
     * ditolak sentuhan, pesan waiting yang belum bersih, mesin
     * belum aktif, atau service panel belum ada. Selama lease
     * belum aktif pemanggil wajib menahan dispatch dan mask.
     */
    public static boolean scanCompactLeaseActive(
            boolean engineActive, boolean waitingEmpty,
            boolean touchingPanel, boolean attached,
            boolean scanCompact, boolean compactModeBuilt,
            boolean layoutPending, boolean atCompactPosition,
            boolean compactBounds) {
        return engineActive && waitingEmpty && !touchingPanel
                && attached && scanCompact && compactModeBuilt
                && !layoutPending && atCompactPosition
                && compactBounds;
    }

    // Nilai WindowManager.LayoutParams, diduplikasi murni agar
    // keputusan lease dapat diuji tanpa Android runtime.
    public static final int OVERLAY_FLAG_NOT_FOCUSABLE = 0x00000008;
    public static final int OVERLAY_FLAG_NOT_TOUCHABLE = 0x00000010;
    public static final int OVERLAY_FLAG_NOT_TOUCH_MODAL = 0x00000020;
    public static final int OVERLAY_FLAG_LAYOUT_IN_SCREEN = 0x00000100;

    /**
     * Selama satu gesture scan benar-benar dikirim, window panel
     * ringkas wajib tembus sentuhan dan tidak fokus. Di luar
     * gesture flag NOT_TOUCHABLE wajib dicabut agar Pause/Berhenti
     * kembali dapat disentuh di antara gesture.
     */
    public static int scanGestureOverlayFlags(int flags,
            boolean gestureInFlight) {
        int out = flags | OVERLAY_FLAG_NOT_FOCUSABLE
                | OVERLAY_FLAG_LAYOUT_IN_SCREEN;
        out &= ~OVERLAY_FLAG_NOT_TOUCH_MODAL;
        if (gestureInFlight) out |= OVERLAY_FLAG_NOT_TOUCHABLE;
        else out &= ~OVERLAY_FLAG_NOT_TOUCHABLE;
        return out;
    }

    public static boolean scanGestureOverlayPassthroughActive(
            boolean compactLeaseActive, boolean gestureInFlight,
            int flags) {
        return compactLeaseActive && gestureInFlight
                && (flags & OVERLAY_FLAG_NOT_TOUCHABLE) != 0
                && (flags & OVERLAY_FLAG_NOT_FOCUSABLE) != 0
                && (flags & OVERLAY_FLAG_NOT_TOUCH_MODAL) == 0;
    }

    public static boolean scanGestureOverlayControlsRestored(
            boolean gestureInFlight, int flags) {
        return !gestureInFlight
                && (flags & OVERLAY_FLAG_NOT_TOUCHABLE) == 0;
    }

    /**
     * Cloud 2.0.66: dispatch sekali dan callback selesai, tetapi
     * metode BACKWARD 1-6 tetap tidak menggerakkan jendela
     * 11-23. NOT_TOUCHABLE belum cukup bila window overlay
     * sendiri tetap aktif. Lease gesture karena itu hanya sah
     * bila root benar-benar dilepas dari WindowManager selama
     * pra-dispatch + durasi + settle; refresh/reconcile tidak
     * boleh memasangnya kembali sebelum batas itu.
     */
    public static boolean scanGesturePanelDetachedActive(
            boolean compactLeaseBeforeDetach,
            boolean gestureInFlight, boolean panelDetached,
            boolean panelAttached) {
        return compactLeaseBeforeDetach && gestureInFlight
                && panelDetached && !panelAttached;
    }

    public static boolean scanGesturePanelReattachAllowed(
            boolean gestureInFlight, boolean panelDetached,
            long nowMs, long holdUntilMs) {
        return !gestureInFlight || !panelDetached
                || scanGesturePassthroughRestoreDue(
                        nowMs, holdUntilMs);
    }

    public static boolean scanGesturePanelControlsRestored(
            boolean gestureInFlight, boolean panelDetached,
            boolean panelAttached, int flags) {
        return scanGestureOverlayControlsRestored(
                        gestureInFlight, flags)
                && !panelDetached && panelAttached;
    }

    /**
     * Cloud 2.0.63/64: log panel-not-touchable -> dispatch ->
     * callback hanya sekitar 1ms, padahal stroke scan berlangsung
     * 350-600ms. Callback sistem karena itu tidak boleh menjadi
     * izin memulihkan touchable. Flag dipasang lebih dulu, diberi
     * waktu terpasang di input dispatcher, lalu ditahan sepanjang
     * durasi stroke + settle. Watchdog memulihkan Pause/Berhenti
     * sesudah batas itu bila callback hilang/terlalu dini.
     */
    public static final long SCAN_GESTURE_PASSTHROUGH_PRE_MS = 200L;
    public static final long SCAN_GESTURE_PASSTHROUGH_SETTLE_MS = 350L;

    public static long scanGesturePassthroughHoldMs(
            long preDispatchMs, long gestureDurationMs) {
        return Math.max(0L, preDispatchMs)
                + Math.max(0L, gestureDurationMs)
                + SCAN_GESTURE_PASSTHROUGH_SETTLE_MS;
    }

    /** Sisa tahan bila callback datang pada {@code callbackAtMs}. */
    public static long scanGestureRestoreDelayMs(
            long dispatchAtMs, long callbackAtMs,
            long gestureDurationMs) {
        long due = dispatchAtMs + Math.max(0L, gestureDurationMs)
                + SCAN_GESTURE_PASSTHROUGH_SETTLE_MS;
        return Math.max(0L, due - callbackAtMs);
    }

    public static boolean scanGesturePassthroughRestoreDue(
            long nowMs, long holdUntilMs) {
        return holdUntilMs <= 0L || nowMs >= holdUntilMs;
    }

    /**
     * Scheduler satu gesture scan (cloud 2.0.65): log
     * pra-dispatch berulang tiap tick ~943ms tanpa dispatch
     * yang dapat dibuktikan. Satu seq hanya boleh dijadwalkan
     * sekali; tick sebelum jatuh tempo menunggu, tick pada/
     * sesudah jatuh tempo wajib dispatch fallback tepat
     * sekali, dan seq yang sudah dispatch tidak dijadwalkan
     * ulang oleh tick berikutnya.
     */
    public static final int SCAN_GESTURE_DISPATCH_WAIT = 0;
    public static final int SCAN_GESTURE_DISPATCH_DUE = 1;
    public static final int SCAN_GESTURE_DISPATCH_DONE = 2;

    public static boolean scanGestureScheduleAllowed(
            long scheduledSeq, long candidateSeq) {
        return scheduledSeq <= 0L && candidateSeq > 0L;
    }

    public static int scanGestureDispatchDecision(
            long scheduledSeq, long dispatchedSeq,
            long nowMs, long dueAtMs) {
        if (scheduledSeq <= 0L || dispatchedSeq == scheduledSeq) {
            return SCAN_GESTURE_DISPATCH_DONE;
        }
        return nowMs >= dueAtMs
                ? SCAN_GESTURE_DISPATCH_DUE
                : SCAN_GESTURE_DISPATCH_WAIT;
    }

    /**
     * Callback cancelled dini tidak boleh membersihkan pending
     * lalu menjadwalkan metode yang sama tiap tick. Satu retry
     * pada jendela yang sama; cancel kedua memask metode itu
     * (bukan bukti tepi) agar rotasi berlanjut.
     */
    public static boolean scanGestureCancelShouldMask(
            int cancelCountForMethodWindow) {
        return cancelCountForMethodWindow >= 2;
    }

    /** Tahan terbatas selama lease/layout transisi belum aktif. */
    public static boolean scanCompactLeaseHoldAllowed(
            boolean leaseActive, int heldTicks) {
        return !leaseActive && heldTicks >= 0 && heldTicks < 12;
    }

    /**
     * Bukti jendela bergerak dari signature {@code label@top}.
     * Perubahan set label adalah gerak. Set yang sama hanya gerak
     * bila baris bersama bergeser substansial; jitter bounds
     * beberapa piksel (termasuk melewati bucket lama top/16) tidak
     * mereset mask metode dan tidak mengkreditkan bacaan ujung.
     * Ambang 48px di bawah tinggi baris grid cloud, tetapi jauh di
     * atas jitter snapshot.
     */
    public static final int CLONE_SCAN_ROW_MOVE_MIN_PX = 48;

    public static boolean cloneScanWindowMoved(String before,
                                               String after) {
        java.util.Map<String, Integer> a = scanSignatureTops(before);
        java.util.Map<String, Integer> b = scanSignatureTops(after);
        if (a.isEmpty() || b.isEmpty()) return false;
        if (!a.keySet().equals(b.keySet())) return true;
        java.util.List<Integer> shifts = new java.util.ArrayList<>();
        for (String label : a.keySet()) {
            shifts.add(Math.abs(b.get(label) - a.get(label)));
        }
        java.util.Collections.sort(shifts);
        int median = shifts.get(shifts.size() / 2);
        return median >= CLONE_SCAN_ROW_MOVE_MIN_PX;
    }

    /**
     * Gerak naik nyata dari signature label@top: nomor terkecil
     * sesudah swipe lebih kecil daripada sebelumnya (basic = 0).
     * Bounds bergeser/jitter atau set label berkedip tanpa nomor
     * lebih kecil bukan perjalanan menuju atas, jadi tidak boleh
     * membuka jangkar metode-habis di tengah grid.
     */
    public static boolean cloneScanWindowMovedUp(String before,
                                                 String after) {
        Integer beforeMin = scanSignatureExtreme(before, true);
        Integer afterMin = scanSignatureExtreme(after, true);
        Integer beforeMax = scanSignatureExtreme(before, false);
        Integer afterMax = scanSignatureExtreme(after, false);
        return beforeMin != null && afterMin != null
                && beforeMax != null && afterMax != null
                && ((afterMin < beforeMin && afterMax <= beforeMax)
                        || (afterMax < beforeMax
                                && afterMin <= beforeMin));
    }

    /**
     * Gerak turun nyata: nomor terbesar sesudah swipe lebih besar
     * daripada sebelumnya. Bacaan no-new di fase turun hanya
     * dikreditkan dari gerak searah ini atau semua metode habis;
     * bounce/jitter di tengah bukan bawah.
     */
    public static boolean cloneScanWindowMovedDown(String before,
                                                   String after) {
        Integer beforeMin = scanSignatureExtreme(before, true);
        Integer afterMin = scanSignatureExtreme(after, true);
        Integer beforeMax = scanSignatureExtreme(before, false);
        Integer afterMax = scanSignatureExtreme(after, false);
        return beforeMin != null && afterMin != null
                && beforeMax != null && afterMax != null
                && ((afterMax > beforeMax && afterMin >= beforeMin)
                        || (afterMin > beforeMin
                                && afterMax >= beforeMax));
    }

    /**
     * Pending hanya selesai sebagai bergerak bila ekstrem label
     * benar-benar maju searah fase. Bounce/overscroll (set sama,
     * baris bergeser lalu kembali) bukan progres: cloud 2.0.61
     * mengkreditkan gerak apa pun, mask reset, lalu original
     * tengah diulang seq demi seq dan koridor kanan tidak pernah
     * tercapai. Bounce tetap dicatat scanWindowMoved untuk kredit
     * no-new di bawah, tetapi metodenya dimask sesudah settle dan
     * rotasi lanjut ke mekanisme yang benar-benar berbeda.
     */
    public static boolean cloneScanPendingDirectionalProgress(
            boolean fingerUp, String before, String after) {
        return fingerUp
                ? cloneScanWindowMovedDown(before, after)
                : cloneScanWindowMovedUp(before, after);
    }

    private static Integer scanSignatureExtreme(String signature,
                                                boolean minimum) {
        Integer extreme = null;
        for (String label : scanSignatureTops(signature).keySet()) {
            Integer number = "basic".equals(label) ? 0 : null;
            if (number == null) {
                try {
                    number = Integer.parseInt(label);
                } catch (NumberFormatException ignored) {
                    continue;
                }
            }
            if (extreme == null || (minimum
                    ? number < extreme : number > extreme)) {
                extreme = number;
            }
        }
        return extreme;
    }

    /**
     * Label exact yang hanya tidak terlihat karena tertutup panel
     * ringkas scan sendiri. Panel bar tepi atas menutup baris
     * basic/1/2; accessibility menandai label itu
     * isVisibleToUser=false walau bounds-nya substansial di dalam
     * grid (cloud 2.0.57: jendela terbaca mulai 3). Label seperti
     * itu tetap data grid live untuk union/bukti atas. Node basi
     * di luar grid, label tepi yang hanya mengintip, dan label
     * yang tidak tertutup panel tetap ditolak.
     */
    public static boolean cloneLabelReadableInGrid(
            boolean visible,
            int labelLeft, int labelTop,
            int labelRight, int labelBottom,
            int gridLeft, int gridTop, int gridRight, int gridBottom,
            int panelLeft, int panelTop,
            int panelRight, int panelBottom) {
        if (visible) return true;
        if (labelRight <= labelLeft || labelBottom <= labelTop
                || gridRight <= gridLeft || gridBottom <= gridTop
                || panelRight <= panelLeft
                || panelBottom <= panelTop) {
            return false;
        }
        int gridOverlapW = Math.min(labelRight, gridRight)
                - Math.max(labelLeft, gridLeft);
        int gridOverlapH = Math.min(labelBottom, gridBottom)
                - Math.max(labelTop, gridTop);
        if (gridOverlapW * 2 < labelRight - labelLeft
                || gridOverlapH * 2 < labelBottom - labelTop) {
            return false;
        }
        return cloneLabelOccludedByScanPanel(
                labelLeft, labelTop, labelRight, labelBottom,
                panelLeft, panelTop, panelRight, panelBottom);
    }

    /** Pusat label tertutup panel dan irisan panel substansial. */
    public static boolean cloneLabelOccludedByScanPanel(
            int labelLeft, int labelTop,
            int labelRight, int labelBottom,
            int panelLeft, int panelTop,
            int panelRight, int panelBottom) {
        if (labelRight <= labelLeft || labelBottom <= labelTop
                || panelRight <= panelLeft
                || panelBottom <= panelTop) {
            return false;
        }
        int overlapW = Math.min(labelRight, panelRight)
                - Math.max(labelLeft, panelLeft);
        int overlapH = Math.min(labelBottom, panelBottom)
                - Math.max(labelTop, panelTop);
        // Pusat label tidak wajib di bawah panel: baris atas dapat
        // hanya tertutup seperempat tingginya tetapi accessibility
        // tetap menandainya tidak terlihat. Irisan substansial
        // panel + substansial di grid (pemeriksa pemanggil) cukup;
        // label yang tidak disentuh panel tetap ditolak.
        return overlapW * 2 >= labelRight - labelLeft
                && overlapH * 4 >= labelBottom - labelTop;
    }

    private static java.util.Map<String, Integer> scanSignatureTops(
            String signature) {
        java.util.Map<String, Integer> tops =
                new java.util.TreeMap<>();
        if (signature == null || signature.trim().isEmpty()) {
            return tops;
        }
        for (String entry : signature.split(",")) {
            int at = entry.lastIndexOf('@');
            if (at <= 0 || at == entry.length() - 1) continue;
            try {
                tops.put(entry.substring(0, at),
                        Integer.parseInt(entry.substring(at + 1)));
            } catch (NumberFormatException ignored) { }
        }
        return tops;
    }

    /**
     * Dispatch ditolak tidak selalu sama artinya. Gesture yang
     * ditolak sistem/panel tidak pernah mencapai grid, jadi bukan
     * bukti ujung dan metodenya tidak dimask. Scroll semantik pada
     * node grid exact yang mengembalikan false di tepi grid adalah
     * bukti metode itu tidak dapat menggerakkan jendela ini lagi
     * (cloud 2.0.55: visual bawah 15-23, delapan metode gesture
     * diterima tanpa gerak, semantik false, lalu "swipe ditolak"
     * me-restart scan dan membuang bukti atas/bawah walau union
     * perjalanan sudah 1-23). Semantik ditolak dimask sebagai
     * tidak-bergerak; bawah/atas tetap hanya terbukti bila semua
     * metode berbeda habis dan penjaga baseline/gerak-naik lolos.
     */
    public static int cloneScanDispatchNoMoveMask(
            int noMoveMethodMask, int method, boolean dispatched) {
        if (dispatched) return noMoveMethodMask;
        return method == SCAN_METHOD_SEMANTIC
                ? noMoveMethodMask | method : noMoveMethodMask;
    }

    /**
     * Mask semantik tri-state: dispatched dinilai dari gerak
     * bacaan berikut; exact-rejected langsung bukti tidak-bergerak;
     * no-exact-candidate tidak dimask dan tidak menjadi tepi.
     */
    public static int cloneScanSemanticNoMoveMask(
            int noMoveMethodMask, int semanticOutcome) {
        return semanticOutcome == SEMANTIC_EXACT_REJECTED
                        || semanticOutcome == SEMANTIC_UNAVAILABLE
                ? noMoveMethodMask | SCAN_METHOD_SEMANTIC
                : noMoveMethodMask;
    }

    /**
     * Bawah cara versi awal: empat bacaan berturut-turut sesudah
     * swipe turun tidak menambah ukuran union. Flicker label tepi
     * masuk/keluar jendela bukan nomor baru dan tidak mereset
     * hitungan; nomor yang benar-benar baru meresetnya di pemanggil.
     * Tidak ada syarat semua metode gulir habis, signature persis,
     * koleksi baris terakhir, atau semantik exhausted.
     */
    public static boolean cloneScanOriginalBottomProof(
            boolean topAnchor, int noNewNumberReadings,
            boolean duplicate, boolean truncated) {
        return cloneScanOriginalBottomProof(topAnchor,
                noNewNumberReadings, duplicate, truncated, false);
    }

    /**
     * Bawah juga terbukti bila semua metode gulir berbeda sudah
     * dicoba pada jendela yang sama dan tidak satu pun
     * menggerakkannya. Itu bukti ujung yang lebih kuat daripada
     * empat bacaan dari metode yang sama; sebaliknya empat bacaan
     * jendela atas yang sama persis bukan bawah (cloud 2.0.53:
     * basic+1-18 atas lalu basic+1-18 "bawah" no-new=4 padahal
     * 19-23 belum pernah terkumpul).
     */
    public static boolean cloneScanOriginalBottomProof(
            boolean topAnchor, int noNewNumberReadings,
            boolean duplicate, boolean truncated,
            boolean distinctMethodsExhausted) {
        return cloneScanOriginalBottomProof(topAnchor,
                noNewNumberReadings, duplicate, truncated,
                distinctMethodsExhausted, false);
    }

    /**
     * Semua metode habis di tengah grid bukan bawah. Jalan
     * metode-habis hanya sah bersama tepi semantik exact arah
     * turun; empat bacaan no-new tetap sah karena kreditnya kini
     * hanya lahir dari gerak turun nyata atau tepi exact itu.
     */
    public static boolean cloneScanOriginalBottomProof(
            boolean topAnchor, int noNewNumberReadings,
            boolean duplicate, boolean truncated,
            boolean distinctMethodsExhausted,
            boolean exactSemanticEdgeDown) {
        // Penolakan semantik exact juga bukan bukti bawah (cloud
        // 2.0.59 membuktikan penolakan dapat lahir bukan di tepi
        // yang dimaksud). Bawah hanya empat bacaan no-new yang
        // masing-masing dikreditkan sesudah gerak/bounce nyata.
        return topAnchor && noNewNumberReadings >= 4
                && !duplicate && !truncated;
    }

    /**
     * Satu bacaan ujung (jangkar cadangan atas / no-new bawah) hanya
     * dikreditkan sesudah swipe searah benar-benar terkirim sejak
     * bacaan terhitung sebelumnya dan grid sempat menetap. Bukti
     * cloud 2.0.48: fling 90ms + tick 700ms di cloud virtualisasi
     * membuat bacaan basi/jendela lompat terhitung sebagai bukti
     * ujung dan waiting berulang walau visual sudah sampai
     * bawah (15-23 + tile).
     * Bacaan tanpa swipe, terlalu cepat sesudah swipe, atau yang
     * menumbuhkan union tidak pernah menjadi bukti ujung.
     */
    public static final long CLONE_SCAN_END_SETTLE_MS = 850L;

    public static boolean cloneScanEndReadingCredited(
            boolean grew, boolean swipeSinceLastReading,
            long msSinceSwipe) {
        return !grew && swipeSinceLastReading
                && msSinceSwipe >= CLONE_SCAN_END_SETTLE_MS;
    }

    /**
     * Kredit no-new bawah: dispatch gesture yang diterima sistem
     * bukan bukti grid bergerak. Bacaan hanya dikreditkan bila
     * jendela benar-benar berpindah sesudah swipe, atau semua
     * metode berbeda sudah dicoba pada jendela sama tanpa gerak.
     * Bila baseline/target membuktikan nomor lain pasti ada tetapi
     * belum terkumpul, jendela sama tidak pernah menjadi bawah:
     * Tsuma wajib terus mencari dengan metode lain, lalu waiting
     * parsial bila semua metode habis.
     */
    public static boolean cloneScanNoNewCredited(
            boolean grew, boolean swipeSinceLastReading,
            long msSinceSwipe, boolean windowMoved,
            boolean exactSemanticEdgeDown,
            boolean knownMoreMustExist) {
        return cloneScanEndReadingCredited(grew,
                swipeSinceLastReading, msSinceSwipe)
                && !knownMoreMustExist
                && windowMoved;
    }

    /**
     * Jendela ini benar-benar jendela bawah (audit final 2.0.70):
     * bounce/metode habis di jangkar atas atau tengah grid tidak
     * boleh menjadi bukti bawah, karena union parsial lalu dapat
     * menjadi inventory dan memicu clone ekstra. Bukti bawah
     * geometris: baris label terakhir berakhir cukup jauh di atas
     * tepi bawah grid (konten habis, sisa viewport kosong) sesudah
     * perjalanan turun nyata, atau seluruh grid muat satu jendela
     * (basic terlihat + celah bawah yang sama). Baris terakhir
     * collection yang terlihat juga bukti ujung. Bila bounds grid
     * tidak terekspos host, perjalanan turun nyata adalah syarat
     * minimumnya; jangkar atas yang macet tidak pernah lolos.
     */
    public static boolean cloneScanBottomWindowProof(
            boolean downProgressed, boolean basicInWindow,
            int maxLabelBottom, int gridBottom, int gapThresholdPx,
            boolean collectionLastRowVisible,
            boolean gridBoundsKnown) {
        if (collectionLastRowVisible) return true;
        if (!gridBoundsKnown) return downProgressed;
        if (maxLabelBottom <= 0 || gridBottom <= 0) return false;
        boolean gapBelowLastRow = gridBottom - maxLabelBottom
                >= Math.max(1, gapThresholdPx);
        return gapBelowLastRow && (downProgressed || basicInWindow);
    }

    /**
     * Grid pendek yang utuh dalam satu jendela adalah inventory
     * lengkap, bukan scan parsial. Bukti ini sengaja sempit: host
     * kuat + konteks grid, basic terbukti sebaris pertama, nomor
     * terlihat persis sama dengan nomor terkumpul dan kontinu
     * mulai 1 (kosong untuk basic-only), dan geometri bawah
     * membuktikan sisa viewport kosong. Snapshot lama (mis. 1-40
     * sesudah semua clone dihapus manual, atau kosong sesudah
     * Klon membuat VMOSCloud1) tidak ikut dinilai dan tidak boleh
     * menahan hasil live ini. Grid panjang/scrolled tetap parsial
     * karena nomor terkumpul melebihi jendela terlihat, ada celah
     * nomor, basic bukan baris pertama, atau celah bawah tidak
     * terbukti. Dua bacaan stabil mencegah snapshot transisi sesaat
     * menjadi inventory otoritatif.
     */
    public static boolean cloneShortGridCompleteProof(
            boolean hostStrong, boolean gridContext,
            boolean basicFirstRow, TreeSet<Integer> visibleNumbers,
            TreeSet<Integer> journeyNumbers,
            boolean bottomWindowProof,
            boolean duplicate, boolean truncated, boolean windowGap,
            int stableTicks, long stableMs) {
        TreeSet<Integer> visible = clean(visibleNumbers);
        TreeSet<Integer> journey = clean(journeyNumbers);
        if (!visible.equals(journey)) return false;
        int expected = 1;
        for (Integer number : visible) {
            if (number == null || number != expected) return false;
            expected++;
        }
        return hostStrong && gridContext && basicFirstRow
                && bottomWindowProof
                && !duplicate && !truncated && !windowGap
                && stableTicks >= 2 && stableMs >= 900L;
    }

    /** Kasus khusus grid pendek: basic-only, inventory kosong. */
    public static boolean cloneBasicOnlyCompleteProof(
            boolean hostStrong, boolean gridContext,
            boolean basicFirstRow, int visibleNumberedCount,
            int journeyNumberedCount, boolean bottomWindowProof,
            boolean duplicate, boolean truncated, boolean windowGap,
            int stableTicks, long stableMs) {
        return visibleNumberedCount == 0
                && journeyNumberedCount == 0
                && cloneShortGridCompleteProof(
                        hostStrong, gridContext, basicFirstRow,
                        new TreeSet<Integer>(),
                        new TreeSet<Integer>(),
                        bottomWindowProof, duplicate, truncated,
                        windowGap, stableTicks, stableMs);
    }

    /** Metode berbeda berikutnya yang belum terbukti tidak bergerak. */
    public static int cloneScanNextMethod(int noMoveMethodMask) {
        for (int method : cloneScanSwipeMethodOrder()) {
            if ((noMoveMethodMask & method) == 0) return method;
        }
        return 0;
    }

    /** Semua metode gulir berbeda sudah dicoba tanpa gerak. */
    public static boolean cloneScanMethodsExhausted(
            int noMoveMethodMask) {
        return cloneScanNextMethod(noMoveMethodMask) == 0;
    }

    /**
     * Locate Pekerjaan 2 memakai primitif gerak yang sama dengan
     * scan Pekerjaan 1 (panel ringkas, koridor/semantik exact,
     * metode bergilir, bukti gerak/settle), tetapi keputusannya
     * berbeda: label target exact yang terlihat langsung diketuk
     * tanpa menunggu inventory lengkap. Nomor yang sudah diketahui
     * ada (snapshot bersama memuat target/nomor lebih tinggi, atau
     * target pernah terlihat live) tetapi belum terkumpul berarti
     * jendela macet di tengah tidak pernah menjadi bawah dan
     * target tidak pernah disimpulkan tidak ada; hasil parsial
     * waiting, sama seperti baseline scan.
     */
    public static boolean cloneLocateKnownMoreMustExist(
            TreeSet<Integer> seenNumbers,
            TreeSet<Integer> snapshotNumbers, int target) {
        TreeSet<Integer> seen = clean(seenNumbers);
        TreeSet<Integer> snapshot = clean(snapshotNumbers);
        if (target > 0 && (seen.contains(target)
                || snapshot.contains(target))) {
            return true;
        }
        int seenHighest = seen.isEmpty() ? 0 : seen.last();
        return !snapshot.isEmpty() && snapshot.last() > seenHighest;
    }

    /**
     * Bawah locate hanya terbukti sesudah jangkar atas + konteks
     * grid + perjalanan kontinu dan (semua metode berbeda habis
     * tanpa gerak pada jendela yang sama, atau empat bacaan
     * terredit sesudah swipe+settle+gerak). Bacaan stabil dari
     * metode yang sama berulang — swipe diterima tetapi jendela
     * diam di tengah — tidak pernah menjadi bawah/tidak-ditemukan.
     * Penjaga lama dipertahankan: banyak nomor terlihat tanpa
     * perubahan signature sama sekali bukan perjalanan penuh.
     */
    public static boolean cloneLocateBottomProof(
            boolean topProof, boolean gridProven, boolean windowGap,
            boolean sawSignatureChange, int scrolls, int seenCount,
            int creditedStableReadings,
            boolean exactEdgeMethodsExhausted,
            boolean knownMoreMustExist) {
        return topProof && gridProven && !windowGap
                && !knownMoreMustExist
                && creditedStableReadings >= 4
                && (sawSignatureChange || scrolls == 0
                        || seenCount <= 12);
    }

    /**
     * Label target exact di tepi bawah grid (labelBottom melewati
     * 90% layar, batas yang sama dengan exactCloneTapAcceptable)
     * tidak diketuk dari geometri tepi dan tidak langsung waiting:
     * gulir jari naik sekali agar selnya masuk penuh, lalu label
     * exact yang sama dinilai ulang. 1 = jari naik, 0 = bukan tepi
     * bawah (geometri lain tetap dinilai exactCloneTapAcceptable;
     * panel yang menutup titik ketuk ditangani panel ringkas +
     * moveAway, bukan guliran).
     */
    public static int cloneLocateEdgeScrollDirection(
            int labelBottom, int cellBottom, int screenH) {
        if (screenH <= 0) return 0;
        return labelBottom >= screenH * 0.90f
                || cellBottom > screenH ? 1 : 0;
    }

    /**
     * Urutan metode scan benar-benar beragam sejak awal, bukan
     * delapan varian tengah: original exact 380ms, koridor kanan
     * di luar panel, koridor kiri, semantik grid exact
     * FORWARD/BACKWARD, multi-stroke willContinue kanan-bawah,
     * drag tengah lambat (snap-back berbeda), gesture kecil kanan,
     * baru varian tengah/kiri kecil terakhir. Hanya progres
     * ekstrem searah yang mereset mask; bounce memask metode ini
     * dan rotasi wajib mencapai koridor kanan sebelum waiting.
     */
    public static int[] cloneScanSwipeMethodOrder() {
        return new int[]{
                SCAN_METHOD_ORIGINAL_CENTER,
                SCAN_METHOD_GESTURE_2,
                SCAN_METHOD_GESTURE_0,
                SCAN_METHOD_SEMANTIC,
                SCAN_METHOD_MULTI_RIGHT,
                SCAN_METHOD_DRAG_CENTER,
                SCAN_METHOD_SMALL_2,
                SCAN_METHOD_GESTURE_1,
                SCAN_METHOD_SMALL_0,
                SCAN_METHOD_SMALL_1
        };
    }

    /**
     * Lengkap cara versi awal adalah jangkar atas + union turun +
     * bawah no-new-number dalam konteks grid yang tidak terpotong/
     * duplikat. Swipe balik sejumlah swipe turun hanya navigasi,
     * bukan gerbang bukti ulang; kontinuitas/mask metode juga bukan
     * gerbang. Basic adalah data inventory: perjalanan dengan nomor
     * tetap lengkap bila label basic tidak terekspos, tetapi grid
     * tanpa basic dan tanpa nomor tidak terbukti kosong.
     */
    public static boolean cloneScanOriginalCompleteProof(
            boolean topAnchor, boolean bottomProof,
            boolean basicSeen, int numberedCount,
            boolean gridContext, boolean duplicate,
            boolean truncated) {
        return topAnchor && bottomProof
                && (basicSeen || numberedCount > 0)
                && gridContext && !duplicate && !truncated;
    }


    /**
     * Lengkap cara Tsuma awal, satu keputusan saja: jangkar atas
     * sejati, union live semua jendela kontinu selama swipe turun,
     * lalu bawah no-new-number. Inventory adalah union perjalanan
     * itu sendiri. Tidak ada pass/jendela terakhir yang dinilai
     * terpisah, tidak ada seed snapshot/teramati yang harus
     * dimuat, dan tidak ada bukti kembali-ke-atas: swipe balik
     * hanya navigasi. Bukti cloud 2.0.52: pass akhir basic+1-18
     * dan hilang=19-23 menolak union jendela basic+1-23 yang
     * sudah terlihat live, sehingga resume waiting berulang.
     * Yang tetap parsial: tanpa jangkar atas, tanpa bawah
     * no-new, di luar konteks grid, duplikat, terpotong, atau
     * jendela melompat (dapat menyembunyikan nomor). Seed saja
     * tidak lengkap karena union live kosong tanpa basic/nomor.
     * Penghapusan manual di luar Tsuma terbaca apa adanya:
     * union live menyusut dan itulah inventory baru. Ekstra live
     * masuk union dan dinilai exact sole addition terpisah.
     */
    public static boolean cloneScanJourneyCompleteProof(
            boolean topAnchor, boolean bottomProof,
            boolean journeyBasic, TreeSet<Integer> journey,
            boolean gridContext, boolean duplicate,
            boolean truncated, boolean windowGap) {
        return !windowGap && cloneScanOriginalCompleteProof(
                topAnchor, bottomProof, journeyBasic,
                clean(journey).size(), gridContext, duplicate,
                truncated);
    }


    /**
     * Dua jendela grid berurutan hanya kontinu bila tumpang tindih
     * (basic diwakili 0) atau rentang nomornya persis bersambung.
     * Lompatan seperti 1–8 lalu 10–16 dapat menyembunyikan jendela
     * berisi 9, jadi bukan pindai lengkap walau union tampak rapi.
     */
    public static boolean cloneScanWindowContinuous(
            TreeSet<Integer> previousVisible,
            TreeSet<Integer> currentVisible) {
        TreeSet<Integer> previous = clean(previousVisible);
        TreeSet<Integer> current = clean(currentVisible);
        if (previousVisible != null && previousVisible.contains(0)) {
            previous.add(0);
        }
        if (currentVisible != null && currentVisible.contains(0)) {
            current.add(0);
        }
        if (previous.isEmpty() || current.isEmpty()) return false;
        // Overlap basic (0) saja bukan kontinuitas nomor: lompatan
        // {0,1-8} -> {0,10-16} melewati 9 walau basic sama-sama
        // terlihat. Basic hanya menjembatani jendela basic-only ke
        // jendela basic+nomor yang mulai dari 1.
        TreeSet<Integer> prevNum = new TreeSet<>(previous);
        prevNum.remove(0);
        TreeSet<Integer> curNum = new TreeSet<>(current);
        curNum.remove(0);
        if (prevNum.isEmpty() || curNum.isEmpty()) {
            TreeSet<Integer> numbered = prevNum.isEmpty() ? curNum : prevNum;
            boolean basicOnlySide = (prevNum.isEmpty()
                    && previous.contains(0))
                    || (curNum.isEmpty() && current.contains(0));
            return basicOnlySide && !numbered.isEmpty()
                    && numbered.first() == 1;
        }
        for (Integer n : curNum) {
            if (prevNum.contains(n)) return true;
        }
        return curNum.first() == prevNum.last() + 1
                || prevNum.first() == curNum.last() + 1;
    }
















    /**
     * Scan belum lengkap boleh diulang otomatis secara terbatas
     * sebelum waiting. Restart hanya membuang bukti scan parsial;
     * target/baseline/fase Klon tidak berubah dan hasil parsial tetap
     * tidak menjadi inventory atau izin membuat clone. Restart
     * mengulang perjalanan sederhana dari jangkar atas; dua kali
     * cukup untuk snapshot basi/duplikat sesaat, sesudah itu waiting
     * exact lebih cepat dan aman daripada berputar beberapa menit.
     */
    public static boolean cloneScanAutoRestartAllowed(int autoRestarts) {
        return autoRestarts >= 0 && autoRestarts < 2;
    }

    // Metode gulir scan. Bit dipakai agar satu metode yang tidak
    // menggerakkan jendela tidak diulang sampai scan menyerah, dan
    // agar bukti ujung hanya lahir sesudah metode independen dicoba.
    // Drag tengah lambat dan fling tengah versi awal adalah metode
    // berbeda dari fling koridor: grid virtualisasi dapat menolak
    // satu profil gesture tetapi menerima profil lain.
    public static final int SCAN_METHOD_GESTURE_0 = 1 << 1;
    public static final int SCAN_METHOD_GESTURE_1 = 1 << 2;
    public static final int SCAN_METHOD_GESTURE_2 = 1 << 3;
    public static final int SCAN_METHOD_SMALL_0 = 1 << 4;
    public static final int SCAN_METHOD_SMALL_1 = 1 << 5;
    public static final int SCAN_METHOD_SMALL_2 = 1 << 6;
    public static final int SCAN_METHOD_SEMANTIC = 1 << 7;
    public static final int SCAN_METHOD_DRAG_CENTER = 1 << 8;
    public static final int SCAN_METHOD_ORIGINAL_CENTER = 1 << 9;
    public static final int SCAN_METHOD_MULTI_RIGHT = 1 << 10;




    /**
     * Label baris tepi tetap label grid bila sebagian nyata bounds-nya
     * beririsan dengan GridView, walau pusat label sudah di luar
     * grid. Aturan pusat-di-dalam membuang nomor terakhir yang baru
     * sebagian terlihat (mis. baris baru sesudah Klon) dan membuat
     * union scan berhenti satu nomor sebelum inventory sebenarnya.
     * Irisan sangat kecil dari node basi di luar grid tetap ditolak.
     */
    public static boolean cloneLabelIntersectsGrid(
            int left, int top, int right, int bottom,
            int gridLeft, int gridTop, int gridRight, int gridBottom) {
        if (right <= left || bottom <= top
                || gridRight <= gridLeft || gridBottom <= gridTop) {
            return false;
        }
        int overlapW = Math.min(right, gridRight)
                - Math.max(left, gridLeft);
        int overlapH = Math.min(bottom, gridBottom)
                - Math.max(top, gridTop);
        if (overlapW <= 0 || overlapH <= 0) return false;
        int labelW = right - left;
        int labelH = bottom - top;
        return overlapW >= Math.max(8, labelW / 4)
                && overlapH >= Math.max(8, labelH / 4);
    }

    /** Fraksi tinggi label yang berada di dalam grid, 0..1. */
    public static float cloneLabelGridOverlapFraction(
            int top, int bottom, int gridTop, int gridBottom) {
        if (bottom <= top || gridBottom <= gridTop) return 0f;
        int overlap = Math.min(bottom, gridBottom)
                - Math.max(top, gridTop);
        if (overlap <= 0) return 0f;
        return Math.min(1f, overlap / (float) (bottom - top));
    }












    /**
     * Bukti target Klon terpisah dari inventory lengkap: nomor target
     * yang tidak ada di baseline exact sudah terlihat. Ini mencegah
     * Buat ulang nomor yang sudah dibuat, tetapi tidak membuka Klon
     * berikutnya dan tidak membuktikan ketiadaan ekstra.
     */
    public static boolean cloneScanTargetProven(boolean baselineKnown,
                                                TreeSet<Integer> baseline,
                                                TreeSet<Integer> observed,
                                                int target) {
        return baselineKnown && target >= 1 && observed != null
                && observed.contains(target)
                && (baseline == null || !baseline.contains(target));
    }

    /** Draft Pekerjaan 2 berbeda dari target Mulai yang terpasang. */
    public static boolean job2DraftMismatch(int draftFrom, int draftTo,
                                            int appliedFrom, int appliedTo) {
        int[] draft = normalizeDraftRange(draftFrom, draftTo, true);
        int[] applied = normalizeDraftRange(appliedFrom, appliedTo, true);
        return draft[0] != applied[0] || draft[1] != applied[1];
    }

    /**
     * Menerapkan draft adalah penyimpanan target lokal, bukan memulai
     * pekerjaan. Gerbang/mesin tetap mengunci Mulai, tetapi tidak boleh
     * membuat satu tap Pakai rentang yang sah gagal diam-diam (misalnya
     * gerbang kedaluwarsa di antara render dan tap). Hanya rentang sah
     * yang diterapkan; nilai sama persis dengan label tombol.
     */
    public static boolean job2RangeApplyAllowed(int draftFrom, int draftTo) {
        return draftFrom >= 1 && draftTo >= draftFrom
                && draftTo <= AUTO_MAX;
    }

    /** Log aman apply: hanya rentang dan keadaan gerbang/mesin. */
    public static String job2RangeApplyLog(boolean accepted,
                                           int draftFrom, int draftTo,
                                           int appliedFrom, int appliedTo,
                                           boolean gateOpen,
                                           boolean engineRunning,
                                           String source) {
        return "[job2-rentang] apply=" + (accepted ? "diterima" : "ditolak")
                + " sumber=" + (source == null || source.isEmpty()
                        ? "klik" : source)
                + " draft=" + draftFrom + "–" + draftTo
                + " target=" + appliedFrom + "–" + appliedTo
                + " gerbang=" + (gateOpen ? "terbuka" : "tertutup")
                + " mesin=" + (engineRunning ? "jalan" : "mati") + ".";
    }

    /**
     * Fallback sentuh Activity: hanya DOWN dan UP sama-sama di dalam
     * tombol dan klik normal belum menangani DOWN yang sama.
     */
    public static boolean job2ApplyFallbackClick(boolean downInside,
                                                 boolean upInside,
                                                 boolean alreadyHandled) {
        return downInside && upInside && !alreadyHandled;
    }

    /**
     * MainActivity resumed adalah bukti foreground aplikasi sendiri yang
     * otoritatif. Event aksesibilitas aplikasi lain yang datang terlambat
     * tidak boleh membaliknya dan memasang panel di atas MainActivity.
     */
    public static boolean ownAppForegroundAfterAccessibilityEvent(
            boolean mainActivityResumed) {
        return mainActivityResumed;
    }

    /**
     * Event jendela hanya penanda foreground, bukan penggerak workflow.
     * Package eksternal yang sama berulang tidak perlu merekonstruksi
     * panel lagi; tick terjadwal yang memajukan pekerjaan. Transisi
     * package, atau event pertama sesudah Tsuma sendiri di depan,
     * tetap diproses agar panel kembali tepat waktu.
     */
    public static boolean accessibilityWindowEventNeedsPanelReconcile(
            String previousPackage, String newPackage,
            boolean ownAppForeground) {
        if (newPackage == null || newPackage.isEmpty()) return false;
        return ownAppForeground
                || previousPackage == null
                || !previousPackage.equals(newPackage);
    }

    /** Id stabil tombol Pakai rentang, terpisah dari id kolom email. */
    public static int job2ApplyRangeViewId() {
        return 1_330_000;
    }

    // ------------------------------------------------------------ email

    /**
     * Keputusan dokumen: email siap bila mengandung tepat satu '@',
     * bagian lokal dan domain tidak kosong, dan berakhir ".com"
     * (tidak peka huruf besar/kecil). Spasi/kosong di mana pun ditolak.
     */
    public static boolean validEmail(String email) {
        if (email == null) return false;
        String e = email.trim();
        if (e.isEmpty() || e.length() > 254) return false;
        for (int i = 0; i < e.length(); i++) {
            if (Character.isWhitespace(e.charAt(i))) return false;
        }
        int at = e.indexOf('@');
        if (at <= 0 || at != e.lastIndexOf('@') || at == e.length() - 1) return false;
        String local = e.substring(0, at);
        String domain = e.substring(at + 1).toLowerCase(java.util.Locale.ROOT);
        if (local.startsWith(".") || local.endsWith(".") || local.contains("..")) return false;
        String[] labels = domain.split("\\.", -1);
        if (labels.length < 2) return false;
        for (String label : labels) {
            if (label.isEmpty() || label.startsWith("-") || label.endsWith("-")) return false;
            for (int i = 0; i < label.length(); i++) {
                char c = label.charAt(i);
                if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-')) return false;
            }
        }
        String tld = labels[labels.length - 1];
        if (tld.length() < 2) return false;
        for (int i = 0; i < tld.length(); i++) {
            char c = tld.charAt(i);
            if (c < 'a' || c > 'z') return false;
        }
        return true;
    }

    /** Nilai email yang boleh disimpan: hanya trim, tanpa mengubah alamat. */
    public static String normalizedEmailInput(String email) {
        return email == null ? "" : email.trim();
    }

    /**
     * Isi kolom yang sudah ada tetapi belum valid perlu diganti utuh saat
     * fokus, agar paste/ketik tidak menempel pada teks clipboard yang salah.
     * Email valid tidak ditandai: fokus biasa tidak boleh mengancamnya.
     */
    public static boolean emailInputNeedsReplacement(String email) {
        String value = normalizedEmailInput(email);
        return !value.isEmpty() && !validEmail(value);
    }

    /** ID view programatik stabil untuk kolom email satu nomor clone. */
    public static int emailFieldViewId(int number) {
        return 1_300_000 + number;
    }

    /** ID view programatik stabil untuk tombol hapus email nomor itu. */
    public static int emailClearViewId(int number) {
        return 1_310_000 + number;
    }

    /** ID view programatik stabil untuk kolom email bulk. */
    public static int bulkEmailViewId() {
        return 1_320_000;
    }

    /**
     * Email tersamar untuk tampilan/log: tidak pernah membocorkan utuh.
     * "joshua@gmail.com" -> "j***@gmail.com"; lokal satu huruf -> "***@…";
     * bukan email -> "***"; kosong/null -> "".
     */
    /**
     * Skor tombol MASUK / DAFTAR: label exact/id/clickable menang;
     * subtitle kalimat panjang "Masuk atau daftar menggunakan..."
     * bukan tombol walau mengandung kedua kata dan sama lebar.
     */
    public static int emailSubmitButtonScore(String label, String resId,
                                             boolean clickable,
                                             boolean buttonClass,
                                             int widthPx) {
        String l = label == null ? "" : label.trim().toLowerCase(java.util.Locale.ROOT);
        String id = resId == null ? "" : resId;
        boolean exact = l.equals("masuk / daftar") || l.equals("masuk/daftar");
        boolean idExact = id.endsWith("/btn_login_register")
                || id.equals("btn_login_register");
        if (!exact && !idExact) {
            if (!l.contains("masuk") || !l.contains("daftar")) return -1;
            if (l.length() > 24 || !clickable) return -1;
        }
        int score = Math.max(0, widthPx);
        if (exact) score += 100000;
        if (idExact) score += 200000;
        if (clickable) score += 10000;
        if (buttonClass) score += 5000;
        return score;
    }

    public static String maskEmail(String email) {
        if (email == null) return "";
        String s = email.trim();
        if (s.isEmpty()) return "";
        int at = s.indexOf('@');
        if (at <= 0 || at != s.lastIndexOf('@') || at == s.length() - 1) {
            return "***";
        }
        String local = s.substring(0, at);
        String domain = s.substring(at + 1);
        if (local.length() == 1) return "***@" + domain;
        return local.charAt(0) + "***@" + domain;
    }

    // ------------------------------------------------------------ bulk email

    /**
     * Baris email bulk dengan posisi dipertahankan: baris kosong di tengah
     * (dan di awal) tetap menjadi "" agar pasangan nomor–email tidak
     * bergeser. Hanya baris kosong di ekor yang dibuang, karena Enter
     * terakhir bukan target tambahan. Tiap baris di-trim.
     */
    public static List<String> bulkEmailLines(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        for (String line : normalized.split("\n", -1)) {
            out.add(line.trim());
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty()) {
            out.remove(out.size() - 1);
        }
        return out;
    }

    /**
     * Pasangkan baris bulk ke nomor secara berurutan tanpa menggeser:
     * baris kosong memetakan nomornya ke "" (jelas kosong), baris berlebih
     * diabaikan, dan nomor yang barisnya belum ada tidak masuk peta
     * (berbeda dari kosong — pemanggil tidak menimpanya).
     */
    public static LinkedHashMap<Integer, String> mapBulkEmails(
            List<Integer> numbers, String text) {
        LinkedHashMap<Integer, String> out = new LinkedHashMap<>();
        if (numbers == null) return out;
        List<String> lines = bulkEmailLines(text);
        int pairs = Math.min(numbers.size(), lines.size());
        for (int i = 0; i < pairs; i++) {
            Integer number = numbers.get(i);
            if (number != null) out.put(number, lines.get(i));
        }
        return out;
    }

    /**
     * Kebalikan mapBulkEmails untuk merekonstruksi draft bulk: satu baris
     * per nomor sesuai urutan, nomor tanpa email menjadi baris kosong di
     * posisinya (bukan dilewati), baris kosong di ekor dibuang.
     */
    public static String bulkEmailText(List<Integer> numbers,
                                       Map<Integer, String> emailByNumber) {
        if (numbers == null || numbers.isEmpty()) return "";
        List<String> lines = new ArrayList<>();
        for (Integer number : numbers) {
            String email = (number == null || emailByNumber == null)
                    ? null : emailByNumber.get(number);
            lines.add(email == null ? "" : email.trim());
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) {
            lines.remove(lines.size() - 1);
        }
        return String.join("\n", lines);
    }

    // ------------------------------------------------------------ halaman

    /** Halaman yang dikenali mesin; UNKNOWN berarti jangan mengetuk buta. */
    public enum Page {
        CLONE_MAIN, CLONE_WRONG_TAB, PICK_APP, RENAME_CLONE, LOGIN_EMAIL,
        LOGIN_PASSWORD, VMOS_HOME, OTHER_APP, UNKNOWN
    }

    /** Dialog yang boleh ditindak mesin hanya dalam konteks package benar. */
    public enum DialogKind {
        NONE, SYSTEM_NOTIFICATION, CLONE_NOTIFICATION, VMOS_NOTIFICATION,
        CLONE_RATING, VMOS_POLICY, CLONE_POLICY_CANCEL
    }

    public static DialogKind classifyDialog(boolean systemNotification,
                                            boolean inCloneApp,
                                            boolean cloneNotification,
                                            boolean cloneRating,
                                            boolean vmosPolicyContext,
                                            boolean policyText,
                                            boolean policyCancel) {
        return classifyDialog(systemNotification, inCloneApp,
                cloneNotification, false, cloneRating, vmosPolicyContext,
                policyText, policyCancel);
    }

    /**
     * Makna dialog menang atas root package semata. Sesudah sel clone exact
     * diketuk, izin notifikasi VMOS selalu dijawab Nanti saja dan kebijakan
     * VMOS selalu Setuju, baik root-nya package tamu maupun Clone App.
     * Batal kebijakan hanya untuk periksa Clone App di luar konteks itu.
     */
    public static DialogKind classifyDialog(boolean systemNotification,
                                            boolean inCloneApp,
                                            boolean cloneNotification,
                                            boolean vmosNotification,
                                            boolean cloneRating,
                                            boolean vmosPolicyContext,
                                            boolean policyText,
                                            boolean policyCancel) {
        if (systemNotification) return DialogKind.SYSTEM_NOTIFICATION;
        if (vmosNotification) return DialogKind.VMOS_NOTIFICATION;
        if (vmosPolicyContext && policyText) return DialogKind.VMOS_POLICY;
        if (inCloneApp && cloneRating) return DialogKind.CLONE_RATING;
        if (inCloneApp && cloneNotification) return DialogKind.CLONE_NOTIFICATION;
        if (inCloneApp && policyText && policyCancel) {
            return DialogKind.CLONE_POLICY_CANCEL;
        }
        return DialogKind.NONE;
    }

    public static final int NOTIFICATION_PERMISSION_NONE = 0;
    public static final int NOTIFICATION_PERMISSION_HANDLE = 1;
    public static final int NOTIFICATION_PERMISSION_WRONG_CLONE = 2;

    /**
     * Makna izin notifikasi, tanpa terpaku root package/posisi. Di dalam
     * clone virtualisasi dialog sistem dapat terbaca ber-package Clone
     * App, guest VMOS, {@code android}, atau permissioncontroller.
     * Yang menentukan adalah gabungan tanda: konteks clone exact (atau
     * jendela permissioncontroller tepercaya), teks izin + notifikasi,
     * dan pasangan tombol Izinkan/Allow dengan Nanti saja/Jangan
     * izinkan/Tolak/Deny. Bila dialog menyebut nomor clone, nomor itu
     * wajib sama dengan target; nomor lain tidak pernah diketuk.
     * Kebijakan, kode/captcha, dan dialog asing berpasangan tombol sama
     * bukan izin notifikasi.
     */
    public static int notificationPermissionDecision(
            String joinedText, boolean allowButton, boolean laterButton,
            boolean exactContext, boolean trustedSystemWindow,
            int targetNumber) {
        if ((!exactContext && !trustedSystemWindow)
                || !allowButton || !laterButton || joinedText == null) {
            return NOTIFICATION_PERMISSION_NONE;
        }
        String t = joinedText.trim().toLowerCase(java.util.Locale.ROOT);
        boolean notification = t.contains("notifikasi")
                || t.contains("notification");
        boolean permission = t.contains("izinkan") || t.contains("izin")
                || t.contains("allow") || t.contains("permission")
                || t.contains("mengirimkan") || t.contains("mengaktifkan");
        if (!notification || !permission) {
            return NOTIFICATION_PERMISSION_NONE;
        }
        if (t.contains("kebijakan layanan") || t.contains("kebijakan privasi")
                || t.contains("perjanjian pengguna") || t.contains("captcha")
                || t.contains("kode verifikasi") || t.contains("otp")
                || t.contains("verifikasi keamanan")) {
            return NOTIFICATION_PERMISSION_NONE;
        }
        Integer mentioned = cloneNumberMentioned(joinedText);
        if (mentioned != null && targetNumber > 0
                && mentioned.intValue() != targetNumber) {
            return NOTIFICATION_PERMISSION_WRONG_CLONE;
        }
        return NOTIFICATION_PERMISSION_HANDLE;
    }

    /** Nomor clone yang disebut dialog sistem, mis. VMOSCloud11. */
    public static Integer cloneNumberMentioned(String text) {
        if (text == null) return null;
        int at = text.indexOf(BASIC_LABEL);
        while (at >= 0) {
            int start = at + BASIC_LABEL.length();
            int end = start;
            while (end < text.length()
                    && text.charAt(end) >= '0' && text.charAt(end) <= '9') {
                end++;
            }
            if (end > start) {
                Integer n = parseCloneNumber(text.substring(at, end));
                if (n != null) return n;
            }
            at = text.indexOf(BASIC_LABEL, at + BASIC_LABEL.length());
        }
        return null;
    }

    /**
     * Teks error login nyata. Pilihan normal "Masuk dengan Kode
     * Verifikasi" dan tombol kecil "Dapatkan kode" bukan error dan bukan
     * tanda utama halaman.
     */
    public static boolean loginErrorText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty() || t.equals("masuk dengan kode verifikasi")
                || t.equals("dapatkan kode")
                || t.equals("kode verifikasi")) return false;
        String[] phrases = {
                "captcha", "verifikasi keamanan", "kata sandi salah",
                "password salah", "email salah", "email tidak valid",
                "kata sandi tidak valid", "akun tidak ditemukan",
                "terlalu banyak percobaan", "kode verifikasi salah",
                "kode verifikasi tidak valid", "kode verifikasi kedaluwarsa",
                "kode otp salah", "kode otp tidak valid",
                "verification code is incorrect", "incorrect verification code",
                "invalid verification code", "verification code expired",
                "login gagal", "masuk gagal", "gagal masuk"
        };
        for (String phrase : phrases) if (t.contains(phrase)) return true;
        return false;
    }

    /** Kapitalisasi email oleh keyboard/aplikasi bukan kegagalan isi. */
    public static boolean emailTextMatches(String shown, String target) {
        return shown != null && target != null
                && shown.trim().equalsIgnoreCase(target.trim());
    }

    /**
     * Bukti cloud 2.0.32: pasangan Jinasiimah@gmail.com benar, tetapi
     * kolom clone terbaca Jcnasccmah@gmacl.com (semua i berubah c).
     * Pola exact ini adalah hasil pengisian kita yang rusak oleh
     * keyboard/virtualisasi, bukan akun lain yang harus dilewati:
     * panjang sama, minimal satu beda, dan setiap beda hanya i -> c
     * (kapitalisasi bebas). Email lain tetap bukan pola ini.
     */
    public static boolean emailCorruptedTarget(String shown, String target) {
        if (shown == null || target == null) return false;
        String a = shown.trim();
        String b = target.trim();
        if (a.length() != b.length() || a.isEmpty()) return false;
        boolean changed = false;
        for (int i = 0; i < a.length(); i++) {
            char x = Character.toLowerCase(a.charAt(i));
            char y = Character.toLowerCase(b.charAt(i));
            if (x == y) continue;
            if (y == 'i' && x == 'c') { changed = true; continue; }
            return false;
        }
        return changed;
    }

    /** Captcha adalah cabang minta bantuan anata, bukan error/skip. */
    public static boolean captchaText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty() || t.equals("masuk dengan kode verifikasi")
                || t.equals("dapatkan kode")) return false;
        return t.contains("captcha")
                || t.contains("drag to complete the puzzle")
                || t.contains("geser untuk menyelesaikan puzzle")
                || t.contains("seret untuk menyelesaikan puzzle")
                || t.contains("complete the puzzle")
                || t.contains("selesaikan puzzle")
                || t.contains("verifikasi keamanan");
    }

    /**
     * Prompt kode verifikasi yang meminta anata memasukkan kode:
     * cabang minta bantuan seperti captcha, bukan error/skip.
     * Kode salah/tidak valid/kedaluwarsa tetap error login, dan
     * pilihan normal "Masuk dengan Kode Verifikasi"/"Dapatkan kode"
     * bukan prompt.
     */
    public static boolean verificationCodePromptText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.isEmpty() || t.equals("masuk dengan kode verifikasi")
                || t.equals("dapatkan kode")
                || t.equals("kode verifikasi")) return false;
        if (loginErrorText(t)) return false;
        return t.contains("masukkan kode verifikasi")
                || t.contains("masukkan kode otp")
                || t.contains("kode verifikasi telah dikirim")
                || t.contains("kode verifikasi dikirim")
                || t.contains("enter the verification code")
                || t.contains("enter verification code")
                || t.contains("verification code has been sent")
                || t.contains("verification code sent");
    }

    /** Bukti historis asli saja; dismiss promo bukan bukti historis. */
    public static boolean historicalCompletedEvidence(boolean runLatch,
                                                      boolean storeEvidence) {
        return runLatch || storeEvidence;
    }

    /** Konteks exact hanya dari ketukan sel exact, bukan tahap persisten. */
    public static boolean job2ExactLoginContextEvidence(boolean tapPending,
                                                        boolean tappedExact) {
        return tapPending || tappedExact;
    }

    public static final int LOGIN_PAGE_NONE = 0;
    public static final int LOGIN_PAGE_EMAIL = 1;
    public static final int LOGIN_PAGE_PASSWORD = 2;

    /**
     * Snapshot gabungan dapat memuat makna email dan kata sandi
     * sekaligus (jendela lama + jendela kini). Jendela foreground
     * (aktif/fokus) menang bila hanya satu yang foreground; bila
     * seri, tahap yang sedang diharapkan menang; email hanya
     * pilihan terakhir bila tidak ada pembeda.
     */
    public static int loginPageChoice(boolean emailMeaning,
                                      boolean passwordMeaning,
                                      boolean emailWindowForeground,
                                      boolean passwordWindowForeground,
                                      boolean stageExpectsEmail,
                                      boolean stageExpectsPassword) {
        if (!emailMeaning && !passwordMeaning) return LOGIN_PAGE_NONE;
        if (emailMeaning && !passwordMeaning) return LOGIN_PAGE_EMAIL;
        if (passwordMeaning && !emailMeaning) return LOGIN_PAGE_PASSWORD;
        if (emailWindowForeground && !passwordWindowForeground) {
            return LOGIN_PAGE_EMAIL;
        }
        if (passwordWindowForeground && !emailWindowForeground) {
            return LOGIN_PAGE_PASSWORD;
        }
        if (stageExpectsPassword && !stageExpectsEmail) {
            return LOGIN_PAGE_PASSWORD;
        }
        if (stageExpectsEmail && !stageExpectsPassword) {
            return LOGIN_PAGE_EMAIL;
        }
        return LOGIN_PAGE_EMAIL;
    }

    public static final int SEMANTIC_NO_CANDIDATE_WAIT = 0;
    public static final int SEMANTIC_NO_CANDIDATE_MASK_CONTINUE = 1;

    /**
     * Semantic tanpa kandidat exact: beri snapshot segar kesempatan
     * terbatas, lalu mask metode semantic untuk jendela ini dan
     * lanjut ke metode scroll berikutnya — bukan membuang metode
     * lain dengan return gagal.
     */
    public static int cloneScanSemanticNoCandidateDecision(int ticksSoFar) {
        return ticksSoFar < 3 ? SEMANTIC_NO_CANDIDATE_WAIT
                : SEMANTIC_NO_CANDIDATE_MASK_CONTINUE;
    }

    public static final int PROMO_DISMISS_RETRY = 0;
    public static final int PROMO_DISMISS_WAITING = 1;

    /** Tap dismiss promo yang ditolak sistem dibatasi, lalu waiting. */
    public static int promoDismissRejectDecision(int rejectsSoFar) {
        return rejectsSoFar >= 3 ? PROMO_DISMISS_WAITING
                : PROMO_DISMISS_RETRY;
    }

    /**
     * Rentang pending yang sudah lengkap (continuation 0) diadopsi
     * lalu selesai; hanya continuation negatif yang waiting.
     */
    public static boolean job1PendingRangeAdoptable(int continuation) {
        return continuation >= 0;
    }

    /** Status nomor yang dilewati atas pilihan eksplisit anata. */
    public static String job2SkippedStatus() {
        return "Dilewati";
    }

    /** Restore antrean: nomor selesai/dilewati tidak diantrekan lagi. */
    public static boolean job2RestoreQueueInclude(String status,
                                                  boolean waitingNumber,
                                                  boolean savedCurrent) {
        String st = status == null ? "" : status;
        if ("Selesai".equals(st) || job2SkippedStatus().equals(st)) {
            return false;
        }
        if (("Tidak ditemukan".equals(st) || "Gagal".equals(st))
                && !waitingNumber && !savedCurrent) {
            return false;
        }
        return true;
    }

    /** Hapus semua data hanya sukses bila semua bukti bersih terbukti. */
    public static boolean wipeCleanProof(boolean passwordCleared,
                                         boolean hasPasswordAfter,
                                         boolean sensitiveClipboardClean) {
        return passwordCleared && !hasPasswordAfter
                && sensitiveClipboardClean;
    }

    /** Pause footer tersedia selama mesin berjalan, termasuk waiting. */
    public static boolean enginePauseFooterEnabled(boolean running) {
        return running;
    }

    /**
     * Gesture Klon tertunda yang ditolak sebelum terkirim: tahap
     * VERIFY tanpa fase CONFIRM_SENT berarti Klon belum terkirim,
     * wajib kembali ke CONFIRM/waiting jujur segera.
     */
    public static boolean delayedKlonRejectedNeedsConfirm(
            boolean job1, boolean stageVerify, boolean confirmSent) {
        return job1 && stageVerify && !confirmSent;
    }

    /**
     * Sapaan beranda VMOS sesudah masuk. Bukti cloud 2.0.33:
     * "Senang bertemu denganmu" tampil di VMOSCloud15, tetapi penanda
     * home lama hanya mencari label Inggris/Beranda/Profil di root,
     * sehingga home tidak dikenali dan waiting error lama menang.
     */
    public static boolean vmosHomeGreetingText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.contains("senang bertemu denganmu")
                || t.contains("senang bertemu dengan anda")
                || t.contains("nice to meet you")
                || t.contains("glad to see you")
                || t.contains("welcome back");
    }

    /**
     * Judul daftar perangkat VMOS sesudah masuk (cloud 2.0.84
     * VMOSCloud39: "Semua Perangkat (0)"). Angka adalah jumlah
     * perangkat dan boleh berubah; kata generik "perangkat" saja
     * tidak cukup. Judul ini makna halaman sesudah login, bukan
     * halaman auth/grid Clone App.
     */
    public static boolean vmosDeviceListMarkerText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", " ");
        return t.matches("semua perangkat( \\(\\d+\\))?")
                || t.matches("perangkat saya( \\(\\d+\\))?")
                || t.matches("all devices( \\(\\d+\\))?")
                || t.matches("my devices( \\(\\d+\\))?");
    }

    /** Label navigasi/isi beranda VMOS; satu label saja tidak cukup. */
    public static boolean vmosHomeMarkerText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("home") || t.equals("beranda")
                || t.equals("discover") || t.equals("mine")
                || t.equals("milik saya")
                || vmosDeviceListMarkerText(text)
                || t.equals("profil") || t.equals("support")
                || t.equals("recharge now")
                || t.equals("limited-time")
                || t.equals("top-up bonus");
    }

    /**
     * Bukti home kuat: sapaan beranda, atau minimal dua penanda home
     * berbeda. Kolom email/kata sandi atau grid Clone App menolaknya
     * agar halaman auth/grid tidak diadopsi sebagai sudah masuk.
     */
    public static boolean vmosHomeEvidence(boolean greeting,
                                           int distinctMarkers,
                                           boolean authField,
                                           boolean cloneGrid) {
        return !authField && !cloneGrid
                && (greeting || distinctMarkers >= 2);
    }

    /** Label halaman akun VMOS sesudah masuk. */
    public static boolean vmosAccountMarkerText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(java.util.Locale.ROOT);
        return t.equals("akun saya") || t.equals("my account")
                || t.equals("milik saya") || t.equals("mine")
                || vmosDeviceListMarkerText(text)
                || t.equals("profil saya") || t.equals("my profile")
                || t.equals("profil") || t.equals("profile")
                || t.equals("keluar") || t.equals("logout")
                || t.equals("log out") || t.equals("sign out")
                || t.contains("pengaturan akun")
                || t.contains("account settings")
                || t.contains("id pengguna") || t.contains("user id");
    }

    /**
     * Halaman akun exact (cloud 2.0.81 VMOSCloud16): transisi sel
     * exact + email pasangan tampil exact non-editable + penanda
     * akun se-jendela adalah bukti sesi sudah masuk, walau package
     * akun berbeda dari package login terikat dan tidak ada penanda
     * home. Auth/captcha/error/email lain/grid menolaknya. Sesudah
     * MASUK ini juga halaman berikutnya yang sah menurut aturan
     * Joshua, tanpa refill/MASUK ulang.
     */
    public static boolean vmosAccountSessionEvidence(
            boolean exactTransition, boolean exactEmailDisplayed,
            boolean accountMarker, boolean authVisible,
            boolean cloneGrid, boolean captcha, boolean loginError,
            boolean otherEmailVisible) {
        return exactTransition && exactEmailDisplayed && accountMarker
                && !authVisible && !cloneGrid && !captcha
                && !loginError && !otherEmailVisible;
    }

    public static final int HOME_COMPLETION_NONE = 0;
    public static final int HOME_COMPLETION_DONE = 1;
    public static final int HOME_COMPLETION_ASK = 2;

    /**
     * Home dalam sesi clone exact sesudah submit email/kata sandi
     * (termasuk cabang captcha yang sudah lewat) adalah selesai,
     * walau snapshot gabungan masih membawa teks error lama. Captcha
     * yang masih tampil selalu menang dan tetap waiting captcha.
     * Home langsung tanpa submit hanya selesai bila email tampil
     * cocok atau anata menyetujuinya; selain itu tanya dulu karena
     * akun yang sudah masuk belum tentu akun pasangan nomor ini.
     * Error sungguhan tanpa bukti home tidak masuk keputusan ini dan
     * tetap waiting error oleh pemanggil.
     */
    public static int homeCompletionDecision(boolean exactSession,
                                             boolean homeEvidence,
                                             boolean captcha,
                                             boolean authPage,
                                             boolean cloneGrid,
                                             boolean emailSubmitted,
                                             boolean passwordSubmitted,
                                             boolean emailMatches,
                                             boolean homeApproved) {
        return homeCompletionDecision(exactSession, homeEvidence,
                captcha, authPage, cloneGrid, emailSubmitted,
                passwordSubmitted, emailMatches, homeApproved,
                false, false);
    }

    /**
     * Bukti cloud 2.0.71: satu nomor yang sebelumnya sudah Selesai
     * dibuka lagi dan langsung beranda VMOS, email pasangan exact,
     * tetapi status lama tertimpa Dikerjakan sebelum beranda dinilai.
     * Status selesai lama + pasangan exact adalah bukti akun nomor
     * ini; tanpa salah satunya tetap ASK, bukan sukses ditebak.
     */
    public static int homeCompletionDecision(boolean exactSession,
                                             boolean homeEvidence,
                                             boolean captcha,
                                             boolean authPage,
                                             boolean cloneGrid,
                                             boolean emailSubmitted,
                                             boolean passwordSubmitted,
                                             boolean emailMatches,
                                             boolean homeApproved,
                                             boolean previouslyCompleted,
                                             boolean pairingEmailExact) {
        return homeCompletionDecision(exactSession, homeEvidence,
                captcha, authPage, cloneGrid, emailSubmitted,
                passwordSubmitted, emailMatches, homeApproved,
                previouslyCompleted, pairingEmailExact, false);
    }

    /**
     * Daftar perangkat ("Semua Perangkat (0)") dalam sesi clone
     * exact dengan pasangan email exact adalah halaman sesudah
     * login yang spesifik. Bila penanda home lain/sapaan sudah
     * membuktikan home, clone itu selesai tanpa menunggu riwayat
     * Selesai lama yang memang belum tercatat pada rerun 39;
     * blocker auth/grid/captcha tetap menang.
     */
    public static int homeCompletionDecision(boolean exactSession,
                                             boolean homeEvidence,
                                             boolean captcha,
                                             boolean authPage,
                                             boolean cloneGrid,
                                             boolean emailSubmitted,
                                             boolean passwordSubmitted,
                                             boolean emailMatches,
                                             boolean homeApproved,
                                             boolean previouslyCompleted,
                                             boolean pairingEmailExact,
                                             boolean deviceListEvidence) {
        if (!exactSession || !homeEvidence || captcha
                || authPage || cloneGrid) {
            return HOME_COMPLETION_NONE;
        }
        if (emailSubmitted || passwordSubmitted
                || emailMatches || homeApproved
                || (previouslyCompleted && pairingEmailExact)
                || (deviceListEvidence && pairingEmailExact)) {
            return HOME_COMPLETION_DONE;
        }
        return HOME_COMPLETION_ASK;
    }

    /** Kolom auth basi yang tidak tampil tidak menolak beranda nyata. */
    public static boolean authFieldBlocksHome(boolean visible,
                                              boolean enabled,
                                              boolean onScreen) {
        return visible && enabled && onScreen;
    }

    /**
     * Recovery membuka nomor yang sama tidak boleh mereset budget:
     * reset membuat timeout beranda lambat berputar tanpa batas.
     * Nomor/run/keputusan user baru tetap mulai dari nol.
     */
    public static int recoveryBudgetAfterBegin(int recoveries,
                                               boolean recoveryReopen) {
        return recoveryReopen ? Math.max(0, recoveries) : 0;
    }

    /** Halaman produk VMOS yang terbukti tampil sesudah login. */
    public static boolean vmosPostLoginMarkerText(String text) {
        return text != null && text.trim().toLowerCase(java.util.Locale.ROOT)
                .contains("magic box");
    }

    public static final int ALREADY_LOGGED_IN_NONE = 0;
    public static final int ALREADY_LOGGED_IN_WAIT = 1;
    public static final int ALREADY_LOGGED_IN_DONE = 2;

    /**
     * Bukti cloud 2.0.72: clone yang sebelumnya Selesai dibuka lagi
     * dari sel exact, pasangan email exact, tetapi halaman sesudah
     * login terbaca UNKNOWN (beranda WebView/canvas atau produk
     * Magic Box ber-root host), bukan sapaan/dua penanda home.
     * UNKNOWN semata tidak pernah sukses. Selesai hanya bila transisi
     * sel exact, status Selesai lama, pasangan exact, root guest
     * terikat/host, dan konten terlihat bergabung; auth tampil,
     * grid/halaman host, captcha, error, dialog asing, atau email
     * lain menolaknya. Magic Box adalah makna sesudah login yang
     * sudah terbukti sehingga cukup menetap singkat; UNKNOWN generik
     * wajib menetap lama tanpa auth/dialog muncul agar splash atau
     * halaman lambat tidak ditebak sebagai sudah masuk.
     */
    public static int alreadyLoggedInUnknownPageDecision(
            boolean exactTapTransition,
            boolean previouslyCompleted,
            boolean pairingEmailExact,
            boolean rootBoundGuestOrHost,
            boolean visibleContent,
            boolean postLoginMarker,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            int stableTicks,
            long stableElapsedMs) {
        if (!exactTapTransition || !previouslyCompleted
                || !pairingEmailExact || !rootBoundGuestOrHost
                || !visibleContent || authVisible
                || cloneGridOrHostPage || captcha || loginError
                || foreignDialog || otherEmailVisible) {
            return ALREADY_LOGGED_IN_NONE;
        }
        long requiredMs = postLoginMarker ? 1800L : 20000L;
        return stableTicks >= 3 && stableElapsedMs >= requiredMs
                ? ALREADY_LOGGED_IN_DONE : ALREADY_LOGGED_IN_WAIT;
    }

    /**
     * Cloud 2.0.84 rentang 39: clone exact terbuka langsung ke
     * "Semua Perangkat (0)" ber-root host, tanpa refill/MASUK dan
     * tanpa riwayat Selesai karena run sebelumnya berhenti di
     * waiting verifikasi. Judul daftar perangkat adalah makna
     * sesudah login yang spesifik, jadi riwayat lama tidak dituntut
     * bila transisi sel exact, pasangan email exact, kontinuitas
     * root host/guest terikat/jendela sesi, dan konten terlihat
     * bergabung serta menetap singkat. Blocker hanya yang se-scope
     * jendela perangkat/foreground yang dinilai pemanggil; id promo
     * parsial/basi tidak masuk keputusan ini karena promo utuh
     * ditangani jalur promo sebelum halaman bawah diverifikasi.
     */
    public static int alreadyLoggedInDevicePageDecision(
            boolean exactTapTransition,
            boolean pairingEmailExact,
            boolean sessionContinuity,
            boolean deviceListMarker,
            boolean visibleContent,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            int stableTicks,
            long stableElapsedMs) {
        if (!exactTapTransition || !pairingEmailExact
                || !sessionContinuity || !deviceListMarker
                || !visibleContent || authVisible
                || cloneGridOrHostPage || captcha || loginError
                || foreignDialog || otherEmailVisible) {
            return ALREADY_LOGGED_IN_NONE;
        }
        return stableTicks >= 3 && stableElapsedMs >= 1800L
                ? ALREADY_LOGGED_IN_DONE : ALREADY_LOGGED_IN_WAIT;
    }

    public static final int PROMO_ACTIVITY_NONE = 0;
    public static final int PROMO_ACTIVITY_WAIT = 1;
    public static final int PROMO_ACTIVITY_DISMISS = 2;

    private static boolean promoBoundsValid(int[] b) {
        return b != null && b.length == 4 && b[2] > b[0] && b[3] > b[1];
    }

    private static boolean promoLargeCentered(int[] b, int screenW,
                                              int screenH) {
        if (!promoBoundsValid(b)) return false;
        int width = b[2] - b[0];
        int height = b[3] - b[1];
        int centerX = (b[0] + b[2]) / 2;
        return width >= screenW * 0.55f
                && height >= screenH * 0.35f
                && Math.abs(centerX - screenW / 2) <= screenW * 0.12f
                && b[1] >= 0 && b[1] <= screenH * 0.35f
                && b[3] >= screenH * 0.55f && b[3] <= screenH;
    }

    private static boolean promoOverlap(int[] a, int[] b) {
        return promoBoundsValid(a) && promoBoundsValid(b)
                && Math.min(a[2], b[2]) > Math.max(a[0], b[0])
                && Math.min(a[3], b[3]) > Math.max(a[1], b[1]);
    }

    /**
     * Struktur dialog promo image-only sesudah login (bukti cloud
     * 2.0.73 VMOSCloud40): operate_container/activity_img/viewPager
     * besar terpusat [66,175][654,995] dan close_activity kecil
     * terpusat di bawahnya [333,1023][387,1077] pada 720×1280,
     * root host tanpa teks. Geometri relatif, bukan koordinat tetap:
     * wadah/gambar/pager wajib besar, saling tumpang tindih, dan
     * tombol tutup wajib kecil di bawah pager dekat tengah layar.
     */
    public static boolean promoActivityStructureEvidence(
            int screenW, int screenH, int[] operate, int[] image,
            int[] pager, int[] close) {
        if (screenW <= 0 || screenH <= 0
                || !promoLargeCentered(operate, screenW, screenH)
                || !promoLargeCentered(image, screenW, screenH)
                || !promoLargeCentered(pager, screenW, screenH)
                || !promoBoundsValid(close)
                || !promoOverlap(operate, image)
                || !promoOverlap(operate, pager)
                || !promoOverlap(image, pager)) {
            return false;
        }
        int closeWidth = close[2] - close[0];
        int closeHeight = close[3] - close[1];
        int closeCenterX = (close[0] + close[2]) / 2;
        return closeWidth >= screenW * 0.03f
                && closeWidth <= screenW * 0.18f
                && closeHeight >= screenH * 0.02f
                && closeHeight <= screenH * 0.12f
                && Math.abs(closeCenterX - screenW / 2)
                        <= screenW * 0.12f
                && close[1] >= pager[3] - screenH * 0.03f
                && close[1] <= pager[3] + screenH * 0.15f
                && close[3] <= screenH;
    }

    /**
     * Dialog promo hanya boleh ditutup sekali dalam konteks
     * sudah-login exact: transisi sel exact + status Selesai lama +
     * pasangan email exact + root host/guest terikat + fokus sesi +
     * struktur promo tanpa teks. Auth tampil, grid/halaman host,
     * captcha, error, dialog asing, atau email lain menolaknya
     * (waiting, bukan dismiss/selesai). Sesudah dismiss, halaman di
     * bawahnya tetap wajib diverifikasi jalur home/UNKNOWN biasa;
     * promo yang masih tampil sesudah batas verifikasi tidak
     * ditutup ulang dan tidak dinyatakan selesai dari promo semata.
     */
    public static int promoActivityDecision(
            boolean exactTapTransition,
            boolean previouslyCompleted,
            boolean pairingEmailExact,
            boolean rootBoundGuestOrHost,
            boolean focusEvidence,
            boolean structureEvidence,
            boolean promoTextEmpty,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            boolean alreadyDismissed,
            int stableTicks,
            long stableElapsedMs,
            long dismissedElapsedMs) {
        return promoActivityDecision(exactTapTransition,
                previouslyCompleted, pairingEmailExact,
                rootBoundGuestOrHost, focusEvidence, structureEvidence,
                promoTextEmpty, authVisible, cloneGridOrHostPage,
                captcha, loginError, foreignDialog, otherEmailVisible,
                alreadyDismissed, stableTicks, stableElapsedMs,
                dismissedElapsedMs, false);
    }

    /**
     * Bukti cloud 2.0.74: status Selesai lama VMOSCloud40 sudah
     * tertimpa Menunggu/Gagal oleh recheck gagal sebelumnya, jadi
     * gate promo 2.0.74 menolak dan recovery berputar sampai Gagal.
     * Bukti historis persisten (Store) adalah jalur utama; bila
     * bukti itu pun sudah hilang sebelum perbaikan ini, promo exact
     * tetap boleh ditutup sekali hanya dari gabungan aman: transisi
     * sel exact + pasangan email exact + struktur promo exact tanpa
     * teks + fokus guest MainActivity/sesi virtualisasi terikat +
     * tanpa auth/grid/captcha/error/dialog asing/email lain, dan
     * menetap lebih lama (3 tick/1,8 detik) daripada jalur historis.
     * Dismiss bukan sukses: halaman di bawahnya tetap wajib
     * diverifikasi jalur home/UNKNOWN biasa, dan blocker apa pun
     * tetap menolak (waiting, bukan dismiss/selesai palsu).
     */
    public static int promoActivityDecision(
            boolean exactTapTransition,
            boolean previouslyCompleted,
            boolean pairingEmailExact,
            boolean rootBoundGuestOrHost,
            boolean focusEvidence,
            boolean structureEvidence,
            boolean promoTextEmpty,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            boolean alreadyDismissed,
            int stableTicks,
            long stableElapsedMs,
            long dismissedElapsedMs,
            boolean guestMainActivityFocus) {
        if (!exactTapTransition
                || !(previouslyCompleted || guestMainActivityFocus)
                || !pairingEmailExact || !rootBoundGuestOrHost
                || !focusEvidence || !structureEvidence
                || !promoTextEmpty || authVisible
                || cloneGridOrHostPage || captcha || loginError
                || foreignDialog || otherEmailVisible) {
            return PROMO_ACTIVITY_NONE;
        }
        if (alreadyDismissed) {
            return dismissedElapsedMs < 10000L
                    ? PROMO_ACTIVITY_WAIT : PROMO_ACTIVITY_NONE;
        }
        if (previouslyCompleted) {
            return stableTicks >= 2 && stableElapsedMs >= 600L
                    ? PROMO_ACTIVITY_DISMISS : PROMO_ACTIVITY_WAIT;
        }
        return stableTicks >= 3 && stableElapsedMs >= 1800L
                ? PROMO_ACTIVITY_DISMISS : PROMO_ACTIVITY_WAIT;
    }

    /**
     * Promo di atas halaman daftar perangkat exact: judul
     * "Semua Perangkat (0)" yang terlihat dalam snapshot gabungan
     * adalah bukti halaman sesudah login di bawah promo, setara
     * fokus guest MainActivity untuk fallback dismiss sekali.
     * Dismiss tetap bukan sukses; halaman perangkat diverifikasi
     * sesudahnya dan blocker se-scope tetap menolak.
     */
    public static int promoActivityDecision(
            boolean exactTapTransition,
            boolean previouslyCompleted,
            boolean pairingEmailExact,
            boolean rootBoundGuestOrHost,
            boolean focusEvidence,
            boolean structureEvidence,
            boolean promoTextEmpty,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            boolean alreadyDismissed,
            int stableTicks,
            long stableElapsedMs,
            long dismissedElapsedMs,
            boolean guestMainActivityFocus,
            boolean deviceListEvidence) {
        return promoActivityDecision(exactTapTransition,
                previouslyCompleted, pairingEmailExact,
                rootBoundGuestOrHost, focusEvidence, structureEvidence,
                promoTextEmpty, authVisible, cloneGridOrHostPage,
                captcha, loginError, foreignDialog, otherEmailVisible,
                alreadyDismissed, stableTicks, stableElapsedMs,
                dismissedElapsedMs,
                guestMainActivityFocus || deviceListEvidence);
    }

    /**
     * Teks halaman sesudah login di bawah promo (daftar perangkat,
     * Milik Saya, penanda home/akun) dalam snapshot gabungan bukan
     * teks dialog promo dan tidak boleh membuat promoTextEmpty
     * false. Teks lain se-jendela promo tetap menolak dismiss.
     */
    public static boolean promoTextBlocksDismiss(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        return !vmosDeviceListMarkerText(text)
                && !vmosHomeMarkerText(text)
                && !vmosAccountMarkerText(text)
                && !vmosHomeGreetingText(text)
                && !vmosPostLoginMarkerText(text);
    }

    /**
     * Cloud 2.0.76: snapshot UNKNOWN root/active/focused host,
     * candidate 1/3, hanya 5 node, dan id promo yang terbaca hanya
     * satu close_activity visible/enabled; operate/image/pager
     * tidak ada di pohon aksesibilitas (bukan cap node). Bukti
     * close-only hanya sah bila tepat satu close, nol id struktur,
     * dan geometri close kecil terpusat di bagian bawah layar.
     */
    public static boolean promoCloseOnlyStructureEvidence(
            int screenW, int screenH, int[] close,
            int operateCount, int imageCount, int pagerCount,
            int closeCount, int closeVisibleCount,
            int closeEnabledCount) {
        if (screenW <= 0 || screenH <= 0
                || operateCount != 0 || imageCount != 0
                || pagerCount != 0 || closeCount != 1
                || closeVisibleCount != 1 || closeEnabledCount != 1
                || !promoBoundsValid(close)) {
            return false;
        }
        int closeWidth = close[2] - close[0];
        int closeHeight = close[3] - close[1];
        int closeCenterX = (close[0] + close[2]) / 2;
        return closeWidth >= screenW * 0.03f
                && closeWidth <= screenW * 0.18f
                && closeHeight >= screenH * 0.02f
                && closeHeight <= screenH * 0.12f
                && Math.abs(closeCenterX - screenW / 2)
                        <= screenW * 0.12f
                && close[1] >= screenH * 0.55f
                && close[3] <= screenH;
    }

    /**
     * Close-only tidak pernah sukses sendiri. Ia hanya boleh
     * ditutup sekali sesudah menetap bila transisi sel exact,
     * pasangan email exact, root host, fokus host/sesi, struktur
     * close-only exact tanpa teks, dan tidak ada auth/grid/
     * captcha/error/dialog asing/email lain dalam scope. Sesudah
     * dismiss halaman bawah tetap diverifikasi jalur biasa; promo
     * persisten sesudah batas bukan dismiss ulang/selesai.
     */
    public static int promoCloseOnlyDecision(
            boolean exactTapTransition,
            boolean pairingEmailExact,
            boolean rootHost,
            boolean focusEvidence,
            boolean closeOnlyEvidence,
            boolean promoTextEmpty,
            boolean authVisible,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            boolean alreadyDismissed,
            int stableTicks,
            long stableElapsedMs,
            long dismissedElapsedMs) {
        if (!exactTapTransition || !pairingEmailExact || !rootHost
                || !focusEvidence || !closeOnlyEvidence
                || !promoTextEmpty || authVisible
                || cloneGridOrHostPage || captcha || loginError
                || foreignDialog || otherEmailVisible) {
            return PROMO_ACTIVITY_NONE;
        }
        if (alreadyDismissed) {
            return dismissedElapsedMs < 10000L
                    ? PROMO_ACTIVITY_WAIT : PROMO_ACTIVITY_NONE;
        }
        return stableTicks >= 3 && stableElapsedMs >= 1800L
                ? PROMO_ACTIVITY_DISMISS : PROMO_ACTIVITY_WAIT;
    }

    /**
     * Popup rewards image-only (cloud 2.0.85 rentang 39, kreatif
     * "Exclusive Rewards/Join Now" tanpa node teks): wadah/gambar
     * besar terpusat tanpa viewPager carousel, tombol tutup kecil
     * di bawah-tengah wadah atau di sudut kanan-atasnya. Geometri
     * relatif layar, bukan koordinat tetap. Salah satu dari
     * container/image boleh hilang dari pohon aksesibilitas asal
     * yang tampil besar terpusat; bila keduanya tampil wajib saling
     * tumpang tindih. Ini bukti struktur saja: sesi exact, teks
     * kosong, dan blocker dinilai pemanggil/keputusan tahap.
     */
    public static boolean promoRewardsStructureEvidence(
            int screenW, int screenH, int[] container, int[] image,
            int[] close) {
        if (screenW <= 0 || screenH <= 0 || !promoBoundsValid(close)) {
            return false;
        }
        int[] large = null;
        if (promoLargeCentered(container, screenW, screenH)) {
            large = container;
        }
        if (promoLargeCentered(image, screenW, screenH)
                && (large == null
                        || (image[2] - image[0]) * (image[3] - image[1])
                                > (large[2] - large[0])
                                        * (large[3] - large[1]))) {
            large = image;
        }
        if (large == null) return false;
        if (promoBoundsValid(container) && promoBoundsValid(image)
                && !promoOverlap(container, image)) {
            return false;
        }
        int closeWidth = close[2] - close[0];
        int closeHeight = close[3] - close[1];
        if (closeWidth < screenW * 0.03f
                || closeWidth > screenW * 0.18f
                || closeHeight < screenH * 0.02f
                || closeHeight > screenH * 0.12f) {
            return false;
        }
        int closeCenterX = (close[0] + close[2]) / 2;
        int closeCenterY = (close[1] + close[3]) / 2;
        boolean bottomCenter =
                Math.abs(closeCenterX - screenW / 2)
                        <= screenW * 0.12f
                && close[1] >= large[3] - screenH * 0.03f
                && close[1] <= large[3] + screenH * 0.15f
                && close[3] <= screenH;
        boolean topRight = closeCenterX >= large[2] - screenW * 0.18f
                && closeCenterX <= large[2] + screenW * 0.06f
                && closeCenterY >= large[1] - screenH * 0.05f
                && closeCenterY <= large[1] + screenH * 0.15f;
        return bottomCenter || topRight;
    }

    public static final int PROMO_STAGE_NONE = 0;
    public static final int PROMO_STAGE_WAIT = 1;
    public static final int PROMO_STAGE_DISMISS = 2;
    public static final int PROMO_STAGE_SUCCESS = 3;

    /**
     * Popup promo exact di tengah tahap login (cloud 2.0.85:
     * sesudah fill-email exact/close-kb rentang 39 stuck, tidak
     * selesai dan tidak lanjut 40 karena jalur promo lama hanya
     * dinilai sebelum submit). Keputusan menurut tahap:
     * sebelum MASUK tertekan popup ditutup tepat sekali lalu tahap
     * asal melanjutkan halaman di bawahnya (tanpa refill email/
     * kata sandi, tanpa submit ulang); sesudah MASUK tertekan dan
     * halaman kata sandi sudah berubah, popup image-only itu
     * sendiri adalah halaman berikutnya menurut aturan Joshua,
     * jadi sukses tanpa dismiss/refill/MASUK ulang. Bila sesudah
     * MASUK halaman auth masih terklasifikasi tampil, popup hanya
     * ditutup sekali dan verifikasi halaman bawah yang memutuskan.
     * Sesi clone exact + bukti email exact/submit + struktur promo
     * tanpa teks wajib; grid/captcha/error/dialog asing/email lain
     * se-scope selalu menolak. Auth di bawah popup bukan blocker
     * dismiss karena memang halaman asal tahap itu.
     */
    public static int promoStageDecision(
            boolean passwordSubmitted,
            boolean exactSession,
            boolean emailExactEvidence,
            boolean structureEvidence,
            boolean promoTextEmpty,
            boolean stillAuthPage,
            boolean cloneGridOrHostPage,
            boolean captcha,
            boolean loginError,
            boolean foreignDialog,
            boolean otherEmailVisible,
            boolean alreadyDismissed,
            int stableTicks,
            long stableElapsedMs,
            long dismissedElapsedMs) {
        if (!exactSession || !emailExactEvidence || !structureEvidence
                || !promoTextEmpty || cloneGridOrHostPage || captcha
                || loginError || foreignDialog || otherEmailVisible) {
            return PROMO_STAGE_NONE;
        }
        if (passwordSubmitted && !stillAuthPage) {
            return stableTicks >= 2 && stableElapsedMs >= 1200L
                    ? PROMO_STAGE_SUCCESS : PROMO_STAGE_WAIT;
        }
        if (alreadyDismissed) {
            return dismissedElapsedMs < 10000L
                    ? PROMO_STAGE_WAIT : PROMO_STAGE_NONE;
        }
        return stableTicks >= 3 && stableElapsedMs >= 1800L
                ? PROMO_STAGE_DISMISS : PROMO_STAGE_WAIT;
    }

    /**
     * Snapshot Pekerjaan 2 menggabungkan banyak jendela: guest fokus
     * dapat kosong, promo ber-root host, dan grid/auth host basi masih
     * terdaftar di jendela lain yang tidak aktif. Blocker promo hanya
     * sah dari jendela promo itu sendiri atau jendela foreground
     * aktif/fokus; label grid/auth basi di belakang promo tidak boleh
     * menolak dismiss exact (akar cloud 2.0.75 masih recovery).
     */
    public static boolean promoBlockerInScope(int blockerWindowIndex,
                                              int promoWindowIndex,
                                              boolean blockerWindowActive,
                                              boolean blockerWindowFocused) {
        return promoWindowIndex >= 0
                && (blockerWindowIndex == promoWindowIndex
                        || blockerWindowActive || blockerWindowFocused);
    }

    /**
     * Fokus guest tidak boleh hilang hanya karena jendela host promo
     * juga aktif dan menimpa activePackage snapshot: package/judul
     * fokus dinilai terpisah dari package/judul aktif.
     */
    public static boolean promoGuestMainFocusEvidence(
            boolean focusedGuestAdoptable,
            boolean focusedTitleMainActivity,
            boolean activeTitleMainActivity,
            boolean rootBoundGuest,
            boolean promoHostWindowFocused) {
        return focusedGuestAdoptable || focusedTitleMainActivity
                || activeTitleMainActivity || rootBoundGuest
                || promoHostWindowFocused;
    }

    /**
     * Grid host basi dalam snapshot gabungan dapat mengklasifikasi
     * halaman CLONE_MAIN walaupun promo exact tampil di atas sesi
     * guest fokus. Dalam konteks belum submit, id promo yang hadir
     * wajib tetap dinilai jalur promo; halaman auth/home normal
     * tidak diganggu gerbang ini.
     */
    public static boolean promoPageGateAllowsTick(
            boolean pageUnknownOrOtherApp,
            boolean pageCloneMain,
            boolean promoIdsPresent,
            boolean submittedThisRun) {
        return !submittedThisRun && (pageUnknownOrOtherApp
                || (pageCloneMain && promoIdsPresent));
    }

    /** Jendela berisi id promo exact didahulukan saat merge cap node. */
    public static int promoWindowMergePriority(boolean exactLoginContext,
                                               boolean promoIdsPresent) {
        return exactLoginContext && promoIdsPresent ? 1 : 0;
    }

    public static final int EMAIL_SUBMIT_READY = 0;
    public static final int EMAIL_SUBMIT_REPAIR = 1;
    public static final int EMAIL_SUBMIT_WAIT = 2;

    /**
     * Gerbang sebelum MASUK / DAFTAR: kolom wajib terbaca dan exact
     * (kapitalisasi saja boleh beda). Kolom hilang/mismatch tidak
     * pernah submit; mismatch diperbaiki terbatas lalu waiting.
     */
    public static int emailSubmitDecision(boolean fieldPresent,
                                          boolean exactMatch,
                                          int repairCycles) {
        if (!fieldPresent) return EMAIL_SUBMIT_WAIT;
        if (exactMatch) return EMAIL_SUBMIT_READY;
        return repairCycles < 2 ? EMAIL_SUBMIT_REPAIR : EMAIL_SUBMIT_WAIT;
    }

    /**
     * Latch email generik untuk pasangan apa pun. Sekali isi kolom
     * terbukti exact, snapshot berikutnya yang tidak terbaca (kolom
     * hilang/sesaat belum terender) tidak membatalkan bukti itu dan
     * tidak boleh mengembalikan tahap ke focus/fill/paste: langsung
     * submit sekali. Hanya mismatch nyata yang terbaca membatalkan
     * latch, diperbaiki terbatas lalu waiting.
     */
    public static int emailLatchDecision(boolean exactLatchProven,
                                         boolean fieldPresent,
                                         boolean exactMatch,
                                         int repairCycles) {
        if (exactMatch) return EMAIL_SUBMIT_READY;
        if (!fieldPresent) {
            return exactLatchProven
                    ? EMAIL_SUBMIT_READY : EMAIL_SUBMIT_WAIT;
        }
        return repairCycles < 2 ? EMAIL_SUBMIT_REPAIR : EMAIL_SUBMIT_WAIT;
    }

    /**
     * Skor kandidat kolom email. Isi exact pasangan nomor ini adalah
     * bukti terkuat dan wajib mengalahkan duplikat placeholder basi:
     * placeholder mendapat skor hint exact, sedangkan kolom terisi
     * exact dapat kehilangan hint itu di snapshot virtualisasi.
     * Email valid lain tetap di atas placeholder agar keadaan email
     * lain terbaca jujur, tetapi tidak pernah mengalahkan exact.
     */
    public static int emailFieldScore(boolean emailId, boolean exactHint,
                                      boolean editable, boolean focused,
                                      boolean visibleEnabled,
                                      boolean exactTargetText,
                                      boolean validEmailText) {
        // Snapshot gabungan clone virtualisasi dapat membawa kolom
        // auth lama yang tidak tampil di belakang beranda. Kolom itu
        // bukan halaman login saat ini dan tidak boleh diisi/dinilai.
        if (!visibleEnabled) return -1;
        int score = 0;
        if (emailId) score += 40;
        if (exactHint) score += 30;
        if (editable) score += 20;
        if (focused) score += 10;
        if (visibleEnabled) score += 5;
        if (validEmailText) score += 60;
        if (exactTargetText) score += 60;
        return score;
    }

    public static final int FILL_PHASE_START = 0;
    public static final int FILL_PHASE_SET_TEXT_VERIFY = 1;
    public static final int FILL_PHASE_PASTE_VERIFY = 2;
    public static final int FILL_PHASE_FINISHED = 3;

    public static final int FILL_DECISION_DONE = 0;
    public static final int FILL_DECISION_FOCUS_ONCE = 1;
    public static final int FILL_DECISION_SET_TEXT_ONCE = 2;
    public static final int FILL_DECISION_VERIFY_WAIT = 3;
    public static final int FILL_DECISION_CLIPBOARD_PASTE_ONCE = 4;
    public static final int FILL_DECISION_FAILED_CODED = 5;

    /**
     * Satu pengisian = satu keputusan imperatif, bukan loop event:
     * tap/focus kolom target sekali, direct ACTION_SET_TEXT penuh
     * sekali, verifikasi exact/masked, dan clipboard+ACTION_PASTE
     * hanya bila set-text mengembalikan false. Dispatch diterima
     * tetapi isi tidak terbukti sesudah tick verifikasi adalah gagal
     * berkode/waiting, bukan alasan paste/refocus berulang. Latch
     * exact/masked selalu DONE sehingga pemanggil langsung submit
     * sekali dan snapshot sesaat tidak membuka pengisian lagi.
     */
    /**
     * Jendela verifikasi berbasis waktu, bukan jumlah tick snapshot.
     * Clone virtualisasi dapat mengekspos placeholder basi beberapa
     * detik sesudah dispatch diterima; exact/masked yang muncul lebih
     * awal tetap selesai seketika di pemanggil. Batas ini hanya
     * menunda keputusan gagal/fallback, tidak membuka refill/repaste.
     */
    public static boolean fillVerifyReady(long elapsedMs, boolean isEmail) {
        return elapsedMs >= (isEmail ? 6000L : 8000L);
    }

    public static int fillDispatchDecision(boolean latchProven,
                                           boolean fieldMatches,
                                           boolean fieldFocused,
                                           boolean focusAttempted,
                                           int phase,
                                           boolean setTextAccepted,
                                           boolean verifyReady) {
        if (latchProven || fieldMatches) return FILL_DECISION_DONE;
        if (phase == FILL_PHASE_START) {
            return !fieldFocused && !focusAttempted
                    ? FILL_DECISION_FOCUS_ONCE
                    : FILL_DECISION_SET_TEXT_ONCE;
        }
        if (phase == FILL_PHASE_SET_TEXT_VERIFY) {
            if (!verifyReady) return FILL_DECISION_VERIFY_WAIT;
            return setTextAccepted
                    ? FILL_DECISION_FAILED_CODED
                    : FILL_DECISION_CLIPBOARD_PASTE_ONCE;
        }
        if (phase == FILL_PHASE_PASTE_VERIFY) {
            return verifyReady
                    ? FILL_DECISION_FAILED_CODED
                    : FILL_DECISION_VERIFY_WAIT;
        }
        return FILL_DECISION_FAILED_CODED;
    }

    /** Tombol boleh diketuk bila terlihat utuh di atas keyboard. */
    public static boolean submitButtonUsable(boolean visible, boolean enabled,
                                             int buttonTop, int buttonBottom,
                                             boolean keyboardVisible,
                                             int keyboardTop) {
        if (!visible || !enabled || buttonBottom <= buttonTop) return false;
        return !keyboardVisible || buttonBottom <= keyboardTop + 2;
    }

    public static final int LOGIN_VERIFY_WAIT = 0;
    public static final int LOGIN_VERIFY_SUCCESS = 1;
    public static final int LOGIN_VERIFY_FAILED = 2;
    public static final int LOGIN_VERIFY_ASK = 3;

    /**
     * Bukti halaman berikutnya sesudah MASUK. Identitas clone exact,
     * email exact, kata sandi masked, dan dispatch MASUK sekali sudah
     * dibuktikan sebelum tahap ini; halaman sesudahnya boleh beranda,
     * halaman produk seperti VMOS Magic Box, atau halaman UNKNOWN lain
     * ber-root guest/host. Root/package halaman berikutnya tidak perlu
     * dikenali. Snapshot kosong, aplikasi Tsuma sendiri, jendela sistem,
     * halaman auth, dan grid Clone App bukan bukti perubahan sukses.
     */
    public static boolean loginNextPageEvidence(
            boolean exactCloneContextEstablished,
            boolean visibleContent,
            boolean rootOwnSystemOrEmpty,
            boolean stillAuthPage,
            boolean cloneGrid,
            boolean rootBoundGuestOrHost) {
        // Halaman berikutnya boleh apa pun (Magic Box/UNKNOWN),
        // tetapi root-nya tetap harus guest terikat clone exact ini
        // atau host Clone App. Launcher/aplikasi asing sesudah
        // MASUK (clone crash, notifikasi) bukan halaman berikutnya.
        return exactCloneContextEstablished && visibleContent
                && !rootOwnSystemOrEmpty && !stillAuthPage && !cloneGrid
                && rootBoundGuestOrHost;
    }

    /**
     * Bukti perubahan halaman dalam sesi exact yang lebih setia pada
     * virtualisasi: konten terlihat boleh label, bidang gambar besar,
     * atau struktur promo image-only dari jendela sesi; kontinuitas
     * sesi boleh root host/guest terikat atau jendela aktif/fokus
     * adoptable. Identitas halaman berikutnya tetap tidak dituntut.
     * Captcha/kode/dialog asing/email lain adalah blocker, bukan
     * halaman sukses yang boleh ditebak.
     */
    public static boolean loginNextPageEvidence(
            boolean exactCloneContextEstablished,
            boolean visibleSessionContent,
            boolean rootOwnSystemOrEmpty,
            boolean stillAuthPage,
            boolean cloneGrid,
            boolean sessionContinuityEvidence,
            boolean captchaOrCode,
            boolean foreignDialog,
            boolean otherEmail) {
        return exactCloneContextEstablished && visibleSessionContent
                && !rootOwnSystemOrEmpty && !stillAuthPage && !cloneGrid
                && sessionContinuityEvidence && !captchaOrCode
                && !foreignDialog && !otherEmail;
    }

    public static final int KEYBOARD_CLOSE_SUBMIT = 0;
    public static final int KEYBOARD_CLOSE_BACK = 1;
    public static final int KEYBOARD_CLOSE_WAIT = 2;
    public static final int KEYBOARD_CLOSE_WAITING = 3;

    /**
     * Tutup keyboard tidak boleh menjadi tahap diam: tombol yang
     * jelas di atas keyboard langsung submit; Back hanya dua kali;
     * sesudah itu waiting jujur, bukan extend deadline berputar.
     */
    public static int keyboardCloseDecision(boolean keyboardVisible,
                                            boolean backSent,
                                            int backs,
                                            boolean buttonUsable,
                                            boolean timedOut) {
        if (buttonUsable) return KEYBOARD_CLOSE_SUBMIT;
        if (!keyboardVisible) {
            return timedOut ? KEYBOARD_CLOSE_WAITING
                    : KEYBOARD_CLOSE_WAIT;
        }
        if (backs < 2) return KEYBOARD_CLOSE_BACK;
        if (backs >= 2 || timedOut) return KEYBOARD_CLOSE_WAITING;
        return KEYBOARD_CLOSE_WAIT;
    }

    /**
     * Sukses Pekerjaan 2 menurut alur diajarkan Joshua: MASUK pasti
     * ditekan dan halaman kata sandi berubah menetap ke halaman apa pun
     * berikutnya. Penanda beranda/guest/home tidak dituntut. Kembali ke
     * grid, tetap auth, error auth, atau tanpa konteks clone exact yang
     * sudah terbukti sebelum MASUK bukan bukti sukses.
     */
    public static int loginVerifyDecision(boolean passwordSubmitted,
                                          boolean stillAuthPage,
                                          boolean cloneGrid,
                                          boolean exactContextNextPage,
                                          boolean loginError,
                                          int changedTicks,
                                          long elapsedMs,
                                          boolean timedOut) {
        if (!passwordSubmitted) return LOGIN_VERIFY_ASK;
        if (loginError && stillAuthPage) return LOGIN_VERIFY_FAILED;
        if (!stillAuthPage && !cloneGrid && exactContextNextPage
                && !loginError && changedTicks >= 2 && elapsedMs >= 1200L) {
            return LOGIN_VERIFY_SUCCESS;
        }
        if (!timedOut) return LOGIN_VERIFY_WAIT;
        return stillAuthPage ? LOGIN_VERIFY_FAILED : LOGIN_VERIFY_ASK;
    }

    /**
     * Indeks target Pekerjaan 2 berikutnya sesudah satu nomor selesai;
     * -1 berarti antrean habis. Pemanggil wajib mereset flag submit
     * nomor lama, kembali ke Clone App, dan mencari nomor exact ini.
     */
    public static int job2NextQueueIndex(int currentIndex, int queueSize) {
        if (queueSize <= 0 || currentIndex < 0) return -1;
        int next = currentIndex + 1;
        return next < queueSize ? next : -1;
    }

    public static final int PASS_ROUTE_HOLD = 0;
    public static final int PASS_ROUTE_FILL = 1;
    public static final int PASS_ROUTE_VERIFY = 2;

    /** Kolom kata sandi kosong: blank atau placeholder, bukan titik masked. */
    public static boolean passwordFieldEmpty(String shownText) {
        if (shownText == null) return true;
        String t = shownText.trim().toLowerCase(java.util.Locale.ROOT);
        return t.isEmpty() || t.contains("masukkan kata sandi")
                || t.contains("enter your password")
                || t.contains("enter password");
    }

    /**
     * Routing resume halaman kata sandi. Flag submitted persisten bukan
     * bukti MASUK tertekan bila halaman exact yang sama masih tampil
     * dengan email cocok dan kolom kosong: itu flag basi, wajib isi dulu
     * (sekali; sesudah dispatch MASUK nyata berikutnya halaman kosong
     * yang menetap adalah kegagalan verifikasi, bukan isi ulang).
     * VERIFY hanya untuk submitted tanpa bukti basi itu.
     */
    public static int passwordResumeRoute(boolean passwordSubmitted,
                                          boolean exactPasswordPage,
                                          boolean emailMatches,
                                          boolean fieldEmpty,
                                          boolean staleSubmitAlreadyCleared) {
        return passwordResumeRoute(passwordSubmitted, exactPasswordPage,
                emailMatches, fieldEmpty, staleSubmitAlreadyCleared, false);
    }

    /**
     * Latch masked/dispatch persisten membuktikan kata sandi sudah
     * terisi masked oleh kita. Sesudah MASUK tertekan, kolom kosong
     * pada restore bukan flag basi dan tidak boleh memicu isi +
     * MASUK kedua: routing verifikasi/waiting jujur.
     */
    public static int passwordResumeRoute(boolean passwordSubmitted,
                                          boolean exactPasswordPage,
                                          boolean emailMatches,
                                          boolean fieldEmpty,
                                          boolean staleSubmitAlreadyCleared,
                                          boolean maskedLatchProven) {
        if (passwordSubmitted && maskedLatchProven) {
            return PASS_ROUTE_VERIFY;
        }
        if (exactPasswordPage && emailMatches && fieldEmpty
                && !staleSubmitAlreadyCleared) {
            return PASS_ROUTE_FILL;
        }
        if (passwordSubmitted) return PASS_ROUTE_VERIFY;
        if (exactPasswordPage && emailMatches) return PASS_ROUTE_FILL;
        return PASS_ROUTE_HOLD;
    }

    public static final int WAIT_PASS_CHOICE_HOLD = 0;
    public static final int WAIT_PASS_CHOICE_FILL = 1;
    public static final int WAIT_PASS_CHOICE_SKIP = 2;
    public static final int WAIT_PASS_CHOICE_READ = 3;
    public static final int WAIT_PASS_CHOICE_VERIFY = 4;

    /**
     * Pilihan waiting kata sandi dinilai dari halaman saat pilihan
     * diketuk, bukan hanya kind persisten lama. Waiting verifikasi
     * lama dapat ber-kind "skip" walau MASUK belum terbukti tertekan:
     * halaman exact beremail cocok dan kolom kosong wajib kembali ke
     * isi kata sandi. Skip dari Lanjut verifikasi hanya sah sesudah
     * dispatch MASUK nyata dan halaman masuk menetap; selain itu
     * pilihan eksplisit terpisah "lewati" yang boleh melewati nomor.
     */
    public static int passwordWaitingChoiceRoute(String waitingKind,
                                                  String choice,
                                                  boolean verifyOrigin,
                                                  boolean passwordSubmitted,
                                                  boolean exactPasswordPage,
                                                  boolean emailMatches,
                                                  boolean fieldEmpty,
                                                  boolean loginError,
                                                  boolean staleSubmitAlreadyCleared,
                                                  boolean settledAuthPage) {
        return passwordWaitingChoiceRoute(waitingKind, choice, verifyOrigin,
                passwordSubmitted, exactPasswordPage, emailMatches,
                fieldEmpty, loginError, staleSubmitAlreadyCleared,
                settledAuthPage, false);
    }

    public static int passwordWaitingChoiceRoute(String waitingKind,
                                                  String choice,
                                                  boolean verifyOrigin,
                                                  boolean passwordSubmitted,
                                                  boolean exactPasswordPage,
                                                  boolean emailMatches,
                                                  boolean fieldEmpty,
                                                  boolean loginError,
                                                  boolean staleSubmitAlreadyCleared,
                                                  boolean settledAuthPage,
                                                  boolean maskedLatchProven) {
        return passwordWaitingChoiceRoute(waitingKind, choice, verifyOrigin,
                passwordSubmitted, exactPasswordPage, emailMatches,
                fieldEmpty, loginError, staleSubmitAlreadyCleared,
                settledAuthPage, maskedLatchProven, false);
    }

    /**
     * Waiting verifikasi sesudah MASUK: halaman kata sandi yang sudah
     * berubah (bukan auth/grid/blocker) wajib kembali ke tahap
     * verifikasi menetap, bukan dibaca ulang sebagai halaman login.
     * Jalur baca-ulang lama membuat Lanjut berputar waiting yang sama
     * dan rentang tidak lanjut ke nomor berikutnya.
     */
    public static int passwordWaitingChoiceRoute(String waitingKind,
                                                  String choice,
                                                  boolean verifyOrigin,
                                                  boolean passwordSubmitted,
                                                  boolean exactPasswordPage,
                                                  boolean emailMatches,
                                                  boolean fieldEmpty,
                                                  boolean loginError,
                                                  boolean staleSubmitAlreadyCleared,
                                                  boolean settledAuthPage,
                                                  boolean maskedLatchProven,
                                                  boolean changedPageEvidence) {
        String kind = waitingKind == null ? "" : waitingKind.trim();
        String picked = choice == null ? "" : choice.trim();
        if ("lewati".equals(picked)) {
            return "skip".equals(kind) || "verify-skip".equals(kind)
                    || "fill-pass".equals(kind) || "verify".equals(kind)
                    || "captcha".equals(kind) || "code".equals(kind)
                    ? WAIT_PASS_CHOICE_SKIP : WAIT_PASS_CHOICE_HOLD;
        }
        if (!"lanjut".equals(picked)) return WAIT_PASS_CHOICE_HOLD;
        if (exactPasswordPage && emailMatches && fieldEmpty && !loginError
                && !staleSubmitAlreadyCleared
                && !(passwordSubmitted && maskedLatchProven)) {
            return WAIT_PASS_CHOICE_FILL;
        }
        if ("fill-pass".equals(kind)) return WAIT_PASS_CHOICE_READ;
        if (verifyOrigin || "verify-skip".equals(kind)) {
            if (passwordSubmitted && maskedLatchProven
                    && changedPageEvidence && !settledAuthPage
                    && !loginError) {
                return WAIT_PASS_CHOICE_VERIFY;
            }
            return passwordSubmitted && settledAuthPage
                    ? WAIT_PASS_CHOICE_SKIP : WAIT_PASS_CHOICE_READ;
        }
        if ("skip".equals(kind)) return WAIT_PASS_CHOICE_SKIP;
        return WAIT_PASS_CHOICE_HOLD;
    }

    /** Label pilihan utama waiting; fill-pass tidak pernah berlabel lewati. */
    public static String waitingPrimaryChoiceLabel(String waitingKind) {
        String kind = waitingKind == null ? "" : waitingKind.trim();
        if ("fill-pass".equals(kind)) return "Isi kata sandi ya, Tsuma";
        if ("captcha".equals(kind) || "code".equals(kind)) {
            return "Sudah kuselesaikan, periksa ya";
        }
        if ("skip".equals(kind) || "verify-skip".equals(kind)) {
            return "Lewati nomor ini";
        }
        if ("verify".equals(kind)) return "Periksa lagi ya, Tsuma";
        return "Lanjut ya, anata";
    }

    /**
     * Titik ikon exact hanya sah di dalam sel labelnya, di atas label, dan
     * tidak masuk wilayah label clone lain. Duplikat label ditolak pemanggil.
     */
    public static boolean exactCloneTapAcceptable(
            int labelLeft, int labelTop, int labelRight, int labelBottom,
            int cellLeft, int cellTop, int cellRight, int cellBottom,
            int tapX, int tapY, int screenW, int screenH) {
        if (screenW <= 0 || screenH <= 0
                || labelRight <= labelLeft || labelBottom <= labelTop
                || cellRight <= cellLeft || cellBottom <= cellTop) return false;
        if (labelLeft < cellLeft || labelRight > cellRight
                || labelTop < cellTop || labelBottom > cellBottom) return false;
        if (tapX < cellLeft || tapX > cellRight
                || tapY < cellTop || tapY >= labelTop) return false;
        if (tapX < 0 || tapX >= screenW || tapY < 0 || tapY >= screenH) {
            return false;
        }
        // Sel grid bukan kontainer selebar layar/tab bawah.
        return cellRight - cellLeft <= screenW * 0.45f
                && cellBottom - cellTop <= screenH * 0.32f
                && labelBottom < screenH * 0.90f;
    }

    /**
     * Log sambung/putus aksesibilitas: dua transisi pertama dalam jendela
     * dicatat, sisanya diringkas agar log pekerjaan tidak tenggelam.
     * Dipertahankan untuk kompatibilitas; jalur baru memakai
     * {@link #connectionLogDecision} yang berbasis keadaan nyata.
     */
    public static boolean shouldLogConnection(long windowStartedAt, int loggedInWindow,
                                              long now) {
        return windowStartedAt <= 0 || now - windowStartedAt >= 60000L
                || loggedInWindow < 2;
    }

    /** Keputusan log koneksi: 0 diam, 1 catat, 2 catat + ringkasan. */
    public static final int CONNECTION_LOG_SILENT = 0;
    public static final int CONNECTION_LOG_WRITE = 1;
    public static final int CONNECTION_LOG_WRITE_SUMMARY = 2;

    /**
     * Dedupe tegas berbasis keadaan, bukan sekadar jendela menit.
     *
     * - Keadaan yang sama dengan keadaan terakhir yang diketahui tidak
     *   pernah dicatat lagi (rebind/panel/jendela sendiri bukan transisi).
     * - Putus di tengah pekerjaan selalu dicatat: itu fakta operasional.
     * - Pasangan putus→sambung singkat (≤20 detik) di luar pekerjaan
     *   diringkas, bukan ditulis sebagai dua baris tiap pemeriksaan.
     * - Transisi stabil sesudah jeda panjang dicatat, dengan ringkasan
     *   bila ada transisi singkat yang sebelumnya diringkas.
     *
     * @param lastKnownState -1 belum diketahui, 0 terputus, 1 terhubung
     * @param lastTransitionAt waktu transisi terakhir yang diketahui
     * @param suppressed jumlah transisi singkat yang sudah diringkas
     * @param connected keadaan baru
     * @param duringJob true bila putus terjadi saat pekerjaan berjalan
     */
    public static int connectionLogDecision(int lastKnownState,
                                            long lastTransitionAt,
                                            int suppressed,
                                            boolean connected,
                                            boolean duringJob,
                                            long now) {
        int state = connected ? 1 : 0;
        if (lastKnownState == state) return CONNECTION_LOG_SILENT;
        if (!connected && duringJob) {
            return suppressed > 0
                    ? CONNECTION_LOG_WRITE_SUMMARY : CONNECTION_LOG_WRITE;
        }
        if (lastKnownState >= 0 && lastTransitionAt > 0
                && now - lastTransitionAt < 20000L) {
            return CONNECTION_LOG_SILENT;
        }
        if (lastKnownState < 0) {
            // Sambungan pertama sesudah proses mulai bukan berita; putus
            // pertama tetap dicatat agar keadaan awal jujur.
            return connected ? CONNECTION_LOG_SILENT : CONNECTION_LOG_WRITE;
        }
        return suppressed > 0
                ? CONNECTION_LOG_WRITE_SUMMARY : CONNECTION_LOG_WRITE;
    }

    /**
     * Kandidat tombol tambah (FAB) Clone App dari geometri murni.
     * Mengembalikan skor ≥0 bila layak, -1 bila harus ditolak.
     *
     * Pelajaran runtime 2.0.2: heuristik lama memilih node persegi
     * terjauh kanan-bawah, yang justru adalah tab bawah “Temukan”.
     * Karena itu kandidat di pita navigasi bawah (pusat ≥88% tinggi
     * layar), berlabel tab bawah, atau terlalu dekat tepi bawah selalu
     * ditolak. FAB tambah berada di atas tab bawah, di kanan, persegi.
     */
    public static int addCloneCandidateScore(String label, int left, int top,
                                             int right, int bottom,
                                             int screenW, int screenH,
                                             float density) {
        if (screenW <= 0 || screenH <= 0 || right <= left || bottom <= top) {
            return -1;
        }
        String text = label == null ? "" : label.trim();
        if (text.equalsIgnoreCase("Clone") || text.equalsIgnoreCase("Saya")
                || text.equalsIgnoreCase("Temukan")
                || text.equalsIgnoreCase("Discover")
                || text.equalsIgnoreCase("Mine")
                || text.equalsIgnoreCase("Pusat permainan")
                || text.equalsIgnoreCase("Game center")) {
            return -1;
        }
        float d = density <= 0f ? 1f : density;
        int w = right - left;
        int h = bottom - top;
        int cx = (left + right) / 2;
        int cy = (top + bottom) / 2;
        if (w < 44f * d || w > 72f * d || h < 44f * d || h > 72f * d) {
            return -1;
        }
        if (Math.abs(w - h) > 16f * d) return -1;
        if (cx < screenW * 0.70f) return -1;
        // Pita tab bawah Clone App dan area gestur sistem: jangan pernah.
        if (cy >= screenH * 0.90f || bottom >= screenH * 0.94f) return -1;
        if (cy < screenH * 0.62f) return -1;
        // Lebih kanan dan lebih bawah (tetapi di atas tab) lebih mirip FAB;
        // ukuran mendekati 56dp diberi bonus.
        int ideal = Math.round(56f * d);
        int sizePenalty = Math.abs(w - ideal) + Math.abs(h - ideal);
        return cx + cy - sizePenalty * 2;
    }

    /**
     * Skor node yang secara eksplisit bernama “Tambah clone”.
     *
     * Geometri cloud 720×1280 membuktikan ada dua node identik,
     * clickable=false: [548,888][660,1000] dan [548,1038][660,1150].
     * Pusat node bawah (604,1094) membuka Pilih APP. Karena itu node
     * eksplisit yang valid paling bawah selalu menang; node atas hanya
     * cadangan percobaan berikutnya. Label eksplisit tidak memberi izin
     * mengetuk ikon atas, banner, atau pita tab: ukuran/posisi tetap
     * divalidasi ketat.
     */
    public static int exactAddCloneScore(String label, int left, int top,
                                         int right, int bottom,
                                         int screenW, int screenH,
                                         float density) {
        if (screenW <= 0 || screenH <= 0 || right <= left || bottom <= top) {
            return -1;
        }
        String text = label == null ? "" : label.trim().toLowerCase(java.util.Locale.ROOT);
        if (!text.equals("tambah clone") && !text.equals("add clone")
                && !text.equals("tambah klon") && !text.equals("add a clone")) {
            return -1;
        }
        float d = density <= 0f ? 1f : density;
        int w = right - left;
        int h = bottom - top;
        int cx = (left + right) / 2;
        int cy = (top + bottom) / 2;
        if (w < 40f * d || w > 84f * d || h < 40f * d || h > 84f * d) {
            return -1;
        }
        if (Math.abs(w - h) > 20f * d) return -1;
        if (cx < screenW * 0.62f || cx > screenW * 0.96f) return -1;
        if (cy < screenH * 0.52f || cy > screenH * 0.90f) return -1;
        if (bottom > screenH * 0.92f || top < screenH * 0.45f) return -1;
        int ideal = Math.round(56f * d);
        int sizePenalty = Math.abs(w - ideal) + Math.abs(h - ideal);
        // cy diberi bobot besar: dari dua duplikat, yang bawah terbukti.
        return cy * 4 + cx - sizePenalty * 2;
    }

    /**
     * Ancestor clickable hanya boleh dipakai bila pusatnya masih mewakili
     * node asal. FAB “Tambah clone” sendiri clickable=false; ancestornya
     * dapat berupa kontainer selebar layar, yang pusatnya jatuh di tab
     * Temukan. Dalam keadaan itu pemanggil wajib mengetuk pusat node asal.
     */
    public static boolean clickableAncestorAcceptable(
            int nodeLeft, int nodeTop, int nodeRight, int nodeBottom,
            int ancestorLeft, int ancestorTop, int ancestorRight,
            int ancestorBottom, int screenW, int screenH, float density) {
        if (screenW <= 0 || screenH <= 0
                || nodeRight <= nodeLeft || nodeBottom <= nodeTop
                || ancestorRight <= ancestorLeft
                || ancestorBottom <= ancestorTop) return false;
        float d = density <= 0f ? 1f : density;
        int nodeW = nodeRight - nodeLeft;
        int nodeH = nodeBottom - nodeTop;
        int ancW = ancestorRight - ancestorLeft;
        int ancH = ancestorBottom - ancestorTop;
        int nodeCx = (nodeLeft + nodeRight) / 2;
        int nodeCy = (nodeTop + nodeBottom) / 2;
        if (nodeCx < ancestorLeft || nodeCx > ancestorRight
                || nodeCy < ancestorTop || nodeCy > ancestorBottom) {
            return false;
        }
        // Baris Pilih APP memang selebar layar dan tinggi; ia ditangani
        // lewat pasangan label+PILIH, bukan ancestor generik.
        if (ancW > screenW * 0.72f || ancH > screenH * 0.30f) return false;
        int maxW = Math.max(Math.round(nodeW * 2.6f), Math.round(190f * d));
        int maxH = Math.max(Math.round(nodeH * 2.6f), Math.round(190f * d));
        return ancW <= maxW && ancH <= maxH;
    }

    /**
     * Skor pasangan label VMOSCloud basic + tombol PILIH pada baris yang
     * sama di Pilih APP. Geometri cloud: basic [264,264][471,328],
     * PILIH [586,235][690,331]; baris Clone App berikutnya PILIH
     * [586,611][690,707] tidak boleh tertukar.
     */
    public static int pickAppBasicScore(String basicLabel,
                                        int basicLeft, int basicTop,
                                        int basicRight, int basicBottom,
                                        String pickLabel,
                                        int pickLeft, int pickTop,
                                        int pickRight, int pickBottom,
                                        int screenW, int screenH) {
        if (!isBasicLabel(basicLabel) || pickLabel == null
                || !pickLabel.trim().equalsIgnoreCase("PILIH")
                || screenW <= 0 || screenH <= 0
                || basicRight <= basicLeft || basicBottom <= basicTop
                || pickRight <= pickLeft || pickBottom <= pickTop) {
            return -1;
        }
        int overlap = Math.min(basicBottom, pickBottom)
                - Math.max(basicTop, pickTop);
        int basicH = basicBottom - basicTop;
        int pickH = pickBottom - pickTop;
        if (overlap < Math.min(basicH, pickH) * 0.45f) return -1;
        if (pickLeft < basicRight - Math.max(8, basicH / 4)) return -1;
        if (pickRight > screenW || pickBottom > screenH) return -1;
        int basicCy = (basicTop + basicBottom) / 2;
        int pickCy = (pickTop + pickBottom) / 2;
        return 10000 - Math.abs(basicCy - pickCy) * 4
                - Math.max(0, pickLeft - basicRight);
    }

    /**
     * Bukti Pilih APP tidak bergantung judul saja. Pada cloud judul dapat
     * hilang dari snapshot terpotong, tetapi pasangan label basic +
     * content-desc PILIH sebaris adalah bukti halaman yang cukup.
     */
    public static boolean pickAppEvidence(boolean pickTitle,
                                          int bestBasicPickScore,
                                          boolean creationContext) {
        // Pasangan basic+PILIH hanya bukti cadangan dalam konteks
        // pembuatan. Di check-only/Job 2, jendela Pilih lama satu package
        // tidak boleh menelan grid yang sedang dipindai.
        return pickTitle || (creationContext && bestBasicPickScore >= 0);
    }

    /**
     * Tombol Klon cloud [30,1150][690,1250] pada 720×1280 memang sangat
     * bawah. Terima tombol lebar di dasar halaman Edit; tolak tab Clone
     * sempit dan tombol lebar di tengah halaman.
     */
    public static boolean cloneConfirmButtonAcceptable(
            String label, int left, int top, int right, int bottom,
            int screenW, int screenH, float density) {
        if (label == null || screenW <= 0 || screenH <= 0
                || right <= left || bottom <= top || bottom > screenH) {
            return false;
        }
        String text = label.trim();
        if (!text.equalsIgnoreCase("Klon")
                && !text.equalsIgnoreCase("Clone")) return false;
        float d = density <= 0f ? 1f : density;
        int w = right - left;
        int h = bottom - top;
        int cy = (top + bottom) / 2;
        return w >= screenW * 0.50f
                && h >= 36f * d && h <= 84f * d
                && cy >= screenH * 0.72f;
    }

    /**
     * Saat keyboard tampil, layout Edit dapat resize dan Klon lebar
     * naik ke atas keyboard. Dalam bukti Edit + tahap confirm, tombol
     * lebar itu sah untuk ACTION_CLICK; tab Clone sempit tetap ditolak.
     */
    public static boolean cloneConfirmButtonAcceptableInEdit(
            String label, int left, int top, int right, int bottom,
            int screenW, int screenH, float density) {
        if (cloneConfirmButtonAcceptable(label, left, top, right, bottom,
                screenW, screenH, density)) return true;
        if (label == null || screenW <= 0 || screenH <= 0
                || right <= left || bottom <= top || bottom > screenH) {
            return false;
        }
        String text = label.trim();
        if (!text.equalsIgnoreCase("Klon")
                && !text.equalsIgnoreCase("Clone")) return false;
        float d = density <= 0f ? 1f : density;
        int w = right - left;
        int h = bottom - top;
        int cy = (top + bottom) / 2;
        return w >= screenW * 0.50f
                && h >= 36f * d && h <= 84f * d
                && cy >= screenH * 0.45f;
    }

    /**
     * Bukti Edit clone: judul Indonesia persis “Ubah nama/ikon” plus
     * field nama atau tombol Klon. Judul Inggris lama tetap diterima
     * pemanggil sebagai varian, tetapi judul saja tanpa kontrol edit
     * tidak cukup untuk bertindak.
     */
    public static boolean renameCloneEvidence(boolean renameTitle,
                                              boolean nameField,
                                              boolean cloneButton,
                                              boolean creationContext) {
        return renameCloneEvidence(renameTitle, nameField, cloneButton,
                false, creationContext);
    }

    /**
     * Pasangan khas “Ikon” + “Ganti ikon” hanya bukti Edit dalam konteks
     * pembuatan, atau bila judul Edit juga terlihat; satu label “Ikon”
     * saja tidak pernah cukup.
     */
    public static boolean renameCloneEvidence(boolean renameTitle,
                                              boolean nameField,
                                              boolean cloneButton,
                                              boolean iconPair,
                                              boolean creationContext) {
        return (renameTitle && (nameField || cloneButton || iconPair))
                || (creationContext && ((nameField && cloneButton)
                        || (nameField && iconPair)
                        || (cloneButton && iconPair)
                        || iconPair));
    }

    // Keputusan tahap CONFIRM sesudah nama bawaan terverifikasi.
    public static final int CLONE_CONFIRM_WAIT = 0;
    public static final int CLONE_CONFIRM_TAP_BUTTON = 2;
    public static final int CLONE_CONFIRM_TAP_FALLBACK = 3;
    public static final int CLONE_CONFIRM_KEYBOARD_BLOCKED = 4;

    /**
     * Tsuma tidak membuka/menurunkan keyboard di halaman ini. Tombol
     * Klon yang terlihat diketuk (ACTION_CLICK node bila tersedia,
     * gesture hanya bila pusatnya tidak tertutup). Fallback geometri
     * hanya bila keyboard tidak menutupi titik Klon dan nama bawaan
     * serta bukti Edit kuat; keyboard tak terduga yang menutupi titik
     * itu berarti menunggu aman, bukan Back/edit nama.
     */
    public static int cloneConfirmDecision(boolean defaultNameVerified,
                                           boolean editEvidence,
                                           boolean buttonVisible,
                                           int buttonCenterY,
                                           boolean keyboardVisible,
                                           int keyboardTop,
                                           boolean confirmAlreadyTapped,
                                           int screenW, int screenH) {
        if (!defaultNameVerified || !editEvidence || confirmAlreadyTapped) {
            return CLONE_CONFIRM_WAIT;
        }
        if (buttonVisible) return CLONE_CONFIRM_TAP_BUTTON;
        if (cloneConfirmFallbackAllowed(defaultNameVerified, editEvidence,
                keyboardVisible, keyboardTop, confirmAlreadyTapped,
                screenW, screenH)) {
            return CLONE_CONFIRM_TAP_FALLBACK;
        }
        return keyboardVisible
                ? CLONE_CONFIRM_KEYBOARD_BLOCKED : CLONE_CONFIRM_WAIT;
    }

    /** Pusat Klon terukur cloud: (360,1200) pada 720×1280. */
    public static int cloneConfirmFallbackX(int screenW) {
        return Math.max(0, screenW / 2);
    }

    public static int cloneConfirmFallbackY(int screenH) {
        return Math.max(0, Math.round(screenH * 0.9375f));
    }

    public static boolean cloneConfirmFallbackAllowed(
            boolean defaultNameVerified, boolean editEvidence,
            boolean keyboardVisible, int keyboardTop,
            boolean confirmAlreadyTapped, int screenW, int screenH) {
        if (!defaultNameVerified || !editEvidence || confirmAlreadyTapped
                || screenW <= 0 || screenH <= 0) return false;
        float ratio = (float) screenW / (float) screenH;
        if (ratio < 0.42f || ratio > 0.68f) return false;
        // Jangan mengetuk titik Klon bila keyboard masih menutupinya.
        return !keyboardVisible
                || cloneConfirmFallbackY(screenH) < keyboardTop;
    }

    /**
     * Alur Tsuma awal: halaman Ubah nama/ikon dilewati apa adanya.
     * Nama bawaan harus persis VMOSCloud; Tsuma tidak mengedit field,
     * tidak memfokuskannya, dan tidak membuka keyboard. Clone App yang
     * memberi nomor berikutnya sesudah Klon.
     */
    public static boolean cloneDefaultNameVerified(String value) {
        return "VMOSCloud".equals(value);
    }

    // Hasil verifikasi grid sesudah Klon terkirim.
    public static final int CLONE_VERIFY_EXACT = 0;
    public static final int CLONE_VERIFY_NONE_YET = 1;
    public static final int CLONE_VERIFY_MISMATCH = 2;
    public static final int CLONE_VERIFY_INCOMPLETE = 3;

    /**
     * Clone baru sah hanya bila satu-satunya tambahan dari baseline
     * sebelum Klon adalah nomor target (tertinggi+1 yang sudah
     * divalidasi rentangnya). Bukti yang kehilangan sebagian baseline
     * adalah pindai belum lengkap, bukan izin membuat ulang: misalnya
     * baseline 1–14 lalu terbaca 1–14 dapat menyembunyikan 15 di bawah
     * lipatan, dan terbaca 3–16 membuktikan ada tambahan/ekstra walau
     * 1–2 belum terlihat. Baseline tak diketahui tidak pernah cukup
     * untuk maju atau membuat ulang.
     */
    public static int cloneVerifyDecision(TreeSet<Integer> baseline,
                                          boolean baselineKnown,
                                          TreeSet<Integer> observed,
                                          int expectedNext) {
        if (expectedNext < 1 || expectedNext > AUTO_MAX || observed == null) {
            return CLONE_VERIFY_MISMATCH;
        }
        TreeSet<Integer> after = clean(observed);
        if (!baselineKnown) {
            return highest(after) > expectedNext
                    ? CLONE_VERIFY_MISMATCH : CLONE_VERIFY_INCOMPLETE;
        }
        TreeSet<Integer> before = clean(baseline);
        TreeSet<Integer> added = new TreeSet<>(after);
        added.removeAll(before);
        if (!added.isEmpty()
                && !(added.size() == 1 && added.contains(expectedNext))) {
            return CLONE_VERIFY_MISMATCH;
        }
        if (!after.containsAll(before)) return CLONE_VERIFY_INCOMPLETE;
        if (added.isEmpty()) return CLONE_VERIFY_NONE_YET;
        return CLONE_VERIFY_EXACT;
    }

    /**
     * "Buat ulang" hanya boleh membuka fase Klon lama sesudah pindai
     * lengkap membuktikan inventory persis baseline: target belum ada,
     * tidak ada tambahan/ekstra, dan tertinggi tepat target-1. Pilihan
     * user saja, hasil parsial 1–14, atau target/ekstra yang terlihat
     * tidak pernah cukup.
     */
    public static boolean cloneRecreateAllowed(boolean completeProof,
                                               boolean baselineKnown,
                                               TreeSet<Integer> baseline,
                                               TreeSet<Integer> observed,
                                               int expectedNext) {
        if (!completeProof || !baselineKnown || observed == null
                || expectedNext < 1 || expectedNext > AUTO_MAX) {
            return false;
        }
        TreeSet<Integer> before = clean(baseline);
        TreeSet<Integer> after = clean(observed);
        return after.equals(before)
                && !after.contains(expectedNext)
                && highest(after) == expectedNext - 1;
    }

    // Fase niat pembuatan clone yang dipersist.
    public static final int CLONE_INTENT_NONE = 0;
    public static final int CLONE_INTENT_TARGET = 1;
    public static final int CLONE_INTENT_DEFAULT_NAME_VERIFIED = 2;
    public static final int CLONE_INTENT_CONFIRM_SENT = 3;

    /**
     * Keputusan membuat dari scan hanya sah dengan bukti lengkap.
     * Bila Klon sebelumnya sudah terkirim, satu-satunya jalan kembali
     * ke pembuatan adalah permintaan Buat ulang + bukti lengkap bahwa
     * hasil Klon lama memang tidak ada (cloneRecreateAllowed).
     */
    public static boolean cloneCreationAllowedAfterScan(
            boolean completeProof, int intentPhase,
            boolean recreateRequested, boolean baselineKnown,
            TreeSet<Integer> baseline, TreeSet<Integer> observed,
            int expectedNext) {
        if (!completeProof) return false;
        if (intentPhase < CLONE_INTENT_CONFIRM_SENT) return true;
        return recreateRequested && cloneRecreateAllowed(true,
                baselineKnown, baseline, observed, expectedNext);
    }

    /** Klon hanya sekali dan hanya sesudah nama bawaan terverifikasi. */
    public static boolean cloneConfirmAllowed(String value, int expectedNext,
                                              boolean confirmAlreadyTapped) {
        return !confirmAlreadyTapped && expectedNext >= 1
                && expectedNext <= AUTO_MAX
                && cloneDefaultNameVerified(value);
    }

    /** Target hanya boleh dibuat di dalam rentang exact yang dikunci. */
    public static boolean job1TargetAllowed(int expected, int start, int end,
                                            boolean verifyOnly,
                                            boolean pendingRange) {
        return !verifyOnly && !pendingRange
                && job1RangeCount(start, end) > 0
                && expected >= start && expected <= end;
    }

    // Pemulihan Pekerjaan 1 dari halaman yang sedang tampil.
    public static final int JOB1_RECOVERY_SCAN = 0;
    public static final int JOB1_RECOVERY_CHOOSE = 1;
    public static final int JOB1_RECOVERY_RENAME = 2;
    public static final int JOB1_RECOVERY_VERIFY = 3;

    /**
     * Waiting/Pause recovery mengklasifikasi halaman saat ini dulu.
     * Halaman lanjutan tidak dibuang ke grid/FAB: Pilih APP lanjut PILIH,
     * Edit lanjut cek nama bawaan/Klon. Pending-verify dan check-only selalu kembali
     * ke pindai/verifikasi, tidak membuat clone.
     */
    public static int job1RecoveryDecision(Page page, int expectedNext,
                                           int intentPhase,
                                           boolean verifyOnly) {
        if (intentPhase >= CLONE_INTENT_CONFIRM_SENT) {
            return JOB1_RECOVERY_VERIFY;
        }
        if (verifyOnly || expectedNext < 1 || expectedNext > AUTO_MAX) {
            return JOB1_RECOVERY_SCAN;
        }
        if (page == Page.RENAME_CLONE) return JOB1_RECOVERY_RENAME;
        if (page == Page.PICK_APP) return JOB1_RECOVERY_CHOOSE;
        return JOB1_RECOVERY_SCAN;
    }

    // Tahap terakhir sebelum Pause/waiting, untuk recovery unknown.
    public static final int JOB1_STAGE_OTHER = 0;
    public static final int JOB1_STAGE_ADD_CHOOSE = 1;
    public static final int JOB1_STAGE_RENAME_CONFIRM = 2;

    /**
     * Snapshot recovery dapat terbaca UNKNOWN karena user sedang di
     * Tsuma 2, keyboard menutupi Edit, atau Clone App belum ke depan.
     * Dalam keadaan itu fase/tahap terakhir menentukan halaman yang
     * dilanjutkan; tick berikutnya mengklasifikasi ulang halaman nyata
     * (grid→pindai, Pilih→PILIH, Edit→cek bawaan/Klon). Grid yang terbukti
     * tetap pindai agar target diputuskan dari keadaan terbaru.
     */
    public static int job1RecoveryDecision(Page page, int expectedNext,
                                           int intentPhase,
                                           boolean verifyOnly,
                                           int previousStage) {
        int base = job1RecoveryDecision(page, expectedNext, intentPhase,
                verifyOnly);
        if (base != JOB1_RECOVERY_SCAN || page != Page.UNKNOWN
                || verifyOnly || expectedNext < 1
                || expectedNext > AUTO_MAX
                || intentPhase >= CLONE_INTENT_CONFIRM_SENT) {
            return base;
        }
        if (intentPhase >= CLONE_INTENT_DEFAULT_NAME_VERIFIED
                || previousStage == JOB1_STAGE_RENAME_CONFIRM) {
            return JOB1_RECOVERY_RENAME;
        }
        if (intentPhase >= CLONE_INTENT_TARGET
                && previousStage == JOB1_STAGE_ADD_CHOOSE) {
            return JOB1_RECOVERY_CHOOSE;
        }
        return base;
    }

    /**
     * Bukti grid dari makna halaman, bukan hanya header yang kebetulan
     * terlihat. Dengan banyak clone, grid dapat terbuka dalam keadaan
     * tergulir: basic, judul, Alat, dan pencarian berada di luar layar,
     * sedangkan beberapa label nomor exact dan FAB Tambah clone tetap
     * terlihat. Keadaan itu adalah grid yang harus dipindai ke atas,
     * bukan tab salah yang boleh di-Back keluar. Tab lain yang terpilih
     * atau Pusat permainan tetap menang, sehingga daftar clone di tab
     * Saya/Temukan tidak diadopsi sebagai grid.
     */
    public static boolean cloneGridEvidence(boolean basic,
                                            int distinctNumbered,
                                            boolean addClone,
                                            boolean search,
                                            boolean bottomCloneTab,
                                            boolean cloneTabSelected,
                                            boolean wrongTabSelected,
                                            boolean gameCenter) {
        if (wrongTabSelected || gameCenter) return false;
        int numbered = Math.max(0, distinctNumbered);
        if (addClone && (numbered >= 2
                || (basic && (numbered >= 1 || search || bottomCloneTab))
                || (numbered >= 1
                        && (search || bottomCloneTab || cloneTabSelected)))) {
            return true;
        }
        // FAB dapat sesaat tersembunyi saat grid tergulir. Tiga nomor
        // exact berbeda plus konteks tab Clone bawah tetap bukti grid;
        // pindai lengkap sesudahnya wajib membuktikan basic dan konteks
        // atas/grid sebelum keputusan membuat clone apa pun.
        return numbered >= 3 && (bottomCloneTab || cloneTabSelected);
    }

    /**
     * Bukti grid yang sama ditambah struktur GridView+FAB buat clone.
     * Struktur ini mengenali grid basic saja/satu/beberapa/banyak dan
     * grid tergulir tanpa node Cari/tab, tetapi tab salah/Pusat
     * permainan tetap menolaknya.
     */
    public static boolean cloneGridEvidence(boolean basic,
                                            int distinctNumbered,
                                            boolean addClone,
                                            boolean search,
                                            boolean bottomCloneTab,
                                            boolean cloneTabSelected,
                                            boolean wrongTabSelected,
                                            boolean gameCenter,
                                            boolean structuralGrid) {
        if (wrongTabSelected || gameCenter) return false;
        return structuralGrid || cloneGridEvidence(basic, distinctNumbered,
                addClone, search, bottomCloneTab, cloneTabSelected,
                wrongTabSelected, gameCenter);
    }

    /**
     * Halaman turunan tab Saya/Temukan bukan grid walau tab bawah tidak
     * terekspos. Judul tema/pengaturan di area atas, atau judul tema
     * bersama pilihan Default/Warna, adalah bukti eksplisit. Label
     * Default/Warna sendirian tidak cukup karena kata generik.
     */
    public static boolean cloneWrongPageEvidence(boolean themeTitle,
                                                  boolean themeOption,
                                                  boolean settingsTitle,
                                                  boolean settingsDerivative,
                                                  boolean discoverDerivative,
                                                  boolean mineDerivative) {
        return (themeTitle && themeOption)
                || settingsTitle && settingsDerivative
                || discoverDerivative || mineDerivative;
    }

    // Identitas host Clone App dibuktikan dari makna satu package,
    // bukan dari nama package semata. Nama varian yang sudah dikenal
    // hanya benih launch dan penjaga agar host tidak terikat sebagai
    // guest; penerimaan host tetap menunggu bukti halaman di bawah.
    public static final String CLONE_PACKAGE_PENGYOU =
            "com.pengyou.cloneapp";
    public static final String CLONE_PACKAGE_POLESTAR =
            "com.polestar.cloneapp";
    public static final int CLONE_HOST_NONE = 0;
    public static final int CLONE_HOST_PROVISIONAL = 1;
    public static final int CLONE_HOST_STRONG = 2;

    /** Varian Clone App yang sudah terbukti ada; bukan bukti host. */
    public static boolean knownCloneAppVariant(String pkg) {
        return CLONE_PACKAGE_PENGYOU.equals(pkg)
                || CLONE_PACKAGE_POLESTAR.equals(pkg);
    }

    /**
     * Kandidat host tidak pernah package sendiri, SystemUI, keyboard,
     * permission controller, atau package android. Panel Tsuma yang
     * aktif/fokus karena itu tidak dapat membuktikan dirinya sendiri
     * sebagai Clone App walau teks waiting menyebut Clone App/nomor.
     */
    public static boolean cloneHostCandidateAcceptable(
            String candidatePackage, String ownPackage) {
        if (candidatePackage == null || candidatePackage.isEmpty()
                || candidatePackage.equals(ownPackage)) return false;
        String candidate = candidatePackage.toLowerCase(
                java.util.Locale.ROOT);
        return !candidate.contains("systemui")
                && !candidate.contains("inputmethod")
                && !candidate.contains("keyboard")
                && !candidate.contains("permissioncontroller")
                && !candidate.equals("android");
    }

    /**
     * Bukti host dari makna node-node satu package yang sama.
     * Kuat: struktur grid exact, judul Clone App bersama basic/nomor
     * dan kontrol grid, grid tergulir basic/nomor+Tambah+(Cari/tab),
     * Pilih APP berpasangan basic+PILIH, Edit berjudul+kontrol, atau
     * tab salah berheader/tab bawah. Provisional hanya untuk navigasi
     * scan menuju bukti kuat. Label nomor saja, judul saja, basic
     * saja, dan package dikenal saja tidak membuktikan host.
     */
    public static int cloneHostEvidence(
            String candidatePackage, String ownPackage,
            boolean cloneTitle, boolean tools, boolean basic,
            int distinctNumbered, boolean addClone, boolean search,
            boolean tabContext, boolean bottomTabs,
            boolean structuralGrid, boolean structuralTop,
            boolean pickTitle, boolean basicPickPair,
            boolean renameTitle, boolean defaultNameField,
            boolean cloneButton, boolean renameIconPair,
            boolean wrongSelected, boolean gameCenter,
            boolean wrongPage) {
        if (!cloneHostCandidateAcceptable(candidatePackage, ownPackage)) {
            return CLONE_HOST_NONE;
        }
        int numbered = Math.max(0, distinctNumbered);
        boolean gridControl = addClone || search || tabContext
                || structuralGrid;
        boolean strongGrid = structuralTop
                || (cloneTitle && tools && (basic || numbered >= 1)
                        && gridControl)
                || (cloneTitle && basic && numbered >= 1 && gridControl)
                || (cloneTitle && basic && (addClone || search
                        || tabContext))
                || (cloneTitle && tools && bottomTabs)
                || (basic && numbered >= 1 && addClone
                        && (search || tabContext))
                || (basic && numbered >= 2 && addClone
                        && (search || tabContext || structuralGrid))
                || (basic && addClone && search && tabContext)
                || (numbered >= 2 && addClone && search)
                || (numbered >= 3 && addClone && tabContext)
                || (structuralGrid
                        && (cloneTitle || basic || numbered >= 2));
        boolean strongPick = pickTitle && basicPickPair;
        boolean strongRename = (renameTitle
                        && (defaultNameField || cloneButton
                                || renameIconPair))
                || (defaultNameField && cloneButton && renameIconPair);
        boolean strongWrongTab = bottomTabs
                && ((wrongSelected || gameCenter || wrongPage)
                        && (cloneTitle || wrongPage || gameCenter));
        if (strongGrid || strongPick || strongRename || strongWrongTab) {
            return CLONE_HOST_STRONG;
        }
        boolean gridMeaning = cloneGridEvidence(basic, numbered,
                addClone, search, bottomTabs, tabContext,
                wrongSelected, gameCenter, structuralGrid);
        boolean provisional = gridMeaning
                || (cloneTitle && (tools || basic || numbered >= 1))
                || (basic && numbered >= 1
                        && (addClone || search || tabContext))
                || (numbered >= 2
                        && (addClone || tabContext || structuralGrid))
                || basicPickPair
                || renameTitle
                || (defaultNameField && cloneButton)
                || renameIconPair
                || (bottomTabs && (cloneTitle || wrongPage
                        || gameCenter || wrongSelected))
                || structuralGrid;
        return provisional ? CLONE_HOST_PROVISIONAL : CLONE_HOST_NONE;
    }

    /**
     * Host tidak boleh berganti diam-diam sesudah target/baseline
     * terkunci, Klon terkirim, scan live berjalan, atau sesi clone
     * exact Pekerjaan 2 dimulai. Di luar keadaan kritis itu varian
     * kuat yang tampil boleh diikat untuk run berikutnya.
     */
    public static boolean cloneHostSwitchAllowed(
            boolean creationCritical, boolean exactLoginCritical,
            boolean scanLiveEvidence, boolean baselineKnown) {
        return !creationCritical && !exactLoginCritical
                && !scanLiveEvidence && !baselineKnown;
    }

    /**
     * Tap konsekuensial (sel exact, Tambah, PILIH, Klon) hanya dari
     * host kuat saat ini atau host kuat yang sudah ter-latch. Host
     * provisional cukup untuk swipe/scan menuju bukti atas.
     */
    public static boolean cloneHostConsequentialAllowed(
            int currentProof, boolean latchedStrong) {
        return currentProof >= CLONE_HOST_STRONG || latchedStrong;
    }

    /**
     * Pilihan launch tanpa menebak inventory: host terikat yang
     * terpasang menang, lalu satu-satunya varian dikenal terpasang.
     * Dua varian terpasang tanpa ikatan adalah ambigu (null), bukan
     * alasan memilih salah satu untuk membuat clone.
     */
    public static String cloneLaunchPackage(String boundPackage,
                                            boolean pengyouInstalled,
                                            boolean polestarInstalled) {
        if (CLONE_PACKAGE_PENGYOU.equals(boundPackage)
                && pengyouInstalled) return CLONE_PACKAGE_PENGYOU;
        if (CLONE_PACKAGE_POLESTAR.equals(boundPackage)
                && polestarInstalled) return CLONE_PACKAGE_POLESTAR;
        if (boundPackage != null && !boundPackage.isEmpty()
                && !knownCloneAppVariant(boundPackage)) {
            // Host masa depan yang sudah terbukti dari makna tetap
            // diluncurkan apa adanya; pemanggil memeriksa instalasi.
            return boundPackage;
        }
        if (pengyouInstalled && !polestarInstalled) {
            return CLONE_PACKAGE_PENGYOU;
        }
        if (polestarInstalled && !pengyouInstalled) {
            return CLONE_PACKAGE_POLESTAR;
        }
        return null;
    }

    private static String safeClonePackageForLog(String pkg,
                                                 String ownPackage) {
        if (pkg == null || pkg.isEmpty()) return "tidak-ada";
        if (pkg.equals(ownPackage)) return "sendiri";
        if (knownCloneAppVariant(pkg)) return pkg;
        String lower = pkg.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("systemui")
                || lower.contains("inputmethod")
                || lower.contains("keyboard")
                || lower.contains("permissioncontroller")
                || lower.equals("android")) return "sistem";
        // Package host masa depan yang terbukti dari makna boleh
        // dicatat hanya bila bentuknya package Android sederhana;
        // teks bebas/newline tidak pernah masuk log.
        return pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
                ? pkg : "lain";
    }

    private static String cloneNumbersForLog(boolean basic,
                                             TreeSet<Integer> numbers) {
        TreeSet<Integer> clean = clean(numbers);
        if (!basic && clean.isEmpty()) return "tidak-ada";
        return (basic ? "basic" : "")
                + (basic && !clean.isEmpty() ? "+" : "")
                + (clean.isEmpty() ? "" : rangeText(clean));
    }

    /**
     * Satu baris diagnostik scan aman: root/host/proof/fase/pass/
     * teramati/hilang/no-new/atas/bawah dan aktif/fokus jendela host.
     * Tidak ada teks node bebas, email, kata sandi, atau isi field.
     */
    public static String cloneScanDiagnostic(
            String rootPackage, String hostPackage, String ownPackage,
            int hostProof, int phase,
            boolean passBasic, TreeSet<Integer> pass,
            boolean observedBasic, TreeSet<Integer> observed,
            TreeSet<Integer> missing, int noNew,
            boolean topProof, boolean bottomProof,
            boolean windowActive, boolean windowFocused) {
        String proof = hostProof >= CLONE_HOST_STRONG ? "kuat"
                : hostProof == CLONE_HOST_PROVISIONAL
                        ? "provisional" : "belum";
        return "[scan] root=" + safeClonePackageForLog(
                        rootPackage, ownPackage)
                + " host=" + safeClonePackageForLog(
                        hostPackage, ownPackage)
                + " bukti-host=" + proof
                + " fase=" + Math.max(0, phase)
                + " pass=" + cloneNumbersForLog(passBasic, pass)
                + " teramati=" + cloneNumbersForLog(
                        observedBasic, observed)
                + " hilang=" + cloneNumbersForLog(false, missing)
                + " no-new=" + Math.max(0, noNew)
                + " atas=" + topProof
                + " bawah=" + bottomProof
                + " jendela-aktif=" + windowActive
                + " jendela-fokus=" + windowFocused;
    }

    /**
     * Diagnostik scan lengkap dengan gerbang yang gagal: jendela
     * terlihat, lompat, duplikat, terpotong. Tetap tanpa teks bebas,
     * email, kata sandi, atau isi field.
     */
    public static String cloneScanDiagnostic(
            String rootPackage, String hostPackage, String ownPackage,
            int hostProof, int phase,
            boolean passBasic, TreeSet<Integer> pass,
            boolean observedBasic, TreeSet<Integer> observed,
            TreeSet<Integer> missing, int noNew,
            boolean topProof, boolean bottomProof,
            boolean windowActive, boolean windowFocused,
            boolean visibleBasic, TreeSet<Integer> visible,
            boolean windowGap, boolean duplicate, boolean truncated) {
        return cloneScanDiagnostic(rootPackage, hostPackage, ownPackage,
                hostProof, phase, passBasic, pass, observedBasic,
                observed, missing, noNew, topProof, bottomProof,
                windowActive, windowFocused)
                + " terlihat=" + cloneNumbersForLog(visibleBasic, visible)
                + " lompat=" + windowGap
                + " duplikat=" + duplicate
                + " terpotong=" + truncated;
    }

    /** Hold aplikasi sendiri tidak boleh memperpanjang tahap tanpa batas. */
    public static boolean ownAppHoldExpired(long heldSinceMs, long nowMs) {
        return heldSinceMs > 0L && nowMs - heldSinceMs >= 30000L;
    }

    // Metode pemulihan tab salah; mask mengingat metode yang sudah
    // dicoba agar Lanjut/Periksa ulang tidak mengulang Back yang sama.
    public static final int WRONG_TAB_BACK = 1;
    public static final int WRONG_TAB_CLONE_NODE = 2;
    public static final int WRONG_TAB_CLONE_SEGMENT = 4;
    public static final int WRONG_TAB_RELAUNCH = 8;

    /**
     * Pilih metode pemulihan berikutnya yang belum dicoba. Back tetap
     * pertama karena terbukti mengembalikan Temukan ke grid; bila halaman
     * tidak berubah, berikutnya node tab Clone, segmen kiri navigasi
     * bawah yang dibuktikan tab salah eksplisit, lalu relaunch. Sesudah
     * semua metode dicoba dan user memilih lagi, mulai dari segmen/node
     * (bukan Back yang sama) agar siklus berikutnya berbeda.
     */
    public static int nextWrongTabRecovery(int triedMask,
                                           boolean cloneTabNode,
                                           boolean cloneSegmentAllowed) {
        if ((triedMask & WRONG_TAB_BACK) == 0) return WRONG_TAB_BACK;
        if (cloneTabNode && (triedMask & WRONG_TAB_CLONE_NODE) == 0) {
            return WRONG_TAB_CLONE_NODE;
        }
        if (cloneSegmentAllowed
                && (triedMask & WRONG_TAB_CLONE_SEGMENT) == 0) {
            return WRONG_TAB_CLONE_SEGMENT;
        }
        if ((triedMask & WRONG_TAB_RELAUNCH) == 0) {
            return WRONG_TAB_RELAUNCH;
        }
        if (cloneSegmentAllowed) return WRONG_TAB_CLONE_SEGMENT;
        if (cloneTabNode) return WRONG_TAB_CLONE_NODE;
        return WRONG_TAB_RELAUNCH;
    }

    /**
     * Halaman Clone App tak dikenal dalam konteks yang mengharapkan grid:
     * sesudah masa tenggang transisi, perlakukan sebagai tab salah dan
     * pulihkan. Grid terbukti/Pilih APP/Edit tidak pernah diganggu.
     */
    public static boolean wrongCloneTabDecision(boolean inClone, boolean pickApp,
                                                boolean rename, boolean strongGrid,
                                                boolean explicitWrong,
                                                boolean expectingGrid,
                                                boolean graceElapsed) {
        if (!inClone || pickApp || rename || strongGrid) return false;
        if (explicitWrong) return true;
        return expectingGrid && graceElapsed;
    }

    /** Baris log identik berurutan dalam 10 detik tidak membanjiri catatan. */
    public static boolean shouldAppendLog(String lastText, long lastAt,
                                          String text, long now) {
        if (text == null || text.trim().isEmpty()) return false;
        if (lastText == null || !lastText.equals(text)) return true;
        return now - lastAt >= 10000L;
    }

    /** Keputusan restore: 0 jalan, 1 jeda/waiting, 2 tanya, 3 tombstone. */
    public static final int RESTORE_RUN = 0;
    public static final int RESTORE_HOLD = 1;
    public static final int RESTORE_ASK_USER = 2;
    public static final int RESTORE_NEVER = 3;

    /**
     * Sambungan aksesibilitas pertama dalam proses baru tidak boleh
     * menghidupkan pekerjaan tersimpan sendiri (force-stop/proses mati).
     * Rebind singkat dalam proses yang sama boleh melanjutkan jeda
     * aksesibilitas yang baru. Waiting dan Pause user selalu ditahan.
     */
    public static int restoreDecision(boolean firstBindInProcess,
                                      boolean waiting, boolean paused,
                                      boolean accessibilityPause,
                                      long ageMs) {
        if (waiting || (paused && !accessibilityPause)) return RESTORE_HOLD;
        if (firstBindInProcess || ageMs < 0) return RESTORE_ASK_USER;
        if (accessibilityPause) {
            return ageMs <= 15L * 60L * 1000L
                    ? RESTORE_RUN : RESTORE_ASK_USER;
        }
        return ageMs > 6L * 60L * 60L * 1000L
                ? RESTORE_ASK_USER : RESTORE_RUN;
    }

    /**
     * Tombstone menang atas semua jalur restore/reconnect. State aktif
     * lama tanpa runId juga tidak dihidupkan bila ada tombstone: sesudah
     * update, tidak ada bukti state itu bukan pekerjaan yang dihentikan.
     */
    public static int restoreDecisionForRun(boolean firstBindInProcess,
                                            boolean waiting, boolean paused,
                                            boolean accessibilityPause,
                                            long ageMs, long activeRunId,
                                            long stoppedRunId) {
        if (stoppedRunId > 0 && (activeRunId == stoppedRunId
                || activeRunId <= 0)) {
            return RESTORE_NEVER;
        }
        return restoreDecision(firstBindInProcess, waiting, paused,
                accessibilityPause, ageMs);
    }

    /** Padding bawah footer sambutan dalam dp; tidak pernah mepet nav. */
    public static int welcomeFooterBottomPaddingDp(int systemInsetDp) {
        return 36 + Math.max(0, systemInsetDp);
    }

    /** Masuk Pekerjaan 2 dengan gate terbuka: pilihan langsung terlihat. */
    public static boolean shouldScrollJob2PickOnEnter(int gate, boolean running) {
        return gate != 0 && !running;
    }

    /** Union bukti parsial: tidak pernah menghapus nomor yang sudah tercatat. */
    public static TreeSet<Integer> unionObserved(TreeSet<Integer> recorded,
                                                 TreeSet<Integer> observed) {
        // Inventory tidak dipangkas AUTO_MAX: clone di atas batas
        // produk 40 tetap terbaca/tercatat apa adanya. Batas 40
        // hanya berlaku untuk seleksi pekerjaan, bukan bacaan grid.
        TreeSet<Integer> out = new TreeSet<>();
        if (recorded != null) {
            for (Integer n : recorded) {
                if (n != null && n >= 1) out.add(n);
            }
        }
        if (observed != null) {
            for (Integer n : observed) {
                if (n != null && n >= 1) out.add(n);
            }
        }
        return out;
    }

    /**
     * Pilihan Pekerjaan 2. Gate 2 memercayai pilihan manual mode
     * satu/rentang/bebas; mode semua selalu hanya dari record terbukti.
     */
    public static List<Integer> selectJob2Numbers(int gate, int mode,
                                                  TreeSet<Integer> detected,
                                                  int one, int from, int to,
                                                  TreeSet<Integer> selected) {
        TreeSet<Integer> det = detected == null ? new TreeSet<>() : detected;
        boolean trustManual = gate == 2;
        List<Integer> out = new ArrayList<>();
        if (gate == 0) return out;
        switch (mode) {
            case 0: {
                int n = Math.max(1, Math.min(AUTO_MAX, one));
                if (det.contains(n) || trustManual) out.add(n);
                break;
            }
            case 1: {
                int lo = Math.max(1, Math.min(AUTO_MAX, from));
                int hi = Math.max(lo, Math.min(AUTO_MAX, to));
                for (int n = lo; n <= hi; n++) {
                    if (det.contains(n) || trustManual) out.add(n);
                }
                break;
            }
            case 2:
                if (selected != null) {
                    for (Integer n : selected) {
                        if (n != null && n >= 1 && n <= AUTO_MAX
                                && (det.contains(n) || trustManual)) out.add(n);
                    }
                }
                break;
            default:
                // Semua nomor: batas produk 40 yang sama dengan
                // EngineControl; inventory >40 tetap terbaca di
                // catatan, tetapi tidak ikut seleksi pekerjaan.
                for (Integer n : det) {
                    if (n != null && n >= 1 && n <= AUTO_MAX) out.add(n);
                }
                break;
        }
        return out;
    }

    /**
     * Klasifikasi halaman dari penanda eksplisit. Grid Clone App hanya
     * diakui bila judul + tab Alat/Tools terlihat; label VMOS saja tidak
     * cukup karena label yang sama muncul di daftar pilih aplikasi.
     */
    public static Page classifyPage(boolean inCloneApp, boolean cloneTitle,
                                    boolean toolsTab, boolean pickAppTitle,
                                    boolean renameTitle, boolean emailField,
                                    boolean loginButton, boolean passwordField,
                                    boolean passwordButton, boolean homeMarker,
                                    boolean otherApp) {
        return classifyPage(inCloneApp, cloneTitle, toolsTab, pickAppTitle,
                renameTitle, false, emailField, loginButton, passwordField,
                passwordButton, homeMarker, otherApp);
    }

    /**
     * @param wrongCloneTab penanda eksplisit tab Clone App yang salah
     *                      (Temukan/Pusat permainan/Saya) yang sudah
     *                      dibuktikan pemanggil bukan grid nyata;
     *                      halaman ini harus dipulihkan ke tab Clone,
     *                      bukan ditunggu sebagai UNKNOWN. Penanda ini
     *                      menang atas judul Clone App/Alat yang dapat
     *                      tetap terlihat di header tab salah.
     */
    public static Page classifyPage(boolean inCloneApp, boolean cloneTitle,
                                    boolean toolsTab, boolean pickAppTitle,
                                    boolean renameTitle, boolean wrongCloneTab,
                                    boolean emailField, boolean loginButton,
                                    boolean passwordField,
                                    boolean passwordButton, boolean homeMarker,
                                    boolean otherApp) {
        return classifyPage(inCloneApp, cloneTitle, toolsTab, pickAppTitle,
                renameTitle, wrongCloneTab, false, emailField, loginButton,
                passwordField, passwordButton, homeMarker, otherApp);
    }

    /**
     * @param cloneGridEvidence bukti makna grid tergulir dari
     *                          {@link #cloneGridEvidence}; bukti ini
     *                          menang atas ketiadaan judul/Alat dan atas
     *                          tab bawah yang terlihat, tetapi pemanggil
     *                          sudah menolaknya bila tab lain terpilih
     *                          atau Pusat permainan tampil.
     */
    public static Page classifyPage(boolean inCloneApp, boolean cloneTitle,
                                    boolean toolsTab, boolean pickAppTitle,
                                    boolean renameTitle, boolean wrongCloneTab,
                                    boolean cloneGridEvidence,
                                    boolean emailField, boolean loginButton,
                                    boolean passwordField,
                                    boolean passwordButton, boolean homeMarker,
                                    boolean otherApp) {
        if (inCloneApp) {
            if (renameTitle) return Page.RENAME_CLONE;
            if (pickAppTitle) return Page.PICK_APP;
            if (cloneGridEvidence) return Page.CLONE_MAIN;
            if (wrongCloneTab) return Page.CLONE_WRONG_TAB;
            if (cloneTitle && toolsTab) return Page.CLONE_MAIN;
            return Page.UNKNOWN;
        }
        if (emailField && loginButton) return Page.LOGIN_EMAIL;
        if (passwordField && passwordButton) return Page.LOGIN_PASSWORD;
        if (homeMarker && !emailField && !passwordField) return Page.VMOS_HOME;
        return otherApp ? Page.OTHER_APP : Page.UNKNOWN;
    }

    public static String pageLabel(Page page) {
        if (page == null) return "halaman belum kukenali";
        switch (page) {
            case CLONE_MAIN: return "halaman utama Clone App";
            case CLONE_WRONG_TAB: return "tab Clone App yang salah (bukan grid clone)";
            case PICK_APP: return "halaman Pilih APP";
            case RENAME_CLONE: return "halaman Ubah nama/ikon";
            case LOGIN_EMAIL: return "halaman login email";
            case LOGIN_PASSWORD: return "halaman kata sandi";
            case VMOS_HOME: return "halaman utama VMOSCloud";
            case OTHER_APP: return "aplikasi lain";
            default: return "halaman belum kukenali";
        }
    }

    // ------------------------------------------------------------ kecepatan

    /**
     * Kecepatan pilihan hanya mengatur tahap pembuatan. Periksa clone
     * (verify-only) dan fase buka/pindai/putuskan/verifikasi grid selalu
     * memakai ritme Cepat agar Lambat tidak membuat check-only 35-40
     * detik; hold pembuatan/Pause tetap memakai speed asli pemanggil.
     */
    public static int timingSpeed(int speed, boolean scanPhase) {
        return scanPhase ? 0 : Math.max(0, Math.min(2, speed));
    }

    /** 0 Cepat, 1 Normal, 2 Lambat. */
    public static long tickMs(int speed) {
        return speed <= 0 ? 350L : speed >= 2 ? 1500L : 700L;
    }

    public static double speedFactor(int speed) {
        return speed <= 0 ? 0.55 : speed >= 2 ? 2.0 : 1.0;
    }

    /** Jeda antartahap diskala; batas minimum menjaga UI sempat berubah. */
    public static long scaledDelay(int speed, long baseMs) {
        return Math.max(120L, Math.round(baseMs * speedFactor(speed)));
    }

    /**
     * Deadline menunggu halaman sama untuk semua speed (nilai paling
     * sabar): halaman lambat membuka tidak boleh waiting di Cepat/
     * Normal tetapi lanjut di Lambat. Speed hanya mengubah jeda
     * antartahap yang sudah terbukti, bukan kesabaran/keputusan.
     */
    public static long stageDeadlineMs(int speed, long baseMs) {
        return Math.round(baseMs * 1.6);
    }

    /**
     * Transisi pembuatan (FAB->Pilih, PILIH->Edit, nama bawaan
     * menetap) baru boleh dinyatakan meleset/tak terduga sesudah
     * ambang waktu tetap yang tidak ter-skala speed. Sebelum itu
     * halaman asal yang masih terbaca berarti "masih membuka",
     * bukan alasan mengetuk ulang.
     */
    public static final long CREATION_TRANSITION_SETTLE_MS = 12000L;

    public static boolean creationTransitionSettled(long attemptAtMs,
                                                    long nowMs) {
        return attemptAtMs <= 0L
                || nowMs - attemptAtMs >= CREATION_TRANSITION_SETTLE_MS;
    }

    // ------------------------------------------------------------ kendali
    public static final int CONTROL_NONE = 0;
    public static final int CONTROL_PAUSE = 1;
    public static final int CONTROL_RESUME = 2;
    public static final int CONTROL_STOP = 3;

    /** Matriks Pause/Lanjut/Berhenti: Lanjut hanya dari Pause eksplisit. */
    public static int controlDecision(boolean running, boolean paused,
                                      boolean waiting, int request) {
        if (!running) return CONTROL_NONE;
        if (request == CONTROL_STOP) return CONTROL_STOP;
        if (request == CONTROL_PAUSE) return paused ? CONTROL_NONE : CONTROL_PAUSE;
        if (request == CONTROL_RESUME) {
            return paused ? CONTROL_RESUME : CONTROL_NONE;
        }
        return CONTROL_NONE;
    }

    /**
     * Perintah hanya sah untuk run yang ditampilkan saat tombol dibuat.
     * Berhenti duplikat untuk run yang sudah ditombstone adalah idempoten;
     * perintah run lama tidak pernah mengenai run baru.
     */
    public static int controlDecisionForRun(boolean running, boolean paused,
                                            boolean waiting, int request,
                                            long commandRunId,
                                            long activeRunId,
                                            long stoppedRunId) {
        if (commandRunId <= 0 || activeRunId <= 0) return CONTROL_NONE;
        if (commandRunId == stoppedRunId) {
            return request == CONTROL_STOP && commandRunId == activeRunId
                    ? CONTROL_STOP : CONTROL_NONE;
        }
        if (commandRunId != activeRunId) return CONTROL_NONE;
        return controlDecision(running, paused, waiting, request);
    }

    /** Pilihan menunggu basi tidak berlaku ke pekerjaan/run berikutnya. */
    public static boolean waitingChoiceAllowedForRun(long commandRunId,
                                                     long activeRunId,
                                                     long stoppedRunId,
                                                     boolean running,
                                                     boolean waiting) {
        return running && waiting && commandRunId > 0
                && commandRunId == activeRunId
                && commandRunId != stoppedRunId;
    }

    public static final int WAITING_CHOICE_REJECT_STALE = 0;
    public static final int WAITING_CHOICE_REJECT_UNBOUND = 1;
    public static final int WAITING_CHOICE_ACCEPT_BIND_START = 2;

    /**
     * Pilihan waiting sesudah update/proses baru hanya diterima dari
     * render revisi waiting yang masih berlaku. Tombol render lama
     * wajib dibangun ulang (token struktur memuat revisi), bukan
     * ditolak diam-diam selamanya; pilihan segar mengikat service
     * lalu memulai tick. Tanpa ketukan, restore tetap HOLD.
     */
    public static int waitingChoiceDecision(long commandRunId,
                                            long activeRunId,
                                            long stoppedRunId,
                                            boolean engineActive,
                                            boolean hasWaiting,
                                            long commandRevision,
                                            long currentRevision,
                                            boolean serviceBound) {
        if (!waitingChoiceAllowedForRun(commandRunId, activeRunId,
                stoppedRunId, engineActive, hasWaiting)
                || (commandRevision > 0
                    && commandRevision != currentRevision)) {
            return WAITING_CHOICE_REJECT_STALE;
        }
        return serviceBound ? WAITING_CHOICE_ACCEPT_BIND_START
                : WAITING_CHOICE_REJECT_UNBOUND;
    }

    /** Token struktur waiting: revisi berubah = tombol dibangun ulang. */
    public static String waitingStructureToken(long runId, String kind,
                                               long waitingRevision,
                                               String message) {
        return runId + "|" + (kind == null ? "" : kind) + "|"
                + waitingRevision + "|"
                + (message == null ? 0 : message.hashCode());
    }

    /**
     * Tombol/kolom di kartu panel yang dapat digulir wajib mengklaim
     * stream sejak DOWN. Tanpa itu ScrollView induk dapat mengintersep
     * MOVE kecil khas tap jarak jauh, mengirim ACTION_CANCEL ke tombol
     * yang sudah tampak tertekan, dan click UP tidak pernah terjadi.
     */
    public static boolean panelButtonClaimsTouchStream(boolean button,
                                                       boolean editText) {
        return button || editText;
    }

    /** Jitter tap masih ketukan; geser jauh adalah scroll/drag. */
    public static boolean panelButtonTapWithinTolerance(float dx, float dy,
                                                        int tolerancePx) {
        return tolerancePx >= 0
                && dx * dx + dy * dy <= (float) tolerancePx * tolerancePx;
    }

    /**
     * Fallback UP tombol panel hanya untuk DOWN yang sama, masih dalam
     * toleransi tap, belum ditangani klik normal, dan bukan drag jauh.
     * Ini memicu pilihan tepat sekali tanpa auto-resume tanpa ketukan.
     */
    public static boolean panelButtonFallbackClick(boolean downOnButton,
                                                   boolean upWithinTolerance,
                                                   boolean alreadyHandled,
                                                   boolean draggedBeyondTolerance) {
        return downOnButton && upWithinTolerance && !alreadyHandled
                && !draggedBeyondTolerance;
    }

    /**
     * Toggle logo 妻: ketuk tanpa geser pada kartu besar (menu/
     * running/waiting) mengecilkan panel; drag tetap menggeser dan
     * scanCompact tetap terkunci (tidak toggle, tidak drag).
     */
    public static boolean panelHeaderLogoTapMinimizes(boolean cardOpen,
                                                      boolean scanCompact,
                                                      boolean moved) {
        return cardOpen && !scanCompact && !moved;
    }

    /**
     * Tinggi efektif panel untuk clamp posisi: estimasi mode tidak
     * boleh mengalahkan tinggi aktual terukur (kartu/bar teks
     * panjang), dan tidak pernah melebihi layar. Clamp dengan
     * estimasi basi memotong ekor kartu/bar di bawah layar.
     */
    public static int panelEffectiveHeightDp(int estimatedDp,
                                             int measuredDp,
                                             int screenDp) {
        int height = Math.max(estimatedDp, measuredDp);
        if (screenDp > 0) height = Math.min(height, screenDp);
        return Math.max(1, height);
    }

    /**
     * Waiting yang dikecilkan user tetap bar kendali hanya untuk
     * revisi waiting yang sama pada run yang sama. Waiting baru
     * (revisi/run berubah) selalu tampil penuh lagi agar keputusan
     * baru tidak tersembunyi di balik bar.
     */
    public static boolean waitingPanelMinimized(boolean minimized,
                                                long minimizedRunId,
                                                long minimizedRevision,
                                                long runId,
                                                long waitingRevision) {
        return minimized && runId > 0 && minimizedRunId == runId
                && waitingRevision > 0
                && minimizedRevision == waitingRevision;
    }

    /** Keputusan mengikat ulang waiting tersimpan ke service. */
    public static final int WAITING_REBIND_REJECT = 0;
    public static final int WAITING_REBIND_ALREADY = 1;
    public static final int WAITING_REBIND_RESTORE = 2;

    /**
     * Waiting sah di Store boleh diikat ulang hanya oleh keputusan
     * eksplisit/reconnect, tidak pernah menghidupkan tombstone dan tidak
     * pernah membajak run lain yang sedang berjalan di service. Service
     * idle atau divergen pada run yang sama dipulihkan dari Store; hasil
     * restore waiting tetap ditahan sampai pilihan user diterapkan.
     */
    public static int savedWaitingRebindDecision(long commandRunId,
                                                 long activeRunId,
                                                 long stoppedRunId,
                                                 boolean engineActive,
                                                 boolean hasWaiting,
                                                 boolean serviceRunning,
                                                 long serviceRunId,
                                                 boolean serviceWaiting) {
        if (!waitingChoiceAllowedForRun(commandRunId, activeRunId,
                stoppedRunId, engineActive, hasWaiting)) {
            return WAITING_REBIND_REJECT;
        }
        if (serviceRunning && serviceRunId != commandRunId) {
            return WAITING_REBIND_REJECT;
        }
        if (serviceRunning && serviceWaiting) {
            return WAITING_REBIND_ALREADY;
        }
        return WAITING_REBIND_RESTORE;
    }

    /**
     * Lanjut generik pada bar/footer/notifikasi berarti pilihan waiting
     * hanya untuk kind yang memang berlabel Lanjut. Skip/manual punya
     * arti khusus (lewati/saran) sehingga Lanjut generik di sana tetap
     * hanya membuka jeda dan tidak memilih diam-diam.
     */
    public static boolean resumeRoutesToWaitingChoice(String waitingKind) {
        String kind = waitingKind == null ? "" : waitingKind.trim();
        return kind.isEmpty() || "generic".equals(kind)
                || "retry".equals(kind) || "verify".equals(kind)
                || "verify-clone".equals(kind) || "fill-pass".equals(kind);
    }

    /**
     * Debounce kendali: Berhenti tidak pernah ditelan Pause/Lanjut
     * sebelumnya. Duplikat dan toggle berlawanan yang terlalu rapat
     * dibuang agar ketuk ganda tidak berubah arti.
     */
    public static boolean controlDebounceAccept(long lastAt, int lastRequest,
                                                long lastRunId, int request,
                                                long runId, long now) {
        if (request == CONTROL_STOP) return true;
        if (lastAt <= 0 || now - lastAt >= 700L) return true;
        if (runId != lastRunId) return true;
        return request != lastRequest
                && !((lastRequest == CONTROL_PAUSE
                        && request == CONTROL_RESUME)
                    || (lastRequest == CONTROL_RESUME
                        && request == CONTROL_PAUSE));
    }

    /** State hanya boleh dipersist oleh run aktif yang belum ditombstone. */
    public static boolean canPersistEngineRun(long capturedRunId,
                                              long activeRunId,
                                              long stoppedRunId,
                                              long capturedEpoch,
                                              long currentEpoch) {
        return capturedRunId > 0 && capturedRunId == activeRunId
                && capturedRunId != stoppedRunId
                && capturedEpoch == currentEpoch;
    }

    /** Aksi/gesture hanya untuk run aktif, epoch sama, tanpa tombstone. */
    public static boolean canDispatchEngineAction(boolean running,
                                                  boolean paused,
                                                  boolean waiting,
                                                  long capturedRunId,
                                                  long activeRunId,
                                                  long stoppedRunId,
                                                  long capturedEpoch,
                                                  long currentEpoch) {
        return running && !paused && !waiting
                && canPersistEngineRun(capturedRunId, activeRunId,
                        stoppedRunId, capturedEpoch, currentEpoch);
    }

    /**
     * Target yang dihentikan sebelum Klon tetapi kemudian teramati ada
     * adalah penyimpangan yang wajib ditandai, bukan diserap diam-diam.
     * Bila Klon sudah terkirim, kemunculannya memang harus diperiksa.
     */
    public static boolean stoppedTargetObserved(int stoppedTarget,
                                                int stoppedPhase,
                                                TreeSet<Integer> observed) {
        return stoppedTarget >= 1 && stoppedTarget <= AUTO_MAX
                && stoppedPhase < CLONE_INTENT_CONFIRM_SENT
                && observed != null && observed.contains(stoppedTarget);
    }

    /** Callback lama sesudah Berhenti tidak pernah boleh menekan Klon. */
    public static boolean cloneConfirmAllowedAtEpoch(String value, int expected,
                                                     boolean alreadyTapped,
                                                     long capturedEpoch,
                                                     long currentEpoch,
                                                     boolean running,
                                                     boolean paused,
                                                     boolean waiting) {
        return running && !paused && !waiting
                && capturedEpoch == currentEpoch
                && cloneConfirmAllowed(value, expected, alreadyTapped);
    }

    public static boolean cloneConfirmAllowedForRun(
            String value, int expected, boolean alreadyTapped,
            long capturedEpoch, long currentEpoch, boolean running,
            boolean paused, boolean waiting, long capturedRunId,
            long activeRunId, long stoppedRunId) {
        return canDispatchEngineAction(running, paused, waiting,
                capturedRunId, activeRunId, stoppedRunId,
                capturedEpoch, currentEpoch)
                && cloneConfirmAllowed(value, expected, alreadyTapped);
    }

    public static String stoppedCloneMessage(int intentPhase, int expected,
                                             boolean verifyOnly) {
        if (verifyOnly) return "Periksa clone dihentikan, anata. "
                + "Tidak ada yang kulanjutkan diam-diam.";
        if (intentPhase >= CLONE_INTENT_CONFIRM_SENT) {
            return "Dihentikan sesudah Klon terkirim, anata. Hasilnya "
                    + "perlu diperiksa di grid; aku tidak membuat clone lain.";
        }
        if (expected >= 1 && expected <= AUTO_MAX) {
            return "Dihentikan sebelum Klon, anata. VMOSCloud" + expected
                    + " tidak kubuat dan tidak kulanjutkan diam-diam.";
        }
        return "Dihentikan sebelum Klon, anata. Tidak ada clone yang "
                + "kubuat dan tidak kulanjutkan diam-diam.";
    }

    /**
     * Jeda batas tahap pembuatan. Lambat memberi jendela Pause nyata di
     * grid/Pilih/Edit sebelum Klon; check-only tidak diperlambat.
     * Cloud 2.0.10: Lambat 3/4 detik masih selesai sebelum Pause panel
     * ditemukan manusia, jadi batas awal/pre-Klon kini 5/6 detik.
     * kind: 1 tambah, 2 pilih, 3 Ubah nama/ikon, 4 sebelum Klon.
     */
    public static long creationBoundaryDelayMs(int speed, boolean verifyOnly,
                                               int kind) {
        if (verifyOnly || kind < 1 || kind > 4) return 0L;
        if (speed >= 2) return kind == 4 ? 6000L : 5000L;
        if (speed == 1) return kind == 4 ? 1200L : 700L;
        return 0L;
    }

    /**
     * Tenggang awal pembuatan sesudah Clone App dibuka. Bar Pause/
     * Berhenti harus sempat terlihat dan ditekan manusia sebelum tick
     * pertama bertindak; check-only tidak ditahan sama sekali.
     */
    public static long creationStartHoldMs(int speed, boolean verifyOnly) {
        if (verifyOnly) return 0L;
        if (speed >= 2) return 5000L;
        if (speed == 1) return 1500L;
        return 0L;
    }

    /**
     * Bar kendali aktif Pekerjaan 1 di luar Tsuma tidak boleh hilang
     * hanya karena panel pernah disembunyikan sebelum pekerjaan mulai:
     * Pause/Berhenti harus langsung terlihat tanpa mengetuk bola dulu.
     * Di aplikasi sendiri footer MainActivity yang memegang kendali.
     */
    public static boolean activeControlBarVisible(boolean ownAppForeground,
                                                  boolean panelRequested,
                                                  boolean panelHidden,
                                                  boolean canOverlay,
                                                  boolean engineActive,
                                                  int engineJob,
                                                  boolean decisionShowing) {
        if (ownAppForeground || !canOverlay) return false;
        // Pause/Berhenti kedua pekerjaan dan kartu keputusan/selesai
        // adalah konfirmasi keselamatan: tetap tampil di halaman apa
        // pun walau panel biasa pernah disembunyikan/tidak diminta.
        if (decisionShowing) return true;
        if (engineActive && (engineJob == 1 || engineJob == 2)) return true;
        if (!panelRequested) return false;
        return !panelHidden;
    }

    /**
     * Jangkar bar kendali aktif: tengah horizontal dan y pilihan v1
     * (180dp, dikirim pemanggil dalam px), dibatasi agar seluruh bar
     * tetap di layar. Posisi bola lama tidak lagi menentukan tempat
     * Pause/Berhenti pada run baru; avoidance tetap boleh menggeser
     * sementara bila bar menutupi target/dialog.
     */
    public static int[] activeBarAnchor(int screenW, int screenH,
                                        int barW, int barH,
                                        int margin, int preferredY) {
        int x = Math.max(0, (screenW - barW) / 2);
        int maxY = Math.max(margin, screenH - barH - margin);
        int y = Math.max(margin, Math.min(preferredY, maxY));
        return new int[]{x, y};
    }

    /**
     * Hold sebelum Klon yang di-arm ulang setiap Lanjut eksplisit.
     * Temuan cloud 2.0.9: Pause pertama menahan, tetapi sesudah Lanjut
     * Klon terkirim sebelum Pause kedua sempat ditekan. Lambat tetap
     * ~4 detik; Normal/Cepat mendapat jendela Pause nyata tanpa mengubah
     * kecepatan tahap lain. Check-only dan Klon yang sudah terkirim
     * tidak ditahan.
     */
    public static long resumeBeforeKlonHoldMs(int speed, boolean verifyOnly,
                                              int intentPhase) {
        if (verifyOnly || intentPhase >= CLONE_INTENT_CONFIRM_SENT) return 0L;
        if (speed >= 2) return 4000L;
        if (speed == 1) return 2000L;
        return 1200L;
    }

    /** Tenggang tick pertama sesudah Lanjut agar Pause panel/bar siap. */
    public static long resumeGraceMs(int speed, boolean verifyOnly,
                                     int intentPhase) {
        if (verifyOnly || intentPhase >= CLONE_INTENT_CONFIRM_SENT) return 0L;
        if (speed >= 2) return 1500L;
        if (speed == 1) return 1000L;
        return 800L;
    }

    /** Sakura v1 ~50ms/frame: frame jatuh tempo hanya sesudah 48ms. */
    public static boolean sakuraFrameDue(long lastDrawMs, long nowMs) {
        return lastDrawMs <= 0L || nowMs - lastDrawMs >= 48L;
    }

    /** dt sakura dibatasi agar jeda panjang tidak melompat, jitter 50ms utuh. */
    public static float sakuraDtSeconds(long lastMs, long nowMs) {
        if (lastMs <= 0L || nowMs <= lastMs) return 0f;
        return Math.min(0.08f, (nowMs - lastMs) / 1000f);
    }

    /**
     * Gate hanya sah untuk revision snapshot saat dibuka. Bukti parsial
     * yang mengubah snapshot sesudah pindai/Sudah sesuai membatalkan gate
     * lama, baik gate pindai maupun gate manual.
     */
    public static boolean job2GateStillValid(int gate, long gateRevision,
                                             long currentRevision,
                                             boolean scanFailed) {
        if (gate == 0 || scanFailed) return false;
        return gateRevision <= 0 || gateRevision == currentRevision;
    }

    /** Normalisasi pasangan draft agar label dan nilai terpasang sama. */
    public static int[] normalizeDraftRange(int from, int to, boolean fromChanged) {
        int lo = Math.max(1, Math.min(AUTO_MAX, from));
        int hi = Math.max(1, Math.min(AUTO_MAX, to));
        if (lo > hi) {
            if (fromChanged) hi = lo; else lo = hi;
        }
        return new int[]{lo, hi};
    }

    /** Login hanya diadopsi dari package clone yang sudah terikat sesi. */
    public static boolean loginPackageAdoptable(String rootPackage,
                                                String boundPackage,
                                                boolean tappedExactClone,
                                                String ownPackage,
                                                String clonePackage) {
        if (rootPackage == null || rootPackage.isEmpty()
                || rootPackage.equals(ownPackage)
                || rootPackage.equals(clonePackage)) return false;
        if (boundPackage != null && !boundPackage.isEmpty()) {
            return boundPackage.equals(rootPackage);
        }
        return tappedExactClone;
    }

    /**
     * Halaman email sah dikenali dari makna gabungannya, bukan judul
     * persis atau root package. Kolom email + MASUK/DAFTAR saja belum
     * cukup di jendela gabungan clone virtualisasi: wajib ada sedikitnya
     * dua tanda pendukung se-package (persetujuan/checkbox, Google,
     * Facebook, kepala VMOS, metode masuk lain). Bacaan transien dengan
     * tombol hanya "Masuk" tidak memenuhi tombol email ini.
     */
    public static boolean loginEmailMeaning(boolean emailField,
                                            boolean emailSubmitButton,
                                            int supportingSigns) {
        return emailField && emailSubmitButton && supportingSigns >= 2;
    }

    /** Halaman kata sandi: kolom + MASUK + tanda akun/kata sandi. */
    public static boolean loginPasswordMeaning(boolean passwordField,
                                               boolean passwordSubmitButton,
                                               int supportingSigns) {
        return passwordField && passwordSubmitButton && supportingSigns >= 1;
    }

    /**
     * Skor kandidat kolom kata sandi. Label dan wrapper TextInputLayout
     * dapat membawa teks/ID yang sama dengan EditText di dalamnya, dan
     * snapshot breadth-first membaca wrapper lebih dulu; first-match
     * lama dapat mengisi node yang tidak editable sehingga semua cara
     * gagal. Kolom editable berkelas EditText/berflag password menang;
     * label non-editable ditolak, wrapper hanya cadangan terakhir.
     */
    public static int passwordFieldScore(boolean editable, boolean password,
                                         boolean editTextClass,
                                         boolean passwordResourceId,
                                         boolean exactHint, boolean visible,
                                         boolean enabled, int width,
                                         int height, int screenWidth,
                                         float density) {
        if (!visible || !enabled || width <= 0 || height <= 0) return -1;
        float d = density <= 0f ? 1f : density;
        if (screenWidth > 0 && width < screenWidth * 0.25f) return -1;
        if (height < 24f * d || height > 140f * d) return -1;
        if (!editable && !password && !passwordResourceId) return -1;
        int score = 0;
        if (editable) score += 40;
        if (password) score += 30;
        if (editTextClass) score += 20;
        if (passwordResourceId) score += 15;
        if (exactHint) score += 10;
        return score;
    }

    /**
     * Bukti kolom kata sandi terisi tanpa membaca/mencatat isinya.
     * Teks persis diperiksa pemanggil. Di sini: titik masked sepanjang
     * kata sandi selalu bukti; titik masked berapa pun hanya bukti
     * sesudah pengiriman nilai penuh kita diterima sistem
     * (ACTION_SET_TEXT/ACTION_PASTE mengembalikan true), karena
     * tampilan masked VMOS dapat tidak sepanjang kata sandinya dan
     * titik sisa prefix tidak boleh dianggap selesai. Placeholder
     * yang masih tampil bukan bukti.
     */
    public static boolean passwordMaskedFilled(String shownText,
                                               int expectedLength,
                                               boolean fullDispatchAccepted) {
        if (shownText == null || expectedLength <= 0) return false;
        String t = shownText.trim();
        if (t.isEmpty()
                || t.toLowerCase(java.util.Locale.ROOT)
                        .contains("masukkan kata sandi")) return false;
        String stripped = t.replace("•", "").replace("●", "")
                .replace("*", "").replace("·", "").replace(" ", "");
        if (!stripped.isEmpty()) return false;
        int dots = t.replace(" ", "").length();
        return dots == expectedLength
                || (fullDispatchAccepted && dots > 0);
    }

    /**
     * Pengisian kata sandi sudah dimulai bila ada attempt/step,
     * verifikasi dispatch yang menunggu, atau aksi set-text/tempel
     * yang sudah dicoba. Sesudah titik ini masked yang tampil adalah
     * progres kita (parsial atau penuh), bukan titik lama milik orang
     * lain, sehingga tidak boleh dikosongkan/restart oleh tick berikut.
     */
    public static boolean passwordFillStarted(int fillAttempt, int fillStep,
                                              boolean verifyPending,
                                              boolean setTextAttempted,
                                              boolean pasteAttempted,
                                              boolean fullDispatchAccepted) {
        return fillAttempt > 0 || fillStep > 0 || verifyPending
                || setTextAttempted || pasteAttempted
                || fullDispatchAccepted;
    }

    /**
     * Mengosongkan titik lama hanya sah sebelum pengisian kita mulai,
     * sekali, dan hanya bila belum pernah terverifikasi terisi oleh
     * kita. Ini mencegah tick verifikasi sesudah dispatch penuh
     * menghapus masked yang baru saja kita isi.
     */
    public static boolean passwordClearPreexistingAllowed(
            boolean filledByUs, int clearAttempts, boolean fillStarted) {
        return !filledByUs && clearAttempts < 1 && !fillStarted;
    }

    /**
     * Selesai mengisi hanya bila dispatch nilai penuh diterima dan
     * masked tampil, atau kolom yang sebelumnya terbukti kosong kini
     * masked sepanjang nilai sesudah pengisian kita dimulai (dispatch
     * virtualisasi dapat mengembalikan false walau teks masuk).
     * Masked parsial sebelum dispatch penuh tidak pernah selesai.
     */
    public static boolean passwordFillDone(boolean maskedFilled,
                                           boolean fullDispatchAccepted,
                                           boolean sawEmptyBeforeFill,
                                           boolean fillStarted) {
        return maskedFilled && (fullDispatchAccepted
                || (sawEmptyBeforeFill && fillStarted));
    }

    /**
     * Verifikasi sesudah dispatch penuh diberi beberapa tick render
     * sebelum keputusan berikutnya, termasuk bila dispatch virtualisasi
     * mengembalikan false walau teks sebenarnya masuk. Snapshot
     * placeholder pertama dapat basi; langsung clipboard akan menimpa
     * progres yang mungkin sudah exact/masked.
     */
    public static boolean passwordVerifyShouldAdvance(int verifyTicks,
                                                      boolean fullDispatchAccepted) {
        return verifyTicks >= 3;
    }

    public static final int PASS_EMPTY_WAIT = 0;
    public static final int PASS_EMPTY_REFILL = 1;
    public static final int PASS_EMPTY_WAITING = 2;

    /**
     * Snapshot kosong sesudah masked terverifikasi tidak langsung
     * mereset pengisian: tunggu kestabilan, isi ulang sekali bila
     * benar-benar kosong menetap, lalu waiting beralasan bila tetap
     * hilang. Tanpa latch verifikasi, kembali ke tahap isi dengan
     * progres attempt/step dipertahankan pemanggil.
     */
    public static int passwordEmptySnapshotDecision(
            boolean maskedVerified, int emptyTicks, int refillCycles) {
        if (!maskedVerified) return PASS_EMPTY_REFILL;
        if (emptyTicks < 3) return PASS_EMPTY_WAIT;
        return refillCycles < 1 ? PASS_EMPTY_REFILL : PASS_EMPTY_WAITING;
    }

    /**
     * Gate MASUK: hanya sesudah masked terverifikasi dari dispatch
     * penuh kita, kolom saat ini cocok atau latch verifikasi masih
     * sah, dan MASUK belum pernah tertekan. Masked parsial saja
     * tidak pernah membuka gate.
     */
    public static boolean passwordSubmitGate(boolean filledByUs,
                                             boolean maskedVerified,
                                             boolean fullDispatchAccepted,
                                             boolean fieldMatchesNow,
                                             boolean passwordSubmitted) {
        return filledByUs && maskedVerified && fullDispatchAccepted
                && fieldMatchesNow && !passwordSubmitted;
    }

    public static final int PASS_LATCH_FILL = 0;
    public static final int PASS_LATCH_SUBMIT = 1;
    public static final int PASS_LATCH_HOLD = 2;

    /**
     * Latch masked: sesudah dispatch penuh kita terverifikasi masked,
     * snapshot sesaat yang kosong/tidak terbaca/placeholder tidak
     * mereset bukti dan tidak memicu refill/paste/focus lagi. Tahap
     * berikutnya hanya MASUK sekali; sesudah dispatch MASUK nyata
     * keputusan menjadi HOLD agar tidak pernah submit kedua.
     */
    public static int passwordLatchDecision(boolean filledByUs,
                                            boolean maskedVerified,
                                            boolean fullDispatchAccepted,
                                            boolean passwordSubmitted) {
        if (passwordSubmitted) return PASS_LATCH_HOLD;
        return filledByUs && maskedVerified && fullDispatchAccepted
                ? PASS_LATCH_SUBMIT : PASS_LATCH_FILL;
    }

    /**
     * Sesi login dalam clone virtualisasi dapat terbaca ber-package
     * guest VMOS atau host Clone App, dan root jendela terpilih dapat
     * berbeda dari package node loginnya. Yang mengikat sesi adalah
     * konteks clone exact yang sudah diketuk/dibuktikan dialog, bukan
     * root semata. Package asing yang berbeda dari guest terikat tetap
     * ditolak; host Clone App hanya diterima dalam konteks exact.
     */
    public static boolean loginSessionAdoptable(String candidatePackage,
                                                String boundPackage,
                                                String rootPackage,
                                                boolean exactContext,
                                                String ownPackage,
                                                String clonePackage) {
        if (candidatePackage == null || candidatePackage.isEmpty()
                || candidatePackage.equals(ownPackage)) return false;
        String candidate = candidatePackage.toLowerCase(java.util.Locale.ROOT);
        if (candidate.contains("systemui") || candidate.contains("inputmethod")
                || candidate.contains("keyboard")
                || candidate.contains("permissioncontroller")
                || candidate.equals("android")) return false;
        if (candidatePackage.equals(clonePackage)) {
            return exactContext;
        }
        if (boundPackage != null && !boundPackage.isEmpty()
                && !boundPackage.equals(clonePackage)) {
            return boundPackage.equals(candidatePackage);
        }
        return exactContext;
    }

    /**
     * Urutan jendela snapshot gabungan. Dump uiautomator hanya melihat
     * root aktif (sering panel waiting Tsuma), sedangkan service harus
     * membaca semua jendela interaktif dan mengabaikan panelnya sendiri.
     * Dalam konteks login exact, guest terikat/guest login dikumpulkan
     * sebelum host Clone App agar grid host yang besar tidak menghabiskan
     * cap node atau menjadi root yang mengalahkan halaman kata sandi.
     * Di tahap grid, host Clone App tetap menang. Dialog izin sistem
     * selalu pertama agar interrupter melihatnya.
     */
    public static int snapshotWindowScore(String candidatePackage,
                                          String boundPackage,
                                          String clonePackage,
                                          boolean permissionDialog,
                                          boolean androidDialog,
                                          boolean exactLoginContext,
                                          boolean cloneExpected,
                                          boolean active, boolean focused,
                                          int layer) {
        if (candidatePackage == null || candidatePackage.isEmpty()) return -1;
        int score = 0;
        if (permissionDialog) score += 100;
        else if (androidDialog) score += 80;
        boolean clone = candidatePackage.equals(clonePackage);
        if (exactLoginContext) {
            if (boundPackage != null && boundPackage.equals(candidatePackage)
                    && !clone) score += 60;
            else if (!clone) score += 40;
            else score += 10;
        } else if (cloneExpected && clone) {
            score += 50;
        } else if (clone) {
            score += 5;
        }
        if (active) score += 8;
        if (focused) score += 4;
        score += Math.min(3, Math.max(0, layer));
        return score;
    }

    /** Bounds beririsan; node fokus harus menunjuk kolom yang sama. */
    public static boolean rectsOverlap(int aLeft, int aTop, int aRight,
                                       int aBottom, int bLeft, int bTop,
                                       int bRight, int bBottom) {
        return aRight > aLeft && aBottom > aTop
                && bRight > bLeft && bBottom > bTop
                && aLeft < bRight && bLeft < aRight
                && aTop < bBottom && bTop < aBottom;
    }

    public static final String FILL_REASON_SECRET_UNAVAILABLE =
            "kata-sandi-tidak-tersedia";
    public static final String FILL_REASON_ROOT_MISSING =
            "jendela-target-tidak-ada";
    public static final String FILL_REASON_CANDIDATE_MISSING =
            "kandidat-kolom-tidak-ada";
    public static final String FILL_REASON_CANDIDATE_NOT_EDITABLE =
            "kolom-tidak-editable";
    public static final String FILL_REASON_FOCUS_FAILED =
            "fokus-kolom-gagal";
    public static final String FILL_REASON_SET_TEXT_REJECTED =
            "set-text-ditolak";
    public static final String FILL_REASON_CLIPBOARD_UNAVAILABLE =
            "clipboard-tidak-tersedia";
    public static final String FILL_REASON_PASTE_FAILED =
            "tempel-gagal";
    public static final String FILL_REASON_PASTE_MENU_MISSING =
            "menu-tempel-tidak-tampil";
    public static final String FILL_REASON_MASKED_UNVERIFIED =
            "verifikasi-tertutup-gagal";

    /**
     * Kode alasan aman kegagalan isi kolom. Hanya keadaan aksi yang
     * dinilai; isi/panjang kata sandi tidak pernah masuk keputusan ini
     * selain boolean tersedia, sehingga aman untuk log/status waiting.
     */
    public static String passwordFillReason(boolean secretAvailable,
                                            boolean candidatePresent,
                                            boolean focusProven,
                                            boolean setTextAttempted,
                                            boolean setTextAccepted,
                                            boolean pasteAttempted,
                                            boolean pasteAccepted,
                                            boolean clipboardAvailable,
                                            boolean pasteMenuSeen,
                                            boolean dispatchAcceptedButUnverified) {
        return passwordFillReason(secretAvailable, true, candidatePresent,
                true, focusProven, setTextAttempted, setTextAccepted,
                pasteAttempted, pasteAccepted, clipboardAvailable,
                pasteMenuSeen, dispatchAcceptedButUnverified);
    }

    /**
     * Versi tegas berkode: tidak ada jendela target, tidak ada
     * kandidat, dan kandidat yang terbukti bukan kolom editable
     * dibedakan lalu berhenti/waiting. Kandidat virtualisasi yang
     * dispatch-nya diterima tidak dilabeli tidak editable hanya
     * karena flag editable snapshot tidak terbaca.
     */
    public static String passwordFillReason(boolean secretAvailable,
                                            boolean rootPresent,
                                            boolean candidatePresent,
                                            boolean candidateEditable,
                                            boolean focusProven,
                                            boolean setTextAttempted,
                                            boolean setTextAccepted,
                                            boolean pasteAttempted,
                                            boolean pasteAccepted,
                                            boolean clipboardAvailable,
                                            boolean pasteMenuSeen,
                                            boolean dispatchAcceptedButUnverified) {
        if (!secretAvailable) return FILL_REASON_SECRET_UNAVAILABLE;
        if (!rootPresent) return FILL_REASON_ROOT_MISSING;
        if (!candidatePresent) return FILL_REASON_CANDIDATE_MISSING;
        if (dispatchAcceptedButUnverified) {
            return FILL_REASON_MASKED_UNVERIFIED;
        }
        if (!candidateEditable && (setTextAttempted || pasteAttempted)
                && !setTextAccepted && !pasteAccepted) {
            return FILL_REASON_CANDIDATE_NOT_EDITABLE;
        }
        if (!clipboardAvailable) return FILL_REASON_CLIPBOARD_UNAVAILABLE;
        if (!focusProven && (setTextAttempted || pasteAttempted)
                && !setTextAccepted && !pasteAccepted) {
            return FILL_REASON_FOCUS_FAILED;
        }
        // Jalur utama kini ACTION_PASTE langsung, bukan menu long-press:
        // paste ditolak adalah tempel-gagal, bukan menu tidak tampil.
        if (pasteAttempted && !pasteAccepted) return FILL_REASON_PASTE_FAILED;
        if (setTextAttempted && !setTextAccepted) {
            return FILL_REASON_SET_TEXT_REJECTED;
        }
        return FILL_REASON_SET_TEXT_REJECTED;
    }

    /**
     * Halaman login menetap bila tanda makna yang sama stabil dua tick
     * dan jeda singkat, ATAU makna halaman yang sama sudah tampil terus
     * cukup lama walau signature node (hint/checkbox/root) bergetar di
     * snapshot gabungan. Tanpa jalan kedua, gerbang menetap dapat diam
     * selamanya melewati deadline tahap.
     */
    public static boolean loginPageSettledDecision(int stableTicks,
                                                   long signatureElapsedMs,
                                                   long meaningElapsedMs) {
        if (stableTicks >= 2 && signatureElapsedMs >= 700L) return true;
        return meaningElapsedMs >= 3000L;
    }

    // ------------------------------------------------------------ panel

    /** Gap bounds label email ke field; cloud density 2 = 20px. */
    public static final int EMAIL_LABEL_FIELD_GAP_DP = 10;

    /** Avoidance hanya sementara; kembali deterministik sesudah gesture. */
    public static final long PANEL_AVOIDANCE_RETURN_MS = 800L;

    /**
     * Selama run aktif, geometri bar/kartu kendali dikunci ke home:
     * status/log/heartbeat/clamp tidak boleh menggeser Pause/Berhenti.
     * Hanya drag user dan avoidance target/dialog nyata yang boleh
     * memindahkan panel, dan avoidance wajib kembali ke home.
     */
    public static boolean panelGeometryLocked(boolean engineActive) {
        return engineActive;
    }

    /** Return tidak ditunda oleh RUNNING/PAUSED/WAITING; hanya sentuhan. */
    public static boolean panelReturnDue(boolean movedAway,
                                         boolean touchingPanel,
                                         long lastMoveAwayAt,
                                         long now) {
        return movedAway && !touchingPanel
                && (lastMoveAwayAt <= 0L
                        || now - lastMoveAwayAt >= PANEL_AVOIDANCE_RETURN_MS);
    }

    /** Clamp aktif tanpa right-edge snap yang mengubah jangkar tengah. */
    public static int[] clampPanelPosition(int x, int y, int w, int h,
                                           int screenW, int screenH) {
        return new int[]{
                clamp(x, 0, Math.max(0, screenW - w)),
                clamp(y, 0, Math.max(0, screenH - h))
        };
    }

    /**
     * Bounds tombol bar aktif relatif terhadap jangkar. Urutan dan
     * ukuran tetap: Pause 84dp, gap 8dp, Berhenti 96dp, padding kanan
     * 8dp, tombol 52dp di bar 62dp. Label Pause/Lanjut tidak masuk
     * perhitungan sehingga tidak dapat menggeser Berhenti.
     * Mengembalikan {pauseL,pauseT,pauseR,pauseB,stopL,stopT,stopR,stopB}.
     */
    public static int[] activeBarButtonBounds(int barX, int barY, int barW,
                                              int densityPxPerDp) {
        int d = Math.max(1, densityPxPerDp);
        int pauseW = 84 * d;
        int stopW = 96 * d;
        int gap = 8 * d;
        int rightPad = 8 * d;
        int top = barY + 5 * d;
        int bottom = top + 52 * d;
        int stopLeft = barX + barW - rightPad - stopW;
        int pauseLeft = stopLeft - gap - pauseW;
        return new int[]{pauseLeft, top, pauseLeft + pauseW, bottom,
                stopLeft, top, stopLeft + stopW, bottom};
    }

    /**
     * Segmen swipe vertikal yang tidak melewati panel, agar koridor
     * pindai tidak lagi menggeser bar kendali. Panel bukan target atau
     * dialog; bila ruang di bawah/atas cukup, swipe dipersingkat di
     * sisi yang lebih luas. Null berarti tidak ada segmen aman dan
     * pemanggil boleh memakai avoidance sebagai jalan terakhir.
     * Mengembalikan {yAwal,yAkhir} sesuai arah up/down.
     */
    public static int[] swipeSegmentAvoidingPanel(int screenH,
                                                  int panelTop,
                                                  int panelBottom,
                                                  boolean up,
                                                  int margin) {
        int preferredStart = (int) (screenH * (up ? 0.78f : 0.30f));
        int preferredEnd = (int) (screenH * (up ? 0.30f : 0.78f));
        if (panelBottom <= panelTop) {
            return new int[]{preferredStart, preferredEnd};
        }
        int lo = Math.min(preferredStart, preferredEnd);
        int hi = Math.max(preferredStart, preferredEnd);
        if (panelBottom + margin <= lo || panelTop - margin >= hi) {
            return new int[]{preferredStart, preferredEnd};
        }
        int belowLo = Math.max(lo, panelBottom + margin);
        int aboveHi = Math.min(hi, panelTop - margin);
        int belowLength = hi - belowLo;
        int aboveLength = aboveHi - lo;
        int minLength = Math.max(120, screenH / 8);
        if (belowLength < minLength && aboveLength < minLength) return null;
        int segLo;
        int segHi;
        if (belowLength >= aboveLength) {
            segLo = belowLo;
            segHi = hi;
        } else {
            segLo = lo;
            segHi = aboveHi;
        }
        return up ? new int[]{segHi, segLo} : new int[]{segLo, segHi};
    }

    /**
     * Posisi panel ringkas khusus selama scan grid: bar kendali
     * (Pause/Berhenti tetap tampil) di tepi atas tengah layar.
     * Kartu waiting/scan yang mengembang dapat menutup hampir
     * seluruh koridor swipe (cloud: [16,160][656,1039] pada
     * 720×1280, segmen aman null untuk semua koridor), sehingga
     * semua gesture ditolak sebelum dispatch dan grid tidak pernah
     * bergerak. Selama scan panel wajib ringkas di sini; sesudah
     * scan/waiting posisi home dan teks waiting penuh dipulihkan.
     * Mengembalikan {x,y}.
     */
    public static int[] scanCompactPanelPosition(int screenW, int screenH,
                                                 int panelW, int panelH,
                                                 int margin) {
        int m = Math.max(0, margin);
        int maxX = Math.max(0, screenW - Math.max(0, panelW));
        int x = clamp((screenW - Math.max(0, panelW)) / 2, 0, maxX);
        int maxY = Math.max(0, screenH - Math.max(0, panelH));
        int y = clamp(m, 0, maxY);
        return new int[]{x, y};
    }

    /** True bila gesture vertikal di x melewati bounds panel. */
    public static boolean scanPanelBlocksVerticalGesture(
            int panelLeft, int panelTop, int panelRight, int panelBottom,
            int x, int y1, int y2, int margin) {
        if (panelRight <= panelLeft || panelBottom <= panelTop) {
            return false;
        }
        int m = Math.max(0, margin);
        return x >= panelLeft - m && x <= panelRight + m
                && Math.max(y1, y2) > panelTop - m
                && Math.min(y1, y2) < panelBottom + m;
    }

    /**
     * Posisi aman terdekat agar titik target tidak tertutup panel.
     * Mengembalikan posisi sekarang bila tidak menutupi; selain itu hanya
     * bergeser sejauh yang perlu ke kiri/kanan/atas/bawah (plus margin),
     * memilih jarak terkecil yang muat di layar.
     */
    public static int[] nearestSafePanelPosition(int targetX, int targetY,
                                                 int x, int y, int w, int h,
                                                 int screenW, int screenH,
                                                 int margin) {
        int maxX = Math.max(0, screenW - w);
        int maxY = Math.max(0, screenH - h);
        int cx = clamp(x, 0, maxX);
        int cy = clamp(y, 0, maxY);
        if (!covers(targetX, targetY, cx, cy, w, h, margin)) {
            return new int[]{cx, cy};
        }
        int[][] candidates = {
                {targetX - w - margin - 1, cy},
                {targetX + margin + 1, cy},
                {cx, targetY - h - margin - 1},
                {cx, targetY + margin + 1},
                {0, cy}, {maxX, cy}, {cx, 0}, {cx, maxY},
                {0, 0}, {maxX, 0}, {0, maxY}, {maxX, maxY}
        };
        int[] best = null;
        long bestDistance = Long.MAX_VALUE;
        for (int[] candidate : candidates) {
            int nx = clamp(candidate[0], 0, maxX);
            int ny = clamp(candidate[1], 0, maxY);
            if (covers(targetX, targetY, nx, ny, w, h, margin)) continue;
            long dx = nx - cx;
            long dy = ny - cy;
            long distance = dx * dx + dy * dy;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = new int[]{nx, ny};
            }
        }
        return best == null ? new int[]{cx, cy} : best;
    }

    /** Posisi aman terdekat untuk area target (mis. koridor swipe). */
    public static int[] nearestSafePanelPosition(int targetLeft, int targetTop,
                                                 int targetRight, int targetBottom,
                                                 int x, int y, int w, int h,
                                                 int screenW, int screenH,
                                                 int margin) {
        int maxX = Math.max(0, screenW - w);
        int maxY = Math.max(0, screenH - h);
        int cx = clamp(x, 0, maxX);
        int cy = clamp(y, 0, maxY);
        if (!intersects(targetLeft, targetTop, targetRight, targetBottom,
                cx, cy, w, h, margin)) return new int[]{cx, cy};
        int[][] candidates = {
                {targetLeft - w - margin - 1, cy}, {targetRight + margin + 1, cy},
                {cx, targetTop - h - margin - 1}, {cx, targetBottom + margin + 1},
                {0, cy}, {maxX, cy}, {cx, 0}, {cx, maxY},
                {0, 0}, {maxX, 0}, {0, maxY}, {maxX, maxY}
        };
        int[] best = null; long bestDistance = Long.MAX_VALUE;
        for (int[] candidate : candidates) {
            int nx = clamp(candidate[0], 0, maxX);
            int ny = clamp(candidate[1], 0, maxY);
            if (intersects(targetLeft, targetTop, targetRight, targetBottom,
                    nx, ny, w, h, margin)) continue;
            long dx = nx - cx; long dy = ny - cy;
            long distance = dx * dx + dy * dy;
            if (distance < bestDistance) { bestDistance = distance; best = new int[]{nx, ny}; }
        }
        return best == null ? new int[]{cx, cy} : best;
    }

    private static boolean intersects(int l, int t, int r, int b,
                                      int x, int y, int w, int h, int margin) {
        return l <= x + w + margin && r >= x - margin
                && t <= y + h + margin && b >= y - margin;
    }

    private static boolean covers(int px, int py, int x, int y,
                                  int w, int h, int margin) {
        return px >= x - margin && px <= x + w + margin
                && py >= y - margin && py <= y + h + margin;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
