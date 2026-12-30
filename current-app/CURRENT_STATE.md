# Keadaan Tsuma Project Saat Ini — Analisis Statis `Tsuma.apk`

Tanggal analisis: 2026-12-29
File yang dianalisis: `Tsuma.apk` milik user (hanya APK yang tersedia, tidak ada source code)
Metode: analisis statis saja di sandbox. APK **tidak** diinstall, tidak dijalankan,
dan tidak diemulasikan. Parser membaca struktur ZIP/APK, `AndroidManifest.xml`
biner, `resources.arsc`, tabel dan referensi bytecode DEX (class, method, field,
string, invoke, konstanta), serta sertifikat penandatangan. File asli tidak diubah.

> **Fakta** = terverifikasi langsung dari isi APK.
> **Inferensi** = kesimpulan yang sangat didukung bukti statis, tetapi perilaku
> runtime persisnya tidak bisa dipastikan tanpa menjalankan aplikasi.
> Laporan rujukan pembanding: `../reference-apk-analysis/ANALYSIS.md`
> (HiggsBearBossBot V6.2).

---

## 1. Ringkasan eksekutif

`Tsuma.apk` adalah aplikasi Android **Tsuma** versi **1.2** (`id.tsuma.assistant`),
asisten pendamping berbahasa Indonesia–Jepang dengan panel melayang (overlay) dan
Accessibility Service. Ini **bukan kerangka kosong**: secara struktur aplikasinya
sudah jadi dan cukup matang untuk satu pekerjaan utama.

- **Pekerjaan 1 sudah terimplementasi penuh secara struktur**: menambah clone
  VMOSCloud bernomor di aplikasi Clone App (`com.pengyou.cloneapp`), otomatis
  sampai nomor 40 atau manual dalam rentang pilihan user, dengan verifikasi
  sebelum dan sesudah, Pause/Berhenti, pemulihan saat macet, dan keadaan mesin
  yang disimpan agar bisa dilanjutkan setelah Accessibility terhubung lagi.
- **Persepsinya bukan tangkap layar**, melainkan pohon node aksesibilitas:
  membaca teks/content-description label clone, mengenali tombol dari teks
  Indonesia/Inggris, dan memakai heuristik geometri (posisi/ukuran elemen yang
  bisa diklik) untuk tombol “+” yang tidak berlabel. Tidak ada MediaProjection,
  OpenCV, OCR, atau template gambar sama sekali — APK-nya hanya **121 KiB**,
  berbanding 32,59 MiB pada APK rujukan.
- **UI-nya lengkap**: sambutan 4 langkah, 4 tab (Pekerjaan, Clone, Catatan,
  Riwayat), halaman Pekerjaan 1, pengaturan (tema siang/malam, romaji/arti,
  kata-kata, panel, aksesibilitas, log, tentang), catatan titipan, riwayat,
  log yang bisa disalin, animasi sakura, dan ±70 kutipan Jepang–romaji–arti.
- **Yang masih placeholder hanya Pekerjaan 2**: kartunya ada di halaman
  Pekerjaan dan panel, tetapi isinya secara eksplisit “nanti anata tentukan
  (belum aktif)” dan ketukannya hanya menampilkan pesan itu.
- **Offline dan ramping izin**: tidak ada izin INTERNET, tidak ada jaringan,
  tidak ada library pihak ketiga sama sekali (Java murni + View programatik,
  tanpa AndroidX/Kotlin/Compose). Akses kuasanya adalah overlay +
  Accessibility Service + foreground service panel.
- **Kelemahan terbesar untuk dilanjutkan**: (1) hanya ada APK, tidak ada source
  code, build file, tes, atau keystore; APK ditandatangani **Android Debug key**,
  sehingga build hasil rekonstruksi tidak akan bisa menimpa instalasi yang ada
  tanpa uninstall (data lokal hilang) kecuali keystore debug aslinya ditemukan;
  (2) tiga class raksasa memuat hampir semua logika; (3) persepsi terikat teks
  dan geometri UI Clone App versi tertentu; (4) Accessibility Service-nya
  dinyatakan sangat luas (semua tipe event, tanpa batas package).

Kesimpulan jalur lanjut: **rekonstruksi setia dulu** menjadi proyek source code
dengan nama file/class/package/kunci penyimpanan yang sama persis, buktikan
paritas perilakunya, baru perbaiki dan tambah fitur. Jangan menulis ulang dari
nol dan jangan langsung menambah Pekerjaan 2 di atas APK tanpa source.

---

## 2. Identitas dan komposisi

| Item | Nilai (fakta) |
|---|---|
| Nama file | `Tsuma.apk` |
| Ukuran | 123.645 byte (120,7 KiB) |
| SHA-256 | `3d322dd3d98dde17f0633c8d7aa7d17e3bb91342a49b1e170b54d3d9b796ae40` |
| Label aplikasi | Tsuma |
| Package | `id.tsuma.assistant` |
| versionName / versionCode | `1.2` / `3` |
| minSdk / targetSdk / compileSdk | 26 (Android 8.0) / 34 (Android 14) / 34 |
| Entri ZIP | 10 entri; total tak terkompresi 183.479 byte |
| DEX | 1 file `classes.dex`, 118.024 byte, format 038 |
| Native library / assets | tidak ada / tidak ada |
| Framework | Android native, **Java**, UI View programatik (tanpa layout XML) |
| Library pihak ketiga | tidak terdeteksi sama sekali |
| Izin INTERNET | **tidak ada** |
| Penandatangan | Android Debug key (lihat §8) |

Komposisi ukuran didominasi dua hal: `classes.dex` (118 KB tak terkompresi,
53 KB terkompresi — seluruh logika + teks UI + kutipan) dan dua PNG ikon
launcher 512×512 (±55 KB tak terkompresi, disimpan tanpa kompresi ZIP).
`resources.arsc` hanya 1.840 byte dengan **8 entri resource** (2 string,
2 drawable ikon, 1 mipmap adaptif, 1 warna latar ikon, 1 style `TsumaTheme`,
1 XML konfigurasi aksesibilitas). Hampir semua teks UI hardcoded di DEX,
bukan di string resource — sama seperti APK rujukan, tetapi di sini bahasanya
konsisten dan disengaja sebagai suara karakter Tsuma.

Marker D8 di DEX menunjukkan compilation-mode **debug**, min-api 26,
D8 8.2.2-dev. Nama class/method/field **tidak diobfuskasi** — ini kabar baik
besar untuk rekonstruksi: struktur aslinya terbaca hampir apa adanya.

### 2.1 Peta source yang terlihat dari APK

Sembilan berkas Java asal, 12 class nyata, ditambah 66 class lambda sintetis D8.
Total 499 method terdefinisi, ±20.770 instruksi bytecode.

| Berkas asal | Class | Instruksi | Peran |
|---|---|---:|---|
| `MainActivity.java` | `MainActivity` (+2 inner) | 8.162 | Seluruh UI utama: sambutan, tab, Pekerjaan 1, pengaturan, log |
| `TsumaService.java` | `TsumaService` | 5.002 | Mesin otomasi: Accessibility Service + state machine Pekerjaan 1 |
| `Overlay.java` | `Overlay` (+2 inner) | 3.440 | Panel melayang: mode bola/menu/berjalan/menunggu/selesai, drag |
| `Quotes.java` | `Quotes` | 743 | Data ±70 kutipan (Jepang, romaji, arti Indonesia) |
| `CloneLogic.java` | `CloneLogic` | 723 | Logika murni nomor clone: parse, validasi manual, teks rentang |
| `Store.java` | `Store` | 507 | SharedPreferences: pengaturan, log, riwayat, daftar string |
| `SakuraView.java` | `SakuraView` | 364 | Animasi kelopak sakura (Canvas + Paint + Path) |
| `PanelService.java` | `PanelService` | 183 | Foreground service pemilik panel + notifikasi |

Konsentrasinya jelas: `MainActivity` (64 method non-lambda; `renderWelcome`
1.202 instruksi, `renderJob1` 867), `Overlay.build()` (1.324 instruksi dalam
satu method), dan `TsumaService` (63 method; `stageDecide` 585 instruksi)
adalah tiga titik berat. `CloneLogic` dan `Store` sebaliknya kecil, terpisah
rapi, dan mudah diuji — fondasi yang sehat untuk dilanjutkan.

---

## 3. Komponen, izin, dan akses khusus

Fakta dari manifest: 1 Activity, 2 Service, 0 Receiver, 0 Provider,
dan satu `<queries>` yang hanya menyebut package Clone App.

| Komponen | Exported | Peran |
|---|---|---|
| `.MainActivity` | ya (launcher, `singleTop`) | Satu-satunya layar; menangani intent `screen` untuk membuka halaman tertentu |
| `.PanelService` | tidak; foreground service tipe `specialUse` | Memiliki overlay, notifikasi “Tsuma 妻 — Aku menemanimu, anata.”, `START_STICKY` |
| `.TsumaService` | ya, dilindungi `BIND_ACCESSIBILITY_SERVICE` | Accessibility Service: baca node, gestur, aksi global |

Izin manifest hanya tiga: `FOREGROUND_SERVICE`,
`FOREGROUND_SERVICE_SPECIAL_USE` (dengan property subtype berbahasa Inggris
“Floating wife assistant panel for the user”), dan `SYSTEM_ALERT_WINDOW`.
Atribut aplikasi: `allowBackup=false`, `usesCleartextTraffic=false` —
dua-duanya pilihan yang benar dan lebih ketat dari APK rujukan.

Konfigurasi Accessibility Service: `canRetrieveWindowContent=true`,
`canPerformGestures=true`, semua tipe event (`0xffffffff`), flags `0x50`
(melaporkan ID view + mengambil jendela interaktif), timeout notifikasi 100 ms,
deskripsi jujur yang menyebut membuka aplikasi, menekan tombol, dan
Pekerjaan 1. **Tidak ada** batasan `packageNames`, tidak ada
`canTakeScreenshot`, dan tidak ada permintaan filter key event. Artinya secara
deklarasi layanan ini bisa membaca jendela aplikasi mana pun — lebih luas dari
yang dibutuhkan Pekerjaan 1, walaupun kode yang terlihat hanya bertindak pada
Clone App, dialog izin sistem, dan deteksi aplikasi sendiri di depan.

Yang tidak diminta: INTERNET, kamera, mikrofon, lokasi, kontak, SMS,
penyimpanan, `QUERY_ALL_PACKAGES`, boot receiver, wake lock, dan juga
`POST_NOTIFICATIONS`. Ketiadaan yang terakhir berarti di Android 13+ visibilitas
notifikasi panel bergantung pada izin notifikasi yang mungkin belum diberikan;
notifikasinya sendiri juga **tanpa PendingIntent dan tanpa aksi** (tidak bisa
diketuk untuk membuka aplikasi, tidak ada tombol Berhenti di notifikasi) —
celah nyata dibanding APK rujukan.

---

## 4. UI dan pengalaman pengguna

Semua layar dibangun programatik dengan LinearLayout/ScrollView/TextView/
Button/EditText, palet dua tema (siang krem sakura, malam ungu plum), bola
“妻” sebagai identitas visual, dan animasi sakura. Tidak ada layout XML,
tidak ada Compose, tidak ada AndroidX.

- **Sambutan 4 langkah** (`renderWelcome`): sapaan + kutipan berganti,
  pilihan bahasa (tampilkan romaji/arti), penjelasan kemampuan + Pekerjaan 1,
  lalu checklist izin berurutan — panel melayang dulu, kemudian
  Aksesibilitas — dengan tanda ✓ untuk yang sudah aktif dan tombol langsung
  ke Pengaturan sistem yang tepat. Ada “Lewati”, indikator langkah, dan
  sambutan bisa dibuka lagi dari pengaturan/panel.
- **Tab Pekerjaan**: sapaan menurut waktu (pagi/siang/sore/malam, tiga bahasa),
  kutipan yang berganti tiap 1 menit selama halaman terbuka, kartu Pekerjaan 1,
  dan kartu Pekerjaan 2 yang masih placeholder.
- **Tab Clone**: catatan hasil pemeriksaan terakhir — clone basic ada/tidak,
  rentang nomor yang sudah ada (termasuk menyebut nomor kosong), berikutnya,
  waktu periksa — plus tombol periksa ulang (mode verifikasi saja).
- **Tab Catatan**: titip catatan/pengingat, daftar, hapus per catatan,
  tersimpan lokal.
- **Tab Riwayat**: riwayat pekerjaan dengan filter Semua/Pekerjaan 1/
  Pekerjaan 2, akses ke log, salin log.
- **Halaman Pekerjaan 1**: keadaan clone saat ini, pilihan Otomatis 1–40 atau
  Manual (kolom angka mulai/sampai dengan tombol −/+ dan validasi yang
  menolak angka tidak masuk akal sambil menyarankan angka yang benar),
  tombol Mulai, status terakhir, Pause/Berhenti saat berjalan, log kecil.
- **Pengaturan**: tema, bahasa (romaji/arti), ganti kata-kata, panel melayang,
  Aksesibilitas, sambutan ulang, log + salin log, tentang/versi (membaca
  versionName asli dari PackageManager, dengan cadangan “1.2”).
- **Panel melayang** (`Overlay`): lima mode — bola kecil 妻 (52dp), menu
  (Pekerjaan 1, Pekerjaan 2, buka Tsuma, sembunyikan, sambutan ulang, status),
  berjalan (status + log kecil 4 baris + Pause/Berhenti), menunggu keputusan
  user (pesan + saran + isian manual koreksi + periksa ulang), dan selesai/
  berhenti (status + Oke). Panel bisa digeser (posisi disimpan), mengecil,
  menyembunyikan diri saat aplikasi Tsuma sendiri di depan, dan **menyingkir
  dari titik ketuk** sebelum gestur otomasi dikirim agar tidak menghalangi
  tombol target — detail yang sangat pintar dan tidak ada di APK rujukan.
  Lebar mode ±52/304/344dp, jendela `TYPE_APPLICATION_OVERLAY` (2038),
  pemeriksaan izin overlay ganda (`canDrawOverlays` + AppOps).

Kualitas UX-nya di atas APK rujukan dalam konsistensi bahasa, checklist izin,
dan kejujuran status. Kelemahannya: teks hardcoded (sulit dilokalkan/diaudit),
tidak ada bukti label aksesibilitas UI yang menyeluruh (sebagian
contentDescription ada), dan klaim sambutan “menyesuaikan cepat atau lambatnya
untukmu” belum punya pengaturan kecepatan yang terlihat — tidak ada kunci
pengaturan speed/delay di DEX; yang ada hanya jeda tetap mesin.

---

## 5. Logika Pekerjaan 1 (“kepintaran” yang sudah jadi)

Mesinnya adalah **state machine eksplisit** di `TsumaService`, digerakkan
Handler thread utama dengan tick berkala (dasar 700 ms, jeda khusus
120–900 ms untuk event/pemulihan/lanjut). Tahap-tahapnya bernama jelas:
`diam → buka-clone → pindai → putuskan → plus-biru → pilih-app → ubah-nama →
klon → verifikasi-baru → kembali-atas(-pindai) → putuskan …`, dengan tahap
`tunggu` saat butuh keputusan user. Setiap tahap punya deadline
(`stageDeadline`, diisi ulang per tahap); melewati deadline memicu pemulihan
(`recover`: aksi global kembali, buka ulang Clone App, catat “Pemulihan ke-N”)
alih-alih berhenti senyap. Keadaan mesin (aktif, pause, tahap, mode manual,
rentang, verify-only) disimpan ke SharedPreferences dan dipulihkan saat
Accessibility terhubung lagi, dilanjutkan dari verifikasi.

Persepsi dan keputusannya, pada tingkat pola:

1. **Baca keadaan**: menelusuri pohon node jendela aktif (dibatasi kedalaman
   40 dan 1.200 node), mengambil label teks/content-description, mem-parse
   label clone dengan regex `VMOSCloud(\d+)` dan membedakan clone basic
   tanpa nomor; menggulir daftar (swipe 380 ms) sampai himpunan nomor stabil
   atau batas gulir tercapai, termasuk kembali ke atas dan memindai ulang.
2. **Putuskan dengan jujur**: membandingkan hasil baca dengan catatan lama
   dan isian manual user. Bila tidak cocok, mesin **berhenti menunggu** di
   panel dengan saran angka yang benar dan pilihan mengikuti saran, memakai
   isian sendiri, atau periksa ulang — tidak menebak dan tidak lanjut sebelum
   sepakat. Validasi manual (`CloneLogic.validateManual`) menolak mulai yang
   sudah ada, rentang terbalik, lompatan nomor, dan melewati 40, selalu
   dengan saran perbaikan. Batas otomatis `AUTO_MAX = 40`.
3. **Bertindak**: ketuk gestur 90 ms pada pusat node target atau titik
   heuristik geometri untuk tombol “+” tak berlabel (elemen klikabel dengan
   ukuran/posisi relatif terhadap jangkar skala layar acuan), swipe untuk
   menggulir, aksi global kembali, meluncurkan Clone App lewat intent
   launcher/SplashActivity, dan menjawab tolak dialog izin sistem yang
   muncul selama proses. Nama clone **tidak diedit** — mesin menunggu nama
   bawaan terbaca, lalu menekan tombol klon; penomoran diserahkan ke
   Clone App sendiri.
4. **Verifikasi**: setelah klon dibuat, memindai ulang (termasuk gulir) sampai
   label nomor baru **terbukti muncul**, mencatatnya, lalu mengulang dari
   tahap putuskan sampai target tercapai atau 40. Kegagalan verifikasi
   memicu pindai ulang/pemulihan, bukan klaim sukses.
5. **Kendali user**: Pause/Lanjut dan Berhenti dari panel maupun halaman
   Pekerjaan 1, status terakhir selalu terlihat, log bercap waktu
   (`dd/MM HH:mm:ss`, dibatasi konstanta 400 baris) dan riwayat
   (dibatasi 200 entri) yang bisa disalin ke clipboard.

Ini pada dasarnya pipeline yang sama dengan pelajaran APK rujukan —
persepsi → keputusan → aksi → verifikasi, dengan kegagalan sebagai keadaan
kelas satu — tetapi dicapai **tanpa tangkap layar**: node aksesibilitas
memberi teks yang pasti (lebih andal dari OCR untuk label) dengan harga
ketergantungan penuh pada struktur UI Clone App.

Catatan konteks penggunaan, secara netral: APK ini sendiri tidak memuat kode
gim/judi, chip, taruhan, akun, atau lisensi; fungsinya membuat banyak clone
bernomor dari satu aplikasi di dalam Clone App. Pembuatan clone massal dapat
dipakai untuk multi-akun, yang pada banyak layanan melanggar ketentuan
layanan mereka; risiko itu ada pada penggunaan lanjutannya, bukan pada pola
teknis umumnya (panel, checklist izin, log, state machine, verifikasi).
Melanjutkan project ini sebaiknya tetap pada otomasi yang sah dan tidak
menambah kemampuan menyembunyikan otomasi dari layanan lain.

---

## 6. Penyimpanan, jaringan, dan rahasia

- **SharedPreferences** bernama `tsuma` adalah satu-satunya penyimpanan.
  Kunci-kuncinya terbaca jelas dan berkelompok rapi: onboarding/bahasa/tema
  (`onboarded`, `night`, `showRomaji`, `showArti`, indeks kutipan), panel
  (`panelRequested`, `panelHidden`, `panelX`, `panelY`), catatan clone
  (`cloneHighest`, `cloneNumbers`, `cloneBasic`, `cloneCheckedAt`), isian
  manual (`manualStart`, `manualEnd`, `manualForHighest`, `job1Manual`),
  keadaan mesin (`engineActive`, `enginePaused`, `engineStage`,
  `engineManual*`, `engineVerifyOnly`, `a11yBound`), serta `notes`, `log`,
  `history`, `lastStatus`. Daftar disimpan sebagai string berpisah baris/koma
  dan riwayat sebagai baris berpisah `|` — sederhana, tetapi rapuh bila isi
  catatan user mengandung pemisahnya.
- **Tidak ada enkripsi** penyimpanan, tidak ada basis data, tidak ada berkas
  internal/eksternal yang terlihat. `allowBackup=false` menahan cadangan
  otomatis. Catatan titipan user tersimpan teks biasa di sandbox aplikasi.
- **Jaringan: tidak ada.** Tanpa izin INTERNET, tanpa URL/domain/endpoint,
  tanpa kode HTTP/WebSocket/WebView, tanpa analitik/iklan/billing.
- **Rahasia: tidak ditemukan.** Tidak ada string mirip token/kunci/sandi,
  metadata manifest bersih. Clipboard hanya dipakai menulis log untuk
  disalin user (satu arah), bukan membaca atau menempel ke aplikasi lain —
  jauh lebih aman dari pola APK rujukan.
- Clipboard, log, dan riwayat dapat memuat status pekerjaan; menyalin log
  adalah tindakan eksplisit user, dan tidak ada pengiriman otomatis ke mana pun.

---

## 7. Sejauh mana project sudah jadi

### Sudah berfungsi secara struktur (fakta dari bytecode)

- Sambutan 4 langkah + checklist izin overlay/aksesibilitas yang hidup
  (diperbarui saat kembali ke aplikasi), tema siang/malam, romaji/arti.
- Panel melayang 5 mode yang bisa digeser, menyembunyikan diri di aplikasi
  sendiri, menyingkir dari titik ketuk, dan bertahan lewat foreground service.
- Pekerjaan 1 ujung-ke-ujung: periksa/verifikasi saja, otomatis 1–40, manual
  tervalidasi, tunggu-keputusan saat catatan tidak cocok, Pause/Berhenti,
  pemulihan berdeadline, lanjut setelah Accessibility terhubung lagi,
  log + riwayat + status terakhir.
- Tab Clone/Catatan/Riwayat, pengaturan, tentang/versi, kutipan berganti
  tiap menit, animasi sakura, sapaan menurut waktu.
- Penanganan keadaan tepi yang dipikirkan: Clone App belum terpasang,
  pekerjaan sudah berjalan tidak dimulai ulang, angka manual salah,
  clone sudah sampai 40, dialog izin sistem, panel belum bisa tampil.

### Sebagian / belum ada

- **Pekerjaan 2: placeholder murni.** Kartu dan menu ada, ketukan hanya
  menampilkan pesan “nanti anata tentukan”. Belum ada definisi pekerjaannya.
- **Pengaturan kecepatan: belum ada**, meski teks sambutan menyinggung
  menyesuaikan cepat/lambat. Jeda mesin tetap (tick 700 ms dan sejenisnya).
- **Notifikasi panel: tanpa aksi dan tanpa PendingIntent**; tidak ada
  kill switch dari notifikasi, dan `POST_NOTIFICATIONS` tidak diminta.
- **Tidak ada tangkap layar/template/OCR** sebagai cadangan persepsi; bila
  Clone App mengubah teks/geometri atau menyembunyikan node, mesin hanya
  bisa memulihkan dan menunggu.
- **Tidak ada** pembaruan aplikasi, ekspor/impor data, enkripsi catatan,
  lokalisasi resource, atau dukungan aplikasi target selain Clone App.
- **Pengujian tidak terlihat dari APK** (wajar: tes tidak ikut terkemas),
  dan tidak ada bukti matriks perangkat/resolusi/bahasa Clone App yang diuji.

### Kualitas dan risiko teknis

Kekuatan: izin ramping dan offline; `allowBackup`/cleartext dimatikan;
komponen tidak diekspor kecuali yang wajib; nama kode terbaca; logika murni
(`CloneLogic`) terpisah dari Android; validasi dan verifikasi yang jujur;
keadaan mesin persisten; ukuran sangat kecil; target SDK 34 cukup baru.

Kelemahan/risiko:

1. **Tanda tangan debug** (lihat §8) dan build mode debug: tidak layak rilis,
   dan memutus jalur update bila keystore aslinya hilang.
2. **Accessibility terlalu luas secara deklarasi** (semua event, tanpa batas
   package) untuk pekerjaan yang hanya menyentuh satu aplikasi + dialog izin.
   Kombinasi baca-jendela + gestur + overlay tetap izin tingkat tinggi yang
   harus dijelaskan dan dibatasi seminimal mungkin.
3. **Menjawab dialog izin sistem secara otomatis** (menolak) adalah perilaku
   sensitif: bila dialog yang muncul bukan yang diharapkan, penolakan bisa
   mengenai izin yang sebenarnya dibutuhkan user. Perlu batas konteks yang
   lebih ketat dan pencatatan yang jelas (sudah dicatat ke log).
4. **Kerapuhan UI target**: teks tombol Indonesia/Inggris yang hardcoded,
   nama SplashActivity Clone App yang hardcoded, dan heuristik geometri
   berjangkar skala layar acuan akan patah bila Clone App berubah versi,
   bahasa, tema, atau resolusi. Tidak ada registri “tanda tangan layar”
   berversi atau fixture uji node.
5. **Class/method raksasa**: `MainActivity`, `Overlay.build()`, dan
   `TsumaService.stageDecide()` sulit diubah aman tanpa tes regresi;
   UI programatik tanpa layout membuat perubahan visual mahal.
6. **Thread utama untuk segalanya**: tick, penelusuran node (maks 1.200),
   dan pembangunan ulang panel berjalan di Handler utama; cukup untuk skala
   ini, tetapi panel yang dibangun ulang penuh (`build()` 1.324 instruksi)
   pada tiap perubahan status berisiko jank di perangkat lambat.
7. **Pemulihan tanpa batas yang terlihat**: penghitung pemulihan dicatat,
   tetapi tidak terlihat konstanta batas maksimum pemulihan; secara inferensi
   mesin bisa memulihkan berulang sangat lama pada kegagalan permanen,
   dengan hanya Pause/Berhenti manual sebagai rem.
8. **Penyimpanan string berpisah pemisah** untuk catatan/riwayat/log dan
   tanpa skema/migrasi; perubahan format kelak harus menjaga data lama.
9. **Foreground service tipe specialUse** memerlukan justifikasi kebijakan
   bila suatu saat didistribusikan lewat Play Store; untuk distribusi manual
   risikonya lebih kecil tetapi tetap perlu penjelasan privasi yang jujur.
10. **Satu bahasa UI hardcoded** dan sebagian label aksesibilitas belum
    menyeluruh; minSdk 26 mengecualikan Android lama (keputusan yang wajar).

---

## 8. Sertifikat dan integritas paket

| Item | Nilai |
|---|---|
| Berkas tanda tangan | `META-INF/ANDROIDD.SF`, `META-INF/ANDROIDD.RSA`, `META-INF/MANIFEST.MF` |
| Blok penandatangan APK | Ada; skema v2 (`0x7109871a`), v3 (`0xf05368c0`), blok dependensi (`0x42726577`) |
| Subjek/issuer | C=US, O=Android, CN=**Android Debug** |
| Serial | `FB:8E:43:19:E3:EC:B4:68` |
| Kunci | RSA 2048-bit, eksponen 65537, tanda tangan SHA256withRSA |
| Masa berlaku | 29 Des 2026 – 16 Mei 2054 |
| SHA-256 fingerprint | `8D:72:FE:8B:8C:AB:0A:57:ED:94:66:E0:2E:73:D4:80:C3:F8:58:73:BB:D7:36:9D:65:78:F4:0A:F2:F2:40:6C` |
| Cap waktu entri | Resource 1980-01-01 (normalisasi build); DEX/tanda tangan 2026-12-29 |

Ini **debug key** hasil generate mesin build user, bukan kunci rilis dan
bukan testkey publik seperti APK rujukan. Konsekuensi praktisnya besar untuk
kelanjutan: Android hanya mengizinkan update bila package **dan** sertifikat
sama. Karena user hanya punya APK (tanpa source dan, sejauh diketahui, tanpa
keystore debug aslinya), build rekonstruksi apa pun akan bertanda tangan
berbeda dan **tidak bisa menimpa** instalasi Tsuma yang sekarang; memasangnya
berarti uninstall dulu dan kehilangan SharedPreferences (catatan, riwayat,
catatan clone, pengaturan), kecuali data itu diekspor/dicatat manual sebelum
uninstall atau keystore debug aslinya ditemukan. Keputusan ini harus diambil
sadar di awal rekonstruksi, bukan ditemukan di akhir.

---

## 9. Tabel gap terhadap pelajaran APK rujukan

| Pola rujukan | Keadaan Tsuma sekarang | Nilai |
|---|---|---|
| Tangkap layar (MediaProjection) | Tidak ada; diganti pohon node aksesibilitas | Berbeda — lebih ringan & privat, tanpa cadangan visual |
| Persepsi template matching | Tidak ada template gambar | Belum ada (dan mungkin tidak perlu dulu) |
| Persepsi OCR angka/teks | Tidak ada; teks node dibaca persis + regex label | Sebagian — pasti untuk label, buta untuk canvas/gambar |
| Keputusan / state machine eksplisit | Ada, tahap bernama + deadline + tahap tunggu | **Sudah ada, lebih eksplisit dari rujukan** |
| Aksi aksesibilitas (gestur/global) | Ada: tap 90 ms, swipe 380 ms, kembali global | Sudah ada |
| Verifikasi layar berikutnya | Ada: pindai ulang sampai label baru terbukti | **Sudah ada** |
| Kegagalan persepsi = keadaan kelas satu | Ada: tunggu-keputusan, saran koreksi, pemulihan | **Sudah ada** |
| Checklist izin sebelum mulai | Ada di sambutan + pengaturan, status hidup | **Sudah ada** |
| Overlay kendali saat berjalan | Ada 5 mode, drag, menyingkir dari titik ketuk | **Sudah ada, lebih baik** |
| Kill switch ganda | Pause/Berhenti di panel + halaman pekerjaan; notifikasi tanpa aksi | Sebagian |
| Log terstruktur + salin log | Ada log bercap waktu + riwayat terfilter + salin | Sudah ada (tanpa bukti tangkapan layar) |
| Offline-first, izin minimum | Offline total, 3 izin; tetapi deklarasi aksesibilitas luas | Sebagian |
| Aturan berhenti dari user | Rentang manual tervalidasi, batas 40, Pause/Berhenti | Sudah ada |
| Kejujuran kompatibilitas | Menyebut Clone App belum terpasang; tanpa matriks versi/resolusi | Sebagian |
| Registri templat berversi + uji regresi | Tidak ada templat; tidak ada fixture node/uji terlihat | Belum ada |
| Penyimpanan bertipe/terenkripsi | SharedPreferences string berpisah pemisah, tanpa enkripsi | Belum ada |
| Versioning disiplin | 1.2 / code 3, konsisten UI–manifest | Sudah ada |
| Kunci rilis sendiri | Android Debug key | **Belum ada — risiko terbesar** |
| Ukuran/ABI efisien | 121 KiB, tanpa native, semua ABI | **Jauh lebih baik** |
| Target SDK terkini | 34 (rujukan 33) | Sudah ada, perlu naik berkala |

Ringkasnya: Tsuma **sudah menerapkan sebagian besar “kepintaran” pola
rujukan** — bahkan melampauinya di state machine, overlay, dan efisiensi —
tanpa membayar biaya tangkap layar/OpenCV/OCR. Gap yang benar-benar penting
bukan menambah mesin persepsi visual, melainkan **source code yang bisa
dirawat, tanda tangan rilis, pembatasan aksesibilitas, kill switch
notifikasi, dan uji regresi persepsi node**.

---

## 10. Melanjutkan dari APK saja (tanpa source code)

### Yang bisa direkonstruksi dengan setia

Karena tidak ada obfuskasi, hampir semua perilaku bisa dipulihkan:
nama package/class/method/field dan berkas asalnya, seluruh string UI dan
kutipan, konstanta (batas 40, jeda, ukuran panel, warna tema), kunci
SharedPreferences dan format datanya, nama tahap state machine, manifest dan
konfigurasi aksesibilitas, resource (ikon PNG yang sama, warna, style,
deskripsi), serta alur logika per method dari referensi bytecode. Rekonstruksi
yang setia berarti menulis ulang sembilan berkas Java itu dengan struktur dan
nama yang sama, bukan merancang aplikasi baru.

### Yang hilang dan tidak bisa dipulihkan dari APK

Komentar dan maksud penulis di titik-titik sulit, format/organisasi source
persisnya, build file dan versi persis Android Gradle Plugin/Gradle/JDK,
riwayat perubahan dan alasan keputusan, tes yang mungkin pernah ada,
keystore debug penandatangan, serta atribut style tema yang tidak terdekode
penuh dari resource biner. Perilaku runtime pada perangkat/versi Clone App
tertentu juga tidak bisa dibuktikan dari APK saja — paritas harus diuji di
perangkat user.

### Rekomendasi jalur berurutan (konkret)

1. **Bekukan acuan paritas.** Simpan APK ini sebagai “golden” v1.2; jadikan
   laporan ini spesifikasi perilaku. Catat dari perangkat user: versi Android,
   versi/bahasa Clone App, resolusi, dan apakah data lokal Tsuma sekarang
   (catatan/riwayat/catatan clone) wajib dipertahankan. Bila wajib, ekspor
   manual (salin log, catat catatan & keadaan clone) sebelum uninstall
   apa pun, karena tanda tangan baru tidak bisa menimpa instalasi lama.
2. **Rekonstruksi proyek source apa adanya.** Buat proyek Gradle Android
   Java (tanpa AndroidX dulu, agar setia): `settings.gradle`, `build.gradle`
   (compile/target 34, min 26, versionName 1.2, versionCode 3 untuk build
   paritas), `AndroidManifest.xml` yang sama, `res/values` (app_name,
   accessibility_description, warna ikon, `TsumaTheme`),
   `res/xml/accessibility_service_config.xml`, ikon mipmap/drawable yang
   sama, dan sembilan berkas di `id/tsuma/assistant/`:
   `MainActivity.java`, `TsumaService.java`, `Overlay.java`,
   `PanelService.java`, `CloneLogic.java`, `Store.java`, `Quotes.java`,
   `SakuraView.java`. Pertahankan package, nama tahap, dan semua kunci
   SharedPreferences persis agar data dan perilaku kompatibel.
   Decompiler (mis. jadx/apktool) boleh dipakai sebagai alat bantu membaca
   APK milik user sendiri, tetapi hasil akhirnya harus source yang ditulis
   bersih dan bisa dirawat, bukan tempelan hasil dekompilasi mentah.
3. **Buktikan paritas sebelum mengubah apa pun.** Bandingkan APK hasil
   rekonstruksi dengan golden: inventaris entri, manifest, komponen, izin,
   daftar class/method/string. Lalu uji di perangkat: sambutan 4 langkah,
   checklist izin, 5 mode panel + drag + sembunyi di aplikasi sendiri,
   4 tab, catatan, pengaturan tema/bahasa, validasi manual (termasuk angka
   salah dan saran), mode periksa saja, Pause/Berhenti, keadaan tunggu
   koreksi, dan satu putaran Pekerjaan 1 penuh pada Clone App versi user.
   Baru setelah paritas, naikkan versionCode menjadi 4 / versionName 1.3.
4. **Perbaiki fondasi kepercayaan (tanpa mengubah perilaku inti).**
   Buat keystore rilis sendiri dan simpan cadangannya dengan aman;
   tambahkan `POST_NOTIFICATIONS` dengan alur permintaan yang sopan serta
   PendingIntent + aksi Berhenti pada notifikasi panel; batasi deklarasi
   Accessibility Service seminimal yang masih memungkinkan pekerjaan
   (uji hati-hati: membatasi package dapat memutus deteksi dialog izin dan
   aplikasi sendiri, jadi perubahan ini butuh pengujian perangkat);
   beri batas maksimum + backoff pada pemulihan; jelaskan privasi
   aksesibilitas/overlay dengan jujur di sambutan.
5. **Refactor aman di belakang tes.** Tulis unit test dulu untuk
   `CloneLogic` (parse label, validasi manual, rentang, batas 40) dan
   format `Store`, karena keduanya murni dan menentukan kebenaran.
   Kemudian pecah perlahan: renderer tab/halaman keluar dari
   `MainActivity`, pembangunan mode panel keluar dari `Overlay.build()`,
   dan tahap-tahap keluar dari `TsumaService` menjadi mesin/percepsi/aksi
   yang terpisah — satu pemindahan kecil per langkah, perilaku tetap sama.
   Migrasikan penyimpanan ke skema bertipe hanya dengan migrasi yang
   membaca format string lama.
6. **Kuatkan persepsi node sebelum berpikir OCR/template.** Rekam fixture
   pohon node Clone App (versi/bahasa/resolusi yang didukung) sebagai bahan
   uji regresi; jadikan daftar label tombol dan jangkar geometri sebagai
   data berversi (“profil Clone App vX”) alih-alih konstanta tersebar;
   tambahkan pengaturan kecepatan yang nyata bila memang diinginkan user.
   Tangkap layar + template/OCR hanya dipertimbangkan bila node terbukti
   tidak cukup, karena biayanya besar: izin MediaProjection, ukuran APK,
   privasi, dan pemeliharaan templat seperti APK rujukan.
7. **Baru definisikan Pekerjaan 2 bersama user**, lalu pasang sebagai modul
   pekerjaan baru di samping Pekerjaan 1 (kartu, tahap, log/riwayat yang
   sudah mendukung filter Pekerjaan 2), bukan dengan menambal state machine
   Pekerjaan 1. Pastikan tujuannya otomasi yang sah.
8. **Rilis yang benar.** Target SDK dinaikkan berkala, build release
   non-debug bertanda tangan kunci sendiri, versionCode naik monoton,
   catatan rilis, dan kanal distribusi yang bisa diverifikasi user.

### Keputusan yang dibutuhkan dari user sebelum langkah 2–4

- Apakah data Tsuma yang sekarang terpasang wajib dipertahankan, dan apakah
  keystore debug aslinya masih ada di komputer pembuatnya?
- Perangkat, versi Android, versi dan bahasa Clone App yang dipakai sehari-hari.
- Pekerjaan 2 sebenarnya mau mengerjakan apa.
- Apakah panel/notifikasi dan batas aksesibilitas boleh diperketat seperti
  langkah 4, mengingat perubahan izin bisa mengubah rasa aplikasi.

---

## 11. Batasan analisis

Analisis statis tidak dapat memastikan: urutan dan hasil runtime persis pada
perangkat user; keberhasilan heuristik geometri pada resolusi/bahasa/versi
Clone App lain; tampilan persis setiap mode panel dan halaman; apakah
pemulihan benar-benar tanpa batas; konsumsi baterai/panas/memori;
dan kepatuhan ketentuan layanan Clone App atau layanan hilir untuk setiap
penggunaan clone. Nama dan struktur kode terbaca karena tidak diobfuskasi,
tetapi maksud penulis di balik pilihan tertentu tetap inferensi.
