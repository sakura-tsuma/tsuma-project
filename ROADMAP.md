# Tsuma Project — Roadmap Menanam Semua Kepintaran

Keputusan anata (2026-12-29): semua kepintaran teknis dari APK rujukan
pada akhirnya ditanam ke Tsuma. Ukuran APK yang membesar tidak masalah;
prioritasnya Tsuma yang sempurna — andal, jujur statusnya, aman izinnya,
dan nyaman dikendalikan. Dikerjakan bertahap di atas aplikasi Tsuma v1.2
yang sudah ada, bukan membuat ulang dari awal.

Batas yang tetap dijaga: yang ditanam adalah kepintaran teknisnya
(persepsi, keputusan, kendali, verifikasi, pemulihan, log, keamanan),
untuk otomasi yang sah. Fungsi curang spesifik gim/judi dari APK rujukan
(mengotomatiskan taruhan, klaim bonus, pembuatan akun, jawaban pertanyaan
keamanan, menyembunyikan otomasi) tidak ditanam.

Keputusan anata (2026-12-29): APK Tsuma asli tetap ada dan tidak diganti
tanpa izin. Kelanjutannya adalah aplikasi kedua bernama **Tsuma 2**
dengan nama paket berbeda, sehingga Tsuma dan Tsuma 2 bisa terpasang
berdampingan di cloud yang sama. Panel/Aksesibilitas hanya satu yang
aktif dalam satu waktu. Semua fitur dan desain Tsuma asli dipertahankan
apa adanya di Tsuma 2; yang dibedakan hanya nama, paket, dan tanda ikon.
Penambahan kepintaran dan Pekerjaan 2 tidak menghapus/mengubah fitur
atau desain yang sudah ada, dan perubahan perilaku apa pun dimintakan
persetujuan anata dulu. Tema aslinya diterapkan penuh ke Tsuma 2:
istri Jepang yang menemani — sakura, krem siang / ungu plum malam,
bola pink 妻, kutipan Jepang–romaji–arti, sapaan menurut waktu, dan
suara manis "aku menemanimu, anata". Salinan golden asli (hanya-baca) tersimpan di
`original/Tsuma-v1.2-golden.apk`.

## Fase 0 — Hidupkan lagi source-nya
- Rekonstruksi setia proyek Java v1.2 dari `Tsuma.apk`
  (class, tahap, kunci SharedPreferences yang sama; untuk Tsuma 2,
  nama paket dan label aplikasi dibedakan dari aslinya).
- Bukti paritas: inventaris manifest/izin/class/string dibandingkan
  dengan APK golden, lalu uji perangkat untuk sambutan, panel, tab,
  validasi manual, mode periksa, Pause/Berhenti, keadaan tunggu.
- Keputusan data: data instalasi sekarang dipertahankan atau install
  bersih; keystore rilis sendiri dibuat dan dicadangkan aman.
- Selesai bila: build rekonstruksi berperilaku sama dengan v1.2 dan
  bisa dirawat sebagai source.

## Fase 1 — Kendali & keselamatan yang sempurna
- Kill switch ganda penuh: Pause/Berhenti di panel, halaman pekerjaan,
  dan notifikasi (PendingIntent + aksi Berhenti + izin notifikasi sopan).
- Batas pemulihan maksimum + backoff; kegagalan permanen berhenti jujur
  dengan alasan, bukan memulihkan selamanya.
- Pengaturan kecepatan nyata (cepat/normal/lambat) yang benar-benar
  mengubah jeda mesin, sesuai janji teks sambutan.
- Batasi deklarasi Accessibility seminimal yang masih bekerja;
  penjelasan privasi jujur di sambutan.
- Selesai bila: user selalu bisa menghentikan Tsuma dari mana pun dan
  mesin tidak pernah berjalan tanpa kendali.

## Fase 2 — Persepsi node yang teruji
- Fixture pohon node Clone App per versi/bahasa/resolusi sebagai uji
  regresi; profil target berversi (label tombol, jangkar geometri)
  sebagai data, bukan konstanta tersebar.
- Pemeriksaan kompatibilitas di awal: Clone App terpasang/versi,
  resolusi, bahasa — Tsuma bilang cocok/tidak sebelum mulai.
- Unit test logika murni (nomor clone, validasi, format penyimpanan).
- Selesai bila: perubahan UI target ketahuan oleh tes, bukan oleh user.

## Fase 3 — Mata visual cadangan (ukuran boleh besar)
- Tangkap layar MediaProjection sebagai foreground service, hanya saat
  pekerjaan berjalan dan dengan persetujuan eksplisit user.
- Template matching (OpenCV) dengan registri template berversi +
  uji regresi gambar; ambang kecocokan yang bisa dikalibrasi.
- OCR offline (ML Kit) untuk angka/teks yang tidak tersedia sebagai node.
- Urutan persepsi: node dulu (paling pasti), visual sebagai cadangan
  saat node hilang/berubah; kegagalan dua-duanya = keadaan tunggu jujur.
- Bukti error: simpan tangkapan layar terakhir saat gagal (lokal,
  bisa dihapus user), tampilkan bersama log.
- Selesai bila: Tsuma tetap bisa melihat dan membuktikan keadaannya
  walau UI target berubah, tanpa mengorbankan privasi (offline,
  tanpa izin INTERNET, tangkapan hanya saat bekerja).

## Fase 4 — Ingatan & fondasi rilis
- Penyimpanan bertipe dengan migrasi dari format lama; enkripsi untuk
  catatan titipan; ekspor/impor data oleh user.
- Refactor aman di belakang tes: pecah class raksasa menjadi
  mesin/persepsi/aksi/UI tanpa mengubah perilaku.
- Build release non-debug, kunci rilis sendiri, versioning disiplin,
  target SDK terkini, catatan rilis.
- GitHub privat sebagai rumah Tsuma 2: setiap perbaikan masuk sebagai
  commit tercatat, rilis diberi tag versi + APK + catatan perubahan,
  sehingga bisa rollback. Keystore, kata sandi, dan token tidak pernah
  masuk repo; penandatanganan dilakukan lokal atau lewat secrets aman.
- Selesai bila: data user aman, update tidak memaksa uninstall, dan
  source enak dirawat bertahun-tahun.

## Fase 5 — Pekerjaan 2 dan seterusnya
- Keputusan anata (2026-12-30): rancang Pekerjaan 2 dulu bersama anata
  (tujuan, target sah, tahapan, aturan berhenti, verifikasi), baru
  bangun Tsuma 2 secara menyeluruh dan detail sekalian — paritas fitur
  dan desain asli, perbaikan error, kepintaran baru, dan Pekerjaan 2 —
  bukan sepotong-sepotong. Pasang Pekerjaan 2 sebagai modul pekerjaan
  baru di samping Pekerjaan 1 memakai pipeline yang sama:
  tangkap/baca → persepsi → keputusan → aksi → verifikasi → log.
- Cara merancang Pekerjaan 2 (keputusan anata): anata membimbing
  tahap demi tahap langsung di VSPhone cloud no. 1; Muse mencatat
  detail persis tiap tahap — layar, teks/ID node, posisi relatif,
  gambar templat, dan teks OCR — sekaligus kepintaran adaptasinya:
  bila posisi berubah, Tsuma 2 mengenali dari banyak tanda (node,
  templat, OCR, geometri relatif), bukan koordinat mati saja.
- Setiap pekerjaan baru wajib punya: checklist izin, keadaan tunggu
  saat ragu, Pause/Berhenti, log terstruktur, dan uji regresi.
- Selesai bila: menambah pekerjaan terasa seperti menambah modul,
  bukan menambal mesin lama.

## Ukuran "sempurna" untuk Tsuma
- Tidak menebak saat ragu; berhenti dan bertanya dengan saran.
- Selalu bisa dihentikan; selalu jujur soal status dan kegagalan.
- Melihat dengan dua cara (node + visual) dan membuktikan hasil.
- Offline dan izin seminimum mungkin; data user milik user.
- Ukuran APK bukan batas; keandalan dan rasa aman yang utama.
