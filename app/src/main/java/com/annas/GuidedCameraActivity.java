package com.annas;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ExifInterface;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.FocusMeteringResult;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.Preview;
import androidx.camera.core.SurfaceOrientedMeteringPointFactory;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.core.resolutionselector.AspectRatioStrategy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.android.gms.tasks.Tasks;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;
import com.google.mlkit.vision.face.FaceLandmark;
import com.google.mlkit.vision.pose.Pose;
import com.google.mlkit.vision.pose.PoseDetection;
import com.google.mlkit.vision.pose.PoseDetector;
import com.google.mlkit.vision.pose.PoseLandmark;
import com.google.mlkit.vision.pose.defaults.PoseDetectorOptions;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Kamera Selfie dan Foto Tunanetra Presisi Tinggi (Offline Real-Time):
 * - Menggunakan CameraX + Sensor Kemiringan HP + ML Kit Face & Pose Detection.
 * - Mode Foto: Selfie Wajah, Setengah Badan, & Seluruh Badan (Berdiri, Duduk, Tidur/Baring).
 * - Mendukung Kamera Depan & Belakang, 3 tingkat ketelitian lurus, & TTS khusus terpisah dari Braille.
 * - Menolak memotret otomatis bila wajah/HP masih miring atau terpotong; langsung potret otomatis saat lurus & stabil.
 */
public class GuidedCameraActivity extends Activity implements LifecycleOwner, SensorEventListener {

    private static final int MODE_SELFIE_FACE = 0;
    private static final int MODE_HALF_BODY = 1;
    private static final int MODE_FULL_BODY = 2;
    private static final int MODE_DOC_FLAT = 3;
    private static final int MODE_SCREEN_UPRIGHT = 4;

    private static final int PREC_STRICT = 0;  // ±3.5..4.2 deg
    private static final int PREC_NORMAL = 1;  // ±6.0 deg
    private static final int PREC_RELAXED = 2; // ±9.0 deg

    private static final int REQ_CAM_PERM = 9201;
    private static final int REQ_VIEWER_RESULT = 9202;

    private final LifecycleRegistry lifecycleRegistry = new LifecycleRegistry(this);
    private SharedPreferences prefs;
    private CameraTtsManager ttsManager;
    private ToneGenerator toneGen;

    private SensorManager sensorManager;
    private Sensor gravitySensor;
    private volatile float phoneTiltDeg = 0f;
    private volatile float phonePitchFlatness = 0f;
    private volatile float smoothAx = 0f, smoothAy = 0f, smoothAz = 9.8f;
    private boolean sensorInit = false;

    private PreviewView previewView;
    private TextView tvGuidance, tvSubInfo;
    private Button btnMode, btnCamSwitch, btnTorch, btnPrecision, btnToggleGuide, btnBeat, btnCaptureNow, btnHelp;

    private static final String PREF_GUIDE_SEEN_PREFIX = "cam_guide_seen_v38_mode_";

    private ProcessCameraProvider cameraProvider;
    private Camera boundCamera;
    private ImageCapture imageCapture;
    private FaceDetector faceDetector;
    private PoseDetector poseDetector;
    private TextRecognizer textRecognizer;
    private final ExecutorService analysisExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private long lastFocusTriggerMs = 0L;
    private volatile boolean focusInFlight = false;
    private volatile boolean focusLockedOk = false;
    private int focusWaitAttempts = 0;
    private int lastDocStableLines = 0;
    private int lastDocStableAlnum = 0;
    private int docConsistentFrames = 0;
    private int lastAlignedLinesForVerify = 0;
    private int lastAlignedAlnumForVerify = 0;

    private int framingMode = MODE_SELFIE_FACE;
    private int precisionMode = PREC_STRICT;
    private boolean useFrontCamera = true;
    private boolean torchOn = false;
    private volatile boolean guidanceActive = true;
    private volatile boolean guideModalOpen = false;
    private volatile boolean beatEnabled = true;
    private volatile boolean cameraBound = false;
    private volatile boolean activityActive = false;
    private volatile boolean analyzingFrame = false;
    private volatile boolean capturingNow = false;
    private volatile float currentVisualScore = 0f;

    private volatile boolean beatLoopRunning = false;
    private Thread beatThread;

    private long steadyStartMs = 0L;
    private boolean steadyTonePlayed = false;
    private long lastSpokenMs = 0L;
    private String lastSpokenKey = "";
    private String pendingKey = "";
    private int pendingKeyCount = 0;
    private int hintRepeatCount = 0;
    private float lastTrackedCx = -1f;
    private String lastTrackedPosKey = "";
    private short[] shutterPcm;

    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return lifecycleRegistry;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE);

        prefs = OfficeUtils.mainPrefs(this);
        if (!AuthManager.isPremiumActive(this)) {
            Toast.makeText(this, "Kamera dan Selfie Tunanetra khusus Anggota Premium.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        UiKit.applySystemBars(this, prefs);

        try { toneGen = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85); }
        catch (Throwable ignored) {}
        shutterPcm = buildShutterClickPcm();

        ttsManager = new CameraTtsManager(this, prefs, () -> {
            if (!isFinishing() && prefs.getBoolean(CameraTtsManager.PREF_SETUP_DONE, false)) {
                speakGuide("Kamera siap. " + getModeLabel(), true);
            }
        });

        sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
        if (sensorManager != null) {
            gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (gravitySensor == null) gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        }

        FaceDetectorOptions faceOpts = new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .setMinFaceSize(0.14f)
                .build();
        faceDetector = FaceDetection.getClient(faceOpts);

        PoseDetectorOptions poseOpts = new PoseDetectorOptions.Builder()
                .setDetectorMode(PoseDetectorOptions.STREAM_MODE)
                .build();
        poseDetector = PoseDetection.getClient(poseOpts);

        textRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        ImageViewerActivity.clearScanSession(this);

        buildUi();
        checkSetupAndPermissions();
    }

    @Override
    protected void onStart() {
        super.onStart();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START);
    }

    @Override
    protected void onResume() {
        super.onResume();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME);
        if (sensorManager != null && gravitySensor != null) {
            sensorManager.registerListener(this, gravitySensor, SensorManager.SENSOR_DELAY_UI);
        }
        capturingNow = false;
        activityActive = true;
        resetGuidanceState();
        startBeatEngine();
    }

    private void resetGuidanceState() {
        steadyStartMs = 0L;
        steadyTonePlayed = false;
        lastSpokenKey = "";
        pendingKey = "";
        pendingKeyCount = 0;
        hintRepeatCount = 0;
        lastTrackedCx = -1f;
        lastTrackedPosKey = "";
        currentVisualScore = 0f;
        focusWaitAttempts = 0;
        focusLockedOk = false;
        focusInFlight = false;
        lastDocStableLines = 0;
        lastDocStableAlnum = 0;
        docConsistentFrames = 0;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VIEWER_RESULT) {
            capturingNow = false;
            resetGuidanceState();
            if (resultCode == ImageViewerActivity.RESULT_ADD_NEXT_PAGE) {
                int nextNum = ImageViewerActivity.getScanSessionCount() + 1;
                speakGuide("Siap memotret halaman " + nextNum + ". Arahkan kamera ke halaman berikutnya.", true);
            } else {
                int cnt = ImageViewerActivity.getScanSessionCount();
                if (cnt == 0) updateButtonsUi();
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityActive = false;
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE);
        if (sensorManager != null) sensorManager.unregisterListener(this);
        if (ttsManager != null) ttsManager.stop();
        stopBeatEngine();
    }

    @Override
    protected void onStop() {
        super.onStop();
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        activityActive = false;
        stopBeatEngine();
        ImageViewerActivity.clearScanSession(this);
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY);
        if (cameraProvider != null) {
            try { cameraProvider.unbindAll(); } catch (Throwable ignored) {}
        }
        if (faceDetector != null) try { faceDetector.close(); } catch (Throwable ignored) {}
        if (poseDetector != null) try { poseDetector.close(); } catch (Throwable ignored) {}
        if (textRecognizer != null) try { textRecognizer.close(); } catch (Throwable ignored) {}
        if (ttsManager != null) ttsManager.shutdown();
        if (toneGen != null) try { toneGen.release(); } catch (Throwable ignored) {}
        analysisExec.shutdownNow();
    }

    // =========================================================================
    // UI KAMERA TUNANETRA (100% TEKS BIASA TANPA EMOJI)
    // =========================================================================

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(UiKit.surface(prefs));
        header.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));

        Button btnBack = UiKit.makePillButton(this, "Kembali", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> finish());
        header.addView(btnBack);

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Kamera Tunanetra");
        tvTitle.setTextColor(UiKit.textPrimary(prefs));
        tvTitle.setTextSize(15);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setPadding(UiKit.dp(this, 8), 0, UiKit.dp(this, 6), 0);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnHelp = UiKit.makePillButton(this, "Panduan", UiKit.ACCENT_OFFICE, Color.WHITE,
                v -> showCurrentModeGuideDialog(false));
        btnHelp.setContentDescription("Panduan lengkap cara memposisikan HP dan objek untuk mode kamera ini");
        LinearLayout.LayoutParams helpLp = new LinearLayout.LayoutParams(-2, -2);
        helpLp.rightMargin = UiKit.dp(this, 6);
        header.addView(btnHelp, helpLp);

        Button btnTtsSetup = UiKit.makePillButton(this, "TTS", UiKit.ACCENT_AI, Color.WHITE,
                v -> CameraTtsManager.showSetupDialog(this, prefs, ttsManager, null));
        btnTtsSetup.setContentDescription("Setelan suara TTS kamera");
        header.addView(btnTtsSetup);
        root.addView(header);

        // Preview Kamera + Banner Panduan Real-Time
        FrameLayout stage = new FrameLayout(this);
        previewView = new PreviewView(this);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        stage.addView(previewView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout statusOverlay = new LinearLayout(this);
        statusOverlay.setOrientation(LinearLayout.VERTICAL);
        statusOverlay.setBackgroundColor(Color.parseColor("#B30B1120"));
        statusOverlay.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));

        tvGuidance = new TextView(this);
        tvGuidance.setText("Menyiapkan kamera...");
        tvGuidance.setTextColor(Color.WHITE);
        tvGuidance.setTextSize(17);
        tvGuidance.setTypeface(null, Typeface.BOLD);
        tvGuidance.setGravity(Gravity.CENTER);
        statusOverlay.addView(tvGuidance);

        tvSubInfo = new TextView(this);
        tvSubInfo.setText("Arahkan kamera dengan tenang sampai posisi lurus sempurna.");
        tvSubInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvSubInfo.setTextSize(12);
        tvSubInfo.setGravity(Gravity.CENTER);
        statusOverlay.addView(tvSubInfo);

        stage.addView(statusOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        root.addView(stage, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Panel Kontrol Bawah
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setBackgroundColor(UiKit.surface(prefs));
        controls.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 10), UiKit.dp(this, 10), UiKit.dp(this, 14));

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setPadding(0, 0, 0, UiKit.dp(this, 6));
        btnMode = UiKit.makePillButton(this, "Mode: " + getModeLabel(), UiKit.ACCENT_KB, Color.WHITE, v -> showModeChooser());
        btnCamSwitch = UiKit.makePillButton(this, "Kamera: Depan", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> toggleCameraLens());
        btnTorch = UiKit.makePillButton(this, "Lampu: Mati", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> toggleTorch());
        addRowButtons(row1, btnMode, btnCamSwitch, btnTorch);
        controls.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setPadding(0, 0, 0, UiKit.dp(this, 8));
        btnPrecision = UiKit.makePillButton(this, "Ketelitian: Super Ketat", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> cyclePrecision());
        btnToggleGuide = UiKit.makePillButton(this, "Panduan: Aktif", UiKit.ACCENT_OFFICE, Color.WHITE, v -> toggleGuidance());
        btnBeat = UiKit.makePillButton(this, "Beat: Aktif", UiKit.ACCENT_WARM, Color.WHITE, v -> toggleBeat());
        addRowButtons(row2, btnPrecision, btnToggleGuide, btnBeat);
        controls.addView(row2);

        btnCaptureNow = UiKit.makePillButton(this, "Ambil Foto Sekarang (Manual)", UiKit.ACCENT_AI, Color.WHITE, v -> capturePhotoNow(false));
        btnCaptureNow.setMinimumHeight(UiKit.dp(this, 48));
        controls.addView(btnCaptureNow, new LinearLayout.LayoutParams(-1, -2));

        root.addView(controls);
        setContentView(root);
    }

    private void addRowButtons(LinearLayout row, Button... btns) {
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < btns.length - 1) lp.rightMargin = UiKit.dp(this, 6);
            btns[i].setTextSize(12);
            row.addView(btns[i], lp);
        }
    }

    // =========================================================================
    // SETUP TTS AWAL (SEKALI SAJA) + PILIHAN MODE + IZIN KAMERA
    // =========================================================================

    private void checkSetupAndPermissions() {
        if (!prefs.getBoolean(CameraTtsManager.PREF_SETUP_DONE, false)) {
            CameraTtsManager.showSetupDialog(this, prefs, ttsManager, this::askInitialModeAndPermission);
        } else {
            askInitialModeAndPermission();
        }
    }

    private void askInitialModeAndPermission() {
        showModeChooserInternal(true);
    }

    private void showModeChooser() {
        showModeChooserInternal(false);
    }

    private void showModeChooserInternal(final boolean checkPermAfter) {
        final String[] opts = {
                "Selfie Wajah (Otomatis luruskan wajah, posisi & jarak)",
                "Setengah Badan (Wajah dan kedua bahu sejajar)",
                "Seluruh Badan (Berdiri, duduk, atau tidur/baring asal tampak penuh)",
                "Foto Dokumen / Buku / KTP (Datar ke meja, semua huruf utuh)",
                "Foto Layar Laptop / Monitor (Tegak ke depan, semua teks masuk)"
        };
        UiKit.dialog(this, prefs)
                .setTitle("Pilih Mode Foto Tunanetra")
                .setItems(opts, (d, w) -> {
                    framingMode = w;
                    if ((w == MODE_FULL_BODY || w == MODE_DOC_FLAT || w == MODE_SCREEN_UPRIGHT) && useFrontCamera) {
                        useFrontCamera = false; // Default kamera belakang untuk seluruh badan, dokumen, & layar laptop
                    } else if (w == MODE_SELFIE_FACE && !useFrontCamera && checkPermAfter) {
                        useFrontCamera = true;
                    }
                    resetGuidanceState();
                    updateButtonsUi();
                    speakGuide("Mode dipilih: " + getModeLabel(), true);
                    if (checkPermAfter) {
                        ensureCameraPermissionAndStart();
                    } else {
                        bindCameraUseCases();
                        maybeShowModeGuideOnFirstOpen();
                    }
                })
                .setCancelable(!checkPermAfter)
                .setNegativeButton(checkPermAfter ? "Lanjutkan" : "Tutup", (d, w) -> {
                    if (checkPermAfter) ensureCameraPermissionAndStart();
                })
                .show();
    }

    private void ensureCameraPermissionAndStart() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAM_PERM);
        } else {
            startCamera();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_CAM_PERM) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startCamera();
            } else {
                Toast.makeText(this, "Izin kamera wajib diaktifkan untuk mengambil foto.", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
                if (previewView != null) {
                    previewView.post(() -> {
                        bindCameraUseCases();
                        maybeShowModeGuideOnFirstOpen();
                    });
                } else {
                    bindCameraUseCases();
                    maybeShowModeGuideOnFirstOpen();
                }
            } catch (Throwable t) {
                Toast.makeText(this, "Kamera gagal dibuka: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }, mainHandler::post);
    }

    private void bindCameraUseCases() {
        if (cameraProvider == null) return;
        try {
            cameraProvider.unbindAll();
            CameraSelector selector = new CameraSelector.Builder()
                    .requireLensFacing(useFrontCamera ? CameraSelector.LENS_FACING_FRONT : CameraSelector.LENS_FACING_BACK)
                    .build();

            ResolutionSelector ratio43 = new ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .build();

            Preview preview = new Preview.Builder()
                    .setResolutionSelector(ratio43)
                    .build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

            imageCapture = new ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                    .setResolutionSelector(ratio43)
                    .build();

            ImageAnalysis.Builder analysisBuilder = new ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST);
            if (isTextScanMode()) {
                // Gunakan resolusi tinggi 4:3 (1600x1200) untuk mode Dokumen/KTP/Buku/Layar agar huruf kecil tajam & tepi akurat
                ResolutionSelector resSel = new ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(new ResolutionStrategy(
                                new Size(1600, 1200),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                        .build();
                analysisBuilder.setResolutionSelector(resSel);
            } else {
                analysisBuilder.setResolutionSelector(ratio43);
            }
            ImageAnalysis analysis = analysisBuilder.build();
            analysis.setAnalyzer(analysisExec, this::analyzeFrame);

            UseCaseGroup.Builder groupBuilder = new UseCaseGroup.Builder()
                    .addUseCase(preview)
                    .addUseCase(imageCapture)
                    .addUseCase(analysis);
            ViewPort vp = previewView != null ? previewView.getViewPort() : null;
            if (vp != null) {
                groupBuilder.setViewPort(vp);
            }
            boundCamera = cameraProvider.bindToLifecycle(this, selector, groupBuilder.build());
            if (useFrontCamera) torchOn = false;
            try {
                if (boundCamera != null && boundCamera.getCameraInfo().hasFlashUnit()) {
                    boundCamera.getCameraControl().enableTorch(torchOn && !useFrontCamera);
                }
            } catch (Throwable ignored) {}
            cameraBound = true;
            updateButtonsUi();
        } catch (Throwable t) {
            boundCamera = null;
            cameraBound = false;
            Toast.makeText(this, "Gagal memulai lensa kamera: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // =========================================================================
    // SENSOR KEMIRINGAN HP REAL-TIME
    // =========================================================================

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event == null || event.values == null || event.values.length < 3) return;
        float ax = event.values[0];
        float ay = event.values[1];
        float az = event.values[2];
        double norm = Math.sqrt(ax * ax + ay * ay + az * az);
        if (norm < 1.0) return;
        // Hitung kemiringan horizon 3D yang bebas pengaruh sudut mendongak/menunduk (pitch)
        float rawTilt;
        if (Math.abs(ay) >= Math.abs(ax)) {
            rawTilt = (float) Math.toDegrees(Math.atan2(ax, Math.hypot(ay, az)));
        } else {
            double degLandscape = Math.toDegrees(Math.atan2(ax, Math.hypot(ay, az)));
            rawTilt = (float) (Math.abs(degLandscape) - 90.0);
        }
        float rawPitch = (float) Math.toDegrees(Math.atan2(az, Math.hypot(ax, ay)));
        if (!sensorInit) {
            phoneTiltDeg = rawTilt;
            phonePitchFlatness = rawPitch;
            smoothAx = ax;
            smoothAy = ay;
            smoothAz = az;
            sensorInit = true;
        } else {
            // Filter halus agar getaran tangan kecil tidak bikin arahan bolak-balik
            phoneTiltDeg = phoneTiltDeg * 0.75f + rawTilt * 0.25f;
            phonePitchFlatness = phonePitchFlatness * 0.75f + rawPitch * 0.25f;
            smoothAx = smoothAx * 0.75f + ax * 0.25f;
            smoothAy = smoothAy * 0.75f + ay * 0.25f;
            smoothAz = smoothAz * 0.75f + az * 0.25f;
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    // =========================================================================
    // ANALISIS FRAME REAL-TIME (CAHAYA + KEMIRINGAN HP + ML KIT FACE/POSE)
    // =========================================================================

    @androidx.annotation.OptIn(markerClass = androidx.camera.core.ExperimentalGetImage.class)
    private void analyzeFrame(@NonNull final ImageProxy imageProxy) {
        if (!guidanceActive || guideModalOpen || capturingNow || analyzingFrame) {
            imageProxy.close();
            return;
        }
        android.media.Image mediaImg = imageProxy.getImage();
        if (mediaImg == null) {
            imageProxy.close();
            return;
        }
        analyzingFrame = true;

        final int rot = imageProxy.getImageInfo().getRotationDegrees();
        final int uprightW = (rot == 90 || rot == 270) ? imageProxy.getHeight() : imageProxy.getWidth();
        final int uprightH = (rot == 90 || rot == 270) ? imageProxy.getWidth() : imageProxy.getHeight();
        final double luma = computeAverageLuma(imageProxy);
        final boolean textMode = isTextScanMode();

        // Cek gelap atau backlight silau sebelum ML Kit biar cepat
        if (luma < (textMode ? 28.0 : 34.0)) {
            currentVisualScore = 0f;
            steadyStartMs = 0L;
            mainHandler.post(() -> updateGuidance("DARK", "Cahayanya redup nih, tambah lampu atau geser ke tempat lebih terang", "Kecerahan rendah", false));
            analyzingFrame = false;
            imageProxy.close();
            return;
        }
        if (luma > (textMode ? 248.0 : 242.0)) {
            currentVisualScore = 0f;
            steadyStartMs = 0L;
            mainHandler.post(() -> updateGuidance("GLARE", "Cahayanya terlalu silau kena pantulan lampu, geser sudut sedikit biar tulisan jelas", "Terlalu silau", false));
            analyzingFrame = false;
            imageProxy.close();
            return;
        }

        // Cek apakah HP terlalu mendongak/menunduk pada mode selfie/setengah badan/layar laptop
        if (!textMode && framingMode != MODE_FULL_BODY && Math.abs(phonePitchFlatness) > 52f) {
            currentVisualScore = 0.08f;
            steadyStartMs = 0L;
            final boolean facingUp = phonePitchFlatness < -52f;
            final String key = facingUp ? "PITCH_DN" : "PITCH_UP";
            final String msg = facingUp
                    ? "HP terlalu mendongak ke atas, tegakkan sedikit hadap depan"
                    : "HP terlalu menunduk ke bawah, tegakkan hadap ke depan ya";
            mainHandler.post(() -> updateGuidance(key, msg, String.format(Locale.US, "Sudut tegak HP: %.0f derajat", Math.abs(phonePitchFlatness)), false));
            analyzingFrame = false;
            imageProxy.close();
            return;
        }

        final double[] sharpGrid = textMode ? computeSharpnessGrid4x4(imageProxy, rot) : null;
        final int[] lumaGrid = textMode ? sampleUprightLumaGrid(imageProxy, rot, 64, 48) : null;
        InputImage inputImg = InputImage.fromMediaImage(mediaImg, rot);
        if (framingMode == MODE_SELFIE_FACE) {
            faceDetector.process(inputImg)
                    .addOnSuccessListener(faces -> handleFaceResult(faces, uprightW, uprightH))
                    .addOnFailureListener(e -> {
                        currentVisualScore = 0f;
                        steadyStartMs = 0L;
                        updateGuidance("SCAN", "Mencari wajah", "", false);
                    })
                    .addOnCompleteListener(t -> {
                        analyzingFrame = false;
                        imageProxy.close();
                    });
        } else if (textMode) {
            textRecognizer.process(inputImg)
                    .addOnSuccessListener(visionText -> handleTextScanResult(visionText, uprightW, uprightH, sharpGrid, lumaGrid))
                    .addOnFailureListener(e -> {
                        currentVisualScore = 0f;
                        steadyStartMs = 0L;
                        updateGuidance("SCAN_TXT", "Mencari tulisan", "", false);
                    })
                    .addOnCompleteListener(t -> {
                        analyzingFrame = false;
                        imageProxy.close();
                    });
        } else {
            poseDetector.process(inputImg)
                    .addOnSuccessListener(pose -> handlePoseResult(pose, uprightW, uprightH))
                    .addOnFailureListener(e -> {
                        currentVisualScore = 0f;
                        steadyStartMs = 0L;
                        updateGuidance("SCAN", "Mencari posisi tubuh", "", false);
                    })
                    .addOnCompleteListener(t -> {
                        analyzingFrame = false;
                        imageProxy.close();
                    });
        }
    }

    private void handleFaceResult(List<Face> faces, int w, int h) {
        if (faces == null || faces.isEmpty()) {
            currentVisualScore = 0f;
            steadyStartMs = 0L;
            lastTrackedCx = -1f;
            lastTrackedPosKey = "";
            String hint = Math.abs(phoneTiltDeg) > getMaxPhoneTiltDeg()
                    ? ("Wajah belum kelihatan nih, pegang HP tegak lalu arahkan ke wajahmu")
                    : (useFrontCamera ? "Wajah belum kelihatan, arahkan kamera depan agak ke wajahmu" : "Wajah belum kelihatan, arahkan kamera ke wajah");
            updateGuidance("NO_FACE", hint, "Wajah belum terdeteksi", false);
            return;
        }
        Face best = faces.get(0);
        for (int i = 1; i < faces.size(); i++) {
            Face f = faces.get(i);
            if (f.getBoundingBox().width() * f.getBoundingBox().height()
                    > best.getBoundingBox().width() * best.getBoundingBox().height()) {
                best = f;
            }
        }

        Rect box = best.getBoundingBox();
        float cx = box.centerX() / (float) Math.max(1, w);
        float cy = box.centerY() / (float) Math.max(1, h);
        float sizeRatio = box.width() / (float) Math.max(1, w);

        float maxPhoneTilt = getMaxPhoneTiltDeg();
        float maxRoll = getMaxFaceRollDeg();
        float maxYaw = getMaxFaceYawDeg();
        float centerTol = getCenterTol();

        // Hitung skor kelurusan & posisi kontinu (0.15 .. 1.0) untuk mengatur kecepatan beat sonar!
        float distScore;
        if (sizeRatio < 0.27f) distScore = Math.max(0f, sizeRatio / 0.27f);
        else if (sizeRatio > 0.56f) distScore = Math.max(0f, 1f - (sizeRatio - 0.56f) / 0.30f);
        else distScore = 1f;
        float errX = Math.max(0f, Math.abs(cx - 0.5f) - centerTol * 0.25f);
        float posXScore = Math.max(0f, 1f - errX / 0.35f);
        float idealCy = 0.41f;
        float posYScore = Math.max(0f, 1f - Math.abs(cy - idealCy) / 0.32f);

        FaceLandmark lEyeLm = best.getLandmark(FaceLandmark.LEFT_EYE);
        FaceLandmark rEyeLm = best.getLandmark(FaceLandmark.RIGHT_EYE);
        FaceLandmark noseLm = best.getLandmark(FaceLandmark.NOSE_BASE);

        float headTiltSignedDeg;
        if (lEyeLm != null && rEyeLm != null) {
            float eyeDx = Math.max(1f, Math.abs(lEyeLm.getPosition().x - rEyeLm.getPosition().x));
            float eyeDy = rEyeLm.getPosition().y - lEyeLm.getPosition().y;
            headTiltSignedDeg = (float) Math.toDegrees(Math.atan2(eyeDy, eyeDx));
        } else {
            float rawZ = best.getHeadEulerAngleZ();
            headTiltSignedDeg = useFrontCamera ? rawZ : -rawZ;
        }
        float headRollScore = Math.max(0f, 1f - Math.abs(headTiltSignedDeg) / (maxRoll * 2.6f));
        float yaw = best.getHeadEulerAngleY();
        float yawScore = Math.max(0f, 1f - Math.abs(yaw) / (maxYaw * 2.5f));

        // Skor visual gabung (kemiringan HP ikut dihitung real-time juga pada 50Hz di BeatEngine!)
        currentVisualScore = Math.max(0.16f, Math.min(0.96f,
                distScore * 0.25f + posXScore * 0.25f + posYScore * 0.20f + headRollScore * 0.15f + yawScore * 0.15f));

        // Kumpulkan semua kendala agar bisa memberi arahan lengkap & gak bikin bingung "ke kanan terus"
        String distKey = null;
        String distPhrase = null;
        if (sizeRatio < 0.27f) {
            distKey = "FAR";
            distPhrase = "dekatkan HP sedikit lagi";
        } else if (sizeRatio > 0.56f || box.top < h * 0.04f || box.bottom > h * 0.94f) {
            distKey = "NEAR";
            distPhrase = "mundurkan HP sedikit ya biar gak kepotong";
        }

        String posXKey = null;
        String posXPhrase = null;
        if (cx < 0.5f - centerTol) {
            posXKey = useFrontCamera ? "POS_R" : "POS_L";
            posXPhrase = useFrontCamera ? "geser posisi HP sedikit ke kanan" : "arahkan kamera sedikit ke kiri";
        } else if (cx > 0.5f + centerTol) {
            posXKey = useFrontCamera ? "POS_L" : "POS_R";
            posXPhrase = useFrontCamera ? "geser posisi HP sedikit ke kiri" : "arahkan kamera sedikit ke kanan";
        }

        String posYKey = null;
        String posYPhrase = null;
        if (cy < 0.30f - (centerTol * 0.5f) || box.top < h * 0.06f) {
            posYKey = "POS_UP";
            posYPhrase = useFrontCamera ? "angkat HP sedikit ke atas biar kepala gak kepotong" : "arahkan kamera agak ke atas";
        } else if (cy > 0.52f + (centerTol * 0.5f) || box.bottom > h * 0.88f) {
            posYKey = "POS_DN";
            posYPhrase = useFrontCamera ? "turunkan posisi HP sedikit ke bawah" : "arahkan kamera agak ke bawah";
        }

        if (posXKey != null) {
            if (posXKey.equals(lastTrackedPosKey) && lastTrackedCx >= 0f) {
                float prevDist = Math.abs(lastTrackedCx - 0.5f);
                float curDist = Math.abs(cx - 0.5f);
                if (curDist > prevDist + 0.06f) {
                    posXPhrase = "wajah malah makin ke pinggir nih, coba geser ke arah sebaliknya sedikit";
                }
            }
            lastTrackedPosKey = posXKey;
            lastTrackedCx = cx;
        } else {
            lastTrackedPosKey = "";
            lastTrackedCx = -1f;
        }

        // 1. Jika jarak DAN posisi horizontal/vertikal belum pas -> sebutkan sekalian
        if (distKey != null) {
            steadyStartMs = 0L;
            String combined;
            String combKey = distKey;
            if (posXPhrase != null) {
                combined = "Ups, " + distPhrase + ", sekalian " + posXPhrase;
                combKey = distKey + "_" + posXKey;
            } else if (posYPhrase != null) {
                combined = "Ups, " + distPhrase + ", lalu " + posYPhrase;
                combKey = distKey + "_" + posYKey;
            } else {
                combined = ("FAR".equals(distKey) ? "Masih agak jauh nih, " : "Ups, terlalu dekat! ") + distPhrase;
            }
            updateGuidance(combKey, combined, String.format(Locale.US, "Jarak wajah: %.0f%% layar", sizeRatio * 100f), false);
            return;
        }

        // 2. Posisi horizontal & vertikal frame ala orang awas
        if (posXKey != null || posYKey != null) {
            steadyStartMs = 0L;
            String key = posXKey != null ? posXKey : posYKey;
            String msg;
            if (posXPhrase != null && posYPhrase != null) {
                msg = "Wajahnya kurang pas nih, " + posXPhrase + " dan " + posYPhrase;
            } else if (posXPhrase != null) {
                msg = "Wajahnya agak ke pinggir nih, " + posXPhrase;
            } else {
                msg = "Posisi kurang pas nih, " + posYPhrase;
            }
            updateGuidance(key, msg, "Menyeimbangkan posisi bingkai", false);
            return;
        }

        // 3. Cek HP miring secara 3D
        if (Math.abs(phonePitchFlatness) < 65f && Math.abs(phoneTiltDeg) > maxPhoneTilt) {
            steadyStartMs = 0L;
            boolean fixRight = phoneTiltDeg > 0;
            String key = fixRight ? "TILT_R" : "TILT_L";
            String msg = fixRight
                    ? "HP kamu miring ke kiri nih, putar bagian atas HP ke kanan sedikit"
                    : "HP kamu miring ke kanan nih, putar bagian atas HP ke kiri sedikit";
            updateGuidance(key, msg, String.format(Locale.US, "Kemiringan HP: %.1f derajat", Math.abs(phoneTiltDeg)), false);
            return;
        }

        // 4. Cek kemiringan kepala
        if (Math.abs(headTiltSignedDeg) > maxRoll) {
            steadyStartMs = 0L;
            boolean fixLeft = headTiltSignedDeg > 0;
            String key = fixLeft ? "HEAD_L" : "HEAD_R";
            String msg = fixLeft
                    ? "Ups, kepala kamu miring ke kanan nih, tegakkan sedikit ke kiri"
                    : "Ups, kepala kamu miring ke kiri nih, tegakkan sedikit ke kanan";
            updateGuidance(key, msg, String.format(Locale.US, "Kemiringan kepala: %.1f derajat", Math.abs(headTiltSignedDeg)), false);
            return;
        }

        // 5. Cek hadap wajah & posisi dagu
        if (lEyeLm != null && rEyeLm != null && noseLm != null) {
            float dR = Math.abs(noseLm.getPosition().x - rEyeLm.getPosition().x);
            float dL = Math.abs(noseLm.getPosition().x - lEyeLm.getPosition().x);
            float asym = (dL - dR) / Math.max(1f, dR + dL);
            float maxAsym = Math.min(0.32f, 0.14f + (maxYaw / 65f));
            if (Math.abs(asym) > maxAsym || Math.abs(yaw) > maxYaw) {
                steadyStartMs = 0L;
                boolean turnLeft = asym > 0 || (Math.abs(asym) < 0.04f && yaw < 0);
                String key = turnLeft ? "YAW_L" : "YAW_R";
                String msg = turnLeft
                        ? "Wajahnya agak nengok ke kanan nih, putar wajah sedikit ke kiri ya"
                        : "Wajahnya agak nengok ke kiri nih, putar wajah sedikit ke kanan ya";
                updateGuidance(key, msg, "Wajah belum menghadap lurus", false);
                return;
            }
        } else if (Math.abs(yaw) > maxYaw) {
            steadyStartMs = 0L;
            updateGuidance("YAW_C", "Hadapkan wajah lurus ke lensa kamera ya", "Wajah belum menghadap lurus", false);
            return;
        }

        float pitch = best.getHeadEulerAngleX();
        if (Math.abs(pitch) > maxYaw + 5f) {
            steadyStartMs = 0L;
            boolean chinDown = pitch > 0;
            updateGuidance(chinDown ? "CHIN_DN" : "CHIN_UP",
                    chinDown ? "Dagu terlalu terangkat nih, tunduk sedikit ya" : "Dagu agak terlalu turun nih, angkat sedikit",
                    "Posisi dagu kurang lurus", false);
            return;
        }

        currentVisualScore = 1.0f;
        onAlignedReady();
    }

    private void handlePoseResult(Pose pose, int w, int h) {
        if (pose == null || pose.getAllPoseLandmarks().isEmpty()) {
            currentVisualScore = 0f;
            steadyStartMs = 0L;
            lastTrackedCx = -1f;
            lastTrackedPosKey = "";
            updateGuidance("NO_POSE", "Tubuh belum kelihatan nih, mundurkan atau arahkan kamera ke posisi badanmu", "Tubuh belum terdeteksi", false);
            return;
        }

        PoseLandmark nose = pose.getPoseLandmark(PoseLandmark.NOSE);
        PoseLandmark lSh = pose.getPoseLandmark(PoseLandmark.LEFT_SHOULDER);
        PoseLandmark rSh = pose.getPoseLandmark(PoseLandmark.RIGHT_SHOULDER);
        PoseLandmark lHip = pose.getPoseLandmark(PoseLandmark.LEFT_HIP);
        PoseLandmark rHip = pose.getPoseLandmark(PoseLandmark.RIGHT_HIP);
        PoseLandmark lKnee = pose.getPoseLandmark(PoseLandmark.LEFT_KNEE);
        PoseLandmark rKnee = pose.getPoseLandmark(PoseLandmark.RIGHT_KNEE);
        PoseLandmark lAnkle = pose.getPoseLandmark(PoseLandmark.LEFT_ANKLE);
        PoseLandmark rAnkle = pose.getPoseLandmark(PoseLandmark.RIGHT_ANKLE);

        if (!isReliable(nose) || !isReliable(lSh) || !isReliable(rSh)) {
            currentVisualScore = isReliable(nose) || isReliable(lSh) || isReliable(rSh) ? 0.22f : 0.08f;
            steadyStartMs = 0L;
            updateGuidance("NO_HEAD_SH", "Kepala sama bahu belum masuk penuh nih, angkat kamera sedikit atau mundur lagi", "Kepala dan bahu belum tampak", false);
            return;
        }

        PointF np = nose.getPosition();
        if (np.y < h * 0.06f || np.x < w * 0.06f || np.x > w * 0.94f) {
            currentVisualScore = 0.38f;
            steadyStartMs = 0L;
            if (np.y < h * 0.06f) {
                updateGuidance("HEAD_UP", "Ups, bagian atas kepala hampir kepotong, angkat arah kamera ke atas sedikit ya", "Kepala hampir terpotong di atas", false);
            } else {
                String sideMsg = (np.x < w * 0.06f)
                        ? (useFrontCamera ? "Kepala terlalu ke pinggir, geser HP sedikit ke kanan atau mundur" : "Kepala terlalu ke pinggir kiri, arahkan kamera ke kiri atau mundur")
                        : (useFrontCamera ? "Kepala terlalu ke pinggir, geser HP sedikit ke kiri atau mundur" : "Kepala terlalu ke pinggir kanan, arahkan kamera ke kanan atau mundur");
                updateGuidance("HEAD_EDGE", sideMsg, "Kepala hampir terpotong", false);
            }
            return;
        }

        if (framingMode == MODE_HALF_BODY) {
            boolean hasHip = isReliable(lHip) || isReliable(rHip);
            if (!hasHip) {
                currentVisualScore = 0.40f;
                steadyStartMs = 0L;
                String hint = np.y > h * 0.25f
                        ? "Badan bagian bawah belum masuk, turunkan arah kamera sedikit ke bawah atau mundur ya"
                        : "Masih terlalu dekat nih, mundurkan kamera sedikit biar setengah badan masuk lengkap";
                updateGuidance("NO_HIP", hint, "Setengah badan belum lengkap", false);
                return;
            }
            float midX = (lSh.getPosition().x + rSh.getPosition().x) / (2f * w);
            float midY = (lSh.getPosition().y + rSh.getPosition().y) / (2f * h);
            float tol = getCenterTol() + 0.04f;
            float shSignedDeg = computeSignedShoulderTiltDeg(lSh.getPosition(), rSh.getPosition());

            float posScore = Math.max(0f, 1f - Math.abs(midX - 0.5f) / 0.35f);
            float vertScore = (midY < 0.20f || midY > 0.55f) ? 0.55f : 1.0f;
            float shScore = Math.max(0f, 1f - Math.abs(shSignedDeg) / 18f);
            currentVisualScore = Math.max(0.35f, Math.min(0.96f, 0.25f + posScore * 0.35f + vertScore * 0.20f + shScore * 0.20f));

            if (midY > 0.55f) {
                steadyStartMs = 0L;
                updateGuidance("POSE_DN", "Posisi badan terlalu turun ke bawah nih, turunkan arah kamera sedikit ke bawah ya", "Subjek terlalu rendah di bingkai", false);
                return;
            }
            if (midX < 0.5f - tol) {
                steadyStartMs = 0L;
                updateGuidance(useFrontCamera ? "POS_R" : "POS_L",
                        useFrontCamera ? "Badannya agak ke pinggir nih, geser HP sedikit ke kanan" : "Subjek kurang tengah nih, arahkan kamera ke kiri sedikit",
                        "Posisi tubuh kurang tengah", false);
                return;
            }
            if (midX > 0.5f + tol) {
                steadyStartMs = 0L;
                updateGuidance(useFrontCamera ? "POS_L" : "POS_R",
                        useFrontCamera ? "Badannya agak ke pinggir nih, geser HP sedikit ke kiri" : "Subjek kurang tengah nih, arahkan kamera ke kanan sedikit",
                        "Posisi tubuh kurang tengah", false);
                return;
            }
            if (Math.abs(phonePitchFlatness) < 65f && Math.abs(phoneTiltDeg) > getMaxPhoneTiltDeg()) {
                steadyStartMs = 0L;
                boolean fixRight = phoneTiltDeg > 0;
                updateGuidance(fixRight ? "TILT_R" : "TILT_L",
                        fixRight ? "HP miring ke kiri nih, putar atas HP ke kanan sedikit" : "HP miring ke kanan nih, putar atas HP ke kiri sedikit",
                        String.format(Locale.US, "Kemiringan HP: %.1f derajat", Math.abs(phoneTiltDeg)), false);
                return;
            }
            if (Math.abs(shSignedDeg) > getMaxFaceRollDeg() + 2.5f) {
                steadyStartMs = 0L;
                boolean fixLeft = shSignedDeg > 0;
                updateGuidance(fixLeft ? "SH_L" : "SH_R",
                        fixLeft ? "Ups, bahunya miring ke kanan, tegakkan sedikit ke kiri" : "Ups, bahunya miring ke kiri, tegakkan sedikit ke kanan",
                        String.format(Locale.US, "Kemiringan bahu: %.1f derajat", Math.abs(shSignedDeg)), false);
                return;
            }
            currentVisualScore = 1.0f;
            onAlignedReady();
            return;
        }

        // MODE_FULL_BODY: mendukung berdiri, duduk, maupun tidur/baring asal seluruh badan masuk rapi
        boolean hasHips = isReliable(lHip) || isReliable(rHip);
        boolean hasLower = isReliable(lAnkle) || isReliable(rAnkle) || isReliable(lKnee) || isReliable(rKnee);
        if (!hasHips || !hasLower) {
            currentVisualScore = hasHips ? 0.36f : 0.22f;
            steadyStartMs = 0L;
            if (np.y > h * 0.24f) {
                updateGuidance("NO_LEGS_DOWN", "Kaki belum kelihatan nih, turunkan arah kamera ke bawah sedikit atau mundur lagi", "Arahkan lebih ke bawah atau mundur", false);
            } else {
                updateGuidance("NO_LEGS", "Kaki belum masuk kamera nih, mundurkan kamera satu langkah lagi", "Seluruh badan belum tampak", false);
            }
            return;
        }

        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (PoseLandmark lm : pose.getAllPoseLandmarks()) {
            if (!isReliable(lm)) continue;
            PointF pt = lm.getPosition();
            if (pt.x < minX) minX = pt.x;
            if (pt.x > maxX) maxX = pt.x;
            if (pt.y < minY) minY = pt.y;
            if (pt.y > maxY) maxY = pt.y;
        }
        float normMinX = minX / w, normMaxX = maxX / w;
        float normMinY = minY / h, normMaxY = maxY / h;
        float spanX = maxX - minX;
        float spanY = maxY - minY;
        float bodyCenterX = (normMinX + normMaxX) / 2f;
        float bodyCenterY = (normMinY + normMaxY) / 2f;

        float centerXScore = Math.max(0f, 1f - Math.abs(bodyCenterX - 0.5f) / 0.35f);
        float centerYScore = Math.max(0f, 1f - Math.abs(bodyCenterY - 0.5f) / 0.32f);
        float sizeOkScore = ((spanY / h) < 0.42f && (spanX / w) < 0.44f) ? 0.55f : 1.0f;
        float shSignedDeg = computeSignedShoulderTiltDeg(lSh.getPosition(), rSh.getPosition());
        float shOkScore = (spanY > spanX * 1.15f) ? Math.max(0f, 1f - Math.abs(shSignedDeg) / 20f) : 1.0f;
        currentVisualScore = Math.max(0.45f, Math.min(0.96f,
                0.35f + centerXScore * 0.25f + centerYScore * 0.15f + sizeOkScore * 0.15f + shOkScore * 0.10f));

        // 1. Cek ujung atas/bawah/kiri/kanan kepotong
        if (normMinY < 0.04f && normMaxY < 0.88f) {
            steadyStartMs = 0L;
            updateGuidance("POSE_UP", "Bagian atas hampir kepotong nih, angkat arah kamera ke atas sedikit ya", "Tepi atas mepet pinggir", false);
            return;
        }
        if (normMaxY > 0.96f && normMinY > 0.14f) {
            steadyStartMs = 0L;
            updateGuidance("POSE_DOWN", "Kaki hampir kepotong di bawah nih, turunkan arah kamera ke bawah sedikit ya", "Tepi bawah mepet pinggir", false);
            return;
        }
        if (normMinX < 0.03f || normMaxX > 0.97f || normMinY < 0.03f || normMaxY > 0.97f) {
            steadyStartMs = 0L;
            updateGuidance("EDGE_BODY", "Pinggir tubuh hampir kepotong nih, mundurkan kamera sedikit lagi", "Tepi tubuh mepet pinggir", false);
            return;
        }

        // 2. Cek jarak terlalu jauh
        if ((spanY / h) < 0.42f && (spanX / w) < 0.44f) {
            steadyStartMs = 0L;
            updateGuidance("BODY_FAR", "Masih kejauhan nih, majukan kamera sedikit lagi biar badan tampak lebih jelas", "Tubuh terlalu kecil di layar", false);
            return;
        }

        // 3. Cek pusat horizontal & vertikal
        float tol = getCenterTol() + 0.06f;
        if (bodyCenterX < 0.5f - tol) {
            steadyStartMs = 0L;
            updateGuidance(useFrontCamera ? "POS_R" : "POS_L",
                    useFrontCamera ? "Posisi agak ke pinggir nih, geser HP ke kanan sedikit" : "Subjek kurang tengah, arahkan kamera sedikit ke kiri",
                    "Posisi badan kurang tengah", false);
            return;
        }
        if (bodyCenterX > 0.5f + tol) {
            steadyStartMs = 0L;
            updateGuidance(useFrontCamera ? "POS_L" : "POS_R",
                    useFrontCamera ? "Posisi agak ke pinggir nih, geser HP ke kiri sedikit" : "Subjek kurang tengah, arahkan kamera sedikit ke kanan",
                    "Posisi badan kurang tengah", false);
            return;
        }
        if (bodyCenterY < 0.36f) {
            steadyStartMs = 0L;
            updateGuidance("POSE_UP", "Posisi badan terlalu di atas nih, angkat arah kamera sedikit ke atas ya", "Badan terlalu ke atas", false);
            return;
        }
        if (bodyCenterY > 0.65f) {
            steadyStartMs = 0L;
            updateGuidance("POSE_DOWN", "Posisi badan terlalu di bawah nih, turunkan arah kamera sedikit ke bawah ya", "Badan terlalu ke bawah", false);
            return;
        }

        // 4. Cek HP miring
        if (Math.abs(phonePitchFlatness) < 65f && Math.abs(phoneTiltDeg) > getMaxPhoneTiltDeg()) {
            steadyStartMs = 0L;
            boolean fixRight = phoneTiltDeg > 0;
            updateGuidance(fixRight ? "TILT_R" : "TILT_L",
                    fixRight ? "HP masih miring ke kiri, putar bagian atas HP ke kanan sedikit" : "HP masih miring ke kanan, putar bagian atas HP ke kiri sedikit",
                    String.format(Locale.US, "Kemiringan HP: %.1f derajat", Math.abs(phoneTiltDeg)), false);
            return;
        }

        // 5. Jika berdiri/duduk vertikal, cek bahu lurus & menghadap depan
        if (spanY > spanX * 1.15f) {
            if (Math.abs(shSignedDeg) > getMaxFaceRollDeg() + 3.5f) {
                steadyStartMs = 0L;
                boolean fixLeft = shSignedDeg > 0;
                updateGuidance(fixLeft ? "SH_L" : "SH_R",
                        fixLeft ? "Ups, bahunya miring ke kanan, tegakkan posisi berdiri ke kiri" : "Ups, bahunya miring ke kiri, tegakkan posisi berdiri ke kanan",
                        String.format(Locale.US, "Kemiringan bahu: %.1f derajat", Math.abs(shSignedDeg)), false);
                return;
            }
            float shoulderSpan = Math.abs(lSh.getPosition().x - rSh.getPosition().x);
            float midShX = (lSh.getPosition().x + rSh.getPosition().x) / 2f;
            if (shoulderSpan > 15f && Math.abs(np.x - midShX) / shoulderSpan > 0.34f) {
                steadyStartMs = 0L;
                updateGuidance("BODY_TURN", "Badannya agak menghadap samping nih, hadap lurus ke kamera ya", "Posisi badan agak menyamping", false);
                return;
            }
        }

        currentVisualScore = 1.0f;
        onAlignedReady();
    }

    private static final class PaperBounds {
        boolean found;
        float left = 0f, top = 0f, right = 1f, bottom = 1f;
        boolean cutLeft, cutTop, cutRight, cutBottom;
    }

    private void handleTextScanResult(Text visionText, int w, int h, double[] sharpGrid, int[] lumaGrid) {
        final boolean isFlatMode = (framingMode == MODE_DOC_FLAT);
        List<Text.TextBlock> blocks = visionText != null ? visionText.getTextBlocks() : null;
        if (blocks == null || blocks.isEmpty()) {
            lastDocStableAlnum = 0;
            lastDocStableLines = 0;
            docConsistentFrames = 0;
            currentVisualScore = isFlatMode ? (smoothAz > 0f && phonePitchFlatness >= 58f ? 0.14f : 0.04f) : 0.05f;
            steadyStartMs = 0L;
            String hint = isFlatMode
                    ? "Belum ada tulisan terbaca nih, arahkan kamera datar di atas kertas, buku, atau KTP"
                    : "Belum ada tulisan terbaca, arahkan kamera tegak menghadap layar laptop";
            updateGuidance("NO_TEXT", hint, "Menunggu tulisan terlihat di bingkai", false);
            triggerCenterAutoFocus(false);
            return;
        }

        float minX = 1f, minY = 1f, maxX = 0f, maxY = 0f;
        int lineCount = 0;
        int alnumChars = 0;
        int wordCount = 0;
        int leftPageLines = 0;
        int rightPageLines = 0;
        double sumLineH = 0.0;
        double sumSin = 0.0;
        double sumCos = 0.0;
        int angleCount = 0;

        for (Text.TextBlock blk : blocks) {
            for (Text.Line line : blk.getLines()) {
                Rect r = line.getBoundingBox();
                String txt = line.getText();
                if (r == null || txt == null) continue;
                String clean = txt.trim();
                if (clean.isEmpty()) continue;

                int lineAlnum = 0;
                for (int i = 0; i < clean.length(); i++) {
                    if (Character.isLetterOrDigit(clean.charAt(i))) lineAlnum++;
                }
                if (lineAlnum == 0) continue;

                alnumChars += lineAlnum;
                for (String tok : clean.split("\\s+")) {
                    int tokAlnum = 0;
                    for (int i = 0; i < tok.length(); i++) {
                        if (Character.isLetterOrDigit(tok.charAt(i))) tokAlnum++;
                    }
                    if (tokAlnum >= 2 || (tokAlnum == 1 && Character.isDigit(tok.charAt(0)))) {
                        wordCount++;
                    }
                }

                lineCount++;
                float nx1 = Math.max(0f, r.left / (float) Math.max(1, w));
                float ny1 = Math.max(0f, r.top / (float) Math.max(1, h));
                float nx2 = Math.min(1f, r.right / (float) Math.max(1, w));
                float ny2 = Math.min(1f, r.bottom / (float) Math.max(1, h));
                float ncx = (nx1 + nx2) * 0.5f;
                if (ncx < 0.45f) leftPageLines++;
                else if (ncx > 0.55f) rightPageLines++;
                if (nx1 < minX) minX = nx1;
                if (ny1 < minY) minY = ny1;
                if (nx2 > maxX) maxX = nx2;
                if (ny2 > maxY) maxY = ny2;
                sumLineH += (r.height() / (double) Math.max(1, h));

                // Hitung sudut arah penuh [-180 .. +180] memakai mean sirkular agar buku terbalik 180 derajat langsung ketahuan
                Point[] pts = line.getCornerPoints();
                if (pts != null && pts.length >= 2) {
                    double dx = pts[1].x - pts[0].x;
                    double dy = pts[1].y - pts[0].y;
                    if (Math.hypot(dx, dy) >= 20.0) {
                        double rad = Math.atan2(dy, dx);
                        sumSin += Math.sin(rad);
                        sumCos += Math.cos(rad);
                        angleCount++;
                    }
                }
            }
        }

        // Anti-halusinasi: tolak tekstur meja/kain yang kebaca 1-3 karakter acak
        if (lineCount == 0 || alnumChars < 6 || (wordCount < 2 && alnumChars < 8)) {
            lastDocStableAlnum = 0;
            lastDocStableLines = 0;
            docConsistentFrames = 0;
            currentVisualScore = 0.08f;
            steadyStartMs = 0L;
            updateGuidance("NO_TEXT",
                    isFlatMode ? "Belum terbaca tulisan jelas nih, arahkan kamera ke atas kertas, buku, atau KTP"
                            : "Belum terbaca tulisan jelas, arahkan kamera lurus ke layar laptop",
                    "Menunggu kata terbaca jelas", false);
            return;
        }

        float margin = getDocMargin();
        float maxAngle = getMaxDocAngleDeg();
        float avgLineH = (float) (sumLineH / lineCount);
        float fullAngleDeg = angleCount > 0 ? (float) Math.toDegrees(Math.atan2(sumSin, sumCos)) : 0f;
        float spanW = Math.max(0f, maxX - minX);
        float spanH = Math.max(0f, maxY - minY);
        boolean twoPageSpread = isFlatMode && leftPageLines >= 2 && rightPageLines >= 2 && spanW > 0.56f;

        // Gabungkan kotak teks OCR dengan deteksi batas fisik kertas/kartu di frame 64x48
        PaperBounds pb = detectPaperBoundsFromGrid(lumaGrid, 64, 48, minX, minY, maxX, maxY);
        boolean cutL = (minX < margin) || (pb.found && pb.cutLeft);
        boolean cutR = (maxX > (1f - margin)) || (pb.found && pb.cutRight);
        boolean cutT = (minY < margin) || (pb.found && pb.cutTop);
        boolean cutB = (maxY > (1f - margin)) || (pb.found && pb.cutBottom);

        float marginPen = 0f;
        if (cutL) marginPen += Math.max(0.35f, (margin - Math.min(minX, pb.left)) / Math.max(0.01f, margin));
        if (cutR) marginPen += Math.max(0.35f, (Math.max(maxX, pb.right) - (1f - margin)) / Math.max(0.01f, margin));
        if (cutT) marginPen += Math.max(0.35f, (margin - Math.min(minY, pb.top)) / Math.max(0.01f, margin));
        if (cutB) marginPen += Math.max(0.35f, (Math.max(maxY, pb.bottom) - (1f - margin)) / Math.max(0.01f, margin));
        float marginScore = Math.max(0f, 1f - Math.min(1f, marginPen * 0.45f));

        boolean textTooSmall = (avgLineH < 0.0115f && spanW < 0.65f && spanH < 0.65f);
        boolean ultraTinyFullPage = (avgLineH < 0.0092f && (spanW >= 0.65f || spanH >= 0.65f));
        float sizeScore = (textTooSmall || ultraTinyFullPage) ? Math.max(0.2f, avgLineH / 0.0115f) : 1.0f;
        float orientScore = Math.max(0f, 1f - Math.abs(fullAngleDeg) / 90f);
        currentVisualScore = Math.max(0.14f, Math.min(0.96f,
                marginScore * 0.44f + sizeScore * 0.22f + orientScore * 0.34f));

        String spreadNote = twoPageSpread
                ? ("2 halaman buku (" + leftPageLines + " kiri, " + rightPageLines + " kanan, " + lineCount + " baris)")
                : (lineCount + " baris, " + wordCount + " kata terbaca");

        // 0. Cek orientasi terbalik 180 derajat atau melintang 90 derajat
        if (angleCount >= 1 && Math.abs(fullAngleDeg) > 135f) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_UPSIDE_DOWN",
                    "Ups, buku atau kartu ini terbalik nih! Putar balik posisi atas ke bawah 180 derajat ya",
                    "Terbalik 180 derajat - " + spreadNote, false);
            return;
        }
        if (angleCount >= 1 && fullAngleDeg > 45f) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_SIDE_R",
                    "Tulisan posisinya melintang ke bawah nih, putar buku atau HP seperempat putaran ke kanan",
                    "Melintang 90 derajat - " + spreadNote, false);
            return;
        }
        if (angleCount >= 1 && fullAngleDeg < -45f) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_SIDE_L",
                    "Tulisan posisinya melintang ke atas nih, putar buku atau HP seperempat putaran ke kiri",
                    "Melintang 90 derajat - " + spreadNote, false);
            return;
        }

        // 1. Cek jika teks atau tepi fisik kertas mepet kedua sisi berlawanan -> terlalu dekat!
        if ((cutL && cutR) || (cutT && cutB)) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_NEAR",
                    isFlatMode ? "Ups, tepi kertas penuh sampai pinggir layar! Angkat HP lebih tinggi sedikit biar semua huruf dan bingkai masuk utuh"
                            : "Ups, layar laptop terlalu dekat nih! Mundurkan HP sedikit biar semua teks masuk bingkai",
                    "Tepi mepet kedua sisi - " + spreadNote, false);
            return;
        }

        // 2. Cek setiap tepi fisik & tepi huruf (kiri, kanan, atas/depan, bawah/belakang)
        if (cutL || cutR || cutT || cutB) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            String key;
            String msg;
            if (cutL) {
                key = "DOC_L";
                msg = twoPageSpread
                        ? "Halaman buku sebelah kiri hampir keluar bingkai, geser HP ke kiri atau angkat lebih tinggi"
                        : "Sisi kiri kertas atau tulisan hampir kepotong nih, geser HP sedikit ke kiri";
            } else if (cutR) {
                key = "DOC_R";
                msg = twoPageSpread
                        ? "Halaman buku sebelah kanan hampir keluar bingkai, geser HP ke kanan atau angkat lebih tinggi"
                        : "Sisi kanan kertas atau tulisan hampir kepotong nih, geser HP sedikit ke kanan";
            } else if (cutT) {
                key = "DOC_T";
                msg = isFlatMode ? "Bagian depan atau atas kertas hampir kepotong, geser HP agak ke depan sedikit"
                        : "Tulisan layar bagian atas hampir kepotong, angkat arah kamera ke atas sedikit";
            } else {
                key = "DOC_B";
                msg = isFlatMode ? "Bagian belakang atau bawah kertas hampir kepotong, geser HP agak ke belakang sedikit"
                        : "Tulisan layar bagian bawah hampir kepotong, turunkan arah kamera ke bawah sedikit";
            }
            updateGuidance(key, msg, spreadNote, false);
            return;
        }

        // 3. Cek jarak terlalu jauh atau kertas panjang banget yang hurufnya kekecilan untuk 1 frame
        if (ultraTinyFullPage && precisionMode != PREC_RELAXED) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_SPLIT_PAGE",
                    "Kertas ini panjang dan hurufnya sangat kecil untuk sekali foto. Dekatkan HP ke bagian atas dulu, lalu pakai tombol Halaman Berikutnya untuk bagian bawah",
                    "Huruf terlalu kecil untuk 1 foto penuh", false);
            return;
        }
        if (textTooSmall) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            updateGuidance("DOC_FAR",
                    isFlatMode ? "Kartu atau tulisannya masih kejauhan nih, turunkan HP lebih dekat sedikit biar semua huruf tajam"
                            : "Tulisan di layar masih kejauhan nih, majukan atau dekatkan HP ke layar laptop",
                    "Huruf terlalu kecil - " + spreadNote, false);
            return;
        }

        // 4. Cek sensor HP datar (Dokumen/KTP/Buku) atau tegak (Layar Laptop)
        if (isFlatMode) {
            if (smoothAz <= 0f || phonePitchFlatness < 58f) {
                steadyStartMs = 0L;
                docConsistentFrames = 0;
                updateGuidance("DOC_PITCH_FLAT", "HP belum datar menghadap ke bawah nih, ratakan posisi HP sejajar meja ya", "Posisi belum datar menghadap kertas", false);
                return;
            }
            double flatAxDeg = Math.toDegrees(Math.atan2(smoothAx, Math.max(0.1f, smoothAz)));
            double flatAyDeg = Math.toDegrees(Math.atan2(smoothAy, Math.max(0.1f, smoothAz)));
            float maxFlat = getMaxPhoneTiltDeg() + 0.6f;
            if (Math.abs(flatAxDeg) > maxFlat) {
                steadyStartMs = 0L;
                docConsistentFrames = 0;
                boolean leftLow = flatAxDeg > 0;
                updateGuidance(leftLow ? "FLAT_L" : "FLAT_R",
                        leftLow ? "Sisi kiri HP masih miring turun nih, angkat sisi kiri sedikit biar datar sejajar"
                                : "Sisi kanan HP masih miring turun nih, angkat sisi kanan sedikit biar datar sejajar",
                        String.format(Locale.US, "Miring samping: %.1f derajat - %s", Math.abs(flatAxDeg), spreadNote), false);
                return;
            }
            if (Math.abs(flatAyDeg) > maxFlat) {
                steadyStartMs = 0L;
                docConsistentFrames = 0;
                boolean topHigh = flatAyDeg > 0;
                updateGuidance(topHigh ? "FLAT_UP" : "FLAT_DN",
                        topHigh ? "Bagian depan atas HP terlalu terangkat nih, turunkan ujung depan sedikit biar datar"
                                : "Bagian depan atas HP terlalu menunduk nih, angkat ujung depan sedikit biar datar",
                        String.format(Locale.US, "Miring depan-belakang: %.1f derajat - %s", Math.abs(flatAyDeg), spreadNote), false);
                return;
            }
        } else {
            if (Math.abs(phonePitchFlatness) > 45f) {
                steadyStartMs = 0L;
                docConsistentFrames = 0;
                updateGuidance("SCR_UPRIGHT", "Tegakkan posisi HP menghadap lurus ke layar laptop ya", "Sudut HP belum tegak", false);
                return;
            }
            if (Math.abs(phoneTiltDeg) > getMaxPhoneTiltDeg()) {
                steadyStartMs = 0L;
                docConsistentFrames = 0;
                boolean fixRight = phoneTiltDeg > 0;
                updateGuidance(fixRight ? "TILT_R" : "TILT_L",
                        fixRight ? "HP miring ke kiri nih, putar bagian atas HP ke kanan sedikit" : "HP miring ke kanan nih, putar bagian atas HP ke kiri sedikit",
                        String.format(Locale.US, "Kemiringan HP: %.1f derajat - %s", Math.abs(phoneTiltDeg), spreadNote), false);
                return;
            }
        }

        // 5. Cek baris tulisan nyerong sedikit
        if (angleCount >= 1 && Math.abs(fullAngleDeg) > maxAngle) {
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            boolean rotateRight = fullAngleDeg > 0;
            updateGuidance(rotateRight ? "DOC_ROT_R" : "DOC_ROT_L",
                    rotateRight ? "Baris tulisan agak miring nih, putar HP sedikit ke kanan searah kertas"
                            : "Baris tulisan agak miring nih, putar HP sedikit ke kiri searah kertas",
                    String.format(Locale.US, "Kemiringan baris: %.1f derajat - %s", Math.abs(fullAngleDeg), spreadNote), false);
            return;
        }

        // 6. Cek ketajaman di SEMUA zona area teks (bukan tengah saja!) + kunci AF makro
        double[] sharpSummary = evaluateSharpnessInBox(sharpGrid, minX, minY, maxX, maxY);
        double avgBoxSharp = sharpSummary[0];
        double minBoxSharp = sharpSummary[1];
        double minAvgReq = (precisionMode == PREC_RELAXED) ? 6.8 : 8.2;
        double minCornerReq = (precisionMode == PREC_RELAXED) ? 4.2 : 5.2;
        if (focusInFlight || avgBoxSharp < minAvgReq || minBoxSharp < minCornerReq || (!focusLockedOk && focusWaitAttempts < 3)) {
            currentVisualScore = 0.86f;
            steadyStartMs = 0L;
            docConsistentFrames = 0;
            focusWaitAttempts++;
            triggerCenterAutoFocus(true);
            String blurMsg = (focusWaitAttempts >= 5 && !torchOn && !useFrontCamera)
                    ? "Tulisan masih agak buram nih, tahan tenang atau nyalakan tombol Lampu biar lebih jelas"
                    : "Tahan tenang sebentar, kamera mengunci fokus tajam di seluruh halaman";
            updateGuidance("DOC_BLUR", blurMsg,
                    String.format(Locale.US, "Fokus tajam %.1f/%.1f - %s", avgBoxSharp, minBoxSharp, spreadNote), false);
            return;
        }
        focusWaitAttempts = 0;

        // 7. Pastikan teks konsisten stabil minimal 2 frame beruntun (anti-kedip / anti-baris hilang)
        boolean consistent = lastDocStableAlnum > 0
                && Math.abs(alnumChars - lastDocStableAlnum) <= Math.max(8, lastDocStableAlnum * 0.25)
                && Math.abs(lineCount - lastDocStableLines) <= Math.max(2, (int) Math.ceil(lastDocStableLines * 0.28));
        if (!consistent) {
            lastDocStableAlnum = alnumChars;
            lastDocStableLines = lineCount;
            docConsistentFrames = 1;
            steadyStartMs = 0L;
            currentVisualScore = 0.92f;
            updateGuidance("DOC_STABILIZE", "Tulisan sudah masuk utuh, tahan diam sebentar", spreadNote, false);
            return;
        }
        docConsistentFrames++;
        lastDocStableAlnum = Math.max(lastDocStableAlnum, alnumChars);
        lastDocStableLines = Math.max(lastDocStableLines, lineCount);
        if (docConsistentFrames < 2) {
            currentVisualScore = 0.94f;
            updateGuidance("DOC_STABILIZE", "Tahan diam sebentar ya...", spreadNote, false);
            return;
        }

        lastAlignedLinesForVerify = lineCount;
        lastAlignedAlnumForVerify = alnumChars;
        currentVisualScore = 1.0f;
        onAlignedReady(twoPageSpread ? "2 halaman buku utuh dan tajam" : spreadNote);
    }

    private void onAlignedReady() {
        onAlignedReady("Posisi stabil, siap memotret");
    }

    private void onAlignedReady(String readySubInfo) {
        long now = System.currentTimeMillis();
        if (steadyStartMs == 0L) {
            steadyStartMs = now;
            steadyTonePlayed = true;
            updateGuidance("GOOD", "Cakep! Posisi sudah lurus sempurna, tahan sebentar", readySubInfo, true);
            return;
        }
        long elapsed = now - steadyStartMs;
        if (elapsed >= getHoldDurationMs()) {
            steadyStartMs = 0L;
            capturePhotoNow(true);
        } else {
            if (tvGuidance != null) {
                tvGuidance.setText("Cakep! Lurus sempurna, tahan...");
                tvGuidance.setTextColor(Color.parseColor("#4ADE80"));
            }
            if (tvSubInfo != null) tvSubInfo.setText(readySubInfo);
        }
    }

    private void updateGuidance(String key, String spokenMsg, String subMsg, boolean isGood) {
        if (!isGood) {
            steadyTonePlayed = false;
            if (key.equals(pendingKey)) {
                pendingKeyCount++;
            } else {
                pendingKey = key;
                pendingKeyCount = 1;
            }
            if (!key.equals(lastSpokenKey) && pendingKeyCount < 2 && !"DARK".equals(key) && !"GLARE".equals(key)) {
                return;
            }
        } else {
            pendingKey = key;
            pendingKeyCount = 2;
        }

        if (tvGuidance != null) {
            tvGuidance.setText(spokenMsg);
            tvGuidance.setTextColor(isGood ? Color.parseColor("#4ADE80") : Color.WHITE);
        }
        if (tvSubInfo != null) {
            tvSubInfo.setText(subMsg);
        }

        if (ttsManager == null || guideModalOpen) return;
        // Hormati kalimat yang masih dibacakan (aman untuk 15% maupun kecepatan tinggi)
        if (ttsManager.isSpeaking()) return;

        long now = System.currentTimeMillis();
        long quietMs = now - Math.max(ttsManager.getLastDoneMs(), lastSpokenMs);
        if (isGood) {
            if (!"GOOD".equals(lastSpokenKey) && quietMs >= 70L) {
                lastSpokenKey = "GOOD";
                hintRepeatCount = 0;
                speakGuide("Posisi lurus, tahan", false);
            }
        } else {
            boolean changed = !key.equals(lastSpokenKey);
            if (changed && quietMs >= 160L) {
                lastSpokenKey = key;
                hintRepeatCount = 0;
                speakGuide(spokenMsg, false);
            } else if (!changed && quietMs >= 1600L) {
                hintRepeatCount++;
                speakGuide(varyRepeatHint(spokenMsg, hintRepeatCount), false);
            }
        }
    }

    private static String varyRepeatHint(String msg, int count) {
        if (msg == null) return "";
        if (count % 3 == 1) {
            String clean = msg.replaceFirst("(?i)^(?:Ups|Masih|Wajahnya|HP kamu|Posisi kurang pas nih)[,!\\s]+", "");
            if (!clean.isEmpty()) return "Masih belum pas, " + Character.toLowerCase(clean.charAt(0)) + clean.substring(1);
        } else if (count % 3 == 2) {
            String clean = msg.replaceFirst("(?i)^(?:Ups|Masih|Wajahnya|HP kamu|Posisi kurang pas nih)[,!\\s]+", "");
            if (!clean.isEmpty()) return "Sedikit lagi, " + Character.toLowerCase(clean.charAt(0)) + clean.substring(1);
        }
        return msg;
    }

    private void speakGuide(String text, boolean flush) {
        if (text == null || text.isEmpty() || ttsManager == null) return;
        lastSpokenMs = System.currentTimeMillis();
        ttsManager.speak(text, flush);
    }

    private void capturePhotoNow(final boolean isAutoCapture) {
        if (imageCapture == null || capturingNow) return;
        capturingNow = true;
        playShutterClickSound();

        // Simpan ke cache sementara dulu — pengguna bebas Simpan (beri nama/PDF/TXT), Bagikan, Tanya AI, Baca Teks, atau Buang
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        final File tmpFile = new File(getCacheDir(), "cam_preview_" + ts + ".jpg");
        final boolean isDocMode = isTextScanMode();
        final int expectedLines = lastAlignedLinesForVerify;
        final int expectedAlnum = lastAlignedAlnumForVerify;
        final String suggestedTitle = getSuggestedCaptureTitle();
        final String suggestedName = getSuggestedSaveName(ts);

        ImageCapture.OutputFileOptions opts = new ImageCapture.OutputFileOptions.Builder(tmpFile).build();
        imageCapture.takePicture(opts, analysisExec, new ImageCapture.OnImageSavedCallback() {
            @Override
            public void onImageSaved(@NonNull ImageCapture.OutputFileResults outputFileResults) {
                if (isDocMode) {
                    boolean ok = verifyAndEnhanceCapturedDocument(tmpFile, isAutoCapture, expectedLines, expectedAlnum);
                    if (!ok) {
                        try { tmpFile.delete(); } catch (Throwable ignored) {}
                        mainHandler.post(() -> {
                            if (isFinishing()) return;
                            capturingNow = false;
                            resetGuidanceState();
                            if (tvGuidance != null) {
                                tvGuidance.setText("Foto barusan kosong atau buram, membidik ulang...");
                                tvGuidance.setTextColor(Color.parseColor("#FBBF24"));
                            }
                            speakGuide("Foto barusan kosong atau kurang jelas karena agak bergerak, tahan sebentar ya, kamera bidik ulang.", true);
                        });
                        return;
                    }
                }
                mainHandler.post(() -> {
                    if (isFinishing()) return;
                    speakGuide("Foto berhasil diambil, membuka pratinjau gambar.", true);
                    Intent viewer = new Intent(GuidedCameraActivity.this, ImageViewerActivity.class);
                    viewer.putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, tmpFile.getAbsolutePath());
                    viewer.putExtra(ImageViewerActivity.EXTRA_IMAGE_TITLE, suggestedTitle);
                    viewer.putExtra(ImageViewerActivity.EXTRA_TEMP_CAPTURE, true);
                    viewer.putExtra(ImageViewerActivity.EXTRA_TEMP_SUGGESTED_NAME, suggestedName);
                    viewer.putExtra(ImageViewerActivity.EXTRA_ALLOW_MULTI_PAGE, true);
                    startActivityForResult(viewer, REQ_VIEWER_RESULT);
                });
            }

            @Override
            public void onError(@NonNull ImageCaptureException exception) {
                mainHandler.post(() -> {
                    capturingNow = false;
                    Toast.makeText(GuidedCameraActivity.this, "Gagal memotret: " + exception.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    /**
     * Post-Capture Gate + Safe Full-Frame / Paper-Boundary Crop + Peningkatan Ketajaman Teks:
     * 1. Menolak hasil auto-capture bila ternyata JPEG finalnya kosong/blur akibat gerak tangan.
     * 2. Tidak pernah memotong teks di pinggir yang luput terbaca; hanya memangkas meja di luar batas fisik + padding >= 9%.
     * 3. Memberi sedikit boost kontras dokumen agar hasil scan terlihat super tajam & jernih.
     */
    private boolean verifyAndEnhanceCapturedDocument(File jpgFile, boolean isAutoCapture, int expectedLines, int expectedAlnum) {
        Bitmap upright = null;
        Bitmap enhanced = null;
        Bitmap cropped = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(jpgFile.getAbsolutePath(), bounds);
            int sample = 1;
            while ((bounds.outWidth / sample) > 3200 || (bounds.outHeight / sample) > 3200) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap raw = BitmapFactory.decodeFile(jpgFile.getAbsolutePath(), opts);
            if (raw == null) return !isAutoCapture;

            int rotDeg = 0;
            try {
                ExifInterface exif = new ExifInterface(jpgFile.getAbsolutePath());
                int ori = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) rotDeg = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) rotDeg = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) rotDeg = 270;
            } catch (Throwable ignored) {}

            if (rotDeg != 0) {
                Matrix m = new Matrix();
                m.postRotate(rotDeg);
                upright = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
                if (upright != raw) raw.recycle();
            } else {
                upright = raw;
            }

            int bw = upright.getWidth();
            int bh = upright.getHeight();
            Text txt = Tasks.await(textRecognizer.process(InputImage.fromBitmap(upright, 0)), 5, TimeUnit.SECONDS);

            int jpegLines = 0;
            int jpegAlnum = 0;
            int minX = bw, minY = bh, maxX = 0, maxY = 0;
            if (txt != null) {
                for (Text.TextBlock b : txt.getTextBlocks()) {
                    for (Text.Line ln : b.getLines()) {
                        Rect r = ln.getBoundingBox();
                        String s = ln.getText();
                        if (r == null || s == null) continue;
                        int cnt = 0;
                        for (int i = 0; i < s.length(); i++) {
                            if (Character.isLetterOrDigit(s.charAt(i))) cnt++;
                        }
                        if (cnt == 0) continue;
                        jpegLines++;
                        jpegAlnum += cnt;
                        if (r.left < minX) minX = r.left;
                        if (r.top < minY) minY = r.top;
                        if (r.right > maxX) maxX = r.right;
                        if (r.bottom > maxY) maxY = r.bottom;
                    }
                }
            }

            // Anti-foto kosong & anti-drop baris drastis pada auto-capture
            if (isAutoCapture) {
                if (jpegAlnum < 6 || jpegLines == 0) {
                    return false;
                }
                if (expectedAlnum >= 24 && jpegAlnum < Math.round(expectedAlnum * 0.45f)) {
                    return false;
                }
                if (expectedLines >= 5 && jpegLines < Math.round(expectedLines * 0.48f)) {
                    return false;
                }
            }

            // Boost kontras ringan (1.09x) agar tulisan pada KTP/buku terlihat jauh lebih tegas & bersih tanpa merusak warna foto
            enhanced = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(enhanced);
            ColorMatrix cm = new ColorMatrix(new float[]{
                    1.09f, 0f, 0f, 0f, -11f,
                    0f, 1.09f, 0f, 0f, -11f,
                    0f, 0f, 1.09f, 0f, -11f,
                    0f, 0f, 0f, 1f, 0f
            });
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setColorFilter(new ColorMatrixColorFilter(cm));
            c.drawBitmap(upright, 0f, 0f, p);

            // Safe Boundary-Aware Crop: jangan pernah crop bila tepi teks dekat pinggir, & selalu lindungi batas fisik kertas!
            Bitmap finalOut = enhanced;
            if (jpegAlnum >= 6 && maxX > minX && maxY > minY) {
                boolean nearEdge = minX < bw * 0.065f || maxX > bw * 0.935f
                        || minY < bh * 0.065f || maxY > bh * 0.935f;
                if (!nearEdge) {
                    int[] bmpGrid = sampleBitmapLumaGrid(enhanced, 64, 48);
                    PaperBounds pb = detectPaperBoundsFromGrid(
                            bmpGrid, 64, 48,
                            minX / (float) bw, minY / (float) bh,
                            maxX / (float) bw, maxY / (float) bh);
                    int uMinX = minX, uMinY = minY, uMaxX = maxX, uMaxY = maxY;
                    if (pb.found) {
                        uMinX = Math.min(uMinX, Math.round(pb.left * bw));
                        uMinY = Math.min(uMinY, Math.round(pb.top * bh));
                        uMaxX = Math.max(uMaxX, Math.round(pb.right * bw));
                        uMaxY = Math.max(uMaxY, Math.round(pb.bottom * bh));
                    }
                    int padX = Math.max(Math.round(bw * 0.09f), 56);
                    int padY = Math.max(Math.round(bh * 0.09f), 56);
                    int cropL = Math.max(0, uMinX - padX);
                    int cropT = Math.max(0, uMinY - padY);
                    int cropR = Math.min(bw, uMaxX + padX);
                    int cropB = Math.min(bh, uMaxY + padY);
                    int cropW = cropR - cropL;
                    int cropH = cropB - cropT;
                    if (cropW > bw * 0.40 && cropH > bh * 0.40 && (cropW < bw * 0.90 || cropH < bh * 0.90)) {
                        cropped = Bitmap.createBitmap(enhanced, cropL, cropT, cropW, cropH);
                        finalOut = cropped;
                    }
                }
            }

            try (FileOutputStream fos = new FileOutputStream(jpgFile, false)) {
                finalOut.compress(Bitmap.CompressFormat.JPEG, 95, fos);
            }
            return true;
        } catch (Throwable t) {
            return !isAutoCapture;
        } finally {
            if (cropped != null && !cropped.isRecycled()) cropped.recycle();
            if (enhanced != null && !enhanced.isRecycled()) enhanced.recycle();
            if (upright != null && !upright.isRecycled()) upright.recycle();
        }
    }

    /** Mendeteksi batas fisik kertas/kartu/buku di sekeliling blok teks OCR pada grid 64x48. */
    private static PaperBounds detectPaperBoundsFromGrid(int[] grid, int gw, int gh,
                                                       float tMinX, float tMinY, float tMaxX, float tMaxY) {
        PaperBounds pb = new PaperBounds();
        if (grid == null || grid.length < gw * gh) return pb;

        int x0 = Math.max(1, Math.min(gw - 2, Math.round(tMinX * gw)));
        int x1 = Math.max(x0 + 1, Math.min(gw - 2, Math.round(tMaxX * gw)));
        int y0 = Math.max(1, Math.min(gh - 2, Math.round(tMinY * gh)));
        int y1 = Math.max(y0 + 1, Math.min(gh - 2, Math.round(tMaxY * gh)));

        // Hitung kecerahan kertas/latar di dalam area teks (kuartil atas / median terang)
        int[] hist = new int[256];
        int total = 0;
        for (int y = y0; y <= y1; y++) {
            int row = y * gw;
            for (int x = x0; x <= x1; x++) {
                int v = grid[row + x];
                if (v < 0) v = 0;
                else if (v > 255) v = 255;
                hist[v]++;
                total++;
            }
        }
        if (total < 4) return pb;
        int targetRank = (int) (total * 0.72);
        int acc = 0;
        int docRef = 180;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= targetRank) {
                docRef = i;
                break;
            }
        }

        // Hitung profil rata-rata tiap kolom (sepanjang tinggi teks) dan tiap baris (sepanjang lebar teks)
        float[] colMean = new float[gw];
        for (int x = 0; x < gw; x++) {
            int sum = 0;
            for (int y = y0; y <= y1; y++) sum += grid[y * gw + x];
            colMean[x] = sum / (float) (y1 - y0 + 1);
        }
        float[] rowMean = new float[gh];
        for (int y = 0; y < gh; y++) {
            int sum = 0;
            for (int x = x0; x <= x1; x++) sum += grid[y * gw + x];
            rowMean[y] = sum / (float) (x1 - x0 + 1);
        }

        // Cek apakah latar meja di sisi pinggir layar punya kontras beda terhadap kertas
        float outerDiffMax = 0f;
        for (int i = 0; i < 2; i++) {
            outerDiffMax = Math.max(outerDiffMax, Math.abs(colMean[i] - docRef));
            outerDiffMax = Math.max(outerDiffMax, Math.abs(colMean[gw - 1 - i] - docRef));
            outerDiffMax = Math.max(outerDiffMax, Math.abs(rowMean[i] - docRef));
            outerDiffMax = Math.max(outerDiffMax, Math.abs(rowMean[gh - 1 - i] - docRef));
        }
        boolean deskContrasts = outerDiffMax >= 26f;

        // Telusuri ke KIRI dari tepi teks x0
        int foundL = -1;
        for (int x = x0; x >= 1; x--) {
            if (Math.abs(colMean[x - 1] - docRef) >= 24f && Math.abs(colMean[x] - colMean[x - 1]) >= 10f) {
                foundL = x;
                break;
            }
        }
        // Telusuri ke KANAN dari tepi teks x1
        int foundR = -1;
        for (int x = x1; x <= gw - 2; x++) {
            if (Math.abs(colMean[x + 1] - docRef) >= 24f && Math.abs(colMean[x + 1] - colMean[x]) >= 10f) {
                foundR = x;
                break;
            }
        }
        // Telusuri ke ATAS dari tepi teks y0
        int foundT = -1;
        for (int y = y0; y >= 1; y--) {
            if (Math.abs(rowMean[y - 1] - docRef) >= 24f && Math.abs(rowMean[y] - rowMean[y - 1]) >= 10f) {
                foundT = y;
                break;
            }
        }
        // Telusuri ke BAWAH dari tepi teks y1
        int foundB = -1;
        for (int y = y1; y <= gh - 2; y++) {
            if (Math.abs(rowMean[y + 1] - docRef) >= 24f && Math.abs(rowMean[y + 1] - rowMean[y]) >= 10f) {
                foundB = y;
                break;
            }
        }

        pb.found = deskContrasts || foundL >= 0 || foundR >= 0 || foundT >= 0 || foundB >= 0;
        if (!pb.found) return pb;

        if (foundL >= 0) {
            pb.left = foundL / (float) gw;
            pb.cutLeft = pb.left <= 0.03f;
        } else {
            pb.left = 0f;
            pb.cutLeft = deskContrasts && tMinX < 0.16f && Math.abs(colMean[0] - docRef) < 16f;
        }
        if (foundR >= 0) {
            pb.right = (foundR + 1) / (float) gw;
            pb.cutRight = pb.right >= 0.97f;
        } else {
            pb.right = 1f;
            pb.cutRight = deskContrasts && tMaxX > 0.84f && Math.abs(colMean[gw - 1] - docRef) < 16f;
        }
        if (foundT >= 0) {
            pb.top = foundT / (float) gh;
            pb.cutTop = pb.top <= 0.03f;
        } else {
            pb.top = 0f;
            pb.cutTop = deskContrasts && tMinY < 0.16f && Math.abs(rowMean[0] - docRef) < 16f;
        }
        if (foundB >= 0) {
            pb.bottom = (foundB + 1) / (float) gh;
            pb.cutBottom = pb.bottom >= 0.97f;
        } else {
            pb.bottom = 1f;
            pb.cutBottom = deskContrasts && tMaxY > 0.84f && Math.abs(rowMean[gh - 1] - docRef) < 16f;
        }
        return pb;
    }

    private static int[] sampleUprightLumaGrid(ImageProxy image, int rotDeg, int gw, int gh) {
        int[] grid = new int[gw * gh];
        try {
            ImageProxy.PlaneProxy plane = image.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rw = image.getWidth();
            int rh = image.getHeight();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            int limit = buf.limit();
            for (int gy = 0; gy < gh; gy++) {
                float uy = (gy + 0.5f) / gh;
                for (int gx = 0; gx < gw; gx++) {
                    float ux = (gx + 0.5f) / gw;
                    float rx, ry;
                    if (rotDeg == 90) {
                        rx = uy;
                        ry = 1f - ux;
                    } else if (rotDeg == 180) {
                        rx = 1f - ux;
                        ry = 1f - uy;
                    } else if (rotDeg == 270) {
                        rx = 1f - uy;
                        ry = ux;
                    } else {
                        rx = ux;
                        ry = uy;
                    }
                    int px = Math.max(0, Math.min(rw - 1, (int) (rx * rw)));
                    int py = Math.max(0, Math.min(rh - 1, (int) (ry * rh)));
                    int idx = py * rowStride + px * pixelStride;
                    grid[gy * gw + gx] = (idx >= 0 && idx < limit) ? (buf.get(idx) & 0xFF) : 128;
                }
            }
        } catch (Throwable ignored) {}
        return grid;
    }

    private static int[] sampleBitmapLumaGrid(Bitmap bmp, int gw, int gh) {
        int[] grid = new int[gw * gh];
        try {
            int bw = bmp.getWidth();
            int bh = bmp.getHeight();
            for (int gy = 0; gy < gh; gy++) {
                int py = Math.max(0, Math.min(bh - 1, (int) (((gy + 0.5f) / gh) * bh)));
                for (int gx = 0; gx < gw; gx++) {
                    int px = Math.max(0, Math.min(bw - 1, (int) (((gx + 0.5f) / gw) * bw)));
                    int c = bmp.getPixel(px, py);
                    int r = (c >> 16) & 0xFF;
                    int g = (c >> 8) & 0xFF;
                    int b = c & 0xFF;
                    grid[gy * gw + gx] = (r * 77 + g * 150 + b * 29) >> 8;
                }
            }
        } catch (Throwable ignored) {}
        return grid;
    }

    /** Menghitung grid ketajaman 4x4 dalam koordinat upright agar ketajaman pinggir dan tengah teks ikut terukur. */
    private static double[] computeSharpnessGrid4x4(ImageProxy image, int rotDeg) {
        double[] cells = new double[16];
        try {
            ImageProxy.PlaneProxy plane = image.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int rw = image.getWidth();
            int rh = image.getHeight();
            int rowStride = plane.getRowStride();
            int pixelStride = plane.getPixelStride();
            int limit = buf.limit();
            int uw = (rotDeg == 90 || rotDeg == 270) ? rh : rw;
            int uh = (rotDeg == 90 || rotDeg == 270) ? rw : rh;
            int stepX = Math.max(4, uw / 48);
            int stepY = Math.max(4, uh / 48);
            double[] sum = new double[16];
            int[] cnt = new int[16];
            for (int uy = 2; uy < uh - 3; uy += stepY) {
                int cy = Math.min(3, (uy * 4) / Math.max(1, uh));
                float ny = uy / (float) uh;
                for (int ux = 2; ux < uw - 3; ux += stepX) {
                    int cx = Math.min(3, (ux * 4) / Math.max(1, uw));
                    float nx = ux / (float) uw;
                    float rx, ry;
                    if (rotDeg == 90) { rx = ny; ry = 1f - nx; }
                    else if (rotDeg == 180) { rx = 1f - nx; ry = 1f - ny; }
                    else if (rotDeg == 270) { rx = 1f - ny; ry = nx; }
                    else { rx = nx; ry = ny; }
                    int px = Math.max(2, Math.min(rw - 3, (int) (rx * rw)));
                    int py = Math.max(2, Math.min(rh - 3, (int) (ry * rh)));
                    int idx = py * rowStride + px * pixelStride;
                    int idxR = py * rowStride + (px + 2) * pixelStride;
                    int idxD = (py + 2) * rowStride + px * pixelStride;
                    if (idx < 0 || idxR >= limit || idxD >= limit) continue;
                    int v = buf.get(idx) & 0xFF;
                    int vr = buf.get(idxR) & 0xFF;
                    int vd = buf.get(idxD) & 0xFF;
                    int cell = cy * 4 + cx;
                    sum[cell] += Math.abs(v - vr) + Math.abs(v - vd);
                    cnt[cell]++;
                }
            }
            for (int i = 0; i < 16; i++) {
                cells[i] = cnt[i] > 0 ? (sum[i] / cnt[i]) : 16.0;
            }
        } catch (Throwable ignored) {
            for (int i = 0; i < 16; i++) cells[i] = 16.0;
        }
        return cells;
    }

    private static double[] evaluateSharpnessInBox(double[] grid4x4, float minX, float minY, float maxX, float maxY) {
        if (grid4x4 == null || grid4x4.length < 16) return new double[]{16.0, 16.0};
        int c0 = Math.max(0, Math.min(3, (int) Math.floor(minX * 4f)));
        int c1 = Math.max(c0, Math.min(3, (int) Math.floor(Math.max(minX, maxX - 0.001f) * 4f)));
        int r0 = Math.max(0, Math.min(3, (int) Math.floor(minY * 4f)));
        int r1 = Math.max(r0, Math.min(3, (int) Math.floor(Math.max(minY, maxY - 0.001f) * 4f)));
        double sum = 0.0;
        double minVal = 999.0;
        int n = 0;
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                double val = grid4x4[r * 4 + c];
                sum += val;
                if (val < minVal) minVal = val;
                n++;
            }
        }
        if (n == 0) return new double[]{16.0, 16.0};
        return new double[]{sum / n, minVal};
    }

    /** Menghasilkan bunyi jepret kamera mekanis dua tahap (cek-rek) tanpa butuh file eksternal. */
    private static short[] buildShutterClickPcm() {
        final int sr = 44100;
        final int total = (int) (sr * 0.11); // 110 ms
        short[] pcm = new short[total];
        java.util.Random rng = new java.util.Random(42L);
        for (int i = 0; i < total; i++) {
            double t = i / (double) sr;
            double env = 0.0;
            double sig = 0.0;
            // Klik 1: cermin membuka (0 .. 18 ms)
            if (t < 0.018) {
                env = Math.exp(-t * 250.0);
                double n = (rng.nextDouble() * 2.0 - 1.0);
                sig = 0.55 * Math.sin(2.0 * Math.PI * 1050.0 * t) + 0.45 * n;
            } else if (t >= 0.044 && t < 0.105) {
                // Klik 2: tirai rana menutup (44 .. 105 ms)
                double t2 = t - 0.044;
                env = Math.exp(-t2 * 165.0);
                double n = (rng.nextDouble() * 2.0 - 1.0);
                sig = 0.50 * Math.sin(2.0 * Math.PI * 1680.0 * t2)
                        + 0.30 * Math.sin(2.0 * Math.PI * 360.0 * t2)
                        + 0.45 * n;
            }
            int sample = (int) Math.round(sig * env * 28000.0);
            if (sample > 32767) sample = 32767;
            if (sample < -32768) sample = -32768;
            pcm[i] = (short) sample;
        }
        return pcm;
    }

    private void playShutterClickSound() {
        try {
            if (shutterPcm == null) shutterPcm = buildShutterClickPcm();
            final short[] buf = shutterPcm;
            new Thread(() -> {
                AudioTrack track = null;
                try {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build();
                    AudioFormat fmt = new AudioFormat.Builder()
                            .setSampleRate(44100)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build();
                    track = new AudioTrack(attrs, fmt, buf.length * 2, AudioTrack.MODE_STATIC, AudioManager.AUDIO_SESSION_ID_GENERATE);
                    track.write(buf, 0, buf.length);
                    track.play();
                    Thread.sleep(180);
                } catch (Throwable ignored) {
                } finally {
                    if (track != null) {
                        try { track.stop(); } catch (Throwable ignored) {}
                        try { track.release(); } catch (Throwable ignored) {}
                    }
                }
            }).start();
        } catch (Throwable ignored) {
            try { if (toneGen != null) toneGen.startTone(ToneGenerator.TONE_PROP_BEEP, 90); } catch (Throwable ignored2) {}
        }
    }

    // =========================================================================
    // SONAR BEAT REAL-TIME (MAKIN LURUS MAKIN CEPAT -> LOCK -> JEPRET OTOMATIS)
    // =========================================================================

    private float computeEffectiveBeatScore() {
        float vis = currentVisualScore;
        if (vis <= 0.02f) return 0f;
        if (steadyStartMs > 0L) return 1.0f;

        float tiltFactor;
        if (framingMode == MODE_DOC_FLAT) {
            if (smoothAz <= 0f || phonePitchFlatness < 55f) {
                tiltFactor = 0.05f;
            } else {
                double flatDeg = Math.toDegrees(Math.atan2(Math.hypot(smoothAx, smoothAy), Math.max(0.1f, smoothAz)));
                float maxFlat = getMaxPhoneTiltDeg() + 0.8f;
                float r = (float) (flatDeg / Math.max(1f, maxFlat));
                tiltFactor = r <= 1.0f ? (1.0f - r * 0.18f) : Math.max(0.05f, 0.82f - (r - 1.0f) * 0.25f);
            }
        } else {
            float maxTilt = getMaxPhoneTiltDeg();
            float tiltRatio = Math.abs(phoneTiltDeg) / Math.max(1f, maxTilt);
            if (Math.abs(phonePitchFlatness) >= 65f) {
                tiltFactor = 1.0f;
            } else if (tiltRatio <= 1.0f) {
                tiltFactor = 1.0f - (tiltRatio * 0.18f);
            } else {
                tiltFactor = Math.max(0.05f, 0.82f - (tiltRatio - 1.0f) * 0.28f);
            }
        }
        float score = (vis * 0.62f) + (tiltFactor * 0.38f);
        return Math.max(0.05f, Math.min(0.96f, score));
    }

    private void startBeatEngine() {
        if (beatLoopRunning) return;
        beatLoopRunning = true;
        beatThread = new Thread(() -> {
            final int sr = 22050;
            final int pipSamples = (int) (sr * 0.044); // 44 ms crystal pulse halus & modern
            final int chunkSamples = (int) (sr * 0.036); // 36 ms silence chunk super responsif
            final short[] pipBuf = new short[pipSamples];
            final short[] silenceBuf = new short[chunkSamples];
            AudioTrack track = null;
            try {
                int minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int bufBytes = Math.max(minBuf, chunkSamples * 4);
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build();
                AudioFormat fmt = new AudioFormat.Builder()
                        .setSampleRate(sr)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build();
                track = new AudioTrack(attrs, fmt, bufBytes, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
                track.play();

                while (beatLoopRunning) {
                    if (!beatEnabled || !guidanceActive || guideModalOpen || !cameraBound || !activityActive || capturingNow) {
                        Thread.sleep(90);
                        continue;
                    }
                    float score = computeEffectiveBeatScore();
                    boolean isLocked = score >= 0.99f;
                    // Nada lembut futuristik: 270 Hz santai (belum pas) -> 560 Hz -> 659 Hz chord kristal saat lock 100%
                    double baseHz = isLocked ? 659.25 : (270.0 + score * 310.0);
                    double fifthHz = baseHz * 1.4983; // harmoni kelima halus ala chime futuristik
                    double octaveHz = baseHz * 2.0;
                    double vol = isLocked ? 0.68 : (0.34 + score * 0.28);
                    int attackSamples = (int) (sr * 0.006); // 6 ms smooth rise (bebas suara klik keras)

                    for (int i = 0; i < pipSamples; i++) {
                        double t = i / (double) sr;
                        double attack = (i < attackSamples)
                                ? 0.5 * (1.0 - Math.cos(Math.PI * i / (double) attackSamples))
                                : 1.0;
                        double decay = Math.exp(-t * (isLocked ? 52.0 : 62.0));
                        double wave = 0.66 * Math.sin(2.0 * Math.PI * baseHz * t)
                                + (isLocked ? 0.28 : 0.14 * score) * Math.sin(2.0 * Math.PI * fifthHz * t)
                                + (isLocked ? 0.18 : 0.16) * Math.sin(2.0 * Math.PI * octaveHz * t);
                        int s = (int) Math.round(wave * attack * decay * vol * 25000.0);
                        if (s > 32767) s = 32767;
                        else if (s < -32768) s = -32768;
                        pipBuf[i] = (short) s;
                    }
                    track.write(pipBuf, 0, pipSamples);

                    // Tempo santai 1120ms (belum terarah) -> cepat halus -> 105ms lock cepat
                    int targetIntervalMs = Math.round(1120f - (float) Math.pow(score, 1.3) * 1015f);
                    int waitedMs = 44;
                    while (beatLoopRunning && waitedMs < targetIntervalMs) {
                        if (!beatEnabled || !guidanceActive || guideModalOpen || capturingNow || !activityActive) break;
                        float liveScore = computeEffectiveBeatScore();
                        int liveTarget = Math.round(1120f - (float) Math.pow(liveScore, 1.3) * 1015f);
                        if (waitedMs >= liveTarget) break;
                        track.write(silenceBuf, 0, chunkSamples);
                        waitedMs += 36;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (track != null) {
                    try { track.stop(); } catch (Throwable ignored) {}
                    try { track.release(); } catch (Throwable ignored) {}
                }
            }
        }, "cam-sonar-beat");
        beatThread.start();
    }

    private void stopBeatEngine() {
        beatLoopRunning = false;
        if (beatThread != null) {
            try { beatThread.interrupt(); } catch (Throwable ignored) {}
            beatThread = null;
        }
    }

    // =========================================================================
    // KONTROL TOMBOL & PEMBANTU
    // =========================================================================

    private void toggleCameraLens() {
        useFrontCamera = !useFrontCamera;
        steadyStartMs = 0L;
        steadyTonePlayed = false;
        lastSpokenKey = "";
        pendingKey = "";
        pendingKeyCount = 0;
        updateButtonsUi();
        bindCameraUseCases();
        speakGuide(useFrontCamera ? "Kamera depan aktif" : "Kamera belakang aktif", true);
    }

    private void cyclePrecision() {
        precisionMode = (precisionMode + 1) % 3;
        steadyStartMs = 0L;
        steadyTonePlayed = false;
        lastSpokenKey = "";
        pendingKey = "";
        pendingKeyCount = 0;
        updateButtonsUi();
        speakGuide("Ketelitian: " + getPrecisionLabel(), true);
    }

    private void toggleGuidance() {
        guidanceActive = !guidanceActive;
        resetGuidanceState();
        updateButtonsUi();
        if (!guidanceActive) {
            if (ttsManager != null) ttsManager.stop();
            tvGuidance.setText("Panduan dijeda");
        } else {
            speakGuide("Panduan otomatis dilanjutkan", true);
        }
    }

    private void toggleBeat() {
        beatEnabled = !beatEnabled;
        updateButtonsUi();
        speakGuide(beatEnabled ? "Suara beat pemandu aktif" : "Suara beat dimatikan", true);
    }

    private void toggleTorch() {
        if (useFrontCamera) {
            torchOn = false;
            Toast.makeText(this, "Lampu senter hanya tersedia pada kamera belakang.", Toast.LENGTH_SHORT).show();
            updateButtonsUi();
            return;
        }
        torchOn = !torchOn;
        try {
            if (boundCamera != null && boundCamera.getCameraInfo().hasFlashUnit()) {
                boundCamera.getCameraControl().enableTorch(torchOn);
            } else {
                torchOn = false;
                Toast.makeText(this, "Perangkat ini tidak memiliki lampu senter belakang.", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {}
        updateButtonsUi();
        speakGuide(torchOn ? "Lampu senter dinyalakan" : "Lampu senter dimatikan", true);
    }

    private void updateButtonsUi() {
        if (btnMode != null) btnMode.setText("Mode: " + getModeLabel());
        if (btnCamSwitch != null) btnCamSwitch.setText(useFrontCamera ? "Kamera: Depan" : "Kamera: Belakang");
        if (btnTorch != null) {
            btnTorch.setText(useFrontCamera ? "Lampu: -" : (torchOn ? "Lampu: Nyala" : "Lampu: Mati"));
            btnTorch.setEnabled(!useFrontCamera);
        }
        if (btnPrecision != null) btnPrecision.setText("Ketelitian: " + getPrecisionLabel());
        if (btnToggleGuide != null) btnToggleGuide.setText(guidanceActive ? "Panduan: Aktif" : "Panduan: Dijeda");
        if (btnBeat != null) btnBeat.setText(beatEnabled ? "Beat: Aktif" : "Beat: Mati");
    }

    private boolean isTextScanMode() {
        return framingMode == MODE_DOC_FLAT || framingMode == MODE_SCREEN_UPRIGHT;
    }

    private String getModeLabel() {
        if (framingMode == MODE_HALF_BODY) return "Setengah Badan";
        if (framingMode == MODE_FULL_BODY) return "Seluruh Badan";
        if (framingMode == MODE_DOC_FLAT) return "Dokumen / KTP";
        if (framingMode == MODE_SCREEN_UPRIGHT) return "Layar Laptop";
        return "Selfie Wajah";
    }

    private String getSuggestedCaptureTitle() {
        if (framingMode == MODE_DOC_FLAT) return "Hasil Foto Dokumen / KTP";
        if (framingMode == MODE_SCREEN_UPRIGHT) return "Hasil Foto Layar Laptop";
        if (framingMode == MODE_HALF_BODY) return "Foto Setengah Badan";
        if (framingMode == MODE_FULL_BODY) return "Foto Seluruh Badan";
        return "Foto Selfie";
    }

    private String getSuggestedSaveName(String ts) {
        if (framingMode == MODE_DOC_FLAT) return "Dokumen_KTP_" + ts;
        if (framingMode == MODE_SCREEN_UPRIGHT) return "Layar_Laptop_" + ts;
        if (framingMode == MODE_HALF_BODY) return "Setengah_Badan_" + ts;
        if (framingMode == MODE_FULL_BODY) return "Seluruh_Badan_" + ts;
        return "Selfie_" + ts;
    }

    private float getDocMargin() {
        if (precisionMode == PREC_NORMAL) return 0.045f;
        if (precisionMode == PREC_RELAXED) return 0.03f;
        return 0.06f;
    }

    private float getMaxDocAngleDeg() {
        if (precisionMode == PREC_NORMAL) return 7.0f;
        if (precisionMode == PREC_RELAXED) return 10.5f;
        return 4.5f;
    }

    private void triggerCenterAutoFocus(boolean forceSoon) {
        if (boundCamera == null || focusInFlight) return;
        long now = System.currentTimeMillis();
        long cooldown = forceSoon ? 1100L : 2200L;
        if (now - lastFocusTriggerMs < cooldown) return;
        lastFocusTriggerMs = now;
        focusInFlight = true;
        try {
            SurfaceOrientedMeteringPointFactory factory = new SurfaceOrientedMeteringPointFactory(1f, 1f);
            FocusMeteringAction action = new FocusMeteringAction.Builder(factory.createPoint(0.5f, 0.5f))
                    .setAutoCancelDuration(4, TimeUnit.SECONDS)
                    .build();
            ListenableFuture<FocusMeteringResult> fut = boundCamera.getCameraControl().startFocusAndMetering(action);
            fut.addListener(() -> {
                try {
                    FocusMeteringResult res = fut.get();
                    focusLockedOk = (res != null && res.isFocusSuccessful());
                } catch (Throwable ignored) {
                    focusLockedOk = true;
                } finally {
                    focusInFlight = false;
                }
            }, analysisExec);
        } catch (Throwable ignored) {
            focusInFlight = false;
        }
    }

    // =========================================================================
    // PANDUAN LENGKAP SETIAP MODE (OTOMATIS PERTAMA KALI DIBUKA + TOMBOL PANDUAN)
    // =========================================================================

    private void maybeShowModeGuideOnFirstOpen() {
        if (prefs == null || isFinishing()) return;
        String key = PREF_GUIDE_SEEN_PREFIX + framingMode;
        if (!prefs.getBoolean(key, false)) {
            prefs.edit().putBoolean(key, true).apply();
            mainHandler.postDelayed(() -> {
                if (!isFinishing() && activityActive) {
                    showCurrentModeGuideDialog(true);
                }
            }, 350L);
        }
    }

    private void showCurrentModeGuideDialog(final boolean isAutoFirstOpen) {
        if (isFinishing()) return;
        guideModalOpen = true;
        steadyStartMs = 0L;
        final String modeTitle = "Panduan Mode: " + getModeLabel();
        final String guideText = getModeGuideText(framingMode);

        ScrollView scroll = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(guideText);
        tv.setTextSize(15);
        tv.setLineSpacing(0f, 1.28f);
        tv.setTextColor(UiKit.textPrimary(prefs));
        int p = UiKit.dp(this, 16);
        tv.setPadding(p, UiKit.dp(this, 10), p, UiKit.dp(this, 10));
        scroll.addView(tv);

        speakGuide(getModeGuideSpeech(framingMode, isAutoFirstOpen), true);

        AlertDialog dlg = UiKit.dialog(this, prefs)
                .setTitle(modeTitle)
                .setView(scroll)
                .setPositiveButton("Mulai Kamera", (d, w) -> {
                    if (ttsManager != null) ttsManager.stop();
                })
                .setNeutralButton("Bacakan Ulang", null)
                .create();
        dlg.setOnDismissListener(d -> {
            guideModalOpen = false;
            resetGuidanceState();
        });
        dlg.show();
        Button neutral = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (neutral != null) {
            neutral.setOnClickListener(v -> speakGuide(getModeGuideSpeech(framingMode, false), true));
        }
    }

    private String getModeGuideText(int mode) {
        if (mode == MODE_DOC_FLAT) {
            return "1. CARA MENARUH KTP, KARTU DISABILITAS, ATAU BUKU:\n"
                    + "- Taruh kartu atau buku di atas meja yang warnanya kontras (misal meja agak gelap) agar keempat tepi kertas terlihat jelas.\n"
                    + "- Posisi KTP atau Kartu Disabilitas sebaiknya diletakkan mendatar memanjang ke samping (posisi lanskap, tulisan mengarah normal kiri ke kanan).\n"
                    + "- Jangan menaruh buku atau kartu terbalik. Kalau terbalik 180 derajat atau melintang 90 derajat, kamera otomatis memberi tahu arah putarannya.\n\n"
                    + "2. POSISI HP & ARAH MEMANJANG:\n"
                    + "- Pegang HP dalam keadaan tidur datar sejajar permukaan meja (kamera belakang menghadap lurus ke bawah, layar HP menghadap ke atas).\n"
                    + "- Untuk KTP memanjang ke samping atau buku terbuka 2 halaman (kiri & kanan), lebih optimal bila HP tidur memanjang ke samping searah lebar buku/kartu. Untuk kertas A4 atau novel 1 halaman berdiri, pegang HP tidur memanjang ke depan-belakang mengikuti tinggi kertas.\n\n"
                    + "3. TINGGI & JARAK HP (PATOKAN BADAN):\n"
                    + "- KTP / Kartu Kecil: tahan HP setinggi dagu atau sekitar satu jengkal lebih (20 sampai 28 cm) tepat di atas kartu, agar tulisan kecil tajam tapi seluruh bingkai kartu tetap masuk.\n"
                    + "- Buku 1 Halaman / Kertas A4: tahan HP setinggi dada atau sekitar sepanjang lengan bawah dari siku (35 sampai 45 cm) di atas kertas.\n"
                    + "- Buku Terbuka 2 Halaman / Kertas Panjang: angkat HP lebih tinggi, sekitar setinggi wajah atau dagu saat berdiri (50 sampai 65 cm). Jika tulisannya terlalu kecil untuk sekali foto, kamera akan meminta foto bertahap dengan tombol Halaman Berikutnya.\n\n"
                    + "4. TIPS TAMBAHAN:\n"
                    + "- Gunakan tombol Lampu di layar jika meja agak redup. Setelah foto selesai, gunakan Halaman Berikutnya untuk menyambung halaman, lalu simpan sebagai PDF berhalaman atau TXT.";
        }
        if (mode == MODE_SCREEN_UPRIGHT) {
            return "1. POSISI HP:\n"
                    + "- Pegang HP berdiri tegak vertikal (portrait) sejajar langsung menghadap layar laptop atau monitor.\n"
                    + "- Bila layar laptop sangat lebar, Anda juga boleh memiringkan HP memanjang ke samping asal seluruh tulisan layar masuk utuh.\n\n"
                    + "2. TINGGI & JARAK HP (PATOKAN BADAN):\n"
                    + "- Posisikan HP setinggi layar laptop atau setinggi dada/bahu saat Anda duduk tegak.\n"
                    + "- Jarak ideal sekitar satu lengan ditekuk (35 sampai 55 cm) lurus di tengah depan layar.\n\n"
                    + "3. TIPS TAMBAHAN:\n"
                    + "- Hindari pantulan cahaya lampu tepat di tengah kaca monitor. Tunggu sampai bunyi beat cepat dan kunci fokus tajam selesai sebelum kamera memotret otomatis.";
        }
        if (mode == MODE_HALF_BODY) {
            return "1. POSISI HP:\n"
                    + "- Pegang HP berdiri tegak vertikal (jangan menunduk atau mendongak terlalu miring). Default memakai kamera belakang, bisa ditukar ke kamera depan lewat tombol Kamera.\n\n"
                    + "2. TINGGI & JARAK HP (PATOKAN BADAN):\n"
                    + "- Arahkan HP setinggi dada (sejajar bagian tengah dada objek).\n"
                    + "- Jarak ideal sekitar 1 sampai 1,5 meter (kurang lebih dua langkah kecil dari subjek) agar kepala hingga pinggang dan kedua bahu masuk penuh tanpa terpotong.";
        }
        if (mode == MODE_FULL_BODY) {
            return "1. POSISI HP:\n"
                    + "- Pegang HP berdiri tegak vertikal dengan kamera belakang mengarah lurus ke subjek.\n\n"
                    + "2. TINGGI & JARAK HP (PATOKAN BADAN):\n"
                    + "- Posisikan HP setinggi dada bagian bawah atau pinggang agar ujung rambut sampai ujung kaki proporsional.\n"
                    + "- Jarak ideal sekitar 2 sampai 3 meter (kurang lebih tiga sampai empat langkah lebar). Mendukung posisi berdiri, duduk, maupun baring.";
        }
        return "1. POSISI HP:\n"
                + "- Pegang HP berdiri tegak vertikal dengan kamera depan mengarah lurus ke wajah.\n\n"
                + "2. TINGGI & JARAK HP (PATOKAN BADAN):\n"
                + "- Pegang HP setinggi wajah (sejajar mata atau hidung), jangan terlalu rendah di perut dan jangan terlalu tinggi di atas kepala.\n"
                + "- Jarak ideal sekitar satu lengan ditekuk (35 sampai 45 cm) agar seluruh wajah dan bagian atas bahu masuk utuh.\n\n"
                + "3. CATATAN:\n"
                + "- Mata bebas berkedip atau terpejam, kamera tetap memotret otomatis begitu wajah lurus tengah dan tidak miring.";
    }

    private String getModeGuideSpeech(int mode, boolean firstTime) {
        String intro = firstTime ? "Panduan awal mode " + getModeLabel() + ". " : "Panduan mode " + getModeLabel() + ". ";
        if (mode == MODE_DOC_FLAT) {
            return intro
                    + "Taruh KTP atau kartu disabilitas mendatar memanjang ke samping di atas meja yang warnanya kontras. "
                    + "Pegang HP dalam posisi tidur datar menghadap lurus ke bawah sejajar meja. "
                    + "Untuk kartu kecil seperti KTP, tahan HP sekitar satu jengkal lebih atau setinggi dagu di atas meja, sekitar 20 sampai 28 sentimeter. "
                    + "Untuk satu halaman buku atau kertas A4, pegang HP setinggi dada atau sepanjang lengan bawah sekitar 35 sampai 45 sentimeter di atas kertas. "
                    + "Untuk buku terbuka dua halaman kiri dan kanan, angkat HP setinggi wajah sekitar 50 sampai 65 sentimeter, atau foto bertahap memakai tombol Halaman Berikutnya. "
                    + "Tekan Mulai Kamera untuk langsung memindai.";
        }
        if (mode == MODE_SCREEN_UPRIGHT) {
            return intro
                    + "Pegang HP berdiri tegak lurus menghadap layar laptop. "
                    + "Tinggi HP sejajar layar atau setinggi dada saat duduk, dengan jarak sekitar satu lengan ditekuk, 35 sampai 55 sentimeter di depan tengah layar. "
                    + "Tekan Mulai Kamera jika sudah siap.";
        }
        if (mode == MODE_HALF_BODY) {
            return intro
                    + "Pegang HP berdiri tegak setinggi dada, dengan jarak sekitar 1 sampai 1,5 meter atau dua langkah kecil dari subjek, agar kepala sampai pinggang dan kedua bahu terlihat utuh. "
                    + "Tekan Mulai Kamera untuk melanjutkan.";
        }
        if (mode == MODE_FULL_BODY) {
            return intro
                    + "Pegang HP berdiri tegak setinggi dada bawah atau pinggang, lalu mundur sekitar 2 sampai 3 meter atau tiga sampai empat langkah lebar agar ujung kepala sampai kaki masuk penuh. "
                    + "Tekan Mulai Kamera untuk melanjutkan.";
        }
        return intro
                + "Pegang HP berdiri tegak sejajar wajah atau setinggi mata dan hidung, berjarak sekitar satu lengan ditekuk, 35 sampai 45 sentimeter di depan muka. "
                + "Mata bebas berkedip atau terpejam. Tekan Mulai Kamera untuk langsung memotret.";
    }

    private String getPrecisionLabel() {
        if (precisionMode == PREC_NORMAL) return "Normal";
        if (precisionMode == PREC_RELAXED) return "Santai";
        return "Super Ketat";
    }

    private float getMaxPhoneTiltDeg() {
        if (precisionMode == PREC_NORMAL) return 6.0f;
        if (precisionMode == PREC_RELAXED) return 9.0f;
        return 4.2f;
    }

    private float getMaxFaceRollDeg() {
        if (precisionMode == PREC_NORMAL) return 7.0f;
        if (precisionMode == PREC_RELAXED) return 10.5f;
        return 4.8f;
    }

    private float getMaxFaceYawDeg() {
        if (precisionMode == PREC_NORMAL) return 13.0f;
        if (precisionMode == PREC_RELAXED) return 17.0f;
        return 9.5f;
    }

    private float getCenterTol() {
        if (precisionMode == PREC_NORMAL) return 0.15f;
        if (precisionMode == PREC_RELAXED) return 0.19f;
        return 0.115f;
    }

    private long getHoldDurationMs() {
        if (precisionMode == PREC_NORMAL) return 600L;
        if (precisionMode == PREC_RELAXED) return 450L;
        return 750L;
    }

    private static boolean isReliable(PoseLandmark lm) {
        return lm != null && lm.getInFrameLikelihood() >= 0.55f;
    }

    private static float computeSignedShoulderTiltDeg(PointF leftShoulder, PointF rightShoulder) {
        float dx = Math.max(1f, Math.abs(rightShoulder.x - leftShoulder.x));
        float dy = rightShoulder.y - leftShoulder.y; // > 0 bila bahu kanan lebih rendah
        return (float) Math.toDegrees(Math.atan2(dy, dx));
    }

    private static double computeAverageLuma(ImageProxy image) {
        try {
            ByteBuffer buf = image.getPlanes()[0].getBuffer();
            buf.rewind();
            int remaining = buf.remaining();
            int step = Math.max(1, remaining / 400);
            long sum = 0L;
            int cnt = 0;
            for (int i = 0; i < remaining; i += step) {
                sum += (buf.get(i) & 0xFF);
                cnt++;
            }
            return cnt > 0 ? (sum / (double) cnt) : 128.0;
        } catch (Throwable t) {
            return 128.0;
        }
    }
}
