# Status Pembangunan Tsuma 2 — 2026-12-30

## Selesai dan terverifikasi (build/test, bukan perangkat)
- Fondasi proyek lengkap di `app/`: Gradle wrapper 8.7, AGP 8.5.2,
  manifest, resources, ikon adaptif persis APK pertama tanpa badge "2", konfigurasi
  aksesibilitas paritas v1.2. Package `id.tsuma.assistant2`, label
  "Tsuma 2", versionCode 9 / versionName 2.0.8, minSdk 26, target 34,
  tanpa permission INTERNET.
- Enam class pendukung direkonstruksi: `Store`, `CloneLogic`,
  `Theme`, `Quotes` (73 kutipan asli v1.2), `SakuraView`,
  `SecretStore` (Android Keystore AES-GCM, tanpa fallback plaintext).
- Perbaikan stabilitas panel/aksesibilitas dan alur kerja Pekerjaan
  1/2 sesuai audit + tes perangkat Joshua: sambutan/desain/warna/
  kutipan/panel disamakan ke v1, scroll diringankan, cek-saja kembali
  ke halaman asal, satu snapshot clone bersama untuk tab Clone/
  Pekerjaan 1/Pekerjaan 2, gerbang Pekerjaan 2 terbuka oleh periksa
  ulang maupun "Sudah sesuai", pindai grid dari atas sampai lengkap,
  nama clone diubah persis ke nomor target dan diverifikasi sebelum
  Klon sekali, pengenalan halaman Pilih APP/Ubah nama/ikon eksplisit,
  pemulihan dari halaman lanjutan yang masih terbuka, keyboard Edit
  diturunkan sebelum Klon dicari, dan panel hanya bergeser minimum
  bila menutupi target. Manual dan Otomatis kini sama-sama memakai
  rentang Dari–Sampai exact yang dikunci saat Mulai; saran terlihat
  aktif, rentang >1 meminta konfirmasi, dan mesin berhenti tepat di
  Sampai tanpa memperlebar rentang saat restore/waiting.
- `:app:assembleDebug` dan `:app:lintDebug` hijau (0 error lint);
  62 unit test CloneLogic lulus. APK debug iterasi kesembilan siap diuji
  Joshua di perangkat/cloud. Pause/Lanjut panel kini eksplisit (bukan
  toggle), geometri kontrol stabil, Berhenti tersedia di bar dan kartu,
  callback/gesture generasi lama dibatalkan, Lambat memberi jeda batas
  tahap sebelum Klon, dan login Pekerjaan 2 terikat package clone yang
  diketuk dari grid.
- Lisensi: open source **GPL-3.0** (file `LICENSE` di root repo).
  Tanpa dependensi runtime pihak ketiga; JUnit hanya untuk test.
- Aplikasi Pendamping dikeluarkan dari hasil final: folder
  `pendamping/` dihapus dari working tree. Penghapusan pada commit
  final tidak menghapusnya dari riwayat commit lama di GitHub.

## Belum selesai / belum terverifikasi
- Tes cloud 2.0.6: manual VMOSCloud3 lulus penuh; otomatis membuat
  VMOSCloud4–9 dengan urutan benar tetapi melewati maksud saran 4–4
  karena Otomatis lama tidak mempunyai batas Sampai user. Inventory
  cloud basic+1–9; VMOSCloud10 belum terklon. Force-stop/relaunch dan
  Keep 2.0.6 benar.
- Uji runtime/visual 2.0.8 di VSPhone cloud 1: manual 11–11 Lambat
  Pause di Edit lalu Berhenti sebelum Klon dan VMOSCloud11 tetap tidak
  ada sesudah tunggu/relaunch; Pause→Lanjut→Pause→Berhenti; Pekerjaan 2
  Periksa ulang/Sudah sesuai/draft/login tanpa kredensial; panel
  drag/menu/avoidance; Keep 2.0.8.
- Keystore rilis; build pertama masih debug.
- Upload GitHub menunggu Joshua menyatakan benar-benar fix dan
  teruji; iterasi perbaikan tetap lokal.

## Keputusan yang tetap berlaku
- Tsuma asli dilanjutkan, bukan diganti; Tsuma 2 berdampingan.
- Pekerjaan 2 tetap seperti rancangan anata. Satu kata sandi login
  untuk semua clone, dimasukkan Joshua sendiri di aplikasi dan
  tersimpan terenkripsi di perangkat; tidak ditulis di repo/APK.
- Basic tidak masuk target pekerjaan mana pun.
- Nomor clone bolong hanya dicatat; lanjut dari tertinggi+1.
