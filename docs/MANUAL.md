# 📘 Manual Book JARVIS Agent

**Versi aplikasi 0.3 · Panduan fitur & penggunaan lengkap**

JARVIS Agent adalah hub AI pribadi di Android: banyak agent dan akun dalam satu
aplikasi, masing-masing terisolasi (API key, base URL, model, Memory, Soul, dan
riwayat chat sendiri-sendiri). Ada router auto-fallback, penghemat token,
katalog AI gratis, health check, compare multi-agent, browser akun web,
skills, dan log aktivitas.

> Prinsip penting: aplikasi ini tidak membawa API key bawaan. Semua key milik
> kamu sendiri, tersimpan terenkripsi di HP kamu, dan hanya terkirim ke
> provider yang kamu pilih.

---

## 1. Peta layar utama

Di bagian bawah ada lima tab:

| Tab | Fungsi singkat |
|---|---|
| 💬 **Chat** | Ngobrol dengan agent aktif, streaming jawaban, markdown |
| 9️⃣ **Router** | 9Router: fallback, token saver, health, katalog AI gratis |
| ◈ **Agents** | Daftar agent/akun, tambah, edit, clone, hapus |
| ◎ **Browser** | Akun web (mis. Muse Web) dalam WebView |
| ⚙ **Control** | Activity log, connectors, skills library |

Di bagian atas layar:

- **Nama agent aktif** (mis. *JARVIS Astra*) — ketuk untuk ganti agent.
  Tulisan kuning *Add API key for …* artinya agent itu belum punya API key,
  jadi belum bisa chat.
- **⇄** — Parallel Compare: satu prompt dikirim ke beberapa agent sekaligus.
- **✦** — Memory & Soul agent aktif.
- **⚙** — pengaturan/editor agent aktif.

---

## 2. Mulai cepat (5 menit)

1. Buka tab **Agents**, pilih **JARVIS Astra** atau **JARVIS Sol**.
2. Isi **API key** kamu (key Jarvis AI kamu), simpan.
3. Buka tab **Router**, ketuk **● Check All** untuk memastikan agent online.
4. Balik ke tab **Chat**, kirim pesan pertama.
5. Mau hemat kuota? Biarkan **Token Saver** menyala (default menyala).

Selesai. Sisanya di manual ini adalah pendalaman.

Sejak versi 0.3, selama belum ada agent API yang terkonfigurasi, tab Chat
menampilkan **kartu panduan pemula 3 langkah** dengan tombol yang langsung
mengantar ke aksinya: pasang preset gratis, isi API key, Check All.
Panduan bisa dilewati, hilang sendiri setelah ada agent siap, dan bisa
dimunculkan lagi dari tab Control.

---

## 3. Tab Chat

- **Streaming**: jawaban muncul kata demi kata selagi model menulis.
- **Markdown native**: heading, **tebal**, *miring*, `code`, blok kode,
  tabel, dan coret tampil rapi tanpa WebView.
- **Tombol stop**: menghentikan streaming dan benar-benar memutus koneksi,
  bukan cuma menyembunyikan teks.
- **Ganti agent di tengah jalan** tidak mencampur riwayat: tiap agent punya
  riwayatnya sendiri.
- **Approval Safe Mode** (kalau diaktifkan di editor agent): sebelum prompt
  terkirim, aplikasi minta konfirmasi dulu, termasuk menyebut rantai
  fallback-nya. Cocok untuk agent berbayar yang tidak mau kepakai tanpa sengaja.

### Memory & Soul (tombol ✦)

- **Memory**: fakta/konteks khusus agent itu, misalnya
  "Pengguna bernama Dede, domisili Kuantan Hilir, calon istri Risa."
  Hanya agent itu yang membacanya.
- **Soul**: instruksi kepribadian/sistem, misalnya
  "Jawab santai bahasa Indonesia, jujur, kasih kritik kalau idenya lemah."
- Memory dan Soul ikut terkirim sebagai konteks di tiap chat agent tersebut.

---

## 4. Tab Router (9Router) — layar di screenshot

Ini pusat kendali lalu lintas AI kamu.

### 4.1 Tombol ● Check All

Mengetes semua agent sekaligus: mana yang online, berapa latensinya
(milidetik), dan statusnya (ONLINE, NO KEY, error, limit).
Hasilnya tampil di daftar **Agent Health & Quota** di bawahnya.
Pakai ini sebelum sesi penting, atau saat chat terasa macet, untuk tahu
agent mana yang sehat.

### 4.2 Tombol + Install Free AI

Memasang semua preset katalog AI gratis/murah (12 provider) sebagai agent
baru sekaligus. Preset hanya berisi alamat dan nama model — **API key tetap
kamu isi sendiri** dari akun gratis masing-masing provider.
Mau pasang satu-satu juga bisa, dari daftar katalog di bagian bawah layar.

### 4.3 Routing Engine

- **Token Saver (RTK-style compact older context)** — *default menyala.*
  Riwayat chat lama dipadatkan (dipangkas dan dirapikan) sebelum dikirim,
  6 pesan terakhir tetap utuh kata per kata. Hemat token kira-kira 20–40%
  pada chat panjang, dengan risiko kecil detail lama hilang. Matikan kalau
  kamu butuh konteks lama yang persis.
- **Round-Robin multi-account rotation** — *default mati.*
  Kalau menyala, giliran agent pertama di rantai fallback bergeser tiap
  request, jadi beban dan kuota terbagi rata antar akun. Cocok kalau punya
  beberapa akun gratis sejenis. Kalau mati, urutannya tetap: agent utama
  dulu, baru fallback.

### 4.4 Auto-fallback (cara router menyelamatkan chat)

Saat agent utama gagal (error, timeout, atau kena limit 429), router
otomatis mencoba agent berikutnya di rantai, dan seterusnya, sampai ada
yang menjawab. Status di layar menunjukkan sedang routing ke siapa dan
fallback ke berapa.

Catatan keamanan yang disengaja:

- Fallback **opt-in per agent** (checkbox di editor agent, default mati).
  Chat kamu tidak akan diam-diam terkirim ke provider lain tanpa kamu
  mengizinkannya di agent tersebut.
- Agent yang kena **429/rate limit** masuk *cooldown* 60 detik dan
  dilewati dulu, supaya tidak menabrak limit berulang-ulang.
- Agent web (Muse Web) tidak ikut rantai fallback API.

### 4.5 Tombol Open 9Router Dashboard (port 20128)

Membuka dashboard server 9Router lokal/VPS kamu (default port 20128) di
browser aplikasi. Ini untuk kamu yang menjalankan server 9Router sendiri di
PC/VPS/LAN. Kalau kamu tidak menjalankan server itu, tombol ini tidak
perlu dipakai — fitur router di dalam aplikasi tetap jalan tanpa server.

### 4.6 Agent Health & Quota

Kartu tiap agent menunjukkan:

- **Nama dan model**, mis. `JARVIS Astra · gpt-6-astra`
- **Statistik**: `0 ok / 0 err · 123 tok asli` = request berhasil / gagal /
  token yang dilaporkan provider lewat field `usage`. Kalau provider tidak
  mengirim usage, angkanya ditandai perkiraan: `~123 tok perkiraan`
  (kasar dari panjang teks). Keduanya dicatat terpisah, tidak dicampur.
- **Status terakhir**: `NO KEY` (belum ada API key), `ONLINE · 1484ms —
  HTTP 200` (sehat, latensi segitu), `429 Limit`, atau pesan error lain.
- **Tombol Test**: mengetes satu agent itu saja.
- **Reset stats**: menghapus semua statistik request/token. Tidak menghapus
  agent, key, atau riwayat chat.

Di screenshot: Astra dan Sol berstatus NO KEY karena key belum diisi,
Muse Web #1 ONLINE karena itu akun web dan halamannya terjangkau.

### 4.7 Free & Cheap AI Catalog (12)

Daftar preset provider gratis/murah. Ketuk **Install/Add** pada satu kartu
untuk menjadikannya agent, lalu isi API key gratis kamu di tab Agents.

| Preset | Model bawaan | Catatan |
|---|---|---|
| 9Router Proxy (Local/VPS) | auto | Server 9Router kamu sendiri, port 20128 |
| OpenRouter Free Router | openrouter/free | Otomatis ke model gratis yang tersedia |
| Groq Free Tier | llama-3.3-70b-versatile | Sangat cepat, limit gratis lega |
| Google AI Studio (Gemini) | gemini-2.5-flash | Endpoint kompatibel OpenAI, ada tier gratis |
| Cerebras Free Tier | llama-3.3-70b | Inferensi cepat, tier developer gratis |
| NVIDIA NIM Free | meta/llama-3.3-70b-instruct | Kredit gratis Llama/Qwen/DeepSeek dll. |
| Mistral Free Tier | mistral-small-latest | Tier eksperimen gratis |
| GitHub Models Free | gpt-4o-mini | Kuota prototipe gratis pakai token GitHub |
| Hugging Face Router | Qwen/Qwen2.5-72B-Instruct | Router model open-weight |
| DeepSeek API (Cheap) | deepseek-chat | Murah, fallback cepat (tier 2) |
| SiliconFlow (Cheap/Free) | Qwen/Qwen2.5-72B-Instruct | Katalog open-weight luas (tier 2) |
| Ollama Local | qwen2.5-coder:7b | Model lokal offline di PC/LAN/Termux |

Tier 3 = gratis/lokal, tier 2 = murah. Batas gratis tiap provider berubah
sewaktu-waktu mengikuti kebijakan mereka; aplikasi tidak menjanjikan kuota.

---

## 5. Tab Agents

Tempat mengelola semua agent/akun.

- **Preset bawaan**: JARVIS Astra (GPT-6 Astra, Responses API), JARVIS Sol
  (GPT-6.2 Sol, Responses API), Hermes/OpenClaw Gateway (Chat Completions),
  dan Muse Web (akun web).
- **Tambah agent**: nama, tipe protokol, base URL, model, API key, warna,
  glyph, Memory, Soul.
- **Isolasi penuh**: key, memory, soul, dan riwayat tidak bocor antar agent.
  Clone agent pun key-nya dikosongkan, harus diisi ulang.
- **Approval Safe Mode**: minta konfirmasi sebelum kirim (lihat §3).
- **Izinkan fallback**: checkbox opt-in rantai fallback (lihat §4.4).
- **Hapus agent**: menghapus profilnya dari HP.

Tips: buat agent terpisah per keperluan, misalnya "Astra Kerja",
"Sol Kreatif", "Groq Gratis Cadangan", masing-masing dengan Soul berbeda.

---

## 6. Parallel Compare (⇄)

Satu prompt, banyak otak.

1. Ketuk **⇄** di atas atau **Compare agents** di Chat.
2. Centang agent yang mau dibandingkan (mis. Astra vs Sol).
3. Tulis prompt, jalankan. Jawaban streaming berdampingan.
4. Kalau ada agent safe-mode di pilihan, aplikasi minta approval sekali
   sebelum jalan.

Cocok untuk: memilih jawaban terbaik, cek silang fakta, adu gaya tulisan,
atau memastikan satu model tidak ngarang.

---

## 7. Tab Browser (akun web)

Workspace WebView untuk akun web seperti Muse Web.

- Login seperti di browser biasa; sesi tersimpan di aplikasi.
- **Clear cookies**: menghapus cookie dan web storage. Wajib sebelum ganti
  akun web lain, karena Android WebView memakai satu wadah cookie bersama
  per proses aplikasi. Untuk dua akun web aktif bersamaan, pakai Android
  Work Profile (mis. Shelter/Island) untuk salinan aplikasi kedua.
- Keamanan WebView: akses file/konten mati, mixed content diblokir, error
  sertifikat SSL membatalkan muatan, skema non-http(s) dan download
  diblokir, tidak ada jembatan JavaScript ke aplikasi.
- URL yang tersimpan dibersihkan dari query/fragment supaya token login
  tidak ikut tersimpan.

---

## 8. Skills (di Control → Skills Library)

Paket `SKILL.md` / ZIP dari repo publik GitHub (kompatibel format
OpenClaw/Hermes) bisa diunduh dan disimpan lokal.

- Unduhan hanya HTTPS, maksimal 20 MB, ada perlindungan zip-slip dan batas
  jumlah file.
- **Aktif per agent**: centang "Aktifkan untuk <agent>" pada skill, dan isi
  SKILL.md-nya benar-benar disisipkan ke system prompt agent itu saat chat,
  compare, dan fallback. Skill aktif ditandai label hijau AKTIF. Batas ukuran:
  8.000 karakter per skill, 24.000 karakter total; sisanya dipotong dengan
  catatan di dalam prompt supaya token tidak meledak.
- Isi skill adalah instruksi pihak ketiga. Pasang hanya dari sumber yang
  kamu percaya, sama seperti memasang ekstensi browser.

---

## 9. Tab Control

- **Activity Log**: catatan berstempel waktu semua kejadian penting —
  ganti agent, chat terkirim, fallback, health check, install skill,
  connector ditambah/dicabut. Log **tidak pernah** menyimpan API key,
  token, atau isi prompt kamu. Bisa dibersihkan kapan saja.
- **Connectors**: daftar connector lokal (nama + token terenkripsi).
  Status saat ini: tersimpan lokal, **belum terhubung ke pemanggilan API**
  agent. Token connector terenkripsi sama seperti API key.

---

### Ekspor / Impor pengaturan (tab Control)

- **Ekspor**: agent, memory, soul, skill aktif per agent, dan pengaturan
  router disimpan ke file JSON terenkripsi password pilihanmu
  (AES-256-GCM, kunci diturunkan PBKDF2-HMAC-SHA256 210.000 iterasi).
  Kamu memilih lokasi file lewat pemilih file Android.
- **API key hanya ikut kalau kamu mencentang** "Sertakan API key" saat
  ekspor (default tidak ikut). Tanpa key, setelah impor key diisi ulang.
- **Impor**: pilih file, masukkan password, konfirmasi penggantian.
  Password salah atau file rusak gagal bersih, data lama tidak tersentuh.
- Ini jalan pindah HP: ekspor di HP lama, impor di HP baru.

## 10. Keamanan data kamu

- **API key & token terenkripsi** AES-256-GCM dengan kunci Android Keystore
  yang tidak bisa diekspor dari HP. Key lama format plaintext otomatis
  termigrasi saat disimpan ulang.
- **Backup/transfer data aplikasi dimatikan**, karena kunci Keystore memang
  tidak bisa pindah device; data hasil restore tidak akan bisa didekripsi.
  Konsekuensinya: ganti HP pakai ekspor/impor terenkripsi di tab Control
  (lihat di atas), bukan backup otomatis Android.
- **HTTP plaintext diblokir** kecuali localhost/LAN (9Router/Ollama lokal).
  Provider publik wajib HTTPS, ditegakkan di konfigurasi jaringan dan kode.
  Alamat LAN bawaan yang diizinkan termasuk 192.168.1.100; kalau IP server
  lokal kamu beda dan ketahan, itu penyebabnya.
- **Tidak ada key bawaan/bocoran** di aplikasi. Semua key dari kamu.

---

## 11. Resep pemakaian

**Hemat kuota maksimal**
Token Saver menyala, agent gratis (Groq/Gemini/OpenRouter Free) sebagai
cadangan fallback, Astra/Sol hanya untuk pertanyaan berat.

**Anti-macet saat limit**
Isi key di 2–3 agent, izinkan fallback di agent utama, nyalakan
Round-Robin kalau akunnya sejenis. Kena 429, router pindah sendiri dan
agent itu istirahat 60 detik.

**Adu pendapat**
Compare Astra vs Sol untuk keputusan penting, lalu tanya agent ketiga
sebagai wasit.

**Persona berbeda**
Satu agent "Pren Santai" (Soul: bahasa Indonesia santai, jujur, kritik),
satu agent "Editor Formal" (Soul: bahasa baku, rapi), memory masing-masing
dipisah.

---

## 12. Troubleshooting

| Gejala | Penyebab & solusi |
|---|---|
| Status **NO KEY** | API key agent itu kosong. Isi di tab Agents. |
| Chat langsung error 401/403 | Key salah/kedaluwarsa, atau base URL tidak cocok dengan provider. Test di Router untuk lihat pesan providernya. |
| Error 429 / Limit | Kuota/rate limit provider habis. Tunggu cooldown, pakai fallback, atau ganti agent gratis. |
| Jawaban berhenti di tengah | Koneksi putus atau kamu menekan stop. Kirim ulang; riwayat tetap aman. |
| Agent lokal (9Router/Ollama) tidak terjangkau | Server belum jalan, IP/port beda, atau HP dan server tidak satu jaringan. Cek alamatnya; HTTP hanya diizinkan ke localhost/LAN. |
| Akun web nyangkut akun lama | Ketuk **Clear cookies** di Browser, lalu login ulang. |
| Statistik token ada tanda ~ | Provider tidak mengirim field usage, jadi angka itu perkiraan dari panjang teks. Angka tanpa ~ adalah usage asli dari provider. |
| Ganti HP, key hilang | Memang begitu: key terikat Keystore HP lama. Isi ulang di HP baru. |

---

## 13. Batasan yang jujur

- Connectors belum terhubung ke pemanggilan API.
- Statistik token asli hanya ada kalau provider mengirim field usage;
  selain itu ditandai perkiraan (~).
- Skill aktif dibatasi 24.000 karakter total per prompt.
- Katalog gratis bergantung kebijakan tiap provider; model dan limit bisa
  berubah.
- Satu wadah cookie WebView untuk semua akun web (lihat §7).

---

*Manual ini mengikuti aplikasi versi 0.3. Fitur yang belum ada tidak
ditulis seolah-olah ada.*
