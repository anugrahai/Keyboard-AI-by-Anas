package com.annas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

import com.arthenica.ffmpegkit.FFmpegKit;
import com.arthenica.ffmpegkit.FFmpegSession;
import com.arthenica.ffmpegkit.ReturnCode;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Foreground Service Pemutar Audio Universal (Media3 ExoPlayer + Fallback FFmpeg 8.1).
 * - Mendukung berkas lokal (MP3, OPUS, WAV, FLAC, OGG, M4A, AAC, MKV/MP4/AVI audio) dan stream YouTube.
 * - Mendukung mode putar lengkap: Auto-Next, Ulangi Semua, Ulangi Satu Lagu, Putar Satu Saja, Acak, Kecepatan, & Timer Tidur.
 * - Seluruh label notifikasi menggunakan teks biasa tanpa emoji agar bersih di pembaca layar.
 */
public class MediaPlayerService extends Service {

    public static final int PLAY_MODE_AUTO_NEXT = 0;
    public static final int PLAY_MODE_REPEAT_ONE = 1;
    public static final int PLAY_MODE_SINGLE_STOP = 2;
    public static final int PLAY_MODE_REPEAT_ALL = 3;

    private static final String ACTION_START = "com.annas.player.ACTION_START";
    private static final String ACTION_TOGGLE = "com.annas.player.ACTION_TOGGLE";
    private static final String ACTION_NEXT = "com.annas.player.ACTION_NEXT";
    private static final String ACTION_PREV = "com.annas.player.ACTION_PREV";
    private static final String ACTION_STOP = "com.annas.player.ACTION_STOP";

    private static final String CHANNEL_ID = "media_playback_ch_v1";
    private static final int NOTIF_ID = 3602;

    public interface StateListener {
        void onPlayerStateChanged();
    }

    private static final Object LOCK = new Object();
    private static final List<MediaDownloaderEngine.MediaItem> sharedPlaylist = new ArrayList<>();
    private static final Set<StateListener> listeners = new HashSet<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Random shuffleRandom = new Random();

    private static volatile MediaPlayerService activeInstance = null;
    private static volatile int currentIndex = 0;
    private static volatile int playMode = PLAY_MODE_AUTO_NEXT;
    private static volatile boolean shuffleEnabled = false;
    private static volatile float playbackSpeed = 1.0f;
    private static volatile long sleepStopAtMs = 0L;
    private static volatile int pendingSeekMs = 0;
    private static volatile boolean isActiveFlag = false;
    private static volatile boolean isLoadingFlag = false;
    private static volatile boolean isPlayingFlag = false;
    private static volatile int cachedDurationMs = 0;
    private static volatile int cachedPositionMs = 0;
    private static volatile String statusMessage = "";

    private ExoPlayer exoPlayer;
    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicLong trackSeq = new AtomicLong(0L);
    private boolean triedFfmpegFallback = false;

    private final Runnable sleepCheckRunnable = new Runnable() {
        @Override public void run() {
            if (sleepStopAtMs > 0L && System.currentTimeMillis() >= sleepStopAtMs) {
                sleepStopAtMs = 0L;
                pauseInternal(true);
                statusMessage = "Dijeda otomatis oleh Timer Tidur.";
                notifyListeners();
                return;
            }
            if (isActiveFlag && sleepStopAtMs > 0L) {
                mainHandler.postDelayed(this, 1000L);
            }
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            pauseInternal(false);
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            mainHandler.post(() -> {
                if (exoPlayer != null && !isPlayingFlag) {
                    exoPlayer.setVolume(1.0f);
                    exoPlayer.play();
                }
            });
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            mainHandler.post(() -> {
                if (exoPlayer != null) exoPlayer.setVolume(0.25f);
            });
        }
    };

    // =========================================================================
    // API STATIS UNTUK ACTIVITY & LAYAR LAIN
    // =========================================================================

    public static void addListener(StateListener l) {
        if (l == null) return;
        synchronized (LOCK) { listeners.add(l); }
    }

    public static void removeListener(StateListener l) {
        if (l == null) return;
        synchronized (LOCK) { listeners.remove(l); }
    }

    public static void startAudioPlayback(Context ctx, List<MediaDownloaderEngine.MediaItem> list,
                                          int index, int seekMs, int mode) {
        if (ctx == null || list == null || list.isEmpty()) return;
        synchronized (LOCK) {
            sharedPlaylist.clear();
            sharedPlaylist.addAll(list);
            currentIndex = Math.max(0, Math.min(index, sharedPlaylist.size() - 1));
            pendingSeekMs = Math.max(0, seekMs);
            playMode = mode;
            isActiveFlag = true;
            isLoadingFlag = true;
            statusMessage = "Menyiapkan audio latar...";
        }
        notifyListeners();
        Intent it = new Intent(ctx.getApplicationContext(), MediaPlayerService.class);
        it.setAction(ACTION_START);
        startServiceCompat(ctx.getApplicationContext(), it);
    }

    public static void togglePlayPause(Context ctx) {
        if (ctx == null) return;
        Intent it = new Intent(ctx.getApplicationContext(), MediaPlayerService.class);
        it.setAction(ACTION_TOGGLE);
        startServiceCompat(ctx.getApplicationContext(), it);
    }

    public static void nextTrack(Context ctx) {
        if (ctx == null) return;
        Intent it = new Intent(ctx.getApplicationContext(), MediaPlayerService.class);
        it.setAction(ACTION_NEXT);
        startServiceCompat(ctx.getApplicationContext(), it);
    }

    public static void prevTrack(Context ctx) {
        if (ctx == null) return;
        Intent it = new Intent(ctx.getApplicationContext(), MediaPlayerService.class);
        it.setAction(ACTION_PREV);
        startServiceCompat(ctx.getApplicationContext(), it);
    }

    public static void stopForUiHandoff() {
        MediaPlayerService inst = activeInstance;
        if (inst != null) {
            mainHandler.post(inst::stopSelfCleanly);
        } else {
            resetStaticState();
        }
    }

    public static void stopServicePlayback(Context ctx) {
        if (ctx != null) {
            try {
                ctx.getApplicationContext().stopService(new Intent(ctx.getApplicationContext(), MediaPlayerService.class));
            } catch (Throwable ignored) {}
        }
        resetStaticState();
    }

    public static void setPlayMode(int mode) {
        playMode = mode;
        MediaPlayerService inst = activeInstance;
        if (inst != null) mainHandler.post(inst::refreshNotification);
        notifyListeners();
    }

    public static void setShuffleEnabled(boolean enabled) {
        shuffleEnabled = enabled;
        notifyListeners();
    }

    public static boolean isShuffleEnabled() { return shuffleEnabled; }

    public static void setPlaybackSpeed(float speed) {
        playbackSpeed = Math.max(0.5f, Math.min(2.0f, speed));
        MediaPlayerService inst = activeInstance;
        if (inst != null) {
            mainHandler.post(() -> {
                if (inst.exoPlayer != null) inst.exoPlayer.setPlaybackSpeed(playbackSpeed);
            });
        }
        notifyListeners();
    }

    public static float getPlaybackSpeed() { return playbackSpeed; }

    public static void setSleepTimerMinutes(int minutes) {
        if (minutes <= 0) {
            sleepStopAtMs = 0L;
        } else {
            sleepStopAtMs = System.currentTimeMillis() + minutes * 60_000L;
            MediaPlayerService inst = activeInstance;
            if (inst != null) {
                mainHandler.removeCallbacks(inst.sleepCheckRunnable);
                mainHandler.postDelayed(inst.sleepCheckRunnable, 1000L);
            }
        }
        notifyListeners();
    }

    public static int getSleepTimerRemainingMinutes() {
        if (sleepStopAtMs <= 0L) return 0;
        long rem = sleepStopAtMs - System.currentTimeMillis();
        if (rem <= 0L) return 0;
        return (int) ((rem + 59_999L) / 60_000L);
    }

    public static int getPlayMode() { return playMode; }
    public static boolean isActive() { return isActiveFlag; }
    public static boolean isPlaying() { return isPlayingFlag; }
    public static boolean isLoading() { return isLoadingFlag; }
    public static int getCurrentIndex() { return currentIndex; }
    public static String getStatusMessage() { return statusMessage; }

    public static int getCurrentPositionMs() {
        MediaPlayerService inst = activeInstance;
        if (inst != null && Looper.myLooper() == Looper.getMainLooper() && inst.exoPlayer != null) {
            try {
                cachedPositionMs = (int) Math.max(0L, inst.exoPlayer.getCurrentPosition());
            } catch (Throwable ignored) {}
        }
        return cachedPositionMs;
    }

    public static int getDurationMs() {
        MediaPlayerService inst = activeInstance;
        if (inst != null && Looper.myLooper() == Looper.getMainLooper() && inst.exoPlayer != null) {
            try {
                long d = inst.exoPlayer.getDuration();
                if (d != C.TIME_UNSET && d > 0) cachedDurationMs = (int) d;
            } catch (Throwable ignored) {}
        }
        return cachedDurationMs;
    }

    public static void seekTo(int ms) {
        MediaPlayerService inst = activeInstance;
        if (inst != null) {
            mainHandler.post(() -> {
                if (inst.exoPlayer != null) {
                    inst.exoPlayer.seekTo(Math.max(0, ms));
                    cachedPositionMs = Math.max(0, ms);
                    inst.updateMediaSessionState();
                }
            });
        }
    }

    public static MediaDownloaderEngine.MediaItem getCurrentItem() {
        synchronized (LOCK) {
            if (currentIndex >= 0 && currentIndex < sharedPlaylist.size()) {
                return sharedPlaylist.get(currentIndex);
            }
            return null;
        }
    }

    public static List<MediaDownloaderEngine.MediaItem> getPlaylistSnapshot() {
        synchronized (LOCK) { return new ArrayList<>(sharedPlaylist); }
    }

    public static String getPlayModeLabel(int mode) {
        if (mode == PLAY_MODE_REPEAT_ONE) return "Ulangi Satu Lagu";
        if (mode == PLAY_MODE_SINGLE_STOP) return "Putar Satu Saja";
        if (mode == PLAY_MODE_REPEAT_ALL) return "Ulangi Semua";
        return "Berurutan (Auto-Next)";
    }

    private static void startServiceCompat(Context appCtx, Intent it) {
        try {
            if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(it);
            else appCtx.startService(it);
        } catch (Throwable ignored) {}
    }

    private static void resetStaticState() {
        isActiveFlag = false;
        isLoadingFlag = false;
        isPlayingFlag = false;
        cachedDurationMs = 0;
        cachedPositionMs = 0;
        statusMessage = "";
        sleepStopAtMs = 0L;
        notifyListeners();
    }

    private static void notifyListeners() {
        mainHandler.post(() -> {
            List<StateListener> snap;
            synchronized (LOCK) { snap = new ArrayList<>(listeners); }
            for (StateListener l : snap) {
                try { l.onPlayerStateChanged(); } catch (Throwable ignored) {}
            }
        });
    }

    // =========================================================================
    // LIFECYCLE SERVICE
    // =========================================================================

    @Override
    public void onCreate() {
        super.onCreate();
        activeInstance = this;
        ensureNotificationChannel();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmartToolsAI:MediaPlayerWakeLock");
                wakeLock.setReferenceCounted(false);
            }
        } catch (Throwable ignored) {}
        setupMediaSession();
        initExoPlayer();
    }

    private void initExoPlayer() {
        AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build();
        exoPlayer = new ExoPlayer.Builder(this)
                .setAudioAttributes(aa, false)
                .setHandleAudioBecomingNoisy(true)
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build();
        exoPlayer.setPlaybackSpeed(playbackSpeed);
        exoPlayer.addListener(new Player.Listener() {
            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (exoPlayer == null) return;
                long dur = exoPlayer.getDuration();
                if (dur != C.TIME_UNSET && dur > 0) cachedDurationMs = (int) dur;
                cachedPositionMs = (int) Math.max(0L, exoPlayer.getCurrentPosition());

                if (playbackState == Player.STATE_READY) {
                    isLoadingFlag = false;
                    MediaDownloaderEngine.MediaItem cur = getCurrentItem();
                    statusMessage = (exoPlayer.isPlaying() ? "Memutar: " : "Siap: ") + (cur != null ? cur.title : "");
                    if (cur != null) updateMediaSessionMetadata(cur);
                    updateMediaSessionState();
                    refreshNotification();
                    notifyListeners();
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackCompleted();
                } else if (playbackState == Player.STATE_BUFFERING) {
                    isLoadingFlag = true;
                    updateMediaSessionState();
                    notifyListeners();
                }
            }

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                isPlayingFlag = isPlaying;
                if (isPlaying) acquireWakeLock();
                if (exoPlayer != null) {
                    cachedPositionMs = (int) Math.max(0L, exoPlayer.getCurrentPosition());
                }
                updateMediaSessionState();
                refreshNotification();
                notifyListeners();
            }

            @Override
            public void onPlayerError(@NonNull PlaybackException error) {
                final MediaDownloaderEngine.MediaItem cur = getCurrentItem();
                if (cur != null && !triedFfmpegFallback && isLocalPathOrUri(cur.webpageUrl)) {
                    triedFfmpegFallback = true;
                    isLoadingFlag = true;
                    statusMessage = "Mengonversi format audio via FFmpeg...";
                    notifyListeners();
                    runFfmpegAudioFallback(cur);
                    return;
                }
                isLoadingFlag = false;
                isPlayingFlag = false;
                statusMessage = "Gagal memutar: " + error.getMessage();
                updateMediaSessionState();
                refreshNotification();
                notifyListeners();
                if (playMode == PLAY_MODE_AUTO_NEXT || playMode == PLAY_MODE_REPEAT_ALL) {
                    stepTrack(1);
                }
            }
        });
        mainHandler.postDelayed(positionPoller, 500L);
    }

    private final Runnable positionPoller = new Runnable() {
        @Override public void run() {
            if (exoPlayer != null && isActiveFlag) {
                try {
                    cachedPositionMs = (int) Math.max(0L, exoPlayer.getCurrentPosition());
                    long d = exoPlayer.getDuration();
                    if (d != C.TIME_UNSET && d > 0) cachedDurationMs = (int) d;
                } catch (Throwable ignored) {}
                mainHandler.postDelayed(this, 500L);
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }
        startForegroundCompat(buildNotification());
        if (sleepStopAtMs > 0L) {
            mainHandler.removeCallbacks(sleepCheckRunnable);
            mainHandler.postDelayed(sleepCheckRunnable, 1000L);
        }
        if (ACTION_TOGGLE.equals(action)) {
            toggleInternal();
        } else if (ACTION_NEXT.equals(action)) {
            stepTrack(1);
        } else if (ACTION_PREV.equals(action)) {
            stepTrack(-1);
        } else {
            loadAndPlayCurrent(pendingSeekMs);
            pendingSeekMs = 0;
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (activeInstance == this) activeInstance = null;
        trackSeq.incrementAndGet();
        mainHandler.removeCallbacks(positionPoller);
        mainHandler.removeCallbacks(sleepCheckRunnable);
        if (exoPlayer != null) {
            try { exoPlayer.release(); } catch (Throwable ignored) {}
            exoPlayer = null;
        }
        abandonAudioFocus();
        releaseWakeLock();
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); } catch (Throwable ignored) {}
            mediaSession = null;
        }
        executor.shutdownNow();
        resetStaticState();
    }

    private void stopSelfCleanly() {
        trackSeq.incrementAndGet();
        mainHandler.removeCallbacks(positionPoller);
        mainHandler.removeCallbacks(sleepCheckRunnable);
        if (exoPlayer != null) {
            try { exoPlayer.stop(); exoPlayer.clearMediaItems(); } catch (Throwable ignored) {}
        }
        abandonAudioFocus();
        releaseWakeLock();
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
            else stopForeground(true);
        } catch (Throwable ignored) {}
        resetStaticState();
        stopSelf();
    }

    private void startForegroundCompat(Notification notif) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable t) {
            startForeground(NOTIF_ID, notif);
        }
    }

    // =========================================================================
    // PEMUTARAN AUDIO LOKAL & STREAM
    // =========================================================================

    private static boolean isLocalPathOrUri(String pathOrUrl) {
        if (TextUtils.isEmpty(pathOrUrl)) return false;
        return pathOrUrl.startsWith("/") || pathOrUrl.startsWith("file://") || pathOrUrl.startsWith("content://");
    }

    private void loadAndPlayCurrent(final int seekMs) {
        final MediaDownloaderEngine.MediaItem item = getCurrentItem();
        if (item == null || TextUtils.isEmpty(item.webpageUrl)) {
            stopSelfCleanly();
            return;
        }
        final long mySeq = trackSeq.incrementAndGet();
        triedFfmpegFallback = false;
        isActiveFlag = true;
        isLoadingFlag = true;
        isPlayingFlag = false;
        cachedPositionMs = Math.max(0, seekMs);
        cachedDurationMs = 0;
        statusMessage = "Memuat: " + item.title;
        acquireWakeLock();
        updateMediaSessionMetadata(item);
        updateMediaSessionState();
        refreshNotification();
        notifyListeners();

        if (isLocalPathOrUri(item.webpageUrl)) {
            Uri uri = item.webpageUrl.startsWith("/") ? Uri.fromFile(new File(item.webpageUrl)) : Uri.parse(item.webpageUrl);
            playUriInExo(item, uri, seekMs, mySeq);
            return;
        }

        // Prewarm lagu berikutnya bila YouTube
        final MediaDownloaderEngine.MediaItem nextItem;
        synchronized (LOCK) {
            nextItem = (currentIndex + 1 < sharedPlaylist.size()) ? sharedPlaylist.get(currentIndex + 1) : null;
        }
        if (nextItem != null && YouTubeFastBridge.isYouTubeUrlOrSearch(nextItem.webpageUrl)) {
            executor.submit(() -> {
                try {
                    MediaDownloaderEngine.fetchPreviewResult(
                            getApplicationContext(), nextItem.webpageUrl, false, "svc_prewarm_" + mySeq);
                } catch (Throwable ignored) {}
            });
        }

        executor.submit(() -> {
            try {
                MediaDownloaderEngine.PreviewResult pr = MediaDownloaderEngine.fetchPreviewResult(
                        getApplicationContext(), item.webpageUrl, false, "svc_play_" + mySeq);
                if (trackSeq.get() != mySeq) return;
                mainHandler.post(() -> {
                    if (trackSeq.get() != mySeq) return;
                    playUriInExo(item, Uri.parse(pr.url), seekMs, mySeq);
                });
            } catch (Throwable err) {
                if (trackSeq.get() != mySeq) return;
                mainHandler.post(() -> {
                    if (trackSeq.get() != mySeq) return;
                    isLoadingFlag = false;
                    isPlayingFlag = false;
                    statusMessage = "Gagal memuat: " + err.getMessage();
                    refreshNotification();
                    notifyListeners();
                    if (playMode == PLAY_MODE_AUTO_NEXT || playMode == PLAY_MODE_REPEAT_ALL) {
                        stepTrack(1);
                    }
                });
            }
        });
    }

    private void playUriInExo(MediaDownloaderEngine.MediaItem item, Uri uri, int seekMs, long mySeq) {
        if (exoPlayer == null || trackSeq.get() != mySeq) return;
        requestAudioFocus();
        exoPlayer.stop();
        exoPlayer.setMediaItem(MediaItem.fromUri(uri));
        exoPlayer.setPlaybackSpeed(playbackSpeed);
        exoPlayer.prepare();
        if (seekMs > 0) exoPlayer.seekTo(seekMs);
        exoPlayer.play();
        updateMediaSessionMetadata(item);
    }

    private void runFfmpegAudioFallback(final MediaDownloaderEngine.MediaItem cur) {
        final long mySeq = trackSeq.get();
        executor.submit(() -> {
            try {
                File cacheDir = new File(getCacheDir(), "media_remux_cache");
                if (!cacheDir.exists()) cacheDir.mkdirs();
                File outM4a = new File(cacheDir, "svc_" + Math.abs(cur.webpageUrl.hashCode()) + ".m4a");
                if (!outM4a.exists() || outM4a.length() < 4096L) {
                    String inPath = cur.webpageUrl.startsWith("file://")
                            ? Uri.parse(cur.webpageUrl).getPath() : cur.webpageUrl;
                    String cmd = "-y -i \"" + inPath + "\" -vn -c:a aac -b:a 192k \"" + outM4a.getAbsolutePath() + "\"";
                    FFmpegSession sess = FFmpegKit.execute(cmd);
                    if (!ReturnCode.isSuccess(sess.getReturnCode()) || !outM4a.exists()) {
                        throw new IllegalStateException("FFmpeg gagal membaca berkas.");
                    }
                }
                mainHandler.post(() -> {
                    if (trackSeq.get() != mySeq) return;
                    playUriInExo(cur, Uri.fromFile(outM4a), 0, mySeq);
                });
            } catch (Throwable t) {
                mainHandler.post(() -> {
                    if (trackSeq.get() != mySeq) return;
                    isLoadingFlag = false;
                    isPlayingFlag = false;
                    statusMessage = "Format tidak didukung: " + t.getMessage();
                    refreshNotification();
                    notifyListeners();
                });
            }
        });
    }

    private void handleTrackCompleted() {
        if (playMode == PLAY_MODE_REPEAT_ONE) {
            if (exoPlayer != null) {
                exoPlayer.seekTo(0);
                exoPlayer.play();
            }
            return;
        }
        int total;
        synchronized (LOCK) { total = sharedPlaylist.size(); }
        if (total <= 0) return;

        if (playMode == PLAY_MODE_SINGLE_STOP) {
            isPlayingFlag = false;
            cachedPositionMs = 0;
            statusMessage = "Selesai.";
            updateMediaSessionState();
            refreshNotification();
            notifyListeners();
            return;
        }

        if (shuffleEnabled && total > 1) {
            int next = shuffleRandom.nextInt(total);
            if (next == currentIndex) next = (next + 1) % total;
            currentIndex = next;
            loadAndPlayCurrent(0);
            return;
        }

        if (currentIndex + 1 < total) {
            currentIndex++;
            loadAndPlayCurrent(0);
        } else if (playMode == PLAY_MODE_REPEAT_ALL) {
            currentIndex = 0;
            loadAndPlayCurrent(0);
        } else {
            isPlayingFlag = false;
            cachedPositionMs = 0;
            statusMessage = "Daftar putar selesai.";
            updateMediaSessionState();
            refreshNotification();
            notifyListeners();
        }
    }

    private void toggleInternal() {
        if (exoPlayer != null) {
            if (exoPlayer.isPlaying()) {
                pauseInternal(true);
            } else {
                requestAudioFocus();
                acquireWakeLock();
                if (exoPlayer.getPlaybackState() == Player.STATE_ENDED) {
                    exoPlayer.seekTo(0);
                }
                exoPlayer.play();
            }
        } else if (isActiveFlag && !isLoadingFlag) {
            loadAndPlayCurrent(cachedPositionMs);
        }
    }

    private void pauseInternal(boolean releaseLock) {
        mainHandler.post(() -> {
            if (exoPlayer != null) {
                cachedPositionMs = (int) Math.max(0L, exoPlayer.getCurrentPosition());
                if (exoPlayer.isPlaying()) exoPlayer.pause();
            }
            isPlayingFlag = false;
            statusMessage = "Dijeda";
            if (releaseLock) releaseWakeLock();
            updateMediaSessionState();
            refreshNotification();
            notifyListeners();
        });
    }

    private void stepTrack(int delta) {
        synchronized (LOCK) {
            int total = sharedPlaylist.size();
            if (total == 0) return;
            if (shuffleEnabled && total > 1) {
                int next = shuffleRandom.nextInt(total);
                if (next == currentIndex) next = (next + 1) % total;
                currentIndex = next;
            } else {
                int nextIdx = currentIndex + delta;
                if (nextIdx < 0) {
                    if (playMode == PLAY_MODE_REPEAT_ALL) nextIdx = total - 1;
                    else return;
                } else if (nextIdx >= total) {
                    if (playMode == PLAY_MODE_REPEAT_ALL) nextIdx = 0;
                    else return;
                }
                currentIndex = nextIdx;
            }
        }
        loadAndPlayCurrent(0);
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4 * 60 * 60 * 1000L);
            }
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
    }

    private void requestAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (audioFocusRequest == null) {
                    audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
                                    .build())
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                audioManager.requestAudioFocus(audioFocusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Throwable ignored) {}
    }

    private void abandonAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
        } catch (Throwable ignored) {}
    }

    // =========================================================================
    // MEDIASESSION & NOTIFIKASI LOCKSCREEN (TEKS BIASA TANPA EMOJI)
    // =========================================================================

    private void setupMediaSession() {
        try {
            mediaSession = new MediaSession(this, "AnasMediaPlayerSession");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { if (!isPlayingFlag) toggleInternal(); }
                @Override public void onPause() { if (isPlayingFlag) toggleInternal(); }
                @Override public void onSkipToNext() { stepTrack(1); }
                @Override public void onSkipToPrevious() { stepTrack(-1); }
                @Override public void onSeekTo(long pos) { seekTo((int) pos); }
                @Override public void onStop() { stopSelfCleanly(); }
            });
            mediaSession.setActive(true);
        } catch (Throwable ignored) {}
    }

    private void updateMediaSessionMetadata(MediaDownloaderEngine.MediaItem item) {
        if (mediaSession == null || item == null) return;
        try {
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, item.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            TextUtils.isEmpty(item.uploader) ? item.sourceKind : item.uploader);
            if (cachedDurationMs > 0) mb.putLong(MediaMetadata.METADATA_KEY_DURATION, cachedDurationMs);
            mediaSession.setMetadata(mb.build());
        } catch (Throwable ignored) {}
    }

    private void updateMediaSessionState() {
        if (mediaSession == null) return;
        try {
            int state = isLoadingFlag ? PlaybackState.STATE_BUFFERING
                    : (isPlayingFlag ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
            long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_STOP;
            PlaybackState ps = new PlaybackState.Builder()
                    .setActions(actions)
                    .setState(state, cachedPositionMs, isPlayingFlag ? playbackSpeed : 0f)
                    .build();
            mediaSession.setPlaybackState(ps);
        } catch (Throwable ignored) {}
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Pemutar Musik dan Audio Latar", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Kontrol pemutar musik dan audio saat layar mati");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private void refreshNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification());
        } catch (Throwable ignored) {}
    }

    private PendingIntent makeServicePi(String action, int reqCode) {
        Intent it = new Intent(this, MediaPlayerService.class);
        it.setAction(action);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, reqCode, it, flags);
    }

    private Notification buildNotification() {
        MediaDownloaderEngine.MediaItem cur = getCurrentItem();
        String title = cur != null ? cur.title : "Pemutar Media Universal";
        int total;
        synchronized (LOCK) { total = sharedPlaylist.size(); }
        String sub = (total > 1 ? ("Daftar " + (currentIndex + 1) + "/" + total + " - ") : "")
                + getPlayModeLabel(playMode)
                + (shuffleEnabled ? " - Acak" : "")
                + (isLoadingFlag ? " - Memuat" : (isPlayingFlag ? " - Diputar" : " - Dijeda"));

        Class<?> targetAct = (cur != null && isLocalPathOrUri(cur.webpageUrl))
                ? UniversalMediaPlayerActivity.class : MediaDownloaderActivity.class;
        Intent openIt = new Intent(this, targetAct);
        openIt.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        openIt.putExtra("from_service", true);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent contentPi = PendingIntent.getActivity(this, 10, openIt, piFlags);

        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        nb.setContentTitle(title)
                .setContentText(sub)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(contentPi)
                .setOngoing(isPlayingFlag || isLoadingFlag)
                .setOnlyAlertOnce(true);

        nb.addAction(android.R.drawable.ic_media_previous, "Sebelumnya", makeServicePi(ACTION_PREV, 1));
        nb.addAction(isPlayingFlag ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                isPlayingFlag ? "Jeda" : "Putar", makeServicePi(ACTION_TOGGLE, 2));
        nb.addAction(android.R.drawable.ic_media_next, "Berikutnya", makeServicePi(ACTION_NEXT, 3));
        nb.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tutup", makeServicePi(ACTION_STOP, 4));

        if (Build.VERSION.SDK_INT >= 21 && mediaSession != null) {
            Notification.MediaStyle ms = new Notification.MediaStyle()
                    .setMediaSession(mediaSession.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2);
            nb.setStyle(ms);
        }
        return nb.build();
    }
}
