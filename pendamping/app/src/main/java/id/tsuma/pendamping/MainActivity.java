package id.tsuma.pendamping;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Tsuma Pendamping — pendamping Pekerjaan 2.
 *
 * Bukan mesin otomatis: tidak ada AccessibilityService, tidak mengisi
 * email/kata sandi, tidak mengetuk aplikasi lain, tidak menyimpan kata
 * sandi. Anata sendiri yang membuka clone, mengisi, dan klik masuk;
 * Tsuma membimbing tahap demi tahap, mencatat, dan mengingatkan.
 */
public class MainActivity extends Activity {
    // layar: 0 Pekerjaan, 1 Clone, 2 Catatan, 3 Riwayat,
    //        4 halaman Pekerjaan 2, 5 mode panduan, 6 pengaturan
    private Store store;
    private int screen = 0;
    private boolean showNumberEditor;
    private boolean showSettingsFromJob;

    // warna tema (diisi ulang tiap layar dibangun)
    private int bg, card, text, muted, accent, accentDark, chipOff, line;

    // referensi hidup untuk memperbarui kesiapan tanpa membangun ulang
    private TextView readinessView;
    private Button startButton;

    private static final String[] MODE_NAMES = {
            "Satu nomor", "Rentang nomor", "Pilihan bebas", "Semua nomor"};

    /** Tahap panduan per nomor, persis rancangan Pekerjaan 2. */
    private static final String[][] STAGES = {
            {"Buka Clone App",
                    "Buka Clone App sendiri ya, anata. Tunggu sampai grid clone-nya tampil. Clone basic tanpa nomor tidak kita sentuh."},
            {"Buka clone bernomor ini",
                    "Ketuk ikon clone bernomor yang sedang kita kerjakan. Tunggu sebentar sampai halamannya menetap."},
            {"Izin notifikasi: Nanti saja",
                    "Kalau dialog \"Izin Notifikasi\" muncul, ketuk \"Nanti saja\". Kalau tidak muncul, tunggu sebentar lalu lanjut saja, tidak apa-apa."},
            {"Kebijakan: Setuju",
                    "Kalau dialog \"Kebijakan Layanan dan Kebijakan Privasi\" muncul, ketuk \"Setuju\". Kalau tidak muncul, lanjut saja."},
            {"Isi email nomor ini",
                    "Di halaman login VMOS Cloud, isi kolom email dengan email nomor ini. Kamu bisa menyalinnya dari tombol di bawah, lalu tempel sendiri. Abaikan saran keyboard, dan periksa teksnya sama persis."},
            {"Kembali sekali, tutup keyboard",
                    "Tekan tombol Kembali sekali untuk menutup keyboard. Pastikan tetap di halaman login dan tombol \"MASUK / DAFTAR\" tidak tertutup lagi."},
            {"Ketuk MASUK / DAFTAR",
                    "Ketuk tombol biru \"MASUK / DAFTAR\". Tunggu halaman kata sandi tampil, judulnya \"Selamat datang kembali\"."},
            {"Isi kata sandi sendiri",
                    "Isi kata sandimu sendiri ya, anata. Aku tidak meminta, tidak menyimpan, dan tidak menampilkannya. Abaikan saran keyboard."},
            {"Kembali sekali, tutup keyboard",
                    "Tekan Kembali sekali untuk menutup keyboard. Pastikan titik kata sandi tetap utuh dan tombol \"MASUK\" terlihat penuh."},
            {"Ketuk MASUK — tahap terakhir",
                    "Ketuk \"MASUK\". Ini tahap terakhir untuk clone ini, sesudahnya tidak ada apa-apa lagi di dalam akun."},
            {"Verifikasi halaman login hilang",
                    "Tunggu beberapa detik. Berhasil bila halaman email/kata sandi sudah berubah dan hilang. Halaman sesudah masuk selalu berubah-ubah, jadi bukan patokan kita. Bila masih di halaman kata sandi dengan pesan error, berhenti dan periksa dulu, jangan klik berulang-ulang."},
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new Store(this);
        show(0);
    }

    @Override
    public void onBackPressed() {
        if (screen == 5 || screen == 6) {
            show(4);
        } else if (screen == 4) {
            show(0);
        } else if (screen != 0) {
            show(0);
        } else {
            super.onBackPressed();
        }
    }

    // ================= tema & pembantu tampilan =================

    private void applyTheme() {
        if (store.night()) {
            bg = Color.rgb(43, 30, 54);          // plum malam
            card = Color.rgb(62, 45, 78);
            text = Color.rgb(250, 240, 246);
            muted = Color.rgb(205, 185, 205);
            accent = Color.rgb(244, 154, 193);
            accentDark = Color.rgb(214, 51, 108);
            chipOff = Color.rgb(80, 60, 98);
            line = Color.rgb(96, 74, 116);
        } else {
            bg = Color.rgb(255, 247, 238);       // krem siang
            card = Color.WHITE;
            text = Color.rgb(74, 44, 58);
            muted = Color.rgb(140, 110, 125);
            accent = Color.rgb(244, 154, 193);
            accentDark = Color.rgb(214, 51, 108);
            chipOff = Color.rgb(250, 227, 236);
            line = Color.rgb(242, 205, 220);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp((int) radiusDp));
        return d;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    private TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private TextView title(String s) { return tv(s, 22, text, true); }
    private TextView heading(String s) { return tv(s, 17, text, true); }
    private TextView body(String s) { return tv(s, 15, text, false); }
    private TextView small(String s) { return tv(s, 13, muted, false); }

    private LinearLayout card() {
        LinearLayout c = column();
        c.setBackground(rounded(card, 18));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(6), 0, dp(6));
        c.setLayoutParams(lp);
        return c;
    }

    private Button button(String label, boolean primary, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(primary ? Color.WHITE : accentDark);
        b.setBackground(rounded(primary ? accentDark : chipOff, 14));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(5), 0, dp(5));
        b.setLayoutParams(lp);
        return b;
    }

    private Button chip(String label, boolean active, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(active ? Color.WHITE : text);
        b.setBackground(rounded(active ? accentDark : chipOff, 20));
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = weight(1);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        return b;
    }

    private EditText input(String hint, String value, boolean multiline) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setTextSize(15);
        e.setTextColor(text);
        e.setHintTextColor(muted);
        e.setBackground(rounded(chipOff, 12));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setMinLines(4);
            e.setGravity(Gravity.TOP | Gravity.START);
        } else {
            e.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            e.setSingleLine(true);
        }
        LinearLayout.LayoutParams lp = matchWrap();
        lp.setMargins(0, dp(4), 0, dp(4));
        e.setLayoutParams(lp);
        return e;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void copyText(String label, String value, String toastText) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, value));
            toast(toastText);
        }
    }

    /** Kerangka layar: sakura di latar, isi scroll, tab bawah. */
    private void show(int target) {
        screen = target;
        applyTheme();
        readinessView = null;
        startButton = null;

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bg);

        LinearLayout content = column();
        content.setPadding(dp(16), dp(14), dp(16), dp(14));

        switch (screen) {
            case 1: buildCloneTab(content); break;
            case 2: buildNotesTab(content); break;
            case 3: buildHistoryTab(content); break;
            case 4: buildJob2Page(content); break;
            case 5: buildGuidePage(content); break;
            case 6: buildSettingsPage(content); break;
            default: buildJobsTab(content); break;
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(content);

        LinearLayout shell = column();
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shell.addView(scroll, scrollLp);
        shell.addView(tabBar());

        SakuraView sakura = new SakuraView(this, store.night());
        root.addView(sakura, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
    }

    private LinearLayout tabBar() {
        String[] names = {"Pekerjaan", "Clone", "Catatan", "Riwayat"};
        LinearLayout bar = row();
        bar.setBackgroundColor(card);
        bar.setPadding(dp(6), dp(6), dp(6), dp(6));
        int activeTab = screen <= 3 ? screen : 0;
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Button b = chip(names[i], idx == activeTab, v -> show(idx));
            bar.addView(b);
        }
        return bar;
    }

    /** Sapaan waktu + kutipan berganti, romaji/arti mengikuti pengaturan. */
    private void addGreetingAndQuote(LinearLayout parent) {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        String[] g = Quotes.greeting(hour);
        parent.addView(tv(g[0], 20, text, true));
        if (store.showRomaji()) parent.addView(small(g[1]));
        if (store.showArti()) parent.addView(small(g[2]));

        Quotes.Quote q = Quotes.at(store.quoteIndex());
        LinearLayout c = card();
        c.addView(tv(q.jp, 16, accentDark, true));
        if (store.showRomaji()) c.addView(small(q.romaji));
        if (store.showArti()) c.addView(small(q.arti));
        c.addView(button("Kutipan lain 🌸", false, v -> {
            store.setQuoteIndex(store.quoteIndex() + 1);
            show(screen);
        }));
        parent.addView(c);
    }

    // ================= tab Pekerjaan =================

    private void buildJobsTab(LinearLayout parent) {
        parent.addView(title("Tsuma Pendamping 妻"));
        parent.addView(small("Aku menemanimu, anata. Kamu yang membuka clone, "
                + "mengisi, dan klik masuk — aku membimbing, mencatat, dan mengingatkan."));
        addGreetingAndQuote(parent);

        LinearLayout c = card();
        c.addView(heading("Pekerjaan 2 — Pendamping Masuk Clone"));
        c.addView(body("一緒に頑張ろうね、あなた。"));
        if (store.showRomaji()) c.addView(small("Issho ni ganbarou ne, anata."));
        if (store.showArti()) c.addView(small("Ayo berjuang bersama, anata."));
        c.addView(body("Status terakhir: " + store.lastStatus()));
        if (store.guideActive()) {
            List<Integer> q = store.guideQueue();
            int idx = Math.min(store.guideIndex(), Math.max(0, q.size() - 1));
            c.addView(body("Panduan sedang berjalan: nomor "
                    + (q.isEmpty() ? "-" : q.get(idx)) + " dari " + q.size()
                    + " nomor, tahap " + (store.guideStage() + 1)
                    + " dari " + STAGES.length + "."));
            c.addView(button("Lanjutkan panduan, sayang", true, v -> show(5)));
        }
        c.addView(button("Buka Pekerjaan 2", !store.guideActive(), v -> show(4)));
        parent.addView(c);

        LinearLayout s = card();
        s.addView(heading("Pengaturan"));
        s.addView(small("Tema siang krem sakura / malam plum, romaji, dan arti "
                + "berlaku di semua halaman."));
        s.addView(button("Buka pengaturan", false, v -> {
            showSettingsFromJob = false;
            show(6);
        }));
        parent.addView(s);
    }

    // ================= tab Clone =================

    private void buildCloneTab(LinearLayout parent) {
        parent.addView(title("Clone"));
        parent.addView(small("Catatan clone bersama, anata. Basic tanpa nomor "
                + "tidak masuk daftar ini."));
        List<Integer> numbers = store.cloneNumbers();
        LinearLayout c = card();
        if (numbers.isEmpty()) {
            c.addView(body("Belum ada nomor clone yang dikonfirmasi. "
                    + "Periksa Clone App sendiri, lalu catat nomornya di sini "
                    + "atau di halaman Pekerjaan 2."));
        } else {
            c.addView(body("Nomor terdeteksi: VMOSCloud "
                    + Store.rangeText(numbers)));
            int highest = numbers.get(numbers.size() - 1);
            c.addView(body("Tertinggi: VMOSCloud" + highest
                    + "  •  Berikutnya: VMOSCloud" + (highest + 1)));
            List<Integer> gaps = Store.gaps(numbers);
            c.addView(body(gaps.isEmpty()
                    ? "Tidak ada nomor bolong."
                    : "Nomor bolong yang tercatat: " + Store.rangeText(gaps)
                            + ". Kita lanjut saja dari tertinggi + 1, "
                            + "bolongnya cukup dicatat."));
        }
        c.addView(small("Terakhir diperiksa: "
                + Store.formatTime(store.cloneCheckedAt())));
        c.addView(button(showNumberEditor ? "Tutup ubah daftar nomor"
                : "Ubah daftar nomor", false, v -> {
            showNumberEditor = !showNumberEditor;
            show(screen);
        }));
        if (showNumberEditor) addNumberEditor(c);
        parent.addView(c);

        for (int n : numbers) {
            LinearLayout rowCard = card();
            rowCard.addView(heading("VMOSCloud" + n));
            rowCard.addView(body("Email: " + Store.maskEmail(store.emailFor(n))));
            rowCard.addView(body("Status: " + store.statusFor(n)));
            parent.addView(rowCard);
        }
    }

    /** Editor daftar nomor: pengguna memeriksa Clone App sendiri lalu mencatat. */
    private void addNumberEditor(LinearLayout parent) {
        parent.addView(small("Periksa grid Clone App sendiri ya, anata, lalu tulis "
                + "nomor clone bernomor yang ada. Contoh: 1,3,5-8. "
                + "Basic tanpa nomor jangan ditulis."));
        EditText field = input("Contoh: 1,3,5-8",
                Store.toCsv(store.cloneNumbers()), false);
        field.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        parent.addView(field);
        parent.addView(button("Simpan hasil periksa", true, v -> {
            List<Integer> parsed = Store.parseNumberSpec(
                    field.getText().toString());
            if (parsed == null) {
                toast("Tulisannya belum bisa kubaca, anata. Contoh: 1,3,5-8");
                return;
            }
            List<Integer> before = store.cloneNumbers();
            store.saveCloneNumbers(parsed, System.currentTimeMillis());
            store.setGate(1);
            showNumberEditor = false;
            store.addLog("Periksa ulang: nomor clone sekarang "
                    + Store.rangeText(parsed) + " (sebelumnya "
                    + Store.rangeText(before) + ").");
            List<Integer> gaps = Store.gaps(parsed);
            if (!gaps.isEmpty()) {
                store.addLog("Nomor bolong tercatat: "
                        + Store.rangeText(gaps) + ".");
            }
            toast("Tercatat, anata. Nomor clone: " + Store.rangeText(parsed));
            show(screen);
        }));
    }

    // ================= tab Catatan =================

    private void buildNotesTab(LinearLayout parent) {
        parent.addView(title("Catatan"));
        parent.addView(small("Titipanmu, anata. Pekerjaan tidak menyentuh catatan ini."));
        LinearLayout c = card();
        EditText field = input("Tulis catatan baru…", "", true);
        c.addView(field);
        c.addView(button("Simpan catatan", true, v -> {
            String textNote = field.getText().toString().trim();
            if (textNote.isEmpty()) {
                toast("Catatannya masih kosong, anata.");
                return;
            }
            store.addNote(textNote);
            toast("Catatan tersimpan 🌸");
            show(2);
        }));
        parent.addView(c);

        List<String> notes = store.notes();
        if (notes.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(body("Belum ada catatan. Tulis apa pun untukku di atas ya."));
            parent.addView(empty);
        }
        for (int i = 0; i < notes.size(); i++) {
            final int idx = i;
            LinearLayout n = card();
            n.addView(body(notes.get(i)));
            n.addView(button("Hapus catatan ini", false, v -> {
                store.deleteNote(idx);
                toast("Catatan dihapus.");
                show(2);
            }));
            parent.addView(n);
        }
    }

    // ================= tab Riwayat =================

    private void buildHistoryTab(LinearLayout parent) {
        parent.addView(title("Riwayat"));
        parent.addView(small("Catatan Pekerjaan 2 dan log pendampingan, anata."));

        LinearLayout h = card();
        h.addView(heading("Riwayat Pekerjaan 2"));
        List<String> history = store.history();
        if (history.isEmpty()) {
            h.addView(body("Belum ada riwayat. Selesaikan satu panduan, "
                    + "nanti tercatat di sini."));
        } else {
            for (String entry : history) h.addView(body("• " + entry));
        }
        parent.addView(h);

        LinearLayout l = card();
        l.addView(heading("Log"));
        ScrollView logScroll = new ScrollView(this);
        logScroll.setBackground(rounded(chipOff, 12));
        logScroll.setPadding(dp(10), dp(8), dp(10), dp(8));
        TextView logView = tv(store.logText().isEmpty()
                ? "(log masih kosong)" : store.logText(), 13, text, false);
        logScroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        lp.setMargins(0, dp(4), 0, dp(4));
        logScroll.setLayoutParams(lp);
        l.addView(logScroll);
        l.addView(button("Salin log", true, v -> {
            if (store.logText().isEmpty()) {
                toast("Lognya masih kosong, anata.");
                return;
            }
            copyText("Log Tsuma Pendamping", store.logText(),
                    "Log tersalin, anata 🌸");
        }));
        l.addView(button("Hapus log", false, v ->
                new AlertDialog.Builder(this)
                        .setTitle("Hapus log?")
                        .setMessage("Log pendampingan akan dikosongkan, anata.")
                        .setPositiveButton("Hapus", (d, w) -> {
                            store.clearLog();
                            toast("Log dihapus.");
                            show(3);
                        })
                        .setNegativeButton("Batal", null)
                        .show()));
        parent.addView(l);
    }

    // ================= pengaturan =================

    private void buildSettingsPage(LinearLayout parent) {
        parent.addView(button("← Kembali", false, v -> show(showSettingsFromJob ? 4 : 0)));
        parent.addView(title("Pengaturan"));
        addGreetingAndQuote(parent);

        LinearLayout theme = card();
        theme.addView(heading("Tema"));
        LinearLayout themeRow = row();
        themeRow.addView(chip("Siang krem sakura", !store.night(), v -> {
            store.setNight(false);
            show(6);
        }));
        themeRow.addView(chip("Malam plum", store.night(), v -> {
            store.setNight(true);
            show(6);
        }));
        theme.addView(themeRow);
        parent.addView(theme);

        LinearLayout lang = card();
        lang.addView(heading("Kata-kata Jepang"));
        LinearLayout romajiRow = row();
        romajiRow.addView(chip("Romaji tampil", store.showRomaji(), v -> {
            store.setShowRomaji(true);
            show(6);
        }));
        romajiRow.addView(chip("Romaji sembunyi", !store.showRomaji(), v -> {
            store.setShowRomaji(false);
            show(6);
        }));
        lang.addView(romajiRow);
        LinearLayout artiRow = row();
        artiRow.addView(chip("Arti tampil", store.showArti(), v -> {
            store.setShowArti(true);
            show(6);
        }));
        artiRow.addView(chip("Arti sembunyi", !store.showArti(), v -> {
            store.setShowArti(false);
            show(6);
        }));
        lang.addView(artiRow);
        parent.addView(lang);

        LinearLayout about = card();
        about.addView(heading("Tentang"));
        about.addView(body("Tsuma Pendamping versi 1.0"));
        about.addView(small("Aku pendampingmu, anata: aku membimbing tahap demi "
                + "tahap, mencatat nomor dan statusnya, dan mengingatkanmu. "
                + "Membuka clone, mengisi email dan kata sandi, serta klik "
                + "masuk tetap kamu yang pegang. Kata sandimu tidak pernah "
                + "kuminta, kusimpan, atau kutampilkan."));
        parent.addView(about);
    }

    // ================= halaman Pekerjaan 2 =================

    /** Nomor terpilih menurut pilihan aktif, hanya yang ada di daftar clone. */
    private List<Integer> selectedNumbers() {
        List<Integer> numbers = store.cloneNumbers();
        List<Integer> out = new ArrayList<>();
        switch (store.mode()) {
            case 0:
                if (numbers.contains(store.one())) out.add(store.one());
                break;
            case 1:
                for (int n : numbers) {
                    if (n >= store.from() && n <= store.to()) out.add(n);
                }
                break;
            case 2:
                for (int n : store.selected()) {
                    if (numbers.contains(n)) out.add(n);
                }
                break;
            default:
                out.addAll(numbers);
                break;
        }
        return Store.sortedCopy(out);
    }

    private List<Integer> notReadyNumbers(List<Integer> selected) {
        List<Integer> out = new ArrayList<>();
        for (int n : selected) {
            if (!Store.validEmail(store.emailFor(n))) out.add(n);
        }
        return out;
    }

    private void refreshReadiness() {
        if (readinessView == null || startButton == null) return;
        List<Integer> selected = selectedNumbers();
        List<Integer> notReady = notReadyNumbers(selected);
        boolean ready = !selected.isEmpty() && notReady.isEmpty()
                && store.gate() != 0 && !store.guideActive();
        startButton.setEnabled(ready);
        startButton.setAlpha(ready ? 1f : 0.45f);
        if (store.guideActive()) {
            readinessView.setText("Panduan sedang berjalan, anata. "
                    + "Selesaikan atau hentikan dulu ya.");
        } else if (selected.isEmpty()) {
            readinessView.setText("Belum ada nomor terpilih, anata. "
                    + "Pilih nomor mana saja yang kubimbing.");
        } else if (!notReady.isEmpty()) {
            readinessView.setText("Nomor terpilih: VMOSCloud "
                    + Store.rangeText(selected) + " (" + selected.size()
                    + " nomor). Email nomor " + Store.rangeText(notReady)
                    + " belum siap — email harus mengandung \"@\" dan "
                    + "berakhiran \".com\". Lengkapi dulu ya, atau batalkan "
                    + "pilihan nomor itu.");
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append("Siap, anata 🌸 Nomor terpilih: VMOSCloud ")
                    .append(Store.rangeText(selected))
                    .append(" (").append(selected.size()).append(" nomor).");
            for (int n : selected) {
                sb.append("\nVMOSCloud").append(n).append(" → ")
                        .append(Store.maskEmail(store.emailFor(n)));
            }
            readinessView.setText(sb.toString());
        }
    }

    private void buildJob2Page(LinearLayout parent) {
        parent.addView(button("← Kembali", false, v -> show(0)));
        parent.addView(title("Pekerjaan 2"));
        parent.addView(body("Aku menemanimu, anata. Nomor mana saja yang kubuka? "
                + "Pilih yang kamu mau, sisanya biar aku yang membimbing "
                + "dan mencatat."));
        parent.addView(body("一緒に頑張ろうね、あなた。"));
        if (store.showRomaji()) parent.addView(small("Issho ni ganbarou ne, anata."));
        if (store.showArti()) parent.addView(small("Ayo berjuang bersama, anata."));
        parent.addView(small("Kamu yang membuka clone, mengisi email dan kata "
                + "sandi, serta klik masuk. Kata sandimu tidak pernah kuminta "
                + "atau kusimpan. Kalau ada yang tidak kukenali, kita berhenti "
                + "dan memeriksa bersama."));

        if (store.guideActive()) {
            LinearLayout active = card();
            List<Integer> q = store.guideQueue();
            int idx = Math.min(store.guideIndex(), Math.max(0, q.size() - 1));
            active.addView(heading("Panduan sedang berjalan"));
            active.addView(body("Nomor " + (q.isEmpty() ? "-" : q.get(idx))
                    + " dari " + q.size() + " nomor, tahap "
                    + (store.guideStage() + 1) + " dari " + STAGES.length + "."));
            active.addView(button("Lanjutkan panduan, sayang", true, v -> show(5)));
            parent.addView(active);
        }

        // ---- gerbang Periksa ulang / Sudah sesuai ----
        LinearLayout gate = card();
        gate.addView(heading("Keadaan clone dulu ya, anata"));
        List<Integer> numbers = store.cloneNumbers();
        gate.addView(body(numbers.isEmpty()
                ? "Belum ada nomor clone yang tercatat."
                : "Catatan terakhir: VMOSCloud " + Store.rangeText(numbers)
                        + ", tertinggi " + numbers.get(numbers.size() - 1) + "."));
        List<Integer> gaps = Store.gaps(numbers);
        if (!gaps.isEmpty()) {
            gate.addView(body("Nomor bolong tercatat: "
                    + Store.rangeText(gaps)
                    + ". Lanjut saja dari tertinggi + 1."));
        }
        gate.addView(small("Terakhir diperiksa: "
                + Store.formatTime(store.cloneCheckedAt())
                + ". Basic tanpa nomor tidak masuk pilihan."));
        gate.addView(body("Kamu mengotak-atik clone sejak terakhir, atau tidak?"));
        LinearLayout gateRow = row();
        gateRow.addView(chip("Periksa ulang", store.gate() == 1, v -> {
            showNumberEditor = true;
            if (store.gate() == 0) store.setGate(1);
            show(4);
        }));
        gateRow.addView(chip("Sudah sesuai", store.gate() == 2, v -> {
            if (store.cloneNumbers().isEmpty()) {
                toast("Belum ada catatan nomor, anata. Periksa ulang dulu ya.");
                showNumberEditor = true;
                show(4);
                return;
            }
            store.setGate(2);
            showNumberEditor = false;
            store.addLog("Anata memilih Sudah sesuai; catatan clone dipercaya.");
            show(4);
        }));
        gate.addView(gateRow);
        if (showNumberEditor) {
            gate.addView(small("Buka Clone App sendiri, lihat nomor clone "
                    + "bernomor yang ada, lalu catat di sini."));
            addNumberEditor(gate);
        }
        parent.addView(gate);

        if (store.gate() == 0) {
            LinearLayout locked = card();
            locked.addView(body("Pilihan nomor terkunci dulu, anata. "
                    + "Pilih \"Periksa ulang\" atau \"Sudah sesuai\" di atas, "
                    + "baru kita memilih nomor."));
            parent.addView(locked);
            return;
        }
        if (numbers.isEmpty()) {
            LinearLayout empty = card();
            empty.addView(body("Belum ada nomor clone bernomor yang tercatat. "
                    + "Periksa Clone App dan catat nomornya dulu ya."));
            parent.addView(empty);
            return;
        }

        // ---- empat pilihan, fokus pada yang aktif ----
        LinearLayout modes = card();
        modes.addView(heading("Nomor mana saja yang kubimbing?"));
        LinearLayout modeRow1 = row();
        modeRow1.addView(chip(MODE_NAMES[0], store.mode() == 0, v -> {
            store.setMode(0);
            show(4);
        }));
        modeRow1.addView(chip(MODE_NAMES[1], store.mode() == 1, v -> {
            store.setMode(1);
            show(4);
        }));
        modes.addView(modeRow1);
        LinearLayout modeRow2 = row();
        modeRow2.addView(chip(MODE_NAMES[2], store.mode() == 2, v -> {
            store.setMode(2);
            show(4);
        }));
        modeRow2.addView(chip(MODE_NAMES[3], store.mode() == 3, v -> {
            store.setMode(3);
            show(4);
        }));
        modes.addView(modeRow2);
        parent.addView(modes);

        LinearLayout section = card();
        section.addView(heading(MODE_NAMES[store.mode()]));
        switch (store.mode()) {
            case 0: buildOneSection(section, numbers); break;
            case 1: buildRangeSection(section, numbers); break;
            case 2: buildFreeSection(section, numbers); break;
            default: buildAllSection(section, numbers); break;
        }
        parent.addView(section);

        // ---- ringkasan & mulai ----
        LinearLayout summary = card();
        summary.addView(heading("Ringkasan kesiapan"));
        readinessView = body("");
        summary.addView(readinessView);
        startButton = button("Mulai panduan, sayang", true, v -> startGuide());
        summary.addView(startButton);
        summary.addView(small("Tombol mulai terkunci sampai email semua nomor "
                + "terpilih siap. Email disimpan lokal di perangkat ini saja."));
        parent.addView(summary);
        refreshReadiness();
    }

    private void addEmailField(LinearLayout parent, int number) {
        parent.addView(small("Email VMOSCloud" + number));
        EditText field = input("email untuk nomor " + number,
                store.emailFor(number), false);
        field.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                store.setEmail(number, s.toString());
                refreshReadiness();
            }
        });
        parent.addView(field);
    }

    private void buildOneSection(LinearLayout section, List<Integer> numbers) {
        section.addView(small("Pilih satu nomor clone, anata."));
        LinearLayout chips = null;
        for (int i = 0; i < numbers.size(); i++) {
            if (i % 4 == 0) {
                chips = row();
                section.addView(chips);
            }
            final int n = numbers.get(i);
            chips.addView(chip(String.valueOf(n), store.one() == n, v -> {
                store.setOne(n);
                show(4);
            }));
        }
        if (numbers.contains(store.one())) {
            addEmailField(section, store.one());
        } else {
            section.addView(body("Belum ada nomor yang dipilih."));
        }
    }

    private void buildRangeSection(LinearLayout section, List<Integer> numbers) {
        section.addView(small("Dari nomor berapa sampai berapa, anata? "
                + "Nomor bolong di dalam rentang dilewati dan kucatat."));
        LinearLayout r = row();
        EditText fromField = input("Dari", store.from() > 0
                ? String.valueOf(store.from()) : "", false);
        fromField.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText toField = input("Sampai", store.to() > 0
                ? String.valueOf(store.to()) : "", false);
        toField.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams half = weight(1);
        half.setMargins(dp(3), dp(4), dp(3), dp(4));
        fromField.setLayoutParams(half);
        LinearLayout.LayoutParams half2 = weight(1);
        half2.setMargins(dp(3), dp(4), dp(3), dp(4));
        toField.setLayoutParams(half2);
        r.addView(fromField);
        r.addView(toField);
        section.addView(r);
        section.addView(button("Terapkan rentang", true, v -> {
            try {
                int from = Integer.parseInt(fromField.getText().toString().trim());
                int to = Integer.parseInt(toField.getText().toString().trim());
                if (from <= 0 || to < from) {
                    toast("Rentangnya belum masuk akal, anata.");
                    return;
                }
                store.setRange(from, to);
                show(4);
            } catch (NumberFormatException e) {
                toast("Isi angka dulu ya, anata.");
            }
        }));
        List<Integer> inRange = selectedNumbers();
        if (store.from() > 0 && store.to() >= store.from()) {
            List<Integer> missing = new ArrayList<>();
            for (int i = store.from(); i <= store.to(); i++) {
                if (!numbers.contains(i)) missing.add(i);
            }
            if (!missing.isEmpty()) {
                section.addView(body("Nomor " + Store.rangeText(missing)
                        + " tidak ada di daftar clone, jadi dilewati."));
            }
        }
        if (inRange.isEmpty()) {
            section.addView(body("Belum ada nomor di rentang ini."));
        }
        for (int n : inRange) addEmailField(section, n);
    }

    private void buildFreeSection(LinearLayout section, List<Integer> numbers) {
        section.addView(small("Centang nomor mana saja yang kamu mau, anata. "
                + "Email yang sudah diisi tetap tersimpan walau centang dilepas."));
        List<Integer> selected = new ArrayList<>(store.selected());
        for (int n : numbers) {
            CheckBox cb = new CheckBox(this);
            cb.setText("VMOSCloud" + n + "  (" + store.statusFor(n) + ")");
            cb.setTextSize(15);
            cb.setTextColor(text);
            cb.setChecked(selected.contains(n));
            cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
                List<Integer> cur = new ArrayList<>(store.selected());
                if (isChecked) {
                    if (!cur.contains(n)) cur.add(n);
                } else {
                    cur.remove(Integer.valueOf(n));
                }
                store.setSelected(cur);
                show(4);
            });
            section.addView(cb);
        }
        List<Integer> chosen = selectedNumbers();
        if (chosen.isEmpty()) {
            section.addView(body("Belum ada nomor yang dicentang."));
        }
        for (int n : chosen) addEmailField(section, n);
    }

    private void buildAllSection(LinearLayout section, List<Integer> numbers) {
        section.addView(small("Semua nomor terdeteksi: VMOSCloud "
                + Store.rangeText(numbers) + " (" + numbers.size()
                + " nomor). Satu kolom saja, anata: satu email per baris, "
                + "dibagikan urut dari nomor terkecil. Nomor bolong dilewati "
                + "supaya urutan tidak bergeser."));
        EditText bulk = input("satu email per baris…", store.bulkEmails(), true);
        bulk.setMinLines(Math.max(4, numbers.size()));
        section.addView(bulk);

        TextView preview = body("");
        section.addView(preview);
        Runnable updatePreview = () -> {
            List<String> lines = bulkLines(bulk.getText().toString());
            StringBuilder sb = new StringBuilder();
            int pairs = Math.min(lines.size(), numbers.size());
            for (int i = 0; i < pairs; i++) {
                sb.append("VMOSCloud").append(numbers.get(i)).append(" → ")
                        .append(Store.maskEmail(lines.get(i))).append('\n');
            }
            if (lines.size() < numbers.size()) {
                sb.append("Kurang ").append(numbers.size() - lines.size())
                        .append(" baris email, anata.");
            } else if (lines.size() > numbers.size()) {
                sb.append("Kelebihan ").append(lines.size() - numbers.size())
                        .append(" baris email, anata.");
            } else {
                sb.append("Jumlah baris pas: ").append(lines.size()).append(" email.");
            }
            preview.setText(sb.toString());
        };
        bulk.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                store.setBulkEmails(s.toString());
                applyBulk(numbers, s.toString());
                updatePreview.run();
                refreshReadiness();
            }
        });
        updatePreview.run();
        section.addView(small("Pasangan nomor-email di atas untuk kamu periksa "
                + "sebelum mulai ya."));
    }

    private List<String> bulkLines(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String line : raw.split("\n", -1)) {
            String t = line.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private void applyBulk(List<Integer> numbers, String raw) {
        List<String> lines = bulkLines(raw);
        int pairs = Math.min(lines.size(), numbers.size());
        for (int i = 0; i < pairs; i++) {
            store.setEmail(numbers.get(i), lines.get(i));
        }
    }

    private void startGuide() {
        List<Integer> selected = selectedNumbers();
        if (selected.isEmpty() || !notReadyNumbers(selected).isEmpty()) {
            toast("Belum siap, anata. Periksa ringkasannya ya.");
            refreshReadiness();
            return;
        }
        store.startGuide(selected);
        for (int n : selected) store.setStatus(n, "Menunggu giliran");
        store.setStatus(selected.get(0), "Sedang dipandu");
        store.setLastStatus("Panduan berjalan: VMOSCloud "
                + Store.rangeText(selected) + ".");
        store.addHistory("Panduan Pekerjaan 2 dimulai: VMOSCloud "
                + Store.rangeText(selected) + " (" + selected.size() + " nomor).");
        store.addLog("Panduan dimulai untuk nomor " + Store.rangeText(selected) + ".");
        show(5);
    }

    // ================= mode panduan =================

    private void buildGuidePage(LinearLayout parent) {
        parent.addView(button("← Halaman Pekerjaan 2", false, v -> show(4)));
        parent.addView(title("Panduan Pekerjaan 2"));

        if (!store.guideActive() || store.guideQueue().isEmpty()) {
            LinearLayout c = card();
            c.addView(body("Tidak ada panduan yang berjalan, anata. "
                    + "Pilih nomor dulu di halaman Pekerjaan 2 ya."));
            c.addView(button("Ke halaman Pekerjaan 2", true, v -> show(4)));
            parent.addView(c);
            return;
        }

        List<Integer> queue = store.guideQueue();
        int index = Math.min(store.guideIndex(), queue.size() - 1);
        int number = queue.get(index);
        int stage = Math.min(store.guideStage(), STAGES.length - 1);

        LinearLayout head = card();
        head.addView(heading("VMOSCloud" + number));
        head.addView(body("Nomor " + (index + 1) + " dari " + queue.size()
                + "  •  Tahap " + (stage + 1) + " dari " + STAGES.length));
        head.addView(body("Kemajuan nomor ini: " + stage + "/" + STAGES.length
                + " tahap selesai."));
        head.addView(body("Email nomor ini: " + store.emailFor(number)));
        head.addView(button("Salin email nomor ini", false, v ->
                copyText("Email VMOSCloud" + number, store.emailFor(number),
                        "Email VMOSCloud" + number + " tersalin, anata 🌸")));
        head.addView(small("Kata sandi tidak kuminta dan tidak kusimpan. "
                + "Isi sendiri ya, sayang."));
        parent.addView(head);

        for (int i = 0; i < STAGES.length; i++) {
            LinearLayout c = card();
            if (i < stage) {
                c.addView(tv("✓ " + STAGES[i][0], 15, muted, true));
            } else if (i == stage) {
                c.addView(tv("▶ " + (i + 1) + ". " + STAGES[i][0],
                        17, accentDark, true));
                String detail = STAGES[i][1];
                if (i == 1) {
                    detail = "Ketuk ikon VMOSCloud" + number
                            + ". Tunggu sebentar sampai halamannya menetap.";
                }
                c.addView(body(detail));
                if (i == 4) {
                    c.addView(body("Emailnya: " + store.emailFor(number)));
                    c.addView(button("Salin email ini", false, v ->
                            copyText("Email VMOSCloud" + number,
                                    store.emailFor(number),
                                    "Email tersalin, tempel sendiri ya anata 🌸")));
                }
                final boolean lastStage = i == STAGES.length - 1;
                c.addView(button(lastStage
                                ? "Halaman login sudah hilang — nomor ini selesai ✓"
                                : "Sudah kulakukan, lanjut",
                        true, v -> advanceGuide(queue, index, stage)));
            } else {
                c.addView(tv((i + 1) + ". " + STAGES[i][0], 15, muted, false));
            }
            parent.addView(c);
        }

        LinearLayout actions = card();
        actions.addView(button("Lewati nomor ini", false, v ->
                new AlertDialog.Builder(this)
                        .setTitle("Lewati VMOSCloud" + number + "?")
                        .setMessage("Nomor ini ditandai dilewati, lalu kita "
                                + "lanjut ke nomor berikutnya.")
                        .setPositiveButton("Lewati", (d, w) -> {
                            store.setStatus(number, "Dilewati");
                            store.addHistory("VMOSCloud" + number
                                    + " dilewati atas pilihan anata.");
                            store.addLog("VMOSCloud" + number + " dilewati.");
                            moveToNextNumber(queue, index,
                                    "VMOSCloud" + number + " dilewati.");
                        })
                        .setNegativeButton("Batal", null)
                        .show()));
        actions.addView(button("Berhenti panduan", false, v ->
                new AlertDialog.Builder(this)
                        .setTitle("Berhenti panduan?")
                        .setMessage("Panduan dihentikan. Kemajuan nomor yang "
                                + "sudah selesai tetap tercatat, anata.")
                        .setPositiveButton("Berhenti", (d, w) -> {
                            store.setStatus(number, "Panduan dihentikan");
                            store.setLastStatus("Panduan dihentikan di "
                                    + "VMOSCloud" + number + ", tahap "
                                    + (stage + 1) + ".");
                            store.addHistory("Panduan dihentikan di VMOSCloud"
                                    + number + " tahap " + (stage + 1) + ".");
                            store.addLog("Panduan dihentikan oleh anata di "
                                    + "VMOSCloud" + number + ".");
                            store.endGuide();
                            show(4);
                        })
                        .setNegativeButton("Lanjut saja", null)
                        .show()));
        parent.addView(actions);
    }

    private void advanceGuide(List<Integer> queue, int index, int stage) {
        int number = queue.get(index);
        store.addLog("VMOSCloud" + number + " tahap " + (stage + 1)
                + " (" + STAGES[stage][0] + ") ditandai selesai oleh anata.");
        if (stage < STAGES.length - 1) {
            store.saveGuideProgress(index, stage + 1);
            show(5);
            return;
        }
        // tahap terakhir selesai: nomor ini berhasil
        store.setStatus(number, "Selesai");
        store.addHistory("VMOSCloud" + number + " selesai masuk ("
                + Store.maskEmail(store.emailFor(number)) + ").");
        store.addLog("VMOSCloud" + number
                + " selesai: halaman login hilang terverifikasi anata.");
        moveToNextNumber(queue, index,
                "VMOSCloud" + number + " selesai, anata 🌸");
    }

    private void moveToNextNumber(List<Integer> queue, int index, String message) {
        if (index + 1 < queue.size()) {
            int next = queue.get(index + 1);
            store.saveGuideProgress(index + 1, 0);
            store.setStatus(next, "Sedang dipandu");
            store.setLastStatus(message + " Lanjut VMOSCloud" + next + ".");
            toast(message + " Lanjut VMOSCloud" + next + " ya.");
            show(5);
        } else {
            store.endGuide();
            store.setLastStatus(message + " Semua nomor selesai. "
                    + "お疲れさま、あなた。");
            store.addHistory("Semua nomor panduan selesai: VMOSCloud "
                    + Store.rangeText(queue) + ".");
            store.addLog("Panduan selesai semua nomor: "
                    + Store.rangeText(queue) + ".");
            show(4);
            new AlertDialog.Builder(this)
                    .setTitle("Selesai semua 🌸")
                    .setMessage(message + "\n\nSemua nomor selesai, anata. "
                            + "お疲れさま、あなた。\nTerima kasih untuk kerja "
                            + "kerasmu. Hasilnya sudah tercatat di Riwayat.")
                    .setPositiveButton("Lihat riwayat", (d, w) -> show(3))
                    .setNegativeButton("Ke Pekerjaan 2", (d, w) -> show(4))
                    .show();
        }
    }
}
