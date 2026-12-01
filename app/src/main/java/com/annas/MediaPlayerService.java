package com.annas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.text.TextUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Foreground Service Pemutar Audio Latar Belakang / Layar Mati (YouTube & Multi-Platform).
 * - Saat layar dimatikan, video dihentikan dan stream audio M4A/MP3 dilanjutkan otomatis di service ini.
 * - Mendukung mode Putar: Auto-Next (putar seluruh daftar real-time), Ulangi 1 Lagu, & 1 Lagu Saja.
 * - Dilengkapi MediaSession, WakeLock, dan kontrol notifikasi (Prev / Play-Pause / Next / Stop).
 */
public class MediaPlayerService extends Service {

    public static final int PLAY_MODE_AUTO_NEXT = 0;
    public static final int PLAY_MODE_REPEAT_ONE = 1;
    public static final int PLAY_MODE_SINGLE_STOP = 2;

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

    private static volatile MediaPlayerService activeInstance = null;
    private static volatile int currentIndex = 0;
    private static volatile int playMode = PLAY_MODE_AUTO_NEXT;
    private static volatile int pendingSeekMs = 0;
    private static volatile boolean isActiveFlag = false;
    private static volatile boolean isLoadingFlag = false;
    private static volatile boolean isPlayingFlag = false;
    private static volatile int cachedDurationMs = 0;
    private static volatile int cachedPositionMs = 0;
    private static volatile String statusMessage = "";

    private MediaPlayer mediaPlayer;
    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicLong trackSeq = new AtomicLong(0L);
    private boolean prepared = false;

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            pauseInternal(false);
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            if (mediaPlayer != null && prepared && !isPlayingFlag) {
                try {
                    mediaPlayer.setVolume(1.0f, 1.0f);
                    mediaPlayer.start();
                    isPlayingFlag = true;
                    updateMediaSessionState();
                    refreshNotification();
                    notifyListeners();
                } catch (Throwable ignored) {}
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (mediaPlayer != null && prepared) {
                try { mediaPlayer.setVolume(0.25f, 0.25f); } catch (Throwable ignored) {}
            }
        }
    };

    // =========================================================================
    // API STATIS UNTUK ACTIVITY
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
            inst.stopSelfCleanly();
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
        if (inst != null) inst.refreshNotification();
        notifyListeners();
    }

    public static int getPlayMode() { return playMode; }
    public static boolean isActive() { return isActiveFlag; }
    public static boolean isPlaying() { return isPlayingFlag; }
    public static boolean isLoading() { return isLoadingFlag; }
    public static int getCurrentIndex() { return currentIndex; }
    public static String getStatusMessage() { return statusMessage; }

    public static int getCurrentPositionMs() {
        MediaPlayerService inst = activeInstance;
        if (inst != null && inst.mediaPlayer != null && inst.prepared) {
            try {
                cachedPositionMs = Math.max(0, inst.mediaPlayer.getCurrentPosition());
            } catch (Throwable ignored) {}
        }
        return cachedPositionMs;
    }

    public static int getDurationMs() {
        MediaPlayerService inst = activeInstance;
        if (inst != null && inst.mediaPlayer != null && inst.prepared) {
            try {
                cachedDurationMs = Math.max(0, inst.mediaPlayer.getDuration());
            } catch (Throwable ignored) {}
        }
        return cachedDurationMs;
    }

    public static void seekTo(int ms) {
        MediaPlayerService inst = activeInstance;
        if (inst != null && inst.mediaPlayer != null && inst.prepared) {
            try {
                inst.mediaPlayer.seekTo(Math.max(0, ms));
                cachedPositionMs = Math.max(0, ms);
                inst.updateMediaSessionState();
            } catch (Throwable ignored) {}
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
        if (mode == PLAY_MODE_REPEAT_ONE) return "🔂 Ulangi 1 Lagu";
        if (mode == PLAY_MODE_SINGLE_STOP) return "1️⃣ 1 Lagu Saja";
        return "🔁 Auto-Next";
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
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }
        startForegroundCompat(buildNotification());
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
        releaseMediaPlayer();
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
        releaseMediaPlayer();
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
    // PEMUTARAN AUDIO STREAM
    // =========================================================================

    private void loadAndPlayCurrent(final int seekMs) {
        final MediaDownloaderEngine.MediaItem item = getCurrentItem();
        if (item == null || TextUtils.isEmpty(item.webpageUrl)) {
            stopSelfCleanly();
            return;
        }
        final long mySeq = trackSeq.incrementAndGet();
        releaseMediaPlayer();
        prepared = false;
        isActiveFlag = true;
        isLoadingFlag = true;
        isPlayingFlag = false;
        cachedPositionMs = Math.max(0, seekMs);
        cachedDurationMs = 0;
        statusMessage = "Memuat audio: " + item.title;
        acquireWakeLock();
        updateMediaSessionMetadata(item);
        updateMediaSessionState();
        refreshNotification();
        notifyListeners();

        // Prewarm lagu berikutnya (audio-only) agar auto-next tetap cepat saat layar mati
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
                    startMediaPlayerWithStream(item, pr, seekMs, mySeq);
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
                    if (playMode == PLAY_MODE_AUTO_NEXT) {
                        stepTrack(1);
                    }
                });
            }
        });
    }

    private void startMediaPlayerWithStream(final MediaDownloaderEngine.MediaItem item,
                                            final MediaDownloaderEngine.PreviewResult pr,
                                            final int seekMs, final long mySeq) {
        try {
            releaseMediaPlayer();
            requestAudioFocus();
            final MediaPlayer mp = new MediaPlayer();
            mediaPlayer = mp;
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA).build());
            if (pr.url.startsWith("http://127.0.0.1:") || TextUtils.isEmpty(pr.userAgent)) {
                mp.setDataSource(getApplicationContext(), Uri.parse(pr.url));
            } else {
                Map<String, String> h = new HashMap<>();
                h.put("User-Agent", pr.userAgent);
                mp.setDataSource(getApplicationContext(), Uri.parse(pr.url), h);
            }
            mp.setOnPreparedListener(m -> {
                if (trackSeq.get() != mySeq || mediaPlayer != m) return;
                prepared = true;
                isLoadingFlag = false;
                cachedDurationMs = Math.max(1, m.getDuration());
                if (seekMs > 0 && seekMs < cachedDurationMs) {
                    try { m.seekTo(seekMs); } catch (Throwable ignored) {}
                }
                m.start();
                isPlayingFlag = true;
                statusMessage = "Memutar (Layar Mati Aman): " + item.title;
                updateMediaSessionMetadata(item);
                updateMediaSessionState();
                refreshNotification();
                notifyListeners();
            });
            mp.setOnCompletionListener(m -> {
                if (trackSeq.get() != mySeq) return;
                if (playMode == PLAY_MODE_REPEAT_ONE) {
                    try {
                        m.seekTo(0);
                        m.start();
                        isPlayingFlag = true;
                        updateMediaSessionState();
                        notifyListeners();
                    } catch (Throwable ignored) {
                        loadAndPlayCurrent(0);
                    }
                } else if (playMode == PLAY_MODE_AUTO_NEXT) {
                    int total;
                    synchronized (LOCK) { total = sharedPlaylist.size(); }
                    if (currentIndex + 1 < total) {
                        currentIndex++;
                        loadAndPlayCurrent(0);
                    } else {
                        isPlayingFlag = false;
                        cachedPositionMs = 0;
                        statusMessage = "Daftar putar selesai.";
                        updateMediaSessionState();
                        refreshNotification();
                        notifyListeners();
                    }
                } else {
                    isPlayingFlag = false;
                    cachedPositionMs = 0;
                    statusMessage = "Selesai: " + item.title;
                    updateMediaSessionState();
                    refreshNotification();
                    notifyListeners();
                }
            });
            mp.setOnErrorListener((m, what, extra) -> {
                if (trackSeq.get() != mySeq) return true;
                isLoadingFlag = false;
                isPlayingFlag = false;
                statusMessage = "Stream error (" + what + "/" + extra + ")";
                updateMediaSessionState();
                refreshNotification();
                notifyListeners();
                return true;
            });
            mp.prepareAsync();
        } catch (Throwable t) {
            isLoadingFlag = false;
            isPlayingFlag = false;
            statusMessage = "Gagal memutar audio: " + t.getMessage();
            refreshNotification();
            notifyListeners();
        }
    }

    private void toggleInternal() {
        if (mediaPlayer != null && prepared) {
            if (isPlayingFlag) {
                pauseInternal(true);
            } else {
                requestAudioFocus();
                acquireWakeLock();
                try {
                    mediaPlayer.start();
                    isPlayingFlag = true;
                    MediaDownloaderEngine.MediaItem cur = getCurrentItem();
                    statusMessage = "Memutar: " + (cur != null ? cur.title : "");
                    updateMediaSessionState();
                    refreshNotification();
                    notifyListeners();
                } catch (Throwable ignored) {}
            }
        } else if (isActiveFlag && !isLoadingFlag) {
            loadAndPlayCurrent(cachedPositionMs);
        }
    }

    private void pauseInternal(boolean releaseLock) {
        if (mediaPlayer != null && prepared) {
            try {
                cachedPositionMs = Math.max(0, mediaPlayer.getCurrentPosition());
                if (mediaPlayer.isPlaying()) mediaPlayer.pause();
            } catch (Throwable ignored) {}
        }
        isPlayingFlag = false;
        statusMessage = "Dijeda";
        if (releaseLock) releaseWakeLock();
        updateMediaSessionState();
        refreshNotification();
        notifyListeners();
    }

    private void stepTrack(int delta) {
        int nextIdx;
        synchronized (LOCK) {
            if (sharedPlaylist.isEmpty()) return;
            nextIdx = currentIndex + delta;
            if (nextIdx < 0 || nextIdx >= sharedPlaylist.size()) return;
            currentIndex = nextIdx;
        }
        loadAndPlayCurrent(0);
    }

    private void releaseMediaPlayer() {
        prepared = false;
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) {}
            try { mediaPlayer.release(); } catch (Throwable ignored) {}
            mediaPlayer = null;
        }
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(3 * 60 * 60 * 1000L);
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
                            .setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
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
    // MEDIASESSION & NOTIFIKASI LOCKSCREEN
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
                    .setState(state, getCurrentPositionMs(), isPlayingFlag ? 1.0f : 0f)
                    .build();
            mediaSession.setPlaybackState(ps);
        } catch (Throwable ignored) {}
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Pemutar Musik & Audio Latar", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Kontrol pemutar musik YouTube/Media saat layar mati");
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
        String title = cur != null ? cur.title : "Pemutar Musik";
        int total;
        synchronized (LOCK) { total = sharedPlaylist.size(); }
        String sub = (total > 1 ? ("Lagu " + (currentIndex + 1) + "/" + total + " • ") : "")
                + getPlayModeLabel(playMode)
                + (isLoadingFlag ? " • Memuat..." : (isPlayingFlag ? " • Diputar" : " • Jeda"));

        Intent openIt = new Intent(this, MediaDownloaderActivity.class);
        openIt.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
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
