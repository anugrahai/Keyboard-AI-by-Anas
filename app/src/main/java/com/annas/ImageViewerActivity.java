package com.annas;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;

/**
 * Penampil Gambar Terpadu:
 * - Mendukung cubit layar untuk perbesar/perkecil, geser gambar, & putar gambar untuk pengguna awas.
 * - Bar bawah ringkas teks murni: Deskripsi AI, Baca Teks (OCR), Bagikan, dan Hapus.
 */
public class ImageViewerActivity extends Activity {

    public static final String EXTRA_IMAGE_URI = "image_uri";
    public static final String EXTRA_IMAGE_PATH = "image_path";
    public static final String EXTRA_IMAGE_TITLE = "image_title";

    private SharedPreferences prefs;
    private Uri imageUri;
    private File localFile;
    private Bitmap loadedBitmap;

    private ZoomImageView imageView;
    private TextView titleView, infoView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, prefs);

        Intent it = getIntent();
        String path = it != null ? it.getStringExtra(EXTRA_IMAGE_PATH) : null;
        String uriStr = it != null ? it.getStringExtra(EXTRA_IMAGE_URI) : null;
        String title = it != null ? it.getStringExtra(EXTRA_IMAGE_TITLE) : null;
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
        if (loadedBitmap != null && !loadedBitmap.isRecycled()) {
            loadedBitmap.recycle();
            loadedBitmap = null;
        }
    }

    private void buildUi(String title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Header Ringkas: Kembali | Judul & Info | Menu Zoom/Putar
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
        infoView.setText("Memuat gambar...");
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

        // 1 Bar Bawah Bersih: Deskripsi AI | Baca Teks | Bagikan | Hapus
        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setBackgroundColor(UiKit.surface(prefs));
        actionRow.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 8), UiKit.dp(this, 10));

        Button btnAiDesc = UiKit.makePillButton(this, "Deskripsi AI", UiKit.ACCENT_AI, Color.WHITE, v -> {
            if (imageUri == null) return;
            if (!AuthManager.isPremiumActive(this)) {
                AuthManager.showPremiumRequiredDialog(this, "AI Vision", null);
                return;
            }
            AiPowerToolsUI.launchVisionChooser(this, imageUri);
        });
        Button btnOcr = UiKit.makePillButton(this, "Baca Teks", UiKit.ACCENT_KB, Color.WHITE, v -> {
            if (imageUri == null) return;
            Intent i = new Intent(this, DocumentStudioActivity.class);
            i.putExtra("extra_ocr_uri", imageUri.toString());
            startActivity(i);
        });
        Button btnShare = UiKit.makePillButton(this, "Bagikan", UiKit.ACCENT_OFFICE, Color.WHITE, v -> shareCurrentImage());

        if (localFile != null && localFile.exists() && localFile.canWrite()) {
            Button btnDelete = UiKit.makePillButton(this, "Hapus", UiKit.ACCENT_DANGER, Color.WHITE, v -> confirmDeleteImage());
            addRowButtons(actionRow, btnAiDesc, btnOcr, btnShare, btnDelete);
        } else {
            addRowButtons(actionRow, btnAiDesc, btnOcr, btnShare);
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

    private void confirmDeleteImage() {
        if (localFile == null || !localFile.exists()) return;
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
            if (i < btns.length - 1) lp.rightMargin = UiKit.dp(this, 5);
            btns[i].setTextSize(11.5f);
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
                final Bitmap bmp;
                try (InputStream is2 = OfficeUtils.openRead(this, imageUri)) {
                    bmp = BitmapFactory.decodeStream(is2, null, opts);
                }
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
                    infoView.setText(origW + " x " + origH + " piksel" + sz);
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
                OfficeUtils.shareLocalFile(this, localFile, localFile.getName());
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
