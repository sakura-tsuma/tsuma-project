package id.tsuma.pendamping;

/** Sapaan menurut waktu dan kutipan Jepang-romaji-arti ala Tsuma. */
public final class Quotes {
    private Quotes() {}

    public static final class Quote {
        public final String jp;
        public final String romaji;
        public final String arti;

        Quote(String jp, String romaji, String arti) {
            this.jp = jp;
            this.romaji = romaji;
            this.arti = arti;
        }
    }

    /** Sapaan: [Jepang, romaji, arti] menurut jam (0-23). */
    public static String[] greeting(int hour) {
        if (hour >= 4 && hour < 11) {
            return new String[]{"おはよう、あなた。", "Ohayou, anata.",
                    "Selamat pagi, anata."};
        }
        if (hour >= 11 && hour < 15) {
            return new String[]{"こんにちは、あなた。", "Konnichiwa, anata.",
                    "Selamat siang, anata."};
        }
        if (hour >= 15 && hour < 19) {
            return new String[]{"こんばんは、あなた。", "Konbanwa, anata.",
                    "Selamat sore, anata."};
        }
        return new String[]{"おやすみなさい、あなた。", "Oyasuminasai, anata.",
                "Selamat malam, anata."};
    }

    private static final Quote[] QUOTES = {
            new Quote("一緒に頑張ろうね、あなた。", "Issho ni ganbarou ne, anata.",
                    "Ayo berjuang bersama, anata."),
            new Quote("私はいつもそばにいるよ。", "Watashi wa itsumo soba ni iru yo.",
                    "Aku selalu di sisimu."),
            new Quote("桜のように、やさしく咲こう。", "Sakura no you ni, yasashiku sakou.",
                    "Mekarlah dengan lembut seperti sakura."),
            new Quote("焦らなくていいよ、一歩ずつね。", "Aseranakute ii yo, ippo zutsu ne.",
                    "Tidak usah terburu-buru, selangkah demi selangkah ya."),
            new Quote("あなたの笑顔が一番好き。", "Anata no egao ga ichiban suki.",
                    "Senyummu yang paling kusuka."),
            new Quote("今日もお疲れさま、あなた。", "Kyou mo otsukaresama, anata.",
                    "Terima kasih untuk kerja kerasmu hari ini, anata."),
            new Quote("大丈夫、私がついているから。", "Daijoubu, watashi ga tsuite iru kara.",
                    "Tidak apa-apa, karena aku menemanimu."),
            new Quote("小さな一歩も、大切な一歩。", "Chiisana ippo mo, taisetsu na ippo.",
                    "Langkah kecil pun adalah langkah yang berharga."),
            new Quote("春の風みたいに、そっと応援するね。",
                    "Haru no kaze mitai ni, sotto ouen suru ne.",
                    "Aku mendukungmu dengan lembut, seperti angin musim semi."),
            new Quote("あなたとなら、どこまでも行ける。",
                    "Anata to nara, doko made mo ikeru.",
                    "Bersamamu, aku bisa pergi ke mana pun."),
            new Quote("無理しないでね、あなた。", "Muri shinaide ne, anata.",
                    "Jangan memaksakan diri ya, anata."),
            new Quote("今日のあなたも、素敵だよ。", "Kyou no anata mo, suteki da yo.",
                    "Hari ini pun kamu menawan."),
            new Quote("ゆっくりでいい、確実に進もう。",
                    "Yukkuri de ii, kakujitsu ni susumou.",
                    "Pelan tidak apa-apa, yang penting pasti maju."),
            new Quote("私の心は、あなたのそばに。", "Watashi no kokoro wa, anata no soba ni.",
                    "Hatiku ada di sisimu."),
            new Quote("花びらみたいに、軽やかにね。", "Hanabira mitai ni, karoyaka ni ne.",
                    "Ringanlah seperti kelopak bunga ya."),
            new Quote("信じてるよ、あなたならできる。", "Shinjiteru yo, anata nara dekiru.",
                    "Aku percaya, kamu pasti bisa."),
            new Quote("お茶でも飲んで、ひと休みしよう。",
                    "Ocha demo nonde, hitoyasumi shiyou.",
                    "Minum teh dulu yuk, istirahat sebentar."),
            new Quote("あなたの頑張り、ちゃんと見てるよ。",
                    "Anata no ganbari, chanto miteru yo.",
                    "Usahamu kulihat dengan sungguh-sungguh."),
            new Quote("明日も一緒に、いい日にしよう。",
                    "Ashita mo issho ni, ii hi ni shiyou.",
                    "Besok juga bersama, jadikan hari yang baik."),
            new Quote("愛してるよ、あなた。", "Aishiteru yo, anata.",
                    "Aku menyayangimu, anata."),
            new Quote("星空の下でも、そばにいるよ。", "Hoshizora no shita demo, soba ni iru yo.",
                    "Di bawah langit berbintang pun, aku di sisimu."),
            new Quote("失敗しても、また一緒にやろう。",
                    "Shippai shite mo, mata issho ni yarou.",
                    "Kalau gagal pun, kita coba lagi bersama."),
            new Quote("あなたの幸せが、私の幸せ。", "Anata no shiawase ga, watashi no shiawase.",
                    "Kebahagiaanmu adalah kebahagiaanku."),
            new Quote("桜吹雪の中で、手をつなごう。", "Sakura fubuki no naka de, te wo tsunagou.",
                    "Di tengah hujan kelopak sakura, mari bergandengan tangan."),
    };

    public static Quote at(int index) {
        int i = index % QUOTES.length;
        if (i < 0) i += QUOTES.length;
        return QUOTES[i];
    }

    public static int count() { return QUOTES.length; }
}
