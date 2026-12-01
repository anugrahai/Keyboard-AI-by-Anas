package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gerbang terpadu Android Share Sheet (ACTION_SEND / SEND_MULTIPLE) & Buka Dengan (ACTION_VIEW)
 * untuk Gambar, Video, Audio, PDF, Dokumen Office, Teks/Kode, maupun Link/Teks mentah.
 */
public class ShareReceiverActivity extends Activity {

    private static final Pattern URL_PATTERN = Pattern.compile("(https?://[^\\s\"'<>]+)", Pattern.CASE_INSENSITIVE);
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, prefs);

        Intent intent = getIntent();
        if (intent == null) {
            finish();
            return;
        }

        final String sharedText = extractSharedText(intent);
        final Uri rawUri = extractIncomingUri(intent);
        final String mimeHint = intent.getType() != null ? intent.getType().toLowerCase(Locale.ROOT) : "";

        if (rawUri == null) {
            if (sharedText != null && !sharedText.trim().isEmpty()) {
                showTextActionChooser(sharedText.trim());
            } else {
                Toast.makeText(this, "Tidak ada berkas atau teks yang dikirim.", Toast.LENGTH_SHORT).show();
                finish();
            }
            return;
        }

        // Salin URI ke cache internal agar grant permission sementara dari pengirim tidak kadaluarsa saat pindah studio.
        final AlertDialog wait = UiKit.dialog(this, prefs)
                .setTitle("Menyiapkan Berkas Terkirim")
                .setMessage("Membaca berkas dengan aman...")
                .setCancelable(false)
                .create();
        wait.show();

        new Thread(() -> {
            Uri stableUri = rawUri;
            String displayName = resolveDisplayName(rawUri, mimeHint);
            String resolvedMime = resolveMimeType(rawUri, displayName, mimeHint);
            try {
                File inboxDir = new File(getCacheDir(), "shared_inbox");
                if (!inboxDir.exists()) inboxDir.mkdirs();
                cleanupOldInbox(inboxDir);

                String safeName = sanitizeFileName(displayName);
                File outFile = new File(inboxDir, System.currentTimeMillis() + "_" + safeName);
                try (InputStream in = OfficeUtils.openRead(this, rawUri);
                     FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                    }
                    fos.flush();
                }
                if (outFile.exists() && outFile.length() > 0) {
                    stableUri = Uri.fromFile(outFile);
                }
            } catch (Throwable ignored) {}

            final Uri finalUri = stableUri;
            final String finalName = displayName;
            final String finalMime = resolvedMime;
            runOnUiThread(() -> {
                try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing() || isDestroyed()) return;
                showFileActionChooser(finalUri, finalName, finalMime, sharedText);
            });
        }).start();
    }

    private Uri extractIncomingUri(Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri stream = getParcelableUri(intent, Intent.EXTRA_STREAM);
            if (stream != null) return stream;
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            try {
                ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list != null && !list.isEmpty()) return list.get(0);
            } catch (Throwable ignored) {}
        }
        if (intent.getData() != null) return intent.getData();
        ClipData clip = intent.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            return clip.getItemAt(0).getUri();
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private static Uri getParcelableUri(Intent intent, String key) {
        try {
            return intent.getParcelableExtra(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String extractSharedText(Intent intent) {
        String t = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (t != null && !t.trim().isEmpty()) return t;
        ClipData clip = intent.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            CharSequence cs = clip.getItemAt(0).getText();
            if (cs != null) return cs.toString();
        }
        return null;
    }

    private String resolveDisplayName(Uri uri, String mimeHint) {
        String name = null;
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                }
            } catch (Throwable ignored) {}
        }
        if (name == null || name.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            if (last != null && !last.trim().isEmpty()) {
                int slash = last.lastIndexOf('/');
                name = slash >= 0 ? last.substring(slash + 1) : last;
            }
        }
        if (name == null || name.trim().isEmpty()) {
            name = "berkas_terkirim";
        }
        if (!name.contains(".") && mimeHint != null && !mimeHint.isEmpty() && !"*/*".equals(mimeHint)) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeHint);
            if (ext != null && !ext.isEmpty()) name = name + "." + ext;
        }
        return name;
    }

    private String resolveMimeType(Uri uri, String name, String mimeHint) {
        String sysMime = null;
        try { sysMime = getContentResolver().getType(uri); } catch (Throwable ignored) {}
        if (sysMime != null && !sysMime.isEmpty() && !"*/*".equals(sysMime) && !"application/octet-stream".equals(sysMime)) {
            return sysMime.toLowerCase(Locale.ROOT);
        }
        if (mimeHint != null && !mimeHint.isEmpty() && !"*/*".equals(mimeHint) && !"application/octet-stream".equals(mimeHint)) {
            return mimeHint;
        }
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        if (dot >= 0 && dot < lower.length() - 1) {
            String guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(lower.substring(dot + 1));
            if (guessed != null) return guessed.toLowerCase(Locale.ROOT);
        }
        return "*/*";
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "shared_file";
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private static void cleanupOldInbox(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return;
            long cutoff = System.currentTimeMillis() - 6L * 3600L * 1000L;
            for (File f : files) {
                if (f.isFile() && f.lastModified() < cutoff) {
                    try { f.delete(); } catch (Throwable ignored) {}
                }
            }
        } catch (Throwable ignored) {}
    }

    private void showTextActionChooser(final String text) {
        final String foundUrl = extractFirstUrl(text);
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();

        if (foundUrl != null) {
            labels.add("Unduh Lagu / Video di Pengunduh Pro");
            actions.add(() -> {
                Intent i = new Intent(this, MediaDownloaderActivity.class);
                i.putExtra("extra_url", foundUrl);
                startActivity(i);
                finish();
            });
        }

        labels.add("Tanya / Olah di Chat AI Studio");
        actions.add(() -> {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            i.putExtra("open_tool", "chat_with_text");
            i.putExtra("extra_text", text);
            startActivity(i);
            finish();
        });

        labels.add("Terjemahkan di AI Translator Studio");
        actions.add(() -> {
            Intent i = new Intent(this, TranslatorStudioActivity.class);
            i.putExtra("extra_text", text);
            startActivity(i);
            finish();
        });

        labels.add("Bacakan di Gemini Text-to-Speech Studio");
        actions.add(() -> {
            Intent i = new Intent(this, GeminiTtsActivity.class);
            i.putExtra("extra_text", text);
            startActivity(i);
            finish();
        });

        presentActionDialog("Teks / Tautan Terkirim", labels, actions);
    }

    private void showFileActionChooser(final Uri uri, final String name, final String mime, final String companionText) {
        final String lower = name.toLowerCase(Locale.ROOT);
        final ArrayList<String> labels = new ArrayList<>();
        final ArrayList<Runnable> actions = new ArrayList<>();

        boolean isImg = mime.startsWith("image/") || hasAnyExt(lower, ".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".heic");
        boolean isVid = mime.startsWith("video/") || hasAnyExt(lower, ".mp4", ".mkv", ".mov", ".webm", ".3gp", ".avi", ".m4v", ".flv", ".ts", ".wmv");
        boolean isAud = mime.startsWith("audio/") || hasAnyExt(lower, ".mp3", ".m4a", ".wav", ".ogg", ".opus", ".aac", ".flac", ".amr", ".wma", ".ac3");
        boolean isArchive = ArchiveUtils.isArchiveFile(lower) || mime.contains("zip") || mime.contains("rar") || mime.contains("7z") || mime.contains("tar") || mime.contains("gzip");
        boolean isApk = lower.endsWith(".apk") || "application/vnd.android.package-archive".equals(mime);
        boolean isPdf = "application/pdf".equals(mime) || "application/x-pdf".equals(mime) || lower.endsWith(".pdf");
        boolean isSheet = hasAnyExt(lower, ".xlsx", ".xlsm", ".xltx", ".ods", ".csv", ".tsv")
                || mime.contains("spreadsheet") || mime.contains("excel") || "text/csv".equals(mime);
        boolean isSlide = hasAnyExt(lower, ".pptx", ".pptm", ".ppsx", ".odp")
                || mime.contains("presentation") || mime.contains("powerpoint");
        boolean isWordDoc = hasAnyExt(lower, ".docx", ".docm", ".odt", ".rtf")
                || mime.contains("wordprocessingml") || mime.contains("opendocument.text");
        boolean isTextCode = mime.startsWith("text/") || hasAnyExt(lower,
                ".txt", ".lua", ".java", ".kt", ".py", ".js", ".ts", ".json", ".xml", ".html", ".htm", ".md", ".sh", ".srt", ".sql", ".ini", ".yaml", ".yml");

        if (isImg) {
            labels.add("Lihat dan Perbesar Gambar (Dengan Tombol AI Vision dan OCR)");
            actions.add(() -> {
                Intent i = new Intent(this, ImageViewerActivity.class);
                i.putExtra(ImageViewerActivity.EXTRA_IMAGE_URI, uri.toString());
                i.putExtra(ImageViewerActivity.EXTRA_IMAGE_TITLE, name);
                startActivity(i);
                finish();
            });

            labels.add("Analisis Foto dengan AI Vision (DeepSeek / Gemini / OpenAI / Groq)");
            actions.add(() -> AiPowerToolsUI.launchVisionChooser(this, uri));

            labels.add("OCR Foto Offline (Baca Teks ke Word Pro)");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_ocr_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Sisipkan Gambar ke Word / Buat PDF");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_image_uri", uri.toString());
                startActivity(i);
                finish();
            });
        } else if (isVid) {
            labels.add("Putar Video di Pemutar Media Universal");
            actions.add(() -> {
                Intent i = new Intent(this, UniversalMediaPlayerActivity.class);
                i.putExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_PATH, uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Edit Video di Studio Editor Video Pro");
            actions.add(() -> {
                Intent i = new Intent(this, VideoEditorStudioActivity.class);
                i.putExtra(VideoEditorStudioActivity.EXTRA_VIDEO_URI, uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Ekstrak / Edit Audio di Studio Editor Audio Pro");
            actions.add(() -> {
                Intent i = new Intent(this, AudioEditorStudioActivity.class);
                i.putExtra(AudioEditorStudioActivity.EXTRA_AUDIO_URI, uri.toString());
                startActivity(i);
                finish();
            });
        } else if (isAud) {
            labels.add("Putar Musik / Audio di Pemutar Media Universal");
            actions.add(() -> {
                Intent i = new Intent(this, UniversalMediaPlayerActivity.class);
                i.putExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_PATH, uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Edit Audio di Studio Editor Audio Pro");
            actions.add(() -> {
                Intent i = new Intent(this, AudioEditorStudioActivity.class);
                i.putExtra(AudioEditorStudioActivity.EXTRA_AUDIO_URI, uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Transkrip & Ringkas Audio Rapat / Voice Note (AI)");
            actions.add(() -> AiPowerToolsUI.handleMeetingAudioResult(this, prefs, uri));
        } else if (isArchive) {
            labels.add("Buka dan Ekstrak Arsip di File Manager Pro");
            actions.add(() -> {
                if (!AuthManager.isPremiumActive(this)) {
                    AuthManager.showPremiumRequiredDialog(this, "File Manager Pro", this::finish);
                    return;
                }
                Intent i = new Intent(this, FileManagerActivity.class);
                i.putExtra(FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_EXPLORER);
                if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
                    i.putExtra(FileManagerActivity.EXTRA_OPEN_ARCHIVE, uri.getPath());
                }
                startActivity(i);
                finish();
            });
        } else if (isApk) {
            labels.add("Buka di APK Installer Resmi Smart Tools");
            actions.add(() -> {
                if (!AuthManager.isPremiumActive(this)) {
                    AuthManager.showPremiumRequiredDialog(this, "File Manager Pro", this::finish);
                    return;
                }
                Intent i = new Intent(this, FileManagerActivity.class);
                i.putExtra(FileManagerActivity.EXTRA_MODE, FileManagerActivity.MODE_EXPLORER);
                if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
                    i.putExtra(FileManagerActivity.EXTRA_OPEN_APK, uri.getPath());
                }
                startActivity(i);
                finish();
            });
        } else if (isPdf) {
            labels.add("Buka di Pembaca PDF Anas (OCR Offline + TTS)");
            actions.add(() -> {
                Intent i = new Intent(this, PdfReaderActivity.class);
                i.putExtra("extra_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Ekstrak Teks PDF ke Microsoft Word Pro");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });
        } else if (isSheet) {
            labels.add("Buka di Microsoft Excel & Spreadsheet Pro");
            actions.add(() -> {
                Intent i = new Intent(this, SpreadsheetStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Buka di Editor Teks & Kode");
            actions.add(() -> {
                Intent i = new Intent(this, CodeTextEditorActivity.class);
                i.setData(uri);
                startActivity(i);
                finish();
            });
        } else if (isSlide) {
            labels.add("Buka di Microsoft PowerPoint Pro");
            actions.add(() -> {
                Intent i = new Intent(this, PresentationStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Ekstrak Teks Slide ke Word Pro");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });
        } else if (isWordDoc) {
            labels.add("Buka di Microsoft Word Pro");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Buka di Pembaca PDF / Dokumen (TTS)");
            actions.add(() -> {
                Intent i = new Intent(this, PdfReaderActivity.class);
                i.putExtra("extra_uri", uri.toString());
                startActivity(i);
                finish();
            });
        } else if (isTextCode) {
            labels.add("Buka di Keyboard Editor Anas (Kode & Teks)");
            actions.add(() -> {
                Intent i = new Intent(this, CodeTextEditorActivity.class);
                i.setData(uri);
                startActivity(i);
                finish();
            });

            labels.add("Buka di Microsoft Word Pro");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Bedah Isi Berkas di Chat AI");
            actions.add(() -> {
                Intent i = new Intent(this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                i.putExtra("open_tool", "chat_with_file");
                i.putExtra("extra_uri", uri.toString());
                startActivity(i);
                finish();
            });
        } else {
            labels.add("Buka di Pembaca Dokumen / PDF Anas");
            actions.add(() -> {
                Intent i = new Intent(this, PdfReaderActivity.class);
                i.putExtra("extra_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Buka di Microsoft Word Pro");
            actions.add(() -> {
                Intent i = new Intent(this, DocumentStudioActivity.class);
                i.putExtra("extra_open_uri", uri.toString());
                startActivity(i);
                finish();
            });

            labels.add("Buka di Editor Teks & Kode");
            actions.add(() -> {
                Intent i = new Intent(this, CodeTextEditorActivity.class);
                i.setData(uri);
                startActivity(i);
                finish();
            });

            labels.add("Analisis sebagai Gambar di AI Vision");
            actions.add(() -> AiPowerToolsUI.launchVisionChooser(this, uri));
        }

        if (companionText != null && !companionText.trim().isEmpty()) {
            final String url = extractFirstUrl(companionText);
            if (url != null) {
                labels.add("Unduh Tautan di Pengunduh Pro");
                actions.add(() -> {
                    Intent i = new Intent(this, MediaDownloaderActivity.class);
                    i.putExtra("extra_url", url);
                    startActivity(i);
                    finish();
                });
            }
        }

        presentActionDialog("Buka / Olah: " + name, labels, actions);
    }

    private void presentActionDialog(String title, ArrayList<String> labels, ArrayList<Runnable> actions) {
        final boolean[] picked = {false};
        AlertDialog dlg = UiKit.dialog(this, prefs)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    picked[0] = true;
                    actions.get(which).run();
                })
                .setNegativeButton("Batal", (d, w) -> finish())
                .create();
        dlg.setOnCancelListener(d -> {
            if (!picked[0]) finish();
        });
        dlg.setOnDismissListener(d -> {
            if (!picked[0]) finish();
        });
        dlg.show();
    }

    private static boolean hasAnyExt(String lower, String... exts) {
        for (String e : exts) {
            if (lower.endsWith(e)) return true;
        }
        return false;
    }

    private static String extractFirstUrl(String text) {
        if (text == null) return null;
        Matcher m = URL_PATTERN.matcher(text);
        return m.find() ? m.group(1) : null;
    }
}
