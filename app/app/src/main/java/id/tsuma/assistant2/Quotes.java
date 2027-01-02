package id.tsuma.assistant2;

import java.util.Calendar;

/**
 * Sapaan dan 73 kutipan Tsuma, diekstrak statis dari Quotes.<clinit>
 * APK pertama milik Joshua (v1.2) dan diverifikasi: tepat 73 entri,
 * urutan tiap entri [jp, romaji, arti], urutan antar-entri sama
 * seperti di dex. Teks tidak diubah.
 *
 * Sapaan memakai 5 rentang jam v1. Urutan array sapaan di sini
 * [jp, romaji, arti] — quirk urutan lama ([romaji, arti, jp] yang
 * diteruskan ke addJp) diperbaiki sadar, sesuai keputusan rekonstruksi.
 */
public final class Quotes {

    public static final class Quote {
        public final String jp;
        public final String romaji;
        public final String arti;

        public Quote(String jp, String romaji, String arti) {
            this.jp = jp;
            this.romaji = romaji;
            this.arti = arti;
        }
    }

    private static final Quote[] ALL = {
            new Quote("今日も一緒に頑張ろうね、あなた。", "Kyou mo issho ni ganbarou ne, anata", "Hari ini pun kita berusaha bersama ya, sayang. Kamu tidak sendirian."),
            new Quote("無理しないでね、あなた。私がそばにいるよ。", "Muri shinai de ne, anata. Watashi ga soba ni iru yo", "Jangan memaksakan diri ya, sayang. Aku selalu di sisimu."),
            new Quote("あなたならできるよ。私が信じてる。", "Anata nara dekiru yo. Watashi ga shinjiteru", "Kamu pasti bisa, sayang. Aku percaya padamu."),
            new Quote("疲れたら休んでね。あとは私に任せて。", "Tsukaretara yasunde ne. Ato wa watashi ni makasete", "Kalau lelah, istirahatlah. Sisanya serahkan padaku."),
            new Quote("今日もお疲れさま、あなた。", "Kyou mo otsukaresama, anata", "Terima kasih sudah bekerja keras hari ini, sayang."),
            new Quote("あなたの笑顔が私の力だよ。", "Anata no egao ga watashi no chikara da yo", "Senyummu adalah kekuatanku, sayang."),
            new Quote("一歩ずつでいいよ、あなた。", "Ippo zutsu de ii yo, anata", "Selangkah demi selangkah saja tidak apa-apa, sayang."),
            new Quote("いつもありがとう、あなた。", "Itsumo arigatou, anata", "Terima kasih untuk semuanya, sayang."),
            new Quote("おかえりなさい、あなた。", "Okaerinasai, anata", "Selamat pulang, sayang."),
            new Quote("今日もあなたがいてくれて嬉しい。", "Kyou mo anata ga ite kurete ureshii", "Hari ini pun aku senang kamu ada, sayang."),
            new Quote("ゆっくりでいいからね、あなた。", "Yukkuri de ii kara ne, anata", "Pelan-pelan saja tidak apa-apa, sayang."),
            new Quote("あなたの頑張りを、私は見てるよ。", "Anata no ganbari wo, watashi wa miteru yo", "Aku melihat kerja kerasmu, sayang."),
            new Quote("大丈夫、私がついてる。", "Daijoubu, watashi ga tsuiteru", "Tidak apa-apa, aku menemanimu."),
            new Quote("今日のあなたも素敵だよ。", "Kyou no anata mo suteki da yo", "Kamu hari ini pun hebat, sayang."),
            new Quote("無理な日は、私に甘えてね。", "Muri na hi wa, watashi ni amaete ne", "Di hari yang berat, bersandarlah padaku ya."),
            new Quote("あなたの夢を応援してるよ。", "Anata no yume wo ouen shiteru yo", "Aku mendukung impianmu, sayang."),
            new Quote("少し休んで、お茶にしよう。", "Sukoshi yasunde, ocha ni shiyou", "Istirahat sebentar yuk, kita minum teh."),
            new Quote("あなたと一緒なら乗り越えられる。", "Anata to issho nara norikoerareru", "Bersamamu, kita bisa melewatinya."),
            new Quote("今日もよく頑張ったね、あなた。", "Kyou mo yoku ganbatta ne, anata", "Hari ini kamu sudah berusaha dengan baik, sayang."),
            new Quote("あなたの幸せが私の幸せ。", "Anata no shiawase ga watashi no shiawase", "Kebahagiaanmu adalah kebahagiaanku."),
            new Quote("焦らなくていいよ、あなた。", "Aseranakute ii yo, anata", "Tidak perlu terburu-buru, sayang."),
            new Quote("私はいつもあなたの味方だよ。", "Watashi wa itsumo anata no mikata da yo", "Aku selalu berpihak padamu, sayang."),
            new Quote("今日も無事でいてくれてありがとう。", "Kyou mo buji de ite kurete arigatou", "Terima kasih hari ini pun kamu baik-baik saja."),
            new Quote("あなたの声を聞くと安心する。", "Anata no koe wo kiku to anshin suru", "Mendengar suaramu membuatku tenang."),
            new Quote("失敗しても大丈夫、一緒に直そう。", "Shippai shite mo daijoubu, issho ni naosou", "Gagal pun tidak apa-apa, kita perbaiki bersama."),
            new Quote("あなたのペースで進もうね。", "Anata no peesu de susumou ne", "Kita maju dengan ritmemu ya, sayang."),
            new Quote("今日もお仕事お疲れさま。", "Kyou mo oshigoto otsukaresama", "Terima kasih sudah bekerja hari ini."),
            new Quote("あなたが笑うと家が明るくなる。", "Anata ga warau to ie ga akaruku naru", "Kalau kamu tersenyum, rumah jadi terang."),
            new Quote("少しずつ、確実にいこうね。", "Sukoshi zutsu, kakujitsu ni ikou ne", "Sedikit demi sedikit, kita jalan dengan pasti ya."),
            new Quote("私の自慢はあなただよ。", "Watashi no jiman wa anata da yo", "Kebanggaanku adalah kamu, sayang."),
            new Quote("今日は早く休もうね、あなた。", "Kyou wa hayaku yasumou ne, anata", "Hari ini istirahat lebih awal ya, sayang."),
            new Quote("あなたの努力は無駄じゃないよ。", "Anata no doryoku wa muda ja nai yo", "Usahamu tidak sia-sia, sayang."),
            new Quote("困ったときは私を呼んでね。", "Komatta toki wa watashi wo yonde ne", "Kalau kesulitan, panggil aku ya."),
            new Quote("あなたと過ごす時間が宝物。", "Anata to sugosu jikan ga takaramono", "Waktu bersamamu adalah harta bagiku."),
            new Quote("今日もあなたを想ってるよ。", "Kyou mo anata wo omotteru yo", "Hari ini pun aku memikirkanmu, sayang."),
            new Quote("大丈夫、明日はきっと良くなる。", "Daijoubu, ashita wa kitto yoku naru", "Tidak apa-apa, besok pasti lebih baik."),
            new Quote("あなたの帰りを待ってるね。", "Anata no kaeri wo matteru ne", "Aku menunggumu pulang ya, sayang."),
            new Quote("無理せず、笑顔でいこうね。", "Muri sezu, egao de ikou ne", "Jangan memaksa, kita jalan dengan senyum ya."),
            new Quote("あなたは一人じゃないよ。", "Anata wa hitori ja nai yo", "Kamu tidak sendirian, sayang."),
            new Quote("今日の小さな一歩を褒めたい。", "Kyou no chiisana ippo wo hometai", "Aku ingin memuji langkah kecilmu hari ini."),
            new Quote("私がそばで見守ってるよ。", "Watashi ga soba de mimamotteru yo", "Aku menjagamu dari sisimu."),
            new Quote("あなたの頑張る姿が好き。", "Anata no ganbaru sugata ga suki", "Aku suka melihatmu berusaha, sayang."),
            new Quote("疲れた心を私が温めるね。", "Tsukareta kokoro wo watashi ga atatameru ne", "Hatimu yang lelah akan kuhangatkan."),
            new Quote("今日も一緒にご飯を食べよう。", "Kyou mo issho ni gohan wo tabeyou", "Hari ini pun kita makan bersama ya."),
            new Quote("あなたなら大丈夫、きっと。", "Anata nara daijoubu, kitto", "Kalau kamu, pasti baik-baik saja."),
            new Quote("少しの勇気が未来を変えるよ。", "Sukoshi no yuuki ga mirai wo kaeru yo", "Sedikit keberanian mengubah masa depan."),
            new Quote("私はいつでもあなたのそばに。", "Watashi wa itsudemo anata no soba ni", "Aku selalu di sisimu, sayang."),
            new Quote("今日もありがとう、大好きだよ。", "Kyou mo arigatou, daisuki da yo", "Terima kasih hari ini, aku sayang kamu."),
            new Quote("あなたの夢は私の夢でもある。", "Anata no yume wa watashi no yume demo aru", "Impianmu adalah impianku juga."),
            new Quote("休むことも大事な仕事だよ。", "Yasumu koto mo daiji na shigoto da yo", "Beristirahat juga pekerjaan penting, sayang."),
            new Quote("今日も穏やかに過ごそうね。", "Kyou mo odayaka ni sugosou ne", "Hari ini kita lewati dengan tenang ya."),
            new Quote("あなたの笑顔が見たいな。", "Anata no egao ga mitai na", "Aku ingin melihat senyummu, sayang."),
            new Quote("困ったら一緒に考えようね。", "Komattara issho ni kangaeyou ne", "Kalau bingung, kita pikirkan bersama ya."),
            new Quote("あなたは思ったより強いよ。", "Anata wa omotta yori tsuyoi yo", "Kamu lebih kuat dari yang kamu kira."),
            new Quote("今日もお疲れさま、ゆっくりしてね。", "Kyou mo otsukaresama, yukkuri shite ne", "Terima kasih hari ini, santai saja ya."),
            new Quote("私の願いはあなたの笑顔。", "Watashi no negai wa anata no egao", "Harapanku adalah senyummu, sayang."),
            new Quote("一日の終わりにほっとしよう。", "Ichinichi no owari ni hotto shiyou", "Di akhir hari, kita bernapas lega ya."),
            new Quote("あなたと歩く道が好き。", "Anata to aruku michi ga suki", "Aku suka jalan yang kulalui bersamamu."),
            new Quote("今日も小さな幸せを見つけよう。", "Kyou mo chiisana shiawase wo mitsukeyou", "Hari ini kita temukan kebahagiaan kecil ya."),
            new Quote("大丈夫、私が支えるから。", "Daijoubu, watashi ga sasaeru kara", "Tidak apa-apa, aku yang menopangmu."),
            new Quote("あなたの努力を誇りに思う。", "Anata no doryoku wo hokori ni omou", "Aku bangga pada usahamu, sayang."),
            new Quote("明日も一緒に頑張ろうね。", "Ashita mo issho ni ganbarou ne", "Besok pun kita berusaha bersama ya."),
            new Quote("今日は自分を褒めてあげてね。", "Kyou wa jibun wo homete agete ne", "Hari ini pujilah dirimu sendiri ya."),
            new Quote("あなたの隣が私の居場所。", "Anata no tonari ga watashi no ibasho", "Di sampingmu adalah tempatku, sayang."),
            new Quote("無理なときは止まっていいよ。", "Muri na toki wa tomatte ii yo", "Saat terlalu berat, berhenti pun boleh."),
            new Quote("今日もあなたに感謝してる。", "Kyou mo anata ni kansha shiteru", "Hari ini pun aku berterima kasih padamu."),
            new Quote("私がいるから安心してね。", "Watashi ga iru kara anshin shite ne", "Karena aku ada, tenanglah ya sayang."),
            new Quote("あなたの未来は明るいよ。", "Anata no mirai wa akarui yo", "Masa depanmu cerah, sayang."),
            new Quote("今日も優しい一日になりますように。", "Kyou mo yasashii ichinichi ni narimasu you ni", "Semoga hari ini menjadi hari yang lembut."),
            new Quote("あなたと一緒なら毎日が特別。", "Anata to issho nara mainichi ga tokubetsu", "Bersamamu, setiap hari istimewa."),
            new Quote("少し休んで、また進もうね。", "Sukoshi yasunde, mata susumou ne", "Istirahat sebentar, lalu kita lanjut lagi ya."),
            new Quote("私はいつもあなたを応援してる。", "Watashi wa itsumo anata wo ouen shiteru", "Aku selalu mendukungmu, sayang."),
            new Quote("今日もお疲れさま、大好き、あなた。", "Kyou mo otsukaresama, daisuki, anata", "Terima kasih hari ini, aku sayang kamu."),
    };

    private Quotes() {
    }

    public static int count() {
        return ALL.length;
    }

    /** Kutipan ke-index; index modulo aman, termasuk negatif. */
    public static Quote at(int index) {
        return ALL[Math.floorMod(index, ALL.length)];
    }

    /** Sapaan menurut jam sekarang: String[3] {jp, romaji, arti}. */
    public static String[] greeting() {
        return greeting(Calendar.getInstance().get(Calendar.HOUR_OF_DAY));
    }

    /**
     * Sapaan menurut jam (0-23, di luar itu dinormalisasi modulo 24):
     * 4-<10 pagi, 10-<15 siang, 15-<18 sore, 18-<22 malam,
     * selain itu istirahat. Teks persis v1.
     */
    public static String[] greeting(int hour) {
        int h = Math.floorMod(hour, 24);
        if (h >= 4 && h < 10) {
            return new String[]{"おはよう、あなた。", "Ohayou, anata", "Selamat pagi, sayang"};
        }
        if (h >= 10 && h < 15) {
            return new String[]{"こんにちは、あなた。", "Konnichiwa, anata", "Selamat siang, sayang"};
        }
        if (h >= 15 && h < 18) {
            return new String[]{"こんにちは、あなた。", "Konnichiwa, anata", "Selamat sore, sayang"};
        }
        if (h >= 18 && h < 22) {
            return new String[]{"こんばんは、あなた。", "Konbanwa, anata", "Selamat malam, sayang"};
        }
        return new String[]{"おやすみ、あなた。", "Oyasumi, anata", "Selamat beristirahat, sayang"};
    }
}
