<p align="center">
  <img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png" width="96" alt="Ikon HT Di jalan">
</p>

<h1 align="center">HT Di jalan</h1>

<p align="center">
  Walkie-talkie di HP Android yang jalan <b>tanpa internet</b>.<br>
  HP saling tersambung langsung lewat Bluetooth dan Wi-Fi, membentuk jaringan sendiri.
</p>

<p align="center">
  <a href="https://github.com/hudanugraha/ht-offline/releases/latest"><b>⬇ Unduh APK terbaru</b></a>
</p>

<p align="center">
  <img src="docs/screenshots/ptt_receive.png" width="200" alt="Menerima suara di mode PTT">
  <img src="docs/screenshots/ptt_talk.png" width="200" alt="Bicara di mode PTT">
  <img src="docs/screenshots/telepon.png" width="200" alt="Mode Telepon dengan TWS">
</p>

## Fitur

- **Tanpa internet dan tanpa server.** Tiap HP ikut meneruskan suara (relay), jadi kalau satu orang pergi, yang lain tetap tersambung.
- **Dua mode bicara**
  - **PTT**: tahan tombol untuk bicara, satu orang dalam satu waktu, ada roger beep. Bisa juga pakai tombol volume.
  - **Telepon**: mic terus aktif seperti telepon grup. Suara hanya dikirim saat kamu bicara, dan semua bisa bicara bersamaan.
- **16 channel.** Ganti dengan CH ▲ / CH ▼.
- **Tampilan seperti HT asli**: LCD dengan angka 7-segmen, meter MIC dan RX yang bergerak, lampu RX/TX, baterai.
  - ▼ NAMA = suara masuk, ▲ KAMU = kamu sedang bicara.
- **Pemberitahuan** saat ada yang masuk, keluar, atau terputus dari channel.
- **Tetap jalan saat layar mati**, dengan notifikasi dan tombol mute.

<p align="center">
  <img src="docs/screenshots/panel_suara.png" width="200" alt="Panel pilihan suara">
  <img src="docs/screenshots/daftar_anggota.png" width="200" alt="Daftar anggota channel">
  <img src="docs/screenshots/lock.png" width="200" alt="Layar terkunci">
</p>

- **Pilih suara dan mic**: loudspeaker, earpiece, headset kabel, atau TWS. Mic bisa pakai mic TWS/headset atau mic HP. TWS yang baru tersambung otomatis dipakai.
- **Khusus TWS**: tekan play/pause di TWS untuk pindah PTT ↔ Open Mic, dengan pengumuman suara "Push To Talk aktif" / "Open Mic aktif". Pengaturannya hanya muncul saat memakai TWS.
- **Daftar anggota**: siapa saja di channel, terhubung langsung atau lewat relay, siapa yang sedang bicara, mode PTT/Telepon, dan siapa yang mic-nya mati.
- **Foto avatar**: pilih foto dari galeri di layar awal (atau ketuk foto sendiri di daftar anggota). Foto tersimpan seperti nama dan terlihat oleh semua orang di channel, di daftar anggota dan di chat.
- **Chat channel**: kirim teks, gambar, dan video (maks 30 detik) ke semua orang di channel. Orang yang baru masuk otomatis menerima riwayat chat dari awal. Semua tersimpan sementara dan terhapus saat keluar channel.
- **LOCK**: layar tetap menyala, semua tombol terkunci, panel notifikasi tidak bisa dibuka. Tahan LOCK 2 detik untuk membuka. PTT lewat tombol volume tetap bisa.

<p align="center">
  <img src="docs/screenshots/chat.png" width="200" alt="Jendela chat">
  <img src="docs/screenshots/chat_sync.png" width="200" alt="Riwayat chat disalin untuk pengguna baru">
</p>

## Cara pakai

1. Unduh dan pasang APK dari halaman [Releases](https://github.com/hudanugraha/ht-offline/releases/latest). Izinkan "pasang dari sumber tidak dikenal" jika diminta.
2. Buka aplikasi, isi nama, lalu pilih channel. Izinkan mikrofon, perangkat sekitar, lokasi, dan notifikasi.
3. Semua orang memilih **channel yang sama**. HP akan saling menemukan dalam beberapa detik.
4. Tahan **PTT** untuk bicara, atau tekan **MODE** untuk pindah ke mode Telepon.

### Syarat HP
- Android 10 ke atas
- Google Play Services (tidak jalan di Huawei/Honor tanpa Google)
- Bluetooth dan Wi-Fi menyala; di Android 11 ke bawah GPS juga harus aktif
- Jarak antar-HP sekitar puluhan meter, tergantung halangan. Makin banyak HP, makin jauh jangkauannya karena saling meneruskan.

> Di HP Xiaomi, Oppo, Vivo, dan realme, matikan optimasi baterai dan izinkan Autostart untuk aplikasi ini supaya tetap jalan saat layar mati.

---

## Untuk pengembang

### Build dan pasang
```
gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

### Screenshot
Gambar di README dirender langsung dari layar aplikasi di komputer (tanpa HP/emulator) memakai [Paparazzi](https://github.com/cashapp/paparazzi):
```
gradlew.bat recordPaparazziDebug
```
Hasilnya ada di `app/src/test/snapshots/images`; salin ke `docs/screenshots`.

### Struktur
| Folder | Isi |
|---|---|
| `transport/` | `NearbyTransport`: advertise + discover (Nearby Connections `P2P_CLUSTER`), koneksi otomatis, relay (TTL 3, buang duplikat) |
| `audio/` | `AudioEngine` (rekam/putar, meter level), `Opus` (MediaCodec), `Mixer` (jitter buffer + mixer per pengirim, nada), `AudioRouter` |
| `protocol/` | Format paket |
| `service/` | `PttService` (Foreground Service + notifikasi), `HtEngine` (aturan giliran bicara, anggota, pindah TWS) |
| `ui/` | Layar HT (`RadioScreen`), panel Suara dan daftar anggota (`Sheets`), Beranda dan Pengaturan (Jetpack Compose) |

### Skenario uji
1. 2 HP bicara bergantian: suara jernih, jeda < 300 ms.
2. 3 HP (A, B, C): A keluar, B dan C tetap bisa bicara.
3. Relay: A dan C berjauhan, B di tengah, suara A sampai ke C (C melihat A "lewat relay").
4. B dan C menekan PTT bersamaan: hanya satu yang tembus, yang lain dapat nada sibuk.
5. Layar mati 10 menit: masih menerima suara.
6. Ganti output dari panel Suara; sambungkan TWS saat aplikasi terbuka: otomatis pindah ke TWS; lepaskan: kembali ke pilihan sebelumnya.
7. Daftar anggota: status langsung/relay, sedang bicara, mode PTT/TEL, mic mati.
8. Mode Telepon dengan headset/TWS: dua orang bicara bersamaan, keduanya terdengar.
9. Mode Telepon di loudspeaker: tidak ada gema/dengung; mic berhenti mengirim saat suara masuk.
10. Campuran: A di mode PTT, B di mode Telepon. Keduanya saling dengar.

### Suara pengumuman
`res/raw/voice_ptt.pcm` dan `voice_open_mic.pcm`: PCM 16-bit little-endian, 48 kHz mono. Dibuat dengan ElevenLabs (suara "Dila"), lalu dirapikan dengan ffmpeg (potong hening, samakan volume).

### Chat
`chat/ChatManager.kt`. Setiap HP menyimpan salinan semua pesan selama ia di channel (file di cache, dihapus saat keluar).
- **Salin riwayat**: saat tersambung dengan tetangga baru, kedua HP bertukar daftar ID pesan (`CHAT_SYNC`) lalu mengirim yang belum dimiliki lawannya. Riwayat tetap ada selama minimal satu orang masih di channel.
- **Gambar/video**: dikompres dulu (`MediaPrep`: gambar 1280 px, video maks 30 detik 360p lewat Media3 Transformer), lalu dikirim dalam potongan 30 KB (`MEDIA_CHUNK`). Kecepatannya mengikuti jalur: potongan berikutnya dikirim begitu Nearby mengonfirmasi potongan sebelumnya terkirim (maks 3 di jalan). Saat ada yang bicara, hanya 1 potongan di jalan plus jeda, agar suara tetap lancar. Pratinjau kecil ikut di pesan. Potongan yang macet diminta ulang (`MEDIA_REQ`).
- **Batas memori**: 200 MB per channel; bila penuh, file paling lama dibuang (teks tidak).

### Foto avatar
Foto dipotong persegi dan dikecilkan ke 128 px (±5 KB, `data/Avatar.kt`). Sidik fotonya (CRC32) ikut di paket `HELLO`; HP yang belum punya foto dengan sidik itu meminta lewat `AVATAR_REQ`, lalu pemiliknya menyebarkan `AVATAR`. Mengganti foto langsung menyebarkannya ke semua orang.

### Belum ada
Enkripsi, PTT dari tombol headset/TWS, panggilan pribadi, riwayat.
