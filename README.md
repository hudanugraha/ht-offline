# HT Di jalan (prototipe PTT)

Walkie-talkie Android tanpa internet, lewat Google Nearby Connections (mesh `P2P_CLUSTER`).

## Syarat HP
- Android 10 ke atas (encoder Opus bawaan baru ada mulai Android 10)
- Google Play Services (tidak jalan di Huawei/Honor tanpa Google)
- Bluetooth dan Wi-Fi menyala; di Android 11 ke bawah GPS juga harus aktif

## Build dan pasang
```
gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
Atau salin `app-debug.apk` ke HP dan pasang manual.

## Struktur
| Folder | Isi |
|---|---|
| `transport/` | `NearbyTransport`: advertise + discover, koneksi otomatis, relay (TTL 3, buang duplikat) |
| `audio/` | `AudioEngine` (rekam/putar), `Opus` (MediaCodec), `Mixer` (jitter buffer + mixer per pengirim, nada), `AudioRouter` |
| `protocol/` | Format paket |
| `service/` | `PttService` (Foreground Service + notifikasi), `HtEngine` (aturan giliran bicara) |
| `ui/` | Layar Beranda, Channel, Pengaturan (Jetpack Compose) |

## Skenario uji
1. 2 HP bicara bergantian: suara jernih, jeda < 300 ms.
2. 3 HP (A, B, C): A keluar, B dan C tetap bisa bicara.
3. Relay: A dan C berjauhan, B di tengah, suara A sampai ke C (C melihat A "lewat relay").
4. B dan C menekan PTT bersamaan: hanya satu yang tembus, yang lain dapat nada sibuk.
5. Layar mati 10 menit: masih menerima suara.
6. Ganti output saat dipakai: ketuk label SPK/TWS di layar utama, pilih loudspeaker, earpiece, headset kabel, atau TWS, lalu pilih mic (mic TWS/headset atau mic HP). Sambungkan TWS saat aplikasi terbuka: otomatis pindah ke TWS; lepaskan: kembali ke pilihan sebelumnya.
6a. Ketuk ikon orang di LCD: daftar anggota dengan status langsung/relay, sedang bicara, mode PTT/TEL, dan mic mati.
7. Mode Telepon dengan headset/TWS: dua orang bicara bersamaan, keduanya terdengar.
8. Mode Telepon di loudspeaker: tidak ada gema/dengung; mic berhenti mengirim saat suara masuk.
9. Campuran: A di mode PTT, B di mode Telepon. Keduanya saling dengar.

## Mode bicara
- **PTT**: tahan tombol untuk bicara, satu orang dalam satu waktu.
- **Telepon**: mic terus aktif, suara hanya dikirim saat terdeteksi bicara, semua bisa bicara
  bersamaan. Ada tombol mute di layar dan di notifikasi.

## Belum ada di prototipe
Enkripsi, PTT dari tombol headset/TWS, panggilan pribadi, riwayat.
