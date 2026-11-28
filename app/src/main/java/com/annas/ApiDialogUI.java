package com.annas;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Pengaturan API & Otak AI (Pengecualian khusus: menyediakan tombol SIMPAN dan tombol Tutup konfirmasi).
 */
public class ApiDialogUI {

    private static TextView createHeader(Context ctx, SharedPreferences prefs, String text, int accentColor) {
        return UiKit.makeHeader(ctx, text, accentColor, prefs);
    }

    private static void showListDialog(Context ctx, SharedPreferences prefs, String title, final String[] items,
                                       final DialogInterface.OnClickListener listener) {
        UiKit.dialog(ctx, prefs).setTitle(title).setItems(items, listener).show();
    }

    public static void show(final Context ctx, final SharedPreferences prefs) {
        show(ctx, prefs, null);
    }

    public static void show(final Context ctx, final SharedPreferences prefs, final Runnable onDismiss) {
        AlertDialog.Builder builder = UiKit.dialog(ctx, prefs);
        builder.setTitle("API & Otak AI");

        ScrollView scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(UiKit.bg(prefs));
        final LinearLayout layout = new LinearLayout(ctx);
        layout.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(ctx, 16);
        layout.setPadding(p, p, p, p);

        layout.addView(createHeader(ctx, prefs, "DOMPET & SALDO", UiKit.ACCENT_AI));
        final Button btnCekSaldo = new Button(ctx);
        btnCekSaldo.setText("CEK SISA SALDO LU DI SINI");
        UiKit.styleButton(ctx, btnCekSaldo, UiKit.ACCENT_AI);
        layout.addView(btnCekSaldo);

        btnCekSaldo.setOnClickListener(v -> {
            final String prov = prefs.getString("selectedProvider", "Google Gemini");
            if ("Copilot External".equals(prov)) {
                Toast.makeText(ctx, "Copilot External 100% gratis tanpa batasan saldo!", Toast.LENGTH_SHORT).show();
                return;
            }
            String key = AiEngine.resolveApiKey(ctx, prefs, prov);
            if (key.isEmpty()) {
                Toast.makeText(ctx, "Isi API Key lu dulu!", Toast.LENGTH_SHORT).show();
                return;
            }

            btnCekSaldo.setText("MENGECEK SALDO...");
            btnCekSaldo.setEnabled(false);
            final String finalKey = key;
            final Handler mainHandler = new Handler(Looper.getMainLooper());

            new Thread(() -> {
                try {
                    String urlStr;
                    if ("DeepSeek".equals(prov)) urlStr = "https://api.deepseek.com/user/balance";
                    else if ("OpenRouter".equals(prov)) urlStr = "https://openrouter.ai/api/v1/auth/key";
                    else if ("OpenAI".equals(prov)) urlStr = "https://api.openai.com/v1/dashboard/billing/credit_grants";
                    else {
                        mainHandler.post(() -> {
                            Toast.makeText(ctx, prov + " gak nyediain API cek saldo langsung.", Toast.LENGTH_LONG).show();
                            btnCekSaldo.setText("CEK SISA SALDO LU DI SINI");
                            btnCekSaldo.setEnabled(true);
                        });
                        return;
                    }

                    HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setRequestProperty("Authorization", "Bearer " + finalKey);
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(20000);
                    if (conn.getResponseCode() != 200) throw new Exception("HTTP " + conn.getResponseCode());

                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                    }
                    conn.disconnect();

                    final JSONObject json = new JSONObject(sb.toString());
                    String resultMsg = "Sukses dapet info!";
                    if ("DeepSeek".equals(prov)) {
                        try {
                            JSONArray bal = json.optJSONArray("balance_infos");
                            if (bal != null) {
                                StringBuilder bs = new StringBuilder("Saldo DeepSeek Lu:\n");
                                for (int i = 0; i < bal.length(); i++) {
                                    bs.append(bal.getJSONObject(i).optString("currency", ""))
                                            .append(" ").append(bal.getJSONObject(i).optString("total_balance", "0")).append("\n");
                                }
                                resultMsg = bs.toString();
                            } else {
                                resultMsg = "Saldo DeepSeek Lu:\n" + sb.toString();
                            }
                        } catch (Exception e) {
                            resultMsg = "Saldo DeepSeek Lu:\n" + sb.toString();
                        }
                    } else if ("OpenRouter".equals(prov)) {
                        JSONObject data = json.getJSONObject("data");
                        resultMsg = "Limit OpenRouter Lu: " + data.optString("limit", "-")
                                + "\nKredit terpakai: " + data.optString("usage", "0");
                    }

                    final String msg = resultMsg;
                    mainHandler.post(() -> {
                        if (UiKit.isActivityAlive(ctx)) {
                            UiKit.dialog(ctx, prefs).setTitle("Info Saldo").setMessage(msg).setPositiveButton("OK", null).show();
                        }
                        btnCekSaldo.setText("CEK SISA SALDO LU DI SINI");
                        btnCekSaldo.setEnabled(true);
                    });
                } catch (final Exception e) {
                    mainHandler.post(() -> {
                        Toast.makeText(ctx, "Gagal cek saldo: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        btnCekSaldo.setText("CEK SISA SALDO LU DI SINI");
                        btnCekSaldo.setEnabled(true);
                    });
                }
            }).start();
        });

        layout.addView(createHeader(ctx, prefs, "PASANG NYAWA (API KEY)", UiKit.ACCENT_AI));
        final Button btnProv = new Button(ctx);
        btnProv.setText("Provider Lu: " + prefs.getString("selectedProvider", "Google Gemini"));
        UiKit.styleButton(ctx, btnProv, UiKit.ACCENT_KB);
        layout.addView(btnProv);

        final EditText etKey = new EditText(ctx);
        etKey.setHint("Tempel API Key lu di sini...");
        UiKit.styleEditText(ctx, etKey, prefs);

        String curP = prefs.getString("selectedProvider", "Google Gemini");
        applyProviderKeyField(ctx, prefs, curP, etKey);
        layout.addView(etKey);

        Button bAmbilKunci = new Button(ctx);
        bAmbilKunci.setText("Ambil Kunci API Resmi");
        UiKit.styleButton(ctx, bAmbilKunci, UiKit.ACCENT_AI_ALT);
        layout.addView(bAmbilKunci);
        bAmbilKunci.setOnClickListener(v -> {
            String prov = prefs.getString("selectedProvider", "Google Gemini");
            if ("Copilot External".equals(prov)) {
                Toast.makeText(ctx, "Copilot External 100% gratis, langsung pakai tanpa kunci API!", Toast.LENGTH_LONG).show();
                return;
            }
            String url = "https://aistudio.google.com/apikey";
            if ("OpenAI".equals(prov)) url = "https://platform.openai.com/api-keys";
            else if ("Groq (Cepat)".equals(prov)) url = "https://console.groq.com/keys";
            else if ("DeepSeek".equals(prov)) url = "https://platform.deepseek.com/api_keys";
            else if ("Cohere".equals(prov)) url = "https://dashboard.cohere.com/api-keys";
            else if ("OpenRouter".equals(prov)) url = "https://openrouter.ai/keys";
            else if ("Grok (xAI)".equals(prov)) url = "https://console.x.ai/team/default/api-keys";

            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        });

        layout.addView(createHeader(ctx, prefs, "GROK xAI - TIM & SALDO", UiKit.ACCENT_KB_ALT));
        final EditText etGrokTeam = new EditText(ctx);
        etGrokTeam.setHint("ID Tim Grok (Team ID)");
        etGrokTeam.setText(prefs.getString("grok_team_id", ""));
        UiKit.styleEditText(ctx, etGrokTeam, prefs);
        layout.addView(etGrokTeam);

        final EditText etGrokMgmt = new EditText(ctx);
        etGrokMgmt.setHint("Kunci Manajemen Grok (Mgmt Key)");
        etGrokMgmt.setText(prefs.getString("grok_mgmt_key", ""));
        UiKit.styleEditText(ctx, etGrokMgmt, prefs);
        layout.addView(etGrokMgmt);

        final Button bCekGrok = new Button(ctx);
        bCekGrok.setText("Cek Saldo Prepaid Grok (Realtime)");
        UiKit.styleButton(ctx, bCekGrok, UiKit.ACCENT_SYSTEM);
        layout.addView(bCekGrok);
        bCekGrok.setOnClickListener(v -> {
            final String tid = etGrokTeam.getText().toString().trim();
            final String mk = etGrokMgmt.getText().toString().trim();
            if (tid.isEmpty() || mk.isEmpty()) {
                Toast.makeText(ctx, "Isi ID Tim dan Kunci Manajemen dulu", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(ctx, "Sedang memeriksa saldo di server xAI...", Toast.LENGTH_SHORT).show();
            bCekGrok.setEnabled(false);
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            new Thread(() -> {
                try {
                    String baseUrl = "https://management-api.x.ai/v1/billing/teams/" + tid;
                    HttpURLConnection conn1 = (HttpURLConnection) new URL(baseUrl + "/prepaid/balance").openConnection();
                    conn1.setRequestMethod("GET");
                    conn1.setRequestProperty("Authorization", "Bearer " + mk);
                    conn1.setRequestProperty("Accept", "application/json");
                    conn1.setRequestProperty("User-Agent", "Mozilla/5.0");

                    HttpURLConnection conn2 = (HttpURLConnection) new URL(baseUrl + "/postpaid/invoice/preview").openConnection();
                    conn2.setRequestMethod("GET");
                    conn2.setRequestProperty("Authorization", "Bearer " + mk);
                    conn2.setRequestProperty("Accept", "application/json");
                    conn2.setRequestProperty("User-Agent", "Mozilla/5.0");

                    int code1 = conn1.getResponseCode();
                    int code2 = conn2.getResponseCode();
                    if ((code1 < 200 || code1 >= 300) && (code2 < 200 || code2 >= 300)) {
                        throw new Exception("HTTP " + code1 + " / " + code2 + " - Cek Management Key & Team ID Grok kamu");
                    }

                    double totalUsd = 0, usedUsd = 0, remainingUsd = 0;
                    String siklus = "-";
                    StringBuilder linesBuilder = new StringBuilder();
                    String rawResponse1 = "";

                    if (code1 >= 200 && code1 < 300) {
                        rawResponse1 = readStreamUtf8(conn1.getInputStream());
                        JSONObject j1 = new JSONObject(rawResponse1);
                        if (j1.has("total") && j1.getJSONObject("total").has("val")) {
                            totalUsd = Math.abs(j1.getJSONObject("total").getDouble("val")) / 100.0;
                            remainingUsd = totalUsd;
                        }
                    }
                    if (code2 >= 200 && code2 < 300) {
                        JSONObject j2 = new JSONObject(readStreamUtf8(conn2.getInputStream()));
                        JSONObject ci = j2.has("coreInvoice") ? j2.getJSONObject("coreInvoice") : j2;
                        if (ci.has("prepaidCredits") && ci.getJSONObject("prepaidCredits").has("val")) {
                            totalUsd = Math.abs(ci.getJSONObject("prepaidCredits").getDouble("val")) / 100.0;
                        }
                        if (ci.has("prepaidCreditsUsed") && ci.getJSONObject("prepaidCreditsUsed").has("val")) {
                            usedUsd = Math.abs(ci.getJSONObject("prepaidCreditsUsed").getDouble("val")) / 100.0;
                        }
                        remainingUsd = totalUsd - usedUsd;
                        if (j2.has("billingCycle")) {
                            JSONObject cycle = j2.getJSONObject("billingCycle");
                            siklus = cycle.optString("year", "") + "-" + String.format("%02d", cycle.optInt("month", 0));
                        }
                        if (ci.has("lines")) {
                            JSONArray lines = ci.getJSONArray("lines");
                            for (int i = 0; i < lines.length() && i < 10; i++) {
                                JSONObject ln = lines.getJSONObject(i);
                                linesBuilder.append((i + 1)).append(". ").append(ln.optString("description", "?"))
                                        .append(", ").append(ln.optString("numUnits", "0")).append(" unit, ")
                                        .append(ln.optString("amount", "0")).append(" sen.\n");
                            }
                        }
                    }
                    final String msg = String.format(
                            "Saldo prepaid Grok xAI.\n\nSiklus: %s\nTotal kredit: $%.2f\nTerpakai: $%.2f\nSisa: $%.2f\n\n%s",
                            siklus, totalUsd, usedUsd, remainingUsd,
                            linesBuilder.length() > 0 ? "Rincian:\n" + linesBuilder : "");
                    mainHandler.post(() -> {
                        if (UiKit.isActivityAlive(ctx)) {
                            UiKit.dialog(ctx, prefs).setTitle("Saldo Grok").setMessage(msg).setPositiveButton("OK", null).show();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(() -> Toast.makeText(ctx, "Gagal: " + e.getMessage(), Toast.LENGTH_LONG).show());
                } finally {
                    mainHandler.post(() -> bCekGrok.setEnabled(true));
                }
            }).start();
        });

        layout.addView(createHeader(ctx, prefs, "MODEL & PEMBARUAN OTAK AI", UiKit.ACCENT_AI));
        final Button btnModel = new Button(ctx);
        btnModel.setText("Otak Chat Lu: " + prefs.getString("selectedModel", "gemini-2.0-flash"));
        UiKit.styleButton(ctx, btnModel, UiKit.ACCENT_AI);
        layout.addView(btnModel);

        final TextView tvStatusScan = new TextView(ctx);
        tvStatusScan.setText("Status: Nunggu lu ngeklik...");
        tvStatusScan.setTextColor(UiKit.textMuted(prefs));
        tvStatusScan.setTextSize(12);
        tvStatusScan.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4));
        layout.addView(tvStatusScan);

        final Button btnUpdate = new Button(ctx);
        btnUpdate.setText("SCAN & UPDATE MODEL INSTAN");
        UiKit.styleButton(ctx, btnUpdate, UiKit.ACCENT_OFFICE);
        layout.addView(btnUpdate);

        layout.addView(createHeader(ctx, prefs, "SETELAN WHISPER / AUDIO AI", UiKit.ACCENT_WARM));

        final Button btnWspProv = new Button(ctx);
        btnWspProv.setText("Provider Audio: " + prefs.getString("whisperProvider", "Google Gemini"));
        UiKit.styleButton(ctx, btnWspProv, UiKit.ACCENT_KB);
        layout.addView(btnWspProv);

        final Button btnWspMod = new Button(ctx);
        Runnable refreshWspLabels = () -> {
            String curProv = prefs.getString("whisperProvider", "Google Gemini");
            btnWspProv.setText("Provider Audio: " + curProv);
            if (WhisperOfflineManager.PROVIDER_OFFLINE.equals(curProv)) {
                String mFile = WhisperOfflineManager.getSelectedModelFileName(prefs);
                boolean ok = WhisperOfflineManager.isModelInstalled(ctx, mFile);
                btnWspMod.setText("Model Offline: " + WhisperOfflineManager.findModel(mFile).label
                        + (ok ? " [Siap]" : " [Belum Didownload]"));
            } else {
                btnWspMod.setText("Model Audio: " + prefs.getString("whisper_model", "gemini-2.0-flash"));
            }
        };
        refreshWspLabels.run();
        UiKit.styleButton(ctx, btnWspMod, UiKit.ACCENT_KB_ALT);
        layout.addView(btnWspMod);

        btnWspProv.setOnClickListener(v -> {
            final String[] list = {
                    "Google Gemini",
                    "Transkripsi Gemini",
                    "DeepSeek",
                    "Groq (Cepat)",
                    "Grok (xAI)",
                    "OpenAI",
                    WhisperOfflineManager.PROVIDER_OFFLINE
            };
            showListDialog(ctx, prefs, "Pilih Provider Audio", list, (d, i) -> {
                String chosen = list[i];
                if (WhisperOfflineManager.PROVIDER_OFFLINE.equals(chosen)) {
                    if (!AuthManager.isPremiumActive(ctx)) {
                        if (ctx instanceof android.app.Activity) {
                            AuthManager.showPremiumRequiredDialog((android.app.Activity) ctx, "Whisper Offline (Lokal)", null);
                        } else {
                            Toast.makeText(ctx, "Whisper Offline khusus untuk akun AI Premium.", Toast.LENGTH_LONG).show();
                        }
                        return;
                    }
                    String mFile = WhisperOfflineManager.getSelectedModelFileName(prefs);
                    prefs.edit()
                            .putString("whisperProvider", chosen)
                            .putString("whisper_model", mFile)
                            .putBoolean("use_whisper", true)
                            .apply();
                    refreshWspLabels.run();
                    if (!WhisperOfflineManager.isModelInstalled(ctx, mFile)) {
                        WhisperOfflineManager.showMissingModelWarning(ctx, prefs, refreshWspLabels);
                    }
                    return;
                }
                prefs.edit().putString("whisperProvider", chosen).apply();
                if ("DeepSeek".equals(chosen)) {
                    prefs.edit().putString("whisper_model", "deepseek-asr").apply();
                } else if ("Grok (xAI)".equals(chosen)) {
                    prefs.edit().putString("whisper_model", "grok-stt").apply();
                } else if ("Groq (Cepat)".equals(chosen)) {
                    prefs.edit().putString("whisper_model", "whisper-large-v3-turbo").apply();
                } else if ("OpenAI".equals(chosen)) {
                    prefs.edit().putString("whisper_model", "whisper-1").apply();
                } else {
                    prefs.edit().putString("whisper_model", "gemini-2.0-flash").apply();
                }
                refreshWspLabels.run();
            });
        });

        btnWspMod.setOnClickListener(v -> {
            String prov = prefs.getString("whisperProvider", "Google Gemini");
            if (WhisperOfflineManager.PROVIDER_OFFLINE.equals(prov)) {
                WhisperOfflineManager.showModelManagerDialog(ctx, prefs, refreshWspLabels);
                return;
            }
            String prefix = providerPrefix(prov);
            if ("deepseek".equals(prefix)) {
                prefs.edit().putString("whisper_model", "deepseek-asr").apply();
                btnWspMod.setText("Model Audio: deepseek-asr");
                Toast.makeText(ctx, "DeepSeek ASR otomatis memakai deepseek-asr (Indonesia, Arab, Inggris, dll).", Toast.LENGTH_SHORT).show();
                return;
            }
            if ("xai".equals(prefix)) {
                prefs.edit().putString("whisper_model", "grok-stt").apply();
                btnWspMod.setText("Model Audio: grok-stt");
                Toast.makeText(ctx, "Grok STT otomatis memakai grok-stt.", Toast.LENGTH_SHORT).show();
                return;
            }
            List<String> models = loadJsonList(prefs.getString("v11_audio_" + prefix, "[]"));
            if (models.isEmpty()) {
                if ("groq".equals(prefix)) {
                    models.add("whisper-large-v3-turbo");
                    models.add("whisper-large-v3");
                } else if ("openai".equals(prefix)) {
                    models.add("whisper-1");
                    models.add("gpt-4o-mini-transcribe");
                    models.add("gpt-4o-transcribe");
                } else {
                    models.add("gemini-2.0-flash");
                    models.add("gemini-2.5-flash");
                }
            }
            final String[] mArr = models.toArray(new String[0]);
            showListDialog(ctx, prefs, "Pilih Model Audio", mArr, (d, i) -> {
                prefs.edit().putString("whisper_model", mArr[i]).apply();
                btnWspMod.setText("Model Audio: " + mArr[i]);
            });
        });

        btnProv.setOnClickListener(v -> {
            final String[] list = {"Cohere", "Copilot External", "DeepSeek", "Google Gemini", "Grok (xAI)", "Groq (Cepat)", "OpenAI", "OpenRouter"};
            showListDialog(ctx, prefs, "Pilih Provider", list, (d, i) -> {
                prefs.edit().putString("selectedProvider", list[i]).apply();
                btnProv.setText("Provider Lu: " + list[i]);
                applyProviderKeyField(ctx, prefs, list[i], etKey);
                if ("Copilot External".equals(list[i])) {
                    prefs.edit().putString("selectedModel", "default").apply();
                    btnModel.setText("Otak Chat Lu: default");
                }
            });
        });

        btnModel.setOnClickListener(v -> {
            String prov = prefs.getString("selectedProvider", "Google Gemini");
            String prefix = providerPrefix(prov);
            List<String> models = loadJsonList(prefs.getString("v11_chat_" + prefix, "[]"));
            if (models.isEmpty()) {
                if ("copilot".equals(prefix)) { models.add("default"); models.add("think-deeper"); models.add("gpt-5"); }
                else if ("xai".equals(prefix)) { models.add("grok-3-mini"); models.add("grok-3"); }
                else if ("deepseek".equals(prefix)) { models.add("deepseek-chat"); models.add("deepseek-reasoner"); }
                else if ("groq".equals(prefix)) { models.add("llama-3.3-70b-versatile"); models.add("llama-3.1-8b-instant"); }
                else if ("openai".equals(prefix)) { models.add("gpt-4o-mini"); models.add("gpt-4o"); }
                else if ("cohere".equals(prefix)) { models.add("command-r-plus"); models.add("command-r"); }
                else if ("openrouter".equals(prefix)) { models.add("openai/gpt-4o-mini"); models.add("google/gemini-2.0-flash-001"); }
                else { models.add("gemini-2.0-flash"); models.add("gemini-2.5-flash"); models.add("gemini-2.5-pro"); }
            }
            final String[] arrModels = models.toArray(new String[0]);
            showListDialog(ctx, prefs, "Otak Chat (" + prov + ")", arrModels, (d, i) -> {
                prefs.edit().putString("selectedModel", arrModels[i]).apply();
                btnModel.setText("Otak Chat Lu: " + arrModels[i]);
            });
        });

        btnUpdate.setOnClickListener(v -> {
            final String tProv = prefs.getString("selectedProvider", "Google Gemini");
            if ("Copilot External".equals(tProv)) {
                btnUpdate.setEnabled(false);
                tvStatusScan.setText("Menghubungi server Copilot External...");
                tvStatusScan.setTextColor(UiKit.ACCENT_WARM);
                final Handler mainHandler = new Handler(Looper.getMainLooper());
                new Thread(() -> {
                    try {
                        HttpURLConnection conn = (HttpURLConnection) new URL("https://apis.yogga.my.id/copilot?action=models").openConnection();
                        conn.setRequestMethod("GET");
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(15000);
                        if (conn.getResponseCode() != 200) throw new Exception("HTTP " + conn.getResponseCode());
                        JSONObject root = new JSONObject(readStreamUtf8(conn.getInputStream()));
                        final JSONArray chatModels = new JSONArray();
                        if (root.has("data") && root.getJSONObject("data").has("models")) {
                            JSONArray arr = root.getJSONObject("data").getJSONArray("models");
                            for (int i = 0; i < arr.length(); i++) {
                                chatModels.put(arr.getJSONObject(i).optString("id", "default"));
                            }
                        }
                        if (chatModels.length() == 0) {
                            chatModels.put("default");
                            chatModels.put("think-deeper");
                            chatModels.put("gpt-5");
                        }
                        mainHandler.post(() -> {
                            prefs.edit().putString("v11_chat_copilot", chatModels.toString())
                                    .putString("selectedModel", chatModels.optString(0, "default")).apply();
                            btnModel.setText("Otak Chat Lu: " + chatModels.optString(0, "default"));
                            tvStatusScan.setText("SUKSES (Copilot External): " + chatModels.length() + " model");
                            tvStatusScan.setTextColor(UiKit.ACCENT_OFFICE);
                            btnUpdate.setEnabled(true);
                        });
                    } catch (final Exception e) {
                        mainHandler.post(() -> {
                            JSONArray fallback = new JSONArray();
                            fallback.put("default"); fallback.put("think-deeper"); fallback.put("gpt-5");
                            prefs.edit().putString("v11_chat_copilot", fallback.toString())
                                    .putString("selectedModel", "default").apply();
                            btnModel.setText("Otak Chat Lu: default");
                            tvStatusScan.setText("Pakai 3 model bawaan (default, think-deeper, gpt-5)");
                            tvStatusScan.setTextColor(UiKit.ACCENT_OFFICE);
                            btnUpdate.setEnabled(true);
                        });
                    }
                }).start();
                return;
            }
            String inputK = etKey.getText().toString().trim();
            if (inputK.isEmpty()) {
                inputK = AuthManager.getBonusKey(ctx, tProv);
            }
            final String kTarget = inputK;
            if (kTarget.length() < 10) {
                Toast.makeText(ctx, "API Key Tidak Valid!", Toast.LENGTH_SHORT).show();
                return;
            }
            btnUpdate.setEnabled(false);
            tvStatusScan.setText("Menghubungi server...");
            tvStatusScan.setTextColor(UiKit.ACCENT_WARM);
            final Handler mainHandler = new Handler(Looper.getMainLooper());
            new Thread(() -> {
                try {
                    String urlStr = "https://api.openai.com/v1/models";
                    if ("Google Gemini".equals(tProv)) urlStr = "https://generativelanguage.googleapis.com/v1beta/models?key=" + kTarget;
                    else if ("Grok (xAI)".equals(tProv)) urlStr = "https://api.x.ai/v1/models";
                    else if ("Groq (Cepat)".equals(tProv)) urlStr = "https://api.groq.com/openai/v1/models";
                    else if ("DeepSeek".equals(tProv)) urlStr = "https://api.deepseek.com/models";
                    else if ("Cohere".equals(tProv)) urlStr = "https://api.cohere.com/v1/models";
                    else if ("OpenRouter".equals(tProv)) urlStr = "https://openrouter.ai/api/v1/models";

                    HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(20000);
                    if (!"Google Gemini".equals(tProv)) conn.setRequestProperty("Authorization", "Bearer " + kTarget);
                    if (conn.getResponseCode() != 200) throw new Exception("HTTP Error: " + conn.getResponseCode());

                    JSONObject json = new JSONObject(readStreamUtf8(conn.getInputStream()));
                    List<String> rawModels = new ArrayList<>();
                    if ("Google Gemini".equals(tProv)) {
                        JSONArray arr = json.getJSONArray("models");
                        for (int i = 0; i < arr.length(); i++) rawModels.add(arr.getJSONObject(i).getString("name").replace("models/", ""));
                    } else if ("Cohere".equals(tProv)) {
                        JSONArray arr = json.getJSONArray("models");
                        for (int i = 0; i < arr.length(); i++) rawModels.add(arr.getJSONObject(i).getString("name"));
                    } else {
                        JSONArray arr = json.getJSONArray("data");
                        for (int i = 0; i < arr.length(); i++) rawModels.add(arr.getJSONObject(i).getString("id"));
                    }

                    final JSONArray chatModels = new JSONArray();
                    final JSONArray audioModels = new JSONArray();
                    for (String m : rawModels) {
                        String lowerM = m.toLowerCase();
                        if (lowerM.contains("grok-imagine")) continue;
                        if ("Google Gemini".equals(tProv)) {
                            chatModels.put(m);
                            audioModels.put(m);
                        } else {
                            boolean isAudio = lowerM.contains("whisper") || lowerM.contains("transcribe")
                                    || lowerM.contains("transcription") || lowerM.contains("stt");
                            if (isAudio) audioModels.put(m);
                            else chatModels.put(m);
                        }
                    }
                    final String finalPrefix = providerPrefix(tProv);
                    mainHandler.post(() -> {
                        prefs.edit().putString("v11_chat_" + finalPrefix, chatModels.toString())
                                .putString("v11_audio_" + finalPrefix, audioModels.toString()).apply();
                        tvStatusScan.setText("SUKSES (" + tProv + "): " + chatModels.length() + " chat | " + audioModels.length() + " audio");
                        tvStatusScan.setTextColor(UiKit.ACCENT_OFFICE);
                        btnUpdate.setEnabled(true);
                    });
                } catch (final Exception e) {
                    mainHandler.post(() -> {
                        tvStatusScan.setText("Gagal: " + e.getMessage());
                        tvStatusScan.setTextColor(UiKit.ACCENT_DANGER);
                        btnUpdate.setEnabled(true);
                    });
                }
            }).start();
        });

        scroll.addView(layout);
        builder.setView(scroll);
        builder.setPositiveButton("SIMPAN SEMUA", (dialog, which) -> {
            String currP = prefs.getString("selectedProvider", "Google Gemini");
            String inputKey = etKey.getText().toString().trim();
            if ("Copilot External".equals(currP)) prefs.edit().putString("api_key_copilot_external", inputKey).apply();
            else if ("Grok (xAI)".equals(currP)) prefs.edit().putString("api_key_xai", inputKey).apply();
            else if ("OpenAI".equals(currP)) prefs.edit().putString("api_key_openai", inputKey).apply();
            else if ("Groq (Cepat)".equals(currP)) prefs.edit().putString("api_key_groq", inputKey).apply();
            else if ("DeepSeek".equals(currP)) prefs.edit().putString("api_key_deepseek", inputKey).apply();
            else if ("OpenRouter".equals(currP)) prefs.edit().putString("api_key_openrouter", inputKey).apply();
            else if ("Cohere".equals(currP)) prefs.edit().putString("api_key_cohere", inputKey).apply();
            else prefs.edit().putString("api_key_gemini", inputKey).apply();

            prefs.edit().putString("grok_team_id", etGrokTeam.getText().toString().trim())
                    .putString("grok_mgmt_key", etGrokMgmt.getText().toString().trim()).apply();

            Toast.makeText(ctx, "Nyawa API & Model Tersimpan!", Toast.LENGTH_SHORT).show();
        });
        // Pengecualian khusus setelan API: tetap ada tombol Tutup untuk konfirmasi keluar
        builder.setNegativeButton("Tutup", null);

        AlertDialog dlg = builder.create();
        if (onDismiss != null) {
            dlg.setOnDismissListener(dialog -> onDismiss.run());
        }
        dlg.show();
    }

    private static void applyProviderKeyField(Context ctx, SharedPreferences prefs, String prov, EditText etKey) {
        if ("Copilot External".equals(prov)) {
            etKey.setText("Gratis (Tidak butuh API Key)");
            etKey.setEnabled(false);
        } else {
            etKey.setEnabled(true);
            etKey.setHint("Tempel API Key lu di sini...");
            String pKey = prefs.getString("api_key_" + providerPrefix(prov), "");
            etKey.setText(pKey);
            if (pKey.isEmpty() && AuthManager.hasBonusKey(ctx, prov)) {
                etKey.setHint("Bonus Admin " + prov + " AKTIF otomatis — kosongkan bila pakai bonus");
            }
        }
    }

    private static String providerPrefix(String prov) {
        if ("Google Gemini".equals(prov) || "Transkripsi Gemini".equals(prov)) return "gemini";
        if ("Copilot External".equals(prov)) return "copilot";
        if ("OpenAI".equals(prov)) return "openai";
        if ("Groq (Cepat)".equals(prov)) return "groq";
        if ("DeepSeek".equals(prov)) return "deepseek";
        if ("Cohere".equals(prov)) return "cohere";
        if ("OpenRouter".equals(prov)) return "openrouter";
        if ("Grok (xAI)".equals(prov)) return "xai";
        return "gemini";
    }

    private static List<String> loadJsonList(String raw) {
        List<String> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) list.add(arr.getString(i));
        } catch (Exception ignored) {}
        return list;
    }

    private static String readStreamUtf8(InputStream in) throws Exception {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
