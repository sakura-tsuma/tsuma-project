# Error & Temuan Tes Tsuma v1.2 — Bahan Perbaikan Tsuma 2

Sumber: tes langsung di VSPhone cloud no. 1 (Android 13, 720×1280,
Clone App 4.2.0), 2026-12-29 s.d. 2026-12-30.
Keadaan akhir dipulihkan: basic + VMOSCloud1–17, berikutnya 18,
overlay dan Aksesibilitas aktif.

## Terkonfirmasi — wajib diperbaiki di Tsuma 2
1. **Bola panel tidak reliably kembali** setelah Sembunyikan/selesai:
   tombol Panel di aplikasi berulang kali tidak memunculkan bola di
   layar utama, walau bar menunggu/selesai tetap muncul saat pekerjaan.
2. **Ketukan panel menunggu kadang tembus** ke aplikasi di bawahnya:
   mengetuk Berhenti/Isi manual di atas Clone App malah membuka dialog
   privasi clone, bukan menjalankan aksi panel. Ketukan yang sama
   bekerja di layar utama.
3. **Log kecil Pekerjaan 1 tidak bisa scroll internal**
   (TextView scrollable=false); swipe hanya menggeser halaman.
   Halaman Riwayat scroll normal. (Laporan anata, terkonfirmasi.)
4. **Ikuti saran mismatch memperluas rentang**: Manual 18–18 berubah
   jadi 17–18 sehingga tercipta clone ekstra di luar target tunggal.
   Saran harus menjaga jumlah target yang diminta user.
5. **Bar selesai panel menutupi kontrol bawah halaman** dan mengganggu
   ketukan Mulai/scroll; posisi Mulai banyak bergerak mengikuti scroll.
6. **Salin log tanpa konfirmasi terlihat** (tidak ada toast teramati;
   isi clipboard tidak terkonfirmasi lewat ADB — mungkin privasi
   clipboard Android, tetap perlu umpan balik UI yang jelas).
7. **Notifikasi panel tidak terlihat** di shade (tanpa izin notifikasi
   dan tanpa aksi Berhenti/PendingIntent).
8. **Force-stop menghapus pengaktifan Aksesibilitas** (menjadi
   null/Nonaktif); Mulai lalu membuka Setelan Aksesibilitas.
   Tsuma 2 harus mendeteksi dan membimbing pengaktifan ulang dengan jelas.

## Lulus terverifikasi
- Sambutan 4 langkah + checklist izin akurat.
- Catatan tambah/hapus; Riwayat filter Semua/Pekerjaan 1/Pekerjaan 2.
- Pengaturan tema siang/malam, romaji/arti, tentang versi 1.2.
- Mode periksa saja: memindai tanpa membuat clone, catatan sinkron.
- Validasi manual: mulai yang sudah ada dan rentang terbalik ditolak
  dengan panel menunggu + saran; angka dibatasi maksimum 40.
- Keadaan tunggu mismatch: catatan lama vs hasil baca vs saran tampil
  jelas dengan pilihan Ikuti saran/Isi manual/Pakai isianku/
  Periksa ulang/Pause dulu/Berhenti.
- Berhenti dari keadaan tunggu bekerja tanpa membuat clone.
- Pekerjaan 1 Manual 17–17 membuat tepat satu clone terverifikasi
  (~5 detik) dan berhenti tepat di target.
- Panel ngumpet total saat Tsuma dibuka (menu maupun bola), muncul
  lagi dengan keadaan sama di layar utama; bola bisa digeser.

## Belum teruji (pekerjaan terlalu cepat ~5 detik/clone)
- Pause/Lanjut di tengah pekerjaan berjalan.
- Berhenti di tengah pekerjaan yang sedang membuat clone.
- Pemulihan saat Aksesibilitas hilang di tengah pekerjaan.
- Validasi manual lompatan nomor (mis. 25–26) belum terkonfirmasi bersih.
Catatan: untuk menguji ini di Tsuma 2, sediakan mode kecepatan lambat/
jeda tes dan uji regresi state machine, bukan mengandalkan ketukan manual.

## Batasan alat tes (bukan cacat Tsuma)
- Ketuk layar canvas VSPhone web tidak terdaftar; ADB bawaan yang bekerja.
- Grid Clone App sulit di-scroll lewat ADB swipe saat dibuka dari atas.
- Ketikan ADB sempat ter-autocorrect keyboard perangkat.
