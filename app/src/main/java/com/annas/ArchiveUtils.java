package com.annas;

import com.github.junrar.Archive;
import com.github.junrar.rarfile.FileHeader;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.EncryptionMethod;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mesin Arsip Terpadu untuk File Manager Pro:
 * - Ekstrak ZIP, RAR (RAR <= v4), 7z, TAR, dan TAR.GZ / TGZ dengan proteksi Zip-Slip.
 * - Kompres/Buat ZIP (opsional password AES-256) dan 7z secara cepat.
 * - Catatan resmi: pembuatan file .rar baru tidak didukung karena format RAR berlisensi tertutup RARLab.
 */
public final class ArchiveUtils {

    private ArchiveUtils() {}

    public static final class ArchiveEntryInfo {
        public final String name;
        public final long size;
        public final boolean isDirectory;

        public ArchiveEntryInfo(String name, long size, boolean isDirectory) {
            this.name = name;
            this.size = size;
            this.isDirectory = isDirectory;
        }
    }

    public static boolean isArchiveFile(String name) {
        if (name == null) return false;
        String l = name.toLowerCase(Locale.ROOT);
        return l.endsWith(".zip") || l.endsWith(".rar") || l.endsWith(".7z")
                || l.endsWith(".tar") || l.endsWith(".tgz") || l.endsWith(".tar.gz");
    }

    public static List<ArchiveEntryInfo> listArchiveEntries(File archiveFile, String password) throws Exception {
        List<ArchiveEntryInfo> out = new ArrayList<>();
        String l = archiveFile.getName().toLowerCase(Locale.ROOT);
        if (l.endsWith(".zip")) {
            ZipFile zf = new ZipFile(archiveFile);
            if (password != null && !password.isEmpty()) zf.setPassword(password.toCharArray());
            for (net.lingala.zip4j.model.FileHeader fh : zf.getFileHeaders()) {
                out.add(new ArchiveEntryInfo(fh.getFileName(), fh.getUncompressedSize(), fh.isDirectory()));
            }
        } else if (l.endsWith(".rar")) {
            try (Archive arch = (password != null && !password.isEmpty())
                    ? new Archive(archiveFile, password) : new Archive(archiveFile)) {
                FileHeader fh;
                while ((fh = arch.nextFileHeader()) != null) {
                    String nm = fh.isUnicode() ? fh.getFileNameW() : fh.getFileNameString();
                    if (nm == null || nm.isEmpty()) nm = fh.getFileNameString();
                    out.add(new ArchiveEntryInfo(nm, fh.getFullUnpackSize(), fh.isDirectory()));
                }
            }
        } else if (l.endsWith(".7z")) {
            SevenZFile.Builder b = SevenZFile.builder().setFile(archiveFile);
            if (password != null && !password.isEmpty()) b.setPassword(password.toCharArray());
            try (SevenZFile sz = b.get()) {
                SevenZArchiveEntry e;
                while ((e = sz.getNextEntry()) != null) {
                    out.add(new ArchiveEntryInfo(e.getName(), e.getSize(), e.isDirectory()));
                }
            }
        } else if (l.endsWith(".tar") || l.endsWith(".tar.gz") || l.endsWith(".tgz")) {
            boolean gz = l.endsWith(".gz") || l.endsWith(".tgz");
            try (InputStream fis = new BufferedInputStream(new FileInputStream(archiveFile));
                 InputStream base = gz ? new GzipCompressorInputStream(fis) : fis;
                 TarArchiveInputStream tis = new TarArchiveInputStream(base)) {
                TarArchiveEntry e;
                while ((e = tis.getNextEntry()) != null) {
                    out.add(new ArchiveEntryInfo(e.getName(), e.getSize(), e.isDirectory()));
                }
            }
        } else {
            throw new IllegalArgumentException("Format arsip tidak dikenal: " + archiveFile.getName());
        }
        return out;
    }

    public static int extractArchive(File archiveFile, File destDir, String password) throws Exception {
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IllegalStateException("Gagal membuat folder tujuan: " + destDir.getAbsolutePath());
        }
        String destCanon = destDir.getCanonicalPath();
        String l = archiveFile.getName().toLowerCase(Locale.ROOT);
        int count = 0;

        if (l.endsWith(".zip")) {
            ZipFile zf = new ZipFile(archiveFile);
            if (zf.isEncrypted() && (password == null || password.isEmpty())) {
                throw new IllegalStateException("PASSWORD_REQUIRED");
            }
            if (password != null && !password.isEmpty()) zf.setPassword(password.toCharArray());
            List<net.lingala.zip4j.model.FileHeader> headers = zf.getFileHeaders();
            for (net.lingala.zip4j.model.FileHeader fh : headers) {
                File target = safeResolve(destDir, destCanon, fh.getFileName());
                if (target == null) continue;
                zf.extractFile(fh, destDir.getAbsolutePath());
                count++;
            }
            return count;
        }

        if (l.endsWith(".rar")) {
            try (Archive arch = (password != null && !password.isEmpty())
                    ? new Archive(archiveFile, password) : new Archive(archiveFile)) {
                if (arch.isEncrypted() && (password == null || password.isEmpty())) {
                    throw new IllegalStateException("PASSWORD_REQUIRED");
                }
                FileHeader fh;
                while ((fh = arch.nextFileHeader()) != null) {
                    String nm = fh.isUnicode() ? fh.getFileNameW() : fh.getFileNameString();
                    if (nm == null || nm.isEmpty()) nm = fh.getFileNameString();
                    File target = safeResolve(destDir, destCanon, nm.replace('\\', '/'));
                    if (target == null) continue;
                    if (fh.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File parent = target.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(target)) {
                            arch.extractFile(fh, fos);
                        }
                        count++;
                    }
                }
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage().toLowerCase(Locale.ROOT) : "";
                if (msg.contains("rar5") || msg.contains("unsupported")) {
                    throw new IllegalStateException("File ini memakai format RAR5 yang belum didukung ekstraktor bawaan (gunakan RAR4/ZIP/7z).");
                }
                throw e;
            }
            return count;
        }

        if (l.endsWith(".7z")) {
            SevenZFile.Builder b = SevenZFile.builder().setFile(archiveFile);
            if (password != null && !password.isEmpty()) b.setPassword(password.toCharArray());
            try (SevenZFile sz = b.get()) {
                SevenZArchiveEntry e;
                byte[] buf = new byte[16384];
                while ((e = sz.getNextEntry()) != null) {
                    File target = safeResolve(destDir, destCanon, e.getName());
                    if (target == null) continue;
                    if (e.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File parent = target.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(target)) {
                            int n;
                            while ((n = sz.read(buf)) > 0) fos.write(buf, 0, n);
                        }
                        count++;
                    }
                }
            }
            return count;
        }

        if (l.endsWith(".tar") || l.endsWith(".tar.gz") || l.endsWith(".tgz")) {
            boolean gz = l.endsWith(".gz") || l.endsWith(".tgz");
            byte[] buf = new byte[16384];
            try (InputStream fis = new BufferedInputStream(new FileInputStream(archiveFile));
                 InputStream base = gz ? new GzipCompressorInputStream(fis) : fis;
                 TarArchiveInputStream tis = new TarArchiveInputStream(base)) {
                TarArchiveEntry e;
                while ((e = tis.getNextEntry()) != null) {
                    File target = safeResolve(destDir, destCanon, e.getName());
                    if (target == null) continue;
                    if (e.isDirectory()) {
                        target.mkdirs();
                    } else {
                        File parent = target.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(target)) {
                            int n;
                            while ((n = tis.read(buf)) > 0) fos.write(buf, 0, n);
                        }
                        count++;
                    }
                }
            }
            return count;
        }

        throw new IllegalArgumentException("Format arsip tidak didukung.");
    }

    public static void createZip(List<File> sources, File outZip, String password) throws Exception {
        if (outZip.exists()) outZip.delete();
        ZipFile zf = (password != null && !password.isEmpty())
                ? new ZipFile(outZip, password.toCharArray()) : new ZipFile(outZip);
        ZipParameters params = new ZipParameters();
        if (password != null && !password.isEmpty()) {
            params.setEncryptFiles(true);
            params.setEncryptionMethod(EncryptionMethod.AES);
        }
        for (File src : sources) {
            if (src == null || !src.exists()) continue;
            if (src.isDirectory()) zf.addFolder(src, params);
            else zf.addFile(src, params);
        }
    }

    public static void create7z(List<File> sources, File out7z) throws Exception {
        if (out7z.exists()) out7z.delete();
        try (SevenZOutputFile szOut = new SevenZOutputFile(out7z)) {
            for (File src : sources) {
                if (src != null && src.exists()) addTo7zRecursive(szOut, src, src.getName());
            }
            szOut.finish();
        }
    }

    private static void addTo7zRecursive(SevenZOutputFile szOut, File file, String entryName) throws Exception {
        SevenZArchiveEntry entry = szOut.createArchiveEntry(file, entryName);
        szOut.putArchiveEntry(entry);
        if (file.isFile()) {
            byte[] buf = new byte[16384];
            try (FileInputStream fis = new FileInputStream(file)) {
                int n;
                while ((n = fis.read(buf)) > 0) szOut.write(buf, 0, n);
            }
            szOut.closeArchiveEntry();
        } else {
            szOut.closeArchiveEntry();
            File[] children = file.listFiles();
            if (children != null) {
                for (File ch : children) {
                    addTo7zRecursive(szOut, ch, entryName + "/" + ch.getName());
                }
            }
        }
    }

    private static File safeResolve(File destDir, String destCanon, String entryName) throws Exception {
        if (entryName == null || entryName.trim().isEmpty()) return null;
        File f = new File(destDir, entryName);
        String c = f.getCanonicalPath();
        if (!c.equals(destCanon) && !c.startsWith(destCanon + File.separator)) {
            return null;
        }
        return f;
    }
}
