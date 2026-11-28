package com.annas;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class JaringanAPI {

    public interface AudioCallback {
        void onSuccess(String text);
        void onError(String errorMsg);
    }

    public static void kirimAudioKeGrokSTT(final Context ctx, final SharedPreferences prefs, final String audioPath, final String key, final AudioCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File f = new File(audioPath);
                    if (!f.exists() || f.length() < 100) {
                        cb.onError("File audio tidak valid");
                        return;
                    }

                    boolean wantFormat = prefs.getBoolean("grok_stt_format", true);
                    boolean wantFiller = prefs.getBoolean("grok_stt_filler", false);
                    boolean wantDiarize = prefs.getBoolean("grok_stt_diarize", false);
                    boolean wantMulti = prefs.getBoolean("grok_stt_multichannel", false);
                    String vadVal = prefs.getString("grok_stt_vad", "");
                    String keyterms = prefs.getString("grok_stt_keyterm", "");
                    String micLang = prefs.getString("bahasa_mikrofon", prefs.getString("lang_src", "Otomatis"));

                    StringBuilder headStr = new StringBuilder();
                    String boundary = "VoiceAIBoundary" + System.currentTimeMillis() + (int)(Math.random() * 9000 + 1000);

                    headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"format\"\r\n\r\n").append(wantFormat ? "true" : "false").append("\r\n");
                    headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"filler_words\"\r\n\r\n").append(wantFiller ? "true" : "false").append("\r\n");
                    headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"diarize\"\r\n\r\n").append(wantDiarize ? "true" : "false").append("\r\n");
                    headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"multichannel\"\r\n\r\n").append(wantMulti ? "true" : "false").append("\r\n");
                    
                    String langCode = getLangCode(micLang);
                    if (langCode != null) {
                        headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"language\"\r\n\r\n")
                               .append(langCode).append("\r\n");
                    }
                    if (!vadVal.isEmpty() && !vadVal.equals("Default")) {
                        headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"vad_threshold\"\r\n\r\n").append(vadVal).append("\r\n");
                    }
                    if (!keyterms.isEmpty() && !keyterms.equals("Kosong")) {
                        String[] terms = keyterms.split("[,;]+");
                        for (String term : terms) {
                            String trimmed = term.trim();
                            if (!trimmed.isEmpty()) {
                                headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"keyterm\"\r\n\r\n").append(trimmed).append("\r\n");
                            }
                        }
                    }

                    // FILE MUST BE LAST
                    String ext = ".m4a";
                    String mime = "audio/mp4";
                    if (audioPath.endsWith(".webm")) { ext = ".webm"; mime = "audio/webm"; }
                    else if (audioPath.endsWith(".amr")) { ext = ".amr"; mime = "audio/amr"; }
                    else if (audioPath.endsWith(".ogg")) { ext = ".ogg"; mime = "audio/ogg"; }
                    else if (audioPath.endsWith(".mp3")) { ext = ".mp3"; mime = "audio/mpeg"; }
                    else if (audioPath.endsWith(".wav")) { ext = ".wav"; mime = "audio/wav"; }

                    headStr.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio").append(ext).append("\"\r\nContent-Type: ").append(mime).append("\r\n\r\n");
                    String tailStr = "\r\n--" + boundary + "--\r\n";

                    long lastLen = -1;
                    int stableCount = 0;
                    int maxWait = 0; // Prevent infinite loop
                    while (stableCount < 5 && maxWait < 15) {
                        long curLen = f.length();
                        if (curLen == lastLen) {
                            stableCount++;
                        } else {
                            stableCount = 0;
                            lastLen = curLen;
                        }
                        try { Thread.sleep(200); } catch (Exception e) {}
                        maxWait++;
                    }

                    byte[] headBytes = headStr.toString().getBytes("UTF-8");
                    byte[] tailBytes = tailStr.getBytes("UTF-8");
                    long totalLength = headBytes.length + f.length() + tailBytes.length;

                    URL url = new URL("https://api.x.ai/v1/stt");
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(60000);
                    conn.setDoInput(true);
                    conn.setDoOutput(true);
                    conn.setUseCaches(false);
                    conn.setFixedLengthStreamingMode(totalLength);
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("Authorization", "Bearer " + key);
                    conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

                    DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
                    dos.write(headBytes);

                    FileInputStream fis = new FileInputStream(f);
                    byte[] buffer = new byte[65536];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        dos.write(buffer, 0, bytesRead);
                        dos.flush();
                    }
                    fis.close();
                    dos.write(tailBytes);
                    dos.flush();
                    dos.close();

                    int responseCode = conn.getResponseCode();
                    java.io.InputStream stream = (responseCode >= 200 && responseCode < 300)
                            ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (stream != null) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        br.close();
                    }
                    try { conn.disconnect(); } catch (Throwable ignored) {}

                    if (responseCode >= 200 && responseCode < 300) {
                        JSONObject json = new JSONObject(sb.toString());
                        StringBuilder finalText = new StringBuilder();
                        
                        if (json.has("channels")) {
                            JSONArray channels = json.getJSONArray("channels");
                            for (int i = 0; i < channels.length(); i++) {
                                JSONObject ch = channels.getJSONObject(i);
                                String chTxt = ch.optString("text", "");
                                if (!chTxt.isEmpty()) {
                                    if (finalText.length() > 0) finalText.append("\n\n");
                                    finalText.append("[Channel ").append(ch.optInt("index", i)).append("]: ").append(chTxt);
                                }
                            }
                        }
                        
                        if (finalText.length() > 0 && !finalText.toString().trim().isEmpty()) {
                            cb.onSuccess(finalText.toString().trim());
                            return;
                        }

                        if (json.has("words")) {
                            JSONArray words = json.getJSONArray("words");
                            boolean hasSpeaker = false;
                            for (int i = 0; i < words.length(); i++) {
                                if (words.getJSONObject(i).has("speaker")) { hasSpeaker = true; break; }
                            }
                            
                            if (hasSpeaker && words.length() > 0) {
                                String curSpk = null;
                                for (int i = 0; i < words.length(); i++) {
                                    JSONObject w = words.getJSONObject(i);
                                    String spk = w.has("speaker") ? w.getString("speaker") : null;
                                    String wordTxt = w.optString("text", w.optString("word", ""));
                                    if (spk != null && !spk.equals(curSpk)) {
                                        if (finalText.length() > 0) finalText.append("\n\n");
                                        finalText.append("[Pembicara ").append(spk).append("]: ");
                                        curSpk = spk;
                                    }
                                    if (!wordTxt.isEmpty()) finalText.append(wordTxt).append(" ");
                                }
                            } else {
                                for (int i = 0; i < words.length(); i++) {
                                    String wordTxt = words.getJSONObject(i).optString("text", words.getJSONObject(i).optString("word", ""));
                                    if (!wordTxt.isEmpty()) finalText.append(wordTxt).append(" ");
                                }
                            }
                        }

                        String ft = json.optString("text", json.optString("transcript", ""));
                        if (finalText.length() == 0) finalText.append(ft);

                        if (finalText.length() > 0 && !finalText.toString().trim().isEmpty()) {
                            cb.onSuccess(finalText.toString().trim());
                        } else {
                            cb.onError("Teks kosong dari server Grok STT.");
                        }
                    } else {
                        cb.onError("HTTP " + responseCode + ": " + sb.toString());
                    }
                } catch (Exception e) {
                    cb.onError("Error Grok STT: " + e.getMessage());
                }
            }
        }).start();
    }

    public static void kirimAudioKeWhisper(final Context ctx, final String audioPath, final String model, final String key, final String apiUrl, final AudioCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File f = new File(audioPath);
                    if (!f.exists() || f.length() < 100) {
                        cb.onError("File audio tidak valid");
                        return;
                    }

                    String boundary = "VoiceAIBoundary" + System.currentTimeMillis();
                    String lineEnd = "\r\n";
                    String twoHyphens = "--";

                    URL url = new URL(apiUrl);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(60000);
                    conn.setDoInput(true);
                    conn.setDoOutput(true);
                    conn.setUseCaches(false);
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
                    conn.setRequestProperty("Accept", "application/json");
                    conn.setRequestProperty("Authorization", "Bearer " + key);
                    conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

                    DataOutputStream dos = new DataOutputStream(conn.getOutputStream());

                    addFormField(dos, boundary, "model", model);
                    addFormField(dos, boundary, "temperature", "0");
                    addFormField(dos, boundary, "response_format", "verbose_json");
                    SharedPreferences prefs = ctx.getSharedPreferences("VoiceInput_Settings", Context.MODE_PRIVATE);
                    String micLang = prefs.getString("bahasa_mikrofon", prefs.getString("lang_src", "Otomatis"));
                    String langCode = getLangCode(micLang);
                    if (langCode != null) {
                        addFormField(dos, boundary, "language", langCode);
                    }

                    dos.writeBytes(twoHyphens + boundary + lineEnd);
                    dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"audio.m4a\"" + lineEnd);
                    dos.writeBytes("Content-Type: audio/mp4" + lineEnd);
                    dos.writeBytes(lineEnd);

                    FileInputStream fis = new FileInputStream(f);
                    byte[] buffer = new byte[65536];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        dos.write(buffer, 0, bytesRead);
                    }
                    fis.close();
                    dos.writeBytes(lineEnd);
                    dos.writeBytes(twoHyphens + boundary + twoHyphens + lineEnd);
                    dos.flush();
                    dos.close();

                    int responseCode = conn.getResponseCode();
                    java.io.InputStream stream = (responseCode >= 200 && responseCode < 300)
                            ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (stream != null) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        br.close();
                    }
                    try { conn.disconnect(); } catch (Throwable ignored) {}

                    if (responseCode >= 200 && responseCode < 300) {
                        JSONObject json = new JSONObject(sb.toString());
                        String text = json.optString("text", json.optString("transcript", ""));
                        if (!text.isEmpty()) {
                            cb.onSuccess(text);
                        } else {
                            cb.onError("Teks kosong dari server.");
                        }
                    } else {
                        cb.onError("HTTP " + responseCode + ": " + sb.toString());
                    }

                } catch (Exception e) {
                    cb.onError("Error Whisper: " + e.getMessage());
                }
            }
        }).start();
    }

    private static void addFormField(DataOutputStream dos, String boundary, String name, String value) throws Exception {
        dos.writeBytes("--" + boundary + "\r\n");
        dos.writeBytes("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
        dos.writeBytes(value + "\r\n");
    }

    public static String getLangCode(String lang) {
        if (lang == null || lang.equalsIgnoreCase("Otomatis") || lang.equalsIgnoreCase("auto")) return null;
        if (lang.contains("Inggris") || lang.toLowerCase().contains("en")) return "en";
        if (lang.contains("Indonesia") || lang.toLowerCase().contains("id")) return "id";
        if (lang.contains("Arab") || lang.toLowerCase().contains("ar")) return "ar";
        if (lang.contains("Jepang") || lang.toLowerCase().contains("ja")) return "ja";
        if (lang.contains("Korea") || lang.toLowerCase().contains("ko")) return "ko";
        if (lang.contains("Jerman") || lang.toLowerCase().contains("de")) return "de";
        if (lang.contains("Prancis") || lang.toLowerCase().contains("fr")) return "fr";
        return null;
    }

    /** Membungkus PCM 16-bit mono menjadi berkas RIFF/WAVE agar kompatibel dengan DeepSeek ASR. */
    public static void writePcmToWav(File pcmFile, File wavFile, int sampleRate) throws Exception {
        if (pcmFile == null || !pcmFile.exists() || pcmFile.length() == 0) {
            throw new Exception("Berkas PCM kosong");
        }
        long pcmLen = pcmFile.length();
        long totalDataLen = pcmLen + 36L;
        int channels = 1;
        int bitsPerSample = 16;
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;

        byte[] header = new byte[44];
        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        header[4] = (byte) (totalDataLen & 0xff);
        header[5] = (byte) ((totalDataLen >> 8) & 0xff);
        header[6] = (byte) ((totalDataLen >> 16) & 0xff);
        header[7] = (byte) ((totalDataLen >> 24) & 0xff);
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0;
        header[20] = 1; header[21] = 0;
        header[22] = (byte) channels; header[23] = 0;
        header[24] = (byte) (sampleRate & 0xff);
        header[25] = (byte) ((sampleRate >> 8) & 0xff);
        header[26] = (byte) ((sampleRate >> 16) & 0xff);
        header[27] = (byte) ((sampleRate >> 24) & 0xff);
        header[28] = (byte) (byteRate & 0xff);
        header[29] = (byte) ((byteRate >> 8) & 0xff);
        header[30] = (byte) ((byteRate >> 16) & 0xff);
        header[31] = (byte) ((byteRate >> 24) & 0xff);
        header[32] = (byte) blockAlign; header[33] = 0;
        header[34] = (byte) bitsPerSample; header[35] = 0;
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';
        header[40] = (byte) (pcmLen & 0xff);
        header[41] = (byte) ((pcmLen >> 8) & 0xff);
        header[42] = (byte) ((pcmLen >> 16) & 0xff);
        header[43] = (byte) ((pcmLen >> 24) & 0xff);

        try (FileInputStream fis = new FileInputStream(pcmFile);
             FileOutputStream fos = new FileOutputStream(wavFile)) {
            fos.write(header, 0, 44);
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        }
    }

    /** Mengirim WAV PCM 16-bit ke endpoint DeepSeek ASR (maks 8 MiB / 120 detik). */
    public static String kirimAudioKeDeepSeekASR(String wavPath, String key) throws Exception {
        File f = new File(wavPath);
        if (!f.exists() || f.length() < 44) {
            throw new Exception("File audio WAV tidak valid");
        }
        if (f.length() > 8L * 1024L * 1024L) {
            throw new Exception("Ukuran audio DeepSeek melebihi batas 8 MiB (maks 120 detik)");
        }

        String boundary = "----AnasDeepSeekASR" + System.currentTimeMillis();
        URL url = new URL("https://api.deepseek.com/v1/tools/asr");
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(90000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Authorization", "Bearer " + key);
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        try (DataOutputStream dos = new DataOutputStream(conn.getOutputStream());
             FileInputStream fis = new FileInputStream(f)) {
            dos.writeBytes("--" + boundary + "\r\n");
            dos.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n");
            dos.writeBytes("Content-Type: audio/wav\r\n\r\n");
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                dos.write(buf, 0, n);
            }
            dos.writeBytes("\r\n--" + boundary + "--\r\n");
            dos.flush();
        }

        int code = conn.getResponseCode();
        BufferedReader br = new BufferedReader(new InputStreamReader(
                code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream(),
                StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();

        String resp = sb.toString();
        if (code >= 200 && code < 300) {
            JSONObject obj = new JSONObject(resp);
            return obj.optString("text", "").trim();
        }
        String errMsg = resp;
        try {
            JSONObject errObj = new JSONObject(resp);
            if (errObj.has("error")) {
                errMsg = errObj.getJSONObject("error").optString("message", resp);
            } else if (errObj.has("message")) {
                errMsg = errObj.optString("message", resp);
            }
        } catch (Throwable ignored) {}
        throw new Exception("DeepSeek ASR (" + code + "): " + errMsg);
    }
}
