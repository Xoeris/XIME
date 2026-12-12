package xime.tools.files;

import com.github.junrar.Archive;
import com.github.junrar.exception.RarException;
import com.github.junrar.rarfile.FileHeader;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Reads, tests and extracts ZIP (and APK/JAR), 7z, RAR, TAR and gzip/bzip2/xz files. No Android classes. */
public final class ArchiveEngine {
    private ArchiveEngine() {
    }

    public static final class Entry {
        /** Path inside the archive with '/' separators; folders end with '/'. */
        public final String name;
        public final long size;
        public final boolean directory;

        Entry(String rawName, long size, boolean directory) {
            String clean = rawName.replace('\\', '/');
            while (clean.startsWith("/") || clean.startsWith("./")) {
                clean = clean.substring(clean.startsWith("/") ? 1 : 2);
            }
            if (directory && !clean.endsWith("/")) clean = clean + "/";
            this.name = clean;
            this.size = size;
            this.directory = directory;
        }
    }

    /** The archive is encrypted and the password is missing, wrong or of a kind that cannot be read. */
    public static final class PasswordException extends IOException {
        public PasswordException(String message) {
            super(message);
        }
    }

    public enum Conflict { KEEP_BOTH, OVERWRITE, SKIP }

    public interface Progress {
        void onFile(String name);
    }

    public static final class Result {
        public int extracted;
        public int skipped;
        /** Entries refused because they would land outside the destination, with the reason. */
        public final List<String> refused = new ArrayList<>();
    }

    private interface Visitor {
        /** @param content the entry's bytes, or null for a folder or when the entry was not asked for */
        void visit(Entry entry, Content content) throws IOException;
    }

    private interface Content {
        InputStream open() throws IOException;
    }

    public static boolean supports(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        for (String end : new String[]{".zip", ".jar", ".apks", ".apkm", ".xapk", ".aar", ".7z", ".rar", ".tar",
                ".tar.gz", ".tgz", ".tar.bz2", ".tbz2", ".tar.xz", ".txz", ".gz", ".bz2", ".xz"}) {
            if (name.endsWith(end)) return true;
        }
        return false;
    }

    public static List<Entry> list(File archive, char[] password) throws IOException {
        List<Entry> entries = new ArrayList<>();
        walk(archive, password, (entry, content) -> entries.add(entry));
        return entries;
    }

    /** Reads every byte of every file, which makes the formats check their checksums. Returns the file count. */
    public static int test(File archive, char[] password, Progress progress) throws IOException {
        int[] files = {0};
        byte[] buffer = new byte[64 * 1024];
        walk(archive, password, (entry, content) -> {
            if (content == null) return;
            progress.onFile(entry.name);
            try (InputStream in = content.open()) {
                long total = 0;
                for (int n; (n = in.read(buffer)) != -1; total += n) stopIfCancelled();
                if (entry.size >= 0 && total != entry.size) {
                    throw new IOException(entry.name + ": expected " + entry.size + " bytes, read " + total);
                }
            }
            files[0]++;
        });
        return files[0];
    }

    /**
     * @param selected entry names to extract (a folder name takes everything under it); null extracts all
     * @param strip    folder prefix removed from the names, so extracting from inside a folder stays flat
     */
    public static Result extract(File archive, char[] password, Set<String> selected, String strip,
                                 File destination, Conflict conflict, Progress progress) throws IOException {
        if (!destination.isDirectory() && !destination.mkdirs()) {
            throw new IOException("Cannot create " + destination);
        }
        Result result = new Result();
        walk(archive, password, (entry, content) -> {
            stopIfCancelled();
            if (!isSelected(entry.name, selected)) return;
            String relative = strip != null && entry.name.startsWith(strip)
                    ? entry.name.substring(strip.length()) : entry.name;
            if (relative.isEmpty()) return;
            File target;
            try {
                target = safeTarget(destination, relative);
            } catch (IOException outside) {
                result.refused.add(entry.name);
                return;
            }
            if (entry.directory) {
                if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Cannot create " + target);
                return;
            }
            if (content == null) return;
            if (target.exists()) {
                if (conflict == Conflict.SKIP || target.isDirectory()
                        || target.getCanonicalFile().equals(archive.getCanonicalFile())) {
                    result.skipped++;
                    return;
                }
                if (conflict == Conflict.KEEP_BOTH) target = freeName(target);
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new IOException("Cannot create " + parent);
            }
            progress.onFile(entry.name);
            // Written beside the target first: a failed or cancelled read never damages an existing file.
            File part = File.createTempFile(".xime-", ".part", parent);
            try {
                try (InputStream in = content.open(); OutputStream out = new FileOutputStream(part)) {
                    byte[] buffer = new byte[64 * 1024];
                    for (int n; (n = in.read(buffer)) != -1; ) {
                        stopIfCancelled();
                        out.write(buffer, 0, n);
                    }
                }
                if (!part.renameTo(target)) throw new IOException("Cannot write " + target);
                result.extracted++;
            } finally {
                if (part.exists()) part.delete();
            }
        });
        return result;
    }

    static boolean isSelected(String name, Set<String> selected) {
        if (selected == null) return true;
        for (String chosen : selected) {
            if (name.equals(chosen) || (chosen.endsWith("/") && name.startsWith(chosen))) return true;
        }
        return false;
    }

    /** Refuses names such as {@code ../../x} that would write outside the chosen folder ("zip slip"). */
    static File safeTarget(File root, String name) throws IOException {
        File target = new File(root, name).getCanonicalFile();
        String base = root.getCanonicalPath();
        if (!target.getPath().startsWith(base.endsWith(File.separator) ? base : base + File.separator)) {
            throw new IOException("Unsafe path: " + name);
        }
        return target;
    }

    private static File freeName(File taken) {
        String name = taken.getName();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String end = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File candidate = new File(taken.getParentFile(), stem + " (" + i + ")" + end);
            if (!candidate.exists()) return candidate;
        }
    }

    private static void stopIfCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
    }

    private static void walk(File archive, char[] password, Visitor visitor) throws IOException {
        String name = archive.getName().toLowerCase(Locale.ROOT);
        if (name.endsWith(".7z")) {
            walkSevenZ(archive, password, visitor);
        } else if (name.endsWith(".rar")) {
            walkRar(archive, password, visitor);
        } else if (name.endsWith(".tar") || name.endsWith(".tgz") || name.endsWith(".tbz2") || name.endsWith(".txz")
                || name.contains(".tar.")) {
            walkTar(archive, visitor);
        } else if (name.endsWith(".gz") || name.endsWith(".bz2") || name.endsWith(".xz")) {
            String inner = archive.getName().substring(0, archive.getName().lastIndexOf('.'));
            visitor.visit(new Entry(inner, -1, false), () -> decompress(archive));
        } else {
            walkZip(archive, visitor);
        }
    }

    private static void walkZip(File archive, Visitor visitor) throws IOException {
        try (ZipFile zip = ZipFile.builder().setFile(archive).get()) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry e = entries.nextElement();
                if (e.isUnixSymlink()) continue;
                Entry entry = new Entry(e.getName(), e.getSize(), e.isDirectory());
                visitor.visit(entry, entry.directory ? null : () -> {
                    if (e.getGeneralPurposeBit().usesEncryption()) {
                        throw new PasswordException("Password-protected ZIP files are not supported yet");
                    }
                    if (!zip.canReadEntryData(e)) throw new IOException(e.getName() + ": unsupported compression");
                    return zip.getInputStream(e);
                });
            }
        }
    }

    private static void walkSevenZ(File archive, char[] password, Visitor visitor) throws IOException {
        try (SevenZFile sevenZ = SevenZFile.builder().setFile(archive).setPassword(password).get()) {
            for (SevenZArchiveEntry e; (e = sevenZ.getNextEntry()) != null; ) {
                Entry entry = new Entry(e.getName(), e.getSize(), e.isDirectory());
                visitor.visit(entry, entry.directory ? null : () -> new InputStream() {
                    @Override
                    public int read() throws IOException {
                        return sevenZ.read();
                    }

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        return sevenZ.read(b, off, len);
                    }
                });
            }
        } catch (org.apache.commons.compress.PasswordRequiredException e) {
            throw new PasswordException("Password required");
        } catch (IOException e) {
            // With a password given, a decoding failure almost always means it was wrong.
            if (password != null && !(e instanceof InterruptedIOException)) {
                throw new PasswordException("Wrong password or damaged archive");
            }
            throw e;
        }
    }

    private static void walkRar(File archive, char[] password, Visitor visitor) throws IOException {
        String secret = password == null ? null : new String(password);
        try (Archive rar = new Archive(archive, secret)) {
            if (rar.isEncrypted() && secret == null) throw new PasswordException("Password required");
            for (FileHeader header : rar.getFileHeaders()) {
                Entry entry = new Entry(header.getFileName(), header.getFullUnpackSize(), header.isDirectory());
                visitor.visit(entry, entry.directory ? null : () -> {
                    if (header.isEncrypted() && secret == null) throw new PasswordException("Password required");
                    return rar.getInputStream(header);
                });
            }
        } catch (RarException e) {
            if (secret != null) throw new PasswordException("Wrong password or damaged archive");
            throw new IOException("Cannot read this RAR file (" + e.getClass().getSimpleName() + ")", e);
        }
    }

    private static void walkTar(File archive, Visitor visitor) throws IOException {
        try (TarArchiveInputStream tar = new TarArchiveInputStream(decompress(archive))) {
            for (TarArchiveEntry e; (e = tar.getNextEntry()) != null; ) {
                // Links and device nodes are left out: following them could write anywhere.
                if (!e.isDirectory() && !e.isFile()) continue;
                Entry entry = new Entry(e.getName(), e.getSize(), e.isDirectory());
                visitor.visit(entry, entry.directory ? null : () -> new InputStream() {
                    @Override
                    public int read() throws IOException {
                        return tar.read();
                    }

                    @Override
                    public int read(byte[] b, int off, int len) throws IOException {
                        return tar.read(b, off, len);
                    }
                });
            }
        }
    }

    private static InputStream decompress(File file) throws IOException {
        String name = file.getName().toLowerCase(Locale.ROOT);
        InputStream raw = new BufferedInputStream(new FileInputStream(file));
        try {
            if (name.endsWith("gz")) return new GzipCompressorInputStream(raw, true);
            if (name.endsWith("bz2")) return new BZip2CompressorInputStream(raw, true);
            if (name.endsWith("xz")) return new XZCompressorInputStream(raw, true);
            return raw;
        } catch (IOException e) {
            raw.close();
            throw e;
        }
    }
}
