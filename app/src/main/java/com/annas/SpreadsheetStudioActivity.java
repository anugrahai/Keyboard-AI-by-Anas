package com.annas;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Excel & Spreadsheet Pro (v23.0)
 * - Buku kerja Multi-Sheet (tambah, ganti nama, pindah, hapus, impor & ekspor multi-sheet XLSX)
 * - Kapasitas 60 baris x 26 kolom (A–Z) dengan viewport hemat RAM & navigasi D-pad ramah pembaca layar
 * - 30+ rumus Excel (SUM, AVERAGE, MIN, MAX, COUNT, COUNTA, COUNTIF, SUMIF, IF, AND, OR, NOT,
 *   MEDIAN, PRODUCT, ROUND, FLOOR, CEILING, ABS, SQRT, POWER, MOD, UPPER, LOWER, LEN, TRIM,
 *   CONCAT, LEFT, RIGHT, TODAY, NOW) + referensi lintas sheet (Sheet1!A1)
 * - Format sel (Umum, Rupiah, Persen, Desimal, Ribuan, Tebal, Warna Latar) + Auto-Fill Rumus
 * - Ekspor XLSX asli, PDF tabel, HTML, CSV, TSV + tombol Bagikan Langsung
 */
public class SpreadsheetStudioActivity extends Activity {

    private static final int REQ_OPEN = 8201;
    private static final int REQ_SAVE = 8202;
    private static final int MAX_ROWS = 60;
    private static final int MAX_COLS = 26;
    private static final int VIEW_ROWS = 25;
    private static final int VIEW_COLS = 13;

    private static class CellStyle {
        String numFmt = "general"; // general, currency, percent, decimal, integer
        boolean bold = false;
        int fillIndex = 0; // 0=none, 1=biru, 2=hijau, 3=kuning, 4=merah
        boolean isEmpty() {
            return "general".equals(numFmt) && !bold && fillIndex == 0;
        }
    }

    private static class SheetData {
        String name;
        final LinkedHashMap<String, String> cells = new LinkedHashMap<>();
        final LinkedHashMap<String, CellStyle> styles = new LinkedHashMap<>();
        int headerRows = 1;
        SheetData(String name) { this.name = name; }
    }

    private final ArrayList<SheetData> sheets = new ArrayList<>();
    private int activeSheetIdx = 0;
    private int selRow = 1;
    private int selCol = 0; // 0='A'
    private int rowOffset = 0; // 0 -> baris 1..25, 25 -> 26..50, 50 -> 51..60
    private int colOffset = 0; // 0 -> A..M, 13 -> N..Z
    private int sheetTheme = 0;

    private SharedPreferences uiPrefs;
    private LinearLayout rootLayout;
    private LinearLayout gridHost;
    private Spinner sheetSpinner;
    private boolean updatingSheetSpinner = false;
    private EditText formulaInput;
    private TextView selectedInfo;
    private TextView rangeInfo;
    private TextView status;
    private String pendingSaveType = "xlsx";
    private String workbookTitle = "Buku_Kerja";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiPrefs = OfficeUtils.mainPrefs(this);
        UiKit.applySystemBars(this, uiPrefs);

        if (sheets.isEmpty()) {
            SheetData s1 = new SheetData("Sheet1");
            s1.cells.put("A1", "Item");
            s1.cells.put("B1", "Qty");
            s1.cells.put("C1", "Harga");
            s1.cells.put("D1", "Total");
            s1.cells.put("A2", "Contoh Barang");
            s1.cells.put("B2", "2");
            s1.cells.put("C2", "15000");
            s1.cells.put("D2", "=B2*C2");
            CellStyle csC = new CellStyle(); csC.numFmt = "currency"; s1.styles.put("C2", csC);
            CellStyle csD = new CellStyle(); csD.numFmt = "currency"; csD.bold = true; s1.styles.put("D2", csD);
            sheets.add(s1);
        }

        buildUi();
        refreshAllUi(false);

        Intent intent = getIntent();
        if (intent != null) {
            String openUri = intent.getStringExtra("extra_open_uri");
            Uri u = (openUri != null && !openUri.isEmpty()) ? Uri.parse(openUri) : intent.getData();
            if (u != null && rootLayout != null) {
                final Uri targetUri = u;
                rootLayout.post(() -> onActivityResult(REQ_OPEN, RESULT_OK, new Intent().setData(targetUri)));
            }
        }
    }

    private SheetData curSheet() {
        if (sheets.isEmpty()) sheets.add(new SheetData("Sheet1"));
        if (activeSheetIdx < 0 || activeSheetIdx >= sheets.size()) activeSheetIdx = 0;
        return sheets.get(activeSheetIdx);
    }

    private void buildUi() {
        boolean dark = UiKit.isDark(uiPrefs);
        int bg = UiKit.bg(uiPrefs);
        int surface = UiKit.surface(uiPrefs);
        int surfaceAlt = UiKit.surfaceAlt(uiPrefs);
        int txt = UiKit.textPrimary(uiPrefs);
        int muted = UiKit.textMuted(uiPrefs);

        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(bg);
        int p = UiKit.dp(this, 8);
        rootLayout.setPadding(p, p, p, p);

        // Header ringkas
        TextView heading = new TextView(this);
        heading.setText("Excel & Spreadsheet Pro");
        heading.setTextColor(txt);
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 4));
        heading.setContentDescription("Excel dan Spreadsheet Pro, buku kerja multi lembar");
        rootLayout.addView(heading);

        // Baris 1: 4 Grup Utama (rapi, kontras tinggi, mudah dipahami semua kalangan)
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.addView(OfficeUtils.makeRowButton(this, "Berkas Excel", "Buka atau simpan berkas XLSX, PDF, CSV, ODS",
                UiKit.ACCENT_KB, Color.WHITE, v -> showFileMenu()));
        topRow.addView(OfficeUtils.makeRowButton(this, "Kelola Sheet", "Kelola lembar kerja: tambah, ganti nama, hapus sheet",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> showSheetMenu()));
        topRow.addView(OfficeUtils.makeRowButton(this, "Rumus & Format", "Sisipkan rumus, terjemahkan rumus, atur Rupiah, Persen, atau isi otomatis",
                UiKit.ACCENT_AI, Color.WHITE, v -> showFormulaAndFormatMenu()));
        topRow.addView(OfficeUtils.makeRowButton(this, "Alat & Baca", "Cari, lompat sel, ringkasan suara pembaca layar, dan bantuan",
                UiKit.ACCENT_WARM, Color.WHITE, v -> showToolsAndReadMenu()));
        rootLayout.addView(topRow);

        // Baris 2: Pemilih Sheet + Info Viewport
        LinearLayout sheetBar = new LinearLayout(this);
        sheetBar.setOrientation(LinearLayout.HORIZONTAL);
        sheetBar.setGravity(Gravity.CENTER_VERTICAL);
        sheetBar.setBackground(UiKit.roundedBox(surface, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        sheetBar.setPadding(UiKit.dp(this, 8), UiKit.dp(this, 4), UiKit.dp(this, 8), UiKit.dp(this, 4));
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sblp.topMargin = UiKit.dp(this, 6);
        sheetBar.setLayoutParams(sblp);

        TextView shLbl = new TextView(this);
        shLbl.setText("Lembar:");
        shLbl.setTextColor(muted);
        shLbl.setTextSize(13);
        shLbl.setPadding(0, 0, UiKit.dp(this, 6), 0);
        sheetBar.addView(shLbl);

        sheetSpinner = new Spinner(this);
        sheetSpinner.setContentDescription("Pilih lembar kerja aktif");
        sheetSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                if (updatingSheetSpinner || position == activeSheetIdx) return;
                activeSheetIdx = position;
                selRow = 1;
                selCol = 0;
                rowOffset = 0;
                colOffset = 0;
                refreshAllUi(true);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sheetBar.addView(sheetSpinner, splp);

        sheetBar.addView(OfficeUtils.makeChipButton(this, "Tambah Sheet", "Tambah lembar kerja baru",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> addNewSheetPrompt()));
        rootLayout.addView(sheetBar);

        // Baris 3: Info Sel Aktif + Formula Input
        selectedInfo = new TextView(this);
        selectedInfo.setTextColor(txt);
        selectedInfo.setTextSize(13);
        selectedInfo.setTypeface(null, Typeface.BOLD);
        selectedInfo.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 2));
        rootLayout.addView(selectedInfo);

        LinearLayout formulaBar = new LinearLayout(this);
        formulaBar.setOrientation(LinearLayout.HORIZONTAL);
        formulaBar.setGravity(Gravity.CENTER_VERTICAL);
        formulaInput = new EditText(this);
        formulaInput.setHint("Nilai atau =rumus (mis. =SUM(B2:B10) atau =IF(B2>10,\"Lulus\",\"Ulang\"))");
        formulaInput.setSingleLine(true);
        formulaInput.setTextColor(txt);
        formulaInput.setHintTextColor(muted);
        formulaInput.setBackground(UiKit.roundedBox(surface, UiKit.border(uiPrefs), UiKit.dp(this, 10), UiKit.dp(this, 1)));
        formulaInput.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        formulaInput.setContentDescription("Kotak isi nilai atau rumus untuk sel aktif");
        formulaBar.addView(formulaInput, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        formulaBar.addView(OfficeUtils.makeChipButton(this, "Pilih Rumus", "Sisipkan fungsi rumus Excel",
                surfaceAlt, txt, v -> showQuickFormulaPicker()));
        formulaBar.addView(OfficeUtils.makeChipButton(this, "Terapkan Sel", "Simpan isi sel dan hitung rumus",
                UiKit.ACCENT_KB, Color.WHITE, v -> applyFormulaBar()));
        rootLayout.addView(formulaBar);

        // Baris 4: D-Pad Aksesibel Pembaca Layar & Navigasi Cepat (agar tunanetra tidak capek swipe grid)
        HorizontalScrollView navScroll = new HorizontalScrollView(this);
        navScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.addView(OfficeUtils.makeChipButton(this, "Geser Kiri", "Pindah ke kolom sebelah kiri", surfaceAlt, txt, v -> moveCell(0, -1)));
        navBar.addView(OfficeUtils.makeChipButton(this, "Geser Atas", "Pindah ke baris di atas", surfaceAlt, txt, v -> moveCell(-1, 0)));
        navBar.addView(OfficeUtils.makeChipButton(this, "Geser Bawah", "Pindah ke baris di bawah", surfaceAlt, txt, v -> moveCell(1, 0)));
        navBar.addView(OfficeUtils.makeChipButton(this, "Geser Kanan", "Pindah ke kolom sebelah kanan", surfaceAlt, txt, v -> moveCell(0, 1)));
        navBar.addView(OfficeUtils.makeChipButton(this, "Baca Baris", "Bacakan seluruh sel terisi di baris ini", UiKit.ACCENT_AI_ALT, Color.WHITE, v -> speakCurrentRow()));
        navBar.addView(OfficeUtils.makeChipButton(this, "Baca Kolom", "Bacakan ringkasan dan isi kolom ini", UiKit.ACCENT_AI, Color.WHITE, v -> speakCurrentColumn()));
        navBar.addView(OfficeUtils.makeChipButton(this, "Asisten AI", "Buat tabel otomatis dengan rumus Excel atau analisis data (Premium)",
                UiKit.ACCENT_OFFICE, Color.WHITE, v -> {
                    String preview = exportActiveSheetCsvPreview();
                    OfficeAiHelper.showExcelAiDialog(this, uiPrefs, preview, csv -> {
                        SheetData target = curSheet();
                        target.cells.clear();
                        parseDelimitedIntoSheet(target, csv, ',');
                        refreshSheetSpinner();
                        renderGrid();
                        selectCell(1, 0, false);
                        Toast.makeText(this, "Tabel AI diterapkan ke " + target.name + "!", Toast.LENGTH_LONG).show();
                    });
                }));
        navBar.addView(OfficeUtils.makeChipButton(this, "Tampilan Kolom/Baris", "Geser jendela baris dan kolom", surfaceAlt, txt, v -> toggleViewportDialog()));
        navScroll.addView(navBar);
        rootLayout.addView(navScroll);

        rangeInfo = new TextView(this);
        rangeInfo.setTextColor(muted);
        rangeInfo.setTextSize(11);
        rangeInfo.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2));
        rootLayout.addView(rangeInfo);

        // Area Grid (2D Scroll)
        ScrollView vScroll = new ScrollView(this);
        HorizontalScrollView hScroll = new HorizontalScrollView(this);
        gridHost = new LinearLayout(this);
        gridHost.setOrientation(LinearLayout.VERTICAL);
        hScroll.addView(gridHost);
        vScroll.addView(hScroll);
        LinearLayout.LayoutParams gridLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        gridLp.topMargin = UiKit.dp(this, 4);
        rootLayout.addView(vScroll, gridLp);

        status = new TextView(this);
        status.setTextColor(dark ? Color.parseColor("#CBD5E1") : Color.DKGRAY);
        status.setTextSize(12);
        status.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 2));
        rootLayout.addView(status);

        setContentView(rootLayout);
    }

    private void refreshAllUi(boolean announceSheet) {
        refreshSheetSpinner();
        ensureSelInViewport();
        renderGrid();
        selectCell(selRow, selCol, false);
        if (announceSheet) {
            String msg = "Lembar " + curSheet().name + " aktif, " + curSheet().cells.size() + " sel terisi.";
            setStatus(msg);
            OfficeUtils.announce(rootLayout, msg);
        }
    }

    private void refreshSheetSpinner() {
        if (sheetSpinner == null) return;
        ArrayList<String> names = new ArrayList<>();
        for (int i = 0; i < sheets.size(); i++) {
            SheetData sd = sheets.get(i);
            names.add((i + 1) + ". " + sd.name + " (" + sd.cells.size() + " sel)");
        }
        updatingSheetSpinner = true;
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names);
        sheetSpinner.setAdapter(ad);
        if (activeSheetIdx >= 0 && activeSheetIdx < names.size()) {
            sheetSpinner.setSelection(activeSheetIdx);
        }
        updatingSheetSpinner = false;
    }

    private void ensureSelInViewport() {
        if (selRow < 1) selRow = 1;
        if (selRow > MAX_ROWS) selRow = MAX_ROWS;
        if (selCol < 0) selCol = 0;
        if (selCol >= MAX_COLS) selCol = MAX_COLS - 1;

        while (selRow <= rowOffset) rowOffset = Math.max(0, rowOffset - VIEW_ROWS);
        while (selRow > rowOffset + VIEW_ROWS) rowOffset = Math.min(MAX_ROWS - VIEW_ROWS, rowOffset + VIEW_ROWS);
        if (selCol < colOffset) colOffset = 0;
        else if (selCol >= colOffset + VIEW_COLS) colOffset = VIEW_COLS;
    }

    private void renderGrid() {
        if (gridHost == null) return;
        gridHost.removeAllViews();
        SheetData sheet = curSheet();
        boolean dark = UiKit.isDark(uiPrefs);

        int rStart = rowOffset + 1;
        int rEnd = Math.min(MAX_ROWS, rowOffset + VIEW_ROWS);
        int cStart = colOffset;
        int cEnd = Math.min(MAX_COLS, colOffset + VIEW_COLS);

        if (rangeInfo != null) {
            rangeInfo.setText("Menampilkan Baris " + rStart + "–" + rEnd + " dari " + MAX_ROWS
                    + " • Kolom " + colName(cStart) + "–" + colName(cEnd - 1)
                    + " • Baris Judul Beku: " + sheet.headerRows);
        }

        int headerBg = themeHeaderColor(sheetTheme, dark);
        int headerFg = dark ? Color.WHITE : Color.parseColor("#0F172A");
        int borderCol = UiKit.border(uiPrefs);
        int cellBg = UiKit.surface(uiPrefs);
        int cellFg = UiKit.textPrimary(uiPrefs);
        int selectedBg = dark ? Color.parseColor("#1D4ED8") : Color.parseColor("#DBEAFE");

        // Header Kolom
        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView corner = makeGridCell("#", UiKit.dp(this, 44), headerBg, headerFg, borderCol, true, "Sudut tabel");
        headRow.addView(corner);
        for (int c = cStart; c < cEnd; c++) {
            String cn = colName(c);
            TextView tv = makeGridCell(cn, UiKit.dp(this, 108), headerBg, headerFg, borderCol, true, "Kolom " + cn);
            final int colIdx = c;
            tv.setOnClickListener(v -> {
                selCol = colIdx;
                speakCurrentColumn();
            });
            headRow.addView(tv);
        }
        gridHost.addView(headRow);

        for (int r = rStart; r <= rEnd; r++) {
            LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            boolean isFrozenHeader = r <= sheet.headerRows;
            TextView rowHdr = makeGridCell(String.valueOf(r), UiKit.dp(this, 44), headerBg, headerFg, borderCol, true, "Baris " + r);
            final int rr = r;
            rowHdr.setOnClickListener(v -> {
                selRow = rr;
                speakCurrentRow();
            });
            rowView.addView(rowHdr);

            for (int c = cStart; c < cEnd; c++) {
                final int row = r;
                final int col = c;
                String key = colName(col) + row;
                String raw = sheet.cells.getOrDefault(key, "");
                CellStyle st = sheet.styles.get(key);
                String shown = evalCellDisplay(sheet, key, 0);

                int bgC = cellBg;
                int fgC = cellFg;
                if (row == selRow && col == selCol) {
                    bgC = selectedBg;
                    if (dark) fgC = Color.WHITE;
                } else if (st != null && st.fillIndex > 0) {
                    bgC = fillIndexToColor(st.fillIndex, dark);
                } else if (isFrozenHeader) {
                    bgC = themeHeaderColor(sheetTheme, dark);
                }

                boolean bold = isFrozenHeader || (st != null && st.bold);
                String desc = "Baris " + row + " Kolom " + colName(col) + ", sel " + key + ", "
                        + (raw.isEmpty() ? "kosong" : (raw.startsWith("=") ? "rumus " + raw + ", hasil " + shown : "isi " + shown));
                TextView cell = makeGridCell(shown, UiKit.dp(this, 108), bgC, fgC, borderCol, bold, desc);
                cell.setOnClickListener(v -> selectCell(row, col, true));
                cell.setOnLongClickListener(v -> {
                    selectCell(row, col, false);
                    showCellContextDialog();
                    return true;
                });
                rowView.addView(cell);
            }
            gridHost.addView(rowView);
        }
    }

    private TextView makeGridCell(String text, int widthPx, int bgColor, int textColor,
                                  int borderColor, boolean bold, String contentDesc) {
        TextView tv = new TextView(this);
        tv.setText(text == null ? "" : text);
        tv.setWidth(widthPx);
        tv.setMinHeight(UiKit.dp(this, 40));
        tv.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6), UiKit.dp(this, 6));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setTextColor(textColor);
        tv.setTextSize(13);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setBackground(UiKit.roundedBox(bgColor, borderColor, 0, UiKit.dp(this, 1)));
        tv.setContentDescription(contentDesc);
        return tv;
    }

    private void selectCell(int r, int c, boolean announceIt) {
        int oldR = selRow, oldC = selCol;
        selRow = Math.max(1, Math.min(MAX_ROWS, r));
        selCol = Math.max(0, Math.min(MAX_COLS - 1, c));
        boolean vpChanged = false;
        int prevRo = rowOffset, prevCo = colOffset;
        ensureSelInViewport();
        if (prevRo != rowOffset || prevCo != colOffset) vpChanged = true;

        SheetData sheet = curSheet();
        String key = colName(selCol) + selRow;
        String raw = sheet.cells.getOrDefault(key, "");
        String display = evalCellDisplay(sheet, key, 0);
        CellStyle st = sheet.styles.get(key);
        String fmtName = st == null ? "Umum" : formatDisplayName(st.numFmt);

        if (formulaInput != null) {
            formulaInput.setText(raw);
            formulaInput.setSelection(raw.length());
        }
        String info = sheet.name + " • Sel " + key + " • Format: " + fmtName
                + (st != null && st.bold ? " (Tebal)" : "")
                + (raw.isEmpty() ? " • (kosong)" : " • Hasil: " + display);
        if (selectedInfo != null) selectedInfo.setText(info);

        if (vpChanged || oldR != selRow || oldC != selCol) {
            renderGrid();
        }
        if (announceIt) {
            String colHeader = (selRow > 1) ? evalCellDisplay(sheet, colName(selCol) + "1", 0).trim() : "";
            String rowHeader = (selCol > 0) ? evalCellDisplay(sheet, "A" + selRow, 0).trim() : "";
            StringBuilder speech = new StringBuilder();
            if (!rowHeader.isEmpty()) speech.append(rowHeader).append(", ");
            if (!colHeader.isEmpty()) speech.append("kolom ").append(colHeader).append(" (").append(key).append("): ");
            else speech.append("Sel ").append(key).append(": ");

            if (raw.isEmpty()) {
                speech.append("kosong");
            } else {
                String spokenVal = display;
                if (st != null && "currency".equals(st.numFmt)) {
                    try {
                        long num = Math.round(Double.parseDouble(display.replaceAll("[^0-9.-]", "").replace(".", "")));
                        spokenVal = HumanSpeechNormalizer.formatRupiahWords(num);
                    } catch (Throwable ignored) {}
                } else if (st != null && "percent".equals(st.numFmt)) {
                    spokenVal = HumanSpeechNormalizer.normalizeForDocumentTts(display);
                }
                if (raw.startsWith("=")) speech.append(spokenVal).append(" (dari rumus ").append(raw).append(")");
                else speech.append(spokenVal);
            }
            setStatus(speech.toString());
            OfficeUtils.announce(selectedInfo, speech.toString());
        }
    }

    private void moveCell(int dRow, int dCol) {
        selectCell(selRow + dRow, selCol + dCol, true);
    }

    private void applyFormulaBar() {
        SheetData sheet = curSheet();
        String key = colName(selCol) + selRow;
        String val = formulaInput == null ? "" : formulaInput.getText().toString().trim();
        if (val.isEmpty()) sheet.cells.remove(key);
        else sheet.cells.put(key, val);
        renderGrid();
        selectCell(selRow, selCol, true);
        refreshSheetSpinner();
    }

    private void speakCurrentRow() {
        SheetData sheet = curSheet();
        StringBuilder sb = new StringBuilder();
        for (int c = 0; c < MAX_COLS; c++) {
            String key = colName(c) + selRow;
            String raw = sheet.cells.getOrDefault(key, "");
            if (!raw.isEmpty()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(colName(c)).append(selRow).append(": ").append(evalCellDisplay(sheet, key, 0));
            }
        }
        String msg = sb.length() == 0
                ? "Baris " + selRow + " masih kosong semua."
                : "Isi Baris " + selRow + ": " + sb;
        setStatus(msg);
        OfficeUtils.announce(rootLayout, msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    private void speakCurrentColumn() {
        SheetData sheet = curSheet();
        String cn = colName(selCol);
        StringBuilder sb = new StringBuilder();
        double sum = 0;
        int numCount = 0;
        for (int r = 1; r <= MAX_ROWS; r++) {
            String key = cn + r;
            String raw = sheet.cells.getOrDefault(key, "");
            if (!raw.isEmpty()) {
                String disp = evalCellDisplay(sheet, key, 0);
                if (sb.length() > 0) sb.append(", ");
                sb.append("Baris ").append(r).append(": ").append(disp);
                Object v = evalValue(sheet, key, 0);
                if (v instanceof Double) {
                    sum += (Double) v;
                    numCount++;
                }
            }
        }
        String msg = sb.length() == 0
                ? "Kolom " + cn + " masih kosong."
                : "Kolom " + cn + (numCount > 0 ? " (Total angka: " + trimNum(sum) + "): " : ": ") + sb;
        setStatus(msg);
        OfficeUtils.announce(rootLayout, msg);
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
    }

    // ====================== MENU-MENU TERSTRUKTUR ======================

    private void showFileMenu() {
        String[] items = {
            "Buku kerja baru (kosongkan semua)",
            "Buka berkas (XLSX, XLSM, ODS, CSV, TSV)",
            "Simpan / Ekspor XLSX (Multi-Sheet + Rumus + Format)",
            "Ekspor PDF (Tabel Rapi Siap Cetak)",
            "Ekspor HTML (Tabel Web)",
            "Ekspor CSV (nilai terhitung)",
            "Ekspor TSV (tab)",
            "Bagikan buku kerja ke WhatsApp / Email (XLSX)"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Berkas Spreadsheet").setItems(items, (d, which) -> {
            if (which == 0) {
                UiKit.dialog(this, uiPrefs).setTitle("Buat buku kerja baru?")
                    .setMessage("Semua data di lembar kerja sekarang akan diganti dengan lembar baru kosong.")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Buat Baru", (dd, ww) -> {
                        sheets.clear();
                        sheets.add(new SheetData("Sheet1"));
                        activeSheetIdx = 0;
                        selRow = 1; selCol = 0; rowOffset = 0; colOffset = 0;
                        refreshAllUi(true);
                    }).show();
            } else if (which == 1) {
                OfficeUtils.launchFilePicker(this, REQ_OPEN, "office", "Buka Spreadsheet (XLSX / ODS / CSV)");
            } else if (which == 2) startSave("xlsx", ".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            else if (which == 3) startSave("pdf", ".pdf", "application/pdf");
            else if (which == 4) startSave("html", ".html", "text/html");
            else if (which == 5) startSave("csv", ".csv", "text/csv");
            else if (which == 6) startSave("tsv", ".tsv", "text/tab-separated-values");
            else quickShareExport("xlsx", ".xlsx");
        }).show();
    }

    private void showSheetMenu() {
        String[] items = {
            "Tambah Sheet baru (+)",
            "Ganti nama Sheet \"" + curSheet().name + "\"",
            "Duplikat Sheet ini",
            "Hapus Sheet ini",
            "Bekukan baris judul (sekarang: " + curSheet().headerRows + " baris)",
            "Ganti tema warna tabel"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Kelola Lembar Kerja (Sheet)").setItems(items, (d, which) -> {
            if (which == 0) addNewSheetPrompt();
            else if (which == 1) renameSheetPrompt();
            else if (which == 2) {
                SheetData src = curSheet();
                SheetData copy = new SheetData(uniqueSheetName(src.name + "_Salinan"));
                copy.cells.putAll(src.cells);
                for (Map.Entry<String, CellStyle> e : src.styles.entrySet()) {
                    CellStyle cs = new CellStyle();
                    cs.numFmt = e.getValue().numFmt;
                    cs.bold = e.getValue().bold;
                    cs.fillIndex = e.getValue().fillIndex;
                    copy.styles.put(e.getKey(), cs);
                }
                copy.headerRows = src.headerRows;
                sheets.add(copy);
                activeSheetIdx = sheets.size() - 1;
                refreshAllUi(true);
            } else if (which == 3) {
                if (sheets.size() <= 1) {
                    Toast.makeText(this, "Minimal harus ada 1 lembar kerja.", Toast.LENGTH_SHORT).show();
                    return;
                }
                sheets.remove(activeSheetIdx);
                activeSheetIdx = Math.max(0, activeSheetIdx - 1);
                refreshAllUi(true);
            } else if (which == 4) {
                curSheet().headerRows = (curSheet().headerRows + 1) % 4;
                renderGrid();
                String m = curSheet().headerRows == 0 ? "Baris judul tidak dibekukan" : "Baris 1–" + curSheet().headerRows + " ditandai sebagai header beku.";
                setStatus(m);
                OfficeUtils.announce(rootLayout, m);
            } else {
                String[] names = {"Biru Office", "Hijau Finansial", "Oranye Hangat", "Ungu Modern", "Tosca Rapi", "Merah Terstruktur"};
                UiKit.dialog(this, uiPrefs).setTitle("Tema Warna Tabel").setItems(names, (dd, w) -> {
                    sheetTheme = w;
                    renderGrid();
                }).show();
            }
        }).show();
    }

    private void addNewSheetPrompt() {
        EditText ed = new EditText(this);
        ed.setHint("Nama sheet baru (contoh: Pengeluaran)");
        ed.setText("Sheet" + (sheets.size() + 1));
        ed.setSelection(ed.length());
        UiKit.dialog(this, uiPrefs).setTitle("Tambah Lembar Kerja").setView(ed)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Tambah", (d, w) -> {
                String n = sanitizeSheetName(ed.getText().toString());
                if (n.isEmpty()) n = "Sheet" + (sheets.size() + 1);
                n = uniqueSheetName(n);
                sheets.add(new SheetData(n));
                activeSheetIdx = sheets.size() - 1;
                selRow = 1; selCol = 0; rowOffset = 0; colOffset = 0;
                refreshAllUi(true);
            }).show();
    }

    private void renameSheetPrompt() {
        EditText ed = new EditText(this);
        ed.setText(curSheet().name);
        ed.setSelection(ed.length());
        UiKit.dialog(this, uiPrefs).setTitle("Ganti Nama Sheet").setView(ed)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan", (d, w) -> {
                String n = sanitizeSheetName(ed.getText().toString());
                if (!n.isEmpty()) {
                    curSheet().name = uniqueSheetNameExcept(n, activeSheetIdx);
                    refreshAllUi(true);
                }
            }).show();
    }

    private void showFormulaAndFormatMenu() {
        String key = colName(selCol) + selRow;
        String[] items = {
            "Sisipkan fungsi rumus (=SUM, =IF, =COUNTIF, dll.)",
            "Jelaskan Rumus Sel " + key + " dengan Bahasa Manusia",
            "Format Angka Sel " + key + " (Umum / Rupiah / Persen / Desimal)",
            "Tebalkan / Normal teks sel " + key,
            "Warna latar sel " + key,
            "Isi Otomatis ke Bawah (Auto-Fill rumus/angka)",
            "Bersihkan sel " + key + " (isi & format)"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Rumus & Format Sel " + key).setItems(items, (d, which) -> {
            if (which == 0) showQuickFormulaPicker();
            else if (which == 1) explainActiveFormula(key);
            else if (which == 2) showNumberFormatDialog(key);
            else if (which == 3) {
                CellStyle st = curSheet().styles.computeIfAbsent(key, k -> new CellStyle());
                st.bold = !st.bold;
                renderGrid();
                selectCell(selRow, selCol, true);
            } else if (which == 4) showCellFillDialog(key);
            else if (which == 5) showAutoFillDialog();
            else {
                curSheet().cells.remove(key);
                curSheet().styles.remove(key);
                renderGrid();
                selectCell(selRow, selCol, true);
                refreshSheetSpinner();
            }
        }).show();
    }

    private void explainActiveFormula(String key) {
        SheetData s = curSheet();
        String raw = s.cells.getOrDefault(key, "").trim();
        String shown = evalCellDisplay(s, key, 0);
        if (raw.isEmpty()) {
            Toast.makeText(this, "Sel " + key + " masih kosong.", Toast.LENGTH_SHORT).show();
            return;
        }
        String desc;
        if (!raw.startsWith("=")) {
            desc = "Sel " + key + " bukan rumus, melainkan nilai tetap: " + shown;
        } else {
            String upper = raw.toUpperCase(Locale.ROOT);
            if (upper.startsWith("=SUMIF(")) desc = "Menjumlahkan angka sesuai syarat tertentu pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.startsWith("=COUNTIF(")) desc = "Menghitung berapa banyak sel yang memenuhi syarat pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.startsWith("=SUM(")) desc = "Menjumlahkan seluruh angka di rentang " + raw.substring(5, Math.max(5, raw.length() - 1)) + ", totalnya " + shown + ".";
            else if (upper.startsWith("=AVERAGE(")) desc = "Menghitung nilai rata-rata dari rentang pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.startsWith("=MIN(")) desc = "Mencari nilai paling kecil pada rumus " + raw + ", yaitu " + shown + ".";
            else if (upper.startsWith("=MAX(")) desc = "Mencari nilai paling besar pada rumus " + raw + ", yaitu " + shown + ".";
            else if (upper.startsWith("=IF(")) desc = "Memeriksa kondisi logika pada " + raw + ", lalu menghasilkan keputusan: " + shown + ".";
            else if (upper.contains("*")) desc = "Mengalikan nilai sel pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.contains("/")) desc = "Membagi nilai sel pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.contains("+")) desc = "Menambahkan nilai pada rumus " + raw + ", hasilnya " + shown + ".";
            else if (upper.contains("-")) desc = "Mengurangkan nilai pada rumus " + raw + ", hasilnya " + shown + ".";
            else desc = "Menghitung rumus " + raw + " dengan hasil akhir " + shown + ".";
        }
        OfficeUtils.announce(rootLayout, desc);
        UiKit.dialog(this, uiPrefs).setTitle("Penjelasan Bahasa Manusia (" + key + ")")
                .setMessage(desc).setPositiveButton("Mengerti", null).show();
    }

    private void showQuickFormulaPicker() {
        String col = colName(selCol);
        int prevRow = Math.max(1, selRow - 1);
        final String[] labels = {
            "SUM — Jumlahkan rentang (=SUM(" + col + "1:" + col + prevRow + "))",
            "AVERAGE — Rata-rata rentang (=AVERAGE(" + col + "1:" + col + prevRow + "))",
            "MIN — Nilai terkecil (=MIN(" + col + "1:" + col + prevRow + "))",
            "MAX — Nilai terbesar (=MAX(" + col + "1:" + col + prevRow + "))",
            "COUNT — Hitung sel angka (=COUNT(" + col + "1:" + col + prevRow + "))",
            "COUNTA — Hitung sel tidak kosong (=COUNTA(" + col + "1:" + col + prevRow + "))",
            "MEDIAN — Nilai tengah (=MEDIAN(" + col + "1:" + col + prevRow + "))",
            "IF — Kondisi logika (=IF(A2>=75,\"Lulus\",\"Ulang\"))",
            "COUNTIF — Hitung sesuai kriteria (=COUNTIF(A2:A10,\">50\"))",
            "SUMIF — Jumlah sesuai kriteria (=SUMIF(A2:A10,\"Lunas\",B2:B10))",
            "ROUND — Bulatkan 2 angka (=ROUND(" + col + prevRow + ",2))",
            "UPPER / LOWER / LEN — Olah teks (=UPPER(A2))",
            "TODAY — Tanggal hari ini (=TODAY())",
            "Referensi Lintas Sheet (=Sheet1!A1)"
        };
        final String[] templates = {
            "=SUM(" + col + "1:" + col + prevRow + ")",
            "=AVERAGE(" + col + "1:" + col + prevRow + ")",
            "=MIN(" + col + "1:" + col + prevRow + ")",
            "=MAX(" + col + "1:" + col + prevRow + ")",
            "=COUNT(" + col + "1:" + col + prevRow + ")",
            "=COUNTA(" + col + "1:" + col + prevRow + ")",
            "=MEDIAN(" + col + "1:" + col + prevRow + ")",
            "=IF(A2>=75,\"Lulus\",\"Ulang\")",
            "=COUNTIF(A2:A10,\">50\")",
            "=SUMIF(A2:A10,\"Lunas\",B2:B10)",
            "=ROUND(" + col + prevRow + ",2)",
            "=UPPER(A2)",
            "=TODAY()",
            "=" + (sheets.size() > 1 ? sheets.get(0).name : "Sheet1") + "!A1"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Pilih Template Rumus (fx)")
            .setItems(labels, (d, which) -> {
                if (formulaInput != null) {
                    formulaInput.setText(templates[which]);
                    formulaInput.setSelection(templates[which].length());
                    formulaInput.requestFocus();
                    OfficeUtils.announce(formulaInput, "Template rumus disisipkan. Ketuk Terapkan jika sudah sesuai.");
                }
            }).show();
    }

    private void showNumberFormatDialog(String key) {
        String[] labels = {"Umum (otomatis)", "Rupiah (Rp 50.000)", "Persentase (75%)", "Desimal 2 digit (12,50)", "Ribuan bulat (1.500)"};
        String[] keys = {"general", "currency", "percent", "decimal", "integer"};
        UiKit.dialog(this, uiPrefs).setTitle("Format Angka Sel " + key).setItems(labels, (d, which) -> {
            CellStyle st = curSheet().styles.computeIfAbsent(key, k -> new CellStyle());
            st.numFmt = keys[which];
            renderGrid();
            selectCell(selRow, selCol, true);
        }).show();
    }

    private void showCellFillDialog(String key) {
        String[] names = {"Tanpa warna (Standar)", "Biru Lembut", "Hijau Lembut", "Kuning Sorotan", "Merah Lembut"};
        UiKit.dialog(this, uiPrefs).setTitle("Warna Latar Sel " + key).setItems(names, (d, which) -> {
            CellStyle st = curSheet().styles.computeIfAbsent(key, k -> new CellStyle());
            st.fillIndex = which;
            renderGrid();
            selectCell(selRow, selCol, true);
        }).show();
    }

    private void showAutoFillDialog() {
        SheetData sheet = curSheet();
        String key = colName(selCol) + selRow;
        String baseVal = sheet.cells.getOrDefault(key, "");
        if (baseVal.isEmpty()) {
            Toast.makeText(this, "Sel " + key + " masih kosong untuk di-autofill.", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText countIn = new EditText(this);
        countIn.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        countIn.setHint("Jumlah baris ke bawah (mis. 5)");
        countIn.setText("5");
        UiKit.dialog(this, uiPrefs).setTitle("Isi Otomatis ke Bawah dari " + key)
            .setMessage("Jika sel berupa rumus (mis. =B2*C2), nomor baris otomatis bertambah (=B3*C3, =B4*C4). Jika angka biasa, bertambah +1 per baris.")
            .setView(countIn).setNegativeButton("Batal", null)
            .setPositiveButton("Isi Otomatis", (d, w) -> {
                int n = 5;
                try { n = Math.max(1, Math.min(MAX_ROWS - selRow, Integer.parseInt(countIn.getText().toString().trim()))); } catch (Exception ignored) {}
                CellStyle baseStyle = sheet.styles.get(key);
                boolean isNum = false;
                double baseNum = 0;
                if (!baseVal.startsWith("=")) {
                    try { baseNum = Double.parseDouble(baseVal); isNum = true; } catch (Exception ignored) {}
                }
                for (int step = 1; step <= n; step++) {
                    int targetRow = selRow + step;
                    String targetKey = colName(selCol) + targetRow;
                    String nextVal;
                    if (baseVal.startsWith("=")) {
                        nextVal = shiftFormulaRowRefs(baseVal, step);
                    } else if (isNum) {
                        nextVal = trimNum(baseNum + step);
                    } else {
                        nextVal = baseVal;
                    }
                    sheet.cells.put(targetKey, nextVal);
                    if (baseStyle != null && !baseStyle.isEmpty()) {
                        CellStyle copy = new CellStyle();
                        copy.numFmt = baseStyle.numFmt;
                        copy.bold = baseStyle.bold;
                        copy.fillIndex = baseStyle.fillIndex;
                        sheet.styles.put(targetKey, copy);
                    }
                }
                renderGrid();
                refreshSheetSpinner();
                String msg = n + " baris ke bawah berhasil diisi otomatis dari " + key + ".";
                setStatus(msg);
                OfficeUtils.announce(rootLayout, msg);
            }).show();
    }

    private String shiftFormulaRowRefs(String formula, int rowDelta) {
        Pattern p = Pattern.compile("(?<![A-Z0-9_!])([A-Z]{1,2})([0-9]+)");
        Matcher m = p.matcher(formula);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String colPart = m.group(1);
            int rowPart = Integer.parseInt(m.group(2));
            int shifted = Math.max(1, Math.min(MAX_ROWS, rowPart + rowDelta));
            m.appendReplacement(sb, Matcher.quoteReplacement(colPart + shifted));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private void showToolsAndReadMenu() {
        String[] items = {
            "Lompat ke Sel tertentu (Go To)",
            "Cari & Ganti teks dalam Sheet",
            "Ringkasan seluruh isi Sheet (Pembaca Layar)",
            "Statistik cepat Kolom aktif (" + colName(selCol) + ")",
            "Geser jendela Baris/Kolom (Baris 1–60 / Kolom A–Z)",
            "Panduan daftar 30+ rumus Excel yang didukung"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Alat & Aksesibilitas Spreadsheet").setItems(items, (d, which) -> {
            if (which == 0) showGoToDialog();
            else if (which == 1) showFindReplaceSheetDialog();
            else if (which == 2) showSheetSummaryReader();
            else if (which == 3) speakCurrentColumn();
            else if (which == 4) toggleViewportDialog();
            else showFormulaHelpDialog();
        }).show();
    }

    private void showGoToDialog() {
        EditText ed = new EditText(this);
        ed.setHint("Contoh: D15 atau AB? (Kolom A–Z, Baris 1–" + MAX_ROWS + ")");
        ed.setText(colName(selCol) + selRow);
        UiKit.dialog(this, uiPrefs).setTitle("Lompat ke Sel").setView(ed)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Pergi", (d, w) -> {
                Matcher m = Pattern.compile("(?i)^\\s*([A-Z])([0-9]+)\\s*$").matcher(ed.getText().toString());
                if (!m.matches()) {
                    Toast.makeText(this, "Format sel salah. Gunakan contoh: C12.", Toast.LENGTH_SHORT).show();
                    return;
                }
                int c = colIndex(m.group(1));
                int r = Integer.parseInt(m.group(2));
                if (c < 0 || c >= MAX_COLS || r < 1 || r > MAX_ROWS) {
                    Toast.makeText(this, "Di luar jangkauan A1:Z" + MAX_ROWS, Toast.LENGTH_SHORT).show();
                    return;
                }
                selectCell(r, c, true);
            }).show();
    }

    private void showFindReplaceSheetDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 4));
        EditText fIn = new EditText(this); fIn.setHint("Teks atau angka yang dicari"); box.addView(fIn);
        EditText rIn = new EditText(this); rIn.setHint("Ganti dengan (kosongkan jika hanya cari)"); box.addView(rIn);
        UiKit.dialog(this, uiPrefs).setTitle("Cari & Ganti di " + curSheet().name).setView(box)
            .setNegativeButton("Batal", null)
            .setNeutralButton("Cari Pertama", (d, w) -> {
                String q = fIn.getText().toString().toLowerCase(Locale.ROOT);
                if (q.isEmpty()) return;
                SheetData s = curSheet();
                for (int r = 1; r <= MAX_ROWS; r++) {
                    for (int c = 0; c < MAX_COLS; c++) {
                        String k = colName(c) + r;
                        String raw = s.cells.getOrDefault(k, "");
                        String disp = evalCellDisplay(s, k, 0);
                        if (raw.toLowerCase(Locale.ROOT).contains(q) || disp.toLowerCase(Locale.ROOT).contains(q)) {
                            selectCell(r, c, true);
                            return;
                        }
                    }
                }
                Toast.makeText(this, "Tidak ditemukan di lembar ini.", Toast.LENGTH_SHORT).show();
            })
            .setPositiveButton("Ganti Semua", (d, w) -> {
                String q = fIn.getText().toString();
                String rep = rIn.getText().toString();
                if (q.isEmpty()) return;
                SheetData s = curSheet();
                int count = 0;
                for (Map.Entry<String, String> e : new ArrayList<>(s.cells.entrySet())) {
                    if (e.getValue().contains(q)) {
                        s.cells.put(e.getKey(), e.getValue().replace(q, rep));
                        count++;
                    }
                }
                renderGrid();
                String m = "Selesai mengganti pada " + count + " sel.";
                setStatus(m);
                OfficeUtils.announce(rootLayout, m);
            }).show();
    }

    private void showSheetSummaryReader() {
        SheetData s = curSheet();
        StringBuilder sb = new StringBuilder();
        sb.append("Lembar: ").append(s.name).append("\nTotal sel terisi: ").append(s.cells.size()).append("\n\n");
        for (int r = 1; r <= MAX_ROWS; r++) {
            StringBuilder rowSb = new StringBuilder();
            for (int c = 0; c < MAX_COLS; c++) {
                String k = colName(c) + r;
                String raw = s.cells.getOrDefault(k, "");
                if (!raw.isEmpty()) {
                    if (rowSb.length() > 0) rowSb.append(" | ");
                    rowSb.append(k).append("=").append(evalCellDisplay(s, k, 0));
                }
            }
            if (rowSb.length() > 0) {
                sb.append("Baris ").append(r).append(": ").append(rowSb).append("\n");
            }
        }
        UiKit.dialog(this, getSharedPreferences("AnnasKeyboardPrefs", MODE_PRIVATE)).setTitle("Ringkasan Isi " + s.name)
            .setMessage(sb.toString()).show();
    }

    private void toggleViewportDialog() {
        String[] opts = {
            "Baris 1–25, Kolom A–M",
            "Baris 26–50, Kolom A–M",
            "Baris 51–60, Kolom A–M",
            "Baris 1–25, Kolom N–Z",
            "Baris 26–50, Kolom N–Z",
            "Baris 51–60, Kolom N–Z"
        };
        UiKit.dialog(this, uiPrefs).setTitle("Pilih Jendela Tampilan Grid").setItems(opts, (d, w) -> {
            rowOffset = (w % 3) * 25;
            colOffset = w >= 3 ? VIEW_COLS : 0;
            selRow = rowOffset + 1;
            selCol = colOffset;
            renderGrid();
            selectCell(selRow, selCol, true);
        }).show();
    }

    private void showFormulaHelpDialog() {
        UiKit.dialog(this, uiPrefs).setTitle("Panduan 30+ Rumus Excel")
            .setMessage(
                "• Matematika & Statistik:\n"
                + "  SUM(A1:A10), AVERAGE(A1:A10), MIN, MAX, MEDIAN, PRODUCT, COUNT, COUNTA,\n"
                + "  ROUND(x,n), FLOOR(x), CEILING(x), ABS(x), SQRT(x), POWER(x,y), MOD(x,y)\n\n"
                + "• Logika & Kondisi:\n"
                + "  IF(A1>=75,\"Lulus\",\"Ulang\"), AND(A1>0,B1>0), OR(...), NOT(...)\n"
                + "  COUNTIF(A1:A10,\">50\"), SUMIF(A1:A10,\"Lunas\",B1:B10)\n\n"
                + "• Teks & Tanggal:\n"
                + "  UPPER(A1), LOWER(A1), LEN(A1), TRIM(A1), CONCAT(A1,B1), LEFT(A1,3), RIGHT(A1,3), TODAY(), NOW()\n\n"
                + "• Lintas Sheet:\n"
                + "  =SUM(Sheet2!B2:B10) atau =Sheet1!A1 * 2"
            ).setPositiveButton("Mengerti", null).show();
    }

    private void showCellContextDialog() {
        String key = colName(selCol) + selRow;
        UiKit.dialog(this, uiPrefs).setTitle("Aksi Cepat Sel " + key)
            .setItems(new String[]{"Sunting isi/rumus", "Format Rupiah", "Format Persen", "Tebalkan / Normal", "Isi otomatis ke bawah", "Hapus isi sel"}, (d, w) -> {
                if (w == 0 && formulaInput != null) formulaInput.requestFocus();
                else if (w == 1) { curSheet().styles.computeIfAbsent(key, k -> new CellStyle()).numFmt = "currency"; renderGrid(); selectCell(selRow, selCol, true); }
                else if (w == 2) { curSheet().styles.computeIfAbsent(key, k -> new CellStyle()).numFmt = "percent"; renderGrid(); selectCell(selRow, selCol, true); }
                else if (w == 3) { CellStyle st = curSheet().styles.computeIfAbsent(key, k -> new CellStyle()); st.bold = !st.bold; renderGrid(); selectCell(selRow, selCol, true); }
                else if (w == 4) showAutoFillDialog();
                else { curSheet().cells.remove(key); renderGrid(); selectCell(selRow, selCol, true); }
            }).show();
    }

    // ====================== IMPOR & EKSPOR ======================

    private void startSave(String type, String ext, String mime) {
        pendingSaveType = type;
        OfficeUtils.launchFileSaver(this, REQ_SAVE, workbookTitle + ext, "Simpan Spreadsheet", "Excel");
    }

    private void quickShareExport(String type, String ext) {
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "shared_exports");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, workbookTitle + ext);
                try (FileOutputStream out = new FileOutputStream(f, false)) {
                    writeByType(out, type);
                }
                runOnUiThread(() -> OfficeUtils.shareLocalFile(this, f, f.getName()));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Gagal menyiapkan berkas: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_OPEN) {
            new Thread(() -> {
                try {
                    String name = getDisplayName(uri).toLowerCase(Locale.ROOT);
                    if (name.endsWith(".xlsx") || name.endsWith(".xlsm") || name.endsWith(".xltx")) {
                        readXlsxWorkbook(uri);
                    } else if (name.endsWith(".ods")) {
                        String tsv = readOds(uri);
                        sheets.clear();
                        SheetData s = new SheetData("Sheet1");
                        parseDelimitedIntoSheet(s, tsv, '\t');
                        sheets.add(s);
                        activeSheetIdx = 0;
                    } else {
                        String txt = readAllText(uri);
                        char delim = name.endsWith(".tsv") ? '\t' : ',';
                        sheets.clear();
                        SheetData s = new SheetData("Sheet1");
                        parseDelimitedIntoSheet(s, txt, delim);
                        sheets.add(s);
                        activeSheetIdx = 0;
                    }
                    workbookTitle = getDisplayName(uri).replaceAll("\\.[^.]+$", "");
                    runOnUiThread(() -> {
                        selRow = 1; selCol = 0; rowOffset = 0; colOffset = 0;
                        refreshAllUi(true);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Gagal membuka spreadsheet: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        } else if (requestCode == REQ_SAVE) {
            new Thread(() -> {
                try {
                    try (OutputStream out = OfficeUtils.openWrite(this, uri)) {
                        writeByType(out, pendingSaveType);
                    }
                    String savedName = getDisplayName(uri);
                    runOnUiThread(() -> {
                        setStatus("Berhasil disimpan: " + savedName);
                        UiKit.dialog(this, OfficeUtils.mainPrefs(this))
                            .setTitle("Spreadsheet Tersimpan")
                            .setMessage("Berkas \"" + savedName + "\" selesai diekspor.")
                            .setNeutralButton("Bagikan Sekarang", (d, w) -> OfficeUtils.shareContentUri(this, uri, savedName))
                            .show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Gagal menyimpan: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    private void writeByType(OutputStream out, String type) throws Exception {
        if ("xlsx".equals(type)) writeXlsxWorkbook(out);
        else if ("pdf".equals(type)) writePdfTable(out);
        else if ("html".equals(type)) writeHtmlTable(out);
        else if ("csv".equals(type)) writeDelimited(out, ',');
        else writeDelimited(out, '\t');
    }

    private void writeDelimited(OutputStream out, char delimiter) throws Exception {
        SheetData s = curSheet();
        int maxR = 1, maxC = 0;
        for (String k : s.cells.keySet()) {
            Matcher m = Pattern.compile("^([A-Z]+)([0-9]+)$").matcher(k);
            if (m.matches()) {
                maxC = Math.max(maxC, colIndex(m.group(1)));
                maxR = Math.max(maxR, Integer.parseInt(m.group(2)));
            }
        }
        StringBuilder b = new StringBuilder();
        for (int r = 1; r <= maxR; r++) {
            for (int c = 0; c <= maxC; c++) {
                if (c > 0) b.append(delimiter);
                String val = evalCellDisplay(s, colName(c) + r, 0);
                if (delimiter == ',' && (val.contains(",") || val.contains("\"") || val.contains("\n"))) {
                    b.append('"').append(val.replace("\"", "\"\"")).append('"');
                } else {
                    b.append(val);
                }
            }
            b.append('\n');
        }
        out.write(b.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void writeHtmlTable(OutputStream out) throws Exception {
        StringBuilder h = new StringBuilder("<!doctype html><html><head><meta charset='utf-8'><style>"
                + "body{font-family:sans-serif;padding:18px;}h2{margin-top:24px;}table{border-collapse:collapse;width:100%;}"
                + "th,td{border:1px solid #cbd5e1;padding:6px 10px;text-align:left;}th{background:#1e3a8a;color:#fff;}"
                + "</style></head><body>");
        for (SheetData s : sheets) {
            h.append("<h2>").append(OfficeUtils.htmlEscape(s.name)).append("</h2><table>");
            int maxR = 1, maxC = 0;
            for (String k : s.cells.keySet()) {
                Matcher m = Pattern.compile("^([A-Z]+)([0-9]+)$").matcher(k);
                if (m.matches()) { maxC = Math.max(maxC, colIndex(m.group(1))); maxR = Math.max(maxR, Integer.parseInt(m.group(2))); }
            }
            for (int r = 1; r <= maxR; r++) {
                h.append("<tr>");
                boolean hdr = r <= s.headerRows;
                for (int c = 0; c <= maxC; c++) {
                    String tag = hdr ? "th" : "td";
                    String key = colName(c) + r;
                    CellStyle st = s.styles.get(key);
                    String val = OfficeUtils.htmlEscape(evalCellDisplay(s, key, 0));
                    String styleAttr = (st != null && st.bold) ? " style='font-weight:bold'" : "";
                    h.append("<").append(tag).append(styleAttr).append(">").append(val).append("</").append(tag).append(">");
                }
                h.append("</tr>");
            }
            h.append("</table>");
        }
        h.append("</body></html>");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
    }

    private void writePdfTable(OutputStream out) throws Exception {
        PdfDocument pdf = new PdfDocument();
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint boldPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        boldPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        Paint linePaint = new Paint();
        linePaint.setColor(Color.parseColor("#CBD5E1"));
        linePaint.setStrokeWidth(1f);
        Paint hdrFill = new Paint();
        hdrFill.setColor(Color.parseColor("#E2E8F0"));

        int pw = 842, ph = 595, margin = 36; // A4 Landscape agar kolom tabel leluasa
        int pageNo = 1;

        for (SheetData s : sheets) {
            int maxR = 1, maxC = 0;
            for (String k : s.cells.keySet()) {
                Matcher m = Pattern.compile("^([A-Z]+)([0-9]+)$").matcher(k);
                if (m.matches()) { maxC = Math.max(maxC, colIndex(m.group(1))); maxR = Math.max(maxR, Integer.parseInt(m.group(2))); }
            }
            int colCount = Math.max(1, maxC + 1);
            float colW = (float) (pw - margin * 2) / colCount;
            float rowH = 22f;

            int r = 1;
            while (r <= maxR) {
                PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(pw, ph, pageNo++).create());
                Canvas cv = page.getCanvas();
                boldPaint.setColor(Color.BLACK);
                boldPaint.setTextSize(14f);
                cv.drawText(workbookTitle + " — " + s.name, margin, margin, boldPaint);

                float y = margin + 16f;
                boldPaint.setTextSize(9.5f);
                paint.setTextSize(9.5f);
                paint.setColor(Color.BLACK);

                while (r <= maxR && y + rowH <= ph - margin) {
                    boolean hdr = r <= s.headerRows;
                    if (hdr) cv.drawRect(margin, y, pw - margin, y + rowH, hdrFill);
                    cv.drawLine(margin, y, pw - margin, y, linePaint);
                    for (int c = 0; c < colCount; c++) {
                        float x = margin + c * colW;
                        cv.drawLine(x, y, x, y + rowH, linePaint);
                        String k = colName(c) + r;
                        String txt = evalCellDisplay(s, k, 0);
                        CellStyle st = s.styles.get(k);
                        Paint p = (hdr || (st != null && st.bold)) ? boldPaint : paint;
                        while (txt.length() > 1 && p.measureText(txt) > colW - 8) {
                            txt = txt.substring(0, txt.length() - 2) + "…";
                        }
                        cv.drawText(txt, x + 4f, y + 15f, p);
                    }
                    cv.drawLine(pw - margin, y, pw - margin, y + rowH, linePaint);
                    cv.drawLine(margin, y + rowH, pw - margin, y + rowH, linePaint);
                    y += rowH;
                    r++;
                }
                pdf.finishPage(page);
            }
        }
        pdf.writeTo(out);
        pdf.close();
    }

    private void writeXlsxWorkbook(OutputStream target) throws Exception {
        ZipOutputStream z = new ZipOutputStream(target);

        StringBuilder ct = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        StringBuilder wb = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
        StringBuilder wbRels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");

        for (int i = 0; i < sheets.size(); i++) {
            int n = i + 1;
            SheetData s = sheets.get(i);
            ct.append("<Override PartName=\"/xl/worksheets/sheet").append(n)
              .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
            wb.append("<sheet name=\"").append(OfficeUtils.xmlEscape(s.name))
              .append("\" sheetId=\"").append(n).append("\" r:id=\"rId").append(n).append("\"/>");
            wbRels.append("<Relationship Id=\"rId").append(n)
                  .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                  .append(n).append(".xml\"/>");
        }
        wbRels.append("<Relationship Id=\"rId").append(sheets.size() + 1)
              .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
        ct.append("</Types>");
        wb.append("</sheets></workbook>");

        OfficeUtils.putZip(z, "[Content_Types].xml", ct.toString());
        OfficeUtils.putZip(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
        OfficeUtils.putZip(z, "xl/workbook.xml", wb.toString());
        OfficeUtils.putZip(z, "xl/_rels/workbook.xml.rels", wbRels.toString());

        String fillHex = sheetTheme == 1 ? "DCECC8" : sheetTheme == 2 ? "FFE0B2" : sheetTheme == 3 ? "E1BEE7" : sheetTheme == 4 ? "B2EBF2" : sheetTheme == 5 ? "FFCDD2" : "CFE2F3";
        // Style indexes:
        // 0: Normal | 1: Header (Bold + theme fill) | 2: Bold only | 3: Currency | 4: Percent | 5: Currency+Bold
        String styles = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<numFmts count=\"2\">"
                + "<numFmt numFmtId=\"164\" formatCode=\"&quot;Rp&quot;#,##0\"/>"
                + "<numFmt numFmtId=\"165\" formatCode=\"0.0%\"/>"
                + "</numFmts>"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font><font><b/><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill><fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF" + fillHex + "\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"6\">"
                + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\"/>"
                + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
                + "<xf numFmtId=\"165\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
                + "<xf numFmtId=\"164\" fontId=\"1\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyNumberFormat=\"1\"/>"
                + "</cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>";
        OfficeUtils.putZip(z, "xl/styles.xml", styles);

        for (int i = 0; i < sheets.size(); i++) {
            SheetData s = sheets.get(i);
            StringBuilder sh = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
            if (s.headerRows > 0) {
                sh.append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"").append(s.headerRows)
                  .append("\" topLeftCell=\"A").append(s.headerRows + 1)
                  .append("\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>");
            }
            sh.append("<sheetData>");
            for (int r = 1; r <= MAX_ROWS; r++) {
                boolean any = false;
                for (int c = 0; c < MAX_COLS; c++) {
                    if (s.cells.containsKey(colName(c) + r)) { any = true; break; }
                }
                if (!any) continue;
                sh.append("<row r=\"").append(r).append("\">");
                for (int c = 0; c < MAX_COLS; c++) {
                    String key = colName(c) + r;
                    String v = s.cells.get(key);
                    if (v == null || v.isEmpty()) continue;
                    CellStyle st = s.styles.get(key);
                    int styleId = 0;
                    if (r <= s.headerRows) styleId = 1;
                    else if (st != null) {
                        if ("currency".equals(st.numFmt) && st.bold) styleId = 5;
                        else if ("currency".equals(st.numFmt)) styleId = 3;
                        else if ("percent".equals(st.numFmt)) styleId = 4;
                        else if (st.bold) styleId = 2;
                    }
                    sh.append("<c r=\"").append(key).append("\"");
                    if (styleId > 0) sh.append(" s=\"").append(styleId).append("\"");
                    if (v.startsWith("=")) {
                        Object res = evalValue(s, key, 0);
                        if (res instanceof Double) {
                            sh.append("><f>").append(OfficeUtils.xmlEscape(v.substring(1)))
                              .append("</f><v>").append(trimNum((Double) res)).append("</v></c>");
                        } else {
                            sh.append(" t=\"str\"><f>").append(OfficeUtils.xmlEscape(v.substring(1)))
                              .append("</f><v>").append(OfficeUtils.xmlEscape(String.valueOf(res))).append("</v></c>");
                        }
                    } else {
                        try {
                            Double.parseDouble(v);
                            sh.append("><v>").append(OfficeUtils.xmlEscape(v)).append("</v></c>");
                        } catch (Exception e) {
                            sh.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                              .append(OfficeUtils.xmlEscape(v)).append("</t></is></c>");
                        }
                    }
                }
                sh.append("</row>");
            }
            sh.append("</sheetData></worksheet>");
            OfficeUtils.putZip(z, "xl/worksheets/sheet" + (i + 1) + ".xml", sh.toString());
        }
        z.finish();
        z.flush();
    }

    private void readXlsxWorkbook(Uri uri) throws Exception {
        TreeMap<String, String> parts = new TreeMap<>();
        try (InputStream in = getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[4096]; int n;
                while ((n = z.read(buf)) != -1) b.write(buf, 0, n);
                parts.put(e.getName(), b.toString("UTF-8"));
            }
        }
        ArrayList<String> shared = new ArrayList<>();
        String ss = parts.get("xl/sharedStrings.xml");
        if (ss != null) {
            Matcher m = Pattern.compile("(?is)<si\\b[^>]*>(.*?)</si>").matcher(ss);
            while (m.find()) shared.add(OfficeUtils.stripXml(m.group(1)));
        }

        // Pemetaan rId -> Target dari xl/_rels/workbook.xml.rels
        LinkedHashMap<String, String> relMap = new LinkedHashMap<>();
        String relXml = parts.get("xl/_rels/workbook.xml.rels");
        if (relXml != null) {
            Matcher rm = Pattern.compile("(?is)<Relationship\\b([^>]*)>").matcher(relXml);
            while (rm.find()) {
                String attrs = rm.group(1);
                String id = extractAttr(attrs, "Id");
                String tgt = extractAttr(attrs, "Target");
                if (id != null && tgt != null) {
                    if (tgt.startsWith("/")) tgt = tgt.substring(1);
                    if (!tgt.startsWith("xl/")) tgt = "xl/" + tgt;
                    relMap.put(id, tgt);
                }
            }
        }

        ArrayList<SheetData> loadedSheets = new ArrayList<>();
        String wbXml = parts.get("xl/workbook.xml");
        if (wbXml != null) {
            Matcher sm = Pattern.compile("(?is)<sheet\\b([^>]*)>").matcher(wbXml);
            int idx = 1;
            while (sm.find()) {
                String attrs = sm.group(1);
                String name = extractAttr(attrs, "name");
                String rId = extractAttr(attrs, "r:id");
                String path = rId != null ? relMap.get(rId) : null;
                if (path == null) path = "xl/worksheets/sheet" + idx + ".xml";
                String xml = parts.get(path);
                if (xml != null) {
                    SheetData sd = new SheetData(name == null || name.isEmpty() ? "Sheet" + idx : OfficeUtils.xmlUnescape(name));
                    populateSheetFromXml(sd, xml, shared);
                    loadedSheets.add(sd);
                }
                idx++;
            }
        }
        if (loadedSheets.isEmpty() && parts.containsKey("xl/worksheets/sheet1.xml")) {
            SheetData sd = new SheetData("Sheet1");
            populateSheetFromXml(sd, parts.get("xl/worksheets/sheet1.xml"), shared);
            loadedSheets.add(sd);
        }
        if (loadedSheets.isEmpty()) throw new IllegalArgumentException("Lembar XLSX tidak ditemukan.");
        sheets.clear();
        sheets.addAll(loadedSheets);
        activeSheetIdx = 0;
    }

    private void populateSheetFromXml(SheetData sd, String sheetXml, ArrayList<String> shared) {
        Matcher cm = Pattern.compile("(?is)<c\\b([^>]*)>(.*?)</c>").matcher(sheetXml);
        while (cm.find()) {
            String attrs = cm.group(1), inner = cm.group(2);
            Matcher ref = Pattern.compile("(?i)\\br=\"([A-Z]+)([0-9]+)\"").matcher(attrs);
            if (!ref.find()) continue;
            int col = colIndex(ref.group(1)), row = Integer.parseInt(ref.group(2));
            if (row < 1 || row > MAX_ROWS || col < 0 || col >= MAX_COLS) continue;
            String value = "";
            Matcher formula = Pattern.compile("(?is)<f[^>]*>(.*?)</f>").matcher(inner);
            if (formula.find()) {
                value = "=" + OfficeUtils.stripXml(formula.group(1));
            } else {
                Matcher vm = Pattern.compile("(?is)<v[^>]*>(.*?)</v>").matcher(inner);
                if (attrs.matches("(?s).*\\bt=\"s\".*") && vm.find()) {
                    try { value = shared.get(Integer.parseInt(vm.group(1).trim())); } catch (Exception ignored) {}
                } else if (attrs.matches("(?s).*\\bt=\"inlineStr\".*")) {
                    value = OfficeUtils.stripXml(inner);
                } else if (vm.find(0)) {
                    value = OfficeUtils.xmlUnescape(vm.group(1).trim());
                }
            }
            if (!value.isEmpty()) sd.cells.put(colName(col) + row, value);
        }
    }

    private String readOds(Uri uri) throws Exception {
        String content = null;
        try (InputStream in = getContentResolver().openInputStream(uri); ZipInputStream z = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                if ("content.xml".equals(e.getName())) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] b = new byte[4096]; int n;
                    while ((n = z.read(b)) != -1) out.write(b, 0, n);
                    content = out.toString("UTF-8");
                    break;
                }
            }
        }
        if (content == null) throw new IllegalArgumentException("Isi lembar ODS tidak ditemukan");
        StringBuilder result = new StringBuilder();
        Matcher rows = Pattern.compile("(?is)<table:table-row\\b[^>]*>(.*?)</table:table-row>").matcher(content);
        while (rows.find()) {
            Matcher cells = Pattern.compile("(?is)<table:table-cell\\b([^>]*)>(.*?)</table:table-cell>|<table:table-cell\\b([^>]*)/>").matcher(rows.group(1));
            boolean first = true;
            while (cells.find()) {
                if (!first) result.append('\t');
                first = false;
                String inner = cells.group(2) == null ? "" : cells.group(2);
                Matcher text = Pattern.compile("(?is)<text:p[^>]*>(.*?)</text:p>").matcher(inner);
                StringBuilder val = new StringBuilder();
                while (text.find()) {
                    if (val.length() > 0) val.append(' ');
                    val.append(OfficeUtils.stripXml(text.group(1)));
                }
                result.append(val);
            }
            result.append('\n');
        }
        return result.toString();
    }

    private void parseDelimitedIntoSheet(SheetData s, String raw, char delim) {
        String[] lines = (raw == null ? "" : raw).replace("\r\n", "\n").split("\n");
        for (int r = 0; r < Math.min(MAX_ROWS, lines.length); r++) {
            String[] cols = splitLine(lines[r], delim);
            for (int c = 0; c < Math.min(MAX_COLS, cols.length); c++) {
                String v = cols[c] == null ? "" : cols[c].trim();
                if (!v.isEmpty()) s.cells.put(colName(c) + (r + 1), v);
            }
        }
    }

    private String[] splitLine(String line, char delim) {
        if (delim != ',') return line.split(Pattern.quote(String.valueOf(delim)), -1);
        ArrayList<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQ = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQ && i + 1 < line.length() && line.charAt(i + 1) == '"') { cur.append('"'); i++; }
                else inQ = !inQ;
            } else if (ch == ',' && !inQ) { out.add(cur.toString()); cur.setLength(0); }
            else cur.append(ch);
        }
        out.add(cur.toString());
        return out.toArray(new String[0]);
    }

    private String readAllText(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri);
             BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line; int lines = 0;
            while ((line = br.readLine()) != null && lines < MAX_ROWS + 5) {
                sb.append(line).append('\n');
                lines++;
            }
            return sb.toString();
        }
    }

    private String extractAttr(String attrs, String name) {
        Matcher m = Pattern.compile("\\b" + Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
        return m.find() ? m.group(1) : null;
    }

    // ====================== FORMULA ENGINE (30+ FUNGSI + LINTAS SHEET) ======================

    private String evalCellDisplay(SheetData sheet, String key, int depth) {
        String raw = sheet.cells.get(key);
        if (raw == null || raw.isEmpty()) return "";
        Object val = evalValue(sheet, key, depth);
        CellStyle st = sheet.styles.get(key);
        if (val instanceof Double) {
            double d = (Double) val;
            String fmt = st == null ? "general" : st.numFmt;
            if ("currency".equals(fmt)) {
                DecimalFormatSymbols sym = new DecimalFormatSymbols(new Locale("id", "ID"));
                DecimalFormat df = new DecimalFormat("#,##0", sym);
                return (d < 0 ? "-Rp" : "Rp") + df.format(Math.abs(Math.round(d)));
            } else if ("percent".equals(fmt)) {
                return trimNum(d * 100.0) + "%";
            } else if ("decimal".equals(fmt)) {
                return String.format(Locale.ROOT, "%.2f", d);
            } else if ("integer".equals(fmt)) {
                DecimalFormatSymbols sym = new DecimalFormatSymbols(new Locale("id", "ID"));
                return new DecimalFormat("#,##0", sym).format(Math.round(d));
            }
            return trimNum(d);
        }
        return String.valueOf(val);
    }

    private Object evalValue(SheetData sheet, String key, int depth) {
        if (depth > 16) return "#SIKLUS!";
        String raw = sheet.cells.get(key);
        if (raw == null || raw.isEmpty()) return 0.0;
        if (raw.startsWith("=")) {
            try {
                return new FormulaParser(sheet, raw.substring(1), depth + 1).parseAny();
            } catch (Exception e) {
                return "#ERR!";
            }
        }
        try { return Double.parseDouble(raw); }
        catch (Exception e) { return raw; }
    }

    private SheetData findSheetByName(String name) {
        if (name == null) return null;
        String t = name.trim().replaceAll("^'|'$", "");
        for (SheetData s : sheets) {
            if (s.name.equalsIgnoreCase(t)) return s;
        }
        return null;
    }

    private class FormulaParser {
        private final SheetData ctxSheet;
        private final String s;
        private final int depth;
        private int p = 0;

        FormulaParser(SheetData sheet, String expr, int depth) {
            this.ctxSheet = sheet;
            this.s = expr == null ? "" : expr.trim();
            this.depth = depth;
        }

        Object parseAny() {
            Object v = comparison();
            skip();
            if (p < s.length()) throw new IllegalArgumentException("Rumus tidak valid");
            return v;
        }

        Object comparison() {
            Object left = concatExpr();
            skip();
            String op = null;
            if (s.startsWith(">=", p) || s.startsWith("<=", p) || s.startsWith("<>", p) || s.startsWith("!=", p)) {
                op = s.substring(p, p + 2); p += 2;
            } else if (p < s.length() && (s.charAt(p) == '=' || s.charAt(p) == '>' || s.charAt(p) == '<')) {
                op = String.valueOf(s.charAt(p)); p++;
            }
            if (op == null) return left;
            Object right = concatExpr();
            int cmp = compareValues(left, right);
            if ("=".equals(op)) return cmp == 0 ? 1.0 : 0.0;
            if ("<>".equals(op) || "!=".equals(op)) return cmp != 0 ? 1.0 : 0.0;
            if (">".equals(op)) return cmp > 0 ? 1.0 : 0.0;
            if ("<".equals(op)) return cmp < 0 ? 1.0 : 0.0;
            if (">=".equals(op)) return cmp >= 0 ? 1.0 : 0.0;
            return cmp <= 0 ? 1.0 : 0.0;
        }

        Object concatExpr() {
            Object left = expression();
            while (true) {
                skip();
                if (take('&')) {
                    Object right = expression();
                    left = asStr(left) + asStr(right);
                } else return left;
            }
        }

        Object expression() {
            Object v = term();
            while (true) {
                skip();
                if (take('+')) v = asNum(v) + asNum(term());
                else if (take('-')) v = asNum(v) - asNum(term());
                else return v;
            }
        }

        Object term() {
            Object v = power();
            while (true) {
                skip();
                if (take('*')) v = asNum(v) * asNum(power());
                else if (take('/')) {
                    double d = asNum(power());
                    if (d == 0) throw new ArithmeticException();
                    v = asNum(v) / d;
                } else return v;
            }
        }

        Object power() {
            Object v = factor();
            skip();
            if (take('^')) return Math.pow(asNum(v), asNum(power()));
            return v;
        }

        Object factor() {
            skip();
            if (take('+')) return asNum(factor());
            if (take('-')) return -asNum(factor());
            if (take('(')) {
                Object v = comparison();
                need(')');
                return v;
            }
            if (p < s.length() && s.charAt(p) == '"') {
                p++;
                StringBuilder lit = new StringBuilder();
                while (p < s.length() && s.charAt(p) != '"') lit.append(s.charAt(p++));
                if (p < s.length() && s.charAt(p) == '"') p++;
                return lit.toString();
            }
            if (p < s.length() && Character.isLetter(s.charAt(p))) {
                int saved = p;
                String name = word();
                skip();
                if (p < s.length() && s.charAt(p) == '!') {
                    p++;
                    SheetData target = findSheetByName(name);
                    if (target == null) throw new IllegalArgumentException("Sheet tidak ditemukan");
                    String ref = word() + digits();
                    return evalCellObj(target, ref);
                }
                if (take('(')) {
                    String inside = untilClose();
                    return function(name.toUpperCase(Locale.ROOT), inside);
                }
                if (name.matches("[A-Za-z]{1,2}") && p < s.length() && Character.isDigit(s.charAt(p))) {
                    return evalCellObj(ctxSheet, name + digits());
                }
                if ("TRUE".equalsIgnoreCase(name)) return 1.0;
                if ("FALSE".equalsIgnoreCase(name)) return 0.0;
                p = saved;
            }
            if (p < s.length() && (Character.isDigit(s.charAt(p)) || s.charAt(p) == '.')) {
                return number();
            }
            throw new IllegalArgumentException("Bagian rumus tidak valid");
        }

        Object evalCellObj(SheetData targetSheet, String key) {
            String[] sp = splitCell(key);
            String normKey = sp[0] + Integer.parseInt(sp[1]);
            if (!targetSheet.cells.containsKey(normKey)) return 0.0;
            return evalValue(targetSheet, normKey, depth);
        }

        ArrayList<String> splitArgs(String raw) {
            ArrayList<String> args = new ArrayList<>();
            if (raw == null || raw.trim().isEmpty()) return args;
            StringBuilder cur = new StringBuilder();
            int dp = 0; boolean inQ = false;
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == '"') inQ = !inQ;
                if (!inQ) {
                    if (c == '(') dp++;
                    else if (c == ')') dp--;
                    else if ((c == ',' || c == ';') && dp == 0) {
                        args.add(cur.toString().trim());
                        cur.setLength(0);
                        continue;
                    }
                }
                cur.append(c);
            }
            if (cur.length() > 0) args.add(cur.toString().trim());
            return args;
        }

        ArrayList<Object> expandRangeValues(String arg, boolean includeEmpty) {
            ArrayList<Object> list = new ArrayList<>();
            SheetData target = ctxSheet;
            String rangeStr = arg.trim();
            if (rangeStr.contains("!")) {
                String[] parts = rangeStr.split("!", 2);
                SheetData found = findSheetByName(parts[0]);
                if (found != null) target = found;
                rangeStr = parts[1].trim();
            }
            if (rangeStr.contains(":")) {
                String[] ends = rangeStr.split(":", 2);
                String[] c1 = splitCell(ends[0]), c2 = splitCell(ends[1]);
                int r1 = Math.max(1, Integer.parseInt(c1[1])), r2 = Math.min(MAX_ROWS, Integer.parseInt(c2[1]));
                int k1 = colIndex(c1[0]), k2 = Math.min(MAX_COLS - 1, colIndex(c2[0]));
                for (int r = Math.min(r1, r2); r <= Math.max(r1, r2); r++) {
                    for (int c = Math.min(k1, k2); c <= Math.max(k1, k2); c++) {
                        String key = colName(c) + r;
                        if (target.cells.containsKey(key) && !target.cells.get(key).isEmpty()) {
                            list.add(evalValue(target, key, depth));
                        } else if (includeEmpty) {
                            list.add("");
                        }
                    }
                }
            } else {
                list.add(new FormulaParser(ctxSheet, arg, depth).parseAny());
            }
            return list;
        }

        ArrayList<Double> collectNums(ArrayList<String> args) {
            ArrayList<Double> nums = new ArrayList<>();
            for (String a : args) {
                for (Object o : expandRangeValues(a, false)) {
                    if (o instanceof Double) nums.add((Double) o);
                    else {
                        try { nums.add(Double.parseDouble(String.valueOf(o))); } catch (Exception ignored) {}
                    }
                }
            }
            return nums;
        }

        Object function(String name, String inside) {
            ArrayList<String> args = splitArgs(inside);
            if ("TODAY".equals(name)) return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
            if ("NOW".equals(name)) return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date());

            if ("IF".equals(name)) {
                if (args.size() < 2) throw new IllegalArgumentException();
                Object cond = new FormulaParser(ctxSheet, args.get(0), depth).parseAny();
                boolean truth = cond instanceof Double ? ((Double) cond != 0.0) : !String.valueOf(cond).isEmpty();
                if (truth) return new FormulaParser(ctxSheet, args.get(1), depth).parseAny();
                return args.size() >= 3 ? new FormulaParser(ctxSheet, args.get(2), depth).parseAny() : "";
            }
            if ("AND".equals(name)) {
                for (String a : args) {
                    Object o = new FormulaParser(ctxSheet, a, depth).parseAny();
                    if (o instanceof Double && (Double) o == 0.0) return 0.0;
                }
                return 1.0;
            }
            if ("OR".equals(name)) {
                for (String a : args) {
                    Object o = new FormulaParser(ctxSheet, a, depth).parseAny();
                    if (o instanceof Double && (Double) o != 0.0) return 1.0;
                }
                return 0.0;
            }
            if ("NOT".equals(name)) {
                Object o = args.isEmpty() ? 0.0 : new FormulaParser(ctxSheet, args.get(0), depth).parseAny();
                return (o instanceof Double && (Double) o != 0.0) ? 0.0 : 1.0;
            }
            if ("COUNTIF".equals(name) || "SUMIF".equals(name)) {
                if (args.size() < 2) throw new IllegalArgumentException();
                ArrayList<Object> condVals = expandRangeValues(args.get(0), true);
                String crit = unquote(asStr(new FormulaParser(ctxSheet, args.get(1), depth).parseAny()));
                ArrayList<Object> sumVals = args.size() >= 3 ? expandRangeValues(args.get(2), true) : condVals;
                int count = 0; double sum = 0;
                for (int i = 0; i < condVals.size(); i++) {
                    if (matchesCriteria(condVals.get(i), crit)) {
                        count++;
                        if (i < sumVals.size() && sumVals.get(i) instanceof Double) sum += (Double) sumVals.get(i);
                    }
                }
                return "COUNTIF".equals(name) ? (double) count : sum;
            }
            if ("UPPER".equals(name)) return args.isEmpty() ? "" : asStr(new FormulaParser(ctxSheet, args.get(0), depth).parseAny()).toUpperCase(Locale.ROOT);
            if ("LOWER".equals(name)) return args.isEmpty() ? "" : asStr(new FormulaParser(ctxSheet, args.get(0), depth).parseAny()).toLowerCase(Locale.ROOT);
            if ("TRIM".equals(name)) return args.isEmpty() ? "" : asStr(new FormulaParser(ctxSheet, args.get(0), depth).parseAny()).trim();
            if ("LEN".equals(name)) return args.isEmpty() ? 0.0 : (double) asStr(new FormulaParser(ctxSheet, args.get(0), depth).parseAny()).length();
            if ("CONCAT".equals(name) || "CONCATENATE".equals(name)) {
                StringBuilder sb = new StringBuilder();
                for (String a : args) for (Object o : expandRangeValues(a, false)) sb.append(asStr(o));
                return sb.toString();
            }
            if ("LEFT".equals(name) || "RIGHT".equals(name)) {
                String txt = args.isEmpty() ? "" : asStr(new FormulaParser(ctxSheet, args.get(0), depth).parseAny());
                int n = args.size() > 1 ? (int) asNum(new FormulaParser(ctxSheet, args.get(1), depth).parseAny()) : 1;
                n = Math.max(0, Math.min(txt.length(), n));
                return "LEFT".equals(name) ? txt.substring(0, n) : txt.substring(txt.length() - n);
            }
            if ("COUNTA".equals(name)) {
                int c = 0;
                for (String a : args) for (Object o : expandRangeValues(a, false)) if (!asStr(o).isEmpty()) c++;
                return (double) c;
            }

            ArrayList<Double> nums = collectNums(args);
            if ("SUM".equals(name)) { double t = 0; for (double n : nums) t += n; return t; }
            if ("PRODUCT".equals(name)) { if (nums.isEmpty()) return 0.0; double t = 1; for (double n : nums) t *= n; return t; }
            if ("AVERAGE".equals(name) || "AVG".equals(name)) { if (nums.isEmpty()) return 0.0; double t = 0; for (double n : nums) t += n; return t / nums.size(); }
            if ("MIN".equals(name)) { if (nums.isEmpty()) return 0.0; double m = Double.POSITIVE_INFINITY; for (double n : nums) m = Math.min(m, n); return m; }
            if ("MAX".equals(name)) { if (nums.isEmpty()) return 0.0; double m = Double.NEGATIVE_INFINITY; for (double n : nums) m = Math.max(m, n); return m; }
            if ("COUNT".equals(name)) return (double) nums.size();
            if ("MEDIAN".equals(name)) {
                if (nums.isEmpty()) return 0.0;
                Collections.sort(nums);
                int mid = nums.size() / 2;
                return nums.size() % 2 == 1 ? nums.get(mid) : (nums.get(mid - 1) + nums.get(mid)) / 2.0;
            }
            if ("ABS".equals(name)) return Math.abs(nums.isEmpty() ? 0 : nums.get(0));
            if ("SQRT".equals(name)) return Math.sqrt(Math.max(0, nums.isEmpty() ? 0 : nums.get(0)));
            if ("FLOOR".equals(name)) return Math.floor(nums.isEmpty() ? 0 : nums.get(0));
            if ("CEILING".equals(name) || "CEIL".equals(name)) return Math.ceil(nums.isEmpty() ? 0 : nums.get(0));
            if ("ROUND".equals(name)) {
                double val = nums.isEmpty() ? 0 : nums.get(0);
                int dec = nums.size() > 1 ? (int) Math.round(nums.get(1)) : 0;
                double sc = Math.pow(10, dec);
                return Math.round(val * sc) / sc;
            }
            if ("POWER".equals(name)) return nums.size() >= 2 ? Math.pow(nums.get(0), nums.get(1)) : 0.0;
            if ("MOD".equals(name)) return nums.size() >= 2 && nums.get(1) != 0 ? nums.get(0) % nums.get(1) : 0.0;

            throw new IllegalArgumentException("Fungsi belum didukung: " + name);
        }

        boolean matchesCriteria(Object val, String crit) {
            if (crit.startsWith(">=")) return compareNumOrStr(val, crit.substring(2)) >= 0;
            if (crit.startsWith("<=")) return compareNumOrStr(val, crit.substring(2)) <= 0;
            if (crit.startsWith("<>") || crit.startsWith("!=")) return compareNumOrStr(val, crit.substring(2)) != 0;
            if (crit.startsWith(">")) return compareNumOrStr(val, crit.substring(1)) > 0;
            if (crit.startsWith("<")) return compareNumOrStr(val, crit.substring(1)) < 0;
            if (crit.startsWith("=")) return compareNumOrStr(val, crit.substring(1)) == 0;
            return compareNumOrStr(val, crit) == 0;
        }

        int compareNumOrStr(Object a, String bStr) {
            try {
                double da = a instanceof Double ? (Double) a : Double.parseDouble(String.valueOf(a));
                double db = Double.parseDouble(bStr.trim());
                return Double.compare(da, db);
            } catch (Exception e) {
                return asStr(a).compareToIgnoreCase(bStr.trim());
            }
        }

        int compareValues(Object a, Object b) {
            if (a instanceof Double && b instanceof Double) return Double.compare((Double) a, (Double) b);
            try { return Double.compare(Double.parseDouble(asStr(a)), Double.parseDouble(asStr(b))); }
            catch (Exception e) { return asStr(a).compareToIgnoreCase(asStr(b)); }
        }

        double asNum(Object o) {
            if (o instanceof Double) return (Double) o;
            try { return Double.parseDouble(String.valueOf(o).trim()); } catch (Exception e) { return 0.0; }
        }

        String asStr(Object o) {
            if (o instanceof Double) return trimNum((Double) o);
            return o == null ? "" : String.valueOf(o);
        }

        String unquote(String t) {
            if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) return t.substring(1, t.length() - 1);
            return t;
        }

        String[] splitCell(String key) {
            Matcher m = Pattern.compile("(?i)([A-Z]+)([0-9]+)").matcher(key.trim());
            if (!m.matches()) throw new IllegalArgumentException("Referensi sel salah");
            return new String[]{m.group(1).toUpperCase(Locale.ROOT), m.group(2)};
        }

        String word() { int a = p; while (p < s.length() && (Character.isLetterOrDigit(s.charAt(p)) || s.charAt(p) == '_')) p++; return s.substring(a, p); }
        String digits() { int a = p; while (p < s.length() && Character.isDigit(s.charAt(p))) p++; return s.substring(a, p); }
        double number() { int a = p; while (p < s.length() && (Character.isDigit(s.charAt(p)) || s.charAt(p) == '.')) p++; return Double.parseDouble(s.substring(a, p)); }
        String untilClose() {
            int start = p, dp = 0; boolean inQ = false;
            while (p < s.length()) {
                char c = s.charAt(p);
                if (c == '"') inQ = !inQ;
                if (!inQ) {
                    if (c == '(') dp++;
                    if (c == ')') { if (dp == 0) { String r = s.substring(start, p); p++; return r; } dp--; }
                }
                p++;
            }
            throw new IllegalArgumentException("Kurung rumus tidak lengkap");
        }
        void skip() { while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++; }
        boolean take(char c) { skip(); if (p < s.length() && s.charAt(p) == c) { p++; return true; } return false; }
        void need(char c) { if (!take(c)) throw new IllegalArgumentException("Kurung rumus tidak lengkap"); }
    }

    // ====================== HELPERS ======================

    private String exportActiveSheetCsvPreview() {
        SheetData s = curSheet();
        StringBuilder sb = new StringBuilder();
        for (int r = 1; r <= 30; r++) {
            StringBuilder row = new StringBuilder();
            boolean any = false;
            for (int c = 0; c < 12; c++) {
                if (c > 0) row.append(',');
                String val = s.cells.get(colName(c) + r);
                if (val != null && !val.isEmpty()) {
                    any = true;
                    row.append(val.contains(",") ? "\"" + val.replace("\"", "\"\"") + "\"" : val);
                }
            }
            if (any) sb.append(row).append('\n');
        }
        return sb.toString();
    }

    private String colName(int c) { return String.valueOf((char) ('A' + Math.max(0, Math.min(25, c)))); }
    private int colIndex(String col) {
        String u = col == null ? "A" : col.trim().toUpperCase(Locale.ROOT);
        int idx = 0;
        for (int i = 0; i < u.length(); i++) idx = idx * 26 + (u.charAt(i) - 'A' + 1);
        return Math.max(0, idx - 1);
    }
    private String trimNum(double d) {
        if (Math.abs(d - Math.rint(d)) < 1e-9) return String.valueOf((long) Math.rint(d));
        return String.format(Locale.ROOT, "%.4f", d).replaceAll("0+$", "").replaceAll("\\.$", "");
    }
    private String formatDisplayName(String fmt) {
        if ("currency".equals(fmt)) return "Rupiah (Rp)";
        if ("percent".equals(fmt)) return "Persen (%)";
        if ("decimal".equals(fmt)) return "Desimal";
        if ("integer".equals(fmt)) return "Ribuan";
        return "Umum";
    }
    private int themeHeaderColor(int t, boolean dark) {
        if (dark) {
            if (t == 1) return Color.parseColor("#14532D");
            if (t == 2) return Color.parseColor("#7C2D12");
            if (t == 3) return Color.parseColor("#4C1D95");
            if (t == 4) return Color.parseColor("#164E63");
            if (t == 5) return Color.parseColor("#7F1D1D");
            return Color.parseColor("#1E3A8A");
        }
        if (t == 1) return Color.parseColor("#DCECC8");
        if (t == 2) return Color.parseColor("#FFE0B2");
        if (t == 3) return Color.parseColor("#E1BEE7");
        if (t == 4) return Color.parseColor("#B2EBF2");
        if (t == 5) return Color.parseColor("#FFCDD2");
        return Color.parseColor("#CFE2F3");
    }
    private int fillIndexToColor(int idx, boolean dark) {
        if (dark) {
            if (idx == 1) return Color.parseColor("#1E3A8A");
            if (idx == 2) return Color.parseColor("#14532D");
            if (idx == 3) return Color.parseColor("#713F12");
            if (idx == 4) return Color.parseColor("#7F1D1D");
            return UiKit.surface(uiPrefs);
        }
        if (idx == 1) return Color.parseColor("#DBEAFE");
        if (idx == 2) return Color.parseColor("#DCFCE7");
        if (idx == 3) return Color.parseColor("#FEF9C3");
        if (idx == 4) return Color.parseColor("#FEE2E2");
        return Color.WHITE;
    }
    private String sanitizeSheetName(String s) {
        return s == null ? "" : s.replaceAll("[\\\\/?*\\[\\]:]", "").trim();
    }
    private String uniqueSheetName(String desired) { return uniqueSheetNameExcept(desired, -1); }
    private String uniqueSheetNameExcept(String desired, int exceptIdx) {
        Set<String> used = new HashSet<>();
        for (int i = 0; i < sheets.size(); i++) if (i != exceptIdx) used.add(sheets.get(i).name.toLowerCase(Locale.ROOT));
        String cand = desired;
        int n = 2;
        while (used.contains(cand.toLowerCase(Locale.ROOT))) cand = desired + "_" + (n++);
        return cand;
    }
    private String getDisplayName(Uri uri) {
        String name = "Buku_Kerja";
        try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (i >= 0 && c.getString(i) != null) name = c.getString(i);
            }
        } catch (Exception ignored) {}
        return name;
    }
    private void setStatus(String s) { if (status != null) status.setText(s); }
}
