# Pekerjaan 2 — Panduan Pencatatan Tahap (dibimbing anata di cloud no. 1)

Status: siap mulai. Fondasi tes Tsuma asli selesai; error terkonfirmasi
ada di ../current-app/ERRORS_FOR_TSUMA2.md. Sisa yang belum teruji
(Pause/berhenti/pemulihan di tengah pekerjaan) akan diuji di Tsuma 2
dengan mode kecepatan lambat.

## Yang dicatat untuk setiap tahap
1. Tujuan tahap dan aplikasi/layar target.
2. Keadaan awal yang harus terlihat sebelum bertindak.
3. Elemen yang dikenali: teks, content-description, ID node, kelas,
   batas/posisi relatif terhadap layar 720×1280, gambar templat,
   teks OCR.
4. Aksi: ketuk/tekan lama/geser/isi teks/kembali, titik relatifnya.
5. Hasil yang diharapkan dan tanda verifikasinya.
6. Cabang keadaan: popup, dialog izin, loading, error, posisi berubah.
7. Aturan berhenti dan kapan harus menunggu keputusan anata.
8. Kepintaran adaptasi: tanda cadangan bila posisi/teks berubah
   (node → templat → OCR → geometri relatif), ambang kecocokan.
9. Bukti: tangkapan layar cloud + dump node pada tahap itu.

## Tahap-tahap Pekerjaan 2
- Tahap awal (keputusan anata 2026-12-30): Tsuma 2 membuka Clone App
  secara otomatis, bukan manual. Bimbingan manual anata hanya untuk
  pencatatan tahap sekarang; eksekusi Pekerjaan 2 sepenuhnya otomatis
  dengan kendali Mulai/Pause/Berhenti dan keadaan tunggu keputusan.
(Selanjutnya menunggu bimbingan anata di cloud no. 1.)
