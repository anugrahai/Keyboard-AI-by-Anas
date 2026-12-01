package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.Gravity;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Fitur Workstation AI Inti (UI selaras UiKit, 100% FileManagerActivity, aman lifecycle, tanpa tombol Tutup).
 */
public final class AiPowerToolsUI {

    public static final int REQ_VISION_IMAGE = 9701;
    public static final int REQ_MEETING_AUDIO = 9702;
    public static final int REQ_BATCH_FOLDER = 9703;

    private static String pendingVisionPrompt = "";

    private AiPowerToolsUI() {}

    // 1. AI MEMORY & PROFIL PRIBADI
    public static void showMemoryDialog(final Activity act, final SharedPreferences prefs) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(act, 14);
        box.setPadding(p, p, p, p);

        final CheckBox cb = new CheckBox(act);
        cb.setText("Aktifkan Memori Profil AI di semua percakapan & agen");
        cb.setChecked(prefs.getBoolean("ai_memory_enabled", true));
        UiKit.styleCheckBox(act, cb, prefs);
        box.addView(cb);

        final EditText et = new EditText(act);
        et.setHint("Tulis info diri/kebiasaan Anda (contoh: Developer Java & Lua Jieshuo, suka jawaban langsung ke inti).");
        et.setText(prefs.getString("ai_user_memory", ""));
        et.setMinLines(4);
        et.setGravity(Gravity.TOP | Gravity.START);
        UiKit.styleEditText(act, et, prefs);
        box.addView(et);

        UiKit.dialog(act, prefs)
                .setTitle("Memori & Profil Pribadi AI")
                .setView(box)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan Memori", (d, w) -> {
                    prefs.edit()
                            .putBoolean("ai_memory_enabled", cb.isChecked())
                            .putString("ai_user_memory", et.getText().toString().trim())
                            .apply();
                    Toast.makeText(act, "Memori AI disimpan.", Toast.LENGTH_SHORT).show();
                }).show();
    }

    // 2. STUDIO AGEN KUSTOM
    public interface ChatLauncher {
        void openChat(String title, String systemPrompt);
    }

    public static void showCustomAgentsDialog(final Activity act, final SharedPreferences prefs,
                                              final ChatLauncher launcher) {
        try {
            final JSONArray arr = new JSONArray(prefs.getString("ai_custom_agents", getDefaultAgentsJson()));
            String[] labels = new String[arr.length() + 1];
            labels[0] = "+ Buat Agen AI Kustom Baru";
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                labels[i + 1] = o.optString("name", "Agen");
            }

            UiKit.dialog(act, prefs)
                    .setTitle("Studio Agen Kustom (" + arr.length() + ")")
                    .setItems(labels, (d, which) -> {
                        if (which == 0) {
                            showCreateAgentDialog(act, prefs, arr, launcher);
                        } else {
                            final int idx = which - 1;
                            final JSONObject ag = arr.optJSONObject(idx);
                            if (ag == null) return;
                            String name = ag.optString("name", "Agen");
                            String sys = ag.optString("prompt", "");
                            UiKit.dialog(act, prefs)
                                    .setTitle(name)
                                    .setMessage("Instruksi Sistem:\n" + sys)
                                    .setPositiveButton("Mulai Chat dengan Agen Ini", (d2, w2) -> launcher.openChat(name, sys))
                                    .setNegativeButton("Hapus Agen", (d2, w2) -> {
                                        UiKit.dialog(act, prefs)
                                                .setTitle("Hapus Agen?")
                                                .setMessage("Hapus agen \"" + name + "\"?")
                                                .setNegativeButton("Batal", null)
                                                .setPositiveButton("Hapus", (d3, w3) -> {
                                                    arr.remove(idx);
                                                    prefs.edit().putString("ai_custom_agents", arr.toString()).apply();
                                                    Toast.makeText(act, "Agen dihapus.", Toast.LENGTH_SHORT).show();
                                                }).show();
                                    })
                                    .show();
                        }
                    })
                    .show();
        } catch (Exception e) {
            Toast.makeText(act, "Gagal muat agen: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static void showCreateAgentDialog(Activity act, SharedPreferences prefs,
                                              JSONArray arr, ChatLauncher launcher) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(act, 14);
        box.setPadding(p, p, p, p);

        EditText etName = new EditText(act);
        etName.setHint("Nama Agen (mis. Mentor Lua Jieshuo)");
        UiKit.styleEditText(act, etName, prefs);
        box.addView(etName);

        EditText etPrompt = new EditText(act);
        etPrompt.setHint("Peran & aturan agen...");
        etPrompt.setMinLines(4);
        UiKit.styleEditText(act, etPrompt, prefs);
        box.addView(etPrompt);

        UiKit.dialog(act, prefs)
                .setTitle("Buat Agen Kustom")
                .setView(box)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan & Pakai", (d, w) -> {
                    String n = etName.getText().toString().trim();
                    String pr = etPrompt.getText().toString().trim();
                    if (n.isEmpty() || pr.isEmpty()) {
                        Toast.makeText(act, "Nama dan instruksi wajib diisi.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        arr.put(new JSONObject().put("name", n).put("prompt", pr));
                        prefs.edit().putString("ai_custom_agents", arr.toString()).apply();
                        launcher.openChat(n, pr);
                    } catch (Exception ignored) {}
                }).show();
    }

    private static String getDefaultAgentsJson() {
        return "["
                + "{\"name\":\"Ahli Lua Screen Reader Jieshuo\",\"prompt\":\"Kamu pakar scripting Lua untuk pembaca layar Android Jieshuo. Berikan kode Lua yang aman, ringan, komentar jelas, dan tidak crash.\"},"
                + "{\"name\":\"Senior Java Android Studio\",\"prompt\":\"Kamu engineer Java Android senior. Fokus solusi efisien RAM, nol duplikasi, dan siap compile di Android SDK.\"},"
                + "{\"name\":\"Konsultan Bisnis & Copywriter\",\"prompt\":\"Kamu ahli pemasaran dan CS toko online. Buat teks promosi dan balasan pelanggan yang ramah serta meyakinkan.\"}"
                + "]";
    }

    // 3. AI VISION (FOTO, STRUK -> CSV, SCREENSHOT ERROR) — Provider terpisah (tanpa Grok) + Galeri
    public static void launchVisionChooser(final Activity act) {
        launchVisionChooser(act, null);
    }

    public static void launchVisionChooser(final Activity act, final Uri sharedImageUri) {
        final SharedPreferences prefs = OfficeUtils.mainPrefs(act);
        final int p = UiKit.dp(act, 12);

        ScrollView sv = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, UiKit.dp(act, 8), p, p);

        TextView tvHead = new TextView(act);
        tvHead.setText("PROVIDER GAMBAR (TERPISAH DARI CHAT)");
        tvHead.setTextColor(UiKit.ACCENT_AI);
        tvHead.setTextSize(12);
        tvHead.setTypeface(null, Typeface.BOLD);
        tvHead.setPadding(0, 0, 0, UiKit.dp(act, 4));
        root.addView(tvHead);

        final Button btnVisProv = new Button(act);
        final Button btnVisModel = new Button(act);
        final TextView tvKeyInfo = new TextView(act);
        tvKeyInfo.setTextSize(12);
        tvKeyInfo.setPadding(0, UiKit.dp(act, 2), 0, UiKit.dp(act, 10));

        final Runnable refreshVisionHeader = () -> {
            String vp = AiEngine.getVisionProvider(act, prefs);
            String vm = AiEngine.getVisionModel(act, prefs, vp);
            String key = AiEngine.resolveApiKey(act, prefs, vp);
            btnVisProv.setText("Provider Gambar: " + vp);
            btnVisModel.setText("Model Gambar: " + vm);
            tvKeyInfo.setText(key.isEmpty()
                    ? "Kunci API " + vp + ": Belum diisi (isi di Setelan API)"
                    : "Kunci API " + vp + ": Terpasang dan siap pakai");
            tvKeyInfo.setTextColor(key.isEmpty() ? UiKit.ACCENT_WARM : UiKit.ACCENT_OFFICE);
        };

        UiKit.styleButton(act, btnVisProv, UiKit.ACCENT_KB);
        UiKit.styleButton(act, btnVisModel, UiKit.ACCENT_AI_ALT);
        refreshVisionHeader.run();

        btnVisProv.setOnClickListener(v -> {
            final String[] provs = AiEngine.getVisionProviders();
            String[] labels = new String[provs.length];
            for (int i = 0; i < provs.length; i++) {
                boolean hasKey = !AiEngine.resolveApiKey(act, prefs, provs[i]).isEmpty();
                labels[i] = provs[i] + (hasKey ? " (Key Ada)" : " (Key Kosong)");
            }
            UiKit.dialog(act, prefs)
                    .setTitle("Pilih Provider Gambar (AI Vision)")
                    .setItems(labels, (d, idx) -> {
                        String chosen = provs[idx];
                        prefs.edit()
                                .putString(AiEngine.PREF_VISION_PROVIDER, chosen)
                                .remove(AiEngine.PREF_VISION_MODEL)
                                .apply();
                        refreshVisionHeader.run();
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        });

        btnVisModel.setOnClickListener(v -> {
            final String vp = AiEngine.getVisionProvider(act, prefs);
            final String[] choices = getVisionModelChoices(vp);
            UiKit.dialog(act, prefs)
                    .setTitle("Pilih Model Vision (" + vp + ")")
                    .setItems(choices, (d, idx) -> {
                        String picked = choices[idx];
                        if (picked.startsWith("Ketik")) {
                            EditText edM = new EditText(act);
                            edM.setHint("Contoh: " + AiEngine.getVisionModel(act, prefs, vp));
                            UiKit.styleEditText(act, edM, prefs);
                            UiKit.dialog(act, prefs)
                                    .setTitle("Model Vision Manual")
                                    .setView(edM)
                                    .setNegativeButton("Batal", null)
                                    .setPositiveButton("Simpan", (d2, w2) -> {
                                        String m = edM.getText().toString().trim();
                                        if (!m.isEmpty()) {
                                            prefs.edit().putString(AiEngine.PREF_VISION_MODEL, m).apply();
                                            refreshVisionHeader.run();
                                        }
                                    }).show();
                        } else {
                            prefs.edit().putString(AiEngine.PREF_VISION_MODEL, picked).apply();
                            refreshVisionHeader.run();
                        }
                    })
                    .setNegativeButton("Batal", null)
                    .show();
        });

        root.addView(btnVisProv);
        root.addView(btnVisModel);
        root.addView(tvKeyInfo);

        TextView tvMode = new TextView(act);
        tvMode.setText(sharedImageUri != null ? "PILIH MODE ANALISIS FOTO TERKIRIM" : "PILIH MODE ANALISIS (BUKA GALERI)");
        tvMode.setTextColor(UiKit.ACCENT_OFFICE);
        tvMode.setTextSize(12);
        tvMode.setTypeface(null, Typeface.BOLD);
        tvMode.setPadding(0, UiKit.dp(act, 2), 0, UiKit.dp(act, 6));
        root.addView(tvMode);

        final String[] presets = {
                "Deskripsikan Detail Gambar / Foto (Ramah Tunanetra)",
                "Baca Screenshot Error Coding / HP & Beri Solusinya",
                "Scan Struk / Nota -> Format Tabel CSV Excel",
                "Baca Semua Teks & Tabel dari Foto Dokumen",
                "Pertanyaan Bebas tentang Gambar..."
        };
        final String[] presetPrompts = {
                "Jelaskan langsung isi gambar atau foto ini secara detail, urut, dan jelas agar mudah dibayangkan tunanetra (sebutkan objek, posisi, warna, suasana, serta teks bila terlihat). ATURAN MUTLAK: Mulai langsung dengan isi gambar tanpa kata pengantar apa pun seperti 'Berikut adalah', 'Berikut ini', 'Tentu', atau 'Baik', dan jangan gunakan tanda bintang atau Markdown.",
                "Jelaskan langsung isi screenshot error atau tampilan layar ini: sebutkan pesan error, penyebab, dan langkah perbaikan tanpa kata pengantar seperti 'Berikut' dan tanpa tanda bintang Markdown.",
                "Ekstrak seluruh item, qty, harga, dan total dari foto struk/nota ini menjadi format tabel CSV yang rapi.",
                "Transkripsikan langsung seluruh teks dan isi dokumen pada gambar ini secara akurat tanpa kata pengantar seperti 'Berikut' dan tanpa simbol Markdown."
        };

        sv.addView(root);
        final boolean[] launchedAction = {false};
        final AlertDialog mainDlg = UiKit.dialog(act, prefs)
                .setTitle("AI Vision — Pembaca Gambar")
                .setView(sv)
                .setNegativeButton("Batal", null)
                .create();

        for (int i = 0; i < presets.length; i++) {
            final int idx = i;
            Button b = new Button(act);
            b.setText(presets[i]);
            UiKit.styleButton(act, b, idx == 0 ? UiKit.ACCENT_OFFICE : UiKit.ACCENT_SYSTEM);
            b.setOnClickListener(v -> {
                if (idx < 4) {
                    pendingVisionPrompt = presetPrompts[idx];
                    launchedAction[0] = true;
                    mainDlg.dismiss();
                    if (sharedImageUri != null) {
                        handleVisionImageResult(act, prefs, sharedImageUri);
                    } else {
                        pickImage(act);
                    }
                } else {
                    EditText ed = new EditText(act);
                    ed.setHint("Tulis pertanyaan tentang gambar yang akan dipilih...");
                    UiKit.styleEditText(act, ed, prefs);
                    UiKit.dialog(act, prefs)
                            .setTitle("Prompt Vision Bebas")
                            .setView(ed)
                            .setNegativeButton("Batal", null)
                            .setPositiveButton(sharedImageUri != null ? "Analisis Sekarang" : "Buka Galeri", (d2, w2) -> {
                                pendingVisionPrompt = ed.getText().toString().trim();
                                if (pendingVisionPrompt.isEmpty()) pendingVisionPrompt = "Jelaskan gambar ini.";
                                launchedAction[0] = true;
                                mainDlg.dismiss();
                                if (sharedImageUri != null) {
                                    handleVisionImageResult(act, prefs, sharedImageUri);
                                } else {
                                    pickImage(act);
                                }
                            }).show();
                }
            });
            root.addView(b);
        }

        mainDlg.setOnDismissListener(d -> {
            if (!launchedAction[0] && isShareHost(act)) {
                try { act.finish(); } catch (Throwable ignored) {}
            }
        });
        mainDlg.show();
    }

    private static String[] getVisionModelChoices(String vp) {
        if ("DeepSeek".equals(vp)) {
            return new String[]{"deepseek-flash", "Ketik Model Manual..."};
        }
        if ("OpenAI".equals(vp)) {
            return new String[]{"gpt-4o-mini", "gpt-4o", "gpt-4.1-mini", "gpt-4.1", "Ketik Model Manual..."};
        }
        if ("Groq (Cepat)".equals(vp)) {
            return new String[]{"meta-llama/llama-4-scout-17b-16e-instruct", "meta-llama/llama-4-maverick-17b-128e-instruct", "Ketik Model Manual..."};
        }
        if ("OpenRouter".equals(vp)) {
            return new String[]{"google/gemini-2.0-flash-001", "deepseek/deepseek-flash", "openai/gpt-4o-mini", "Ketik Model Manual..."};
        }
        return new String[]{"gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-pro", "Ketik Model Manual..."};
    }

    private static boolean isShareHost(Activity act) {
        return act != null && "ShareReceiverActivity".equals(act.getClass().getSimpleName());
    }

    private static void pickImage(Activity act) {
        OfficeUtils.launchGalleryImagePicker(act, REQ_VISION_IMAGE, "Pilih Foto dari Galeri — AI Vision");
    }

    public static void handleVisionImageResult(final Activity act, final SharedPreferences prefs, final Uri uri) {
        if (uri == null || !UiKit.isActivityAlive(act)) return;
        final AlertDialog wait = showWaitDialog(act, prefs, "AI Vision Menganalisis Gambar...");
        new Thread(() -> {
            Bitmap bmp = null;
            try (InputStream in = OfficeUtils.openRead(act, uri)) {
                bmp = BitmapFactory.decodeStream(in);
                if (bmp == null) throw new IllegalStateException("Format gambar tidak didukung.");
                int maxDim = 1280;
                if (bmp.getWidth() > maxDim || bmp.getHeight() > maxDim) {
                    float scale = Math.min((float) maxDim / bmp.getWidth(), (float) maxDim / bmp.getHeight());
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * scale),
                            Math.round(bmp.getHeight() * scale), true);
                    if (scaled != bmp) bmp.recycle();
                    bmp = scaled;
                }
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, bos);
                String b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP);
                AiEngine.visionPrompt(act, prefs,
                        "Kamu adalah asisten pendeskripsi gambar yang sangat teliti dan ramah pembaca layar. "
                                + "ATURAN WAJIB: Mulai kalimat pertama langsung mendeskripsikan apa yang terlihat pada gambar (contoh: 'Gambar menampilkan...' atau langsung objek utamanya). "
                                + "DILARANG KERAS menulis kata pembuka atau penutup seperti 'Berikut adalah', 'Berikut deskripsi', 'Baik', 'Tentu', 'Semoga membantu'. "
                                + "DILARANG menggunakan tanda bintang atau format Markdown.",
                        pendingVisionPrompt, b64, "image/jpeg",
                        new AiEngine.TextCallback() {
                            @Override public void onSuccess(String text) {
                                dismiss(wait);
                                String cleaned = OfficeAiHelper.cleanPlainVisionOutput(text);
                                showResultDialog(act, "Hasil AI Vision", cleaned);
                            }
                            @Override public void onError(String err) {
                                dismiss(wait);
                                showResultDialog(act, "Gagal AI Vision", err);
                            }
                        });
            } catch (final Exception e) {
                act.runOnUiThread(() -> {
                    dismiss(wait);
                    if (UiKit.isActivityAlive(act)) {
                        Toast.makeText(act, "Error gambar: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        if (isShareHost(act)) {
                            try { act.finish(); } catch (Throwable ignored) {}
                        }
                    }
                });
            } finally {
                if (bmp != null && !bmp.isRecycled()) {
                    try { bmp.recycle(); } catch (Throwable ignored) {}
                }
            }
        }).start();
    }

    // 4. AI NOTULEN RAPAT / RINGKAS AUDIO (MULTI-PROVIDER: GEMINI, GROK xAI, GROQ, OPENAI, DEEPSEEK, WHISPER OFFLINE)
    private static final String PREF_MEETING_AUDIO_PROV = "meeting_audio_provider";

    private static String[] getMeetingAudioProviders() {
        return new String[]{
                "Google Gemini",
                "Grok (xAI)",
                "Groq (Cepat)",
                "OpenAI",
                "DeepSeek",
                WhisperOfflineManager.PROVIDER_OFFLINE
        };
    }

    private static String getSelectedMeetingProvider(SharedPreferences prefs) {
        String saved = prefs != null ? prefs.getString(PREF_MEETING_AUDIO_PROV, "") : "";
        if (!saved.isEmpty()) {
            for (String p : getMeetingAudioProviders()) {
                if (p.equals(saved)) return p;
            }
        }
        String wsp = prefs != null ? prefs.getString("whisperProvider", "Google Gemini") : "Google Gemini";
        if ("Transkripsi Gemini".equals(wsp)) return "Google Gemini";
        for (String p : getMeetingAudioProviders()) {
            if (p.equals(wsp)) return wsp;
        }
        return "Google Gemini";
    }

    private static boolean isAudioProviderReady(Activity act, SharedPreferences prefs, String prov) {
        if (WhisperOfflineManager.PROVIDER_OFFLINE.equals(prov)) {
            return AuthManager.isPremiumActive(act)
                    && WhisperOfflineManager.isModelInstalled(act, WhisperOfflineManager.getSelectedModelFileName(prefs));
        }
        return !AiEngine.resolveApiKey(act, prefs, prov).isEmpty();
    }

    public static void showMeetingMinutesDialog(final Activity act, final SharedPreferences prefs) {
        ScrollView sv = new ScrollView(act);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(act, 14);
        root.setPadding(p, UiKit.dp(act, 10), p, UiKit.dp(act, 10));

        final Button btnProv = new Button(act);
        final Runnable refreshProv = () -> {
            String cur = getSelectedMeetingProvider(prefs);
            boolean ready = isAudioProviderReady(act, prefs, cur);
            btnProv.setText("Provider Audio: " + cur + (ready ? " [Siap]" : " [Belum Siap]"));
        };
        refreshProv.run();
        UiKit.styleButton(act, btnProv, UiKit.ACCENT_KB);
        root.addView(btnProv);

        btnProv.setOnClickListener(v -> showMeetingAudioProviderChooser(act, prefs, chosen -> {
            prefs.edit().putString(PREF_MEETING_AUDIO_PROV, chosen).apply();
            refreshProv.run();
        }));

        Button btnPaste = new Button(act);
        btnPaste.setText("Tempel Transkrip / Catatan Rapat -> Buat Notulen dan To-Do");
        UiKit.styleButton(act, btnPaste, UiKit.ACCENT_OFFICE);
        root.addView(btnPaste);

        Button btnPickAudio = new Button(act);
        btnPickAudio.setText("Pilih Berkas Audio -> Transkrip dan Notulen AI");
        UiKit.styleButton(act, btnPickAudio, UiKit.ACCENT_AI);
        root.addView(btnPickAudio);

        sv.addView(root);
        final AlertDialog dlg = UiKit.dialog(act, prefs)
                .setTitle("AI Notulen Rapat dan Audio")
                .setView(sv)
                .setNegativeButton("Tutup", null)
                .create();

        btnPaste.setOnClickListener(v -> {
            dlg.dismiss();
            EditText ed = new EditText(act);
            ed.setHint("Tempel catatan mentah rapat / kuliah / materi...");
            ed.setMinLines(5);
            UiKit.styleEditText(act, ed, prefs);
            UiKit.dialog(act, prefs)
                    .setTitle("Buat Notulen Rapat AI")
                    .setView(ed)
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Proses Notulen", (d2, w2) -> {
                        String t = ed.getText().toString().trim();
                        if (t.isEmpty()) return;
                        AlertDialog wait = showWaitDialog(act, prefs, "Menyusun Notulen...");
                        AiEngine.singlePrompt(act, prefs,
                                "Susun teks mentah menjadi Notulen Rapat rapi tanpa simbol Markdown atau kalimat pembuka 'Berikut': 1) Ringkasan Utama, 2) Keputusan Penting, 3) Daftar Tugas (To-Do List).",
                                t, new AiEngine.TextCallback() {
                                    @Override public void onSuccess(String text) {
                                        dismiss(wait);
                                        showResultDialog(act, "Notulen Rapat AI", OfficeAiHelper.cleanPlainVisionOutput(text));
                                    }
                                    @Override public void onError(String err) {
                                        dismiss(wait);
                                        showResultDialog(act, "Gagal", err);
                                    }
                                });
                    }).show();
        });

        btnPickAudio.setOnClickListener(v -> {
            String curProv = getSelectedMeetingProvider(prefs);
            if (!isAudioProviderReady(act, prefs, curProv)) {
                Toast.makeText(act, "API Key / model " + curProv + " belum siap. Pilih provider lain atau isi kunci di Setelan API.", Toast.LENGTH_LONG).show();
                return;
            }
            dlg.dismiss();
            OfficeUtils.launchFilePicker(act, REQ_MEETING_AUDIO, "audio", "Pilih Berkas Audio Rapat");
        });

        dlg.show();
    }

    private interface ProviderPickCallback { void onPicked(String provider); }

    private static void showMeetingAudioProviderChooser(final Activity act, final SharedPreferences prefs, final ProviderPickCallback cb) {
        final String[] provs = getMeetingAudioProviders();
        final String[] labels = new String[provs.length];
        for (int i = 0; i < provs.length; i++) {
            labels[i] = provs[i] + (isAudioProviderReady(act, prefs, provs[i]) ? " [Siap]" : " [Belum Ada Key]");
        }
        AlertDialog.Builder b = UiKit.dialog(act, prefs)
                .setTitle("Pilih Provider Pengenal Audio")
                .setItems(labels, (d, idx) -> cb.onPicked(provs[idx]))
                .setNegativeButton("Batal", (d, w) -> {
                    if (isShareHost(act)) { try { act.finish(); } catch (Throwable ignored) {} }
                });
        AlertDialog dlg = b.create();
        dlg.setOnCancelListener(d -> {
            if (isShareHost(act)) { try { act.finish(); } catch (Throwable ignored) {} }
        });
        dlg.show();
    }

    public static void handleMeetingAudioResult(final Activity act, final SharedPreferences prefs, final Uri uri) {
        if (uri == null || !UiKit.isActivityAlive(act)) return;
        if (isShareHost(act)) {
            showMeetingAudioProviderChooser(act, prefs, chosen -> {
                prefs.edit().putString(PREF_MEETING_AUDIO_PROV, chosen).apply();
                processMeetingAudioWithProvider(act, prefs, uri, chosen);
            });
        } else {
            processMeetingAudioWithProvider(act, prefs, uri, getSelectedMeetingProvider(prefs));
        }
    }

    private static void processMeetingAudioWithProvider(final Activity act, final SharedPreferences prefs, final Uri uri, final String provider) {
        if (WhisperOfflineManager.PROVIDER_OFFLINE.equals(provider)) {
            if (!AuthManager.isPremiumActive(act)) {
                AuthManager.showPremiumRequiredDialog(act, "Whisper Offline (Lokal)", () -> {
                    if (isShareHost(act)) { try { act.finish(); } catch (Throwable ignored) {} }
                });
                return;
            }
            String mFile = WhisperOfflineManager.getSelectedModelFileName(prefs);
            if (!WhisperOfflineManager.isModelInstalled(act, mFile)) {
                Toast.makeText(act, "Model Whisper Offline belum diunduh. Pilih di Setelan Audio atau unduh dahulu.", Toast.LENGTH_LONG).show();
                if (isShareHost(act)) { try { act.finish(); } catch (Throwable ignored) {} }
                return;
            }
        } else {
            String key = AiEngine.resolveApiKey(act, prefs, provider);
            if (key.isEmpty()) {
                Toast.makeText(act, "API Key " + provider + " belum diisi di Otak AI / Setelan API.", Toast.LENGTH_LONG).show();
                if (isShareHost(act)) { try { act.finish(); } catch (Throwable ignored) {} }
                return;
            }
        }

        final AlertDialog wait = showWaitDialog(act, prefs, provider + " Memproses Audio Rapat...");
        new Thread(() -> {
            File tmpInput = null;
            File tmpConv = null;
            try {
                String guessExt = guessAudioExt(act, uri);
                tmpInput = new File(act.getCacheDir(), "meeting_src_" + System.currentTimeMillis() + guessExt);
                long copied = 0L;
                try (InputStream in = OfficeUtils.openRead(act, uri);
                     FileOutputStream fos = new FileOutputStream(tmpInput)) {
                    byte[] buf = new byte[8192];
                    int n;
                    long maxBytes = "Google Gemini".equals(provider) ? (16L * 1024 * 1024) : (25L * 1024 * 1024);
                    while ((n = in.read(buf)) != -1) {
                        copied += n;
                        if (copied > maxBytes) {
                            throw new IllegalStateException("Ukuran audio melebihi batas (" + (maxBytes / (1024 * 1024)) + " MB) untuk " + provider + ".");
                        }
                        fos.write(buf, 0, n);
                    }
                }

                if ("Google Gemini".equals(provider)) {
                    String geminiKey = AiEngine.resolveApiKey(act, prefs, "Google Gemini");
                    byte[] rawBytes = readAllBytes(tmpInput);
                    String b64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP);
                    String mime = mimeFromExt(guessExt);

                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text",
                            "Dengarkan audio ini lalu keluarkan langsung hasil dalam teks biasa tanpa kata pengantar 'Berikut' dan tanpa simbol Markdown (*, **, #):\n"
                                    + "1) Ringkasan Isi\n2) Poin Keputusan\n3) Daftar Tindak Lanjut (To-Do)\n4) Transkrip Singkat"));
                    parts.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", mime).put("data", b64)));
                    JSONObject req = new JSONObject().put("contents",
                            new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));

                    String model = prefs.getString("whisper_model", "gemini-2.0-flash");
                    if (!model.startsWith("gemini")) model = "gemini-2.0-flash";
                    String raw = AiEngine.httpPostJson(
                            new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + geminiKey),
                            null, req.toString());
                    JSONObject resp = new JSONObject(raw);
                    String out = resp.getJSONArray("candidates").getJSONObject(0)
                            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text");
                    final String cleanOut = OfficeAiHelper.cleanPlainVisionOutput(out);
                    act.runOnUiThread(() -> {
                        dismiss(wait);
                        showResultDialog(act, "Notulen Audio (" + provider + ")", cleanOut);
                    });
                    return;
                }

                // Tahap 1: Transkrip Audio lewat Grok / Groq / OpenAI / DeepSeek / Whisper Offline
                final String transcript;
                if ("Grok (xAI)".equals(provider)) {
                    String key = AiEngine.resolveApiKey(act, prefs, "Grok (xAI)");
                    final String[] holder = new String[2];
                    final CountDownLatch latch = new CountDownLatch(1);
                    JaringanAPI.kirimAudioKeGrokSTT(act, prefs, tmpInput.getAbsolutePath(), key, new JaringanAPI.AudioCallback() {
                        @Override public void onSuccess(String text) { holder[0] = text; latch.countDown(); }
                        @Override public void onError(String err) { holder[1] = err; latch.countDown(); }
                    });
                    if (!latch.await(120, TimeUnit.SECONDS)) throw new IllegalStateException("Timeout menunggu respon Grok STT.");
                    if (holder[1] != null) throw new IllegalStateException(holder[1]);
                    transcript = holder[0] != null ? holder[0].trim() : "";
                } else if ("OpenAI".equals(provider) || "Groq (Cepat)".equals(provider)) {
                    String key = AiEngine.resolveApiKey(act, prefs, provider);
                    String endpoint = "Groq (Cepat)".equals(provider)
                            ? "https://api.groq.com/openai/v1/audio/transcriptions"
                            : "https://api.openai.com/v1/audio/transcriptions";
                    String model = "Groq (Cepat)".equals(provider) ? "whisper-large-v3-turbo" : "whisper-1";
                    String savedMod = prefs.getString("whisper_model", "");
                    if ("Groq (Cepat)".equals(provider) && savedMod.contains("whisper-large")) model = savedMod;
                    if ("OpenAI".equals(provider) && (savedMod.contains("whisper-1") || savedMod.contains("transcribe"))) model = savedMod;
                    transcript = transcribeMultipartWhisper(tmpInput, guessExt, key, model, endpoint);
                } else if ("DeepSeek".equals(provider)) {
                    String key = AiEngine.resolveApiKey(act, prefs, "DeepSeek");
                    tmpConv = new File(act.getCacheDir(), "meeting_ds_" + System.currentTimeMillis() + ".wav");
                    convertAudioWithFfmpeg(tmpInput, tmpConv, false);
                    transcript = JaringanAPI.kirimAudioKeDeepSeekASR(tmpConv.getAbsolutePath(), key);
                } else {
                    tmpConv = new File(act.getCacheDir(), "meeting_wsp_" + System.currentTimeMillis() + ".pcm");
                    convertAudioWithFfmpeg(tmpInput, tmpConv, true);
                    transcript = WhisperOfflineManager.transcribePcmFile(act, prefs, tmpConv.getAbsolutePath());
                }

                if (transcript == null || transcript.trim().isEmpty()) {
                    throw new IllegalStateException("Tidak ada ucapan yang berhasil dikenali dari berkas audio ini.");
                }

                // Tahap 2: Susun Notulen Rapat memakai AI aktif + tampilkan transkrip
                final String sysSummary = "Susun transkrip audio rapat berikut menjadi ringkasan rapi dalam Bahasa Indonesia tanpa kata pengantar 'Berikut' dan tanpa simbol Markdown (*, **, #). Bagi jelas: 1) Ringkasan Utama, 2) Keputusan Penting, 3) Daftar Tindak Lanjut (To-Do).";
                act.runOnUiThread(() -> {
                    if (wait != null && wait.isShowing()) {
                        wait.setMessage("Menyusun Notulen dari transkrip " + provider + "...");
                    }
                    AiEngine.singlePrompt(act, prefs, sysSummary, transcript, new AiEngine.TextCallback() {
                        @Override public void onSuccess(String summary) {
                            dismiss(wait);
                            String combined = OfficeAiHelper.cleanPlainVisionOutput(summary)
                                    + "\n\nTranskrip Lengkap (" + provider + "):\n" + transcript.trim();
                            showResultDialog(act, "Notulen Audio (" + provider + ")", combined);
                        }
                        @Override public void onError(String err) {
                            dismiss(wait);
                            showResultDialog(act, "Transkrip Audio (" + provider + ")",
                                    transcript.trim() + "\n\nCatatan Ringkasan AI: " + err);
                        }
                    });
                });
            } catch (final Exception e) {
                act.runOnUiThread(() -> {
                    dismiss(wait);
                    showResultDialog(act, "Gagal Audio AI (" + provider + ")", e.getMessage());
                });
            } finally {
                if (tmpInput != null && tmpInput.exists()) try { tmpInput.delete(); } catch (Throwable ignored) {}
                if (tmpConv != null && tmpConv.exists()) try { tmpConv.delete(); } catch (Throwable ignored) {}
            }
        }).start();
    }

    private static String transcribeMultipartWhisper(File audioFile, String ext, String apiKey, String model, String urlStr) throws Exception {
        String boundary = "---MeetingWhisperBoundary" + System.currentTimeMillis();
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setDoOutput(true);
        conn.setRequestMethod("POST");
        conn.setRequestProperty("Authorization", "Bearer " + apiKey);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        conn.setConnectTimeout(25000);
        conn.setReadTimeout(120000);

        DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
        dos.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"model\"\r\n\r\n" + model + "\r\n");
        dos.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"response_format\"\r\n\r\njson\r\n");
        dos.writeBytes("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio" + ext + "\"\r\nContent-Type: " + mimeFromExt(ext) + "\r\n\r\n");
        try (FileInputStream fis = new FileInputStream(audioFile)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) dos.write(buf, 0, n);
        }
        dos.writeBytes("\r\n--" + boundary + "--\r\n");
        dos.flush();
        dos.close();

        int code = conn.getResponseCode();
        InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder res = new StringBuilder();
        if (stream != null) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) res.append(line);
            }
        }
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("HTTP " + code + ": " + res);
        }
        return new JSONObject(res.toString()).optString("text", "").trim();
    }

    private static void convertAudioWithFfmpeg(File input, File output, boolean rawPcm) throws Exception {
        String cmd = rawPcm
                ? ("-y -i \"" + input.getAbsolutePath() + "\" -vn -ar 16000 -ac 1 -f s16le \"" + output.getAbsolutePath() + "\"")
                : ("-y -i \"" + input.getAbsolutePath() + "\" -vn -ar 16000 -ac 1 -f wav \"" + output.getAbsolutePath() + "\"");
        FFmpegSession session = FFmpegKit.execute(cmd);
        if (!ReturnCode.isSuccess(session.getReturnCode()) || !output.exists() || output.length() == 0) {
            throw new IllegalStateException("Gagal mengonversi format audio dengan FFmpeg.");
        }
    }

    private static byte[] readAllBytes(File f) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static String guessAudioExt(Activity act, Uri uri) {
        String p = uri.toString().toLowerCase(Locale.ROOT);
        if (p.endsWith(".mp3")) return ".mp3";
        if (p.endsWith(".wav")) return ".wav";
        if (p.endsWith(".ogg") || p.endsWith(".opus")) return ".ogg";
        if (p.endsWith(".flac")) return ".flac";
        if (p.endsWith(".aac")) return ".aac";
        if (p.endsWith(".webm")) return ".webm";
        String mime = act.getContentResolver().getType(uri);
        if (mime != null) {
            String m = mime.toLowerCase(Locale.ROOT);
            if (m.contains("mpeg") || m.contains("mp3")) return ".mp3";
            if (m.contains("wav")) return ".wav";
            if (m.contains("ogg") || m.contains("opus")) return ".ogg";
            if (m.contains("flac")) return ".flac";
            if (m.contains("webm")) return ".webm";
        }
        return ".m4a";
    }

    private static String mimeFromExt(String ext) {
        if (".mp3".equals(ext)) return "audio/mpeg";
        if (".wav".equals(ext)) return "audio/wav";
        if (".ogg".equals(ext)) return "audio/ogg";
        if (".flac".equals(ext)) return "audio/flac";
        if (".aac".equals(ext)) return "audio/aac";
        if (".webm".equals(ext)) return "audio/webm";
        return "audio/mp4";
    }

    // 5. AI ASISTEN BISNIS & CS TOKO
    public static void showBusinessAiDialog(final Activity act, final SharedPreferences prefs) {
        final String ordersRaw = prefs.getString("business_orders_json", "[]");
        final String[] opts = {
                "Analisis & Rekap Penjualan dari Catatan Pesanan",
                "Buat Balasan Follow-Up / Penagihan Ramah ke Pembeli",
                "Buat Caption Promosi WA / TikTok / IG"
        };
        UiKit.dialog(act, prefs)
                .setTitle("AI Asisten Bisnis & CS Toko")
                .setItems(opts, (d, which) -> {
                    EditText ed = new EditText(act);
                    ed.setHint("Tambahkan detail produk/promo/nama pembeli (opsional):");
                    UiKit.styleEditText(act, ed, prefs);
                    UiKit.dialog(act, prefs)
                            .setTitle(opts[which])
                            .setView(ed)
                            .setNegativeButton("Batal", null)
                            .setPositiveButton("Proses AI", (d2, w2) -> {
                                String extra = ed.getText().toString().trim();
                                AlertDialog wait = showWaitDialog(act, prefs, "AI Menyusun Materi Bisnis...");
                                String user = "Tugas: " + opts[which] + "\nDetail: " + extra
                                        + "\n\nData Pesanan Tersimpan:\n" + (ordersRaw.length() > 8000 ? ordersRaw.substring(0, 8000) : ordersRaw);
                                AiEngine.singlePrompt(act, prefs,
                                        "Kamu asisten bisnis dan CS toko online yang ramah, persuasif, dan teliti soal angka Rupiah.",
                                        user, new AiEngine.TextCallback() {
                                            @Override public void onSuccess(String text) { dismiss(wait); showResultDialog(act, "Hasil AI Bisnis", text); }
                                            @Override public void onError(String err) { dismiss(wait); showResultDialog(act, "Gagal", err); }
                                        });
                            }).show();
                })
                .show();
    }

    private static AlertDialog showWaitDialog(Activity act, SharedPreferences prefs, String title) {
        AlertDialog d = UiKit.dialog(act, prefs)
                .setTitle(title)
                .setMessage("AI sedang bekerja...")
                .setCancelable(false)
                .create();
        if (UiKit.isActivityAlive(act)) d.show();
        return d;
    }

    private static void dismiss(AlertDialog d) {
        try { if (d != null && d.isShowing()) d.dismiss(); } catch (Throwable ignored) {}
    }

    public static void showResultDialog(final Activity act, final String title, final String text) {
        if (!UiKit.isActivityAlive(act)) return;
        SharedPreferences prefs = OfficeUtils.mainPrefs(act);
        ScrollView sv = new ScrollView(act);
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(UiKit.textPrimary(prefs));
        tv.setTextSize(14);
        tv.setTextIsSelectable(true);
        int p = UiKit.dp(act, 14);
        tv.setPadding(p, p, p, p);
        sv.addView(tv);

        final TextToSpeech[] ttsRef = new TextToSpeech[1];
        AlertDialog dlg = UiKit.dialog(act, prefs)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Simpan (.txt)", (d, w) -> {
                    try {
                        java.io.File saved = OfficeUtils.saveTextToBackupFolder(act, "Teks & Catatan AI", title, text);
                        Toast.makeText(act, "Tersimpan ke: " + saved.getAbsolutePath(), Toast.LENGTH_LONG).show();
                    } catch (Exception e) {
                        Toast.makeText(act, "Gagal simpan: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Salin", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText(title, text));
                        Toast.makeText(act, "Disalin ke Clipboard.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Bacakan", null)
                .create();
        dlg.setOnDismissListener(d -> {
            if (ttsRef[0] != null) {
                try { ttsRef[0].stop(); ttsRef[0].shutdown(); } catch (Throwable ignored) {}
                ttsRef[0] = null;
            }
            if (isShareHost(act)) {
                try { act.finish(); } catch (Throwable ignored) {}
            }
        });
        dlg.setOnShowListener(d -> dlg.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            if (ttsRef[0] != null) {
                try { ttsRef[0].stop(); ttsRef[0].shutdown(); } catch (Throwable ignored) {}
            }
            String trimmed = text.length() > 3500 ? text.substring(0, 3500) : text;
            ttsRef[0] = new TextToSpeech(act, status -> {
                if (status == TextToSpeech.SUCCESS && ttsRef[0] != null) {
                    try { ttsRef[0].setLanguage(new Locale("id", "ID")); } catch (Throwable ignored) {}
                    ttsRef[0].speak(trimmed, TextToSpeech.QUEUE_FLUSH, null, "ai_power_read");
                }
            });
        }));
        dlg.show();
    }
}
