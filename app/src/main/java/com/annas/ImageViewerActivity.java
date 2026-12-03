package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.media.ExifInterface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Penampil Gambar Terpadu:
 * - Mendukung cubit layar untuk perbesar/perkecil, geser gambar, & putar gambar untuk pengguna awas.
 * - Mendukung pratinjau sementara kamera (bisa Bagikan / Tanya AI / Baca Teks tanpa wajib simpan, atau klik Simpan beri nama).
 * - Bar bawah ringkas teks murni: Deskripsi AI, Baca Teks (OCR langsung + TTS), Simpan, Bagikan, dan Hapus.
 */
public class ImageViewerActivity extends Activity {

    public static final String EXTRA_IMAGE_URI = "image_uri";
    public static final String EXTRA_IMAGE_PATH = "image_path";
    public static final String EXTRA_IMAGE_TITLE = "image_title";
    public static final String EXTRA_TEMP_CAPTURE = "temp_capture";
    public static final String EXTRA_TEMP_SUGGESTED_NAME = "temp_suggested_name";
    public static final String EXTRA_ALLOW_MULTI_PAGE = "allow_multi_page";

    public static final int RESULT_ADD_NEXT_PAGE = 9301;

    public static final class ScanPage {
        public final File file;
        public String cachedOcrText;

        ScanPage(File f) {
            this.file = f;
        }
    }

    private static final List<ScanPage> scanSessionPages = new ArrayList<>();

    public static synchronized void clearScanSession(Context ctx) {
        for (ScanPage p : scanSessionPages) {
            if (p != null && p.file != null && p.file.exists()) {
                try { p.file.delete(); } catch (Throwable ignored) {}
            }
        }
        scanSessionPages.clear();
    }

    public static synchronized int getScanSessionCount() {
        return scanSessionPages.size();
    }

    private static synchronized int registerSessionPage(File file) {
        if (file == null) return scanSessionPages.size();
        for (int i = 0; i < scanSessionPages.size(); i++) {
            if (scanSessionPages.get(i).file.getAbsolutePath().equals(file.getAbsolutePath())) {
                return i + 1;
            }
        }
        scanSessionPages.add(new ScanPage(file));
        return scanSessionPages.size();
    }

    private static synchronized void updateCachedOcr(File file, String ocr) {
        if (file == null || ocr == null) return;
        for (ScanPage p : scanSessionPages) {
            if (p.file.getAbsolutePath().equals(file.getAbsolutePath())) {
                p.cachedOcrText = ocr;
                break;
            }
        }
    }

    private static synchronized List<ScanPage> snapshotScanPages() {
        return new ArrayList<>(scanSessionPages);
    }

    private SharedPreferences prefs;
    private Uri imageUri;
    private File localFile;
    private Bitmap loadedBitmap;
    private boolean isTempCapture = false;
    private boolean allowMultiPage = false;
    private boolean returningForNextPage = false;
    private int currentPageNumber = 1;
    private String suggestedSaveName = "";
    private CameraTtsManager viewerTts;

    private ZoomImageView imageView;
    private TextView titleView, infoView;
    private LinearLayout tempActionRow;
    private Button btnSave, btnNextPage, btnDelete;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, prefs);

        Intent it = getIntent();
        String path = it != null ? it.getStringExtra(EXTRA_IMAGE_PATH) : null;
        String uriStr = it != null ? it.getStringExtra(EXTRA_IMAGE_URI) : null;
        String title = it != null ? it.getStringExtra(EXTRA_IMAGE_TITLE) : null;
        isTempCapture = it != null && it.getBooleanExtra(EXTRA_TEMP_CAPTURE, false);
        allowMultiPage = it != null && it.getBooleanExtra(EXTRA_ALLOW_MULTI_PAGE, false);
        suggestedSaveName = it != null ? it.getStringExtra(EXTRA_TEMP_SUGGESTED_NAME) : "";
        if (suggestedSaveName == null) suggestedSaveName = "";

        if (TextUtils.isEmpty(uriStr) && it != null && it.getData() != null) {
            uriStr = it.getData().toString();
        }
        if (!TextUtils.isEmpty(path)) {
            localFile = new File(path);
            imageUri = Uri.fromFile(localFile);
            if (TextUtils.isEmpty(title)) title = localFile.getName();
        } else if (!TextUtils.isEmpty(uriStr)) {
            imageUri = Uri.parse(uriStr);
            if ("file".equalsIgnoreCase(imageUri.getScheme()) && imageUri.getPath() != null) {
                localFile = new File(imageUri.getPath());
            }
            if (TextUtils.isEmpty(title)) title = imageUri.getLastPathSegment();
        }
        if (TextUtils.isEmpty(title)) title = "Penampil Gambar";

        if (isTempCapture && allowMultiPage && localFile != null) {
            currentPageNumber = registerSessionPage(localFile);
            if (currentPageNumber > 1) {
                title = "Halaman " + currentPageNumber + " - " + title;
            }
        }

        buildUi(title);
        loadImageAsync();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (viewerTts != null) {
            viewerTts.shutdown();
            viewerTts = null;
        }
        // Hapus file sementara bila pengguna keluar tanpa menyimpan dan bukan lanjut Halaman Berikutnya
        if (isTempCapture && !returningForNextPage && localFile != null && localFile.exists()) {
            try { localFile.delete(); } catch (Throwable ignored) {}
            synchronized (ImageViewerActivity.class) {
                scanSessionPages.removeIf(p -> p.file.getAbsolutePath().equals(localFile.getAbsolutePath()));
            }
        }
        if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
            loadedBitmap.recycle();
            loadedBitmap = null;
        }
    }

    private void buildUi(String title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Header Ringkas: Kembali | Judul & Info | Tampilan
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(UiKit.surface(prefs));
        header.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));

        Button btnBack = UiKit.makePillButton(this, "Kembali", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> finish());
        header.addView(btnBack);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(UiKit.dp(this, 10), 0, UiKit.dp(this, 8), 0);
        titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(UiKit.textPrimary(prefs));
        titleView.setTextSize(14.5f);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        infoView = new TextView(this);
        infoView.setText(isTempCapture
                ? ("Pratinjau sementara (" + getScanSessionCount() + " halaman) - ketuk Simpan atau Halaman Berikutnya")
                : "Memuat gambar...");
        infoView.setTextColor(UiKit.textMuted(prefs));
        infoView.setTextSize(11);
        titleCol.addView(titleView);
        titleCol.addView(infoView);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnZoomMenu = UiKit.makePillButton(this, "Tampilan", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> showZoomMenu());
        btnZoomMenu.setContentDescription("Opsi perbesar, perkecil, putar, dan reset gambar");
        header.addView(btnZoomMenu);
        root.addView(header);

        imageView = new ZoomImageView(this);
        imageView.setContentDescription("Pratinjau gambar: " + title + ". Gunakan dua jari untuk memperbesar atau perkecil.");
        root.addView(imageView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Panel Kontrol Bawah Rapi & Lega
        final LinearLayout bottomWrap = new LinearLayout(this);
        bottomWrap.setOrientation(LinearLayout.VERTICAL);
        bottomWrap.setBackgroundColor(UiKit.surface(prefs));
        final int padH = UiKit.dp(this, 8);
        final int padTop = UiKit.dp(this, 8);
        final int baseBottom = UiKit.dp(this, 16);
        bottomWrap.setPadding(padH, padTop, padH, baseBottom);
        if (Build.VERSION.SDK_INT >= 20) {
            bottomWrap.setOnApplyWindowInsetsListener((v, insets) -> {
                int sysBot = insets != null ? insets.getSystemWindowInsetBottom() : 0;
                v.setPadding(padH, padTop, padH, baseBottom + sysBot);
                return insets;
            });
        }

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnAiDesc = UiKit.makePillButton(this, "Deskripsi AI", UiKit.ACCENT_AI, Color.WHITE, v -> {
            if (imageUri == null) return;
            if (!AuthManager.isPremiumActive(this)) {
                AuthManager.showPremiumRequiredDialog(this, "AI Vision", null);
                return;
            }
            AiPowerToolsUI.launchVisionChooser(this, imageUri);
        });
        Button btnOcr = UiKit.makePillButton(this, "Baca Teks", UiKit.ACCENT_KB, Color.WHITE, v -> readTextRightHere());
        Button btnShare = UiKit.makePillButton(this, "Bagikan", UiKit.ACCENT_WARM, Color.WHITE, v -> shareCurrentImage());

        boolean canDelete = (localFile != null && localFile.exists() && localFile.canWrite());
        if (isTempCapture) {
            addRowButtons(actionRow, btnAiDesc, btnOcr, btnShare);
            bottomWrap.addView(actionRow);

            tempActionRow = new LinearLayout(this);
            tempActionRow.setOrientation(LinearLayout.HORIZONTAL);
            tempActionRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
            btnNextPage = UiKit.makePillButton(this, "Halaman Berikutnya", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> goCaptureNextPage());
            btnSave = UiKit.makePillButton(this, "Simpan", UiKit.ACCENT_OFFICE, Color.WHITE, v -> showSaveWithNameDialog());
            btnDelete = UiKit.makePillButton(this, "Hapus", UiKit.ACCENT_DANGER, Color.WHITE, v -> confirmDeleteImage());
            if (allowMultiPage) {
                addRowButtons(tempActionRow, btnNextPage, btnSave, btnDelete);
            } else {
                addRowButtons(tempActionRow, btnSave, btnDelete);
            }
            bottomWrap.addView(tempActionRow);
        } else {
            if (canDelete) {
                btnDelete = UiKit.makePillButton(this, "Hapus", UiKit.ACCENT_DANGER, Color.WHITE, v -> confirmDeleteImage());
                addRowButtons(actionRow, btnAiDesc, btnOcr, btnShare, btnDelete);
            } else {
                addRowButtons(actionRow, btnAiDesc, btnOcr, btnShare);
            }
            bottomWrap.addView(actionRow);
        }
        root.addView(bottomWrap);

        setContentView(root);
    }

    private void goCaptureNextPage() {
        if (localFile != null && localFile.exists()) {
            registerSessionPage(localFile);
        }
        returningForNextPage = true;
        setResult(RESULT_ADD_NEXT_PAGE);
        finish();
    }

    private void showZoomMenu() {
        final String[] opts = {"Perbesar", "Perkecil", "Putar 90 Derajat", "Reset Posisi Awal"};
        UiKit.dialog(this, prefs)
                .setTitle("Tampilan Gambar")
                .setItems(opts, (d, w) -> {
                    if (w == 0) imageView.zoomBy(1.4f);
                    else if (w == 1) imageView.zoomBy(0.7f);
                    else if (w == 2) imageView.rotate90();
                    else imageView.resetView();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    /** Membuka dialog beri nama + pilihan format simpan (PDF berhalaman, TXT gabungan teks, atau JPG). */
    private void showSaveWithNameDialog() {
        if (localFile != null && localFile.exists() && allowMultiPage) {
            registerSessionPage(localFile);
        }
        final List<ScanPage> pages = snapshotScanPages();
        final int pageCount = !pages.isEmpty() ? pages.size() : (localFile != null && localFile.exists() ? 1 : 0);
        if (pageCount == 0) {
            Toast.makeText(this, "Berkas gambar belum tersedia.", Toast.LENGTH_SHORT).show();
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 14);
        box.setPadding(p, UiKit.dp(this, 8), p, UiKit.dp(this, 4));

        TextView lbl = new TextView(this);
        lbl.setText((pageCount > 1 ? ("Total " + pageCount + " halaman siap disimpan.\n") : "")
                + "Tulis nama berkas (misalnya: Foto Kakak, Foto KTP, Novel Bab 1):");
        lbl.setTextColor(UiKit.textMuted(prefs));
        lbl.setTextSize(13);
        lbl.setPadding(0, 0, 0, UiKit.dp(this, 8));
        box.addView(lbl);

        final EditText edName = new EditText(this);
        edName.setSingleLine(true);
        String prefill = !suggestedSaveName.trim().isEmpty()
                ? suggestedSaveName.trim()
                : ("Scan_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()));
        edName.setText(prefill);
        edName.setHint("Nama berkas...");
        UiKit.styleEditText(this, edName, prefs);
        edName.selectAll();
        box.addView(edName);

        UiKit.dialog(this, prefs)
                .setTitle("Simpan " + (pageCount > 1 ? (pageCount + " Halaman") : "Hasil Foto"))
                .setView(box)
                .setPositiveButton("Simpan JPG", (d, w) -> {
                    String name = edName.getText().toString().trim();
                    if (pages.size() > 1) saveScanBatchAsJpgs(name, pages);
                    else saveSingleTempImageAs(name);
                })
                .setNeutralButton("Simpan PDF", (d, w) -> {
                    String name = edName.getText().toString().trim();
                    List<ScanPage> target = !pages.isEmpty() ? pages : Collections.singletonList(new ScanPage(localFile));
                    saveScanBatchAsPdf(name, target);
                })
                .setNegativeButton("Simpan TXT", (d, w) -> {
                    String name = edName.getText().toString().trim();
                    List<ScanPage> target = !pages.isEmpty() ? pages : Collections.singletonList(new ScanPage(localFile));
                    saveScanBatchAsTxt(name, target);
                })
                .show();
    }

    private static String sanitizeBaseName(String rawName, String fallbackPrefix) {
        String clean = rawName == null ? "" : rawName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        clean = clean.replaceAll("(?i)\\.(jpe?g|pdf|txt)$", "").trim();
        if (clean.isEmpty()) {
            clean = fallbackPrefix + "_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        }
        return clean;
    }

    private void saveSingleTempImageAs(String rawName) {
        if (localFile == null || !localFile.exists()) return;
        String baseName = sanitizeBaseName(rawName, "Foto");
        File dir = new File(OfficeUtils.resolveBackupRoot(this), "Kamera Tunanetra");
        if (!dir.exists()) dir.mkdirs();

        File dest = uniqueFile(dir, baseName, ".jpg");
        new Thread(() -> {
            try (FileInputStream in = new FileInputStream(localFile);
                 FileOutputStream out = new FileOutputStream(dest, false)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } catch (final Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Gagal menyimpan foto: " + e.getMessage(), Toast.LENGTH_LONG).show());
                return;
            }

            synchronized (ImageViewerActivity.class) {
                scanSessionPages.clear();
            }
            try { localFile.delete(); } catch (Throwable ignored) {}
            MediaScannerConnection.scanFile(this, new String[]{dest.getAbsolutePath()}, new String[]{"image/jpeg"}, null);

            runOnUiThread(() -> {
                if (isFinishing()) return;
                localFile = dest;
                imageUri = Uri.fromFile(dest);
                isTempCapture = false;
                if (tempActionRow != null) tempActionRow.setVisibility(View.GONE);
                titleView.setText(dest.getName());
                infoView.setText("Tersimpan di Kamera Tunanetra - " + FileManagerActivity.formatSizeStatic(dest.length()));
                Toast.makeText(this, "Disimpan: " + dest.getName(), Toast.LENGTH_LONG).show();
                OfficeUtils.announce(titleView, "Foto berhasil disimpan sebagai " + dest.getName());
            });
        }).start();
    }

    private void saveScanBatchAsJpgs(String rawName, final List<ScanPage> pages) {
        final String baseName = sanitizeBaseName(rawName, "Dokumen");
        final AlertDialog wait = UiKit.dialog(this, prefs)
                .setTitle("Menyimpan Foto")
                .setMessage("Menyimpan " + pages.size() + " halaman JPG...")
                .setCancelable(false)
                .create();
        wait.show();

        new Thread(() -> {
            File dir = new File(OfficeUtils.resolveBackupRoot(this), "Kamera Tunanetra");
            if (!dir.exists()) dir.mkdirs();
            List<File> savedFiles = new ArrayList<>();
            try {
                for (int i = 0; i < pages.size(); i++) {
                    File src = pages.get(i).file;
                    if (src == null || !src.exists()) continue;
                    File dest = uniqueFile(dir, baseName + "_Hal" + (i + 1), ".jpg");
                    try (FileInputStream in = new FileInputStream(src);
                         FileOutputStream out = new FileOutputStream(dest, false)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                    }
                    savedFiles.add(dest);
                }
                if (savedFiles.isEmpty()) throw new IllegalStateException("Tidak ada gambar yang dapat disimpan.");
                String[] scanPaths = new String[savedFiles.size()];
                for (int i = 0; i < savedFiles.size(); i++) scanPaths[i] = savedFiles.get(i).getAbsolutePath();
                MediaScannerConnection.scanFile(this, scanPaths, null, null);

                final File lastSaved = savedFiles.get(savedFiles.size() - 1);
                clearScanSession(this);
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (isFinishing()) return;
                    localFile = lastSaved;
                    imageUri = Uri.fromFile(lastSaved);
                    isTempCapture = false;
                    if (tempActionRow != null) tempActionRow.setVisibility(View.GONE);
                    titleView.setText(baseName + " (" + savedFiles.size() + " JPG)");
                    infoView.setText("Tersimpan " + savedFiles.size() + " halaman di Kamera Tunanetra");
                    Toast.makeText(this, savedFiles.size() + " halaman JPG tersimpan!", Toast.LENGTH_LONG).show();
                    OfficeUtils.announce(titleView, savedFiles.size() + " halaman foto berhasil disimpan.");
                });
            } catch (final Exception e) {
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    Toast.makeText(this, "Gagal menyimpan JPG: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void saveScanBatchAsPdf(String rawName, final List<ScanPage> pages) {
        final String baseName = sanitizeBaseName(rawName, "Dokumen_PDF");
        final AlertDialog wait = UiKit.dialog(this, prefs)
                .setTitle("Membuat PDF Berhalaman")
                .setMessage("Menyusun " + pages.size() + " halaman ke dalam PDF...")
                .setCancelable(false)
                .create();
        wait.show();

        new Thread(() -> {
            PdfDocument pdf = new PdfDocument();
            File dir = new File(OfficeUtils.resolveBackupRoot(this), "Dokumen Scan PDF");
            if (!dir.exists()) dir.mkdirs();
            final File destPdf = uniqueFile(dir, baseName, ".pdf");
            int writtenPages = 0;
            try {
                Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
                for (int i = 0; i < pages.size(); i++) {
                    File f = pages.get(i).file;
                    if (f == null || !f.exists()) continue;
                    Bitmap bmp = decodeUprightForExport(f, 1800);
                    if (bmp == null) continue;
                    try {
                        int pw = bmp.getWidth();
                        int ph = bmp.getHeight();
                        PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, writtenPages + 1).create();
                        PdfDocument.Page page = pdf.startPage(info);
                        Canvas canvas = page.getCanvas();
                        canvas.drawColor(Color.WHITE);
                        canvas.drawBitmap(bmp, 0, 0, paint);
                        pdf.finishPage(page);
                        writtenPages++;
                    } finally {
                        if (!bmp.isRecycled()) bmp.recycle();
                    }
                }
                if (writtenPages == 0) throw new IllegalStateException("Tidak ada halaman valid untuk dibuat PDF.");
                try (FileOutputStream fos = new FileOutputStream(destPdf, false)) {
                    pdf.writeTo(fos);
                }
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    Toast.makeText(this, "Gagal membuat PDF: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
                return;
            } finally {
                pdf.close();
            }

            MediaScannerConnection.scanFile(this, new String[]{destPdf.getAbsolutePath()}, new String[]{"application/pdf"}, null);
            final int totalWritten = writtenPages;
            clearScanSession(this);
            runOnUiThread(() -> {
                try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                isTempCapture = false;
                if (tempActionRow != null) tempActionRow.setVisibility(View.GONE);
                infoView.setText("PDF " + totalWritten + " halaman tersimpan: " + destPdf.getName());
                UiKit.dialog(this, prefs)
                        .setTitle("PDF Berhasil Disimpan")
                        .setMessage("Berkas PDF berisi " + totalWritten + " halaman tersimpan di:\n" + destPdf.getAbsolutePath())
                        .setPositiveButton("Buka PDF", (d, w) -> {
                            Intent i = new Intent(this, PdfReaderActivity.class);
                            i.putExtra("extra_uri", Uri.fromFile(destPdf).toString());
                            startActivity(i);
                            finish();
                        })
                        .setNeutralButton("Bagikan PDF", (d, w) -> OfficeUtils.shareLocalFile(this, destPdf, destPdf.getName()))
                        .setNegativeButton("Tutup", (d, w) -> finish())
                        .show();
            });
        }).start();
    }

    private void saveScanBatchAsTxt(String rawName, final List<ScanPage> pages) {
        final String baseName = sanitizeBaseName(rawName, "Teks_Scan");
        final AlertDialog wait = UiKit.dialog(this, prefs)
                .setTitle("Membaca dan Menyimpan TXT")
                .setMessage("Mengenali seluruh tulisan dari " + pages.size() + " halaman...")
                .setCancelable(false)
                .create();
        wait.show();

        new Thread(() -> {
            TextRecognizer rec = null;
            try {
                rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                StringBuilder allText = new StringBuilder();
                for (int i = 0; i < pages.size(); i++) {
                    ScanPage sp = pages.get(i);
                    String pageText = sp.cachedOcrText;
                    if (TextUtils.isEmpty(pageText) && sp.file != null && sp.file.exists()) {
                        Bitmap bmp = decodeUprightForExport(sp.file, 2560);
                        if (bmp != null) {
                            try {
                                pageText = extractOrderedTextFromBitmap(bmp, rec);
                                sp.cachedOcrText = pageText;
                            } finally {
                                if (!bmp.isRecycled()) bmp.recycle();
                            }
                        }
                    }
                    if (pages.size() > 1) {
                        if (allText.length() > 0) allText.append("\n\n");
                        allText.append("=== Halaman ").append(i + 1).append(" ===\n");
                    }
                    allText.append(!TextUtils.isEmpty(pageText) ? pageText : "(Tidak ada tulisan terbaca di halaman ini)");
                }
                final String finalTxt = allText.toString().trim();
                final File outTxt = OfficeUtils.saveTextToBackupFolder(this, "Teks & Catatan AI", baseName, finalTxt);
                clearScanSession(this);
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (isFinishing()) return;
                    isTempCapture = false;
                    if (tempActionRow != null) tempActionRow.setVisibility(View.GONE);
                    Toast.makeText(this, "Teks tersimpan: " + outTxt.getName(), Toast.LENGTH_LONG).show();
                    showOcrReaderDialog(finalTxt);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    Toast.makeText(this, "Gagal menyimpan TXT: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (rec != null) try { rec.close(); } catch (Throwable ignored) {}
            }
        }).start();
    }

    private static File uniqueFile(File dir, String baseName, String ext) {
        File dest = new File(dir, baseName + ext);
        int seq = 1;
        while (dest.exists()) {
            dest = new File(dir, baseName + "_" + seq + ext);
            seq++;
        }
        return dest;
    }

    private Bitmap decodeUprightForExport(File file, int maxDim) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
            int sample = 1;
            while ((bounds.outWidth / sample) > maxDim || (bounds.outHeight / sample) > maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            if (bmp == null) return null;
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            int ori = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int deg = 0;
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            if (deg == 0) return bmp;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap rot = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rot != bmp) bmp.recycle();
            return rot;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String extractOrderedTextFromBitmap(Bitmap bmp, TextRecognizer rec) throws Exception {
        Text visionText = Tasks.await(rec.process(InputImage.fromBitmap(bmp, 0)), 10, TimeUnit.SECONDS);
        String primary = formatOrderedOcrText(visionText, bmp.getWidth());

        // Jika hasil pass utama masih sedikit (< 40 huruf/angka), coba pass kontras tinggi untuk tinta pudar/redup
        int primaryAlnum = countAlnum(primary);
        if (primaryAlnum < 40) {
            Bitmap boosted = null;
            try {
                boosted = Bitmap.createBitmap(bmp.getWidth(), bmp.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(boosted);
                ColorMatrix cm = new ColorMatrix(new float[]{
                        1.26f, 0f, 0f, 0f, -26f,
                        0f, 1.26f, 0f, 0f, -26f,
                        0f, 0f, 1.26f, 0f, -26f,
                        0f, 0f, 0f, 1f, 0f
                });
                Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                p.setColorFilter(new ColorMatrixColorFilter(cm));
                c.drawBitmap(bmp, 0f, 0f, p);
                Text secondVision = Tasks.await(rec.process(InputImage.fromBitmap(boosted, 0)), 10, TimeUnit.SECONDS);
                String secondText = formatOrderedOcrText(secondVision, boosted.getWidth());
                if (countAlnum(secondText) > primaryAlnum) {
                    return secondText;
                }
            } catch (Throwable ignored) {
            } finally {
                if (boosted != null && !boosted.isRecycled()) boosted.recycle();
            }
        }
        return primary;
    }

    private static int countAlnum(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) n++;
        }
        return n;
    }

    private static String formatOrderedOcrText(Text visionText, int imgW) {
        List<Text.Line> allLines = new ArrayList<>();
        if (visionText != null) {
            for (Text.TextBlock block : visionText.getTextBlocks()) {
                allLines.addAll(block.getLines());
            }
        }
        if (allLines.isEmpty()) return "";

        // Cek apakah ini foto buku terbuka 2 halaman (kolom kiri & kanan terpisah oleh celah lipatan tengah)
        int midX = imgW / 2;
        int marginBand = Math.max(16, Math.round(imgW * 0.04f));
        List<Text.Line> leftPage = new ArrayList<>();
        List<Text.Line> rightPage = new ArrayList<>();
        int crossingCenter = 0;
        for (Text.Line line : allLines) {
            Rect r = line.getBoundingBox();
            String t = line.getText();
            if (r == null || t == null || t.trim().isEmpty()) continue;
            if (r.right <= midX + marginBand && r.centerX() < midX - marginBand / 2) {
                leftPage.add(line);
            } else if (r.left >= midX - marginBand && r.centerX() > midX + marginBand / 2) {
                rightPage.add(line);
            } else {
                crossingCenter++;
            }
        }

        if (leftPage.size() >= 3 && rightPage.size() >= 3 && crossingCenter <= 1) {
            sortOcrLinesTopToBottom(leftPage);
            sortOcrLinesTopToBottom(rightPage);
            StringBuilder sb = new StringBuilder();
            appendOcrLines(sb, leftPage);
            if (sb.length() > 0) sb.append("\n\n--- Halaman Kanan ---\n");
            appendOcrLines(sb, rightPage);
            return sb.toString().trim();
        }

        sortOcrLinesTopToBottom(allLines);
        StringBuilder sb = new StringBuilder();
        appendOcrLines(sb, allLines);
        return sb.toString().trim();
    }

    private static void sortOcrLinesTopToBottom(List<Text.Line> lines) {
        Collections.sort(lines, (a, b) -> {
            Rect ra = a.getBoundingBox();
            Rect rb = b.getBoundingBox();
            if (ra == null || rb == null) return 0;
            int dy = ra.top - rb.top;
            if (Math.abs(dy) > Math.max(10, Math.min(ra.height(), rb.height()) / 2)) {
                return Integer.compare(ra.top, rb.top);
            }
            return Integer.compare(ra.left, rb.left);
        });
    }

    private static void appendOcrLines(StringBuilder sb, List<Text.Line> lines) {
        for (Text.Line line : lines) {
            String t = line.getText();
            if (t != null && !t.trim().isEmpty()) {
                if (sb.length() > 0 && sb.charAt(sb.length() - 1) != '\n') sb.append('\n');
                sb.append(t.trim());
            }
        }
    }

    /** Membuka / membaca seluruh tulisan pada gambar secara langsung di tempat (Offline OCR + TTS Kamera). */
    private void readTextRightHere() {
        if (imageUri == null) return;
        final AlertDialog wait = UiKit.dialog(this, prefs)
                .setTitle("Membaca Tulisan")
                .setMessage("Memindai seluruh huruf pada gambar...")
                .setCancelable(false)
                .create();
        wait.show();

        new Thread(() -> {
            Bitmap ocrBmp = null;
            boolean ownsBmp = false;
            TextRecognizer rec = null;
            try {
                ocrBmp = decodeHighResUpright();
                ownsBmp = (ocrBmp != null && ocrBmp != loadedBitmap);
                if (ocrBmp == null) ocrBmp = loadedBitmap;
                if (ocrBmp == null) throw new IllegalStateException("Gambar belum siap dipindai.");

                rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                final String extracted = extractOrderedTextFromBitmap(ocrBmp, rec);
                if (localFile != null && !extracted.isEmpty()) {
                    updateCachedOcr(localFile, extracted);
                }
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (!isFinishing()) showOcrReaderDialog(extracted);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (!isFinishing()) Toast.makeText(this, "Gagal membaca teks: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            } finally {
                if (rec != null) try { rec.close(); } catch (Throwable ignored) {}
                if (ownsBmp && ocrBmp != null && !ocrBmp.isRecycled()) ocrBmp.recycle();
            }
        }).start();
    }

    private void showOcrReaderDialog(final String text) {
        if (TextUtils.isEmpty(text)) {
            UiKit.dialog(this, prefs)
                    .setTitle("Teks Tidak Ditemukan")
                    .setMessage("Tidak ada huruf yang jelas terbaca secara offline. Anda dapat mencoba tombol Deskripsi AI atau dekatkan kamera sedikit lagi.")
                    .setPositiveButton("Tutup", null)
                    .show();
            return;
        }

        if (viewerTts == null) {
            viewerTts = new CameraTtsManager(this, prefs, null);
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 12);
        box.setPadding(p, UiKit.dp(this, 8), p, UiKit.dp(this, 8));

        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(UiKit.textPrimary(prefs));
        tv.setTextSize(15);
        tv.setTextIsSelectable(true);
        tv.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 8));
        sv.addView(tv);
        box.addView(sv, new LinearLayout.LayoutParams(-1, UiKit.dp(this, 260)));

        LinearLayout toolsRow = new LinearLayout(this);
        toolsRow.setOrientation(LinearLayout.HORIZONTAL);
        toolsRow.setPadding(0, UiKit.dp(this, 8), 0, 0);
        Button btnSpeak = UiKit.makePillButton(this, "Bacakan", UiKit.ACCENT_AI, Color.WHITE, v -> {
            if (viewerTts.isSpeaking()) {
                viewerTts.stop();
            } else {
                String toSpeak = text.length() > 3800 ? text.substring(0, 3800) : text;
                viewerTts.speak(toSpeak, true);
            }
        });
        Button btnCopy = UiKit.makePillButton(this, "Salin", UiKit.ACCENT_OFFICE, Color.WHITE, v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("teks_ocr", text));
                Toast.makeText(this, "Seluruh teks disalin.", Toast.LENGTH_SHORT).show();
            }
        });
        Button btnSaveTxt = UiKit.makePillButton(this, "Simpan TXT", UiKit.ACCENT_KB, Color.WHITE, v -> {
            try {
                File out = OfficeUtils.saveTextToBackupFolder(this, "Hasil OCR Kamera", "Teks_Gambar", text);
                Toast.makeText(this, "Disimpan: " + out.getName(), Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Gagal simpan teks: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        });
        Button btnWord = UiKit.makePillButton(this, "Word Pro", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> {
            Intent i = new Intent(this, DocumentStudioActivity.class);
            i.putExtra("extra_ocr_uri", imageUri.toString());
            startActivity(i);
        });
        addRowButtons(toolsRow, btnSpeak, btnCopy, btnSaveTxt, btnWord);
        box.addView(toolsRow);

        AlertDialog dlg = UiKit.dialog(this, prefs)
                .setTitle("Hasil Baca Teks Gambar")
                .setView(box)
                .setNegativeButton("Tutup", (d, w) -> {
                    if (viewerTts != null) viewerTts.stop();
                })
                .create();
        dlg.setOnDismissListener(d -> {
            if (viewerTts != null) viewerTts.stop();
        });
        dlg.show();
    }

    private Bitmap decodeHighResUpright() {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is1 = OfficeUtils.openRead(this, imageUri)) {
                BitmapFactory.decodeStream(is1, null, bounds);
            }
            int sample = 1;
            while ((bounds.outWidth / sample) > 2560 || (bounds.outHeight / sample) > 2560) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream is2 = OfficeUtils.openRead(this, imageUri)) {
                bmp = BitmapFactory.decodeStream(is2, null, opts);
            }
            return applyExifRotation(bmp);
        } catch (Throwable t) {
            return null;
        }
    }

    private Bitmap applyExifRotation(Bitmap bmp) {
        if (bmp == null || localFile == null || !localFile.exists()) return bmp;
        try {
            ExifInterface exif = new ExifInterface(localFile.getAbsolutePath());
            int ori = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int deg = 0;
            if (ori == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (ori == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            if (deg == 0) return bmp;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (rotated != bmp) bmp.recycle();
            return rotated;
        } catch (Throwable ignored) {
            return bmp;
        }
    }

    private void confirmDeleteImage() {
        if (localFile == null || !localFile.exists()) return;
        if (isTempCapture) {
            if (getScanSessionCount() > 1) {
                UiKit.dialog(this, prefs)
                        .setTitle("Hapus Halaman")
                        .setMessage("Pilih tindakan untuk halaman ke-" + currentPageNumber + " ini:")
                        .setPositiveButton("Ulangi Halaman Ini", (d, w) -> {
                            try { localFile.delete(); } catch (Throwable ignored) {}
                            synchronized (ImageViewerActivity.class) {
                                scanSessionPages.removeIf(p -> p.file.getAbsolutePath().equals(localFile.getAbsolutePath()));
                            }
                            returningForNextPage = true;
                            setResult(RESULT_ADD_NEXT_PAGE);
                            finish();
                        })
                        .setNeutralButton("Buang Semua", (d, w) -> {
                            clearScanSession(this);
                            Toast.makeText(this, "Semua halaman sementara dibuang.", Toast.LENGTH_SHORT).show();
                            setResult(RESULT_CANCELED);
                            finish();
                        })
                        .setNegativeButton("Batal", null)
                        .show();
                return;
            }
            clearScanSession(this);
            try { localFile.delete(); } catch (Throwable ignored) {}
            Toast.makeText(this, "Foto sementara dibuang.", Toast.LENGTH_SHORT).show();
            setResult(RESULT_CANCELED);
            finish();
            return;
        }
        UiKit.dialog(this, prefs)
                .setTitle("Hapus Gambar")
                .setMessage("Yakin hapus gambar '" + localFile.getName() + "' secara permanen?")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus", (d, w) -> {
                    if (localFile.delete()) {
                        Toast.makeText(this, "Gambar dihapus.", Toast.LENGTH_SHORT).show();
                        setResult(RESULT_OK);
                        finish();
                    } else {
                        Toast.makeText(this, "Gagal menghapus gambar.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void addRowButtons(LinearLayout row, Button... btns) {
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < btns.length - 1) lp.rightMargin = UiKit.dp(this, 4);
            btns[i].setTextSize(11f);
            row.addView(btns[i], lp);
        }
    }

    private void loadImageAsync() {
        if (imageUri == null) {
            infoView.setText("Sumber gambar tidak ditemukan.");
            return;
        }
        new Thread(() -> {
            try {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                try (InputStream is1 = OfficeUtils.openRead(this, imageUri)) {
                    BitmapFactory.decodeStream(is1, null, bounds);
                }
                int sample = 1;
                while ((bounds.outWidth / sample) > 2048 || (bounds.outHeight / sample) > 2048) {
                    sample *= 2;
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = sample;
                Bitmap decoded;
                try (InputStream is2 = OfficeUtils.openRead(this, imageUri)) {
                    decoded = BitmapFactory.decodeStream(is2, null, opts);
                }
                final Bitmap bmp = applyExifRotation(decoded);
                final int origW = bounds.outWidth;
                final int origH = bounds.outHeight;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        if (bmp != null) bmp.recycle();
                        return;
                    }
                    if (bmp == null) {
                        infoView.setText("Format gambar tidak dapat dibaca.");
                        return;
                    }
                    loadedBitmap = bmp;
                    imageView.setImageBitmapAndFit(bmp);
                    String sz = (localFile != null && localFile.exists())
                            ? (" - " + FileManagerActivity.formatSizeStatic(localFile.length())) : "";
                    String prefix = isTempCapture
                            ? ("Hal " + currentPageNumber + "/" + Math.max(1, getScanSessionCount()) + " (Belum disimpan) - ")
                            : "";
                    infoView.setText(prefix + origW + " x " + origH + " piksel" + sz);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    if (!isFinishing()) infoView.setText("Gagal membuka gambar: " + t.getMessage());
                });
            }
        }).start();
    }

    private void shareCurrentImage() {
        try {
            if (localFile != null && localFile.exists()) {
                String shareName = (isTempCapture && !suggestedSaveName.trim().isEmpty())
                        ? (suggestedSaveName.trim().replaceAll("[\\\\/:*?\"<>|]", "_") + ".jpg")
                        : localFile.getName();
                OfficeUtils.shareLocalFile(this, localFile, shareName);
            } else if (imageUri != null) {
                OfficeUtils.shareContentUri(this, imageUri, titleView.getText().toString());
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Gagal membagikan gambar: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private static final class ZoomImageView extends ImageView {
        private final Matrix matrix = new Matrix();
        private final float[] mVals = new float[9];
        private final ScaleGestureDetector scaleDetector;
        private final PointF lastPt = new PointF();
        private boolean dragging = false;
        private Bitmap bmpRef;
        private float rotationDeg = 0f;

        ZoomImageView(Activity ctx) {
            super(ctx);
            setScaleType(ScaleType.MATRIX);
            scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    float factor = detector.getScaleFactor();
                    matrix.getValues(mVals);
                    float curScale = mVals[Matrix.MSCALE_X];
                    float target = curScale * factor;
                    if (target < 0.2f || target > 12f) return false;
                    matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                    setImageMatrix(matrix);
                    return true;
                }
            });
        }

        void setImageBitmapAndFit(Bitmap bmp) {
            this.bmpRef = bmp;
            this.rotationDeg = 0f;
            setImageBitmap(bmp);
            post(this::fitToScreen);
        }

        void resetView() {
            this.rotationDeg = 0f;
            fitToScreen();
        }

        void rotate90() {
            rotationDeg = (rotationDeg + 90f) % 360f;
            fitToScreen();
        }

        void zoomBy(float factor) {
            matrix.postScale(factor, factor, getWidth() / 2f, getHeight() / 2f);
            setImageMatrix(matrix);
        }

        private void fitToScreen() {
            if (bmpRef == null || getWidth() <= 0 || getHeight() <= 0) return;
            matrix.reset();
            float bw = bmpRef.getWidth();
            float bh = bmpRef.getHeight();
            float vw = getWidth();
            float vh = getHeight();
            boolean swapped = (rotationDeg == 90f || rotationDeg == 270f);
            float effW = swapped ? bh : bw;
            float effH = swapped ? bw : bh;
            float scale = Math.min(vw / effW, vh / effH);
            matrix.postTranslate(-bw / 2f, -bh / 2f);
            matrix.postRotate(rotationDeg);
            matrix.postScale(scale, scale);
            matrix.postTranslate(vw / 2f, vh / 2f);
            setImageMatrix(matrix);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                lastPt.set(event.getX(), event.getY());
                dragging = true;
            } else if (action == MotionEvent.ACTION_MOVE && dragging && !scaleDetector.isInProgress() && event.getPointerCount() == 1) {
                float dx = event.getX() - lastPt.x;
                float dy = event.getY() - lastPt.y;
                matrix.postTranslate(dx, dy);
                setImageMatrix(matrix);
                lastPt.set(event.getX(), event.getY());
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
            }
            return true;
        }
    }
}
