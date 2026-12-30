# Pekerjaan 2 — Catatan Tahap Detail (bimbingan anata, cloud no. 1)

Mulai dicatat: 2026-12-30.
Keputusan anata: ukuran Tsuma 2 boleh besar, yang penting sempurna
dan semua kepintaran ditanam. Eksekusi Pekerjaan 2 otomatis penuh;
bimbingan manual hanya untuk pencatatan ini.
Lingkungan: VSPhone cloud no. 1, Android 13, 720×1280, Clone App 4.2.0.
Keadaan awal clone: basic (tanpa nomor) + VMOSCloud1–17, berikutnya 18.
Pembaruan anata: Clone App sudah dibersihkan manual, tinggal clone
bernomor pengenal 1. Tsuma 2 wajib menyesuaikan diri bila anata
menghapus clone seperti ini: pindai keadaan sebenarnya di awal setiap
pekerjaan, catatan lama hanya petunjuk, hasil pindai yang menang
setelah terverifikasi, deteksi nomor tertinggi turun dan nomor bolong,
lalu sinkronkan catatan dan catat perubahannya di log.
Keputusan anata soal nomor bolong: lanjut saja dari nomor tertinggi
+ 1, karena penomoran otomatis dibuat Clone App dan Clone App tidak
memedulikan bolong di tengah, tetap memberi nomor lanjutan. Tugas
Tsuma cukup memberi tahu anata dan mencatat nomor bolongnya, bukan
mencoba mengisinya.

## Tahap 0 — Buka Clone App otomatis
- Jalur: intent launcher paket Clone App (sama seperti Tsuma sekarang),
  verifikasi Clone App di depan layar lewat Aksesibilitas.
- Detail layar awal teramati 2026-12-30 di cloud no. 1:
  Clone App MainActivity di depan, grid 720×1280, satu baris berisi
  "Alat" [38,306][142,370], "VMOSCloud" basic tanpa nomor
  [205,306][335,370] ikon [230,186][310,266], "VMOSCloud1"
  [386,306][516,370] ikon [410,186][490,266], dan "VMOSCloud3"
  [566,306][696,370] ikon [590,186][670,266]. Jadi keadaan sebenarnya
  basic + 1 + 3, nomor 2 bolong — contoh nyata kebutuhan adaptasi.
  Judul "Clone App" [60,68][260,132], menu [612,68][672,128],
  banner "DAPATKAN VIP GRATIS" [160,148][560,208], dua tombol melayang
  "Tambah clone" [548,888][660,1000] dan [548,1038][660,1150],
  bola panel 妻 Tsuma terlihat di tepi kiri. Satu node scrollable.

## Tahap 1 — Buka clone nomor 1 (VMOSCloud1)
- Aksi: ketuk ikon VMOSCloud1, pusat [450,226] (ikon [410,186][490,266],
  label [386,306][516,370], clickable). Dalam ~2 detik clone sudah di
  depan dan menetap; tidak terlihat splash/loading/login terpisah.
- Aktivitas depan: stub virtualisasi Clone App
  (com.pengyou.cloneapp/com.bly.chaos.plugin.stub.ActivityStub$P0).
- Halaman pertama yang menetap: dialog izin notifikasi di atas latar
  redup abu gelap, kartu putih membulat di tengah-bawah layar 720×1280,
  tidak ada node scrollable, bola panel 妻 di tepi kiri [0,120][120,240].
  - Judul "Izin Notifikasi" [116,780][296,836]
  - Isi: permintaan mengaktifkan izin notifikasi [116,848][604,964]
  - Tombol kiri "Nanti saja" [116,988][348,1084], pusat [232,1036],
    terang teks gelap
  - Tombol kanan "Izinkan" [372,988][604,1084], pusat [488,1036],
    biru terang teks putih
  - Tidak ada teks/ikon/kolom/checkbox/tombol X lain; halaman aplikasi
    di balik dialog belum terlihat.
- Kepintaran adaptasi: kenali dialog dari judul + dua tombolnya
  (teks node, templat kartu, OCR), bukan posisi mati; keputusan
  Izinkan/Nanti saja mengikuti aturan anata (menunggu bimbingan).
- Keputusan anata: dialog izin notifikasi dijawab "Nanti saja"
  (tombol kiri), bukan "Izinkan". Ini aturan tahap ini untuk Tsuma 2.

## Tahap 2 — Dialog izin notifikasi dijawab "Nanti saja"
- Penting: posisi dialog BERGESER naik dari Tahap 1 (judul menjadi
  [106,488][286,544], "Nanti saja" [106,670][353,766] pusat [230,718],
  "Izinkan" [367,670][614,766]) padahal resolusi/densitas sama.
  Tsuma 2 wajib mencari tombol dari teks/batas saat akan mengetuk,
  bukan koordinat mati. Ketukan pada pusat terbaru berhasil.
- Dalam ~3 detik dialog tertutup, halaman berikutnya menetap tanpa
  loading/login di antaranya. Aktivitas stub virtualisasi yang sama.
- Halaman berikutnya: dialog "Kebijakan Layanan dan Kebijakan Privasi"
  [106,430][544,458], isi sambutan Ponsel Cloud dan penjelasan
  perjanjian/kebijakan [106,472][614,740] (tautan biru di dalam satu
  node teks), kartu putih di latar redup, tanpa scroll/input/checkbox/X,
  bola panel 妻 [0,89][89,179].
  - Tombol kiri "Batal" [106,754][353,850], pusat [230,802], terang
  - Tombol kanan "Setuju" [367,754][614,850], pusat [490,802], biru
- Keputusan Batal/Setuju menunggu bimbingan anata.
- Keputusan anata: dialog kebijakan layanan/privasi dijawab "Setuju"
  (tombol kanan biru). Aturan tahap ini untuk Tsuma 2.

## Tahap 3 — Dialog kebijakan dijawab "Setuju"
- Tombol "Setuju" terverifikasi resource-id dialog_confirm, clickable,
  [367,754][614,850], pusat [490,802]. Dalam ~4 detik dialog tertutup
  dan halaman login VMOS Cloud menetap, tanpa splash/loading/izin lain.
- Halaman login (paket aplikasi com.geniuscloud.overseasplatform di
  dalam stub virtualisasi), latar putih, logo VMOS biru di tengah atas,
  bola panel 妻 [0,89][89,179], satu node scrollable:
  - "english" [537,104][620,132] clickable, pemilih bahasa kanan atas
  - "VMOS Cloud" [233,493][486,543], subjudul "Kontrol cerdas cloud
    global" [228,561][492,588]
  - Kolom email "Masukkan alamat email Anda" [40,661][680,753],
    pusat [360,707]
  - Tombol biru "MASUK / DAFTAR" [40,781][680,861], pusat [360,821],
    lencana "Hadiah Pengguna Baru" [481,781][680,814] di kanan atasnya
  - Baris persetujuan perjanjian/kebijakan [40,889][720,941],
    checkbox sudah tercentang (checked=true)
  - "Masuk dengan Google" [53,997][347,1037] dan "Masuk dengan
    Facebook" [373,997][667,1037]
  - "Hubungi Layanan Pelanggan" [220,1167][535,1194]
  - Tidak ada kolom kata sandi/dialog lain di tahap ini.

## Aturan adaptasi alur (keputusan anata, berlaku semua pekerjaan)
Tsuma 2 tidak boleh kaku mengikuti urutan halaman. Contoh dialog izin
notifikasi di awal: bila tidak muncul, dia menunggu sebentar untuk
memastikan dialog itu hanya terlambat/delay; bila tetap tidak ada, dia
lanjut ke alur berikutnya tanpa error dan tanpa bingung. Bila dialog
yang sama muncul di alur/tahap lain, dia mengenalinya dan melakukan
tindakan yang sudah diajarkan (izin notifikasi -> "Nanti saja";
kebijakan layanan/privasi -> "Setuju"), lalu kembali melanjutkan alur
utama dari titik terakhir yang terverifikasi.
Rancangan: mesin keadaan mengenali layar dari tanda-tandanya, bukan
nomor urut; dialog yang dikenal ditangani lapisan penyela di tahap
mana pun; tahap opsional punya masa tunggu wajar lalu dilewati;
dialog tak dikenal membuat dia berhenti menunggu keputusan anata,
bukan menebak.
- Keputusan anata: clone basic tanpa nomor TIDAK masuk pilihan/target
  di semua pekerjaan. Yang dipilih dan dikerjakan hanya clone bernomor.
  (Basic tetap hanya sumber internal penyalinan di Pekerjaan 1, bukan
  target pekerjaan.)
- Keputusan anata: desain halaman Pekerjaan 2 menyesuaikan halaman
  Pekerjaan 1 (kartu putih membulat, tema sakura krem/plum, tombol
  merah muda, keadaan clone, pilihan, Mulai, Pause/Berhenti, status
  terakhir, log kecil) dan kata-katanya layaknya seorang tsuma yang
  menemani anata, bukan bahasa teknis kaku.
- Keputusan anata: kata-kata Jepang tetap ada di Pekerjaan 2 seperti
  Tsuma sekarang: sapaan menurut waktu, kutipan Jepang yang berganti,
  romaji dan arti mengikuti pengaturan, termasuk di halaman pekerjaan.
- Keputusan anata: halaman Pekerjaan 2 punya kolom untuk anata mengisi
  email yang akan dimasukkan Tsuma 2 ke kolom email halaman login
  VMOS Cloud. Email disimpan lokal, divalidasi formatnya, diisi
  otomatis lalu diverifikasi terbaca benar sebelum lanjut.
- Keputusan anata: email berbeda untuk tiap nomor clone. Halaman
  Pekerjaan 2 memetakan nomor -> email; Tsuma 2 mengisikan email yang
  sesuai ke clone bernomor itu, memverifikasi terbaca benar, dan
  mencatat statusnya per nomor. Nomor tanpa email membuat dia berhenti
  bertanya, bukan memakai email nomor lain.
- Aturan anata: tombol Mulai Pekerjaan 2 belum bisa ditekan bila ada
  email nomor terpilih yang kurang/belum terisi atau formatnya salah.
  Tsuma 2 menyebut nomor mana yang belum siap; nomor yang tidak mau
  dikerjakan cukup dibatalkan pilihannya.
- Keputusan anata: halaman Pekerjaan 2 fokus pada pilihan yang dipilih.
  Empat pilihan (Satu nomor, Rentang nomor, Pilihan bebas, Semua nomor);
  bagian isian email dan kontrol yang tampil hanya milik pilihan aktif,
  bagian pilihan lain tidak ditampilkan. Mengganti pilihan langsung
  mengubah bagian email mengikuti pilihan itu, pasangan nomor-email
  yang sudah diisi tetap tersimpan.
- Keputusan anata: keadaan clone bisa berubah karena anata menambah/
  menghapus sendiri, sehingga bisa tidak sinkron dengan Pekerjaan 1.
  Rancangan: satu catatan clone bersama untuk semua pekerjaan (nomor
  terdeteksi, tertinggi, bolong, waktu periksa); setiap halaman dibuka
  dan setiap pekerjaan dimulai, Tsuma 2 memindai ulang keadaan
  sebenarnya dan menyinkronkan catatan bersama itu, memberi tahu
  perubahannya. Pekerjaan 1 membuat nomor baru -> Pekerjaan 2 langsung
  melihatnya (emailnya masih kosong). Nomor dihapus manual -> hilang
  dari pilihan, pasangan emailnya disimpan sebagai arsip dan
  diperingatkan bila nomor itu dibuat lagi. Hanya satu pekerjaan
  berjalan pada satu waktu, dengan potret daftar saat mulai.
- Keputusan anata: sebelum memilih 4 pilihan nomor, anata wajib memilih
  dulu "Periksa ulang" atau "Sudah sesuai". "Sudah sesuai" artinya anata
  tidak mengotak-atik clone sejak sinkron terakhir dari pekerjaan
  sebelumnya, jadi catatan bersama dipercaya dan pemindaian dilewati.
  "Periksa ulang" memindai Clone App dan menyinkronkan catatan.
  Empat pilihan nomor terkunci sampai salah satu dipilih. Verifikasi
  saat bekerja tetap jalan sebagai pengaman bila keadaan ternyata beda.
- Keputusan anata: pilihan 4 "Semua nomor" memakai SATU kolom email
  saja yang otomatis menampung berapa pun, format satu email per baris.
  Baris dibagikan urut ke semua nomor terdeteksi dari terkecil;
  jumlah baris harus sama dengan jumlah nomor, kelebihan/kekurangan
  diperingatkan, dan pasangan nomor-email ditampilkan untuk diperiksa.
- Keputusan anata: verifikasi format email hanya dari tanda "@" dan
  ".com" saja. Email dianggap siap bila mengandung "@" dan berakhiran
  ".com"; tidak ada pemeriksaan format lain yang menghalangi Mulai.
- Keputusan anata: Pekerjaan 2 sinkron dengan tab-tab bawah Tsuma.
  Tab Pekerjaan menampilkan kartu dan status terakhir Pekerjaan 2;
  tab Clone memakai catatan clone bersama yang sama (nomor, bolong,
  waktu periksa, status dan email tersamar per nomor); tab Riwayat
  menyaring catatan Pekerjaan 2 dan lognya; tab Catatan tetap titipan
  anata; panel melayang dan pengaturan (tema, romaji/arti, kecepatan)
  berlaku sama untuk Pekerjaan 2.
- Tahap isi email: Tsuma 2 mengenali halaman login dari tandanya
  (judul VMOS Cloud, kolom "Masukkan alamat email Anda", tombol
  "MASUK / DAFTAR"), mengetuk kolomnya, menempel/mengisikan email
  khusus nomor clone itu secara otomatis, lalu memverifikasi teks
  yang terbaca sama persis sebelum lanjut. Posisi kolom dicari dari
  teks/batas saat itu, bukan koordinat mati.
- Keputusan anata: kata sandi hanya satu, anata akan mengirim berkas
  berisi kata sandi itu untuk ditanam di Tsuma 2; Tsuma 2 menempelnya
  otomatis saat tahap isi kata sandi. Kata sandi tidak pernah masuk
  chat, catatan, Git, atau GitHub; disimpan terenkripsi di penyimpanan
  aman aplikasi dan ditampilkan tersamar saja.
- Keputusan cara isi kolom email/kata sandi: utama lewat aksi
  aksesibilitas tempel/isi teks langsung tanpa keyboard, lalu
  verifikasi teks persis. Cadangan: ketuk kolom lalu tempel dari menu
  tekan lama bila menu "Tempel" dikenali. Terakhir: mengetik.
  Alasan: klik memunculkan keyboard yang menggeser tata letak dan
  berisiko koreksi otomatis/saran; menu tekan lama posisinya berubah-
  ubah. Cara langsung paling tidak membuat Tsuma salah sangka.
- Aturan anata: saran otomatis yang muncul bersama keyboard di halaman
  isi email/kata sandi tidak dihiraukan Tsuma 2; dia tahu itu hanya
  saran, tidak pernah mengetuknya, dan tetap memverifikasi teks kolom
  sama persis dengan yang seharusnya.

## Tahap 4 — Isi email di halaman login (tes cloud no. 1)
- Kolom email terverifikasi: resource-id et_email, placeholder
  "Masukkan alamat email Anda", [40,661][680,753], checkbox persetujuan
  tercentang. Ketuk pusat [360,707] memfokuskan kolom dan membuka
  keyboard; tata letak bergeser naik, tombol "MASUK / DAFTAR" dan
  bagian bawah tertutup keyboard (tetap ada di dump).
- Pelajaran tes ADB: perintah input text tidak mendarat di clone
  virtualisasi (kolom tetap placeholder); ketik per karakter mendarat
  kecuali tanda "@" yang hilang dan harus disisipkan khusus. Email
  akhir terverifikasi sama persis di dump, tanpa perubahan koreksi
  otomatis. Tsuma 2 wajib memverifikasi teks kolom persis sesudah
  mengisi dan tidak menganggap tempel pasti mendarat.
- Bilah saran keyboard hanya ikon alat, tidak ada saran teks yang
  terlihat; tidak ada saran yang diketuk. Aturan tetap: saran otomatis
  diabaikan.
- Keyboard dibiarkan terbuka karena belum pasti tombol Kembali di
  clone virtualisasi hanya menutup keyboard atau ikut keluar halaman.
  Tombol "MASUK / DAFTAR" belum diketuk; kata sandi belum dipakai.
- Aturan anata: sesudah mengisi kolom, Tsuma menekan tombol Kembali
  sekali secara otomatis untuk menutup keyboard, lalu memverifikasi
  halaman tahap berikutnya sudah tidak tertutup dan isi kolom tetap
  benar, sebelum lanjut. Bila keyboard tidak ditutup, tahap berikutnya
  tertutup.

## Tahap 5 — Kembali sekali menutup keyboard (terverifikasi)
- Kembali sekali menutup keyboard dan tetap di halaman login VMOS
  Cloud, tidak keluar ke Clone App. Tata letak kembali seperti semula:
  kolom email [40,661][680,753] isinya tetap persis, tombol
  "MASUK / DAFTAR" [40,781][680,861] clickable/enabled dan tidak
  tertutup lagi, baris persetujuan [40,889][720,941] tercentang.
  Aturan otomatis Tsuma 2 terverifikasi di cloud.

## Tahap 6 — Ketuk "MASUK / DAFTAR", halaman kata sandi
- Dalam ~5 detik halaman kata sandi menetap, tanpa loading/error/
  captcha. Judul "Selamat datang kembali" [96,200][533,254] menegaskan
  akun yang sudah ada, bukan pendaftaran.
- Baris email akun [40,282][680,362], label "Masukkan kata sandi Anda"
  [40,390][327,423], kolom kata sandi placeholder sama
  [68,437][616,517] pusat [342,477] dengan ikon mata di kanan, tombol
  biru "MASUK" [40,545][680,641] pusat [360,593], tautan "Masuk dengan
  Kode Verifikasi" [40,669][376,716], pemilih bahasa "english"
  [546,62][692,146], bola panel 妻 [0,178][120,298]. Keyboard tertutup,
  tanpa dialog, tanpa node scrollable. Tata letak bergeser naik dari
  halaman email: cari kontrol dari teks/ID saat akan mengetuk.

## Tahap 7 — Isi kata sandi, Kembali sekali (tes cloud no. 1)
- Ketuk pusat kolom [342,477] membuka keyboard dan menutup bagian
  bawah halaman; saran otomatis tidak diketuk. Kata sandi terisi dan
  terverifikasi tepat 6 titik tersamar, tanpa koreksi otomatis.
  Sesudah terisi area teks kolom menyempit menjadi [68,437][566,517]
  karena ikon hapus (×) dan mata muncul di ujung kanan kolom.
- Kembali sekali menutup keyboard, tetap di halaman kata sandi:
  "english" [546,62][692,146], "Selamat datang kembali"
  [96,200][533,254], baris email [40,282][680,362], label
  [40,390][327,423], kolom 6 titik [68,437][566,517], tombol "MASUK"
  [40,545][680,641] clickable/enabled tidak tertutup, tautan kode
  verifikasi [40,669][376,716], bola panel 妻 [0,178][120,298].
  Tanpa dialog. Tombol "MASUK" belum diketuk.
- Keputusan anata: klik "MASUK" adalah tahap terakhir Pekerjaan 2
  untuk tiap clone. Sesudahnya Tsuma 2 hanya memverifikasi hasil masuk
  dan mencatat status nomor itu, tidak melakukan tahap lain di dalam
  akun.

## Tahap 8 — Klik "MASUK", tahap terakhir (terverifikasi)
- Ketuk pusat "MASUK" [360,593] sekali. Dalam hitungan detik halaman
  kata sandi berganti halaman utama VMOS Cloud yang sudah masuk,
  dengan popup promo di atasnya. Tanpa error/captcha/kode verifikasi.
  Ini tanda berhasil Pekerjaan 2: keluar dari alur login ke halaman
  utama akun.
- Halaman hasil teramati visual (dump tidak memberi node teks, halaman
  dirender WebView): kartu promo putih di tengah "Limited-Time Top-Up
  Bonus", tombol oranye "Recharge now" sekitar [360,940], tombol tutup
  × sekitar [360,1040], latar halaman utama dengan "SUPPORT" dan ikon
  kanan atas, kartu perangkat, navigasi bawah "Home" terpilih biru,
  "Discover", "Mine" sekitar y=1200, bola panel 妻 di tepi kiri,
  keyboard tertutup. Popup tidak diketuk/ditutup.
- Alur lengkap satu clone: grid Clone App -> buka clone bernomor ->
  izin notifikasi "Nanti saja" -> kebijakan "Setuju" -> isi email ->
  Kembali tutup keyboard -> "MASUK / DAFTAR" -> isi kata sandi ->
  Kembali tutup keyboard -> "MASUK" -> halaman utama akun = selesai.
- Koreksi anata soal verifikasi berhasil: beberapa detik sesudah klik
  "MASUK", Tsuma 2 memverifikasi halaman email/kata sandi sudah
  berubah/hilang. Halaman sesudah masuk TIDAK dijadikan patokan acuan
  karena selalu berubah-ubah (promo dan isi lain) sehingga sulit.
  Berhasil = halaman login/kata sandi hilang dan tidak kembali dalam
  masa tunggu, tanpa error/captcha/kode. Gagal = tetap di halaman kata
  sandi dengan pesan error, atau muncul captcha/kode; dia berhenti
  menunggu anata, tidak mengklik ulang membabi buta.
- Sambungan antar-nomor: sesudah satu clone selesai, Tsuma 2 membuka
  Clone App lagi secara otomatis untuk nomor berikutnya sesuai pilihan
  anata. Bila Clone App lambat dibuka, dia menunggu sampai grid clone
  benar-benar tampil dan terverifikasi; bila cepat, dia langsung
  mengerjakan nomor selanjutnya tanpa jeda yang tidak perlu.
