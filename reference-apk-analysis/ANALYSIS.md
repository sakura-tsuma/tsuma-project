# Analisis Statis APK Rujukan — Tsuma Project

Tanggal analisis: 2026-12-29
File yang dianalisis: `HiggsBearBossBot_V6.2.apk`
Metode: analisis statis saja di sandbox. APK **tidak** diinstall, tidak dijalankan,
dan tidak diemulasikan. Parser Python buatan sendiri membaca struktur ZIP/APK,
`AndroidManifest.xml` biner (AXML), `resources.arsc`, tabel string/tipe/method/class
DEX, referensi bytecode DEX (string, invoke, field, konstanta), header ELF library
native, dan sertifikat penandatangan. Laporan ini merangkum temuan dengan kata-kata
sendiri; tidak menyalin kode/aset pihak lain dan tidak menampilkan rahasia apa pun.

> Catatan istilah: **Fakta** = terverifikasi langsung dari isi APK.
> **Inferensi** = kesimpulan yang sangat didukung bukti statis, tetapi perilaku
> runtime persisnya tidak bisa dipastikan tanpa menjalankan aplikasi.
> Bagian akhir laporan memuat daftar hal yang tidak bisa dipastikan.

---

## 1. Ringkasan eksekutif

APK ini adalah **bot otomasi visual Android** bernama **Higgs Bear Boss Bot**
(package `com.botandro.higgs`). Ia bukan aplikasi gimnya sendiri, melainkan
pendamping yang mengotomatiskan aplikasi lain — terutama gim slot/kasino
**Higgs Domino** dan **Bearfish Slots** (`com.neptune.bearfish`) — dengan cara:

1. **Melihat layar** lewat MediaProjection (tangkap layar) sebagai foreground service.
2. **Mengenali keadaan layar** dengan dua mesin persepsi yang berjalan offline:
   *template matching* OpenCV terhadap 165 gambar templat tombol/ikon/teks gim,
   dan OCR ML Kit untuk membaca angka/teks (mis. jumlah chip dan ID).
3. **Bertindak** lewat Accessibility Service: gestur sentuh terprogram, aksi node
   aksesibilitas, tombol global (mis. kembali), serta *paste* teks dari clipboard
   ke kolom isian aplikasi target.
4. **Mengendalikan diri** lewat overlay melayang di atas aplikasi lain, notifikasi
   foreground service dengan aksi berhenti, tab log “Win/Error”, dan pengaturan
   tersimpan lokal.

“Kepintaran” utamanya bukan kecerdasan buatan yang belajar, melainkan **mesin
keadaan (state machine) berbasis persepsi visual yang sangat spesifik domain**:
kenali tombol/ikon/angka → putuskan langkah → ketuk/tempel/tunggu → verifikasi
dari tangkapan layar berikutnya → catat hasil/error → ulangi, dengan aturan
berhenti/pindah ruangan berdasarkan ambang chip dan opsi pengguna.

Temuan yang paling penting untuk Tsuma Project:

- **Pola arsitekturnya layak dipelajari**: pemisahan tangkap layar → persepsi
  (templat + OCR) → keputusan → aksi aksesibilitas → log, ditambah checklist
  status izin, kontrol overlay, dan *kill switch* yang jelas.
- **Konteks penggunaannya berisiko**: mengotomatiskan gim slot, pembuatan akun,
  klaim bonus/spin harian, dan jawaban pertanyaan keamanan hampir pasti
  melanggar ketentuan layanan gim target dan dapat berujung pemblokiran akun,
  kehilangan chip, serta risiko perjudian. Tsuma Project sebaiknya mengambil
  pola teknisnya untuk otomasi yang sah (aplikasi sendiri, aksesibilitas yang
  sesungguhnya, atau integrasi resmi), bukan meniru fungsi curangnya.
- **Permukaan privasinya sangat sensitif**: kombinasi tangkap layar penuh +
  aksesibilitas (baca isi jendela + gestur) + overlay + clipboard adalah
  kemampuan setara “tangan dan mata” di seluruh perangkat. Yang menahan risiko
  eksfiltrasi adalah fakta bahwa aplikasi **tidak meminta izin INTERNET** —
  tetapi kemampuan lokalnya tetap harus diperlakukan sebagai izin tingkat tinggi.
- **Kualitas rekayasanya campuran**: modern di permukaan (Kotlin, Jetpack
  Compose Material 3, R8, baseline profile, OCR offline), tetapi rapuh di inti
  (koordinat dan templat terikat versi gim/resolusi, kelas logika raksasa,
  string UI hardcoded, versi tidak konsisten, target SDK lama, dan ditandatangani
  dengan **testkey Android publik** sehingga identitas penandatangannya tidak
  memberi jaminan keaslian).

---

## 2. Identitas aplikasi

| Item | Nilai (fakta) |
|---|---|
| Nama file | `HiggsBearBossBot_V6.2.apk` |
| Ukuran file | 34.175.631 byte (32,59 MiB) |
| SHA-256 | `09a47264e9603b41236d8b652c5aa8cb9610baa25446581857971beac2122dbe` |
| Label aplikasi | Higgs Bear Boss Bot |
| Package | `com.botandro.higgs` |
| versionName (manifest) | `5.5` |
| versionCode | `1` |
| Versi yang ditampilkan UI | V6.2 (string judul di DEX) |
| minSdk / targetSdk / compileSdk | 24 (Android 7.0) / 33 (Android 13) / 33 |
| ABI native | hanya `arm64-v8a` |
| Entri ZIP | 398 entri; total tak terkompresi 36.272.354 byte |
| DEX | 1 file `classes.dex` (3.240.724 byte, format 037) |
| Framework UI | Native Android + Kotlin + Jetpack Compose (Material 3) |
| Mesin persepsi | OpenCV 4 (Java/native) + ML Kit Text Recognition (OCR Latin, model terbundel) |
| Izin manifest | `FOREGROUND_SERVICE`, `SYSTEM_ALERT_WINDOW`, izin internal dynamic-receiver |
| Izin INTERNET | **tidak ada** |
| Penandatangan | Sertifikat testkey Android publik (lihat §9) |

Ketidakcocokan versi adalah temuan tersendiri: nama file dan judul UI menyebut
V6.2, manifest menyebut 5.5/1, templat Bearfish menyebut seri 2.64, teks bantuan
menyebut Bearfish V2.56 dan pembuatan akun V2.50, serta tautan unduhan gim versi
2.80. **Inferensi:** rilis didistribusikan manual di luar Play Store (tautan
MediaFire/APKPure/YouTube/Facebook di dalam aplikasi) tanpa disiplin versioning
yang ketat; pengguna sulit memastikan versi mana yang sebenarnya terpasang.

### 2.1 Komposisi ukuran

| Komponen | Ukuran | Porsi file APK |
|---|---:|---:|
| Seluruh library native (`.so`) | 30.187.104 byte | 88,3% |
| `libopencv_java4.so` | 19.205.584 byte | 56,2% |
| `libmlkit_google_ocr_pipeline.so` | 9.998.576 byte | 29,3% |
| `libc++_shared.so` | 977.256 byte | 2,9% |
| `libbotandro-lib.so` (milik aplikasi) | 5.688 byte | <0,1% |
| `classes.dex` (tak terkompresi / terkompresi) | 3.240.724 / 1.388.687 byte | 9,5% / 4,1% |
| `assets/` (hampir semua model OCR ML Kit) | 1.490.759 byte | 4,4% |
| `res/` (227 PNG + 57 XML) | 718.332 byte | 2,1% |
| `resources.arsc` | 513.336 byte | 1,5% |

Pelajaran ukurannya jelas: **biaya terbesar adalah dua mesin persepsi native**,
bukan logika aplikasi. Satu ABI saja (arm64) menahan ukuran, tetapi mengorbankan
perangkat/emulator 32-bit dan x86 — aplikasi bahkan memuat peringatan khusus
emulator 32-bit. Library native milik aplikasi sendiri sangat kecil (bagian
`.text` hanya 72 byte, menaut ke OpenCV): **inferensi** ia pada dasarnya stub
pemuatan/penautan, dan hampir semua logika hidup di Kotlin/DEX.

---

## 3. Teknologi dan struktur

### 3.1 Bukti framework

Fakta dari struktur file, metadata, dan class DEX:

- **Kotlin 1.8.0**, Gradle 7.5.1, Android Gradle Plugin 7.3.1, target bytecode
  Java 8 (dari `kotlin-tooling-metadata.json` dan `app-metadata.properties`).
- **Jetpack Compose 1.4.1 + Material 3 1.1.0**; Activity 1.7.0, Core 1.9.0,
  Lifecycle, SavedState 1.2.1, Fragment 1.3.2, Emoji2 1.3.0, ProfileInstaller
  1.3.0, Startup 1.1.1, Coroutines 1.6.4.
- **ML Kit Text Recognition 16.0.0** (Play Services ML Kit 19.0.0) dengan model
  OCR Latin terbundel di `assets/mlkit-google-ocr-models/` (detektor teks,
  pengenal baris, identifikasi skrip; berkas `.tflite`/`.fb`/`.binarypb`).
  Ini OCR **on-device/offline**, konsisten dengan tidak adanya izin INTERNET.
- **OpenCV 4** (`libopencv_java4.so`, 19,2 MB). Kelas Java OpenCV yang
  dipertahankan R8 sangat sempit: `Mat`, `Core.minMaxLoc`, `Imgproc`
  (cvtColor, matchTemplate, rectangle, resize), `Imgcodecs` (imdecode, imwrite),
  dan utilitas Bitmap↔Mat. Kesempitan ini adalah bukti kuat bahwa OpenCV dipakai
  khusus untuk **template matching + konversi warna/skala + simpan tangkapan
  debug**, bukan pemrosesan citra umum.
- Komponen Firebase yang ada hanyalah infrastruktur komponen/transport untuk
  ML Kit (bukan Analytics/Crashlytics/Auth/Firestore), plus metadata RxJava
  2.1.3 sebagai dependensi transitif lama. Tidak ada bukti Retrofit/OkHttp,
  Room, DataStore, WorkManager, iklan, billing, atau SDK analitik.
- Tidak ada bukti Flutter/React Native/Unity/Cordova/Xamarin/Godot/Cocos:
  tidak ada bundle JS, `libflutter`, `libunity`, atau aset mesin gim. Ini
  aplikasi Android native murni.

### 3.2 DEX dan obfuskasi

| Metrik DEX | Nilai |
|---|---:|
| String | 16.442 |
| Tipe | 6.683 |
| Field | 14.380 |
| Method (referensi) | 23.446 |
| Class terdefinisi | 5.841 |
| Method terdefinisi / berbadan kode | 20.668 / 19.261 |
| Total instruksi bytecode | ±728.651 |
| Class bernama pendek (≤2 karakter) | 4.345 (74,4%) |

Marker R8 di DEX menunjukkan build **release** dengan R8 3.3.83 mode
compatibility, min-api 24. Nama sumber berkas distrip menjadi `SourceFile`,
nama resource file diobfuskasi (`res/yB.png` dan sejenisnya), dan hanya
**10 class** yang mempertahankan nama package aplikasi
(`BotApplication`, tiga Activity, Accessibility Service, ScreenCaptureService,
dan inner class-nya). Sisa logika aplikasi hidup di package terobfuskasi yang
masih bisa dikelompokkan dari pola pemanggilan dan stringnya, antara lain:

| Klaster terobfuskasi | Peran yang terinferensi dari bukti |
|---|---|
| `u2` | Layar utama Compose: judul, tautan, status overlay/aksesibilitas, tombol mulai, peringatan resolusi/ABI |
| `e3` (84 class) | Layar pengaturan bertab (Game, ID, Win/Error, Security, Popup) dan kontrol Compose-nya |
| `y2` (9 class, ±12.662 instruksi) | Otak bot: state machine gim, aturan chip/ruangan, baca ID, hapus data, gestur khusus |
| `x2` (25 class) | Tangkap layar, overlay, log Win/Error, daftar ID, dialog, utilitas peluncuran aplikasi target |
| `w2` (22 class) | Mesin persepsi: template matching OpenCV, OCR ML Kit, pembersihan teks hasil OCR |
| `z2` | Pembantu gestur aksesibilitas (ketuk/geser dan variannya) |
| `a3` | Konstanta bersama, skala koordinat, tempel teks via clipboard+aksesibilitas, daftar pertanyaan keamanan |
| `b3` | Pembungkus SharedPreferences dan model pengaturan |
| `d3` | Inflater overlay dan parameter jendela overlay |
| `v2` | Skala koordinat dari resolusi referensi 1080×2400 |
| `c3` | Pemformatan angka ribuan |

Kelas terbesar yang tampak milik aplikasi adalah `y2.g` (56 method,
±5.572 instruksi) dan layar pengaturan `e3.j` (±3.517 instruksi dalam satu
klaster UI). **Inferensi:** arsitektur aslinya kemungkinan berupa beberapa
file Kotlin besar per fitur, bukan modul berlapis yang ketat; R8 mengaburkan
batasnya, tetapi konsentrasi logika pada sedikit kelas raksasa tetap terlihat.

### 3.3 Komponen Android

Fakta dari manifest (4 Activity, 5 Service, 2 Receiver, 2 Provider):

| Komponen | Exported | Peran |
|---|---|---|
| `MainActivity` | ya (launcher) | UI utama Compose; memeriksa status overlay saat resume |
| `ScreenCaptureActivity` | tidak | Activity transparan, di luar recents; meminta persetujuan MediaProjection |
| `OpenSettingActivity` | tidak | Activity transparan; membuka halaman detail aplikasi Bearfish di Pengaturan Android |
| `GoogleApiActivity` | tidak | Milik Play Services |
| `core.service.Accessibility` | ya, dilindungi `BIND_ACCESSIBILITY_SERVICE` | Accessibility Service: baca jendela, gestur, aksi global |
| `core.service.ScreenCaptureService` | tidak; `foregroundServiceType=mediaProjection` | Foreground service tangkap layar + overlay + notifikasi |
| Layanan ML Kit / DataTransport | tidak | Penemuan komponen ML Kit dan antrean telemetri transport |
| `ProfileInstallReceiver` | ya, dilindungi izin `DUMP` | Baseline profile AndroidX |
| Provider ML Kit / AndroidX Startup | tidak | Inisialisasi library |

Pola Activity transparan sekali pakai untuk meminta persetujuan tangkap layar
dan membuka Pengaturan adalah pola yang rapi: pengguna tidak “terlempar”
keluar dari alur, dan Activity utama tetap menjadi satu-satunya layar nyata.
`launchMode=singleTask` (nilai 2) pada ketiga Activity aplikasi juga mencegah
tumpukan layar duplikat saat bot berpindah-pindah aplikasi.

Konfigurasi Accessibility Service (`accessibility_service_config`):
`canRetrieveWindowContent=true`, `canPerformGestures=true`, flags `0x53`
(termasuk mengambil jendela interaktif dan melaporkan ID view), deskripsi
“Higgs Bot Accessibility Service”, tanpa pembatasan package, tanpa tipe event
atau timeout yang dinyatakan eksplisit. Artinya secara deklarasi ia adalah
layanan aksesibilitas **serbaguna**, bukan yang dibatasi ke aplikasi target.

### 3.4 Resource dan templat visual

`resources.arsc` memuat 8.213 entri resource (termasuk duplikasi lokal bahasa
untuk string library). Yang relevan:

- **165 templat PNG di `res/raw`** (±519 KB), masing-masing kecil
  (umumnya puluhan piksel). Nama kuncinya membentuk peta fitur yang sangat
  jelas, dalam tiga keluarga:
  - `bf_*` — Bearfish: tombol spin/maxbet/daily/menu/setting/service, ikon
    chip/coin/chest, kolom ID/password, varian versi (mis. seri 264, 245, 41, 45).
  - `bs_*` — varian Bearfish/Boss: lobi, shop, event, bonus, dan ikon slot
    (777, Doufu, Dragon, Eye, Fa, Jinji, Olympus, Panda).
  - tanpa prefiks — Higgs Domino: tombol slot (777, Candy, Doufu, Dragon, Eye,
    FaFaFa, Fish, Jinji, Olympus, Panda, Remi, Arowana), tombol ruangan/kamar
    (masuk, ganti, keluar, tetap, error), beli/kirim/logout, daily/bonus/scatter,
    pengali chip (x100, x500, x500K, x1B), ikon autoplay, tabel, keamanan, login ID.
- **82 drawable**, termasuk ikon vektor milik aplikasi (play, stop, check,
  close, copy, paste, up, radio, install APK, Facebook, YouTube, Telegram,
  notifikasi) dan satu gambar banner besar.
- **7 layout XML**, hampir semua templat notifikasi AndroidX; satu-satunya
  layout aplikasi adalah dialog kustom sederhana (RelativeLayout + Button).
  Ini menguatkan bahwa UI utama sepenuhnya Compose, sedangkan overlay/dialog
  memakai View klasik.
- **String resource milik aplikasi hampir tidak ada**: hanya `app_name` dan
  deskripsi aksesibilitas yang jelas milik aplikasi di antara 95 string default;
  teks UI lain hardcoded di DEX. Campuran bahasanya Indonesia–Inggris.
- Ikon launcher adaptif multi-densitas, tema `Theme.HiggsBot` dan tema
  transparan untuk Activity pembantu, palet warna templat bawaan Android Studio
  (purple/teal) yang masih tersisa di resource.

Jumlah templat adalah “basis pengetahuan” bot ini: setiap keadaan gim yang
ingin dikenali harus difoto/dipotong menjadi templat dan diberi nama. Varian
nama berversi (41/45/245/264) menunjukkan strategi menghadapi perubahan UI gim:
**tambah templat baru per versi**, bukan model yang generalisasi.


---

## 4. Fitur dan logika (“kepintarannya”)

Bagian ini menjelaskan **apa** yang dilakukan aplikasi pada tingkat pola,
bukan panduan langkah demi langkah mengoperasikan kecurangannya.

### 4.1 Peta fitur dari bukti statis

| Area | Bukti | Makna |
|---|---|---|
| Pemilihan gim/mode | Label Higgs Domino, Bearfish, Boss; daftar slot FaFaFa, Jinji, Doufu, Panda, Dragon, 777, Arowana, Eye of Fortune, Olympus; opsi Kamar5 | Satu bot melayani beberapa gim/mode dengan profil templat dan aturan berbeda |
| Aturan taruhan/ruangan | Opsi max-bet sekali, klik pengali x8/x16, tinggalkan ruangan bila chip di bawah ambang 500K/5M, status KAMAR/CHANGE/AUTO/START/NEW/FINISH | State machine punya aturan berhenti dan pindah ruangan berbasis saldo chip hasil OCR |
| Spin/bonus harian | Opsi menonaktifkan daily spin; templat daily, bonus, collect, scatter, chest, VIP | Otomasi klaim hadiah berkala dan penanganan popup bonus |
| Akun dan ID | Tab ID, daftar ID tersimpan, tempel dari clipboard, lewati ID error, buat akun, baca ID dari layar, hapus data/penyimpanan aplikasi target | Manajemen banyak akun/ID, termasuk pemulihan saat ID gagal dibaca |
| Pertanyaan keamanan | Tab Security, 12 kategori pertanyaan berbahasa Indonesia, tepat 3 pertanyaan, anjuran jawaban sama, coba lagi | Mengisi/menjawab pertanyaan keamanan akun secara terprogram |
| Popup | Tab Popup; banyak templat tombol X/OK/bonus/error | Penanganan interupsi: tutup popup, terima hadiah, abaikan tawaran |
| Log hasil | Tab Win/Error, cap waktu, salin log ke clipboard, tangkapan layar saat error | Observabilitas untuk pengguna: apa yang menang/error dan buktinya |
| Bantuan/distribusi | Tautan Facebook, YouTube, donasi Saweria, unduhan gim/XAPK/installer, video perbaikan setelan terbatas, daftar kompatibilitas emulator | Dukungan pengguna dan monetisasi donasi di luar toko aplikasi |

### 4.2 Alur pengguna yang terinferensi

1. **Layar utama sebagai pusat kendali.** Judul versi, kartu status Overlay dan
   Accessibility (dengan tombol menuju Pengaturan sistem), tombol Start,
   tautan bantuan/donasi/unduhan, dan peringatan kompatibilitas ditampilkan
   sebelum bot berjalan. Pemeriksaan status diulang saat aplikasi kembali ke
   depan (`onResume`), sehingga pengguna yang baru mengaktifkan izin langsung
   melihat status berubah.
2. **Pengaturan bertab.** Lima tab — Game, ID, Win/Error, Security, Popup —
   memisahkan pilihan gim/aturan, daftar identitas, log, jawaban keamanan, dan
   perilaku popup. Pengaturan disimpan lokal dan dibaca ulang oleh mesin bot.
3. **Pemeriksaan kesiapan.** Sebelum mulai ada pemeriksaan resolusi minimum
   720p dan deteksi ABI emulator (peringatan 32-bit terkait “CHIP ERROR”).
   Daftar perangkat yang didukung/tidak didukung dinyatakan terang-terangan
   (HP dan emulator seri 9 tertentu didukung; seri 7 tertentu tidak).
4. **Persetujuan tangkap layar.** Activity transparan meminta persetujuan
   MediaProjection sistem; hasilnya diteruskan ke foreground service.
   Kegagalan memunculkan pesan dan menghentikan alur dengan bersih.
5. **Mode berjalan.** Foreground service menampilkan notifikasi berjalan
   dengan aksi Stop dan overlay melayang di atas gim. Pengguna dapat
   menghentikan dari notifikasi/overlay tanpa kembali ke aplikasi bot.
6. **Siklus persepsi–aksi.** Layar ditangkap berkala, templat dicocokkan,
   angka/teks dibaca OCR, keadaan diputuskan, gestur/aksi aksesibilitas
   dilakukan, lalu layar berikutnya memverifikasi hasil. Error dicatat ke
   tab Win/Error; sebagian error disertai tangkapan layar tersimpan.
7. **Berhenti/keluar ruangan.** Aturan ambang chip, selesai spin/bonus, atau
   error berulang mengakhiri sesi atau memindahkan ruangan/akun sesuai opsi.

### 4.3 Mesin persepsi: templat + OCR

Dua teknik yang saling melengkapi:

- **Template matching OpenCV.** Templat PNG dari `res/raw` dimuat sekali,
  di-cache dalam Map, didekode ke grayscale, diskalakan mengikuti resolusi,
  lalu dicocokkan dengan tangkapan layar (`matchTemplate` + `minMaxLoc` untuk
  lokasi skor terbaik). Ada pembantu menggambar persegi penanda (debug visual)
  dan pesan kesalahan bila daftar templat kosong. **Inferensi:** ambang skor
  kemiripan per templat menentukan “tombol ini terlihat di posisi ini”.
  Keunggulannya: deterministik, cepat, offline, mudah ditambah. Kelemahannya:
  rapuh terhadap perubahan tema, animasi, skala, bahasa, dan versi gim —
  persis yang terlihat dari templat bervarian versi.
- **OCR ML Kit.** Potongan layar dibaca sebagai teks/angka, lalu dibersihkan
  dengan regex (huruf kecil, buang karakter pengganggu) sebelum di-parse
  menjadi bilangan (mis. chip) atau ID. Kegagalan baca menghasilkan keadaan
  error eksplisit (“CHIP ERROR”, “ERROR READ ID”) dengan opsi lewati/coba lagi,
  bukan tebakan diam-diam. Ini keputusan desain yang baik: **kegagalan
  persepsi diperlakukan sebagai keadaan kelas satu**.
- **Skala koordinat.** Ada pembantu skala dari resolusi referensi 1080×2400
  dan penjepit (clamp) koordinat ke batas layar, ditambah pengambilan ukuran
  layar nyata vs ukuran jendela saat ini (berbeda API sebelum/sesudah
  Android 11). Rotasi/perubahan konfigurasi ditangani service dengan jeda
  singkat lalu penyesuaian VirtualDisplay.

### 4.4 Mesin aksi: aksesibilitas sebagai “tangan”

- **Gestur terprogram** (`GestureDescription` + `dispatchGesture`): beberapa
  varian ketuk/geser dengan durasi bawaan sekitar 100 ms dan satu gestur
  khusus berdurasi/bertahap lebih panjang di logika gim.
- **Aksi node**: menelusuri pohon jendela aksesibilitas (termasuk jendela lain),
  membaca teks/package/batas elemen, mencari kolom yang dapat diedit dan
  elemen berfokus. Ini dipakai antara lain untuk membaca ID dan mengoperasikan
  halaman Pengaturan Android (mencari teks hapus data/penyimpanan dalam
  Bahasa Indonesia dan Inggris).
- **Tempel teks**: teks ditaruh ke clipboard lalu ditempel/diset ke kolom
  berfokus lewat aksi aksesibilitas, dengan empat tingkat pesan error tempel
  yang menyuruh memulai ulang perangkat. **Inferensi:** jalur ini dipilih
  karena mengetik karakter demi karakter ke gim berbasis canvas tidak andal.
- **Aksi global** (mis. kembali) untuk keluar dari layar/popup.
- **Peluncuran aplikasi target** lewat intent launcher package Bearfish dan
  pembukaan halaman detail aplikasi di Pengaturan bila perlu membersihkan
  data. Tidak ada bukti root, injeksi proses, hooking, atau modifikasi memori
  gim: bot bekerja **dari luar**, murni lewat mata (layar) dan tangan
  (aksesibilitas) — yang membuatnya portabel, tetapi juga terikat penuh pada
  tampilan visual gim.

### 4.5 Tangkap layar dan konkurensi

- `MediaProjection` + `VirtualDisplay` bernama “screencap” + `ImageReader`;
  frame masuk ke `LinkedBlockingQueue` dari thread khusus
  (“ImageCaptureThread”), diambil konsumen dengan polling.
- Buffer plane gambar (row stride/pixel stride) dikonversi langsung menjadi
  Mat OpenCV, menghindari salinan Bitmap yang tidak perlu di jalur panas.
- Ada batas waktu tangkap 12 detik dengan polling 100 ms yang menghasilkan
  “CAPTURE TIMEOUT” — lagi-lagi kegagalan dibuat eksplisit dan tercatat.
- Jeda antarlangkah memakai `Thread.sleep` dan Handler terjadwal; coroutine
  Kotlin tersedia untuk UI/lifecycle. **Inferensi:** inti bot adalah loop
  sinkron bergaya “tunggu–lihat–bertindak” di thread latar, bukan pipeline
  reaktif; sederhana dan mudah diramalkan, tetapi berisiko boros baterai/panas
  bila interval tangkap terlalu rapat (tidak bisa dipastikan statis).

### 4.6 Aturan keputusan yang terlihat

Tanpa membuka detail operasionalnya, pola keputusannya adalah:

- **Prioritas keadaan**: popup/error ditangani sebelum langkah utama;
  bonus/collect diklaim bila muncul; daily spin dapat dimatikan.
- **Ambang sumber daya**: saldo chip hasil OCR dibandingkan dengan ambang
  pilihan pengguna untuk tetap/keluar ruangan; taruhan dibatasi opsi max-bet
  dan pengali klik.
- **Pemulihan berjenjang**: coba lagi pertanyaan keamanan, lewati ID yang
  error, hapus data aplikasi target, buka Pengaturan, catat error dan
  tangkapan layar, berhenti dengan pesan — bukan loop tanpa akhir yang senyap.
- **Memori sesi**: log Win/Error bercap waktu, daftar ID dan statusnya,
  pengaturan per gim. Pengguna dapat menyalin log untuk dilaporkan ke
  pengembang — pola dukungan yang cerdas untuk aplikasi yang rapuh oleh
  perubahan UI pihak ketiga.

---

## 5. UI/UX

### Yang terasa pintar

- **Checklist kesiapan di muka**: status overlay dan aksesibilitas terlihat
  sebelum Start, lengkap dengan jalan pintas ke Pengaturan yang tepat.
- **Kontrol saat berjalan tidak menghalangi**: overlay kecil + notifikasi
  dengan Stop; pengguna tetap melihat gim.
- **Tab sesuai tugas**: Game/ID/Win-Error/Security/Popup mencerminkan model
  mental pengguna bot, bukan struktur teknis.
- **Kejujuran kompatibilitas**: resolusi minimum, emulator yang bekerja/tidak,
  dan peringatan ABI dinyatakan di aplikasi, mengurangi tebakan.
- **Log sebagai fitur**: tab Win/Error + salin ke clipboard + tangkapan error
  membuat kegagalan bisa didiagnosis pengguna sendiri.
- **Ikon vektor konsisten** untuk aksi utama (play/stop/copy/paste/check/close)
  dan Material 3 untuk layar utama/pengaturan.

### Yang membingungkan atau rapuh

- **Versi tidak konsisten** (V6.2 vs 5.5 vs templat 2.64 vs tautan 2.80):
  pengguna tidak punya satu kebenaran versi.
- **Bahasa campuran dan hardcoded**: Indonesia informal bercampur Inggris
  teknis, sebagian menyalahkan pengguna (“jangan mengeluh jika tidak
  berhasil”, “restart device”). Tidak ada lokalisasi resource yang berarti.
- **Ketergantungan pada video/tautan eksternal** untuk setelan terbatas dan
  unduhan: alur putus bila tautan mati atau berubah.
- **Tidak ada bukti** panduan aksesibilitas UI sendiri (label konten, ukuran
  sentuh, kontras), mode gelap yang disengaja, atau pemulihan keadaan UI
  setelah proses mati — padahal aplikasi ini bergantung pada izin khusus.
- **Overlay dan dialog sistem** memakai View klasik di luar Compose, sehingga
  konsistensi visual dan perilaku rotasi/keyboard lebih sulit dijaga.

---

## 6. Data, penyimpanan, dan jaringan

### 6.1 Penyimpanan lokal

- **SharedPreferences** bernama `com.botandro.higgsbot` adalah penyimpanan
  utama: pengaturan berupa int/long/boolean/string dan himpunan string
  (daftar ID). Kunci-kuncinya satu huruf (`a`, `b`, `c`, `d`, `i`, `j`, dan
  sejenisnya) — kemungkinan hasil obfuskasi/penyingkatan yang disengaja.
  Tidak ada bukti enkripsi (tidak ada EncryptedSharedPreferences/SQLCipher)
  atau basis data Room/SQLite milik aplikasi; string SQLite yang ada berasal
  dari library transport Google.
- **Berkas internal**: tangkapan layar debug/error disimpan sebagai PNG di
  folder internal aplikasi; ada pemakaian direktori berkas eksternal khusus
  aplikasi. Tidak ada izin penyimpanan umum, jadi berkasnya terkurung di
  sandbox aplikasi — keputusan yang benar.
- **Clipboard** dipakai dua arah: membaca teks tempelan pengguna (impor ID),
  menulis log untuk dibagikan, dan menempel ID/jawaban ke aplikasi target.
  Clipboard adalah saluran bocor klasik: aplikasi lain dapat membaca isinya
  pada kondisi tertentu, dan riwayat clipboard dapat menyimpannya.

### 6.2 Jaringan

Fakta terpenting: **tidak ada izin INTERNET dan tidak ada ACCESS_NETWORK_STATE**.
Konsekuensinya:

- Bot tidak dapat menghubungi server lisensi, analitik, atau kendali jarak
  jauh dari prosesnya sendiri. Tidak ditemukan bukti lisensi/aktivasi,
  akun server, atau telemetri aplikasi.
- Kode HTTP yang ada berasal dari library DataTransport Google (antrean
  telemetri ML Kit/Play Services) dan pembantu tautan; tanpa izin INTERNET
  kode itu tidak dapat mengirim apa pun dari aplikasi ini.
- Domain yang terlihat hanyalah tautan keluar yang dibuka di browser/aplikasi
  lain: Facebook, YouTube, Saweria (donasi), MediaFire (unduhan gim/installer),
  dan APKPure (halaman Bearfish), selain domain dokumentasi library.
  Membuka tautan menyerahkan pengguna ke aplikasi lain; keamanan unduhan
  berikutnya berada di luar kendali APK ini.
- Model OCR terbundel membuat persepsi sepenuhnya offline — privasi lebih
  baik dan tidak ada biaya server, dengan harga ukuran APK dan model yang
  tidak bisa diperbarui tanpa rilis baru.

### 6.3 Permission dan akses khusus

| Akses | Jenis | Alasan yang terlihat | Risiko |
|---|---|---|---|
| `SYSTEM_ALERT_WINDOW` | Izin khusus overlay | Kontrol melayang di atas gim | Menipu tampilan aplikasi lain bila disalahgunakan |
| Accessibility Service | Akses khusus pengguna | Baca jendela, gestur, aksi global, tempel teks | Setara mengendalikan perangkat; membaca teks aplikasi lain |
| MediaProjection | Persetujuan per sesi sistem | Tangkap layar untuk persepsi | Melihat seluruh layar, termasuk notifikasi/OTP yang muncul |
| `FOREGROUND_SERVICE` (tipe mediaProjection) | Izin manifest | Bot tetap berjalan dengan notifikasi | Proses latar persisten selama sesi |
| Clipboard | Tanpa izin khusus | Impor ID, ekspor log, tempel jawaban | Kebocoran ID/jawaban/log ke aplikasi lain |
| Notifikasi | Tanpa `POST_NOTIFICATIONS` di manifest | Notifikasi foreground service | Di Android 13+, visibilitas notifikasi bisa terbatas tanpa izin runtime |

Tidak diminta: kamera, mikrofon, lokasi, kontak, SMS, telepon, penyimpanan
umum, `QUERY_ALL_PACKAGES`, boot receiver, wake lock, atau abaikan optimasi
baterai. Daftar ini **jauh lebih ramping** daripada bot sejenis pada umumnya —
bukti bahwa pengembang memahami prinsip izin minimum untuk arsitektur
mata-tangan ini, walaupun tiga akses khusus di atas tetap sangat berkuasa.

---

## 7. Keamanan, privasi, dan risiko penyalahgunaan

### 7.1 Fakta keamanan yang terverifikasi

- **Ditandatangani testkey Android publik.** Sertifikat `META-INF/TESTKEY.RSA`:
  subjek/issuer “Android” (Mountain View), serial `936EACBE07F201DF`, RSA
  2048-bit eksponen 3, tanda tangan sertifikat SHA1withRSA, berlaku
  2008–2035, SHA-256 fingerprint
  `A4:0D:A8:0A:59:D1:70:CA:A9:50:CF:15:C1:8C:45:4D:47:A3:9B:26:98:9D:8B:64:0E:CD:74:5B:A7:1B:F5:DC`.
  Kunci privat testkey AOSP bersifat publik, sehingga **siapa pun dapat
  menandatangani APK lain yang oleh Android dianggap berasal dari penandatangan
  yang sama**. Ada skema tanda tangan JAR v1 dan blok v2, tetapi identitasnya
  tidak membuktikan keaslian pengembang. Distribusi lewat tautan file membuat
  risiko APK palsu/bermuatan tambahan nyata.
- **Komponen terekspos terbatas dan masuk akal**: launcher, Accessibility
  Service yang dilindungi izin sistem, dan receiver profile installer yang
  dilindungi `DUMP`. Service tangkap layar dan provider tidak diekspor.
- **`allowBackup=true`** dengan aturan backup/ekstraksi data yang pada
  dasarnya kosong (bawaan). Pengaturan dan daftar ID di SharedPreferences
  berpotensi ikut tercadangkan/dipindahkan perangkat.
- **Tidak debuggable** secara deklarasi, tidak ada konfigurasi cleartext
  khusus, dan target SDK 33 membuat cleartext mati secara bawaan — tetapi
  aplikasi memang tidak berjejaring.
- **Obfuskasi R8** menaikkan biaya membaca logika, tetapi string UI, nama
  templat, package target, dan tautan tetap terbaca; obfuskasi di sini adalah
  pengaburan, bukan perlindungan rahasia. Tidak ditemukan bukti penyematan
  kunci API/token di metadata manifest; string mirip rahasia yang terdeteksi
  berasal dari kata kunci library. Itu bukan jaminan tidak ada rahasia
  terenkripsi/terobfuskasi di DEX.
- **Tidak ada bukti** root, hooking (Frida/Xposed), injeksi, pembobolan
  lisensi, atau anti-cheat bypass. Kata emulator yang ada berkaitan dengan
  peringatan kompatibilitas ABI, bukan penyamaran emulator.

### 7.2 Risiko privasi bagi pengguna

Kombinasi tangkap layar penuh + baca jendela aksesibilitas + gestur + overlay +
clipboard berarti, selama aktif, aplikasi secara teknis dapat melihat dan
menyentuh hampir semua yang tampil di perangkat — termasuk pesan, OTP, dan
kolom sandi yang kebetulan muncul — serta menempelkan ID/jawaban keamanan ke
aplikasi lain. Tidak adanya INTERNET sangat mengurangi risiko pengiriman data
keluar oleh APK ini sendiri, tetapi tidak menghapus risiko:

- tangkapan layar error yang tersimpan lokal dapat memuat data sensitif;
- ID dan jawaban keamanan yang tersimpan tanpa enkripsi dapat terbaca bila
  perangkat dicadangkan, di-root, atau APK diganti versi palsu bertestkey sama;
- clipboard dapat dibaca/disimpan aplikasi lain;
- tautan unduhan eksternal dapat mengarahkan pengguna ke berkas yang tidak
  terverifikasi;
- pembaruan manual tanpa tanda tangan pengembang yang khas membuat pengguna
  tidak bisa membedakan rilis asli dan tiruan.

### 7.3 Risiko aturan layanan dan perjudian

Secara faktual aplikasi ini mengotomatiskan permainan slot, pengumpulan
bonus/spin, perpindahan ruangan berdasarkan chip, pembuatan akun, dan
pengisian pertanyaan keamanan. Perilaku seperti itu pada umumnya melanggar
ketentuan layanan gim dan dapat menyebabkan pembatasan/pemblokiran akun serta
kehilangan chip/saldo. Otomasi juga dapat mempercepat kerugian perjudian
karena sesi berjalan tanpa jeda manusia. Laporan ini tidak memberi panduan
mengoperasikan atau menyembunyikan otomasi tersebut; untuk Tsuma Project,
jalur yang sah adalah memakai pola teknisnya pada aplikasi milik sendiri,
fitur aksesibilitas yang sesungguhnya, pengujian UI, atau integrasi yang
diizinkan penyedia layanan.

---

## 8. Kualitas, performa, dan keberlanjutan

### Kekuatan

- R8 release, penyusutan resource, baseline profile, dan `extractNativeLibs=false`
  menunjukkan perhatian pada ukuran dan waktu mulai.
- OCR offline terbundel dan template matching grayscale ter-cache adalah
  pilihan persepsi yang hemat jaringan dan deterministik.
- Frame tangkap layar memakai antrean thread khusus dan konversi buffer
  langsung ke Mat; kegagalan tangkap/OCR/tempel dibuat eksplisit.
- Izin ramping, komponen tidak diekspor secara bawaan, dan Activity pembantu
  transparan adalah praktik Android yang benar.
- Log Win/Error + tangkapan error + salin log adalah observabilitas yang
  sangat membantu untuk produk yang bergantung pada UI pihak ketiga.

### Kelemahan

- **Kerapuhan templat/koordinat**: 165 templat bervarian versi dan skala dari
  1080×2400 akan patah setiap gim mengubah tema, animasi, bahasa, atau tata
  letak. Biaya pemeliharaan tumbuh linear dengan jumlah gim × versi × resolusi.
- **Kelas raksasa dan string hardcoded**: logika gim, UI pengaturan, dan layar
  utama terkonsentrasi; teks tidak di resource sehingga sulit dilokalkan,
  diuji, dan diaudit.
- **Satu ABI, target lama**: hanya arm64; target SDK 33 dan library 2023-an
  (Compose 1.4.1, Kotlin 1.8, AGP 7.3.1) tertinggal dari kebijakan foreground
  service, MediaProjection, notifikasi, dan aksesibilitas Android terbaru.
- **Ukuran native dominan**: OpenCV penuh dan pipeline OCR membuat APK
  32,59 MiB untuk logika aplikasi yang kecil; tidak ada split ABI/modul
  unduhan sesuai kebutuhan yang terlihat.
- **Baterai/panas tidak terukur statis**, tetapi tangkap layar + OpenCV + OCR
  berkala pada dasarnya adalah beban berkelanjutan; polling dan sleep manual
  perlu pengukuran runtime untuk dinilai.
- **Versioning dan tanda tangan lemah** (lihat §2 dan §7) merusak kepercayaan
  rilis dan jalur pembaruan.
- **Pengujian tidak terlihat dari APK**: tidak ada bukti instrumentasi, dan
  daftar kompatibilitas manual (emulator/HP tertentu) menyiratkan pengujian
  perangkat yang sempit.

---

## 9. Sertifikat dan integritas paket

| Item | Nilai |
|---|---|
| Berkas tanda tangan JAR | `META-INF/TESTKEY.SF`, `META-INF/TESTKEY.RSA`, `META-INF/MANIFEST.MF` |
| Blok penandatangan APK | Ada; ID skema v2 `0x7109871a` dan satu blok lain `0x42726577` |
| Subjek/issuer | C=US, ST=California, L=Mountain View, O=Android, OU=Android, CN=Android, android@android.com |
| Serial | `936EACBE07F201DF` |
| Kunci | RSA 2048-bit, eksponen 3 |
| Algoritma tanda tangan sertifikat | SHA1withRSA |
| Masa berlaku | 29 Feb 2008 – 17 Jul 2035 |
| SHA-256 fingerprint | `A4:0D:A8:0A:59:D1:70:CA:A9:50:CF:15:C1:8C:45:4D:47:A3:9B:26:98:9D:8B:64:0E:CD:74:5B:A7:1B:F5:DC` |
| Cap waktu entri ZIP | Dinormalisasi ke 1981-01-01 (bawaan build deterministik) |

Kesimpulan: paket utuh secara format dan konsisten dengan build Gradle/R8,
tetapi **identitas penandatangannya adalah testkey publik**, bukan kunci rilis
pengembang. Untuk Tsuma Project, ini adalah contoh yang harus dihindari:
gunakan kunci rilis sendiri yang dijaga, skema tanda tangan modern, dan
versionCode yang naik monoton.


---

## 10. Sintesis untuk Tsuma Project

### 10.1 Yang layak diadopsi

1. **Pipeline mata–otak–tangan yang terpisah tegas**
   Tangkap layar → persepsi → keputusan → aksi → verifikasi. Setiap tahap
   dapat diuji sendiri dengan tangkapan layar rekaman, tanpa perangkat hidup.
2. **Dua persepsi yang saling menambal**
   Template matching untuk ikon/tombol yang bentuknya tetap; OCR untuk
   angka/teks yang berubah. Kegagalan keduanya menjadi keadaan error
   eksplisit, bukan tebakan.
3. **Checklist kesiapan dan status izin yang hidup**
   Tampilkan status overlay/aksesibilitas/tangkap layar sebelum mulai dan
   perbarui saat pengguna kembali dari Pengaturan.
4. **Kontrol berjalan yang tidak menghalangi + kill switch ganda**
   Overlay kecil dan notifikasi foreground service, keduanya bisa menghentikan.
5. **Log kejadian sebagai fitur produk**
   Tab log bercap waktu, kategori hasil/error, salin/bagikan log, dan bukti
   tangkapan layar yang dibatasi serta disensor.
6. **Offline-first dan izin minimum**
   Persepsi on-device, tanpa INTERNET bila tidak perlu, komponen tidak
   diekspor, berkas di sandbox aplikasi.
7. **Aturan berhenti yang dinyatakan pengguna**
   Ambang sumber daya, batas percobaan, dan pemulihan berjenjang mencegah
   loop tanpa akhir.
8. **Kejujuran kompatibilitas**
   Nyatakan resolusi/ABI/versi yang didukung dan periksa di awal, bukan
   gagal misterius di tengah sesi.

### 10.2 Yang perlu dimodifikasi bila diadopsi

| Pola APK rujukan | Modifikasi untuk Tsuma |
|---|---|
| Templat PNG lepas bervarian versi | Registri templat berversi dengan metadata: target, versi UI, resolusi referensi, ambang skor, tanggal uji, tangkapan contoh; uji regresi otomatis per templat |
| Koordinat skala 1080×2400 | Koordinat relatif terhadap jangkar visual (hasil template matching), bukan piksel absolut; dukung rotasi dan multi-jendela sejak awal |
| Kelas logika raksasa | Modul per tahap pipeline + state machine eksplisit (keadaan, transisi, timeout, aksi) yang dapat divisualkan dan diuji |
| SharedPreferences kunci satu huruf tanpa enkripsi | Penyimpanan bertipe (DataStore/Room) dengan skema dan migrasi; enkripsi untuk identitas/jawaban; aturan backup yang disengaja |
| String UI hardcoded campuran bahasa | String resource, satu bahasa utama yang konsisten, pesan error yang membantu bukan menyalahkan |
| Loop sleep/polling manual | Penjadwalan berbasis frame/event dengan batas laju, backoff, dan pengukuran baterai/panas |
| OpenCV penuh + OCR terbundel untuk semua | Anggaran ukuran: ABI split, modul unduhan sesuai kebutuhan, pertimbangkan model OCR sistem/ML Kit unduhan, dan pangkas OpenCV ke modul yang dipakai |
| Tautan unduhan/donasi eksternal | Pembaruan bertanda tangan dari kanal resmi, catatan rilis, dan verifikasi versi |
| Aksesibilitas serbaguna tanpa batas package | Batasi package/jendela seminimal mungkin, jelaskan tujuan secara jujur, dan minta persetujuan yang spesifik |
| Tangkapan error tersimpan apa adanya | Redaksi/blur area sensitif, retensi terbatas, hapus otomatis, persetujuan sebelum dibagikan |

### 10.3 Yang sebaiknya dihindari

- Mengotomatiskan gim/judi, pembuatan akun massal, klaim bonus, atau jawaban
  pertanyaan keamanan pihak lain; jangan meniru fungsi curangnya.
- Menandatangani rilis dengan testkey/debug key atau kunci bersama.
- VersionName/versionCode yang tidak naik dan tidak cocok dengan UI.
- Menyimpan ID, kata sandi, atau jawaban keamanan dalam teks biasa, clipboard
  berkepanjangan, atau cadangan tanpa enkripsi.
- Meminta aksesibilitas + tangkap layar + overlay tanpa penjelasan privasi
  yang sangat jelas dan pembatasan ruang lingkup.
- Mengandalkan templat/koordinat tanpa uji regresi dan rencana saat UI target
  berubah.
- Mendistribusikan APK lewat tautan file tanpa tanda tangan pengembang yang
  dapat diverifikasi dan tanpa kanal pembaruan yang aman.
- Target SDK dan library yang tertinggal bertahun-tahun, terutama untuk
  fitur yang diatur ketat Android (foreground service, MediaProjection,
  aksesibilitas, notifikasi).

### 10.4 Rancangan awal yang disarankan

Arsitektur sah yang mengambil “kepintaran” pola ini tanpa meniru penyalahgunaannya:

```text
[Checklist izin] -> [Sesi otomasi yang disetujui pengguna]
                         |
                 [Tangkap layar / API resmi]
                         |
              [Persepsi: templat + OCR + node UI]
                         |
              [State machine + aturan berhenti]
                         |
              [Aksi: aksesibilitas / API resmi]
                         |
              [Verifikasi layar berikutnya]
                         |
              [Log terstruktur + bukti tersensor]
```

Prioritas pembangunan:

1. **Fondasi kepercayaan**: kunci rilis sendiri, versioning disiplin, target
   SDK terkini, penjelasan privasi, pembatasan package, kill switch.
2. **Pipeline persepsi yang dapat diuji**: registri templat berversi, OCR
   dengan pembersihan dan validasi angka, dataset tangkapan uji, ambang skor
   terukur (presisi/recall per templat).
3. **State machine eksplisit**: keadaan, transisi, timeout, percobaan ulang,
   aturan berhenti; tidak ada loop tidur tersembunyi di kelas raksasa.
4. **UX kendali**: checklist status, overlay ringkas, notifikasi berjalan,
   tab log, salin laporan error tersensor.
5. **Penyimpanan aman**: skema bertipe, enkripsi data sensitif, backup
   disengaja, retensi tangkapan terbatas.
6. **Efisiensi**: anggaran ukuran APK, split ABI, batas laju frame, ukur
   baterai/panas/memori di perangkat kelas bawah dan emulator.
7. **Kompatibilitas teruji**: matriks resolusi/ABI/versi Android yang
   diotomatiskan sebagian, bukan daftar manual di teks UI.

---

## 11. Batasan analisis dan hal yang tidak bisa dipastikan

Analisis statis tidak dapat memastikan:

- perilaku runtime persis: urutan transisi state machine, interval tangkap,
  ambang skor template matching, dan durasi gestur di setiap keadaan;
- akurasi OCR/template pada perangkat, resolusi, bahasa, dan versi gim nyata;
- tampilan persis overlay, tab Popup, dan setiap dialog (tidak dijalankan);
- apakah daftar ID/jawaban keamanan selalu tersimpan apa adanya atau ada
  pengaburan tambahan di jalur tertentu;
- apakah ada perilaku yang hanya muncul pada tanggal/keadaan tertentu,
  atau kode mati yang tidak pernah terjangkau;
- isi dan keamanan berkas eksternal yang ditautkan aplikasi;
- kepatuhan hukum/ketentuan layanan untuk setiap yurisdiksi dan versi gim;
- performa baterai, panas, dan memori saat berjalan lama.

Obfuskasi R8 juga berarti nama kelas/method aplikasi sebagian besar hilang;
pengelompokan klaster pada laporan ini adalah inferensi dari string, API yang
dipanggil, konstanta, dan graf pemanggilan — bukan nama asli pengembang.

---

## 12. Lampiran: bukti ringkas

- Package/label/versi/SDK/izin/komponen: `AndroidManifest.xml` biner.
- Label dan konfigurasi aksesibilitas: `resources.arsc`
  (`app_name`, `description_accessibility`, `accessibility_service_config`).
- Templat: 165 kunci `res/raw` keluarga `bf_*`, `bs_*`, dan tanpa prefiks.
- Mesin persepsi: kelas OpenCV yang dipertahankan, model OCR di `assets/`,
  pemanggilan `matchTemplate`/`minMaxLoc`/TextRecognizer dari klaster `w2`.
- Aksi: pemanggilan `dispatchGesture`, `performGlobalAction`, penelusuran
  `AccessibilityNodeInfo`, clipboard paste dari klaster `z2`/`a3`/`y2`.
- Tangkap layar: MediaProjection/VirtualDisplay/ImageReader dan antrean frame
  dari klaster `x2`; timeout tangkap 12 detik dari klaster `w2`.
- Penyimpanan: SharedPreferences `com.botandro.higgsbot` dari
  `BotApplication` dan klaster `b3`/`x2`.
- Jaringan: tidak ada izin INTERNET; domain hanya tautan keluar dan library.
- Build: metadata Kotlin/Gradle/AGP, file versi AndroidX/ML Kit, marker R8.
- Integritas: SHA-256 file dan sertifikat testkey pada §2 dan §9.
