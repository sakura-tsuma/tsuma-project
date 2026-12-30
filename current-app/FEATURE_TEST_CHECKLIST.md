# Tsuma v1.2 — Checklist Tes Fitur (VSPhone cloud no. 1)

Lingkungan: Android 13, 720×1280, Clone App 4.2.0,
clone awal VMOSCloud1–16, setelah tes pekerjaan VMOSCloud1–17 ada, berikutnya VMOSCloud18.
Tes lewat ADB bawaan VSPhone. Terakhir diperbarui 2026-12-29.

## Sudah dilihat & dicoba langsung
- [x] Buka aplikasi, masuk tab Pekerjaan (sambutan sudah pernah selesai)
- [x] Kartu Pekerjaan 1 & Pekerjaan 2, tab Pekerjaan/Clone/Catatan/Riwayat terlihat
- [x] Halaman Pekerjaan 1 dibaca: Otomatis 1–40, Manual 17–17 (tidak di-Mulai)
- [x] Tab Clone dibaca: basic ada, 1–16 ada, 17 berikutnya (tidak periksa ulang)
- [x] Aktifkan izin overlay + Aksesibilitas lewat ADB, terverifikasi terhubung
- [x] Bola panel 妻 muncul, menu panel terbuka, dikecilkan jadi bola
- [x] Bola panel digeser
- [x] Panel ngumpet total saat Tsuma dibuka (menu terbuka & bola saja),
      muncul lagi dengan keadaan sama saat balik ke layar utama

## Sudah dilihat dari bedah APK, belum dicoba langsung
- [x] Sambutan 4 langkah + checklist izinnya (Panel & Aksesibilitas terbaca Aktif)
- [x] Tab Catatan: tambah, lihat, hapus catatan tes (lulus; ketikan ADB sempat ter-autocorrect keyboard)
- [x] Tab Riwayat + filter (lulus); salin log belum terkonfirmasi lewat ADB (mungkin privasi clipboard Android)
- [x] Pengaturan: tema siang/malam, romaji/arti (dikembalikan seperti semula), tentang/versi 1.2
- [x] Kutipan, sapaan menurut waktu, animasi sakura terlihat
- [x] Kartu Pekerjaan 2 diketuk (placeholder hanya teks kartu, tanpa dialog)
- [x] Sembunyikan panel: TERKONFIRMASI BUG bola tidak reliably kembali lewat tombol Panel
- [x] Notifikasi panel: terkonfirmasi tidak terlihat di shade

## Laporan anata untuk dicek
- [x] Kolom log: TERKONFIRMASI untuk "Log kecil pekerjaanku" di Pekerjaan 1 (TextView scrollable=false, swipe hanya menggeser halaman); halaman Riwayat bisa scroll normal

## Belum dicoba — butuh izin khusus anata
- [x] Mode periksa saja: lulus, memindai tanpa membuat clone, catatan sinkron
- [x] Validasi manual: mulai sudah ada & rentang terbalik ditolak dengan saran; maksimum 40; lompatan 25–26 belum terkonfirmasi bersih
- [x] Pekerjaan 1 berjalan sungguhan: Manual 17–17 membuat tepat VMOSCloud17, terverifikasi, berhenti di 17 (sekitar 5 detik)
- [ ] Pause/Lanjut saat berjalan — belum teruji, pekerjaan selesai terlalu cepat (~5 detik/clone)
- [x] Keadaan tunggu keputusan: lulus pada skenario mismatch (hapus 17), saran tampil jelas; catatan: Ikuti saran sempat memperluas rentang jadi 17–18
- [ ] Pemulihan Aksesibilitas hilang di tengah pekerjaan — belum teruji; temuan terkait: force-stop menghapus pengaktifan Aksesibilitas
- [x] Mode panel selesai terlihat; mode berjalan sangat singkat, mode menunggu belum terlihat
