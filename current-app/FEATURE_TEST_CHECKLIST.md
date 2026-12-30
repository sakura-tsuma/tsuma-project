# Tsuma v1.2 — Checklist Tes Fitur (VSPhone cloud no. 1)

Lingkungan: Android 13, 720×1280, Clone App 4.2.0,
clone VMOSCloud1–16 ada, berikutnya VMOSCloud17.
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
- [ ] Sambutan 4 langkah + checklist izinnya (buka ulang dari panel/pengaturan)
- [ ] Tab Catatan: tambah, lihat, hapus catatan tes
- [ ] Tab Riwayat + filter + log + salin log
- [ ] Pengaturan: tema siang/malam, romaji/arti, ganti kata-kata, tentang/versi
- [ ] Kutipan berganti, sapaan menurut waktu, animasi sakura
- [ ] Kartu Pekerjaan 2 diketuk (pesan placeholder)
- [ ] Tombol Sembunyikan panel + menampilkan lagi
- [ ] Notifikasi panel foreground service

## Laporan anata untuk dicek
- [ ] Kolom log sepertinya tidak bisa digeser/scroll (dilaporkan 2026-12-29)

## Belum dicoba — butuh izin khusus anata
- [ ] Mode periksa saja ("Periksa lagi") di Clone App — memindai tanpa membuat clone
- [ ] Validasi manual angka salah + saran koreksi (mengubah isian, dikembalikan)
- [ ] Pekerjaan 1 berjalan sungguhan membuat clone berikutnya (VMOSCloud17)
- [ ] Pause/Lanjut/Berhenti saat pekerjaan berjalan
- [ ] Keadaan tunggu keputusan saat catatan tidak cocok
- [ ] Pemulihan saat macet, lanjut setelah Aksesibilitas terhubung lagi
- [ ] Mode panel berjalan / menunggu / selesai
