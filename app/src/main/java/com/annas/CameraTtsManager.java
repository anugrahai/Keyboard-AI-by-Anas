package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Build;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pengelola TTS Khusus Panduan Kamera Selfie & Deskripsi Gambar Tunanetra.
 * - Terpisah dari TTS Keyboard Braille agar pengguna bisa memilih suara berbeda dari Damayanti.
 * - Muncul otomatis sekali saat pertama membuka kamera, dan dapat dibuka kapan saja lewat menu Setelan.
 */
public final class CameraTtsManager {

    public static final String PREF_SETUP_DONE = "camera_tts_setup_done";
    public static final String PREF_USE_BRAILLE = "camera_tts_use_braille";
    public static final String PREF_ENGINE = "camera_tts_engine";
    public static final String PREF_VOICE_NAME = "camera_tts_voice_name";
    public static final String PREF_RATE = "camera_tts_rate";
    public static final String PREF_PITCH = "camera_tts_pitch";

    public interface ReadyListener {
        void onReady();
    }

    private final Context context;
    private final SharedPreferences prefs;
    private TextToSpeech tts;
    private boolean initialized = false;
    private ReadyListener readyListener;
    private volatile boolean speaking = false;
    private volatile long speakStartMs = 0L;
    private volatile long lastDoneMs = 0L;

    public CameraTtsManager(Context ctx, SharedPreferences prefs, ReadyListener listener) {
        this.context = ctx.getApplicationContext();
        this.prefs = prefs;
        this.readyListener = listener;
        initTts();
    }

    public void initTts() {
        shutdown();
        initialized = false;
        boolean followBraille = prefs != null && prefs.getBoolean(PREF_USE_BRAILLE, false);
        final String engineKey = followBraille ? "braille_tts_engine" : PREF_ENGINE;
        final String voiceKey = followBraille ? "braille_tts_voice_name" : PREF_VOICE_NAME;
        final String rateKey = followBraille ? "braille_tts_rate" : PREF_RATE;
        final String pitchKey = followBraille ? "braille_tts_pitch" : PREF_PITCH;

        String engine = prefs != null ? prefs.getString(engineKey, null) : null;
        TextToSpeech.OnInitListener listener = status -> {
            if (status == TextToSpeech.SUCCESS && tts != null) {
                initialized = true;
                try {
                    int res = tts.setLanguage(new Locale("id", "ID"));
                    if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.getDefault());
                    }
                } catch (Throwable ignored) {}
                try {
                    if (Build.VERSION.SDK_INT >= 21) {
                        tts.setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build());
                    }
                } catch (Throwable ignored) {}
                try {
                    float rate = prefs != null ? prefs.getFloat(rateKey, 1.05f) : 1.05f;
                    tts.setSpeechRate(rate);
                } catch (Throwable ignored) {}
                try {
                    float pitch = prefs != null ? prefs.getFloat(pitchKey, 1.0f) : 1.0f;
                    tts.setPitch(pitch);
                } catch (Throwable ignored) {}
                try {
                    String vName = prefs != null ? prefs.getString(voiceKey, "") : "";
                    if (Build.VERSION.SDK_INT >= 21 && !TextUtils.isEmpty(vName) && tts.getVoices() != null) {
                        for (Voice v : tts.getVoices()) {
                            if (v != null && vName.equals(v.getName())) {
                                tts.setVoice(v);
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) {}
                try {
                    if (Build.VERSION.SDK_INT >= 15) {
                        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override
                            public void onStart(String utteranceId) {
                                speaking = true;
                                speakStartMs = System.currentTimeMillis();
                            }

                            @Override
                            public void onDone(String utteranceId) {
                                speaking = false;
                                lastDoneMs = System.currentTimeMillis();
                            }

                            @Override
                            public void onError(String utteranceId) {
                                speaking = false;
                                lastDoneMs = System.currentTimeMillis();
                            }
                        });
                    }
                } catch (Throwable ignored) {}
                if (readyListener != null) readyListener.onReady();
            }
        };

        try {
            if (!TextUtils.isEmpty(engine)) {
                tts = new TextToSpeech(context, listener, engine);
            } else {
                tts = new TextToSpeech(context, listener);
            }
        } catch (Throwable t) {
            try { tts = new TextToSpeech(context, listener); } catch (Throwable ignored) {}
        }
    }

    public boolean isSpeaking() {
        if (!speaking) return false;
        // Pengaman bila engine TTS lupa memanggil onDone (> 6.5 detik)
        if ((System.currentTimeMillis() - speakStartMs) > 6500L) {
            speaking = false;
            lastDoneMs = System.currentTimeMillis();
            return false;
        }
        return true;
    }

    public long getLastDoneMs() {
        return lastDoneMs;
    }

    public void speak(String text, boolean flush) {
        if (tts == null || !initialized || TextUtils.isEmpty(text)) return;
        try {
            int q = flush ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
            speaking = true;
            speakStartMs = System.currentTimeMillis();
            if (Build.VERSION.SDK_INT >= 21) {
                tts.speak(text, q, null, "cam_tts_" + System.currentTimeMillis());
            } else {
                tts.speak(text, q, null);
            }
        } catch (Throwable ignored) {
            speaking = false;
        }
    }

    public void stop() {
        speaking = false;
        lastDoneMs = System.currentTimeMillis();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
        }
    }

    public void shutdown() {
        speaking = false;
        lastDoneMs = System.currentTimeMillis();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
            try { tts.shutdown(); } catch (Throwable ignored) {}
            tts = null;
        }
        initialized = false;
    }

    public List<TextToSpeech.EngineInfo> getEngines() {
        return tts != null ? tts.getEngines() : new ArrayList<>();
    }

    public List<Voice> getAvailableVoices() {
        List<Voice> out = new ArrayList<>();
        if (tts != null && Build.VERSION.SDK_INT >= 21) {
            try {
                if (tts.getVoices() != null) {
                    for (Voice v : tts.getVoices()) {
                        if (v != null && !v.isNetworkConnectionRequired()) out.add(v);
                    }
                    if (out.isEmpty()) out.addAll(tts.getVoices());
                }
            } catch (Throwable ignored) {}
        }
        return out;
    }

    /** Dialog Setup TTS Khusus Kamera & Gambar (muncul sekali di awal atau lewat Setelan). */
    public static void showSetupDialog(final Activity act, final SharedPreferences prefs,
                                       final CameraTtsManager activeMgr, final Runnable onSaved) {
        if (act == null || act.isFinishing()) return;
        final CameraTtsManager mgr = activeMgr != null
                ? activeMgr : new CameraTtsManager(act, prefs, null);
        final boolean ownsMgr = (activeMgr == null);

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(act, 14);
        box.setPadding(p, UiKit.dp(act, 10), p, UiKit.dp(act, 10));

        TextView desc = new TextView(act);
        desc.setText("Atur suara pemandu untuk Kamera Selfie Tunanetra dan pembacaan deskripsi gambar. Setelan ini terpisah dari suara Braille agar Anda bebas mengganti suara.");
        desc.setTextColor(UiKit.textMuted(prefs));
        desc.setTextSize(13);
        desc.setPadding(0, 0, 0, UiKit.dp(act, 10));
        box.addView(desc);

        final Switch swFollowBraille = new Switch(act);
        swFollowBraille.setText("Samakan dengan TTS Braille");
        swFollowBraille.setChecked(prefs.getBoolean(PREF_USE_BRAILLE, false));
        swFollowBraille.setTextColor(UiKit.textPrimary(prefs));
        swFollowBraille.setPadding(0, 0, 0, UiKit.dp(act, 8));
        box.addView(swFollowBraille);

        final Button btnEngine = UiKit.makePillButton(act, "Mesin TTS: Bawaan Sistem", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), null);
        final Button btnVoice = UiKit.makePillButton(act, "Suara TTS: Otomatis", UiKit.surfaceAlt(prefs), UiKit.textPrimary(prefs), null);

        final Runnable refreshLabels = () -> {
            boolean fb = swFollowBraille.isChecked();
            btnEngine.setEnabled(!fb);
            btnVoice.setEnabled(!fb);
            String curEng = prefs.getString(PREF_ENGINE, "");
            btnEngine.setText("Mesin TTS: " + (TextUtils.isEmpty(curEng) ? "Bawaan Sistem" : curEng));
            String curV = prefs.getString(PREF_VOICE_NAME, "");
            btnVoice.setText("Suara TTS: " + (TextUtils.isEmpty(curV) ? "Otomatis Indonesia" : curV));
        };
        refreshLabels.run();

        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-1, -2);
        bLp.bottomMargin = UiKit.dp(act, 6);
        box.addView(btnEngine, bLp);
        box.addView(btnVoice, bLp);

        final TextView lblRate = new TextView(act);
        float curRate = prefs.getFloat(PREF_RATE, 1.05f);
        lblRate.setText("Kecepatan Bicara: " + String.format(Locale.US, "%.2fx", curRate));
        lblRate.setTextColor(UiKit.textPrimary(prefs));
        box.addView(lblRate);

        SeekBar sbRate = new SeekBar(act);
        sbRate.setMax(23); // 0.20 .. 2.50 step 0.10
        sbRate.setProgress(Math.max(0, Math.min(23, Math.round((curRate - 0.2f) * 10f))));
        sbRate.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float r = 0.2f + (progress * 0.1f);
                lblRate.setText("Kecepatan Bicara: " + String.format(Locale.US, "%.2fx", r));
                prefs.edit().putFloat(PREF_RATE, r).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { mgr.initTts(); }
        });
        box.addView(sbRate);

        final TextView lblPitch = new TextView(act);
        float curPitch = prefs.getFloat(PREF_PITCH, 1.0f);
        lblPitch.setText("Nada Suara: " + String.format(Locale.US, "%.2fx", curPitch));
        lblPitch.setTextColor(UiKit.textPrimary(prefs));
        lblPitch.setPadding(0, UiKit.dp(act, 6), 0, 0);
        box.addView(lblPitch);

        SeekBar sbPitch = new SeekBar(act);
        sbPitch.setMax(15);
        sbPitch.setProgress(Math.max(0, Math.min(15, Math.round((curPitch - 0.5f) * 10f))));
        sbPitch.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float pt = 0.5f + (progress * 0.1f);
                lblPitch.setText("Nada Suara: " + String.format(Locale.US, "%.2fx", pt));
                prefs.edit().putFloat(PREF_PITCH, pt).apply();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) { mgr.initTts(); }
        });
        box.addView(sbPitch);

        swFollowBraille.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.edit().putBoolean(PREF_USE_BRAILLE, isChecked).apply();
            refreshLabels.run();
            mgr.initTts();
        });

        btnEngine.setOnClickListener(v -> {
            List<TextToSpeech.EngineInfo> engines = mgr.getEngines();
            if (engines.isEmpty()) {
                Toast.makeText(act, "Mesin TTS sedang disiapkan, coba sebentar lagi.", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] names = new String[engines.size()];
            for (int i = 0; i < engines.size(); i++) names[i] = engines.get(i).label + " (" + engines.get(i).name + ")";
            UiKit.dialog(act, prefs)
                    .setTitle("Pilih Mesin TTS Kamera")
                    .setItems(names, (d, w) -> {
                        prefs.edit().putString(PREF_ENGINE, engines.get(w).name).remove(PREF_VOICE_NAME).apply();
                        refreshLabels.run();
                        mgr.initTts();
                    })
                    .show();
        });

        btnVoice.setOnClickListener(v -> {
            List<Voice> voices = mgr.getAvailableVoices();
            if (voices.isEmpty()) {
                Toast.makeText(act, "Daftar suara belum tersedia di mesin ini.", Toast.LENGTH_SHORT).show();
                return;
            }
            String[] vNames = new String[voices.size()];
            for (int i = 0; i < voices.size(); i++) {
                Voice vc = voices.get(i);
                vNames[i] = vc.getLocale().getDisplayName() + " - " + vc.getName();
            }
            UiKit.dialog(act, prefs)
                    .setTitle("Pilih Suara TTS Kamera")
                    .setItems(vNames, (d, w) -> {
                        prefs.edit().putString(PREF_VOICE_NAME, voices.get(w).getName()).apply();
                        refreshLabels.run();
                        mgr.initTts();
                    })
                    .show();
        });

        AlertDialog dlg = UiKit.dialog(act, prefs)
                .setTitle("Pengaturan TTS Kamera dan Gambar")
                .setView(box)
                .setNeutralButton("Tes Suara", null)
                .setPositiveButton("Simpan", (d, w) -> {
                    prefs.edit().putBoolean(PREF_SETUP_DONE, true).apply();
                    mgr.initTts();
                    if (ownsMgr) mgr.shutdown();
                    if (onSaved != null) onSaved.run();
                })
                .setNegativeButton("Tutup", (d, w) -> {
                    prefs.edit().putBoolean(PREF_SETUP_DONE, true).apply();
                    if (ownsMgr) mgr.shutdown();
                })
                .create();
        dlg.setOnShowListener(d -> {
            Button testBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (testBtn != null) {
                testBtn.setOnClickListener(v -> mgr.speak("Halo, ini suara pemandu kamera tunanetra. Geser sedikit ke kiri, tahan, posisi sudah lurus.", true));
            }
        });
        dlg.show();
    }
}
