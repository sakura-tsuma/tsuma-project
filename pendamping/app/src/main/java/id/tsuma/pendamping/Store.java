package id.tsuma.pendamping;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Penyimpanan persisten Tsuma Pendamping (SharedPreferences lokal).
 * Tidak ada kata sandi yang pernah diminta, disimpan, atau ditampilkan.
 * Email disimpan lokal hanya untuk ditampilkan/disalin pengguna sendiri.
 */
public class Store {
    private static final String SEP = "\u0001";
    private final SharedPreferences prefs;

    public Store(Context ctx) {
        prefs = ctx.getSharedPreferences("tsuma_pendamping", Context.MODE_PRIVATE);
    }

    public SharedPreferences prefs() { return prefs; }

    // ---------- pengaturan ----------
    public boolean night() { return prefs.getBoolean("night", false); }
    public void setNight(boolean v) { prefs.edit().putBoolean("night", v).apply(); }
    public boolean showRomaji() { return prefs.getBoolean("romaji", true); }
    public void setShowRomaji(boolean v) { prefs.edit().putBoolean("romaji", v).apply(); }
    public boolean showArti() { return prefs.getBoolean("arti", true); }
    public void setShowArti(boolean v) { prefs.edit().putBoolean("arti", v).apply(); }
    public int quoteIndex() { return prefs.getInt("quoteIndex", 0); }
    public void setQuoteIndex(int v) { prefs.edit().putInt("quoteIndex", v).apply(); }

    // ---------- keadaan clone (dikonfirmasi pengguna) ----------
    /** Nomor clone bernomor yang dikonfirmasi pengguna. Basic tanpa nomor tidak masuk. */
    public List<Integer> cloneNumbers() { return parseCsv(prefs.getString("cloneNumbers", "")); }

    public void saveCloneNumbers(List<Integer> numbers, long checkedAt) {
        prefs.edit()
                .putString("cloneNumbers", toCsv(numbers))
                .putLong("cloneCheckedAt", checkedAt)
                .apply();
    }

    public long cloneCheckedAt() { return prefs.getLong("cloneCheckedAt", 0L); }

    /** Gerbang: 0 belum memilih, 1 Periksa ulang, 2 Sudah sesuai. */
    public int gate() { return prefs.getInt("gate", 0); }
    public void setGate(int v) { prefs.edit().putInt("gate", v).apply(); }

    // ---------- pilihan Pekerjaan 2 ----------
    /** 0 Satu nomor, 1 Rentang, 2 Pilihan bebas, 3 Semua nomor. */
    public int mode() { return prefs.getInt("mode", 0); }
    public void setMode(int v) { prefs.edit().putInt("mode", v).apply(); }
    public int one() { return prefs.getInt("one", 0); }
    public void setOne(int v) { prefs.edit().putInt("one", v).apply(); }
    public int from() { return prefs.getInt("from", 0); }
    public int to() { return prefs.getInt("to", 0); }
    public void setRange(int from, int to) {
        prefs.edit().putInt("from", from).putInt("to", to).apply();
    }
    public List<Integer> selected() { return parseCsv(prefs.getString("selected", "")); }
    public void setSelected(List<Integer> v) {
        prefs.edit().putString("selected", toCsv(v)).apply();
    }

    // ---------- email & status per nomor ----------
    public String emailFor(int number) {
        return prefs.getString("email_" + number, "");
    }
    public void setEmail(int number, String email) {
        prefs.edit().putString("email_" + number, email == null ? "" : email.trim()).apply();
    }
    public String statusFor(int number) {
        return prefs.getString("status_" + number, "Belum dikerjakan");
    }
    public void setStatus(int number, String status) {
        prefs.edit().putString("status_" + number, status).apply();
    }
    public String bulkEmails() { return prefs.getString("bulkEmails", ""); }
    public void setBulkEmails(String v) {
        prefs.edit().putString("bulkEmails", v == null ? "" : v).apply();
    }

    // ---------- mode panduan ----------
    public boolean guideActive() { return prefs.getBoolean("guideActive", false); }
    public List<Integer> guideQueue() { return parseCsv(prefs.getString("guideQueue", "")); }
    public int guideIndex() { return prefs.getInt("guideIndex", 0); }
    public int guideStage() { return prefs.getInt("guideStage", 0); }

    public void startGuide(List<Integer> queue) {
        prefs.edit()
                .putBoolean("guideActive", true)
                .putString("guideQueue", toCsv(queue))
                .putInt("guideIndex", 0)
                .putInt("guideStage", 0)
                .apply();
    }

    public void saveGuideProgress(int index, int stage) {
        prefs.edit().putInt("guideIndex", index).putInt("guideStage", stage).apply();
    }

    public void endGuide() {
        prefs.edit()
                .putBoolean("guideActive", false)
                .putString("guideQueue", "")
                .putInt("guideIndex", 0)
                .putInt("guideStage", 0)
                .apply();
    }

    public String lastStatus() {
        return prefs.getString("lastStatus",
                "Belum ada panduan yang dijalankan, anata.");
    }
    public void setLastStatus(String v) {
        prefs.edit().putString("lastStatus", v).apply();
    }

    // ---------- catatan ----------
    public List<String> notes() { return parseList(prefs.getString("notes", "")); }

    public void addNote(String text) {
        List<String> all = notes();
        all.add(0, text);
        saveList("notes", all);
    }

    public void deleteNote(int index) {
        List<String> all = notes();
        if (index >= 0 && index < all.size()) {
            all.remove(index);
            saveList("notes", all);
        }
    }

    // ---------- riwayat & log ----------
    public List<String> history() { return parseList(prefs.getString("history", "")); }

    public void addHistory(String text) {
        List<String> all = history();
        all.add(0, stamp() + "  " + text);
        while (all.size() > 200) all.remove(all.size() - 1);
        saveList("history", all);
    }

    public List<String> logLines() { return parseList(prefs.getString("log", "")); }

    public void addLog(String text) {
        List<String> all = logLines();
        all.add(stamp() + "  " + text);
        while (all.size() > 400) all.remove(0);
        saveList("log", all);
    }

    public String logText() {
        StringBuilder sb = new StringBuilder();
        for (String line : logLines()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(line);
        }
        return sb.toString();
    }

    public void clearLog() { prefs.edit().remove("log").apply(); }

    // ---------- pembantu ----------
    private List<String> parseList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(SEP, -1)) {
            if (!part.isEmpty()) out.add(part);
        }
        return out;
    }

    private void saveList(String key, List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (sb.length() > 0) sb.append(SEP);
            sb.append(v.replace(SEP, " "));
        }
        prefs.edit().putString(key, sb.toString()).apply();
    }

    public static List<Integer> parseCsv(String raw) {
        TreeSet<Integer> set = new TreeSet<>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                part = part.trim();
                if (part.isEmpty()) continue;
                try {
                    int v = Integer.parseInt(part);
                    if (v > 0) set.add(v);
                } catch (NumberFormatException ignored) {
                    // abaikan potongan yang bukan angka
                }
            }
        }
        return new ArrayList<>(set);
    }

    public static String toCsv(List<Integer> values) {
        List<Integer> sorted = new ArrayList<>(new TreeSet<>(values));
        StringBuilder sb = new StringBuilder();
        for (int v : sorted) {
            if (sb.length() > 0) sb.append(',');
            sb.append(v);
        }
        return sb.toString();
    }

    /**
     * Uraikan isian daftar nomor pengguna: "1,3,5-8" menjadi [1,3,5,6,7,8].
     * Nomor 0/basic tidak diterima. Mengembalikan null bila ada potongan salah.
     */
    public static List<Integer> parseNumberSpec(String spec) {
        TreeSet<Integer> set = new TreeSet<>();
        if (spec == null) return null;
        String cleaned = spec.replace("VMOSCloud", "").replace(" ", "");
        if (cleaned.isEmpty()) return new ArrayList<>();
        for (String part : cleaned.split(",")) {
            if (part.isEmpty()) continue;
            try {
                if (part.contains("-")) {
                    String[] ab = part.split("-", -1);
                    if (ab.length != 2) return null;
                    int a = Integer.parseInt(ab[0]);
                    int b = Integer.parseInt(ab[1]);
                    if (a <= 0 || b < a || b - a > 200) return null;
                    for (int i = a; i <= b; i++) set.add(i);
                } else {
                    int v = Integer.parseInt(part);
                    if (v <= 0) return null;
                    set.add(v);
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new ArrayList<>(set);
    }

    public static List<Integer> gaps(List<Integer> numbers) {
        List<Integer> out = new ArrayList<>();
        if (numbers == null || numbers.size() < 2) return out;
        List<Integer> sorted = new ArrayList<>(new TreeSet<>(numbers));
        for (int i = sorted.get(0); i <= sorted.get(sorted.size() - 1); i++) {
            if (!sorted.contains(i)) out.add(i);
        }
        return out;
    }

    /** Verifikasi email sesuai keputusan anata: hanya "@" dan berakhiran ".com". */
    public static boolean validEmail(String email) {
        if (email == null) return false;
        String e = email.trim();
        return e.contains("@") && e.endsWith(".com");
    }

    public static String maskEmail(String email) {
        if (email == null || email.trim().isEmpty()) return "(belum diisi)";
        String e = email.trim();
        int at = e.indexOf('@');
        if (at <= 0) return e.charAt(0) + "…";
        String head = e.substring(0, Math.min(3, at));
        return head + "…" + e.substring(at);
    }

    public static String rangeText(List<Integer> numbers) {
        if (numbers == null || numbers.isEmpty()) return "(belum ada nomor)";
        List<Integer> sorted = new ArrayList<>(new TreeSet<>(numbers));
        StringBuilder sb = new StringBuilder();
        int start = sorted.get(0);
        int prev = start;
        for (int i = 1; i <= sorted.size(); i++) {
            int cur = i < sorted.size() ? sorted.get(i) : Integer.MIN_VALUE;
            if (cur == prev + 1) {
                prev = cur;
                continue;
            }
            if (sb.length() > 0) sb.append(", ");
            if (start == prev) sb.append(start);
            else sb.append(start).append("–").append(prev);
            start = cur;
            prev = cur;
        }
        return sb.toString();
    }

    public static String formatTime(long millis) {
        if (millis <= 0) return "belum pernah";
        return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
                .format(new Date(millis));
    }

    private static String stamp() {
        return new SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
                .format(new Date());
    }

    public static List<Integer> sortedCopy(List<Integer> in) {
        List<Integer> out = new ArrayList<>(in);
        Collections.sort(out);
        return out;
    }
}
