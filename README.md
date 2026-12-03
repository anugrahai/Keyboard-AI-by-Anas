# Smart Tools and Typing AI by Anas (`Keyboard AI by Anas`)

**Versi Terbaru:** v38.0  
**Developer:** Anugerah Anas  
**Nama Layanan Keyboard & Aksesibilitas:** `Keyboard AI by Anas`  
**Nama Aplikasi (Launcher & Suite Alat Cerdas):** `Smart Tools and Typing AI by Anas`

Aplikasi all-in-one Android yang menggabungkan **Keyboard AI & Braille Aksesibel**, **Asisten AI Multi-Provider**, **Studio Office & OCR PDF Offline**, **Studio Editor Audio & Video Pro (FFmpeg 8.1)**, **Editor Kode + AI Agent**, serta **Studio Pengunduh Lagu, Video, Playlist & Channel (`yt-dlp` + YouTube Innertube + FFmpeg 8.1)** dalam satu aplikasi ramah pembaca layar (**TalkBack / Jieshuo**).

---

## Pembaruan Utama v36.0 – v38.0
- **Perombakan Besar Kamera Scanner & Panduan Semua Mode (v38.0)**:
  - **100% Utuh Anti-Potong & Anti-Kosong (`UseCaseGroup` + `ViewPort` 4:3 + Detektor Tepi Fisik Kertas)**: Menyatukan bidang pandang `Preview`, `ImageAnalysis` (`1600x1200`), dan `ImageCapture` lewat `UseCaseGroup` 4:3; menggabungkan OCR dengan **detektor batas fisik kertas/kartu** dan ketajaman 4x4 di seluruh zona teks; mengganti crop berbasis teks berbahaya menjadi **Safe Boundary-Aware Crop + Boost Kontras Dokumen** + **Post-Capture Verification Gate** (otomatis menolak & membidik ulang jika hasil jepretan kosong atau drop teks akibat getaran); plus pemisah pembacaan **2 halaman buku (kiri dulu baru kanan)** dan pass kontras ekstra di `ImageViewerActivity`.
  - **Tombol & Panduan Awal Otomatis Semua Mode**: Tombol **Panduan** di header (dan otomatis terbuka saat pertama kali memakai setiap mode) yang menjelaskan lengkap posisi KTP/buku (mendatar landscape vs berdiri portrait), posisi HP (datar/tegak), serta patokan jarak/tinggi fisik tubuh (*setinggi dagu 20–28 cm*, *setinggi dada/lengan bawah 35–45 cm*, *setinggi wajah 50–65 cm*, hingga *2–3 meter seluruh badan*).
- **Scanner Dokumen, KTP, Buku 2-Halaman & Layar Laptop HD + Multi-Halaman PDF/TXT (v37.0)**: Resolusi analisis HD (`1440x1080`) + tombol **Lampu Senter** + kunci fokus makro otomatis (`FocusMeteringResult`) agar kartu kecil seperti KTP / Kartu Disabilitas maupun novel ratusan baris terbaca super tajam; deteksi penuh orientasi **terbalik 180 derajat** & melintang 90 derajat; deteksi **2 halaman buku (kiri & kanan)** sekaligus penjagaan 4 sisi bingkai agar 0 huruf tertinggal; serta tombol **Halaman Berikutnya** dengan ekspor **PDF Berhalaman**, **TXT Gabungan Semua Halaman**, atau **JPG**.
- **Mode Scan Dokumen/Buku/KTP & Layar Laptop Super Akurat + Simpan Beri Nama & Baca Teks Langsung (v36.9)**: Menambah 2 mode baru di Kamera Tunanetra berbasis `ML Kit Text Recognition` real-time, sensor datar/tegak, deteksi 4 tepi tulisan tanpa satu huruf pun terpotong, detektor ketajaman anti-blur + auto-focus tengah, serta auto-crop aman ke bingkai kertas/layar. Hasil jepret kini masuk ke Pratinjau Sementara (bisa langsung Deskripsi AI, Baca Teks Offline + suara TTS di tempat, atau Bagikan ke WhatsApp tanpa wajib menyimpan), plus tombol **Simpan** dengan kotak ketik nama berkas custom (*Foto Kakak*, *Foto KTP*, *Foto Buku*, dll).
- **Penyempurnaan Kamera Selfie Tunanetra: Bebas Syarat Kedip Mata & Sonar Beat Futuristik Lebih Halus (v36.8)**: Menghapus kewajiban mata harus terbuka/tidak berkedip di Kamera dan Selfie Tunanetra (kini aman memotret meski mata tertutup, berkedip, memakai kacamata hitam, atau kondisi mata alami tanpa menurunkan ketelitian kelurusan HP, kepala, maupun jarak), serta memperbarui Sonar Beat menjadi harmoni kristal lembut bernuansa modern (lambat santai saat belum pas -> detak kristal cepat bernada harmonis saat lurus 100%).
- **Kamera & Selfie Tunanetra Presisi Tinggi + Sonar Beat + File Manager Pro All-in-One (v36.7)**:
  - **Kamera dan Selfie Tunanetra (Mode Premium)**: Panduan suara real-time yang menghormati kecepatan TTS pengguna (mulai 15% hingga cepat tanpa memotong kalimat), Sonar Beat akustik (lambat saat belum pas/miring, makin cepat & bernada tinggi saat makin lurus hingga jepret otomatis dengan efek suara kamera mekanis), dukungan Selfie Wajah, Setengah Badan, dan Seluruh Badan (berdiri, duduk, hingga baring/tidur), pilihan kamera depan & belakang, 3 tingkat ketelitian (`Super Ketat` ~90–95%+, `Normal`, `Santai`), serta Setup TTS mandiri terpisah dari TTS Braille.
  - **File Manager Pro All-in-One (Mode Premium)** & **Penampil Gambar Zoom**: Pemindaian lintas folder untuk Audio, Video, Gambar, dan Dokumen di seluruh penyimpanan (termasuk folder Smart Keyboard & WhatsApp), tombol `Pilih Semua` di pojok kanan atas, bar aksi bawah yang nyaman di atas tombol navigasi, perhitungan total MB/KB saat menghapus, bacaan kapasitas `Terpakai / Tersedia / Total`, serta integrasi pemutar media universal (MKV, WebM, MP4, OPUS, WAV, MP3, dll) dengan Auto-Next & Ulangi.
  - **Pendeskripsi Gambar (AI Vision) Langsung ke Inti & AI Notulen Rapat Multi-Provider**: Hasil AI Vision langsung menjelaskan isi gambar tanpa kata pembuka seperti "Berikut adalah..." atau Markdown; serta AI Notulen Rapat Audio kini mendukung pilihan provider audio `Google Gemini`, `Grok (xAI)`, `Groq (Cepat)`, `OpenAI`, `DeepSeek`, dan `Whisper Offline`.
- **Navigasi Tab Rapi, Perombakan Emoji (Top 10 Non-Duplikat + Geser Kiri/Kanan + Hapus Utuh 1x Ketuk + Spasi Baca Kata TalkBack) & YouTube Layar Mati Otomatis + TikTok Preview (v36.6)**: Menghapus tombol "lompat langsung" di tab utama dan merapikan posisi kembali; menyimpan 10 emoji tersering di Halaman 1 tanpa tumpang tindih ke kategori di bawahnya, ganti halaman via geser kiri/kanan + pengumuman nama halaman, hapus 1 emoji utuh dalam 1x ketuk, pembacaan kata saat Spasi 100% terdengar di TalkBack, serta pemutar YouTube yang otomatis melanjutkan audio via `MediaPlayerService` saat layar dimatikan (Auto-Next / Ulangi 1 Lagu / 1 Lagu Saja) dan perbaikan pemutaran pratinjau TikTok.
- **AI Vision Multi-Provider Khusus + DeepSeek `deepseek-flash` & Galeri + Android Share Sheet Universal (v36.5)**: Provider & model pembaca gambar kini terpisah dari chat utama (tersedia di paling atas AI Vision: Google Gemini, DeepSeek, OpenAI, Groq, OpenRouter — tanpa Grok), langsung buka Galeri foto terbaru di atas, serta hadir `ShareReceiverActivity` agar Gambar, Video, Audio, PDF, Dokumen Office, Teks/Kode, & Link bisa langsung dikirim lewat menu Bagikan / Buka Dengan Android.
- **DeepSeek ASR (`deepseek-asr`) di Input Suara Final (v36.4)**: Dukungan transkripsi suara langsung via endpoint resmi `POST https://api.deepseek.com/v1/tools/asr` dengan encoding WAV 16-bit PCM 16 kHz otomatis (mendukung Bahasa Indonesia, Arab, Inggris, Melayu, Mandarin, dll).
- **Dialog Pemutar Media Real-Time & Pre-Warming ~1 Detik (v36.3)**: Ketuk `Putar Dulu` membuka Dialog Pemutar lengkap (Video Real-Time + Audio, Fullscreen, SeekBar, Putar/Jeda, Sebelumnya/Berikutnya, Unduh Lagu Ini, Kembali), ditopang async chunk #2 `LocalStreamProxy` (1,5 MB) & 8-thread Range download.
- **Mode Arab 100% Arab Murni (v36.3)**: Menghapus seluruh label Latin di Keyboard Arab QWERTY & Braille (`مسافة`, `١٢٣`, `الوقف`, `تشكيل`, `صفحة`, dan TTS harakat/tajwid berbahasa Arab asli untuk Screen Reader Arab) dengan tata letak Arabic 101 standar orang awas & tajwid Al-Qur'an lengkap.
- **Pratinjau 1–3 Detik & Download 6-Thread Range (v36.2)**: `LocalStreamProxy` pre-buffer 256 KB + chunked Range 512 KB anti-throttle & anti-403, plus jalur unduh cepat 6-thread paralel langsung ke `YouTubeFastBridge`.
- **Keyboard Arab Standar Awas + Simbol & Teks Bertajwid Lengkap (v36.2)**: Layout standar Arabic 101 di QWERTY lengkap (`ض ص ... ج د`, `ذ`, baris Harakat + Shift Tajwid/Waqaf/Hamzah), halaman simbol khusus Arab saat mode Arab aktif, serta Braille Arab + panel `ع+ Tajwid` (34 halaman) lengkap dengan pembacaan TTS tiap harakat & tajwid.
- **Putar Pratinjau 3–5 Detik Multi-Platform (v36.1)**: Streaming langsung via `LocalStreamProxy` & header forwarding untuk **YouTube, Facebook, SoundCloud, TikTok, Instagram**, dan situs lain tanpa lag atau error 403.
- **Editor Drama Klik Langsung & Batal Selektif (v36.1)**: Efek/backsound yang sama bisa dipasang berkali-kali di detik berbeda, tombol **"Nggak Jadi"** hanya muncul setelah audio dipilih, dan bisa membatalkan detik tertentu secara selektif tanpa menghapus titik lainnya.
- **Nama Aplikasi Baru**: Launcher & suite utama bernama **Smart Tools and Typing AI by Anas**, sedangkan nama di **Setelan Keyboard** dan **Aksesibilitas HP** tetap **Keyboard AI by Anas**.
- **Migrasi Folder Otomatis**: Penyimpanan berpindah otomatis dari `/storage/emulated/0/Keyboard AI by Anas` ke `/storage/emulated/0/Smart Tools and Typing AI by Anas` saat pembaruan pertama kali dibuka.
- **Studio Pengunduh Lagu & Video Pro** *(Tab Kantor — Khusus Premium)*:
  - Ditenagai **YouTube Innertube (~1 detik) + `yt-dlp` + FFmpeg 8.1** (tanpa perlu API Key).
  - Mendukung unduhan **1 lagu/video**, **Playlist (100–500 item)**, **per Channel**, dan **Pencarian YouTube langsung** di dalam aplikasi.
  - Mendukung **YouTube, SoundCloud, TikTok, Instagram, Facebook**, dan platform lain dengan folder output dinamis (`Downloader/<Platform>/Audio | Video | Playlist | Channel`) yang hanya dibuat saat diunduh.
  - **Putar Pratinjau** sebelum mengunduh (streaming audio/video langsung).
  - **3 Halaman Geser Kiri/Kanan & Tab Aksesibel**: *Link & Cari* → *Sedang Diunduh (Background Foreground Service + Batal 1/Banyak/Semua)* → *Sudah Terunduh (Putar / Edit di Studio / Bagikan / Hapus)*.
  - Tombol **Update yt-dlp** langsung dari dalam aplikasi.

---

## Ringkasan Fitur Lengkap (5 Tab Utama)

### 1. Keyboard & Aksesibilitas (`Keyboard AI by Anas`)
- Mode **QWERTY** & **Keyboard Braille 6-Titik** dengan kalibrasi titik, chord lengkap, serta dukungan Layanan Aksesibilitas agar gestur TalkBack/Jieshuo tidak bentrok.
- **Input Suara Final**: Whisper Offline (`whisper.cpp` JNI) & Google Speech Recognition dengan penguat suara pelan (AGC).
- **Panel Cepat Petir**: Chat AI, Revisi Teks, Terjemahan instan, Snippet, Papan Klip (Pin & Riwayat), serta 169+ preset gaya suara.
- **Gaya 6 Mode Gemini TTS**: 19 preset naskah ekspresif (`Pembicara1:` / `Pembicara2:`) lengkap dengan tag ekspresi dan deteksi niat otomatis.

### 2. Asisten AI Studio
- Multi-Provider API (OpenAI, Gemini, DeepSeek, Grok) + dukungan Bonus Key.
- Chat AI dengan lampiran berkas/folder, Gemini TTS + Video Status WA, AI Translator Studio, Asisten Tulis & Bisnis CS Toko, AI Vision (foto/struk/screenshot error), AI Notulen Rapat, serta Studio Agen Kustom & Memori Profil.

### 3. Coding, Script & Berkas
- **Editor Kode & Agen AI** (`.lua`, `.java`, `.py`, `.js`, `.json`, `.xml`, dll) dengan cek kurung/blok Lua.
- **File Manager Internal 100% Aksesibel**, Papan Klip (Pin & Riwayat), dan Template Snippet Cepat.

### 4. Kantor, Studio Media & Pengunduh
- **Microsoft Word Pro**: Editor DOCX/TXT/PDF, gambar ke DOCX/PDF, & OCR Foto.
- **Keyboard PDF Anas**: Pembaca PDF & dokumen + OCR Offline 15+ bahasa (Tesseract 5.5.1), Baca Novel TTS, & AI Bedah PDF.
- **Microsoft Excel Pro**: Multi-sheet 60x26 sel, 30+ rumus, ekspor XLSX/PDF.
- **Microsoft PowerPoint Pro**: Buka/ekspor PPTX, catatan pembicara, navigasi tombol Volume & TTS.
- **Studio Editor Audio Pro (36 Fitur)**: FFmpeg 8.1 Native C/NEON, Audio ke Video MP4, Potong sambil Putar + Undo/Redo, Live Efek Film & Backsound, EQ, Reverb Masjid, Status WA.
- **Studio Pengunduh Lagu & Video Pro**: YouTube (Single/Playlist/Channel/Search), SoundCloud, TikTok, IG, FB, Play Pratinjau, Background Queue & Batal Fleksibel.
- **Studio Editor Video Pro (36 Fitur)**: Video ke MP3/WAV, Potong sambil Putar + Undo/Redo, Live Efek Suara & Backsound, Rasio 9:16 Blur, Status WA.
- **Studio Gudang & Laboratorium Audio**: 98 MP3 rekaman asli dalam 10 kategori (Islami, 3D/8D Spatial, Piano, Jazz, Rock, Jedag-Jedug/Phonk, Horor, Sinematik, Efek Film/Drama, Kartun/Komedi/Ketawa).

### 5. Produktivitas, Bisnis & Sistem
- 18.750+ Quote & Kata Mutiara, Mode Bisnis & Catat Pesanan, Brankas Identitas, Konverter Satuan/Umur/Hijriah, Timer Fokus & Catatan Kilat.
- Cadangkan & Pulihkan Lengkap, Statistik Mengetik Lokal, Pembaruan Otomatis via GitHub Releases, serta Login Google & Verifikasi Perangkat Firebase.
