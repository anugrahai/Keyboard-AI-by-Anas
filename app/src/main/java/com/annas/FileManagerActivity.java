package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * File Manager Pro All-in-One (Ringan, Bersih, Ramah Pemula & Tunanetra):
 * - Header 1 baris rapi (Kembali | Judul | Cari | Menu) tanpa tombol bertumpuk.
 * - Beranda langsung menampilkan Penyimpanan Utama, Unduhan, Gambar, Audio, Video, Dokumen, File Terbaru, Folder Smart Tools, & Backup APK.
 * - Klik biasa langsung buka folder/berkas. Klik lama langsung masuk mode tanda centang (atau via Menu -> Pilih Banyak).
 * - Dilengkapi Backup APK ke folder `Smart Tools and Typing AI by Anas/Backup APK` atau Bagikan APK langsung ke WA tanpa backup.
 */
public class FileManagerActivity extends Activity {

    public static final String EXTRA_MODE = "fm_mode"; // explorer | pick_file | pick_folder | save_file
    public static final String EXTRA_FILTER = "fm_filter";
    public static final String EXTRA_DEFAULT_NAME = "fm_default_name";
    public static final String EXTRA_TITLE = "fm_title";
    public static final String EXTRA_INITIAL_DIR = "fm_initial_dir";
    public static final String EXTRA_OPEN_ARCHIVE = "fm_open_archive";
    public static final String EXTRA_OPEN_APK = "fm_open_apk";

    public static final String MODE_EXPLORER = "explorer";
    public static final String MODE_PICK_FILE = "pick_file";
    public static final String MODE_PICK_FOLDER = "pick_folder";
    public static final String MODE_SAVE_FILE = "save_file";

    private static final int SORT_NAME_ASC = 0;
    private static final int SORT_NAME_DESC = 1;
    private static final int SORT_DATE_DESC = 2;
    private static final int SORT_SIZE_DESC = 3;
    private static final int SORT_TYPE_ASC = 4;

    private static final class ApkEntry {
        final String appName;
        final String packageName;
        final String versionName;
        final String sourceApkPath;
        final long sizeBytes;
        final boolean isSystemApp;

        ApkEntry(String appName, String packageName, String versionName, String sourceApkPath, long sizeBytes, boolean isSystemApp) {
            this.appName = appName;
            this.packageName = packageName;
            this.versionName = versionName;
            this.sourceApkPath = sourceApkPath;
            this.sizeBytes = sizeBytes;
            this.isSystemApp = isSystemApp;
        }

        String buildFileName() {
            String safeApp = appName.replaceAll("[^a-zA-Z0-9._-]", "_");
            String safeVer = versionName.replaceAll("[^a-zA-Z0-9._-]", "_");
            if (safeApp.isEmpty()) safeApp = packageName;
            return safeApp + "_v" + safeVer + ".apk";
        }
    }

    private static final class EntryRow {
        final String label;
        final String subtitle;
        final File file;
        final ApkEntry apkEntry;
        final Runnable action;
        final boolean isInfoOnly;

        EntryRow(String label, String subtitle, File file, ApkEntry apkEntry, Runnable action, boolean isInfoOnly) {
            this.label = label;
            this.subtitle = subtitle;
            this.file = file;
            this.apkEntry = apkEntry;
            this.action = action;
            this.isInfoOnly = isInfoOnly;
        }
    }

    private SharedPreferences uiPrefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService bgExec = Executors.newCachedThreadPool();
    private final AtomicInteger loadGen = new AtomicInteger(0);

    private File primaryRoot;
    private File currentDir;
    private boolean showingHome = false;
    private boolean showingRecent = false;
    private boolean showingApkBackup = false;
    private boolean includeSystemApks = false;
    private String activeCategoryKey = null;
    private String activeCategoryTitle = null;

    private String mode = MODE_EXPLORER;
    private String activeFilter = "all";
    private boolean filterEnabled = false;
    private int sortMode = SORT_NAME_ASC;
    private boolean showHidden = false;
    private boolean searchVisible = false;

    private TextView titleView, pathLabel;
    private EditText searchBox, saveNameBox;
    private LinearLayout searchBarBox, bottomMultiBar, bottomApkBar, bottomPasteBar;
    private Button btnSearchToggle, btnMenu, btnSelectAllTop, btnPasteNow;
    private ListView listView;
    private FileRowAdapter adapter;

    private final List<File> currentFiles = new ArrayList<>();
    private final List<ApkEntry> currentApks = new ArrayList<>();
    private final List<EntryRow> visibleRows = new ArrayList<>();
    private final List<File> directoryHistory = new ArrayList<>();

    private final Set<String> selectedKeys = new HashSet<>();
    private boolean multiSelectMode = false;

    private final List<File> clipFiles = new ArrayList<>();
    private boolean clipCutMode = false;
    private boolean needRefreshOnResume = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        uiPrefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, uiPrefs);

        Intent intent = getIntent();
        if (intent != null) {
            if (intent.getBooleanExtra("pick_folder_only", false)) {
                mode = MODE_PICK_FOLDER;
            } else {
                String m = intent.getStringExtra(EXTRA_MODE);
                if (!TextUtils.isEmpty(m)) mode = m;
                else if (intent.hasExtra(EXTRA_FILTER) || intent.hasExtra(EXTRA_DEFAULT_NAME)) mode = MODE_PICK_FILE;
                else mode = MODE_EXPLORER;
            }
            String flt = intent.getStringExtra(EXTRA_FILTER);
            if (flt != null && !flt.trim().isEmpty()) activeFilter = flt.trim().toLowerCase(Locale.ROOT);
        }
        filterEnabled = !"all".equals(activeFilter) && MODE_PICK_FILE.equals(mode);
        primaryRoot = Environment.getExternalStorageDirectory();

        if (MODE_EXPLORER.equals(mode) && !AuthManager.isPremiumActive(this)) {
            AuthManager.showPremiumRequiredDialog(this, "File Manager Pro", null);
            Toast.makeText(this, "File Manager Pro khusus Anggota Premium.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        buildUi();
        if (hasStorageAccess()) {
            OfficeUtils.ensureAllWorkspaceFolders(this);
            startInitialView();
        } else {
            requestStorageAccess();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (needRefreshOnResume && hasStorageAccess() && !showingHome) {
            needRefreshOnResume = false;
            refreshCurrentView(true);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        loadGen.incrementAndGet();
        bgExec.shutdownNow();
    }

    private void startInitialView() {
        Intent it = getIntent();
        String archPath = it != null ? it.getStringExtra(EXTRA_OPEN_ARCHIVE) : null;
        String apkPath = it != null ? it.getStringExtra(EXTRA_OPEN_APK) : null;
        String initPath = it != null ? it.getStringExtra(EXTRA_INITIAL_DIR) : null;

        if (!TextUtils.isEmpty(initPath)) {
            File initF = new File(initPath.trim());
            if (initF.exists() && initF.isDirectory() && initF.canRead()) {
                showDirectory(initF, false);
                handlePostLaunchExtras(archPath, apkPath);
                return;
            }
        }
        if (MODE_EXPLORER.equals(mode)) {
            showStorageHome();
        } else {
            showDirectory(getPickerStartDirectory(), false);
        }
        handlePostLaunchExtras(archPath, apkPath);
    }

    private void handlePostLaunchExtras(String archPath, String apkPath) {
        if (!TextUtils.isEmpty(archPath)) {
            File af = new File(archPath);
            if (af.exists()) openArchiveDialog(af);
        } else if (!TextUtils.isEmpty(apkPath)) {
            File ap = new File(apkPath);
            if (ap.exists()) openApkInstallerDialog(ap);
        }
    }

    private File getPickerStartDirectory() {
        String lastPath = uiPrefs.getString("fm_last_dir", "");
        if (!lastPath.isEmpty()) {
            File f = new File(lastPath);
            if (f.exists() && f.isDirectory() && f.canRead()) return f;
        }
        return primaryRoot;
    }

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission("android.permission.READ_EXTERNAL_STORAGE")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // =========================================================================
    // UI SUPER RINGKAS & BERSIH (1 HEADER + DAFTAR BERSIH + 1 BAR BAWAH SAAT AKTIF)
    // =========================================================================

    private void buildUi() {
        int bg = UiKit.bg(uiPrefs);
        int surface = UiKit.surface(uiPrefs);
        int surfaceAlt = UiKit.surfaceAlt(uiPrefs);
        int txt = UiKit.textPrimary(uiPrefs);
        int border = UiKit.border(uiPrefs);
        int p = UiKit.dp(this, 10);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        final int baseBottomPad = UiKit.dp(this, 22);
        root.setPadding(p, UiKit.dp(this, 8), p, baseBottomPad);
        if (Build.VERSION.SDK_INT >= 20) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                int sysBottom = insets != null ? insets.getSystemWindowInsetBottom() : 0;
                int sysTop = insets != null ? insets.getSystemWindowInsetTop() : 0;
                v.setPadding(p, Math.max(UiKit.dp(this, 8), sysTop + UiKit.dp(this, 4)), p, baseBottomPad + sysBottom);
                return insets;
            });
        }

        // 1 Baris Header: [Kembali] [Judul] [Cari] [Menu]
        LinearLayout headerBar = new LinearLayout(this);
        headerBar.setOrientation(LinearLayout.HORIZONTAL);
        headerBar.setGravity(Gravity.CENTER_VERTICAL);
        headerBar.setPadding(0, 0, 0, UiKit.dp(this, 4));

        Button btnBack = UiKit.makePillButton(this, "Kembali", surfaceAlt, txt, v -> navigateBackOneStep());
        headerBar.addView(btnBack);

        String customTitle = getIntent() != null ? getIntent().getStringExtra(EXTRA_TITLE) : null;
        titleView = new TextView(this);
        if (!TextUtils.isEmpty(customTitle)) titleView.setText(customTitle.trim());
        else if (MODE_PICK_FOLDER.equals(mode)) titleView.setText("Pilih Folder");
        else if (MODE_SAVE_FILE.equals(mode)) titleView.setText("Simpan Berkas");
        else if (MODE_PICK_FILE.equals(mode)) titleView.setText("Pilih Berkas");
        else titleView.setText("File Manager");
        titleView.setTextColor(txt);
        titleView.setTextSize(17);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setPadding(UiKit.dp(this, 10), 0, UiKit.dp(this, 6), 0);
        headerBar.addView(titleView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnSearchToggle = UiKit.makePillButton(this, "Cari", surfaceAlt, txt, v -> toggleSearchBox());
        btnSearchToggle.setTextSize(12);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.rightMargin = UiKit.dp(this, 6);
        headerBar.addView(btnSearchToggle, sLp);

        btnMenu = UiKit.makePillButton(this, "Menu", UiKit.ACCENT_AI, Color.WHITE, v -> showTopMenuDialog());
        btnMenu.setTextSize(12);
        btnMenu.setContentDescription("Menu File Manager");
        headerBar.addView(btnMenu);

        btnSelectAllTop = UiKit.makePillButton(this, "Pilih Semua", UiKit.ACCENT_OFFICE, Color.WHITE, v -> toggleSelectAll());
        btnSelectAllTop.setTextSize(12);
        btnSelectAllTop.setContentDescription("Pilih atau batal pilih semua item");
        btnSelectAllTop.setVisibility(View.GONE);
        headerBar.addView(btnSelectAllTop);
        root.addView(headerBar);

        // Baris Path Tipis
        pathLabel = new TextView(this);
        pathLabel.setTextColor(UiKit.textMuted(uiPrefs));
        pathLabel.setTextSize(12);
        pathLabel.setSingleLine(true);
        pathLabel.setEllipsize(TextUtils.TruncateAt.START);
        pathLabel.setPadding(UiKit.dp(this, 2), 0, UiKit.dp(this, 2), UiKit.dp(this, 6));
        root.addView(pathLabel);

        // Kotak Cari (Tersembunyi sampai tombol Cari diketuk)
        searchBarBox = new LinearLayout(this);
        searchBarBox.setOrientation(LinearLayout.HORIZONTAL);
        searchBarBox.setGravity(Gravity.CENTER_VERTICAL);
        searchBarBox.setPadding(0, 0, 0, UiKit.dp(this, 6));
        searchBarBox.setVisibility(View.GONE);

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setHint("Ketik nama berkas atau aplikasi...");
        UiKit.styleEditText(this, searchBox, uiPrefs);
        searchBarBox.addView(searchBox, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (MODE_EXPLORER.equals(mode)) {
            Button btnDeep = UiKit.makePillButton(this, "Cari Semua", UiKit.ACCENT_AI_ALT, Color.WHITE, v -> runRecursiveSearch());
            btnDeep.setTextSize(12);
            LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dLp.leftMargin = UiKit.dp(this, 6);
            searchBarBox.addView(btnDeep, dLp);
        }
        root.addView(searchBarBox);

        // Daftar Item Bersih & Scroll Mulus
        listView = new ListView(this);
        listView.setBackground(UiKit.roundedBox(surface, border, UiKit.dp(this, 10), UiKit.dp(this, 1)));
        listView.setDividerHeight(UiKit.dp(this, 1));
        listView.setFastScrollEnabled(true);
        listView.setSmoothScrollbarEnabled(true);
        listView.setScrollingCacheEnabled(false);
        listView.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        adapter = new FileRowAdapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Bar Bawah 1: Aksi Mode Centang Berkas (diangkat nyaman di atas navigasi sistem)
        bottomMultiBar = new LinearLayout(this);
        bottomMultiBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomMultiBar.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        bottomMultiBar.setVisibility(View.GONE);
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Salin", "Salin item terpilih", UiKit.ACCENT_AI, Color.WHITE, v -> stageClipboard(false)));
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Pindah", "Pindah item terpilih", UiKit.ACCENT_WARM, Color.WHITE, v -> stageClipboard(true)));
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Bagikan", "Bagikan item terpilih", UiKit.ACCENT_OFFICE, Color.WHITE, v -> shareSelectedFiles()));
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Hapus", "Hapus item terpilih", UiKit.ACCENT_DANGER, Color.WHITE, v -> deleteSelectedDialog()));
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Lainnya", "Ganti nama, kompres, atau properti", surfaceAlt, txt, v -> showSelectedMoreDialog()));
        bottomMultiBar.addView(OfficeUtils.makeRowButton(this, "Batal", "Keluar dari mode centang", surfaceAlt, txt, v -> exitMultiSelectMode()));
        LinearLayout.LayoutParams barLp1 = new LinearLayout.LayoutParams(-1, -2);
        barLp1.bottomMargin = UiKit.dp(this, 6);
        root.addView(bottomMultiBar, barLp1);

        // Bar Bawah 2: Aksi Mode Centang Backup APK
        bottomApkBar = new LinearLayout(this);
        bottomApkBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomApkBar.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        bottomApkBar.setVisibility(View.GONE);
        bottomApkBar.addView(OfficeUtils.makeRowButton(this, "Backup APK", "Simpan APK terpilih ke Smart Tools/Backup APK", UiKit.ACCENT_OFFICE, Color.WHITE, v -> backupSelectedApks()));
        bottomApkBar.addView(OfficeUtils.makeRowButton(this, "Bagikan APK", "Langsung bagikan APK ke WhatsApp atau lainnya", UiKit.ACCENT_AI, Color.WHITE, v -> shareSelectedApksDirect()));
        bottomApkBar.addView(OfficeUtils.makeRowButton(this, "Batal", "Keluar dari mode centang", surfaceAlt, txt, v -> exitMultiSelectMode()));
        LinearLayout.LayoutParams barLp2 = new LinearLayout.LayoutParams(-1, -2);
        barLp2.bottomMargin = UiKit.dp(this, 6);
        root.addView(bottomApkBar, barLp2);

        // Bar Bawah 3: Banner Tempel Salinan/Pindahan
        bottomPasteBar = new LinearLayout(this);
        bottomPasteBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomPasteBar.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 10));
        bottomPasteBar.setVisibility(View.GONE);
        btnPasteNow = UiKit.makePillButton(this, "Tempel di Sini", UiKit.ACCENT_OFFICE, Color.WHITE, v -> executePasteIntoCurrentDir());
        Button btnCancelPaste = UiKit.makePillButton(this, "Batal", surfaceAlt, txt, v -> clearClipboard());
        bottomPasteBar.addView(btnPasteNow, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f));
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cpLp.leftMargin = UiKit.dp(this, 6);
        bottomPasteBar.addView(btnCancelPaste, cpLp);
        LinearLayout.LayoutParams barLp3 = new LinearLayout.LayoutParams(-1, -2);
        barLp3.bottomMargin = UiKit.dp(this, 6);
        root.addView(bottomPasteBar, barLp3);

        // Footer Khusus Mode Picker
        if (MODE_PICK_FOLDER.equals(mode)) {
            Button btnOkBottom = new Button(this);
            btnOkBottom.setText("OK - Pilih Folder Ini");
            UiKit.styleButton(this, btnOkBottom, UiKit.ACCENT_OFFICE);
            btnOkBottom.setOnClickListener(v -> returnFolder());
            root.addView(btnOkBottom);
        } else if (MODE_SAVE_FILE.equals(mode)) {
            LinearLayout saveCard = UiKit.makeCard(this, uiPrefs);
            saveCard.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 10), UiKit.dp(this, 10), UiKit.dp(this, 10));
            saveNameBox = new EditText(this);
            saveNameBox.setSingleLine(true);
            String defName = getIntent() != null ? getIntent().getStringExtra(EXTRA_DEFAULT_NAME) : null;
            if (defName == null || defName.trim().isEmpty()) defName = "berkas_baru.txt";
            saveNameBox.setText(defName.trim());
            UiKit.styleEditText(this, saveNameBox, uiPrefs);
            saveCard.addView(saveNameBox);
            Button btnSaveHere = new Button(this);
            btnSaveHere.setText("Simpan di Sini");
            UiKit.styleButton(this, btnSaveHere, UiKit.ACCENT_OFFICE);
            btnSaveHere.setOnClickListener(v -> confirmSaveHere());
            saveCard.addView(btnSaveHere);
            root.addView(saveCard);
        }

        searchBox.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (showingApkBackup) filterAndShowApks(s.toString());
                else if (!showingHome) applyFilterAndSort(s.toString());
            }
            public void afterTextChanged(Editable e) {}
        });

        setContentView(root);
        updateBottomBarsVisibility();
    }

    private final class FileRowAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleRows.size(); }
        @Override public Object getItem(int position) { return visibleRows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final EntryRow row = visibleRows.get(position);
            LinearLayout container = (LinearLayout) convertView;
            if (container == null) {
                container = new LinearLayout(FileManagerActivity.this);
                container.setOrientation(LinearLayout.HORIZONTAL);
                container.setGravity(Gravity.CENTER_VERTICAL);
                container.setPadding(UiKit.dp(FileManagerActivity.this, 14), UiKit.dp(FileManagerActivity.this, 11),
                        UiKit.dp(FileManagerActivity.this, 14), UiKit.dp(FileManagerActivity.this, 11));

                CheckBox cb = new CheckBox(FileManagerActivity.this);
                cb.setFocusable(false);
                cb.setTag("cb");
                container.addView(cb);

                LinearLayout textCol = new LinearLayout(FileManagerActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView tvName = new TextView(FileManagerActivity.this);
                tvName.setTextSize(15);
                tvName.setTypeface(null, Typeface.BOLD);
                tvName.setTextColor(UiKit.textPrimary(uiPrefs));
                tvName.setTag("name");
                TextView tvSub = new TextView(FileManagerActivity.this);
                tvSub.setTextSize(12);
                tvSub.setTextColor(UiKit.textMuted(uiPrefs));
                tvSub.setTag("sub");
                textCol.addView(tvName);
                textCol.addView(tvSub);
                container.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }

            CheckBox cb = container.findViewWithTag("cb");
            TextView tvName = container.findViewWithTag("name");
            TextView tvSub = container.findViewWithTag("sub");

            tvName.setText(row.label);
            if (TextUtils.isEmpty(row.subtitle)) {
                tvSub.setVisibility(View.GONE);
            } else {
                tvSub.setVisibility(View.VISIBLE);
                tvSub.setText(row.subtitle);
            }

            final String itemKey = getRowKey(row);
            final boolean selectable = MODE_EXPLORER.equals(mode) && multiSelectMode && itemKey != null && !row.isInfoOnly;
            cb.setVisibility(selectable ? View.VISIBLE : View.GONE);
            final LinearLayout rowView = container;
            if (selectable) {
                cb.setOnCheckedChangeListener(null);
                boolean checkedNow = selectedKeys.contains(itemKey);
                cb.setChecked(checkedNow);
                cb.setOnCheckedChangeListener((b, isChecked) -> {
                    if (isChecked) selectedKeys.add(itemKey);
                    else selectedKeys.remove(itemKey);
                    updateTitleText();
                    updateSelectAllTopButton();
                    rowView.setContentDescription(buildRowA11yText(row, true, isChecked));
                    OfficeUtils.announce(rowView, row.label + (isChecked ? " dicentang" : " batal dicentang"));
                });
            }
            rowView.setContentDescription(buildRowA11yText(row, selectable, selectable && selectedKeys.contains(itemKey)));

            rowView.setOnClickListener(v -> {
                if (selectable) {
                    cb.setChecked(!cb.isChecked());
                } else {
                    onEntryClicked(row);
                }
            });

            rowView.setOnLongClickListener(v -> {
                if (MODE_EXPLORER.equals(mode) && itemKey != null && !row.isInfoOnly) {
                    enterMultiSelectWithKey(itemKey);
                    return true;
                }
                return false;
            });
            return rowView;
        }
    }

    private static String buildRowA11yText(EntryRow row, boolean selectable, boolean checked) {
        StringBuilder sb = new StringBuilder(row.label != null ? row.label : "");
        if (!TextUtils.isEmpty(row.subtitle)) sb.append(", ").append(row.subtitle);
        if (selectable) sb.append(checked ? ", dicentang" : ", belum dicentang");
        return sb.toString();
    }

    private static String getRowKey(EntryRow row) {
        if (row.file != null) return row.file.getAbsolutePath();
        if (row.apkEntry != null) return row.apkEntry.packageName;
        return null;
    }

    // =========================================================================
    // BERANDA FILE MANAGER (SIMPEL, RAPI, MUDAH DIPAHAMI PEMULA & TUNANETRA)
    // =========================================================================

    private void showStorageHome() {
        loadGen.incrementAndGet();
        showingHome = true;
        showingRecent = false;
        showingApkBackup = false;
        activeCategoryKey = null;
        activeCategoryTitle = null;
        currentDir = null;
        exitMultiSelectMode();
        hideSearchBox();

        titleView.setText("File Manager");
        pathLabel.setText("Pilih penyimpanan atau pindai kategori di seluruh folder");

        visibleRows.clear();
        List<File> storageRoots = detectAllStorageRoots();
        for (File rootF : storageRoots) {
            String label;
            if (rootF.equals(primaryRoot)) label = "Penyimpanan Utama";
            else if (isLikelyUsbPath(rootF.getAbsolutePath())) label = "USB Drive (" + rootF.getName() + ")";
            else label = "Kartu SD (" + rootF.getName() + ")";
            visibleRows.add(new EntryRow(label, buildStorageSpaceText(rootF), rootF, null, null, false));
        }

        File dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (dlDir != null && dlDir.exists()) visibleRows.add(new EntryRow("Unduhan", "Folder Download utama", dlDir, null, null, false));

        visibleRows.add(new EntryRow("Semua Gambar", "Deteksi foto & gambar di semua folder", null, null,
                () -> loadCategoryMediaAsync("image", "Semua Gambar"), false));

        File dcimDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM);
        if (dcimDir != null && dcimDir.exists()) visibleRows.add(new EntryRow("Kamera (DCIM)", "Foto & video hasil kamera", dcimDir, null, null, false));

        visibleRows.add(new EntryRow("Semua Audio dan Musik", "Deteksi MP3, Opus, WAV, FLAC di seluruh folder termasuk Smart Keyboard", null, null,
                () -> loadCategoryMediaAsync("audio", "Audio dan Musik"), false));

        visibleRows.add(new EntryRow("Semua Video", "Deteksi MP4, MKV, AVI, MOV, WebM di seluruh folder", null, null,
                () -> loadCategoryMediaAsync("video", "Semua Video"), false));

        visibleRows.add(new EntryRow("Semua Dokumen", "Deteksi PDF, Word, Excel, Slide, TXT di seluruh folder", null, null,
                () -> loadCategoryMediaAsync("doc", "Semua Dokumen"), false));

        visibleRows.add(new EntryRow("File Terbaru", "100 berkas yang baru ditambah atau diubah", null, null, this::loadRecentFilesAsync, false));

        File smartDir = OfficeUtils.resolveBackupRoot(this);
        if (smartDir != null && smartDir.exists()) {
            visibleRows.add(new EntryRow("Folder Smart Tools", "Hasil kerja dan Backup APK", smartDir, null, null, false));
        }
        visibleRows.add(new EntryRow("Backup APK Aplikasi", "Cadangkan atau bagikan langsung APK aplikasi terpasang", null, null, this::openApkBackupManager, false));

        adapter.notifyDataSetChanged();
        updateBottomBarsVisibility();
        OfficeUtils.announce(listView, "Beranda File Manager");
    }

    private List<File> detectAllStorageRoots() {
        Map<String, File> unique = new LinkedHashMap<>();
        if (primaryRoot != null && primaryRoot.exists()) unique.put(primaryRoot.getAbsolutePath(), primaryRoot);
        if (Build.VERSION.SDK_INT >= 24) {
            try {
                StorageManager sm = (StorageManager) getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume vol : sm.getStorageVolumes()) {
                        File dir = null;
                        if (Build.VERSION.SDK_INT >= 30) dir = vol.getDirectory();
                        else {
                            try { dir = (File) vol.getClass().getMethod("getPathFile").invoke(vol); }
                            catch (Throwable ignored) {}
                        }
                        if (dir != null && dir.exists() && dir.canRead()) unique.put(dir.getAbsolutePath(), dir);
                    }
                }
            } catch (Throwable ignored) {}
        }
        try {
            File[] extDirs = getExternalFilesDirs(null);
            if (extDirs != null) {
                for (File f : extDirs) {
                    if (f == null) continue;
                    String p = f.getAbsolutePath();
                    int idx = p.indexOf("/Android/");
                    if (idx > 0) {
                        File root = new File(p.substring(0, idx));
                        if (root.exists() && root.canRead()) unique.put(root.getAbsolutePath(), root);
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            File[] mounts = new File("/storage").listFiles();
            if (mounts != null) {
                for (File m : mounts) {
                    String n = m.getName();
                    if ("emulated".equals(n) || "self".equals(n)) continue;
                    if (m.isDirectory() && m.canRead()) unique.put(m.getAbsolutePath(), m);
                }
            }
        } catch (Throwable ignored) {}
        return new ArrayList<>(unique.values());
    }

    private static boolean isLikelyUsbPath(String path) {
        String low = path.toLowerCase(Locale.ROOT);
        return low.contains("usb") || low.contains("otg") || low.contains("usbdisk");
    }

    private static String buildStorageSpaceText(File dir) {
        try {
            StatFs sf = new StatFs(dir.getAbsolutePath());
            long total = sf.getTotalBytes();
            long avail = sf.getAvailableBytes();
            long used = Math.max(0L, total - avail);
            return "Terpakai " + formatSizeStatic(used) + " - Tersedia " + formatSizeStatic(avail) + " - Total " + formatSizeStatic(total);
        } catch (Throwable t) {
            return "Siap dibuka";
        }
    }

    // =========================================================================
    // TOP MENU & PENCARIAN RINGAN
    // =========================================================================

    private void toggleSearchBox() {
        searchVisible = !searchVisible;
        searchBarBox.setVisibility(searchVisible ? View.VISIBLE : View.GONE);
        if (!searchVisible && searchBox != null) {
            searchBox.setText("");
        } else if (searchVisible && searchBox != null) {
            searchBox.requestFocus();
        }
    }

    private void hideSearchBox() {
        searchVisible = false;
        if (searchBarBox != null) searchBarBox.setVisibility(View.GONE);
        if (searchBox != null && searchBox.getText().length() > 0) searchBox.setText("");
    }

    private void showTopMenuDialog() {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();

        if (showingApkBackup) {
            labels.add("Pilih Banyak Aplikasi (Mode Centang)");
            acts.add(() -> {
                if (!multiSelectMode) {
                    multiSelectMode = true;
                    selectedKeys.clear();
                    updateTitleText();
                    updateBottomBarsVisibility();
                    adapter.notifyDataSetChanged();
                }
            });
            labels.add(includeSystemApks ? "Sembunyikan Aplikasi Sistem" : "Tampilkan Aplikasi Sistem");
            acts.add(() -> {
                includeSystemApks = !includeSystemApks;
                openApkBackupManager();
            });
            labels.add("Buka Folder Hasil Backup APK");
            acts.add(() -> showDirectory(getApkBackupDir(), true));
            labels.add("Kembali ke Beranda Penyimpanan");
            acts.add(this::showStorageHome);
        } else {
            if (!showingHome && MODE_EXPLORER.equals(mode)) {
                labels.add(multiSelectMode ? "Batal Pilih Banyak" : "Pilih Banyak (Mode Centang)");
                acts.add(() -> {
                    if (multiSelectMode) exitMultiSelectMode();
                    else {
                        multiSelectMode = true;
                        selectedKeys.clear();
                        updateTitleText();
                        updateBottomBarsVisibility();
                        adapter.notifyDataSetChanged();
                    }
                });
            }
            if (currentDir != null) {
                labels.add("Buat Folder Baru");
                acts.add(this::createFolderDialog);
                if (MODE_EXPLORER.equals(mode)) {
                    labels.add("Buat File Baru");
                    acts.add(this::createNewFileDialog);
                }
            }
            if (!showingHome) {
                labels.add("Urutkan Tampilan");
                acts.add(this::showSortDialog);
                labels.add(showHidden ? "Sembunyikan File Tersembunyi (.)" : "Tampilkan File Tersembunyi (.)");
                acts.add(() -> {
                    showHidden = !showHidden;
                    applyFilterAndSort(searchBox != null ? searchBox.getText().toString() : "");
                });
                if (MODE_EXPLORER.equals(mode) && currentDir != null) {
                    labels.add("Cari di Semua Subfolder");
                    acts.add(() -> {
                        if (!searchVisible) toggleSearchBox();
                        Toast.makeText(this, "Ketik kata kunci lalu ketuk Cari Semua.", Toast.LENGTH_SHORT).show();
                    });
                }
                labels.add("Segarkan Daftar");
                acts.add(() -> refreshCurrentView(false));
            }
            if (MODE_EXPLORER.equals(mode)) {
                labels.add("Backup APK Aplikasi");
                acts.add(this::openApkBackupManager);
                if (!showingHome) {
                    labels.add("Beranda Penyimpanan");
                    acts.add(this::showStorageHome);
                }
            } else if (!"all".equals(activeFilter) && MODE_PICK_FILE.equals(mode)) {
                labels.add(filterEnabled ? "Tampilkan Semua Jenis Berkas" : "Aktifkan Filter " + filterLabel());
                acts.add(() -> {
                    filterEnabled = !filterEnabled;
                    applyFilterAndSort(searchBox != null ? searchBox.getText().toString() : "");
                });
            }
        }

        UiKit.dialog(this, uiPrefs)
                .setTitle("Menu")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Tutup", null)
                .show();
    }

    // =========================================================================
    // BACKUP APK APLIKASI TERPASANG (SIMPAN KE SMART TOOLS/BACKUP APK ATAU BAGIKAN LANGSUNG)
    // =========================================================================

    private File getApkBackupDir() {
        File dir = new File(OfficeUtils.resolveBackupRoot(this), "Backup APK");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void openApkBackupManager() {
        showingHome = false;
        showingRecent = false;
        activeCategoryKey = null;
        activeCategoryTitle = null;
        showingApkBackup = true;
        currentDir = null;
        exitMultiSelectMode();
        hideSearchBox();

        titleView.setText("Backup APK");
        pathLabel.setText("Ketuk aplikasi untuk backup atau bagikan ke WA. Klik lama untuk pilih banyak.");

        final int gen = loadGen.incrementAndGet();
        visibleRows.clear();
        visibleRows.add(new EntryRow("Memuat daftar aplikasi...", "Mohon tunggu sebentar", null, null, null, true));
        adapter.notifyDataSetChanged();
        updateBottomBarsVisibility();

        bgExec.submit(() -> {
            List<ApkEntry> list = new ArrayList<>();
            try {
                PackageManager pm = getPackageManager();
                List<ApplicationInfo> apps = pm.getInstalledApplications(0);
                for (ApplicationInfo ai : apps) {
                    if (ai == null || TextUtils.isEmpty(ai.sourceDir)) continue;
                    boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    if (!includeSystemApks && isSys) continue;
                    File srcApk = new File(ai.sourceDir);
                    if (!srcApk.exists() || !srcApk.canRead()) continue;
                    CharSequence lbl = ai.loadLabel(pm);
                    String name = lbl != null && lbl.length() > 0 ? lbl.toString() : ai.packageName;
                    String ver = "1.0";
                    try {
                        PackageInfo pi = pm.getPackageInfo(ai.packageName, 0);
                        if (pi != null && !TextUtils.isEmpty(pi.versionName)) ver = pi.versionName;
                    } catch (Throwable ignored) {}
                    list.add(new ApkEntry(name, ai.packageName, ver, ai.sourceDir, srcApk.length(), isSys));
                }
                Collections.sort(list, (a, b) -> a.appName.compareToIgnoreCase(b.appName));
            } catch (Throwable ignored) {}

            mainHandler.post(() -> {
                if (loadGen.get() != gen || isFinishing()) return;
                currentApks.clear();
                currentApks.addAll(list);
                filterAndShowApks("");
                OfficeUtils.announce(listView, list.size() + " aplikasi tersedia untuk backup APK");
            });
        });
    }

    private void filterAndShowApks(String query) {
        visibleRows.clear();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (ApkEntry a : currentApks) {
            if (!q.isEmpty() && !a.appName.toLowerCase(Locale.ROOT).contains(q)
                    && !a.packageName.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            String sub = "Versi " + a.versionName + " - " + formatSizeStatic(a.sizeBytes)
                    + (a.isSystemApp ? " - Sistem" : "");
            visibleRows.add(new EntryRow(a.appName, sub, null, a, null, false));
        }
        if (visibleRows.isEmpty()) {
            visibleRows.add(new EntryRow("Tidak ada aplikasi yang cocok", "", null, null, null, true));
        }
        adapter.notifyDataSetChanged();
    }

    private void onApkEntryClicked(final ApkEntry entry) {
        final String[] opts = {
                "Backup ke Folder Smart Tools / Backup APK",
                "Bagikan APK Langsung (ke WhatsApp / Lainnya)",
                "Buka Folder Hasil Backup APK"
        };
        UiKit.dialog(this, uiPrefs)
                .setTitle(entry.appName + " (v" + entry.versionName + ")")
                .setItems(opts, (d, w) -> {
                    if (w == 0) {
                        backupApksAsync(Collections.singletonList(entry));
                    } else if (w == 1) {
                        shareApksDirectAsync(Collections.singletonList(entry));
                    } else {
                        showDirectory(getApkBackupDir(), true);
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private List<ApkEntry> collectSelectedApks() {
        List<ApkEntry> out = new ArrayList<>();
        for (ApkEntry a : currentApks) {
            if (selectedKeys.contains(a.packageName)) out.add(a);
        }
        return out;
    }

    private void backupSelectedApks() {
        List<ApkEntry> sel = collectSelectedApks();
        if (sel.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu aplikasi.", Toast.LENGTH_SHORT).show();
            return;
        }
        backupApksAsync(sel);
    }

    private void shareSelectedApksDirect() {
        List<ApkEntry> sel = collectSelectedApks();
        if (sel.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu aplikasi.", Toast.LENGTH_SHORT).show();
            return;
        }
        shareApksDirectAsync(sel);
    }

    private void backupApksAsync(final List<ApkEntry> entries) {
        final File outDir = getApkBackupDir();
        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle("Membackup APK")
                .setMessage("Menyalin " + entries.size() + " APK ke Smart Tools/Backup APK...")
                .setCancelable(false)
                .create();
        wait.show();

        bgExec.submit(() -> {
            int ok = 0;
            File lastOut = null;
            try {
                for (ApkEntry e : entries) {
                    File src = new File(e.sourceApkPath);
                    if (!src.exists()) continue;
                    File dst = new File(outDir, e.buildFileName());
                    copyFileBytes(src, dst);
                    lastOut = dst;
                    ok++;
                }
            } catch (Throwable ignored) {}
            final int done = ok;
            final File savedExample = lastOut;
            mainHandler.post(() -> {
                try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                if (multiSelectMode) exitMultiSelectMode();
                String msg = done + " APK berhasil dibackup ke " + outDir.getAbsolutePath();
                UiKit.dialog(this, uiPrefs)
                        .setTitle("Backup APK Selesai")
                        .setMessage(msg)
                        .setPositiveButton("Buka Folder Backup", (d, w) -> showDirectory(outDir, true))
                        .setNeutralButton(savedExample != null ? "Bagikan APK" : "Oke", (d, w) -> {
                            if (savedExample != null) OfficeUtils.shareLocalFile(this, savedExample, savedExample.getName());
                        })
                        .setNegativeButton("Tutup", null)
                        .show();
            });
        });
    }

    private void shareApksDirectAsync(final List<ApkEntry> entries) {
        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle("Menyiapkan APK untuk Dibagikan")
                .setMessage("Menyiapkan " + entries.size() + " berkas APK tanpa menyimpan backup...")
                .setCancelable(false)
                .create();
        wait.show();

        bgExec.submit(() -> {
            final ArrayList<Uri> uris = new ArrayList<>();
            String singleName = null;
            try {
                File exportDir = new File(getCacheDir(), "shared_exports");
                if (!exportDir.exists()) exportDir.mkdirs();
                for (ApkEntry e : entries) {
                    File src = new File(e.sourceApkPath);
                    if (!src.exists()) continue;
                    String fn = e.buildFileName();
                    File staged = new File(exportDir, fn);
                    copyFileBytes(src, staged);
                    uris.add(Uri.parse("content://" + ExportFileProvider.AUTHORITY + "/" + Uri.encode(fn)));
                    singleName = fn;
                }
            } catch (Throwable ignored) {}
            final String sName = singleName;
            mainHandler.post(() -> {
                try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                if (multiSelectMode) exitMultiSelectMode();
                if (uris.isEmpty()) {
                    Toast.makeText(this, "APK tidak dapat disiapkan.", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent share;
                if (uris.size() == 1) {
                    share = new Intent(Intent.ACTION_SEND);
                    share.setType("application/vnd.android.package-archive");
                    share.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                    if (sName != null) share.putExtra(Intent.EXTRA_SUBJECT, sName);
                } else {
                    share = new Intent(Intent.ACTION_SEND_MULTIPLE);
                    share.setType("application/vnd.android.package-archive");
                    share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                }
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share, "Bagikan APK"));
            });
        });
    }

    // =========================================================================
    // MUAT DIRECTORY & FILE TERBARU
    // =========================================================================

    private void showDirectory(final File dir, final boolean pushHistory) {
        if (dir == null || !dir.exists() || !dir.isDirectory() || !dir.canRead()) {
            Toast.makeText(this, "Folder tidak dapat dibaca", Toast.LENGTH_SHORT).show();
            return;
        }
        if (pushHistory && currentDir != null && !currentDir.equals(dir)) {
            directoryHistory.add(currentDir);
        }
        showingHome = false;
        showingRecent = false;
        activeCategoryKey = null;
        activeCategoryTitle = null;
        showingApkBackup = false;
        currentDir = dir;
        exitMultiSelectMode();
        hideSearchBox();
        uiPrefs.edit().putString("fm_last_dir", dir.getAbsolutePath()).apply();

        updateTitleText();
        pathLabel.setText(formatFriendlyPath(dir));

        final int gen = loadGen.incrementAndGet();
        visibleRows.clear();
        visibleRows.add(new EntryRow("Memuat isi folder...", "Mohon tunggu sebentar", null, null, null, true));
        adapter.notifyDataSetChanged();
        updateBottomBarsVisibility();

        bgExec.submit(() -> {
            File[] listed = dir.listFiles();
            final List<File> out = listed != null ? new ArrayList<>(Arrays.asList(listed)) : new ArrayList<>();
            mainHandler.post(() -> {
                if (loadGen.get() != gen || isFinishing()) return;
                currentFiles.clear();
                currentFiles.addAll(out);
                applyFilterAndSort("");
                OfficeUtils.announce(listView, "Folder " + dir.getName() + ", " + visibleRows.size() + " item");
            });
        });
    }

    private void loadRecentFilesAsync() {
        showingHome = false;
        showingRecent = true;
        activeCategoryKey = null;
        activeCategoryTitle = null;
        showingApkBackup = false;
        currentDir = null;
        exitMultiSelectMode();
        hideSearchBox();
        titleView.setText("File Terbaru");
        pathLabel.setText("100 berkas terakhir di perangkat");

        final int gen = loadGen.incrementAndGet();
        visibleRows.clear();
        visibleRows.add(new EntryRow("Memindai file terbaru...", "Mohon tunggu sebentar", null, null, null, true));
        adapter.notifyDataSetChanged();
        updateBottomBarsVisibility();

        bgExec.submit(() -> {
            final List<File> found = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            try {
                Uri uri = MediaStore.Files.getContentUri("external");
                String[] proj = {MediaStore.Files.FileColumns.DATA};
                String order = MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
                try (Cursor c = getContentResolver().query(uri, proj, null, null, order)) {
                    if (c != null) {
                        while (c.moveToNext() && found.size() < 120) {
                            String p = c.getString(0);
                            if (TextUtils.isEmpty(p)) continue;
                            File f = new File(p);
                            if (f.isFile() && f.exists() && seen.add(f.getAbsolutePath())) found.add(f);
                        }
                    }
                }
            } catch (Throwable ignored) {}

            File[] quickRoots = {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    OfficeUtils.resolveBackupRoot(this)
            };
            for (File qr : quickRoots) {
                if (qr != null && qr.isDirectory()) {
                    File[] kids = qr.listFiles();
                    if (kids != null) {
                        for (File k : kids) {
                            if (k.isFile() && seen.add(k.getAbsolutePath())) found.add(k);
                        }
                    }
                }
            }
            Collections.sort(found, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            final List<File> trimmed = found.size() > 100 ? new ArrayList<>(found.subList(0, 100)) : found;

            mainHandler.post(() -> {
                if (loadGen.get() != gen || isFinishing()) return;
                currentFiles.clear();
                currentFiles.addAll(trimmed);
                sortMode = SORT_DATE_DESC;
                applyFilterAndSort("");
                OfficeUtils.announce(listView, "File Terbaru, " + visibleRows.size() + " berkas");
            });
        });
    }

    private void loadCategoryMediaAsync(final String categoryKey, final String title) {
        showingHome = false;
        showingRecent = true;
        showingApkBackup = false;
        activeCategoryKey = categoryKey;
        activeCategoryTitle = title;
        currentDir = null;
        exitMultiSelectMode();
        hideSearchBox();
        titleView.setText(title);
        pathLabel.setText("Memindai seluruh folder perangkat...");

        final int gen = loadGen.incrementAndGet();
        visibleRows.clear();
        visibleRows.add(new EntryRow("Memindai " + title + "...", "Mencari di seluruh penyimpanan dan subfolder", null, null, null, true));
        adapter.notifyDataSetChanged();
        updateBottomBarsVisibility();

        bgExec.submit(() -> {
            final List<File> found = new ArrayList<>();
            final Set<String> seen = new HashSet<>();
            final int maxItems = 1500;

            try {
                Uri uri = MediaStore.Files.getContentUri("external");
                String[] proj = {MediaStore.Files.FileColumns.DATA};
                String order = MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC";
                try (Cursor c = getContentResolver().query(uri, proj, null, null, order)) {
                    if (c != null) {
                        while (c.moveToNext() && found.size() < maxItems) {
                            if (loadGen.get() != gen) return;
                            String p = c.getString(0);
                            if (TextUtils.isEmpty(p)) continue;
                            File f = new File(p);
                            if (!matchesCategory(categoryKey, f.getName())) continue;
                            if (f.isFile() && f.exists() && seen.add(f.getAbsolutePath())) found.add(f);
                        }
                    }
                }
            } catch (Throwable ignored) {}

            // Pindai langsung seluruh folder utama + kartu SD + USB + Smart Keyboard + WhatsApp
            List<File> roots = detectAllStorageRoots();
            for (File root : roots) {
                if (loadGen.get() != gen || found.size() >= maxItems) break;
                scanCategoryRecursive(root, categoryKey, found, seen, maxItems, 0, gen);
            }
            if (primaryRoot != null) {
                File waMedia = new File(primaryRoot, "Android/media/com.whatsapp/WhatsApp/Media");
                if (waMedia.isDirectory()) {
                    scanCategoryRecursive(waMedia, categoryKey, found, seen, maxItems, 0, gen);
                }
                File waBizMedia = new File(primaryRoot, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media");
                if (waBizMedia.isDirectory()) {
                    scanCategoryRecursive(waBizMedia, categoryKey, found, seen, maxItems, 0, gen);
                }
            }

            Collections.sort(found, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            mainHandler.post(() -> {
                if (loadGen.get() != gen || isFinishing()) return;
                currentFiles.clear();
                currentFiles.addAll(found);
                sortMode = SORT_DATE_DESC;
                applyFilterAndSort("");
                int count = found.size();
                pathLabel.setText(count + " berkas ditemukan di seluruh folder");
                OfficeUtils.announce(listView, title + ", " + count + " berkas ditemukan");
            });
        });
    }

    private void scanCategoryRecursive(File dir, String categoryKey, List<File> out, Set<String> seen, int maxItems, int depth, int gen) {
        if (dir == null || depth > 5 || out.size() >= maxItems || loadGen.get() != gen) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (out.size() >= maxItems || loadGen.get() != gen) return;
            String nm = f.getName();
            if (!showHidden && nm.startsWith(".")) continue;
            if (f.isDirectory()) {
                // Hindari Android/data & obb sistem agar cepat, tapi tetap tembus Android/media bila dipanggil langsung
                if (depth == 0 && "Android".equals(nm)) continue;
                scanCategoryRecursive(f, categoryKey, out, seen, maxItems, depth + 1, gen);
            } else if (f.isFile() && matchesCategory(categoryKey, nm)) {
                if (seen.add(f.getAbsolutePath())) out.add(f);
            }
        }
    }

    private static boolean matchesCategory(String categoryKey, String name) {
        if (TextUtils.isEmpty(name)) return false;
        String l = name.toLowerCase(Locale.ROOT);
        if ("audio".equals(categoryKey)) return UniversalMediaPlayerActivity.isAudioFileName(l);
        if ("video".equals(categoryKey)) return UniversalMediaPlayerActivity.isVideoFileName(l);
        if ("image".equals(categoryKey)) return isImageFile(l);
        if ("doc".equals(categoryKey)) {
            return l.endsWith(".pdf") || l.endsWith(".docx") || l.endsWith(".docm") || l.endsWith(".doc")
                    || l.endsWith(".xlsx") || l.endsWith(".xlsm") || l.endsWith(".xls")
                    || l.endsWith(".pptx") || l.endsWith(".pptm") || l.endsWith(".ppt")
                    || l.endsWith(".odt") || l.endsWith(".ods") || l.endsWith(".odp")
                    || l.endsWith(".rtf") || l.endsWith(".txt") || l.endsWith(".csv")
                    || l.endsWith(".md") || l.endsWith(".json") || l.endsWith(".lua") || l.endsWith(".java");
        }
        return false;
    }

    private void runRecursiveSearch() {
        final String q = searchBox != null ? searchBox.getText().toString().trim().toLowerCase(Locale.ROOT) : "";
        if (q.isEmpty()) {
            Toast.makeText(this, "Ketik kata kunci dulu.", Toast.LENGTH_SHORT).show();
            return;
        }
        final File searchRoot = currentDir != null ? currentDir : primaryRoot;
        if (searchRoot == null) return;
        showingHome = false;
        showingRecent = true;
        showingApkBackup = false;
        titleView.setText("Hasil Cari: " + q);
        pathLabel.setText("Mencari di " + searchRoot.getName());

        final int gen = loadGen.incrementAndGet();
        visibleRows.clear();
        visibleRows.add(new EntryRow("Mencari di subfolder...", "Mohon tunggu", null, null, null, true));
        adapter.notifyDataSetChanged();

        bgExec.submit(() -> {
            final List<File> matches = new ArrayList<>();
            searchRecursiveWalk(searchRoot, q, matches, 250, gen);
            mainHandler.post(() -> {
                if (loadGen.get() != gen || isFinishing()) return;
                currentFiles.clear();
                currentFiles.addAll(matches);
                applyFilterAndSort("");
                OfficeUtils.announce(listView, "Ditemukan " + matches.size() + " berkas untuk " + q);
            });
        });
    }

    private void searchRecursiveWalk(File dir, String query, List<File> out, int maxHits, int gen) {
        if (out.size() >= maxHits || loadGen.get() != gen) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (out.size() >= maxHits || loadGen.get() != gen) return;
            String nm = f.getName();
            if (!showHidden && nm.startsWith(".")) continue;
            if (nm.toLowerCase(Locale.ROOT).contains(query)) out.add(f);
            if (f.isDirectory() && !nm.equals("Android")) searchRecursiveWalk(f, query, out, maxHits, gen);
        }
    }

    private void applyFilterAndSort(String query) {
        visibleRows.clear();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<File> filtered = new ArrayList<>();
        for (File f : currentFiles) {
            if (!showHidden && f.getName().startsWith(".")) continue;
            if (!matchesFilter(f)) continue;
            if (!q.isEmpty() && !f.getName().toLowerCase(Locale.ROOT).contains(q)) continue;
            filtered.add(f);
        }

        Collections.sort(filtered, (a, b) -> {
            if (!showingRecent && a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            switch (sortMode) {
                case SORT_NAME_DESC: return b.getName().compareToIgnoreCase(a.getName());
                case SORT_DATE_DESC: return Long.compare(b.lastModified(), a.lastModified());
                case SORT_SIZE_DESC: return Long.compare(b.length(), a.length());
                case SORT_TYPE_ASC: {
                    int extCmp = getExtension(a.getName()).compareToIgnoreCase(getExtension(b.getName()));
                    return extCmp != 0 ? extCmp : a.getName().compareToIgnoreCase(b.getName());
                }
                default: return a.getName().compareToIgnoreCase(b.getName());
            }
        });

        SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy", Locale.getDefault());
        for (File f : filtered) {
            String dateStr = sdf.format(new Date(f.lastModified()));
            if (f.isDirectory()) {
                String[] kids = f.list();
                int cnt = kids != null ? kids.length : 0;
                visibleRows.add(new EntryRow(f.getName(), "Folder - " + cnt + " item", f, null, null, false));
            } else {
                String sub = formatSizeStatic(f.length()) + " - " + dateStr;
                if (showingRecent && f.getParentFile() != null) sub += " - " + f.getParentFile().getName();
                visibleRows.add(new EntryRow(f.getName(), sub, f, null, null, false));
            }
        }

        if (visibleRows.isEmpty()) {
            visibleRows.add(new EntryRow("Folder kosong atau tidak ditemukan", "", null, null, null, true));
        }
        adapter.notifyDataSetChanged();
    }

    private void refreshCurrentView(boolean keepScroll) {
        int topIdx = listView != null ? listView.getFirstVisiblePosition() : 0;
        if (showingHome) showStorageHome();
        else if (showingApkBackup) openApkBackupManager();
        else if (showingRecent && activeCategoryKey != null) loadCategoryMediaAsync(activeCategoryKey, activeCategoryTitle != null ? activeCategoryTitle : "Kategori");
        else if (showingRecent) loadRecentFilesAsync();
        else if (currentDir != null) {
            showDirectory(currentDir, false);
            if (keepScroll && topIdx > 0) listView.post(() -> listView.setSelection(topIdx));
        }
    }

    private String formatFriendlyPath(File dir) {
        String p = dir.getAbsolutePath();
        if (primaryRoot != null && p.startsWith(primaryRoot.getAbsolutePath())) {
            String rel = p.substring(primaryRoot.getAbsolutePath().length());
            return "Penyimpanan Utama" + (rel.isEmpty() ? "" : rel);
        }
        return p;
    }

    // =========================================================================
    // KLIK BIASA & KLIK LAMA CENTANG
    // =========================================================================

    private void enterMultiSelectWithKey(String key) {
        multiSelectMode = true;
        selectedKeys.clear();
        selectedKeys.add(key);
        updateTitleText();
        updateBottomBarsVisibility();
        adapter.notifyDataSetChanged();
        OfficeUtils.announce(listView, "Mode pilih aktif, 1 item dicentang");
    }

    private void exitMultiSelectMode() {
        multiSelectMode = false;
        selectedKeys.clear();
        updateTitleText();
        updateBottomBarsVisibility();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void updateTitleText() {
        if (titleView == null) return;
        if (multiSelectMode) {
            titleView.setText(selectedKeys.size() + " Dipilih");
        } else if (showingApkBackup) {
            titleView.setText("Backup APK");
        } else if (showingRecent) {
            titleView.setText(activeCategoryTitle != null ? activeCategoryTitle : "File Terbaru");
        } else if (showingHome) {
            titleView.setText("File Manager");
        } else if (currentDir != null) {
            titleView.setText(currentDir.equals(primaryRoot) ? "Penyimpanan Utama" : currentDir.getName());
        } else {
            titleView.setText("File Manager");
        }
    }

    private void updateBottomBarsVisibility() {
        if (bottomMultiBar == null || bottomApkBar == null || bottomPasteBar == null) return;
        if (btnSearchToggle != null && btnMenu != null && btnSelectAllTop != null) {
            if (multiSelectMode) {
                btnSearchToggle.setVisibility(View.GONE);
                btnMenu.setVisibility(View.GONE);
                btnSelectAllTop.setVisibility(View.VISIBLE);
                updateSelectAllTopButton();
            } else {
                btnSelectAllTop.setVisibility(View.GONE);
                btnSearchToggle.setVisibility(View.VISIBLE);
                btnMenu.setVisibility(View.VISIBLE);
            }
        }
        if (multiSelectMode && showingApkBackup) {
            bottomMultiBar.setVisibility(View.GONE);
            bottomApkBar.setVisibility(View.VISIBLE);
            bottomPasteBar.setVisibility(View.GONE);
        } else if (multiSelectMode) {
            bottomMultiBar.setVisibility(View.VISIBLE);
            bottomApkBar.setVisibility(View.GONE);
            bottomPasteBar.setVisibility(View.GONE);
        } else if (!clipFiles.isEmpty() && !showingHome && !showingApkBackup) {
            bottomMultiBar.setVisibility(View.GONE);
            bottomApkBar.setVisibility(View.GONE);
            bottomPasteBar.setVisibility(View.VISIBLE);
            btnPasteNow.setText((clipCutMode ? "Pindahkan ke Sini (" : "Tempel ke Sini (") + clipFiles.size() + ")");
        } else {
            bottomMultiBar.setVisibility(View.GONE);
            bottomApkBar.setVisibility(View.GONE);
            bottomPasteBar.setVisibility(View.GONE);
        }
    }

    private void updateSelectAllTopButton() {
        if (btnSelectAllTop == null) return;
        List<String> allKeys = collectSelectableKeys();
        boolean allChecked = !allKeys.isEmpty() && selectedKeys.containsAll(allKeys);
        btnSelectAllTop.setText(allChecked ? "Batal Semua" : "Pilih Semua");
    }

    private List<String> collectSelectableKeys() {
        List<String> allKeys = new ArrayList<>();
        for (EntryRow r : visibleRows) {
            String k = getRowKey(r);
            if (k != null && !r.isInfoOnly) allKeys.add(k);
        }
        return allKeys;
    }

    private void toggleSelectAll() {
        List<String> allKeys = collectSelectableKeys();
        if (allKeys.isEmpty()) return;
        boolean allChecked = selectedKeys.containsAll(allKeys);
        if (allChecked) selectedKeys.clear();
        else selectedKeys.addAll(allKeys);
        updateTitleText();
        updateSelectAllTopButton();
        adapter.notifyDataSetChanged();
        OfficeUtils.announce(listView, allChecked ? "Semua pilihan dibatalkan" : ("Semua " + selectedKeys.size() + " item dipilih"));
    }

    private void onEntryClicked(EntryRow row) {
        if (row.action != null) {
            row.action.run();
            return;
        }
        if (row.apkEntry != null) {
            onApkEntryClicked(row.apkEntry);
            return;
        }
        File f = row.file;
        if (f == null) return;
        if (f.isDirectory()) {
            showDirectory(f, true);
            return;
        }
        if (MODE_SAVE_FILE.equals(mode)) {
            if (saveNameBox != null) {
                saveNameBox.setText(f.getName());
                Toast.makeText(this, "Nama diisi: " + f.getName(), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (MODE_PICK_FILE.equals(mode)) {
            returnFile(f);
            return;
        }
        openFileSmart(f);
    }

    private void openFileSmart(File f) {
        String l = f.getName().toLowerCase(Locale.ROOT);
        Uri uri = Uri.fromFile(f);
        needRefreshOnResume = true;

        if (UniversalMediaPlayerActivity.isVideoFileName(l) || UniversalMediaPlayerActivity.isAudioFileName(l)) {
            boolean wantAudio = UniversalMediaPlayerActivity.isAudioFileName(l);
            ArrayList<String> playlist = new ArrayList<>();
            int targetIdx = 0;
            String clickedPath = f.getAbsolutePath();
            for (EntryRow r : visibleRows) {
                if (r.file == null || !r.file.isFile()) continue;
                String rn = r.file.getName().toLowerCase(Locale.ROOT);
                boolean match = wantAudio ? UniversalMediaPlayerActivity.isAudioFileName(rn)
                        : UniversalMediaPlayerActivity.isVideoFileName(rn);
                if (!match) continue;
                if (r.file.getAbsolutePath().equals(clickedPath)) targetIdx = playlist.size();
                playlist.add(r.file.getAbsolutePath());
                if (playlist.size() >= 300) break;
            }
            Intent i = new Intent(this, UniversalMediaPlayerActivity.class);
            i.putExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_PATH, clickedPath);
            if (!playlist.isEmpty()) {
                i.putStringArrayListExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_PATHS, playlist);
                i.putExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_INDEX, targetIdx);
            }
            startActivity(i);
            return;
        }
        if (isImageFile(l)) {
            Intent i = new Intent(this, ImageViewerActivity.class);
            i.putExtra(ImageViewerActivity.EXTRA_IMAGE_PATH, f.getAbsolutePath());
            i.putExtra(ImageViewerActivity.EXTRA_IMAGE_TITLE, f.getName());
            startActivity(i);
            return;
        }
        if (l.endsWith(".pdf")) {
            Intent i = new Intent(this, PdfReaderActivity.class);
            i.putExtra("extra_uri", uri.toString());
            startActivity(i);
            return;
        }
        if (l.endsWith(".docx") || l.endsWith(".docm") || l.endsWith(".odt") || l.endsWith(".rtf")) {
            Intent i = new Intent(this, DocumentStudioActivity.class);
            i.putExtra("extra_open_uri", uri.toString());
            startActivity(i);
            return;
        }
        if (l.endsWith(".xlsx") || l.endsWith(".xlsm") || l.endsWith(".xltx") || l.endsWith(".ods")
                || l.endsWith(".csv") || l.endsWith(".tsv")) {
            Intent i = new Intent(this, SpreadsheetStudioActivity.class);
            i.putExtra("extra_open_uri", uri.toString());
            startActivity(i);
            return;
        }
        if (l.endsWith(".pptx") || l.endsWith(".pptm") || l.endsWith(".ppsx") || l.endsWith(".odp")) {
            Intent i = new Intent(this, PresentationStudioActivity.class);
            i.putExtra("extra_open_uri", uri.toString());
            startActivity(i);
            return;
        }
        if (AiCodeAgentStudio.isCodeOrTextFile(l) || l.endsWith(".txt") || l.endsWith(".log") || l.endsWith(".md")
                || l.endsWith(".ini") || l.endsWith(".cfg") || l.endsWith(".conf") || l.endsWith(".srt")) {
            Intent i = new Intent(this, CodeTextEditorActivity.class);
            i.setData(uri);
            startActivity(i);
            return;
        }
        if (ArchiveUtils.isArchiveFile(l)) {
            needRefreshOnResume = false;
            openArchiveDialog(f);
            return;
        }
        if (l.endsWith(".apk")) {
            needRefreshOnResume = false;
            openApkInstallerDialog(f);
            return;
        }
        showOpenUnknownFileDialog(f);
    }

    private void showOpenUnknownFileDialog(final File f) {
        final String[] opts = {
                "Buka di Editor Teks dan Kode",
                "Buka di Pembaca Dokumen / PDF",
                "Buka di Pemutar Media Universal",
                "Bagikan Berkas"
        };
        UiKit.dialog(this, uiPrefs)
                .setTitle(f.getName())
                .setItems(opts, (d, w) -> {
                    Uri u = Uri.fromFile(f);
                    if (w == 0) {
                        Intent i = new Intent(this, CodeTextEditorActivity.class);
                        i.setData(u);
                        startActivity(i);
                    } else if (w == 1) {
                        Intent i = new Intent(this, PdfReaderActivity.class);
                        i.putExtra("extra_uri", u.toString());
                        startActivity(i);
                    } else if (w == 2) {
                        Intent i = new Intent(this, UniversalMediaPlayerActivity.class);
                        i.putExtra(UniversalMediaPlayerActivity.EXTRA_MEDIA_PATH, f.getAbsolutePath());
                        startActivity(i);
                    } else {
                        OfficeUtils.shareLocalFile(this, f, f.getName());
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    // =========================================================================
    // AKSI ITEM TERCENTANG (BAGIKAN, LAINNYA, SALIN, PINDAH, HAPUS)
    // =========================================================================

    private List<File> collectSelectedFiles() {
        List<File> out = new ArrayList<>();
        for (String p : selectedKeys) {
            File f = new File(p);
            if (f.exists()) out.add(f);
        }
        return out;
    }

    private void shareSelectedFiles() {
        final List<File> picked = collectSelectedFiles();
        final List<File> filesOnly = new ArrayList<>();
        for (File f : picked) {
            if (f.isFile()) filesOnly.add(f);
        }
        if (filesOnly.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu berkas (bukan folder) untuk dibagikan.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (filesOnly.size() == 1) {
            File f = filesOnly.get(0);
            exitMultiSelectMode();
            OfficeUtils.shareLocalFile(this, f, f.getName());
            return;
        }
        bgExec.submit(() -> {
            final ArrayList<Uri> uris = new ArrayList<>();
            try {
                File exportDir = new File(getCacheDir(), "shared_exports");
                if (!exportDir.exists()) exportDir.mkdirs();
                for (File f : filesOnly) {
                    String safe = f.getName().replaceAll("[\\\\/:*?\"<>|]", "_");
                    File staged = new File(exportDir, safe);
                    copyFileBytes(f, staged);
                    uris.add(Uri.parse("content://" + ExportFileProvider.AUTHORITY + "/" + Uri.encode(safe)));
                }
            } catch (Throwable ignored) {}
            mainHandler.post(() -> {
                exitMultiSelectMode();
                if (uris.isEmpty()) {
                    Toast.makeText(this, "Gagal menyiapkan berkas untuk dibagikan.", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE);
                share.setType("*/*");
                share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share, "Bagikan " + uris.size() + " Berkas"));
            });
        });
    }

    private void showSelectedMoreDialog() {
        final List<File> sel = collectSelectedFiles();
        if (sel.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu item dulu.", Toast.LENGTH_SHORT).show();
            return;
        }
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();

        if (sel.size() == 1) {
            final File single = sel.get(0);
            labels.add("Ganti Nama");
            acts.add(() -> { exitMultiSelectMode(); renameFileDialog(single); });
            if (!single.isDirectory() && ArchiveUtils.isArchiveFile(single.getName())) {
                labels.add("Ekstrak Arsip");
                acts.add(() -> { exitMultiSelectMode(); openArchiveDialog(single); });
            }
            if (!single.isDirectory() && UniversalMediaPlayerActivity.isAudioFileName(single.getName())) {
                labels.add("Edit di Studio Audio Pro");
                acts.add(() -> {
                    exitMultiSelectMode();
                    Intent i = new Intent(this, AudioEditorStudioActivity.class);
                    i.putExtra(AudioEditorStudioActivity.EXTRA_AUDIO_URI, Uri.fromFile(single).toString());
                    startActivity(i);
                });
            } else if (!single.isDirectory() && UniversalMediaPlayerActivity.isVideoFileName(single.getName())) {
                labels.add("Edit di Studio Video Pro");
                acts.add(() -> {
                    exitMultiSelectMode();
                    Intent i = new Intent(this, VideoEditorStudioActivity.class);
                    i.putExtra(VideoEditorStudioActivity.EXTRA_VIDEO_URI, Uri.fromFile(single).toString());
                    startActivity(i);
                });
            }
            labels.add("Properti dan Ukuran");
            acts.add(() -> { exitMultiSelectMode(); showPropertiesDialog(single); });
        }

        labels.add("Kompres ke ZIP / 7z");
        acts.add(() -> compressFilesDialog(sel, sel.size() == 1 ? sel.get(0).getName() : "arsip_baru"));

        labels.add("Batal Pilih");
        acts.add(this::exitMultiSelectMode);

        UiKit.dialog(this, uiPrefs)
                .setTitle("Opsi (" + sel.size() + " item)")
                .setItems(labels.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .setNegativeButton("Tutup", null)
                .show();
    }

    // =========================================================================
    // EKSTRAK & BUAT ARSIP (ZIP, RAR, 7z, TAR)
    // =========================================================================

    private void openArchiveDialog(final File archiveFile) {
        final String[] opts = {
                "Ekstrak ke Folder Baru di Lokasi Ini",
                "Ekstrak Langsung di Lokasi Ini",
                "Lihat Daftar Isi Arsip"
        };
        UiKit.dialog(this, uiPrefs)
                .setTitle("Arsip: " + archiveFile.getName())
                .setItems(opts, (d, w) -> {
                    if (w == 0) {
                        String base = archiveFile.getName();
                        int dot = base.lastIndexOf('.');
                        if (dot > 0) base = base.substring(0, dot);
                        File parent = archiveFile.getParentFile() != null ? archiveFile.getParentFile() : primaryRoot;
                        extractArchiveAsync(archiveFile, new File(parent, base), null);
                    } else if (w == 1) {
                        File parent = archiveFile.getParentFile() != null ? archiveFile.getParentFile() : primaryRoot;
                        extractArchiveAsync(archiveFile, parent, null);
                    } else {
                        listArchiveEntriesAsync(archiveFile, null);
                    }
                })
                .setNegativeButton("Tutup", null)
                .show();
    }

    private void extractArchiveAsync(final File archiveFile, final File destDir, final String password) {
        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle("Mengekstrak Arsip")
                .setMessage("Sedang mengekstrak " + archiveFile.getName() + "...")
                .setCancelable(false)
                .create();
        wait.show();
        bgExec.submit(() -> {
            try {
                int count = ArchiveUtils.extractArchive(archiveFile, destDir, password);
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (isFinishing()) return;
                    Toast.makeText(this, "Berhasil mengekstrak " + count + " berkas ke " + destDir.getName(), Toast.LENGTH_LONG).show();
                    refreshCurrentView(true);
                });
            } catch (final Throwable t) {
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (isFinishing()) return;
                    if ("PASSWORD_REQUIRED".equals(t.getMessage())) {
                        promptArchivePassword(pw -> extractArchiveAsync(archiveFile, destDir, pw));
                    } else {
                        UiKit.dialog(this, uiPrefs)
                                .setTitle("Ekstrak Gagal")
                                .setMessage(t.getMessage() == null ? "Berkas arsip rusak atau kata sandi salah." : t.getMessage())
                                .setPositiveButton("Oke", null)
                                .show();
                    }
                });
            }
        });
    }

    private void listArchiveEntriesAsync(final File archiveFile, final String password) {
        bgExec.submit(() -> {
            try {
                List<ArchiveUtils.ArchiveEntryInfo> entries = ArchiveUtils.listArchiveEntries(archiveFile, password);
                StringBuilder sb = new StringBuilder();
                int lim = Math.min(entries.size(), 150);
                for (int i = 0; i < lim; i++) {
                    ArchiveUtils.ArchiveEntryInfo e = entries.get(i);
                    sb.append(e.isDirectory ? "[Folder] " : "[Berkas] ")
                            .append(e.name)
                            .append(e.isDirectory ? "" : (" (" + formatSizeStatic(e.size) + ")"))
                            .append("\n");
                }
                if (entries.size() > lim) sb.append("\n... dan ").append(entries.size() - lim).append(" item lainnya.");
                final String msg = sb.length() == 0 ? "Arsip kosong." : sb.toString();
                mainHandler.post(() -> UiKit.dialog(this, uiPrefs)
                        .setTitle("Isi Arsip: " + archiveFile.getName() + " (" + entries.size() + ")")
                        .setMessage(msg)
                        .setPositiveButton("Ekstrak Sekarang", (d, w) -> openArchiveDialog(archiveFile))
                        .setNegativeButton("Tutup", null)
                        .show());
            } catch (final Throwable t) {
                mainHandler.post(() -> Toast.makeText(this, "Gagal membaca arsip: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private interface PasswordCallback { void onPassword(String pw); }

    private void promptArchivePassword(final PasswordCallback cb) {
        EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ed.setHint("Masukkan kata sandi arsip");
        UiKit.styleEditText(this, ed, uiPrefs);
        UiKit.dialog(this, uiPrefs)
                .setTitle("Arsip Terkunci Kata Sandi")
                .setView(ed)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Lanjutkan", (d, w) -> cb.onPassword(ed.getText().toString()))
                .show();
    }

    private void compressFilesDialog(final List<File> sources, final String baseName) {
        final File targetDir = currentDir != null ? currentDir : primaryRoot;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));

        final EditText edName = new EditText(this);
        edName.setSingleLine(true);
        edName.setText(baseName.replaceAll("\\.[^.]+$", ""));
        edName.setHint("Nama file arsip (tanpa ekstensi)");
        UiKit.styleEditText(this, edName, uiPrefs);
        box.addView(edName);

        final EditText edPass = new EditText(this);
        edPass.setSingleLine(true);
        edPass.setHint("Kata sandi opsional (khusus ZIP)");
        UiKit.styleEditText(this, edPass, uiPrefs);
        box.addView(edPass);

        TextView note = new TextView(this);
        note.setText("Catatan resmi: pembuatan arsip mendukung ZIP dan 7z (keduanya dapat dibuka di WinRAR Windows). Pembuatan format RAR tertutup tidak didukung.");
        note.setTextColor(UiKit.textMuted(uiPrefs));
        note.setTextSize(11.5f);
        note.setPadding(0, UiKit.dp(this, 6), 0, 0);
        box.addView(note);

        UiKit.dialog(this, uiPrefs)
                .setTitle("Kompres " + sources.size() + " Item")
                .setView(box)
                .setPositiveButton("Buat ZIP", (d, w) -> runCompressAsync(sources, new File(targetDir, edName.getText().toString().trim() + ".zip"), false, edPass.getText().toString()))
                .setNeutralButton("Buat 7z", (d, w) -> runCompressAsync(sources, new File(targetDir, edName.getText().toString().trim() + ".7z"), true, ""))
                .setNegativeButton("Batal", null)
                .show();
    }

    private void runCompressAsync(final List<File> sources, final File outFile, final boolean is7z, final String password) {
        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle("Mengompres Berkas")
                .setMessage("Membuat " + outFile.getName() + "...")
                .setCancelable(false)
                .create();
        wait.show();
        bgExec.submit(() -> {
            try {
                if (is7z) ArchiveUtils.create7z(sources, outFile);
                else ArchiveUtils.createZip(sources, outFile, password);
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    if (isFinishing()) return;
                    exitMultiSelectMode();
                    Toast.makeText(this, "Arsip dibuat: " + outFile.getName(), Toast.LENGTH_LONG).show();
                    refreshCurrentView(true);
                });
            } catch (final Throwable t) {
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    Toast.makeText(this, "Gagal membuat arsip: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    // =========================================================================
    // APK INSTALLER RESMI
    // =========================================================================

    private void openApkInstallerDialog(final File apkFile) {
        String appName = apkFile.getName();
        String pkgName = "-";
        String verInfo = "-";
        String permsSummary = "Tidak ada izin khusus terdeteksi.";

        try {
            PackageManager pm = getPackageManager();
            PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), PackageManager.GET_PERMISSIONS);
            if (pi != null) {
                pkgName = pi.packageName != null ? pi.packageName : "-";
                long vCode = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
                verInfo = (pi.versionName != null ? pi.versionName : "-") + " (Kode " + vCode + ")";
                if (pi.applicationInfo != null) {
                    pi.applicationInfo.sourceDir = apkFile.getAbsolutePath();
                    pi.applicationInfo.publicSourceDir = apkFile.getAbsolutePath();
                    CharSequence lbl = pi.applicationInfo.loadLabel(pm);
                    if (lbl != null && lbl.length() > 0) appName = lbl.toString();
                }
                if (pi.requestedPermissions != null && pi.requestedPermissions.length > 0) {
                    StringBuilder ps = new StringBuilder();
                    int max = Math.min(pi.requestedPermissions.length, 8);
                    for (int i = 0; i < max; i++) {
                        String pr = pi.requestedPermissions[i].replace("android.permission.", "");
                        if (i > 0) ps.append(", ");
                        ps.append(pr);
                    }
                    if (pi.requestedPermissions.length > max) ps.append(", dan lainnya");
                    permsSummary = ps.toString();
                }
            }
        } catch (Throwable ignored) {}

        final String targetPkg = pkgName;
        String msg = "Nama Aplikasi: " + appName
                + "\nPaket: " + pkgName
                + "\nVersi: " + verInfo
                + "\nUkuran: " + formatSizeStatic(apkFile.length())
                + "\n\nIzin yang diminta: " + permsSummary
                + "\n\nCatatan Android 13+: Jika aplikasi dengan Aksesibilitas terkena Setelan Terbatas, ketuk Info Aplikasi lalu menu titik tiga di pojok kanan atas -> Izinkan setelan terbatas.";

        AlertDialog.Builder b = UiKit.dialog(this, uiPrefs)
                .setTitle("APK Installer Resmi")
                .setMessage(msg)
                .setPositiveButton("Pasang Aplikasi", (d, w) -> launchOfficialApkInstaller(apkFile))
                .setNegativeButton("Tutup", null);

        if (!"-".equals(targetPkg)) {
            b.setNeutralButton("Info Aplikasi", (d, w) -> openAppInfoSettings(targetPkg));
        }
        b.show();
    }

    private void launchOfficialApkInstaller(final File apkFile) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                Toast.makeText(this, "Aktifkan izin pasang aplikasi dari sumber ini lalu coba lagi.", Toast.LENGTH_LONG).show();
            } catch (Throwable t) {
                Toast.makeText(this, "Aktifkan izin pasang aplikasi tidak dikenal di Setelan HP.", Toast.LENGTH_LONG).show();
            }
            return;
        }
        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle("Menyiapkan Pemasang")
                .setMessage("Menyiapkan berkas APK...")
                .setCancelable(false)
                .create();
        wait.show();
        bgExec.submit(() -> {
            try {
                File updDir = new File(getCacheDir(), "updates");
                if (!updDir.exists()) updDir.mkdirs();
                File staged = new File(updDir, "update.apk");
                copyFileBytes(apkFile, staged);
                Uri contentUri = Uri.parse("content://com.annas.updateprovider/update.apk");
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    try {
                        Intent install = new Intent(Intent.ACTION_VIEW);
                        install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(install);
                    } catch (Throwable err) {
                        Toast.makeText(this, "Gagal membuka pemasang sistem: " + err.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (final Throwable t) {
                mainHandler.post(() -> {
                    try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                    Toast.makeText(this, "Gagal menyiapkan APK: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void openAppInfoSettings(String pkg) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg)));
            Toast.makeText(this, "Ketuk menu titik tiga di pojok kanan atas untuk mengizinkan setelan terbatas.", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Aplikasi belum terpasang atau Info Aplikasi tidak tersedia.", Toast.LENGTH_LONG).show();
        }
    }

    // =========================================================================
    // SALIN, PINDAH, TEMPEL, HAPUS, RENAME, PROPERTI, SORT, BUAT BARU
    // =========================================================================

    private void stageClipboard(boolean cut) {
        List<File> picked = collectSelectedFiles();
        if (picked.isEmpty()) {
            Toast.makeText(this, "Pilih minimal satu item.", Toast.LENGTH_SHORT).show();
            return;
        }
        clipFiles.clear();
        clipFiles.addAll(picked);
        clipCutMode = cut;
        exitMultiSelectMode();
        Toast.makeText(this, (cut ? "Siap dipindah: " : "Disalin: ") + clipFiles.size() + " item. Buka folder tujuan lalu ketuk Tempel.", Toast.LENGTH_LONG).show();
    }

    private void clearClipboard() {
        clipFiles.clear();
        updateBottomBarsVisibility();
    }

    private void executePasteIntoCurrentDir() {
        if (currentDir == null || !currentDir.canWrite()) {
            Toast.makeText(this, "Buka folder tujuan terlebih dahulu.", Toast.LENGTH_SHORT).show();
            return;
        }
        final File destDir = currentDir;
        final List<File> toProcess = new ArrayList<>(clipFiles);
        final boolean isCut = clipCutMode;

        final AlertDialog wait = UiKit.dialog(this, uiPrefs)
                .setTitle(isCut ? "Memindahkan Berkas" : "Menyalin Berkas")
                .setMessage("Memproses " + toProcess.size() + " item...")
                .setCancelable(false)
                .create();
        wait.show();

        bgExec.submit(() -> {
            int okCount = 0;
            String errMsg = null;
            try {
                String destCanon = destDir.getCanonicalPath();
                for (File src : toProcess) {
                    if (!src.exists()) continue;
                    String srcCanon = src.getCanonicalPath();
                    if (src.isDirectory() && (destCanon.equals(srcCanon) || destCanon.startsWith(srcCanon + File.separator))) {
                        throw new IllegalStateException("Tidak bisa menempel folder ke dalam dirinya sendiri.");
                    }
                    File target = uniqueTargetFile(destDir, src.getName());
                    if (isCut) {
                        if (!src.renameTo(target)) {
                            copyRecursive(src, target);
                            deleteRecursive(src);
                        }
                    } else {
                        copyRecursive(src, target);
                    }
                    okCount++;
                }
            } catch (Throwable t) {
                errMsg = t.getMessage();
            }
            final int done = okCount;
            final String err = errMsg;
            mainHandler.post(() -> {
                try { if (wait.isShowing()) wait.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                if (isCut && err == null) clearClipboard();
                refreshCurrentView(true);
                if (err != null) Toast.makeText(this, "Sebagian gagal: " + err, Toast.LENGTH_LONG).show();
                else Toast.makeText(this, (isCut ? "Berhasil memindahkan " : "Berhasil menyalin ") + done + " item.", Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static File uniqueTargetFile(File dir, String name) {
        File candidate = new File(dir, name);
        if (!candidate.exists()) return candidate;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        int n = 2;
        while (candidate.exists()) {
            candidate = new File(dir, base + " (" + n + ")" + ext);
            n++;
        }
        return candidate;
    }

    private static void copyRecursive(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) throw new IllegalStateException("Gagal membuat folder " + dst.getName());
            File[] children = src.listFiles();
            if (children != null) {
                for (File c : children) copyRecursive(c, new File(dst, c.getName()));
            }
        } else {
            copyFileBytes(src, dst);
        }
    }

    private static void copyFileBytes(File src, File dst) throws Exception {
        File p = dst.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        }
    }

    private static boolean deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) deleteRecursive(k);
            }
        }
        return f.delete();
    }

    private void deleteSelectedDialog() {
        List<File> list = collectSelectedFiles();
        if (list.isEmpty()) {
            Toast.makeText(this, "Pilih item yang akan dihapus.", Toast.LENGTH_SHORT).show();
            return;
        }
        confirmDeleteFiles(list);
    }

    private void confirmDeleteFiles(final List<File> files) {
        final String baseLabel = files.size() == 1
                ? ("'" + files.get(0).getName() + "'")
                : (files.size() + " item terpilih");
        final long[] totalBytesHolder = new long[]{0L};

        final AlertDialog dlg = UiKit.dialog(this, uiPrefs)
                .setTitle("Konfirmasi Hapus")
                .setMessage("Menghitung ukuran total untuk " + baseLabel + "...")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus", (d, w) -> bgExec.submit(() -> {
                    int ok = 0;
                    for (File f : files) if (deleteRecursive(f)) ok++;
                    final int finalOk = ok;
                    final String freed = totalBytesHolder[0] > 0 ? (" (" + formatSizeStatic(totalBytesHolder[0]) + ")") : "";
                    mainHandler.post(() -> {
                        exitMultiSelectMode();
                        String doneMsg = "Berhasil menghapus " + finalOk + " item" + freed + ".";
                        Toast.makeText(this, doneMsg, Toast.LENGTH_LONG).show();
                        OfficeUtils.announce(listView, doneMsg);
                        refreshCurrentView(true);
                    });
                }))
                .create();
        dlg.show();

        bgExec.submit(() -> {
            long[] stats = new long[]{0L, 0L, 0L};
            for (File f : files) computeStats(f, stats);
            totalBytesHolder[0] = stats[0];
            StringBuilder detail = new StringBuilder();
            detail.append("Menghapus ").append(formatSizeStatic(stats[0]))
                    .append(" (").append(baseLabel);
            if (stats[2] > 0) {
                detail.append(", berisi ").append(stats[1]).append(" berkas di ").append(stats[2]).append(" folder");
            } else if (stats[1] > 1) {
                detail.append(", ").append(stats[1]).append(" berkas");
            }
            detail.append(").\n\nData akan dihapus permanen. Lanjutkan?");
            final String finalMsg = detail.toString();
            mainHandler.post(() -> {
                if (!isFinishing() && dlg.isShowing()) {
                    dlg.setMessage(finalMsg);
                }
            });
        });
    }

    private void renameFileDialog(final File f) {
        EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setText(f.getName());
        UiKit.styleEditText(this, ed, uiPrefs);
        UiKit.dialog(this, uiPrefs)
                .setTitle("Ganti Nama")
                .setView(ed)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", (d, w) -> {
                    String newName = ed.getText().toString().trim();
                    if (newName.isEmpty() || newName.contains("/") || newName.contains("\\")) {
                        Toast.makeText(this, "Nama tidak valid.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    File target = new File(f.getParentFile(), newName);
                    if (target.exists()) {
                        Toast.makeText(this, "Nama tersebut sudah ada.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (f.renameTo(target)) {
                        refreshCurrentView(true);
                        Toast.makeText(this, "Berhasil diganti menjadi " + newName, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Gagal mengganti nama.", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showPropertiesDialog(final File f) {
        final AlertDialog dlg = UiKit.dialog(this, uiPrefs)
                .setTitle("Properti: " + f.getName())
                .setMessage("Menghitung ukuran...")
                .setPositiveButton("Salin Path", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("path", f.getAbsolutePath()));
                    Toast.makeText(this, "Path disalin.", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Tutup", null)
                .create();
        dlg.show();

        bgExec.submit(() -> {
            long[] stats = new long[]{0L, 0L, 0L};
            computeStats(f, stats);
            SimpleDateFormat sdf = new SimpleDateFormat("dd/MM/yyyy HH:mm:ss", Locale.getDefault());
            String txt = "Nama: " + f.getName()
                    + "\nJenis: " + (f.isDirectory() ? "Folder" : describeFileType(f.getName()))
                    + "\nUkuran Total: " + formatSizeStatic(stats[0]) + " (" + stats[0] + " byte)"
                    + (f.isDirectory() ? ("\nIsi: " + stats[1] + " berkas, " + stats[2] + " subfolder") : "")
                    + "\nDiubah: " + sdf.format(new Date(f.lastModified()))
                    + "\nLokasi: " + f.getAbsolutePath();
            mainHandler.post(() -> {
                if (dlg.isShowing()) dlg.setMessage(txt);
            });
        });
    }

    private static void computeStats(File f, long[] stats) {
        if (f.isFile()) {
            stats[0] += f.length();
            stats[1]++;
        } else if (f.isDirectory()) {
            stats[2]++;
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) computeStats(k, stats);
            }
        }
    }

    private void showSortDialog() {
        final String[] opts = {
                "Nama (A ke Z)",
                "Nama (Z ke A)",
                "Tanggal Terbaru",
                "Ukuran Terbesar",
                "Jenis Ekstensi"
        };
        UiKit.dialog(this, uiPrefs)
                .setTitle("Urutkan")
                .setItems(opts, (d, w) -> {
                    sortMode = w;
                    if (!showingHome) applyFilterAndSort(searchBox != null ? searchBox.getText().toString() : "");
                })
                .show();
    }

    private void createFolderDialog() {
        if (currentDir == null) return;
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Nama folder baru");
        UiKit.styleEditText(this, name, uiPrefs);
        UiKit.dialog(this, uiPrefs)
                .setTitle("Buat Folder Baru")
                .setView(name)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty() || n.contains("/") || n.contains("\\")) {
                        Toast.makeText(this, "Nama folder tidak valid", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    File f = new File(currentDir, n);
                    if (f.exists()) {
                        Toast.makeText(this, "Nama sudah digunakan", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (f.mkdir()) showDirectory(currentDir, false);
                    else Toast.makeText(this, "Folder tidak dapat dibuat", Toast.LENGTH_LONG).show();
                }).show();
    }

    private void createNewFileDialog() {
        if (currentDir == null) return;
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setText("catatan_baru.txt");
        name.setHint("Contoh: catatan.txt atau script.lua");
        UiKit.styleEditText(this, name, uiPrefs);
        UiKit.dialog(this, uiPrefs)
                .setTitle("Buat File Baru")
                .setView(name)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Buat dan Buka", (d, w) -> {
                    String n = name.getText().toString().trim();
                    if (n.isEmpty() || n.contains("/") || n.contains("\\")) {
                        Toast.makeText(this, "Nama file tidak valid", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    File f = new File(currentDir, n);
                    try {
                        if (!f.exists() && !f.createNewFile()) {
                            Toast.makeText(this, "Gagal membuat file.", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        refreshCurrentView(true);
                        Intent ed = new Intent(this, CodeTextEditorActivity.class);
                        ed.setData(Uri.fromFile(f));
                        startActivity(ed);
                    } catch (Throwable t) {
                        Toast.makeText(this, "Error: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    // =========================================================================
    // NAVIGASI BACK & FILTER
    // =========================================================================

    private void navigateBackOneStep() {
        if (multiSelectMode) {
            exitMultiSelectMode();
            return;
        }
        if (searchVisible) {
            hideSearchBox();
            return;
        }
        if (showingApkBackup || showingRecent) {
            showStorageHome();
            return;
        }
        if (!directoryHistory.isEmpty()) {
            showDirectory(directoryHistory.remove(directoryHistory.size() - 1), false);
            return;
        }
        if (currentDir != null) {
            File parent = currentDir.getParentFile();
            if (parent != null && parent.canRead() && !"/storage".equals(parent.getAbsolutePath()) && !"/".equals(parent.getAbsolutePath())) {
                showDirectory(parent, false);
                return;
            }
            if (MODE_EXPLORER.equals(mode)) {
                showStorageHome();
                return;
            }
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        navigateBackOneStep();
    }

    private boolean matchesFilter(File f) {
        if (f.isDirectory() || !filterEnabled || "all".equals(activeFilter)) return true;
        String n = f.getName().toLowerCase(Locale.ROOT);
        if ("audio".equals(activeFilter)) return UniversalMediaPlayerActivity.isAudioFileName(n);
        if ("video".equals(activeFilter)) return UniversalMediaPlayerActivity.isVideoFileName(n);
        if ("media".equals(activeFilter)) return UniversalMediaPlayerActivity.isAudioFileName(n) || UniversalMediaPlayerActivity.isVideoFileName(n);
        if ("image".equals(activeFilter)) return isImageFile(n);
        if ("code".equals(activeFilter)) return AiCodeAgentStudio.isCodeOrTextFile(n);
        if ("pdf".equals(activeFilter)) return n.endsWith(".pdf") || n.endsWith(".docx") || n.endsWith(".odt") || n.endsWith(".rtf");
        if ("office".equals(activeFilter)) {
            return n.endsWith(".docx") || n.endsWith(".doc") || n.endsWith(".xlsx")
                    || n.endsWith(".xls") || n.endsWith(".pptx") || n.endsWith(".ppt")
                    || n.endsWith(".pdf") || n.endsWith(".txt") || n.endsWith(".csv")
                    || n.endsWith(".odt") || n.endsWith(".rtf");
        }
        if ("text".equals(activeFilter)) {
            return n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".json")
                    || n.endsWith(".csv") || n.endsWith(".log") || n.endsWith(".lua")
                    || n.endsWith(".java") || n.endsWith(".xml");
        }
        return true;
    }

    private String filterLabel() {
        if (!filterEnabled) return "Semua";
        if ("audio".equals(activeFilter)) return "Musik";
        if ("video".equals(activeFilter)) return "Video";
        if ("media".equals(activeFilter)) return "Audio/Video";
        if ("image".equals(activeFilter)) return "Foto";
        if ("code".equals(activeFilter)) return "Kode";
        if ("office".equals(activeFilter)) return "Dokumen";
        if ("pdf".equals(activeFilter)) return "PDF";
        if ("text".equals(activeFilter)) return "Teks";
        return "Filter";
    }

    private static boolean isImageFile(String lower) {
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".bmp") || lower.endsWith(".gif") || lower.endsWith(".heic");
    }

    private static String getExtension(String name) {
        int d = name.lastIndexOf('.');
        return d >= 0 ? name.substring(d + 1) : "";
    }

    private static String describeFileType(String name) {
        String l = name.toLowerCase(Locale.ROOT);
        if (UniversalMediaPlayerActivity.isVideoFileName(l)) return "Video";
        if (UniversalMediaPlayerActivity.isAudioFileName(l)) return "Audio";
        if (isImageFile(l)) return "Gambar";
        if (l.endsWith(".pdf")) return "PDF";
        if (l.endsWith(".docx") || l.endsWith(".doc") || l.endsWith(".rtf") || l.endsWith(".odt")) return "Dokumen Word";
        if (l.endsWith(".xlsx") || l.endsWith(".xls") || l.endsWith(".csv") || l.endsWith(".ods")) return "Excel";
        if (l.endsWith(".pptx") || l.endsWith(".ppt") || l.endsWith(".odp")) return "PowerPoint";
        if (ArchiveUtils.isArchiveFile(l)) return "Arsip";
        if (l.endsWith(".apk")) return "Paket Aplikasi APK";
        if (AiCodeAgentStudio.isCodeOrTextFile(l) || l.endsWith(".txt")) return "Teks / Kode";
        return "Berkas";
    }

    public static String formatSizeStatic(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return new DecimalFormat("0.0").format(bytes / 1024.0) + " KB";
        if (bytes < 1024L * 1024L * 1024L) return new DecimalFormat("0.0").format(bytes / (1024.0 * 1024.0)) + " MB";
        return new DecimalFormat("0.00").format(bytes / (1024.0 * 1024.0 * 1024.0)) + " GB";
    }

    private void requestStorageAccess() {
        UiKit.dialog(this, uiPrefs)
                .setTitle("Izinkan Akses Penyimpanan")
                .setMessage("Agar File Manager dapat membuka penyimpanan HP, Kartu SD, dan USB Drive, aktifkan izin Akses untuk mengelola semua file.")
                .setNegativeButton("Batal", (d, w) -> finish())
                .setPositiveButton("Buka Pengaturan", (d, w) -> {
                    try {
                        if (Build.VERSION.SDK_INT >= 30) {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:" + getPackageName())), 501);
                        } else {
                            requestPermissions(new String[]{
                                    "android.permission.READ_EXTERNAL_STORAGE",
                                    "android.permission.WRITE_EXTERNAL_STORAGE"
                            }, 502);
                        }
                    } catch (Exception e) {
                        try {
                            startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), 501);
                        } catch (Exception ignored) {
                            finish();
                        }
                    }
                })
                .setOnCancelListener(d -> finish())
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 501 || requestCode == 502) {
            if (hasStorageAccess()) startInitialView();
            else {
                Toast.makeText(this, "Izin penyimpanan belum diaktifkan.", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 502) {
            if (hasStorageAccess()) startInitialView();
            else finish();
        }
    }

    private void confirmSaveHere() {
        if (currentDir == null || saveNameBox == null) return;
        String name = saveNameBox.getText().toString().trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        if (name.isEmpty()) {
            Toast.makeText(this, "Isi nama berkas terlebih dahulu.", Toast.LENGTH_SHORT).show();
            return;
        }
        final File target = new File(currentDir, name);
        if (target.exists()) {
            UiKit.dialog(this, uiPrefs)
                    .setTitle("Berkas Sudah Ada")
                    .setMessage("Timpa berkas '" + name + "' yang sudah ada di folder ini?")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Timpa dan Simpan", (d, w) -> returnFile(target))
                    .show();
        } else {
            returnFile(target);
        }
    }

    private void returnFile(File f) {
        Intent out = new Intent();
        out.setData(Uri.fromFile(f));
        out.putExtra("selected_name", f.getName());
        out.putExtra("selected_path", f.getAbsolutePath());
        if (f.getParentFile() != null) out.putExtra("selected_folder", f.getParentFile().getAbsolutePath());
        setResult(RESULT_OK, out);
        finish();
    }

    private void returnFolder() {
        if (currentDir == null) return;
        Intent out = new Intent();
        out.putExtra("selected_folder", currentDir.getAbsolutePath());
        setResult(RESULT_OK, out);
        Toast.makeText(this, "Folder dipilih: " + currentDir.getName(), Toast.LENGTH_SHORT).show();
        finish();
    }
}
