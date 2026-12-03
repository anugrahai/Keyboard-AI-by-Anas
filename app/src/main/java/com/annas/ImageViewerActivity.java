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
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Typeface;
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

    private SharedPreferences prefs;
    private Uri imageUri;
    private File localFile;
    private Bitmap loadedBitmap;
    private boolean isTempCapture = false;
    private String suggestedSaveName = "";
    private CameraTtsManager viewerTts;

    private ZoomImageView imageView;
    private TextView titleView, infoView;
    private Button btnSave, btnDelete;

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
        // Hapus file sementara bila pengguna keluar tanpa menekan Simpan
        if (isTempCapture && localFile != null && localFile.exists()) {
            try { localFile.delete(); } catch (Throwable ignored) {}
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
        infoView.setText(isTempCapture ? "Pratinjau sementara (belum disimpan ke galeri)" : "Memuat gambar...");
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

        // 1 Bar Bawah Bersih: Deskripsi AI | Baca Teks | Simpan (bila hasil kamera) | Bagikan | Hapus
        final LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setBackgroundColor(UiKit.surface(prefs));
        final int padH = UiKit.dp(this, 6);
        final int padTop = UiKit.dp(this, 8);
        final int baseBottom = UiKit.dp(this, 16);
        actionRow.setPadding(padH, padTop, padH, baseBottom);
        if (Build.VERSION.SDK_INT >= 20) {
            actionRow.setOnApplyWindowInsetsListener((v, insets) -> {
                int sysBot = insets != null ? insets.getSystemWindowInsetBottom() : 0;
                v.setPadding(padH, padTop, padH, baseBottom + sysBot);
                return insets;
            });
        }

        Button btnAiDesc = UiKit.makePillButton(this, "Deskripsi AI", UiKit.ACCENT_AI, Color.WHITE, v -> {
            if (imageUri == null) return;
            if (!AuthManager.isPremiumActive(this)) {
                AuthManager.showPremiumRequiredDialog(this, "AI Vision", null);
                return;
            }
            AiPowerToolsUI.launchVisionChooser(this, imageUri);
        });
        Button btnOcr = UiKit.makePillButton(this, "Baca Teks", UiKit.ACCENT_KB, Color.WHITE, v -> readTextRightHere());
        btnSave = UiKit.makePillButton(this, "Simpan", UiKit.ACCENT_OFFICE, Color.WHITE, v -> showSaveWithNameDialog());
        btnSave.setVisibility(isTempCapture ? View.VISIBLE : View.GONE);
        Button btnShare = UiKit.makePillButton(this, "Bagikan", UiKit.ACCENT_WARM, Color.WHITE, v -> shareCurrentImage());

        boolean canDelete = (localFile != null && localFile.exists() && localFile.canWrite());
        if (canDelete) {
            btnDelete = UiKit.makePillButton(this, "Hapus", UiKit.ACCENT_DANGER, Color.WHITE, v -> confirmDeleteImage());
            addRowButtons(actionRow, btnAiDesc, btnOcr, btnSave, btnShare, btnDelete);
        } else {
            addRowButtons(actionRow, btnAiDesc, btnOcr, btnSave, btnShare);
        }
        root.addView(actionRow);

        setContentView(root);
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

    /** Membuka dialog beri nama lalu menyimpan foto sementara ke folder permanen Kamera Tunanetra & Galeri. */
    private void showSaveWithNameDialog() {
        if (localFile == null || !localFile.exists()) {
            Toast.makeText(this, "Berkas gambar belum tersedia.", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 14);
        box.setPadding(p, UiKit.dp(this, 8), p, UiKit.dp(this, 4));

        TextView lbl = new TextView(this);
        lbl.setText("Tulis nama foto (misalnya: Foto Kakak, Foto KTP, Foto Buku):");
        lbl.setTextColor(UiKit.textMuted(prefs));
        lbl.setTextSize(13);
        lbl.setPadding(0, 0, 0, UiKit.dp(this, 8));
        box.addView(lbl);

        final EditText edName = new EditText(this);
        edName.setSingleLine(true);
        String prefill = !suggestedSaveName.trim().isEmpty()
                ? suggestedSaveName.trim()
                : ("Foto_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()));
        edName.setText(prefill);
        edName.setHint("Nama berkas foto...");
        UiKit.styleEditText(this, edName, prefs);
        edName.selectAll();
        box.addView(edName);

        UiKit.dialog(this, prefs)
                .setTitle("Simpan Foto ke Galeri")
                .setView(box)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", (d, w) -> saveTempImageAs(edName.getText().toString().trim()))
                .show();
    }

    private void saveTempImageAs(String rawName) {
        if (localFile == null || !localFile.exists()) return;
        String clean = rawName.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (clean.isEmpty()) {
            clean = "Foto_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        }
        String baseName = clean.toLowerCase(Locale.ROOT).endsWith(".jpg") || clean.toLowerCase(Locale.ROOT).endsWith(".jpeg")
                ? clean.replaceAll("(?i)\\.jpe?g$", "")
                : clean;

        File dir = new File(OfficeUtils.resolveBackupRoot(this), "Kamera Tunanetra");
        if (!dir.exists()) dir.mkdirs();

        File dest = new File(dir, baseName + ".jpg");
        int seq = 1;
        while (dest.exists()) {
            dest = new File(dir, baseName + "_" + seq + ".jpg");
            seq++;
        }

        final File finalDest = dest;
        new Thread(() -> {
            try (FileInputStream in = new FileInputStream(localFile);
                 FileOutputStream out = new FileOutputStream(finalDest, false)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } catch (final Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Gagal menyimpan foto: " + e.getMessage(), Toast.LENGTH_LONG).show());
                return;
            }

            // Hapus berkas sementara setelah salinan permanen berhasil
            try { localFile.delete(); } catch (Throwable ignored) {}
            MediaScannerConnection.scanFile(this, new String[]{finalDest.getAbsolutePath()}, new String[]{"image/jpeg"}, null);

            runOnUiThread(() -> {
                if (isFinishing()) return;
                localFile = finalDest;
                imageUri = Uri.fromFile(finalDest);
                isTempCapture = false;
                if (btnSave != null) btnSave.setVisibility(View.GONE);
                titleView.setText(finalDest.getName());
                String sz = FileManagerActivity.formatSizeStatic(finalDest.length());
                infoView.setText("Tersimpan di Kamera Tunanetra - " + sz);
                Toast.makeText(this, "Disimpan: " + finalDest.getName(), Toast.LENGTH_LONG).show();
                OfficeUtils.announce(titleView, "Foto berhasil disimpan sebagai " + finalDest.getName());
            });
        }).start();
    }

    /** Membaca seluruh tulisan di gambar secara langsung di tempat (Offline OCR + TTS Kamera). */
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
                Text visionText = Tasks.await(rec.process(InputImage.fromBitmap(ocrBmp, 0)), 10, TimeUnit.SECONDS);

                // Urutkan seluruh baris teks rapi dari atas ke bawah, kiri ke kanan
                List<Text.Line> allLines = new ArrayList<>();
                if (visionText != null) {
                    for (Text.TextBlock block : visionText.getTextBlocks()) {
                        allLines.addAll(block.getLines());
                    }
                }
                Collections.sort(allLines, (a, b) -> {
                    Rect ra = a.getBoundingBox();
                    Rect rb = b.getBoundingBox();
                    if (ra == null || rb == null) return 0;
                    int dy = ra.top - rb.top;
                    if (Math.abs(dy) > Math.max(10, Math.min(ra.height(), rb.height()) / 2)) {
                        return Integer.compare(ra.top, rb.top);
                    }
                    return Integer.compare(ra.left, rb.left);
                });

                StringBuilder sb = new StringBuilder();
                for (Text.Line line : allLines) {
                    String t = line.getText();
                    if (t != null && !t.trim().isEmpty()) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(t.trim());
                    }
                }
                final String extracted = sb.toString().trim();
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
                    String prefix = isTempCapture ? "Belum disimpan - " : "";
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
