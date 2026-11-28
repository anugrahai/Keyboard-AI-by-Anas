package com.annas;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Mesin AI terpusat untuk seluruh fitur Keyboard AI by Anas.
 * Mendukung multi-provider, deteksi batas output token per model, auto-continue
 * saat kode/teks terpotong batas token, serta sinkronisasi parameter LogicDialogUI.
 */
public final class AiEngine {

    private AiEngine() {}

    public interface TextCallback {
        void onSuccess(String text);
        void onError(String err);
    }

    public static final class AiResponse {
        public final String text;
        public final boolean truncated;
        public final int maxOutputBudget;

        public AiResponse(String text, boolean truncated, int maxOutputBudget) {
            this.text = text == null ? "" : text;
            this.truncated = truncated;
            this.maxOutputBudget = maxOutputBudget;
        }
    }

    public static int estimateTokens(String s) {
        if (s == null || s.isEmpty()) return 0;
        return Math.max(1, (s.length() + 3) / 4);
    }

    public static String getActiveProvider(SharedPreferences prefs) {
        return prefs == null ? "Google Gemini" : prefs.getString("selectedProvider", "Google Gemini");
    }

    public static String getActiveModel(Context ctx, SharedPreferences prefs, String provider) {
        String modelTarget = prefs == null ? "" : prefs.getString("selectedModel", "");
        if ("Copilot External".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || modelTarget.startsWith("gemini")) ? "default" : modelTarget;
        }
        String bonusDef = AuthManager.hasBonusKey(ctx, provider) ? AuthManager.getBonusDefaultModel(ctx, provider) : "";
        if ("Grok (xAI)".equals(provider)) {
            if (modelTarget == null || modelTarget.isEmpty() || modelTarget.startsWith("gemini")) {
                return !bonusDef.isEmpty() ? bonusDef : "grok-3-mini";
            }
            return modelTarget;
        }
        if ("OpenAI".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || modelTarget.startsWith("gemini") || modelTarget.startsWith("grok"))
                    ? (!bonusDef.isEmpty() ? bonusDef : "gpt-4o-mini") : modelTarget;
        }
        if ("Groq (Cepat)".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || modelTarget.startsWith("gemini") || modelTarget.startsWith("grok"))
                    ? (!bonusDef.isEmpty() ? bonusDef : "llama-3.3-70b-versatile") : modelTarget;
        }
        if ("DeepSeek".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || !modelTarget.startsWith("deepseek"))
                    ? (!bonusDef.isEmpty() ? bonusDef : "deepseek-chat") : modelTarget;
        }
        if ("OpenRouter".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || "default".equals(modelTarget))
                    ? (!bonusDef.isEmpty() ? bonusDef : "google/gemini-2.0-flash-001") : modelTarget;
        }
        if ("Cohere".equals(provider)) {
            return (modelTarget == null || modelTarget.isEmpty() || modelTarget.startsWith("gemini") || modelTarget.startsWith("grok"))
                    ? (!bonusDef.isEmpty() ? bonusDef : "command-r-plus") : modelTarget;
        }
        return (modelTarget == null || modelTarget.isEmpty() || !modelTarget.startsWith("gemini"))
                ? (!bonusDef.isEmpty() ? bonusDef : "gemini-2.0-flash") : modelTarget;
    }

    /** Menentukan batas maksimal token output aman sesuai kemampuan model aktif & setelan pengguna. */
    public static int resolveMaxOutputTokens(SharedPreferences prefs, String provider, String model, boolean preferMaxModelLimit) {
        String m = model == null ? "" : model.toLowerCase(Locale.ROOT);
        int modelLimit = 8192;
        if ("Google Gemini".equals(provider)) {
            if (m.contains("2.5") || m.contains("gemini-3") || m.contains("thinking")) {
                modelLimit = 65536;
            } else {
                modelLimit = 8192;
            }
        } else if ("DeepSeek".equals(provider)) {
            modelLimit = m.contains("reasoner") ? 32768 : 8192;
        } else if ("OpenAI".equals(provider)) {
            if (m.contains("gpt-5") || m.contains("o1") || m.contains("o3") || m.contains("o4")) modelLimit = 32768;
            else if (m.contains("gpt-4o") || m.contains("gpt-4.1")) modelLimit = 16384;
            else modelLimit = 4096;
        } else if ("Grok (xAI)".equals(provider)) {
            modelLimit = (m.contains("grok-3") || m.contains("grok-4") || m.contains("code")) ? 16384 : 8192;
        } else if ("Groq (Cepat)".equals(provider)) {
            modelLimit = 8192;
        } else if ("OpenRouter".equals(provider)) {
            modelLimit = 16384;
        } else if ("Cohere".equals(provider)) {
            modelLimit = 4096;
        } else if ("Copilot External".equals(provider)) {
            modelLimit = 16384;
        }

        int userTok = UiKit.readIntPref(prefs, "ai_max_tokens", 0);
        if ("Grok (xAI)".equals(provider)) {
            int grokTok = UiKit.readIntPref(prefs, "grok_max_output", 0);
            if (grokTok > 0) userTok = grokTok;
        }
        if (preferMaxModelLimit) {
            // Untuk coding panjang: gunakan batas optimal model (kecuali user minta lebih tinggi lagi untuk model yang sanggup)
            return userTok > modelLimit ? userTok : modelLimit;
        }
        if (userTok > 0) return Math.min(userTok, Math.max(userTok, modelLimit));
        return modelLimit;
    }

    public static double resolveConfiguredTemperature(SharedPreferences prefs, double fallbackTemp) {
        if (prefs == null) return fallbackTemp;
        String modeStr = UiKit.readStringPref(prefs, "ai_mode_level", "");
        if ("Logis".equalsIgnoreCase(modeStr) || "0".equals(modeStr)) return 0.2;
        if ("Standar".equalsIgnoreCase(modeStr) || "1".equals(modeStr)) return fallbackTemp;
        if ("Kreatif".equalsIgnoreCase(modeStr) || "2".equals(modeStr)) return Math.max(fallbackTemp, 0.85);
        if ("Ekstrim".equalsIgnoreCase(modeStr) || "3".equals(modeStr)) return 1.15;
        return fallbackTemp;
    }

    public static double resolveConfiguredTopP(SharedPreferences prefs) {
        if (prefs == null) return -1;
        float raw = UiKit.readFloatPref(prefs, "ai_top_p", -1f);
        if (raw <= 0f) return -1;
        if (raw > 1.0f && raw <= 100.0f) return raw / 100.0;
        if (raw <= 1.0f) return raw;
        return -1;
    }

    public static String resolveApiKey(Context ctx, SharedPreferences prefs, String provider) {
        if ("Copilot External".equals(provider)) return "FREE";
        String prefKey = "api_key_gemini";
        if ("Grok (xAI)".equals(provider)) prefKey = "api_key_xai";
        else if ("OpenAI".equals(provider)) prefKey = "api_key_openai";
        else if ("Groq (Cepat)".equals(provider)) prefKey = "api_key_groq";
        else if ("DeepSeek".equals(provider)) prefKey = "api_key_deepseek";
        else if ("OpenRouter".equals(provider)) prefKey = "api_key_openrouter";
        else if ("Cohere".equals(provider)) prefKey = "api_key_cohere";
        String personal = prefs == null ? "" : prefs.getString(prefKey, "").trim();
        if (!personal.isEmpty()) return personal;
        return AuthManager.getBonusKey(ctx, provider);
    }

    public static String withUserMemory(SharedPreferences prefs, String systemPrompt) {
        String base = systemPrompt == null ? "" : systemPrompt.trim();
        if (prefs == null) return base;
        StringBuilder sb = new StringBuilder(base);
        if (prefs.getBoolean("ai_cot_enabled", false)) {
            sb.append("\n\n[Aturan Penalaran]: Analisis masalah secara mendalam dan runtut sebelum menulis solusi akhir.");
        }
        if (prefs.getBoolean("ai_memory_enabled", true)) {
            String mem = prefs.getString("ai_user_memory", "").trim();
            if (!mem.isEmpty()) {
                sb.append("\n\n[Profil & Memori Pengguna]:\n").append(mem);
            }
        }
        return sb.toString().trim();
    }

    public static void singlePrompt(Context ctx, SharedPreferences prefs, String systemPrompt,
                                    String userPrompt, TextCallback cb) {
        singlePrompt(ctx, prefs, systemPrompt, userPrompt, 0.4, false, cb);
    }

    public static void singlePrompt(final Context ctx, final SharedPreferences prefs,
                                    final String systemPrompt, final String userPrompt,
                                    final double temperature, final boolean jsonMode,
                                    final TextCallback cb) {
        JSONArray msgs = new JSONArray();
        try {
            msgs.put(new JSONObject().put("role", "user").put("content", userPrompt == null ? "" : userPrompt));
        } catch (Exception ignored) {}
        chat(ctx, prefs, systemPrompt, msgs, temperature, jsonMode, cb);
    }

    public static void chat(final Context ctx, final SharedPreferences prefs,
                            final String systemPrompt, final JSONArray messages,
                            final double temperature, final boolean jsonMode,
                            final TextCallback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        if (!AuthManager.isPremiumActive(ctx)) {
            main.post(() -> cb.onError("Akses fitur AI membutuhkan akun Premium aktif."));
            return;
        }
        new Thread(() -> {
            try {
                String out = chatBlocking(ctx, prefs, systemPrompt, messages, temperature, jsonMode, !jsonMode);
                main.post(() -> cb.onSuccess(out));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                main.post(() -> cb.onError(msg));
            }
        }).start();
    }

    public static String chatBlocking(Context ctx, SharedPreferences prefs, String systemPrompt,
                                      JSONArray messages, double temperature, boolean jsonMode) throws Exception {
        return chatBlocking(ctx, prefs, systemPrompt, messages, temperature, jsonMode, false);
    }

    /**
     * Panggilan AI sinkron dengan dukungan auto-continue jika output terpotong batas token model.
     */
    public static String chatBlocking(Context ctx, SharedPreferences prefs, String systemPrompt,
                                      JSONArray messages, double temperature, boolean jsonMode,
                                      boolean autoContinueOnLength) throws Exception {
        AiResponse first = chatBlockingDetailed(ctx, prefs, systemPrompt, messages, temperature, jsonMode, autoContinueOnLength);
        if (!autoContinueOnLength || !first.truncated) {
            return first.text;
        }

        StringBuilder full = new StringBuilder(first.text);
        JSONArray chain = new JSONArray();
        for (int i = 0; i < messages.length(); i++) chain.put(messages.get(i));

        String lastChunk = first.text;
        for (int cont = 0; cont < 3; cont++) {
            chain.put(new JSONObject().put("role", "assistant").put("content", lastChunk));
            chain.put(new JSONObject().put("role", "user").put("content",
                    "Output sebelumnya terpotong karena batas token. Lanjutkan TEPAT dari karakter terakhir tanpa mengulang kalimat atau kode yang sudah ditulis."));
            AiResponse next = chatBlockingDetailed(ctx, prefs, systemPrompt, chain, temperature, jsonMode, true);
            if (next.text.isEmpty()) break;
            full.append(next.text);
            lastChunk = next.text;
            if (!next.truncated) break;
        }
        return full.toString().trim();
    }

    public static AiResponse chatBlockingDetailed(Context ctx, SharedPreferences prefs, String systemPrompt,
                                                    JSONArray messages, double temperature, boolean jsonMode,
                                                    boolean preferMaxModelLimit) throws Exception {
        if (!AuthManager.isPremiumActive(ctx)) {
            throw new IllegalStateException("Akun belum Premium atau sesi kedaluwarsa.");
        }
        String provider = getActiveProvider(prefs);
        String model = getActiveModel(ctx, prefs, provider);
        String apiKey = resolveApiKey(ctx, prefs, provider);
        if (!"Copilot External".equals(provider) && (apiKey == null || apiKey.isEmpty())) {
            throw new IllegalStateException("Kunci API untuk " + provider + " belum diisi di menu API & Otak AI.");
        }
        String sys = withUserMemory(prefs, systemPrompt);
        double effectiveTemp = resolveConfiguredTemperature(prefs, temperature);
        int maxTokens = resolveMaxOutputTokens(prefs, provider, model, preferMaxModelLimit);
        double topP = resolveConfiguredTopP(prefs);

        if ("Google Gemini".equals(provider)) {
            return runGeminiBlocking(apiKey, model, sys, messages, effectiveTemp, topP, maxTokens, jsonMode);
        }
        if ("Copilot External".equals(provider)) {
            StringBuilder combined = new StringBuilder();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.getJSONObject(i);
                combined.append(m.optString("role", "user")).append(": ").append(m.optString("content", "")).append("\n");
            }
            return new AiResponse(runCopilotBlocking(model, sys, combined.toString().trim()), false, maxTokens);
        }
        return runOpenAiCompatBlocking(providerEndpoint(provider), apiKey, model, sys, messages,
                effectiveTemp, topP, maxTokens, jsonMode);
    }

    public static final String PREF_VISION_PROVIDER = "vision_provider";
    public static final String PREF_VISION_MODEL = "vision_model";

    /** Daftar provider AI Vision resmi (tanpa Grok xAI sesuai preferensi aplikasi). */
    public static String[] getVisionProviders() {
        return new String[]{"Google Gemini", "DeepSeek", "OpenAI", "Groq (Cepat)", "OpenRouter"};
    }

    public static String getVisionProvider(Context ctx, SharedPreferences prefs) {
        String saved = prefs == null ? "" : prefs.getString(PREF_VISION_PROVIDER, "");
        String[] allowed = getVisionProviders();
        for (String p : allowed) {
            if (p.equals(saved)) return saved;
        }
        // Default awal bila belum pernah dipilih: prioritaskan Google Gemini, lalu DeepSeek bila key tersedia.
        if (ctx != null && prefs != null) {
            if (!resolveApiKey(ctx, prefs, "Google Gemini").isEmpty()) return "Google Gemini";
            if (!resolveApiKey(ctx, prefs, "DeepSeek").isEmpty()) return "DeepSeek";
            if (!resolveApiKey(ctx, prefs, "OpenAI").isEmpty()) return "OpenAI";
            if (!resolveApiKey(ctx, prefs, "Groq (Cepat)").isEmpty()) return "Groq (Cepat)";
            if (!resolveApiKey(ctx, prefs, "OpenRouter").isEmpty()) return "OpenRouter";
        }
        return "Google Gemini";
    }

    public static String getVisionModel(Context ctx, SharedPreferences prefs, String visionProv) {
        String saved = prefs == null ? "" : prefs.getString(PREF_VISION_MODEL, "").trim();
        String lower = saved.toLowerCase(Locale.ROOT);
        if ("DeepSeek".equals(visionProv)) {
            if (!saved.isEmpty() && (lower.contains("flash") || lower.contains("vision"))) return saved;
            return "deepseek-flash";
        }
        if ("OpenAI".equals(visionProv)) {
            if (!saved.isEmpty() && !lower.startsWith("gemini") && !lower.startsWith("deepseek") && !lower.startsWith("grok") && !lower.contains("llama")) {
                return saved;
            }
            return "gpt-4o-mini";
        }
        if ("Groq (Cepat)".equals(visionProv)) {
            if (!saved.isEmpty() && (lower.contains("scout") || lower.contains("maverick") || lower.contains("vision"))) {
                return saved;
            }
            return "meta-llama/llama-4-scout-17b-16e-instruct";
        }
        if ("OpenRouter".equals(visionProv)) {
            if (!saved.isEmpty() && saved.contains("/")) return saved;
            return "google/gemini-2.0-flash-001";
        }
        // Google Gemini
        if (!saved.isEmpty() && lower.startsWith("gemini")) return saved;
        return getActiveModel(ctx, prefs, "Google Gemini");
    }

    public static void visionPrompt(final Context ctx, final SharedPreferences prefs,
                                    final String systemPrompt, final String userPrompt,
                                    final String base64Image, final String mimeType,
                                    final TextCallback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        if (!AuthManager.isPremiumActive(ctx)) {
            main.post(() -> cb.onError("Akses fitur AI Vision membutuhkan akun Premium aktif."));
            return;
        }
        new Thread(() -> {
            try {
                String useProv = getVisionProvider(ctx, prefs);
                String key = resolveApiKey(ctx, prefs, useProv);
                String model = getVisionModel(ctx, prefs, useProv);

                if (key.isEmpty()) {
                    throw new IllegalStateException("API Key Vision (" + useProv + ") belum diisi. Ubah provider di bagian atas AI Vision atau isi kunci di Setelan API.");
                }

                String sys = withUserMemory(prefs, systemPrompt);
                String out;
                if ("Google Gemini".equals(useProv)) {
                    URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + key);
                    JSONArray parts = new JSONArray();
                    parts.put(new JSONObject().put("text", (sys.isEmpty() ? "" : sys + "\n\n") + userPrompt));
                    parts.put(new JSONObject().put("inlineData",
                            new JSONObject().put("mimeType", mimeType).put("data", base64Image)));
                    JSONObject req = new JSONObject();
                    req.put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)));
                    String raw = httpPostJson(url, null, req.toString());
                    out = parseGeminiDetailed(raw, 8192).text;
                } else {
                    JSONArray contentArr = new JSONArray();
                    contentArr.put(new JSONObject().put("type", "text").put("text", userPrompt));
                    contentArr.put(new JSONObject().put("type", "image_url")
                            .put("image_url", new JSONObject().put("url", "data:" + mimeType + ";base64," + base64Image)));
                    JSONArray msgs = new JSONArray();
                    if (!sys.isEmpty()) msgs.put(new JSONObject().put("role", "system").put("content", sys));
                    msgs.put(new JSONObject().put("role", "user").put("content", contentArr));
                    JSONObject req = new JSONObject();
                    req.put("model", model);
                    req.put("messages", msgs);
                    String raw = httpPostJson(new URL(providerEndpoint(useProv)), key, req.toString());
                    out = parseOpenAiDetailed(raw, 8192).text;
                }
                final String finalOut = out;
                main.post(() -> cb.onSuccess(finalOut));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : e.toString();
                main.post(() -> cb.onError(msg));
            }
        }).start();
    }

    public static String providerEndpoint(String provider) {
        if ("Grok (xAI)".equals(provider)) return "https://api.x.ai/v1/chat/completions";
        if ("Groq (Cepat)".equals(provider)) return "https://api.groq.com/openai/v1/chat/completions";
        if ("DeepSeek".equals(provider)) return "https://api.deepseek.com/chat/completions";
        if ("OpenRouter".equals(provider)) return "https://openrouter.ai/api/v1/chat/completions";
        if ("Cohere".equals(provider)) return "https://api.cohere.com/compatibility/v1/chat/completions";
        return "https://api.openai.com/v1/chat/completions";
    }

    private static AiResponse runGeminiBlocking(String key, String model, String sys, JSONArray messages,
                                                double temperature, double topP, int maxTokens, boolean jsonMode) throws Exception {
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + key);
        JSONObject req = new JSONObject();
        if (sys != null && !sys.isEmpty()) {
            req.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", sys))));
        }
        JSONArray contents = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject m = messages.getJSONObject(i);
            String role = "assistant".equals(m.optString("role")) ? "model" : "user";
            contents.put(new JSONObject().put("role", role).put("parts",
                    new JSONArray().put(new JSONObject().put("text", m.optString("content", "")))));
        }
        req.put("contents", contents);

        JSONObject genCfg = new JSONObject();
        genCfg.put("temperature", temperature);
        if (topP > 0 && topP <= 1.0) genCfg.put("topP", topP);
        if (maxTokens > 0) genCfg.put("maxOutputTokens", maxTokens);
        if (jsonMode) genCfg.put("responseMimeType", "application/json");
        req.put("generationConfig", genCfg);

        try {
            return parseGeminiDetailed(httpPostJson(url, null, req.toString()), maxTokens);
        } catch (Exception e) {
            String em = e.getMessage() != null ? e.getMessage() : "";
            // Fallback aman jika model tidak mendukung maxOutputTokens terlalu besar atau responseMimeType
            if (em.contains("HTTP 400")) {
                genCfg.remove("responseMimeType");
                if (maxTokens > 8192) genCfg.put("maxOutputTokens", 8192);
                return parseGeminiDetailed(httpPostJson(url, null, req.toString()), 8192);
            }
            throw e;
        }
    }

    private static AiResponse runOpenAiCompatBlocking(String endpoint, String key, String model, String sys,
                                                      JSONArray messages, double temperature, double topP,
                                                      int maxTokens, boolean jsonMode) throws Exception {
        JSONArray msgs = new JSONArray();
        if (sys != null && !sys.isEmpty()) {
            msgs.put(new JSONObject().put("role", "system").put("content", sys));
        }
        for (int i = 0; i < messages.length(); i++) {
            msgs.put(messages.getJSONObject(i));
        }
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("messages", msgs);
        if (!model.toLowerCase(Locale.ROOT).contains("reasoner")) {
            req.put("temperature", temperature);
            if (topP > 0 && topP <= 1.0) req.put("top_p", topP);
        }
        if (maxTokens > 0) req.put("max_tokens", maxTokens);
        if (jsonMode) {
            req.put("response_format", new JSONObject().put("type", "json_object"));
        }
        try {
            return parseOpenAiDetailed(httpPostJson(new URL(endpoint), key, req.toString()), maxTokens);
        } catch (Exception e) {
            // Fallback tanpa parameter opsional jika provider menolak (HTTP 400 / 422)
            req.remove("response_format");
            req.remove("top_p");
            if (maxTokens > 8192) req.put("max_tokens", 8192);
            return parseOpenAiDetailed(httpPostJson(new URL(endpoint), key, req.toString()), 8192);
        }
    }

    private static String runCopilotBlocking(String model, String sys, String userText) throws Exception {
        JSONObject req = new JSONObject();
        req.put("instruction", sys);
        req.put("text", userText);
        req.put("model", model);
        String raw = httpPostJson(new URL("https://apis.yogga.my.id/copilot"), null, req.toString());
        JSONObject resp = new JSONObject(raw);
        if (resp.has("data") && resp.getJSONObject("data").has("reply")) {
            return resp.getJSONObject("data").getString("reply").trim();
        }
        return raw.trim();
    }

    public static String httpPostJson(URL url, String bearerKey, String bodyJson) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(25000);
            conn.setReadTimeout(180000);
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (bearerKey != null && !bearerKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + bearerKey);
            }
            conn.setDoOutput(true);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyJson.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
            }
            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code + ": " + sb.toString());
            }
            return sb.toString();
        } finally {
            try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static AiResponse parseGeminiDetailed(String raw, int budget) throws Exception {
        JSONObject json = new JSONObject(raw);
        JSONArray cands = json.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) {
            throw new IllegalStateException("Respons Gemini kosong atau diblokir filter keamanan.");
        }
        JSONObject cand0 = cands.getJSONObject(0);
        String finishReason = cand0.optString("finishReason", "");
        JSONObject content = cand0.optJSONObject("content");
        if (content == null || !content.has("parts")) {
            throw new IllegalStateException("Gemini tidak mengembalikan teks (" + finishReason + ").");
        }
        JSONArray parts = content.getJSONArray("parts");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            String t = parts.getJSONObject(i).optString("text", "");
            if (!t.isEmpty()) out.append(t);
        }
        boolean truncated = "MAX_TOKENS".equalsIgnoreCase(finishReason);
        return new AiResponse(out.toString().trim(), truncated, budget);
    }

    private static AiResponse parseOpenAiDetailed(String raw, int budget) throws Exception {
        JSONObject json = new JSONObject(raw);
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new IllegalStateException("Respons AI kosong.");
        }
        JSONObject c0 = choices.getJSONObject(0);
        String finishReason = c0.optString("finish_reason", "");
        JSONObject msg = c0.optJSONObject("message");
        String text = msg != null ? msg.optString("content", "") : "";
        boolean truncated = "length".equalsIgnoreCase(finishReason);
        return new AiResponse(text.trim(), truncated, budget);
    }
}
