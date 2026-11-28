package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * AI Translator Studio Lengkap:
 * - Sumber: Paste / Ketik Teks, Input Suara, atau Buka File (.txt, .lua, .java, .md, .srt, .json)
 * - 18+ bahasa, Pilihan Gaya (Natural, Formal, Istilah IT/Coding, Subtitle .SRT)
 * - Auto-Chunk berantai untuk file panjang + tombol Batal, Baca TTS, Salin, Simpan File, & Bagikan.
 */
public class TranslatorStudioActivity extends Activity {

    private static final int REQ_OPEN_FILE = 9601;
    private static final int REQ_SAVE_FILE = 9602;
    private static final int REQ_VOICE_IN = 9603;

    private static final String[] LANGUAGES = {
            "Otomatis", "Indonesia", "Inggris (English)", "Arab", "Jepang", "Korea",
            "Mandarin", "Jerman", "Prancis", "Spanyol", "Melayu", "Jawa", "Sunda",
            "Aceh", "Belanda", "Rusia", "Turki", "Thailand", "Vietnam"
    };

    private static final String[] STYLES = {
            "Natural & Mengalir (Sehari-hari)",
            "Formal, Baku & Akademis",
            "Istilah IT / Coding (Jangan terjemahkan nama fungsi/variabel)",
            "Subtitle (.SRT — Pertahankan nomor & timestamp persis)",
            "Puitis & Sastra"
    };

    private SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean running = false;
    private volatile boolean cancelRequested = false;

    private String srcLang = "Otomatis";
    private String dstLang = "Indonesia";
    private String styleChoice = STYLES[0];

    private Button btnSrc, btnDst, btnStyle, btnTranslate;
    private EditText etSource, etResult;
    private TextView statusLabel;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, prefs);
        if (!AuthManager.isSignedIn()) {
            AuthManager.openLoginScreen(this);
            finish();
            return;
        }
        if (!AuthManager.isPremiumActive(this)) {
            AuthManager.showPremiumRequiredDialog(this, "AI Translator Studio Lengkap", null);
        }
        srcLang = prefs.getString("trans_studio_src", "Otomatis");
        dstLang = prefs.getString("trans_studio_dst", "Indonesia");
        buildUi();
        String incomingText = getIntent() != null ? getIntent().getStringExtra("extra_text") : null;
        if (incomingText != null && !incomingText.isEmpty() && etSource != null) {
            etSource.setText(incomingText);
        }
    }

    private void buildUi() {
        int bg = UiKit.bg(prefs);
        int surface = UiKit.surface(prefs);
        int surfaceAlt = UiKit.surfaceAlt(prefs);
        int txt = UiKit.textPrimary(prefs);
        int muted = UiKit.textMuted(prefs);
        int border = UiKit.border(prefs);
        int p = UiKit.dp(this, 12);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(bg);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p, p, p);

        TextView title = new TextView(this);
        title.setText("AI Translator Studio Lengkap");
        title.setTextColor(txt);
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        HorizontalScrollView optScroll = new HorizontalScrollView(this);
        optScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout optRow = new LinearLayout(this);
        optRow.setOrientation(LinearLayout.HORIZONTAL);
        optRow.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 6));

        btnSrc = OfficeUtils.makeChipButton(this, "Dari: " + srcLang, "Bahasa sumber", UiKit.ACCENT_KB, Color.WHITE, v -> pickLang(true));
        btnDst = OfficeUtils.makeChipButton(this, "Ke: " + dstLang, "Bahasa tujuan", UiKit.ACCENT_AI, Color.WHITE, v -> pickLang(false));
        btnStyle = OfficeUtils.makeChipButton(this, "Gaya: Natural", "Gaya terjemahan", surfaceAlt, txt, v -> pickStyle());
        Button btnSwap = OfficeUtils.makeChipButton(this, "Tukar Bahasa", "Tukar bahasa sumber dan tujuan", surfaceAlt, txt, v -> {
            if (!"Otomatis".equals(srcLang)) {
                String t = srcLang;
                srcLang = dstLang;
                dstLang = t;
                btnSrc.setText("Dari: " + srcLang);
                btnDst.setText("Ke: " + dstLang);
            }
        });

        optRow.addView(btnSrc);
        optRow.addView(btnSwap);
        optRow.addView(btnDst);
        optRow.addView(btnStyle);
        optScroll.addView(optRow);
        root.addView(optScroll);

        // Sumber Teks
        LinearLayout srcTools = new LinearLayout(this);
        srcTools.setOrientation(LinearLayout.HORIZONTAL);
        srcTools.addView(OfficeUtils.makeRowButton(this, "Buka Berkas", "Muat teks dari berkas txt, lua, srt, md, java",
                surfaceAlt, txt, v -> openTextFile()));
        srcTools.addView(OfficeUtils.makeRowButton(this, "Tempel", "Tempel teks dari Clipboard",
                surfaceAlt, txt, v -> pasteFromClipboard()));
        srcTools.addView(OfficeUtils.makeRowButton(this, "Suara", "Dikte suara",
                UiKit.ACCENT_AI_ALT, Color.WHITE, v -> startVoiceIn()));
        srcTools.addView(OfficeUtils.makeRowButton(this, "Bersihkan", "Kosongkan teks",
                surfaceAlt, txt, v -> { etSource.setText(""); etResult.setText(""); }));
        root.addView(srcTools);

        etSource = new EditText(this);
        etSource.setHint("Tempel, ketik, atau buka berkas yang mau diterjemahkan...");
        etSource.setTextColor(txt);
        etSource.setHintTextColor(muted);
        etSource.setBackground(UiKit.roundedBox(surface, border, UiKit.dp(this, 10), UiKit.dp(this, 1)));
        etSource.setPadding(p, p, p, p);
        etSource.setMinLines(5);
        etSource.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams lpSrc = new LinearLayout.LayoutParams(-1, -2);
        lpSrc.topMargin = UiKit.dp(this, 6);
        root.addView(etSource, lpSrc);

        btnTranslate = new Button(this);
        btnTranslate.setText("Terjemahkan Sekarang");
        UiKit.styleButton(this, btnTranslate, UiKit.ACCENT_AI);
        btnTranslate.setOnClickListener(v -> {
            if (running) {
                cancelRequested = true;
                statusLabel.setText("Membatalkan terjemahan...");
            } else {
                startTranslate();
            }
        });
        root.addView(btnTranslate);

        statusLabel = new TextView(this);
        statusLabel.setText("Siap menerjemahkan teks, berkas panjang, subtitle .SRT, hingga komentar kode.");
        statusLabel.setTextColor(muted);
        statusLabel.setTextSize(12);
        statusLabel.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 4));
        root.addView(statusLabel);

        etResult = new EditText(this);
        etResult.setHint("Hasil terjemahan akan muncul di sini...");
        etResult.setTextColor(txt);
        etResult.setHintTextColor(muted);
        etResult.setBackground(UiKit.roundedBox(surface, border, UiKit.dp(this, 10), UiKit.dp(this, 1)));
        etResult.setPadding(p, p, p, p);
        etResult.setMinLines(6);
        etResult.setGravity(Gravity.TOP | Gravity.START);
        root.addView(etResult);

        LinearLayout outTools = new LinearLayout(this);
        outTools.setOrientation(LinearLayout.HORIZONTAL);
        outTools.setPadding(0, UiKit.dp(this, 6), 0, 0);
        outTools.addView(OfficeUtils.makeRowButton(this, "Salin", "Salin hasil terjemahan",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> copyResult()));
        outTools.addView(OfficeUtils.makeRowButton(this, "Baca TTS", "Bacakan hasil terjemahan",
                UiKit.ACCENT_KB, Color.WHITE, v -> speakResult()));
        outTools.addView(OfficeUtils.makeRowButton(this, "Simpan", "Simpan hasil terjemahan ke berkas",
                UiKit.ACCENT_AI_ALT, Color.WHITE, v -> saveResultAs()));
        outTools.addView(OfficeUtils.makeRowButton(this, "Bagikan", "Bagikan hasil terjemahan",
                UiKit.ACCENT_WARM, Color.WHITE, v -> shareResult()));
        root.addView(outTools);

        sv.addView(root);
        setContentView(sv);
    }

    private void pickLang(final boolean isSrc) {
        String[] list = isSrc ? LANGUAGES : java.util.Arrays.copyOfRange(LANGUAGES, 1, LANGUAGES.length);
        UiKit.dialog(this, prefs)
                .setTitle(isSrc ? "Pilih Bahasa Sumber" : "Pilih Bahasa Target")
                .setItems(list, (d, which) -> {
                    if (isSrc) {
                        srcLang = list[which];
                        btnSrc.setText("Dari: " + srcLang);
                        prefs.edit().putString("trans_studio_src", srcLang).apply();
                    } else {
                        dstLang = list[which];
                        btnDst.setText("Ke: " + dstLang);
                        prefs.edit().putString("trans_studio_dst", dstLang).apply();
                    }
                }).show();
    }

    private void pickStyle() {
        UiKit.dialog(this, prefs)
                .setTitle("Pilih Gaya Terjemahan")
                .setItems(STYLES, (d, which) -> {
                    styleChoice = STYLES[which];
                    btnStyle.setText("Gaya: " + styleChoice.split(" ")[0]);
                }).show();
    }

    private void startTranslate() {
        if (!AuthManager.isPremiumActive(this)) {
            AuthManager.showPremiumRequiredDialog(this, "AI Translator Studio", null);
            return;
        }
        String src = etSource.getText() == null ? "" : etSource.getText().toString().trim();
        if (src.isEmpty()) {
            Toast.makeText(this, "Masukkan atau buka teks terlebih dahulu.", Toast.LENGTH_SHORT).show();
            return;
        }

        final List<String> chunks = splitChunks(src, 3000);
        running = true;
        cancelRequested = false;
        btnTranslate.setText("Batalkan Terjemahan");
        btnTranslate.setBackground(UiKit.roundedBox(UiKit.ACCENT_DANGER, Color.TRANSPARENT, UiKit.dp(this, 12), 0));

        final String sys = "Kamu penerjemah AI profesional. Terjemahkan teks dari bahasa " + srcLang
                + " ke bahasa " + dstLang + ". Gaya: " + styleChoice
                + ". Langsung keluarkan hasil terjemahannya saja tanpa kata pengantar atau penjelasan.";

        new Thread(() -> {
            StringBuilder fullOut = new StringBuilder();
            try {
                for (int i = 0; i < chunks.size(); i++) {
                    if (cancelRequested) throw new InterruptedException("Dibatalkan.");
                    final int idx = i + 1;
                    mainHandler.post(() -> statusLabel.setText("Menerjemahkan bagian " + idx + "/" + chunks.size() + "..."));
                    JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", chunks.get(i)));
                    String res = AiEngine.chatBlocking(this, prefs, sys, msgs, 0.2, false);
                    if (fullOut.length() > 0) fullOut.append("\n\n");
                    fullOut.append(res);
                    final String partial = fullOut.toString();
                    mainHandler.post(() -> etResult.setText(partial));
                }
                mainHandler.post(() -> {
                    running = false;
                    resetBtn();
                    statusLabel.setText("Selesai menerjemahkan " + chunks.size() + " bagian ke " + dstLang + ".");
                    OfficeUtils.announce(etResult, "Terjemahan selesai");
                });
            } catch (final Exception e) {
                mainHandler.post(() -> {
                    running = false;
                    resetBtn();
                    statusLabel.setText("Gagal: " + e.getMessage());
                    Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void resetBtn() {
        btnTranslate.setText("Terjemahkan Sekarang");
        btnTranslate.setBackground(UiKit.roundedBox(UiKit.ACCENT_AI, Color.TRANSPARENT, UiKit.dp(this, 12), 0));
    }

    private static List<String> splitChunks(String text, int maxLen) {
        List<String> out = new ArrayList<>();
        int pos = 0;
        while (pos < text.length()) {
            int end = Math.min(text.length(), pos + maxLen);
            if (end < text.length()) {
                int nl = text.lastIndexOf('\n', end);
                if (nl > pos + maxLen / 3) end = nl + 1;
            }
            out.add(text.substring(pos, end));
            pos = end;
        }
        return out;
    }

    private void openTextFile() {
        OfficeUtils.launchFilePicker(this, REQ_OPEN_FILE, "text", "Pilih Berkas Teks untuk Diterjemahkan");
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (cs != null) etSource.setText(cs.toString());
        }
    }

    private void startVoiceIn() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Bicara untuk diterjemahkan...");
            startActivityForResult(intent, REQ_VOICE_IN);
        } catch (Exception e) {
            Toast.makeText(this, "Input suara Google tidak tersedia.", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyResult() {
        String r = etResult.getText() == null ? "" : etResult.getText().toString();
        if (r.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Terjemahan AI", r));
            Toast.makeText(this, "Hasil disalin!", Toast.LENGTH_SHORT).show();
        }
    }

    private void speakResult() {
        String r = etResult.getText() == null ? "" : etResult.getText().toString().trim();
        if (r.isEmpty()) return;
        String trimmed = r.length() > 3500 ? r.substring(0, 3500) : r;
        if (tts != null && ttsReady) {
            tts.speak(trimmed, TextToSpeech.QUEUE_FLUSH, null, "trans_tts");
            return;
        }
        tts = new TextToSpeech(this, st -> {
            ttsReady = (st == TextToSpeech.SUCCESS);
            if (ttsReady && tts != null) {
                try { tts.setLanguage(new Locale("id", "ID")); } catch (Throwable ignored) {}
                tts.speak(trimmed, TextToSpeech.QUEUE_FLUSH, null, "trans_tts");
            }
        });
    }

    private void saveResultAs() {
        String r = etResult.getText() == null ? "" : etResult.getText().toString();
        if (r.isEmpty()) return;
        OfficeUtils.launchFileSaver(this, REQ_SAVE_FILE, "terjemahan_" + System.currentTimeMillis() + ".txt", "Simpan Hasil Terjemahan", "Terjemahan");
    }

    private void shareResult() {
        String r = etResult.getText() == null ? "" : etResult.getText().toString();
        if (r.isEmpty()) return;
        try {
            File dir = new File(getCacheDir(), "shared_exports");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "terjemahan_ai.txt");
            try (FileOutputStream fos = new FileOutputStream(f, false)) {
                fos.write(r.getBytes(StandardCharsets.UTF_8));
            }
            OfficeUtils.shareLocalFile(this, f, f.getName());
        } catch (Exception e) {
            Toast.makeText(this, "Gagal bagikan: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_VOICE_IN) {
            ArrayList<String> res = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (res != null && !res.isEmpty()) etSource.setText(res.get(0));
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        if (requestCode == REQ_OPEN_FILE) {
            try (InputStream in = OfficeUtils.openRead(this, uri)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1 && bos.size() < 400_000) bos.write(buf, 0, n);
                etSource.setText(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                statusLabel.setText("File dimuat ke Translator (" + etSource.length() + " karakter).");
            } catch (Exception e) {
                Toast.makeText(this, "Gagal baca file: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_SAVE_FILE) {
            try (OutputStream out = OfficeUtils.openWrite(this, uri)) {
                out.write(etResult.getText().toString().getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Hasil terjemahan disimpan!", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Gagal simpan: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onDestroy() {
        cancelRequested = true;
        if (tts != null) { try { tts.stop(); tts.shutdown(); } catch (Throwable ignored) {} }
        super.onDestroy();
    }
}
