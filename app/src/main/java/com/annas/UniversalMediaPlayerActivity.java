package com.annas;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pemutar Video dan Musik Universal (Media3 ExoPlayer + Fallback FFmpeg 8.1).
 * - Mendukung seluruh format video & audio (MP4, MKV, AVI, FLV, WebM, MOV, TS, 3GP, MP3, OPUS, WAV, FLAC, M4A, OGG, AAC).
 * - Seluruh tombol menggunakan teks bahasa Indonesia biasa tanpa emoji agar bersih dibaca TalkBack/Jieshuo.
 * - Mendukung mode putar lengkap: Berurutan (Auto-Next), Ulangi Semua, Ulangi Satu Lagu, Putar Satu Saja, Acak, Kecepatan, & Timer Tidur.
 * - Otomatis melanjutkan audio di latar belakang (MediaPlayerService) saat layar HP dimatikan.
 */
public class UniversalMediaPlayerActivity extends Activity implements MediaPlayerService.StateListener {

    public static final String EXTRA_MEDIA_PATH = "media_path";
    public static final String EXTRA_MEDIA_PATHS = "media_paths";
    public static final String EXTRA_MEDIA_INDEX = "media_index";
    public static final String EXTRA_FROM_SERVICE = "from_service";
    private static final int REQ_PICK_MEDIA = 8811;

    private SharedPreferences prefs;
    private ExoPlayer exoPlayer;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newSingleThreadExecutor();
    private final AtomicLong loadSeq = new AtomicLong(0L);
    private final Random rnd = new Random();

    private final List<MediaDownloaderEngine.MediaItem> playlist = new ArrayList<>();
    private int currentIndex = 0;
    private int playMode = MediaPlayerService.PLAY_MODE_AUTO_NEXT;
    private boolean shuffleEnabled = false;
    private float speed = 1.0f;
    private int pendingSeekMs = 0;
    private boolean userSeeking = false;
    private boolean isFullscreen = false;
    private boolean currentHasVideo = false;
    private boolean handedOffToService = false;
    private boolean triedFfmpegFallback = false;

    private LinearLayout rootLayout, topHeader, controlsContainer;
    private FrameLayout videoStage;
    private SurfaceView surfaceView;
    private TextView tvTitle, tvStatus, tvTime, tvStageHint;
    private SeekBar seekBar;
    private Button btnBack, btnPickMedia, btnPlaylist, btnBgPlay;
    private Button btnPrev, btnPlayPause, btnNext, btnRew10, btnFwd10;
    private Button btnPlayMode, btnShuffle, btnSpeed, btnSleep, btnFullscreen;

    private LinearLayout.LayoutParams stageNormalLp;
    private LinearLayout.LayoutParams stageFullLp;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            updateProgressUi();
            handler.postDelayed(this, 400L);
        }
    };

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || isFinishing()) return;
            String act = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(act)) {
                if (!handedOffToService && exoPlayer != null && exoPlayer.isPlaying() && !playlist.isEmpty()) {
                    int pos = (int) Math.max(0L, exoPlayer.getCurrentPosition());
                    handedOffToService = true;
                    exoPlayer.pause();
                    syncSettingsToService();
                    MediaPlayerService.startAudioPlayback(
                            UniversalMediaPlayerActivity.this, playlist, currentIndex, pos, playMode);
                }
            } else if (Intent.ACTION_SCREEN_ON.equals(act)) {
                if (handedOffToService) {
                    handedOffToService = false;
                    pullStateFromServiceAndResume();
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, prefs);

        buildUi();
        registerScreenReceiver();
        loadFromIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        loadFromIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        MediaPlayerService.addListener(this);
        if (handedOffToService) {
            handedOffToService = false;
            pullStateFromServiceAndResume();
        }
        handler.post(ticker);
    }

    @Override
    protected void onStop() {
        super.onStop();
        MediaPlayerService.removeListener(this);
        handler.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try { unregisterReceiver(screenReceiver); } catch (Throwable ignored) {}
        handler.removeCallbacks(ticker);
        loadSeq.incrementAndGet();
        if (exoPlayer != null) {
            try { exoPlayer.release(); } catch (Throwable ignored) {}
            exoPlayer = null;
        }
        bgExec.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        if (isFullscreen) {
            toggleFullscreen();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onPlayerStateChanged() {
        if (btnSleep != null) updateModeButtonsUi();
    }

    private void registerScreenReceiver() {
        try {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenReceiver, f);
            }
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(UiKit.bg(prefs));

        topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.HORIZONTAL);
        topHeader.setGravity(Gravity.CENTER_VERTICAL);
        topHeader.setBackgroundColor(UiKit.surface(prefs));
        topHeader.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));

        btnBack = UiKit.makePillButton(this, "Kembali", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> finish());
        btnBack.setContentDescription("Kembali dari pemutar media");
        topHeader.addView(btnBack);

        TextView headerTitle = new TextView(this);
        headerTitle.setText("Pemutar Media Universal");
        headerTitle.setTextColor(UiKit.textPrimary(prefs));
        headerTitle.setTextSize(16);
        headerTitle.setTypeface(null, Typeface.BOLD);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        headerTitle.setPadding(UiKit.dp(this, 10), 0, UiKit.dp(this, 8), 0);
        topHeader.addView(headerTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPickMedia = UiKit.makePillButton(this, "Pilih Berkas", UiKit.ACCENT_KB, Color.WHITE, v -> openMediaPicker());
        btnPickMedia.setContentDescription("Pilih berkas video atau audio dari File Manager");
        topHeader.addView(btnPickMedia);
        rootLayout.addView(topHeader);

        // Panggung Video
        videoStage = new FrameLayout(this);
        videoStage.setBackgroundColor(Color.BLACK);
        stageNormalLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, UiKit.dp(this, 220));
        stageFullLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        rootLayout.addView(videoStage, stageNormalLp);

        surfaceView = new SurfaceView(this);
        videoStage.addView(surfaceView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        tvStageHint = new TextView(this);
        tvStageHint.setTextColor(Color.WHITE);
        tvStageHint.setTextSize(14);
        tvStageHint.setGravity(Gravity.CENTER);
        tvStageHint.setBackgroundColor(Color.parseColor("#AA000000"));
        tvStageHint.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14));
        tvStageHint.setText("Ketuk Pilih Berkas untuk memutar video atau musik dalam format apa pun.");
        videoStage.addView(tvStageHint, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Panel Kontrol (dapat digulir jika layar kecil)
        ScrollView ctrlScroll = new ScrollView(this);
        ctrlScroll.setFillViewport(true);
        controlsContainer = new LinearLayout(this);
        controlsContainer.setOrientation(LinearLayout.VERTICAL);
        controlsContainer.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 16));

        tvTitle = new TextView(this);
        tvTitle.setTextColor(UiKit.textPrimary(prefs));
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setText("Belum ada media dipilih");
        controlsContainer.addView(tvTitle);

        tvStatus = new TextView(this);
        tvStatus.setTextColor(UiKit.textMuted(prefs));
        tvStatus.setTextSize(12);
        tvStatus.setPadding(0, UiKit.dp(this, 3), 0, UiKit.dp(this, 8));
        tvStatus.setText("Mendukung MP4, MKV, AVI, FLV, WebM, MOV, MP3, OPUS, WAV, FLAC, M4A, OGG");
        controlsContainer.addView(tvStatus);

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekBar = new SeekBar(this);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && exoPlayer != null) exoPlayer.seekTo(progress);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { userSeeking = false; }
        });
        tvTime = new TextView(this);
        tvTime.setTextColor(UiKit.textMuted(prefs));
        tvTime.setTextSize(12);
        tvTime.setText("0:00 / 0:00");
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        seekRow.addView(tvTime);
        controlsContainer.addView(seekRow);

        // Baris 1: Sebelumnya | Putar/Jeda | Berikutnya
        LinearLayout rowMain = new LinearLayout(this);
        rowMain.setOrientation(LinearLayout.HORIZONTAL);
        rowMain.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 6));
        btnPrev = UiKit.makePillButton(this, "Sebelumnya", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> stepTrack(-1));
        btnPlayPause = UiKit.makePillButton(this, "Putar", UiKit.ACCENT_AI, Color.WHITE, v -> togglePlayPause());
        btnNext = UiKit.makePillButton(this, "Berikutnya", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> stepTrack(1));
        addEqualRowButtons(rowMain, btnPrev, btnPlayPause, btnNext);
        controlsContainer.addView(rowMain);

        // Baris 2: Mundur 10 Detik | Maju 10 Detik | Layar Penuh
        LinearLayout rowSeek = new LinearLayout(this);
        rowSeek.setOrientation(LinearLayout.HORIZONTAL);
        rowSeek.setPadding(0, 0, 0, UiKit.dp(this, 6));
        btnRew10 = UiKit.makePillButton(this, "Mundur 10 Detik", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> seekRelative(-10_000));
        btnFwd10 = UiKit.makePillButton(this, "Maju 10 Detik", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> seekRelative(10_000));
        btnFullscreen = UiKit.makePillButton(this, "Layar Penuh", UiKit.ACCENT_OFFICE, Color.WHITE, v -> toggleFullscreen());
        addEqualRowButtons(rowSeek, btnRew10, btnFwd10, btnFullscreen);
        controlsContainer.addView(rowSeek);

        // Baris 3: Mode Putar | Acak Daftar
        LinearLayout rowModes = new LinearLayout(this);
        rowModes.setOrientation(LinearLayout.HORIZONTAL);
        rowModes.setPadding(0, 0, 0, UiKit.dp(this, 6));
        btnPlayMode = UiKit.makePillButton(this, "Mode: Berurutan", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> showPlayModeChooser());
        btnShuffle = UiKit.makePillButton(this, "Acak: Nonaktif", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> {
            shuffleEnabled = !shuffleEnabled;
            MediaPlayerService.setShuffleEnabled(shuffleEnabled);
            updateModeButtonsUi();
            OfficeUtils.announce(btnShuffle, shuffleEnabled ? "Acak daftar aktif" : "Acak daftar nonaktif");
        });
        addEqualRowButtons(rowModes, btnPlayMode, btnShuffle);
        controlsContainer.addView(rowModes);

        // Baris 4: Kecepatan | Timer Tidur
        LinearLayout rowExtra = new LinearLayout(this);
        rowExtra.setOrientation(LinearLayout.HORIZONTAL);
        rowExtra.setPadding(0, 0, 0, UiKit.dp(this, 6));
        btnSpeed = UiKit.makePillButton(this, "Kecepatan: 1.0x", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> showSpeedChooser());
        btnSleep = UiKit.makePillButton(this, "Timer Tidur: Nonaktif", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), v -> showSleepTimerChooser());
        addEqualRowButtons(rowExtra, btnSpeed, btnSleep);
        controlsContainer.addView(rowExtra);

        // Baris 5: Daftar Putar | Putar di Latar (Layar Mati)
        LinearLayout rowBottom = new LinearLayout(this);
        rowBottom.setOrientation(LinearLayout.HORIZONTAL);
        btnPlaylist = UiKit.makePillButton(this, "Daftar Putar (0)", UiKit.ACCENT_KB, Color.WHITE, v -> showPlaylistDialog());
        btnBgPlay = UiKit.makePillButton(this, "Putar di Latar", UiKit.ACCENT_AI_ALT, Color.WHITE, v -> moveToBackgroundService());
        addEqualRowButtons(rowBottom, btnPlaylist, btnBgPlay);
        controlsContainer.addView(rowBottom);

        ctrlScroll.addView(controlsContainer);
        rootLayout.addView(ctrlScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(rootLayout);
        initExoPlayer();
        updateModeButtonsUi();
    }

    private void addEqualRowButtons(LinearLayout row, Button... btns) {
        for (int i = 0; i < btns.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < btns.length - 1) lp.rightMargin = UiKit.dp(this, 6);
            btns[i].setTextSize(12);
            row.addView(btns[i], lp);
        }
    }

    private void initExoPlayer() {
        if (exoPlayer != null) return;
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        exoPlayer = new ExoPlayer.Builder(this)
                .setAudioAttributes(aa, true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        exoPlayer.setVideoSurfaceView(surfaceView);
        exoPlayer.setPlaybackSpeed(speed);
        exoPlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_READY) {
                    long dur = exoPlayer.getDuration();
                    if (dur != C.TIME_UNSET && dur > 0) seekBar.setMax((int) dur);
                    if (pendingSeekMs > 0) {
                        exoPlayer.seekTo(pendingSeekMs);
                        pendingSeekMs = 0;
                    }
                    tvStageHint.setVisibility(currentHasVideo ? View.GONE : View.VISIBLE);
                    if (!currentHasVideo && currentIndex < playlist.size()) {
                        tvStageHint.setText("Memutar Audio: " + playlist.get(currentIndex).title);
                    }
                    tvStatus.setText(exoPlayer.isPlaying() ? "Sedang diputar" : "Siap diputar");
                    btnPlayPause.setText(exoPlayer.isPlaying() ? "Jeda" : "Putar");
                } else if (playbackState == Player.STATE_BUFFERING) {
                    tvStatus.setText("Memuat media...");
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackCompleted();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                btnPlayPause.setText(isPlaying ? "Jeda" : "Putar");
                if (isPlaying) tvStatus.setText("Sedang diputar");
            }

            @Override
            public void onVideoSizeChanged(@NonNull VideoSize videoSize) {
                currentHasVideo = videoSize.width > 0 && videoSize.height > 0;
                if (currentHasVideo) {
                    tvStageHint.setVisibility(View.GONE);
                    adjustSurfaceAspect(videoSize.width, videoSize.height);
                }
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                if (!triedFfmpegFallback && currentIndex >= 0 && currentIndex < playlist.size()) {
                    triedFfmpegFallback = true;
                    runFfmpegRemuxFallback(playlist.get(currentIndex));
                    return;
                }
                tvStageHint.setVisibility(View.VISIBLE);
                tvStageHint.setText("Gagal memutar berkas ini: " + error.getMessage());
                tvStatus.setText("Gagal memutar media");
            }
        });
    }

    private void adjustSurfaceAspect(final int vw, final int vh) {
        if (vw <= 0 || vh <= 0 || videoStage == null || surfaceView == null) return;
        videoStage.post(() -> {
            int sw = videoStage.getWidth();
            int sh = videoStage.getHeight();
            if (sw <= 0 || sh <= 0) return;
            float videoRatio = (float) vw / (float) vh;
            float stageRatio = (float) sw / (float) sh;
            int targetW = sw;
            int targetH = sh;
            if (videoRatio > stageRatio) {
                targetH = Math.round(sw / videoRatio);
            } else {
                targetW = Math.round(sh * videoRatio);
            }
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER);
            surfaceView.setLayoutParams(lp);
        });
    }

    private void loadFromIntent(Intent it) {
        if (it == null) return;
        if (it.getBooleanExtra(EXTRA_FROM_SERVICE, false) && MediaPlayerService.isActive()) {
            pullStateFromServiceAndResume();
            return;
        }
        ArrayList<String> paths = it.getStringArrayListExtra(EXTRA_MEDIA_PATHS);
        String singlePath = it.getStringExtra(EXTRA_MEDIA_PATH);
        Uri dataUri = it.getData();

        if (paths != null && !paths.isEmpty()) {
            playlist.clear();
            for (String p : paths) {
                MediaDownloaderEngine.MediaItem mi = makeItemFromPathOrUri(p);
                if (mi != null) playlist.add(mi);
            }
            currentIndex = Math.max(0, Math.min(it.getIntExtra(EXTRA_MEDIA_INDEX, 0), Math.max(0, playlist.size() - 1)));
            playCurrentTrack();
            return;
        }

        String target = !TextUtils.isEmpty(singlePath) ? singlePath : (dataUri != null ? dataUri.toString() : null);
        if (!TextUtils.isEmpty(target)) {
            if (MediaPlayerService.isActive()) MediaPlayerService.stopForUiHandoff();
            buildFolderPlaylistFromTarget(target);
            playCurrentTrack();
            return;
        }

        if (MediaPlayerService.isActive()) {
            pullStateFromServiceAndResume();
        }
    }

    private void buildFolderPlaylistFromTarget(String target) {
        playlist.clear();
        currentIndex = 0;
        File f = target.startsWith("/") ? new File(target) : (target.startsWith("file://") ? new File(Uri.parse(target).getPath()) : null);
        if (f != null && f.exists() && f.isFile() && f.getParentFile() != null) {
            File[] siblings = f.getParentFile().listFiles();
            if (siblings != null) {
                List<File> mediaFiles = new ArrayList<>();
                boolean targetIsVid = isVideoFileName(f.getName());
                for (File sib : siblings) {
                    if (!sib.isFile()) continue;
                    String nm = sib.getName().toLowerCase(Locale.ROOT);
                    if ((targetIsVid && isVideoFileName(nm)) || (!targetIsVid && isAudioFileName(nm))
                            || isVideoFileName(nm) || isAudioFileName(nm)) {
                        mediaFiles.add(sib);
                    }
                }
                Collections.sort(mediaFiles, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (int i = 0; i < mediaFiles.size(); i++) {
                    File mf = mediaFiles.get(i);
                    MediaDownloaderEngine.MediaItem mi = makeItemFromPathOrUri(mf.getAbsolutePath());
                    if (mi != null) {
                        if (mf.getAbsolutePath().equals(f.getAbsolutePath())) currentIndex = playlist.size();
                        playlist.add(mi);
                    }
                }
            }
        }
        if (playlist.isEmpty()) {
            MediaDownloaderEngine.MediaItem mi = makeItemFromPathOrUri(target);
            if (mi != null) playlist.add(mi);
        }
    }

    private MediaDownloaderEngine.MediaItem makeItemFromPathOrUri(String pathOrUri) {
        if (TextUtils.isEmpty(pathOrUri)) return null;
        MediaDownloaderEngine.MediaItem item = new MediaDownloaderEngine.MediaItem();
        item.webpageUrl = pathOrUri;
        if (pathOrUri.startsWith("/")) {
            File f = new File(pathOrUri);
            item.title = f.getName();
            item.sourceKind = isVideoFileName(f.getName()) ? "Video Lokal" : "Audio Lokal";
        } else {
            Uri u = Uri.parse(pathOrUri);
            String last = u.getLastPathSegment();
            item.title = !TextUtils.isEmpty(last) ? last : "Berkas Media";
            item.sourceKind = isVideoFileName(item.title) ? "Video" : "Audio";
        }
        return item;
    }

    private void playCurrentTrack() {
        if (playlist.isEmpty() || currentIndex < 0 || currentIndex >= playlist.size()) return;
        if (MediaPlayerService.isActive()) MediaPlayerService.stopForUiHandoff();
        loadSeq.incrementAndGet();
        triedFfmpegFallback = false;
        MediaDownloaderEngine.MediaItem cur = playlist.get(currentIndex);
        currentHasVideo = isVideoFileName(cur.title) || isVideoFileName(cur.webpageUrl);

        tvTitle.setText(cur.title);
        tvStatus.setText("Memuat (" + (currentIndex + 1) + "/" + playlist.size() + ")...");
        btnPlaylist.setText("Daftar Putar (" + playlist.size() + ")");
        tvStageHint.setVisibility(View.VISIBLE);
        tvStageHint.setText(currentHasVideo ? "Memuat video: " + cur.title : "Memutar Audio: " + cur.title);
        seekBar.setProgress(0);
        tvTime.setText("0:00 / 0:00");

        Uri uri = cur.webpageUrl.startsWith("/") ? Uri.fromFile(new File(cur.webpageUrl)) : Uri.parse(cur.webpageUrl);
        if (exoPlayer != null) {
            exoPlayer.stop();
            exoPlayer.setMediaItem(MediaItem.fromUri(uri));
            exoPlayer.setPlaybackSpeed(speed);
            exoPlayer.prepare();
            exoPlayer.play();
        }
        OfficeUtils.announce(tvTitle, "Memutar " + cur.title);
    }

    private void runFfmpegRemuxFallback(final MediaDownloaderEngine.MediaItem cur) {
        final long mySeq = loadSeq.get();
        final boolean isVid = isVideoFileName(cur.title) || isVideoFileName(cur.webpageUrl);
        tvStatus.setText("Menyiapkan format via FFmpeg 8.1...");
        tvStageHint.setVisibility(View.VISIBLE);
        tvStageHint.setText("Menyesuaikan format berkas dengan FFmpeg 8.1...");

        bgExec.submit(() -> {
            try {
                File cacheDir = new File(getCacheDir(), "media_remux_cache");
                if (!cacheDir.exists()) cacheDir.mkdirs();
                String ext = isVid ? ".mp4" : ".m4a";
                File outFile = new File(cacheDir, "uni_" + Math.abs(cur.webpageUrl.hashCode()) + ext);
                if (!outFile.exists() || outFile.length() < 4096L) {
                    String inPath = cur.webpageUrl.startsWith("file://")
                            ? Uri.parse(cur.webpageUrl).getPath() : cur.webpageUrl;
                    String cmd = isVid
                            ? ("-y -i \"" + inPath + "\" -c:v libx264 -preset ultrafast -c:a aac -movflags +faststart \"" + outFile.getAbsolutePath() + "\"")
                            : ("-y -i \"" + inPath + "\" -vn -c:a aac -b:a 192k \"" + outFile.getAbsolutePath() + "\"");
                    FFmpegSession sess = FFmpegKit.execute(cmd);
                    if (!ReturnCode.isSuccess(sess.getReturnCode()) || !outFile.exists()) {
                        throw new IllegalStateException("FFmpeg gagal membaca format berkas.");
                    }
                }
                handler.post(() -> {
                    if (loadSeq.get() != mySeq || isFinishing() || exoPlayer == null) return;
                    exoPlayer.stop();
                    exoPlayer.setMediaItem(MediaItem.fromUri(Uri.fromFile(outFile)));
                    exoPlayer.setPlaybackSpeed(speed);
                    exoPlayer.prepare();
                    exoPlayer.play();
                });
            } catch (Throwable err) {
                handler.post(() -> {
                    if (loadSeq.get() != mySeq || isFinishing()) return;
                    tvStatus.setText("Gagal memutar berkas: " + err.getMessage());
                    tvStageHint.setText("Berkas tidak dapat diputar: " + err.getMessage());
                });
            }
        });
    }

    private void handleTrackCompleted() {
        if (playlist.isEmpty()) return;
        if (playMode == MediaPlayerService.PLAY_MODE_REPEAT_ONE) {
            if (exoPlayer != null) {
                exoPlayer.seekTo(0);
                exoPlayer.play();
            }
            return;
        }
        if (playMode == MediaPlayerService.PLAY_MODE_SINGLE_STOP) {
            btnPlayPause.setText("Putar");
            tvStatus.setText("Selesai memutar satu berkas.");
            return;
        }
        if (shuffleEnabled && playlist.size() > 1) {
            int next = rnd.nextInt(playlist.size());
            if (next == currentIndex) next = (next + 1) % playlist.size();
            currentIndex = next;
            playCurrentTrack();
            return;
        }
        if (currentIndex + 1 < playlist.size()) {
            currentIndex++;
            playCurrentTrack();
        } else if (playMode == MediaPlayerService.PLAY_MODE_REPEAT_ALL) {
            currentIndex = 0;
            playCurrentTrack();
        } else {
            btnPlayPause.setText("Putar");
            tvStatus.setText("Daftar putar selesai.");
        }
    }

    private void stepTrack(int delta) {
        if (playlist.isEmpty()) return;
        if (shuffleEnabled && playlist.size() > 1) {
            int next = rnd.nextInt(playlist.size());
            if (next == currentIndex) next = (next + 1) % playlist.size();
            currentIndex = next;
        } else {
            int next = currentIndex + delta;
            if (next < 0) {
                if (playMode == MediaPlayerService.PLAY_MODE_REPEAT_ALL) next = playlist.size() - 1;
                else {
                    Toast.makeText(this, "Sudah berada di awal daftar.", Toast.LENGTH_SHORT).show();
                    return;
                }
            } else if (next >= playlist.size()) {
                if (playMode == MediaPlayerService.PLAY_MODE_REPEAT_ALL) next = 0;
                else {
                    Toast.makeText(this, "Sudah berada di akhir daftar.", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            currentIndex = next;
        }
        pendingSeekMs = 0;
        playCurrentTrack();
    }

    private void togglePlayPause() {
        if (exoPlayer == null) return;
        if (playlist.isEmpty()) {
            openMediaPicker();
            return;
        }
        if (exoPlayer.isPlaying()) {
            exoPlayer.pause();
            tvStatus.setText("Dijeda");
        } else {
            if (exoPlayer.getPlaybackState() == Player.STATE_ENDED) exoPlayer.seekTo(0);
            exoPlayer.play();
        }
    }

    private void seekRelative(int deltaMs) {
        if (exoPlayer == null) return;
        long dur = exoPlayer.getDuration();
        long cur = exoPlayer.getCurrentPosition();
        long target = Math.max(0L, cur + deltaMs);
        if (dur != C.TIME_UNSET && dur > 0) target = Math.min(dur, target);
        exoPlayer.seekTo(target);
    }

    private void toggleFullscreen() {
        isFullscreen = !isFullscreen;
        if (isFullscreen) {
            topHeader.setVisibility(View.GONE);
            btnFullscreen.setText("Layar Normal");
            videoStage.setLayoutParams(stageFullLp);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        } else {
            topHeader.setVisibility(View.VISIBLE);
            btnFullscreen.setText("Layar Penuh");
            videoStage.setLayoutParams(stageNormalLp);
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }
    }

    private void moveToBackgroundService() {
        if (playlist.isEmpty()) {
            Toast.makeText(this, "Pilih berkas audio atau video terlebih dahulu.", Toast.LENGTH_SHORT).show();
            return;
        }
        int pos = exoPlayer != null ? (int) Math.max(0L, exoPlayer.getCurrentPosition()) : 0;
        handedOffToService = true;
        if (exoPlayer != null) exoPlayer.pause();
        syncSettingsToService();
        MediaPlayerService.startAudioPlayback(this, playlist, currentIndex, pos, playMode);
        Toast.makeText(this, "Pemutaran dipindahkan ke latar belakang. Layar aman dimatikan.", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void syncSettingsToService() {
        MediaPlayerService.setShuffleEnabled(shuffleEnabled);
        MediaPlayerService.setPlaybackSpeed(speed);
    }

    private void pullStateFromServiceAndResume() {
        if (!MediaPlayerService.isActive()) return;
        List<MediaDownloaderEngine.MediaItem> svcList = MediaPlayerService.getPlaylistSnapshot();
        if (!svcList.isEmpty()) {
            playlist.clear();
            playlist.addAll(svcList);
        }
        currentIndex = Math.max(0, Math.min(MediaPlayerService.getCurrentIndex(), Math.max(0, playlist.size() - 1)));
        playMode = MediaPlayerService.getPlayMode();
        shuffleEnabled = MediaPlayerService.isShuffleEnabled();
        speed = MediaPlayerService.getPlaybackSpeed();
        pendingSeekMs = MediaPlayerService.getCurrentPositionMs();
        boolean wasPlaying = MediaPlayerService.isPlaying() || MediaPlayerService.isLoading();
        MediaPlayerService.stopForUiHandoff();
        updateModeButtonsUi();
        if (!playlist.isEmpty() && wasPlaying) {
            playCurrentTrack();
        }
    }

    private void showPlayModeChooser() {
        final String[] labels = {
                "Berurutan (Auto-Next)",
                "Ulangi Semua (Berulang Terus)",
                "Ulangi Satu Lagu",
                "Putar Satu Saja (Berhenti)"
        };
        final int[] vals = {
                MediaPlayerService.PLAY_MODE_AUTO_NEXT,
                MediaPlayerService.PLAY_MODE_REPEAT_ALL,
                MediaPlayerService.PLAY_MODE_REPEAT_ONE,
                MediaPlayerService.PLAY_MODE_SINGLE_STOP
        };
        UiKit.dialog(this, prefs)
                .setTitle("Pilih Mode Putar")
                .setItems(labels, (d, w) -> {
                    playMode = vals[w];
                    MediaPlayerService.setPlayMode(playMode);
                    updateModeButtonsUi();
                    OfficeUtils.announce(btnPlayMode, "Mode putar: " + labels[w]);
                })
                .show();
    }

    private void showSpeedChooser() {
        final String[] labels = {"0.5x (Lambat)", "0.75x", "1.0x (Normal)", "1.25x", "1.5x", "2.0x (Cepat)"};
        final float[] vals = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        UiKit.dialog(this, prefs)
                .setTitle("Kecepatan Putar")
                .setItems(labels, (d, w) -> {
                    speed = vals[w];
                    if (exoPlayer != null) exoPlayer.setPlaybackSpeed(speed);
                    MediaPlayerService.setPlaybackSpeed(speed);
                    updateModeButtonsUi();
                })
                .show();
    }

    private void showSleepTimerChooser() {
        final String[] labels = {"Nonaktif", "15 Menit", "30 Menit", "45 Menit", "60 Menit"};
        final int[] mins = {0, 15, 30, 45, 60};
        UiKit.dialog(this, prefs)
                .setTitle("Timer Tidur (Berhenti Otomatis)")
                .setItems(labels, (d, w) -> {
                    MediaPlayerService.setSleepTimerMinutes(mins[w]);
                    updateModeButtonsUi();
                    if (mins[w] > 0) {
                        Toast.makeText(this, "Timer tidur disetel " + mins[w] + " menit.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showPlaylistDialog() {
        if (playlist.isEmpty()) {
            openMediaPicker();
            return;
        }
        String[] items = new String[playlist.size()];
        for (int i = 0; i < playlist.size(); i++) {
            items[i] = (i + 1) + ". " + playlist.get(i).title + (i == currentIndex ? " (Aktif)" : "");
        }
        UiKit.dialog(this, prefs)
                .setTitle("Daftar Putar (" + playlist.size() + " berkas)")
                .setItems(items, (d, w) -> {
                    currentIndex = w;
                    pendingSeekMs = 0;
                    playCurrentTrack();
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private void updateModeButtonsUi() {
        btnPlayMode.setText("Mode: " + MediaPlayerService.getPlayModeLabel(playMode));
        btnShuffle.setText(shuffleEnabled ? "Acak: Aktif" : "Acak: Nonaktif");
        btnSpeed.setText("Kecepatan: " + speed + "x");
        int sleepMin = MediaPlayerService.getSleepTimerRemainingMinutes();
        btnSleep.setText(sleepMin > 0 ? ("Timer Tidur: " + sleepMin + " Menit") : "Timer Tidur: Nonaktif");
        btnPlaylist.setText("Daftar Putar (" + playlist.size() + ")");
    }

    private void updateProgressUi() {
        if (exoPlayer == null || userSeeking) return;
        try {
            long pos = Math.max(0L, exoPlayer.getCurrentPosition());
            long dur = exoPlayer.getDuration();
            if (dur == C.TIME_UNSET || dur < 0) dur = 0L;
            if (dur > 0) seekBar.setMax((int) dur);
            seekBar.setProgress((int) pos);
            tvTime.setText(MediaDownloaderEngine.formatDuration(pos / 1000L)
                    + " / " + MediaDownloaderEngine.formatDuration(dur / 1000L));
        } catch (Throwable ignored) {}
    }

    private void openMediaPicker() {
        Intent i = new Intent(this, FileManagerActivity.class);
        i.putExtra(FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_PICK_FILE);
        i.putExtra(FileManagerActivity.EXTRA_FILTER, "media");
        i.putExtra(FileManagerActivity.EXTRA_TITLE, "Pilih Video atau Musik");
        startActivityForResult(i, REQ_PICK_MEDIA);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_MEDIA && resultCode == RESULT_OK && data != null) {
            String path = data.getStringExtra("selected_path");
            if (TextUtils.isEmpty(path) && data.getData() != null) path = data.getData().toString();
            if (!TextUtils.isEmpty(path)) {
                buildFolderPlaylistFromTarget(path);
                playCurrentTrack();
            }
        }
    }

    public static boolean isVideoFileName(String name) {
        if (name == null) return false;
        String l = name.toLowerCase(Locale.ROOT);
        return l.endsWith(".mp4") || l.endsWith(".mkv") || l.endsWith(".avi") || l.endsWith(".flv")
                || l.endsWith(".webm") || l.endsWith(".mov") || l.endsWith(".3gp") || l.endsWith(".ts")
                || l.endsWith(".m4v") || l.endsWith(".wmv") || l.endsWith(".mpg") || l.endsWith(".mpeg");
    }

    public static boolean isAudioFileName(String name) {
        if (name == null) return false;
        String l = name.toLowerCase(Locale.ROOT);
        return l.endsWith(".mp3") || l.endsWith(".opus") || l.endsWith(".wav") || l.endsWith(".flac")
                || l.endsWith(".m4a") || l.endsWith(".ogg") || l.endsWith(".aac") || l.endsWith(".amr")
                || l.endsWith(".wma") || l.endsWith(".ac3");
    }
}
