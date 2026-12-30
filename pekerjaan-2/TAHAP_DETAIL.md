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
