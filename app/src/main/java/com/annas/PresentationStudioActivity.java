package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * PowerPoint & Presentasi Pro (v23.0)
 * - Buka/Impor berkas PPTX, PPTM, PPSX, POTX, & ODP lengkap beserta Catatan Pembicara
 * - 4 Tata Letak Slide (Judul Utama, Judul + Poin, Dua Kolom, Kutipan/Ringkasan)
 * - Catatan Pembicara (Speaker Notes) per slide + Urutkan Slide (Naik/Turun) & Duplikat
 * - Mode Presentasi Aksesibel layar penuh + Pembaca Suara TTS per slide & catatan
 * - Ekspor ke PPTX asli, PDF Handout siap cetak, HTML interaktif + Bagikan Langsung
 */
public class PresentationStudioActivity extends Activity {

    private static final int REQ_OPEN = 8301;
    private static final int REQ_SAVE = 8302;

    private static class Slide {
        String title = "";
        String body = "";
        String notes = "";
        int layout = 1; // 0=Judul Utama, 1=Judul+Poin, 2=Dua Kolom (pisah ---), 3=Kutipan/Ringkasan
    }

    private static final String[] LAYOUT_NAMES = {
        "Judul Utama (Sampul)",
        "Judul + Poin Materi",
        "Dua Kolom (pisahkan isi dengan ---)",
        "Kutipan / Kesimpulan Besar"
    };
    private static final String[] THEME_NAMES = {
        "Biru Korporat (#1565C0)",
        "Gelap Elegan (#1E293B)",
        "Hijau Zamrud (#047857)",
        "Coklat Hangat (#92400E)"
    };
    private static final String[] THEME_HEX = {"1565C0", "1E293B", "047857", "92400E"};

    private final ArrayList<Slide> slides = new ArrayList<>();
    private int current = 0;
    private int theme = 0;
    private String deckName = "Presentasi_Baru";
    private String pendingExportType = "pptx";

    private SharedPreferences uiPrefs;
    private EditText titleInput;
    private EditText bodyInput;
    private EditText notesInput;
    private Spinner layoutSpinner;
    private Spinner slideSelectSpinner;
    private boolean updatingControls = false;
    private TextView indicator;
    private TextView status;
    private TextToSpeech presenterTts;
    private boolean presenterTtsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiPrefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, uiPrefs);

        if (slides.isEmpty()) {
            Slide s1 = new Slide();
            s1.layout = 0;
            s1.title = "Judul Presentasi";
            s1.body = "Subjudul atau nama pembicara\nTanggal / Acara";
            s1.notes = "Sambutan pembuka untuk audiens.";
            slides.add(s1);
        }

        buildUi();
        loadSlide();

        Intent intent = getIntent();
        if (intent != null) {
            String openUri = intent.getStringExtra("extra_open_uri");
            Uri u = (openUri != null && !openUri.isEmpty()) ? Uri.parse(openUri) : intent.getData();
            if (u != null && titleInput != null) {
                final Uri targetUri = u;
                titleInput.post(() -> onActivityResult(REQ_OPEN, RESULT_OK, new Intent().setData(targetUri)));
            }
        }
    }

    private void buildUi() {
        int bg = UiKit.bg(uiPrefs);
        int surface = UiKit.surface(uiPrefs);
        int surfaceAlt = UiKit.surfaceAlt(uiPrefs);
        int txt = UiKit.textPrimary(uiPrefs);
        int muted = UiKit.textMuted(uiPrefs);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        int p = UiKit.dp(this, 10);
        root.setPadding(p, p, p, p);

        TextView head = new TextView(this);
        head.setText("PowerPoint & Presentasi Pro");
        head.setTextColor(txt);
        head.setTextSize(18);
        head.setTypeface(null, Typeface.BOLD);
        head.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 6));
        root.addView(head);

        // Baris Utama (4 tombol ringkas & intuitif)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.addView(OfficeUtils.makeRowButton(this, "Berkas PPTX", "Buka PPTX atau simpan PPTX, PDF, HTML",
                UiKit.ACCENT_WARM, Color.WHITE, v -> showFileMenu()));
        topBar.addView(OfficeUtils.makeRowButton(this, "Kelola Slide", "Tambah, duplikat, geser urutan, atau hapus slide",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> showSlideManageMenu()));
        topBar.addView(OfficeUtils.makeRowButton(this, "AI Slide", "Buat slide presentasi dan catatan pembicara otomatis (Premium)",
                UiKit.ACCENT_KB, Color.WHITE, v -> openAiSlideGenerator()));
        topBar.addView(OfficeUtils.makeRowButton(this, "Tema Warna", "Pilih skema warna dan daftar slide",
                UiKit.ACCENT_AI, Color.WHITE, v -> showThemeMenu()));
        topBar.addView(OfficeUtils.makeRowButton(this, "Mulai Presentasi", "Mode layar penuh, navigasi tombol Volume & baca suara TTS",
                UiKit.ACCENT_AI_ALT, Color.WHITE, v -> startAccessiblePresentation()));
        root.addView(topBar);

        // Baris Navigasi Slide + Lompat Cepat
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.setBackground(UiKit.roundedBox(surface, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        navBar.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 6), UiKit.dp(this, 4));
        LinearLayout.LayoutParams nblp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nblp.topMargin = UiKit.dp(this, 6);
        navBar.setLayoutParams(nblp);

        navBar.addView(OfficeUtils.makeChipButton(this, "Slide Sebelumnya", "Pindah ke slide sebelumnya", surfaceAlt, txt, v -> move(-1)));
        slideSelectSpinner = new Spinner(this);
        slideSelectSpinner.setContentDescription("Pilih slide secara langsung");
        slideSelectSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (updatingControls || pos == current || pos < 0 || pos >= slides.size()) return;
                saveCurrent();
                current = pos;
                loadSlide();
                OfficeUtils.announce(indicator, "Slide " + (current + 1) + ": " + slides.get(current).title);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        navBar.addView(slideSelectSpinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(OfficeUtils.makeChipButton(this, "Slide Berikutnya", "Pindah ke slide berikutnya", surfaceAlt, txt, v -> move(1)));
        navBar.addView(OfficeUtils.makeChipButton(this, "Tambah Slide", "Tambah slide baru setelah ini",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> addSlideAfterCurrent()));
        root.addView(navBar);

        indicator = new TextView(this);
        indicator.setTextColor(muted);
        indicator.setTextSize(12);
        indicator.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 2));
        root.addView(indicator);

        // Editor Konten Slide
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);

        TextView layLbl = new TextView(this);
        layLbl.setText("Tata Letak Slide");
        layLbl.setTextColor(muted);
        layLbl.setTextSize(12);
        layLbl.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 2));
        form.addView(layLbl);

        layoutSpinner = new Spinner(this);
        layoutSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, LAYOUT_NAMES));
        layoutSpinner.setContentDescription("Pilih tata letak slide");
        layoutSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                if (updatingControls || current < 0 || current >= slides.size()) return;
                slides.get(current).layout = pos;
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        form.addView(layoutSpinner);

        titleInput = new EditText(this);
        titleInput.setHint("Judul slide");
        titleInput.setSingleLine(true);
        titleInput.setTextSize(16);
        titleInput.setTypeface(null, Typeface.BOLD);
        titleInput.setTextColor(txt);
        titleInput.setHintTextColor(muted);
        titleInput.setBackground(UiKit.roundedBox(surface, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        titleInput.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        titleInput.setContentDescription("Judul slide aktif");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = UiKit.dp(this, 6);
        form.addView(titleInput, tlp);

        bodyInput = new EditText(this);
        bodyInput.setHint("Isi poin slide (satu baris satu poin; untuk Dua Kolom pisahkan dengan --- di satu baris)");
        bodyInput.setGravity(Gravity.TOP | Gravity.START);
        bodyInput.setMinLines(7);
        bodyInput.setTextSize(15);
        bodyInput.setTextColor(txt);
        bodyInput.setHintTextColor(muted);
        bodyInput.setBackground(UiKit.roundedBox(surface, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        bodyInput.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        bodyInput.setContentDescription("Isi poin materi slide aktif");
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = UiKit.dp(this, 8);
        form.addView(bodyInput, blp);

        TextView noteLbl = new TextView(this);
        noteLbl.setText("Catatan Pembicara (Speaker Notes — dibacakan di Mode Presentasi & ikut diekspor ke PPTX/PDF)");
        noteLbl.setTextColor(muted);
        noteLbl.setTextSize(12);
        noteLbl.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 10), UiKit.dp(this, 2), UiKit.dp(this, 2));
        form.addView(noteLbl);

        notesInput = new EditText(this);
        notesInput.setHint("Tulis catatan naskah pembicara untuk slide ini (opsional)...");
        notesInput.setGravity(Gravity.TOP | Gravity.START);
        notesInput.setMinLines(3);
        notesInput.setTextSize(14);
        notesInput.setTextColor(txt);
        notesInput.setHintTextColor(muted);
        notesInput.setBackground(UiKit.roundedBox(surfaceAlt, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        notesInput.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        notesInput.setContentDescription("Catatan pembicara untuk slide aktif");
        form.addView(notesInput);

        sc.addView(form);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        sclp.topMargin = UiKit.dp(this, 4);
        root.addView(sc, sclp);

        status = new TextView(this);
        status.setText("Presentasi siap. Ketuk Presentasi & TTS untuk simulasi atau baca suara.");
        status.setTextColor(muted);
        status.setTextSize(12);
        status.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 2));
        root.addView(status);

        setContentView(root);
    }

    private void openAiSlideGenerator() {
        OfficeAiHelper.showPptAiDialog(this, uiPrefs, jsonStr -> {
            try {
                org.json.JSONArray arr = new org.json.JSONArray(jsonStr);
                if (arr.length() == 0) return;
                slides.clear();
                for (int i = 0; i < arr.length() && i < 50; i++) {
                    org.json.JSONObject o = arr.getJSONObject(i);
                    Slide s = new Slide();
                    s.title = o.optString("title", "Slide " + (i + 1));
                    s.body = o.optString("body", "");
                    s.notes = o.optString("notes", "");
                    s.layout = Math.max(0, Math.min(3, o.optInt("layout", i == 0 ? 0 : 1)));
                    slides.add(s);
                }
                current = 0;
                loadSlide();
                Toast.makeText(this, "Berhasil membuat " + slides.size() + " slide AI!", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Gagal menerapkan slide: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showFileMenu() {
        String[] items = {
            "Presentasi baru (kosong)",
            "Buka berkas (PPTX, PPTM, PPSX, ODP)",
            "Simpan / Ekspor PPTX (PowerPoint + Catatan Pembicara)",
            "Ekspor PDF Handout (Semua Slide + Catatan)",
            "Ekspor HTML (Pratinjau Web)",
            "Bagikan langsung PPTX via WhatsApp / Email"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Berkas Presentasi").setItems(items, (d, which) -> {
            saveCurrent();
            if (which == 0) {
                slides.clear();
                Slide s = new Slide(); s.layout = 0; s.title = "Judul Presentasi"; s.body = "Subjudul";
                slides.add(s);
                current = 0;
                deckName = "Presentasi_Baru";
                loadSlide();
            } else if (which == 1) {
                OfficeUtils.launchFilePicker(this, REQ_OPEN, "office", "Buka Presentasi (PPTX / ODP)");
            } else if (which == 2) startSave("pptx", ".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");
            else if (which == 3) startSave("pdf", ".pdf", "application/pdf");
            else if (which == 4) startSave("html", ".html", "text/html");
            else shareDeckNow("pptx", ".pptx");
        }).show();
    }

    private void showSlideManageMenu() {
        saveCurrent();
        String[] items = {
            "Tambah slide baru (+)",
            "Duplikat slide ini",
            "Naikkan urutan slide (geser ke kiri/atas)",
            "Turunkan urutan slide (geser ke kanan/bawah)",
            "Hapus slide ini"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Kelola Slide (" + (current + 1) + " dari " + slides.size() + ")").setItems(items, (d, which) -> {
            if (which == 0) addSlideAfterCurrent();
            else if (which == 1) {
                if (slides.size() >= 100) { Toast.makeText(this, "Maksimal 100 slide", Toast.LENGTH_SHORT).show(); return; }
                Slide src = slides.get(current);
                Slide cp = new Slide();
                cp.title = src.title + " (Salinan)";
                cp.body = src.body;
                cp.notes = src.notes;
                cp.layout = src.layout;
                slides.add(current + 1, cp);
                current++;
                loadSlide();
                OfficeUtils.announce(indicator, "Slide diduplikat ke posisi " + (current + 1));
            } else if (which == 2) {
                if (current <= 0) { Toast.makeText(this, "Sudah di slide paling awal.", Toast.LENGTH_SHORT).show(); return; }
                Slide s = slides.remove(current);
                current--;
                slides.add(current, s);
                loadSlide();
                OfficeUtils.announce(indicator, "Slide digeser ke posisi " + (current + 1));
            } else if (which == 3) {
                if (current >= slides.size() - 1) { Toast.makeText(this, "Sudah di slide paling akhir.", Toast.LENGTH_SHORT).show(); return; }
                Slide s = slides.remove(current);
                current++;
                slides.add(current, s);
                loadSlide();
                OfficeUtils.announce(indicator, "Slide digeser ke posisi " + (current + 1));
            } else {
                if (slides.size() <= 1) { Toast.makeText(this, "Minimal 1 slide harus ada.", Toast.LENGTH_SHORT).show(); return; }
                slides.remove(current);
                current = Math.max(0, Math.min(current, slides.size() - 1));
                loadSlide();
                OfficeUtils.announce(indicator, "Slide dihapus. Sekarang di slide " + (current + 1));
            }
        }).show();
    }

    private void showThemeMenu() {
        UiKit.dialog(this, uiPrefs).setTitle("Tema Warna Presentasi")
            .setSingleChoiceItems(THEME_NAMES, theme, (d, which) -> {
                theme = which;
                d.dismiss();
                loadSlide();
                Toast.makeText(this, "Tema diatur ke " + THEME_NAMES[which], Toast.LENGTH_SHORT).show();
            }).show();
    }

    private void addSlideAfterCurrent() {
        saveCurrent();
        if (slides.size() >= 100) {
            Toast.makeText(this, "Maksimal 100 slide", Toast.LENGTH_SHORT).show();
            return;
        }
        Slide s = new Slide();
        s.layout = 1;
        s.title = "Slide " + (slides.size() + 1);
        slides.add(current + 1, s);
        current++;
        loadSlide();
        OfficeUtils.announce(indicator, "Slide baru ditambahkan di nomor " + (current + 1));
    }

    private void saveCurrent() {
        if (slides.isEmpty() || titleInput == null || bodyInput == null || notesInput == null) return;
        Slide s = slides.get(current);
        s.title = titleInput.getText().toString();
        s.body = bodyInput.getText().toString();
        s.notes = notesInput.getText().toString();
        if (layoutSpinner != null) s.layout = layoutSpinner.getSelectedItemPosition();
    }

    private void loadSlide() {
        if (slides.isEmpty()) return;
        updatingControls = true;
        Slide s = slides.get(current);
        titleInput.setText(s.title);
        bodyInput.setText(s.body);
        notesInput.setText(s.notes);
        if (layoutSpinner != null) layoutSpinner.setSelection(Math.max(0, Math.min(LAYOUT_NAMES.length - 1, s.layout)));

        ArrayList<String> labels = new ArrayList<>();
        for (int i = 0; i < slides.size(); i++) {
            String t = slides.get(i).title.trim();
            if (t.isEmpty()) t = "(Tanpa judul)";
            if (t.length() > 26) t = t.substring(0, 26) + "…";
            labels.add("Slide " + (i + 1) + ": " + t);
        }
        slideSelectSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        slideSelectSpinner.setSelection(current);

        indicator.setText("Slide " + (current + 1) + " dari " + slides.size()
                + " • Tema: " + THEME_NAMES[theme]
                + " • Tata letak: " + LAYOUT_NAMES[s.layout]);
        updatingControls = false;
    }

    private void move(int delta) {
        saveCurrent();
        int target = Math.max(0, Math.min(slides.size() - 1, current + delta));
        if (target == current) {
            Toast.makeText(this, delta < 0 ? "Ini slide pertama." : "Ini slide terakhir.", Toast.LENGTH_SHORT).show();
            return;
        }
        current = target;
        loadSlide();
        OfficeUtils.announce(indicator, "Slide " + (current + 1) + " dari " + slides.size() + ": " + slides.get(current).title);
    }

    // ====================== MODE PRESENTASI AKSESIBEL & TTS ======================

    private void startAccessiblePresentation() {
        saveCurrent();
        if (presenterTts == null) {
            presenterTts = new TextToSpeech(this, st -> {
                presenterTtsReady = st == TextToSpeech.SUCCESS;
                if (presenterTtsReady && presenterTts != null) {
                    try {
                        int res = presenterTts.setLanguage(new Locale("id", "ID"));
                        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                            presenterTts.setLanguage(Locale.getDefault());
                        }
                    } catch (Throwable ignored) {}
                }
            });
        }

        final int[] pIdx = {current};
        LinearLayout modal = new LinearLayout(this);
        modal.setOrientation(LinearLayout.VERTICAL);
        int bgColor = Color.parseColor("#" + THEME_HEX[theme]);
        modal.setBackgroundColor(bgColor);
        modal.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 18), UiKit.dp(this, 18), UiKit.dp(this, 14));

        TextView headInfo = new TextView(this);
        headInfo.setTextColor(Color.parseColor("#CBD5E1"));
        headInfo.setTextSize(13);
        modal.addView(headInfo);

        TextView slideTitleTv = new TextView(this);
        slideTitleTv.setTextColor(Color.WHITE);
        slideTitleTv.setTextSize(22);
        slideTitleTv.setTypeface(null, Typeface.BOLD);
        slideTitleTv.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 12));
        modal.addView(slideTitleTv);

        ScrollView bodyScroll = new ScrollView(this);
        TextView slideBodyTv = new TextView(this);
        slideBodyTv.setTextColor(Color.WHITE);
        slideBodyTv.setTextSize(17);
        slideBodyTv.setLineSpacing(UiKit.dp(this, 4), 1.15f);
        bodyScroll.addView(slideBodyTv);
        modal.addView(bodyScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView notesTv = new TextView(this);
        notesTv.setTextColor(Color.parseColor("#FDE68A"));
        notesTv.setTextSize(13);
        notesTv.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 8));
        notesTv.setBackground(UiKit.roundedBox(Color.parseColor("#33000000"), Color.TRANSPARENT, UiKit.dp(this, 8), 0));
        modal.addView(notesTv);

        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setOrientation(LinearLayout.HORIZONTAL);
        ctrl.setPadding(0, UiKit.dp(this, 12), 0, 0);

        Button prevBtn = OfficeUtils.makeRowButton(this, "Slide Sebelumnya", "Pindah ke slide sebelumnya", Color.parseColor("#334155"), Color.WHITE, null);
        Button speakBtn = OfficeUtils.makeRowButton(this, "Bacakan Slide", "Bacakan judul, isi slide, dan catatan pembicara dengan suara", UiKit.ACCENT_OFFICE, Color.WHITE, null);
        Button stopBtn = OfficeUtils.makeRowButton(this, "Hentikan Suara", "Hentikan suara pembaca", UiKit.ACCENT_DANGER, Color.WHITE, null);
        Button nextBtn = OfficeUtils.makeRowButton(this, "Slide Berikutnya", "Pindah ke slide berikutnya", Color.parseColor("#334155"), Color.WHITE, null);
        ctrl.addView(prevBtn); ctrl.addView(speakBtn); ctrl.addView(stopBtn); ctrl.addView(nextBtn);
        modal.addView(ctrl);

        Runnable renderView = () -> {
            Slide sl = slides.get(pIdx[0]);
            headInfo.setText("SLIDE " + (pIdx[0] + 1) + " / " + slides.size() + " • " + LAYOUT_NAMES[sl.layout]);
            slideTitleTv.setText(sl.title.isEmpty() ? "(Tanpa judul)" : sl.title);
            slideBodyTv.setText(sl.body.isEmpty() ? "(Tidak ada isi teks)" : sl.body);
            notesTv.setText("Catatan Pembicara: " + (sl.notes.trim().isEmpty() ? "(kosong)" : sl.notes.trim()));
            OfficeUtils.announce(slideTitleTv, "Slide " + (pIdx[0] + 1) + ". " + sl.title + ". " + sl.body);
        };
        renderView.run();

        prevBtn.setOnClickListener(v -> {
            if (pIdx[0] > 0) {
                try { if (presenterTts != null) presenterTts.stop(); } catch (Throwable ignored) {}
                pIdx[0]--;
                renderView.run();
            }
        });
        nextBtn.setOnClickListener(v -> {
            if (pIdx[0] + 1 < slides.size()) {
                try { if (presenterTts != null) presenterTts.stop(); } catch (Throwable ignored) {}
                pIdx[0]++;
                renderView.run();
            }
        });
        speakBtn.setOnClickListener(v -> {
            if (!presenterTtsReady || presenterTts == null) {
                Toast.makeText(this, "Mesin suara TTS sedang disiapkan, coba ketuk lagi.", Toast.LENGTH_SHORT).show();
                return;
            }
            Slide sl = slides.get(pIdx[0]);
            StringBuilder script = new StringBuilder();
            script.append("Slide ").append(pIdx[0] + 1).append(". ").append(sl.title).append(". ").append(sl.body);
            if (!sl.notes.trim().isEmpty()) {
                script.append(". Catatan pembicara: ").append(sl.notes.trim());
            }
            presenterTts.speak(script.toString(), TextToSpeech.QUEUE_FLUSH, null, "slide_" + pIdx[0]);
        });
        stopBtn.setOnClickListener(v -> {
            try { if (presenterTts != null) presenterTts.stop(); } catch (Throwable ignored) {}
        });

        // Geser 1 jari kiri/kanan pada slide presentasi untuk berpindah slide
        final float[] slideSwipe = new float[]{0f, 0f, 0f};
        android.view.View.OnTouchListener slideTouch = (v, ev) -> {
            if (ev.getPointerCount() == 1) {
                int act = ev.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN) {
                    slideSwipe[0] = ev.getX(); slideSwipe[1] = ev.getY(); slideSwipe[2] = 0f;
                } else if (act == android.view.MotionEvent.ACTION_MOVE && slideSwipe[2] == 0f) {
                    float dx = ev.getX() - slideSwipe[0], dy = ev.getY() - slideSwipe[1];
                    if (Math.abs(dx) > UiKit.dp(this, 60) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        slideSwipe[2] = 1f;
                        if (dx < 0) nextBtn.performClick();
                        else prevBtn.performClick();
                        return true;
                    }
                }
            }
            return false;
        };
        bodyScroll.setOnTouchListener(slideTouch);

        AlertDialog dlg = UiKit.dialog(this, OfficeUtils.mainPrefs(this))
            .setView(modal)
            .setNegativeButton("Keluar Presentasi", (d, w) -> {
                try { if (presenterTts != null) presenterTts.stop(); } catch (Throwable ignored) {}
            })
            .create();
        // Navigasi tombol Volume Naik (Slide Sebelumnya) & Volume Turun (Slide Berikutnya) untuk tunanetra
        dlg.setOnKeyListener((dialog, keyCode, event) -> {
            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
                    nextBtn.performClick();
                    return true;
                } else if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
                    prevBtn.performClick();
                    return true;
                }
            }
            return false;
        });
        dlg.show();
        if (dlg.getWindow() != null) dlg.getWindow().setLayout(-1, -1);
    }

    // ====================== IMPOR & EKSPOR ======================

    private void startSave(String type, String ext, String mime) {
        saveCurrent();
        pendingExportType = type;
        OfficeUtils.launchFileSaver(this, REQ_SAVE, deckName + ext, "Simpan Presentasi", "PowerPoint");
    }

    private void shareDeckNow(String type, String ext) {
        saveCurrent();
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "shared_exports");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, deckName + ext);
                try (FileOutputStream out = new FileOutputStream(f, false)) {
                    writeByType(out, type);
                }
                runOnUiThread(() -> OfficeUtils.shareLocalFile(this, f, f.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Gagal menyiapkan presentasi: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_OPEN) {
            new Thread(() -> {
                try {
                    String name = getDisplayName(uri).toLowerCase(Locale.ROOT);
                    ArrayList<Slide> imported = name.endsWith(".odp") ? readOdp(uri) : readPptx(uri);
                    if (imported.isEmpty()) throw new IllegalArgumentException("Tidak ada slide teks yang terbaca.");
                    deckName = getDisplayName(uri).replaceAll("\\.[^.]+$", "");
                    runOnUiThread(() -> {
                        slides.clear();
                        slides.addAll(imported);
                        current = 0;
                        loadSlide();
                        String msg = "Dibuka " + slides.size() + " slide dari " + deckName;
                        status.setText(msg);
                        OfficeUtils.announce(indicator, msg);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Gagal membuka presentasi: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        } else if (requestCode == REQ_SAVE) {
            new Thread(() -> {
                try {
                    try (OutputStream out = OfficeUtils.openWrite(this, uri)) {
                        writeByType(out, pendingExportType);
                    }
                    String savedName = getDisplayName(uri);
                    runOnUiThread(() -> {
                        status.setText("Presentasi tersimpan: " + savedName);
                        UiKit.dialog(this, OfficeUtils.mainPrefs(this))
                            .setTitle("Presentasi Tersimpan")
                            .setMessage("Berkas \"" + savedName + "\" selesai dibuat (" + slides.size() + " slide).")
                            .setNeutralButton("Bagikan Sekarang", (d, w) -> OfficeUtils.shareContentUri(this, uri, savedName))
                            .show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Gagal menyimpan presentasi: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    private void writeByType(OutputStream out, String type) throws Exception {
        if ("pdf".equals(type)) writePdfHandout(out);
        else if ("html".equals(type)) writeHtmlSlides(out);
        else writePptx(out);
    }

    private ArrayList<Slide> readPptx(Uri uri) throws Exception {
        TreeMap<String, String> entries = new TreeMap<>();
        try (InputStream in = getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n;
                while ((n = z.read(buf)) != -1) b.write(buf, 0, n);
                entries.put(e.getName(), b.toString("UTF-8"));
            }
        }
        TreeMap<Integer, String> slideFiles = new TreeMap<>();
        for (String name : entries.keySet()) {
            Matcher m = Pattern.compile("ppt/slides/slide([0-9]+)\\.xml").matcher(name);
            if (m.matches()) slideFiles.put(Integer.parseInt(m.group(1)), name);
        }
        ArrayList<Slide> out = new ArrayList<>();
        for (Integer idx : slideFiles.keySet()) {
            String xml = entries.get(slideFiles.get(idx));
            ArrayList<String> paras = extractParagraphs(xml);
            Slide sl = new Slide();
            if (!paras.isEmpty()) {
                sl.title = paras.get(0);
                if (paras.size() > 1) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 1; i < paras.size(); i++) {
                        if (i > 1) sb.append('\n');
                        sb.append(paras.get(i));
                    }
                    sl.body = sb.toString();
                }
            }
            // Cek notesSlide terkait
            String relXml = entries.get("ppt/slides/_rels/slide" + idx + ".xml.rels");
            if (relXml != null) {
                Matcher nm = Pattern.compile("Target=\"[^\"]*notesSlides/(notesSlide[0-9]+\\.xml)\"").matcher(relXml);
                if (nm.find()) {
                    String noteXml = entries.get("ppt/notesSlides/" + nm.group(1));
                    if (noteXml != null) {
                        ArrayList<String> np = extractParagraphs(noteXml);
                        StringBuilder ns = new StringBuilder();
                        for (String p : np) {
                            if (p.matches("^[0-9]+$")) continue;
                            if (ns.length() > 0) ns.append('\n');
                            ns.append(p);
                        }
                        sl.notes = ns.toString();
                    }
                }
            }
            out.add(sl);
        }
        return out;
    }

    private ArrayList<Slide> readOdp(Uri uri) throws Exception {
        String content = null;
        try (InputStream in = getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if ("content.xml".equals(e.getName())) {
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096]; int n;
                    while ((n = z.read(buf)) != -1) b.write(buf, 0, n);
                    content = b.toString("UTF-8");
                    break;
                }
            }
        }
        ArrayList<Slide> out = new ArrayList<>();
        if (content == null) return out;
        Matcher pages = Pattern.compile("(?is)<draw:page\\b[^>]*>(.*?)</draw:page>").matcher(content);
        while (pages.find()) {
            String pg = pages.group(1);
            Matcher pm = Pattern.compile("(?is)<text:p[^>]*>(.*?)</text:p>").matcher(pg);
            ArrayList<String> lines = new ArrayList<>();
            while (pm.find()) {
                String t = OfficeUtils.stripXml(pm.group(1)).trim();
                if (!t.isEmpty()) lines.add(t);
            }
            Slide s = new Slide();
            if (!lines.isEmpty()) {
                s.title = lines.get(0);
                StringBuilder body = new StringBuilder();
                for (int i = 1; i < lines.size(); i++) {
                    if (i > 1) body.append('\n');
                    body.append(lines.get(i));
                }
                s.body = body.toString();
            }
            out.add(s);
        }
        return out;
    }

    private ArrayList<String> extractParagraphs(String xml) {
        ArrayList<String> list = new ArrayList<>();
        if (xml == null) return list;
        Matcher pm = Pattern.compile("(?is)<a:p\\b[^>]*>(.*?)</a:p>").matcher(xml);
        while (pm.find()) {
            String t = OfficeUtils.stripXml(pm.group(1)).trim();
            if (!t.isEmpty()) list.add(t);
        }
        return list;
    }

    private void writePdfHandout(OutputStream out) throws Exception {
        PdfDocument pdf = new PdfDocument();
        int pw = 842, ph = 595, margin = 44; // Lanskap 16:9-ish
        int accent = Color.parseColor("#" + THEME_HEX[theme]);

        Paint barPaint = new Paint();
        barPaint.setColor(accent);
        Paint bgPaint = new Paint();
        bgPaint.setColor(theme == 1 ? Color.parseColor("#0F172A") : Color.WHITE);

        TextPaint titleTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        titleTp.setColor(theme == 1 ? Color.WHITE : accent);
        titleTp.setTextSize(26f);
        titleTp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));

        TextPaint bodyTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyTp.setColor(theme == 1 ? Color.parseColor("#E2E8F0") : Color.parseColor("#1E293B"));
        bodyTp.setTextSize(16f);

        TextPaint noteTp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        noteTp.setColor(theme == 1 ? Color.parseColor("#FDE68A") : Color.parseColor("#475569"));
        noteTp.setTextSize(11f);

        for (int i = 0; i < slides.size(); i++) {
            Slide s = slides.get(i);
            PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create());
            Canvas cv = page.getCanvas();
            cv.drawRect(0, 0, pw, ph, bgPaint);
            cv.drawRect(0, 0, pw, 16, barPaint);

            cv.save();
            cv.translate(margin, 44);
            StaticLayout tLayout = StaticLayout.Builder.obtain(
                    s.title.isEmpty() ? "(Tanpa judul)" : s.title, 0, Math.max(s.title.length(), 12), titleTp, pw - margin * 2)
                    .setAlignment(s.layout == 0 || s.layout == 3 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                    .build();
            if (s.title.isEmpty()) {
                tLayout = StaticLayout.Builder.obtain("(Tanpa judul)", 0, 13, titleTp, pw - margin * 2).build();
            } else {
                tLayout = StaticLayout.Builder.obtain(s.title, 0, s.title.length(), titleTp, pw - margin * 2)
                        .setAlignment(s.layout == 0 || s.layout == 3 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                        .build();
            }
            tLayout.draw(cv);
            cv.translate(0, tLayout.getHeight() + 20);

            String bodyTxt = s.body == null ? "" : s.body;
            if (s.layout == 2 && bodyTxt.contains("---")) {
                String[] cols = bodyTxt.split("\\s*---\\s*", 2);
                int halfW = (pw - margin * 2 - 24) / 2;
                StaticLayout c1 = StaticLayout.Builder.obtain(cols[0], 0, cols[0].length(), bodyTp, halfW).build();
                StaticLayout c2 = StaticLayout.Builder.obtain(cols[1], 0, cols[1].length(), bodyTp, halfW).build();
                c1.draw(cv);
                cv.translate(halfW + 24, 0);
                c2.draw(cv);
            } else {
                StaticLayout bLayout = StaticLayout.Builder.obtain(bodyTxt, 0, bodyTxt.length(), bodyTp, pw - margin * 2)
                        .setAlignment(s.layout == 0 || s.layout == 3 ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                        .build();
                bLayout.draw(cv);
            }
            cv.restore();

            // Catatan pembicara + nomor slide di bagian bawah
            String footerText = "Slide " + (i + 1) + "/" + slides.size()
                    + (s.notes.trim().isEmpty() ? "" : "  |  Catatan: " + s.notes.trim().replace("\n", " "));
            cv.save();
            cv.translate(margin, ph - 58);
            StaticLayout nLay = StaticLayout.Builder.obtain(footerText, 0, footerText.length(), noteTp, pw - margin * 2).build();
            nLay.draw(cv);
            cv.restore();

            pdf.finishPage(page);
        }
        pdf.writeTo(out);
        pdf.close();
    }

    private void writeHtmlSlides(OutputStream out) throws Exception {
        String hex = "#" + THEME_HEX[theme];
        StringBuilder h = new StringBuilder("<!doctype html><html><head><meta charset='utf-8'><style>"
                + "body{font-family:sans-serif;background:#0f172a;color:#f8fafc;padding:20px;}"
                + ".slide{background:#fff;color:#0f172a;border-top:12px solid " + hex + ";border-radius:10px;padding:28px;margin:0 auto 24px;max-width:900px;box-shadow:0 4px 20px rgba(0,0,0,0.3);}"
                + "h2{color:" + hex + ";margin-top:0;}.cols{display:flex;gap:24px;}.col{flex:1;}.notes{margin-top:16px;padding-top:10px;border-top:1px dashed #cbd5e1;color:#475569;font-size:13px;}"
                + "</style></head><body>");
        for (int i = 0; i < slides.size(); i++) {
            Slide s = slides.get(i);
            h.append("<section class='slide'><h2>").append(OfficeUtils.htmlEscape(s.title)).append("</h2>");
            if (s.layout == 2 && s.body.contains("---")) {
                String[] cols = s.body.split("\\s*---\\s*", 2);
                h.append("<div class='cols'><div class='col'>").append(OfficeUtils.htmlEscape(cols[0]).replace("\n", "<br>"))
                 .append("</div><div class='col'>").append(OfficeUtils.htmlEscape(cols[1]).replace("\n", "<br>")).append("</div></div>");
            } else {
                h.append("<div>").append(OfficeUtils.htmlEscape(s.body).replace("\n", "<br>")).append("</div>");
            }
            if (!s.notes.trim().isEmpty()) {
                h.append("<div class='notes'><b>Catatan Pembicara:</b> ").append(OfficeUtils.htmlEscape(s.notes)).append("</div>");
            }
            h.append("</section>");
        }
        h.append("</body></html>");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void writePptx(OutputStream target) throws Exception {
        ZipOutputStream z = new ZipOutputStream(target);
        String accent = THEME_HEX[theme];
        StringBuilder types = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/ppt/presentation.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml\"/>"
                + "<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml\"/>"
                + "<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml\"/>");
        StringBuilder presRels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rIdMaster\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"slideMasters/slideMaster1.xml\"/>");
        StringBuilder sldIds = new StringBuilder();

        for (int i = 0; i < slides.size(); i++) {
            int n = i + 1;
            types.append("<Override PartName=\"/ppt/slides/slide").append(n)
                 .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.slide+xml\"/>");
            if (!slides.get(i).notes.trim().isEmpty()) {
                types.append("<Override PartName=\"/ppt/notesSlides/notesSlide").append(n)
                     .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml\"/>");
            }
            presRels.append("<Relationship Id=\"rId").append(n)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide\" Target=\"slides/slide")
                    .append(n).append(".xml\"/>");
            sldIds.append("<p:sldId id=\"").append(255 + n).append("\" r:id=\"rId").append(n).append("\"/>");
        }
        types.append("</Types>");
        presRels.append("</Relationships>");

        OfficeUtils.putZip(z, "[Content_Types].xml", types.toString());
        OfficeUtils.putZip(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"ppt/presentation.xml\"/></Relationships>");
        OfficeUtils.putZip(z, "ppt/presentation.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:presentation xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rIdMaster\"/></p:sldMasterIdLst><p:sldIdLst>" + sldIds + "</p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\" type=\"screen4x3\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/></p:presentation>");
        OfficeUtils.putZip(z, "ppt/_rels/presentation.xml.rels", presRels.toString());
        OfficeUtils.putZip(z, "ppt/slideMasters/slideMaster1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:sldMaster xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/><p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst></p:sldMaster>");
        OfficeUtils.putZip(z, "ppt/slideMasters/_rels/slideMaster1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>");
        OfficeUtils.putZip(z, "ppt/slideLayouts/slideLayout1.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><p:sldLayout xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" type=\"titleAndObj\"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld></p:sldLayout>");
        OfficeUtils.putZip(z, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster\" Target=\"../slideMasters/slideMaster1.xml\"/></Relationships>");

        for (int i = 0; i < slides.size(); i++) {
            int n = i + 1;
            Slide s = slides.get(i);
            String titleAlign = (s.layout == 0 || s.layout == 3) ? " algn=\"ctr\"" : "";
            StringBuilder bodyShapes = new StringBuilder();
            if (s.layout == 2 && s.body.contains("---")) {
                String[] cols = s.body.split("\\s*---\\s*", 2);
                bodyShapes.append(buildTextShape(3, "KolomKiri", 500000, 1750000, 3950000, 4400000, cols[0], 2000, "222222", ""));
                bodyShapes.append(buildTextShape(4, "KolomKanan", 4694000, 1750000, 3950000, 4400000, cols[1], 2000, "222222", ""));
            } else {
                String alignB = (s.layout == 0 || s.layout == 3) ? " algn=\"ctr\"" : "";
                bodyShapes.append(buildTextShape(3, "Isi", 500000, s.layout == 0 ? 3100000 : 1750000, 8144000, 4400000, s.body, 2200, "222222", alignB));
            }
            String slideXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<p:sld xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                    + "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
                    + buildTextShape(2, "Judul", 500000, s.layout == 0 ? 1800000 : 400000, 8144000, 1100000, s.title, 3400, accent, titleAlign)
                    + bodyShapes
                    + "</p:spTree></p:cSld></p:sld>";
            OfficeUtils.putZip(z, "ppt/slides/slide" + n + ".xml", slideXml);

            if (!s.notes.trim().isEmpty()) {
                OfficeUtils.putZip(z, "ppt/slides/_rels/slide" + n + ".xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/notesSlide\" Target=\"../notesSlides/notesSlide" + n + ".xml\"/></Relationships>");
                String notesXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<p:notes xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\">"
                        + "<p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
                        + buildTextShape(2, "CatatanPembicara", 500000, 500000, 5858000, 7500000, s.notes, 1600, "111111", "")
                        + "</p:spTree></p:cSld></p:notes>";
                OfficeUtils.putZip(z, "ppt/notesSlides/notesSlide" + n + ".xml", notesXml);
            } else {
                OfficeUtils.putZip(z, "ppt/slides/_rels/slide" + n + ".xml.rels",
                        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>");
            }
        }
        z.finish();
        z.flush();
    }

    private String buildTextShape(int id, String name, long x, long y, long cx, long cy,
                                  String text, int sz, String colorHex, String pPrAlign) {
        StringBuilder paras = new StringBuilder();
        String[] lines = (text == null ? "" : text).split("\n", -1);
        for (String line : lines) {
            paras.append("<a:p>").append(pPrAlign.isEmpty() ? "" : "<a:pPr" + pPrAlign + "/>")
                 .append("<a:r><a:rPr lang=\"id-ID\" sz=\"").append(sz)
                 .append("\"><a:solidFill><a:srgbClr val=\"").append(colorHex)
                 .append("\"/></a:solidFill></a:rPr><a:t>").append(OfficeUtils.xmlEscape(line))
                 .append("</a:t></a:r></a:p>");
        }
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"" + id + "\" name=\"" + name + "\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>"
                + "<p:spPr><a:xfrm><a:off x=\"" + x + "\" y=\"" + y + "\"/><a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>"
                + "<p:txBody><a:bodyPr/><a:lstStyle/>" + paras + "</p:txBody></p:sp>";
    }

    private String getDisplayName(Uri uri) {
        String name = "Presentasi";
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && c.getString(i) != null) name = c.getString(i);
            }
        } catch (Exception ignored) {}
        return name;
    }

    @Override
    protected void onDestroy() {
        try {
            if (presenterTts != null) {
                presenterTts.stop();
                presenterTts.shutdown();
                presenterTts = null;
            }
        } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
