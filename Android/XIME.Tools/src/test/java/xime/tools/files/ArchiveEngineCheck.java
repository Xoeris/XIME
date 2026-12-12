package xime.tools.files;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Collections;

/** Plain-JVM check of ArchiveEngine and DocumentText: run {@code main} with commons-compress and xz on the classpath. */
public class ArchiveEngineCheck {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("arc").toFile();
        File zip = new File(root, "t.zip");
        try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(zip)) {
            put(out, "dir/a.txt", "alpha");
            put(out, "b.txt", "beta");
            put(out, "../evil.txt", "evil");
        }
        File dest = new File(root, "out");
        ArchiveEngine.Result r = ArchiveEngine.extract(zip, null, null, "", dest, ArchiveEngine.Conflict.KEEP_BOTH, n -> { });
        expect(r.extracted == 2 && r.refused.size() == 1, "zip slip refused");
        expect(!new File(root, "evil.txt").exists(), "nothing outside the folder");
        expect(read(new File(dest, "dir/a.txt")).equals("alpha"), "content");
        Files.write(new File(dest, "b.txt").toPath(), "mine".getBytes());
        ArchiveEngine.extract(zip, null, Collections.singleton("b.txt"), "", dest, ArchiveEngine.Conflict.SKIP, n -> { });
        expect(read(new File(dest, "b.txt")).equals("mine"), "skip keeps the file");
        ArchiveEngine.extract(zip, null, Collections.singleton("b.txt"), "", dest, ArchiveEngine.Conflict.KEEP_BOTH, n -> { });
        expect(read(new File(dest, "b (1).txt")).equals("beta"), "keep both");
        ArchiveEngine.extract(zip, null, Collections.singleton("dir/"), "dir/", new File(root, "flat"), ArchiveEngine.Conflict.SKIP, n -> { });
        expect(new File(root, "flat/a.txt").isFile(), "folder selection is stripped");
        expect(ArchiveEngine.test(zip, null, n -> { }) == 3, "test counts");

        File seven = new File(root, "t.7z");
        try (SevenZOutputFile out = new SevenZOutputFile(seven, "pw".toCharArray())) {
            SevenZArchiveEntry e = new SevenZArchiveEntry();
            e.setName("s.txt");
            out.putArchiveEntry(e);
            out.write("secret".getBytes());
            out.closeArchiveEntry();
        }
        try {
            ArchiveEngine.test(seven, null, n -> { });
            throw new AssertionError("password not asked");
        } catch (ArchiveEngine.PasswordException expected) {
        }
        ArchiveEngine.extract(seven, "pw".toCharArray(), null, "", new File(root, "s"), ArchiveEngine.Conflict.SKIP, n -> { });
        expect(read(new File(root, "s/s.txt")).equals("secret"), "7z with password");

        File tar = new File(root, "t.tar.xz");
        try (TarArchiveOutputStream out = new TarArchiveOutputStream(new XZCompressorOutputStream(new FileOutputStream(tar)))) {
            TarArchiveEntry e = new TarArchiveEntry("x/y.txt");
            e.setSize(2);
            out.putArchiveEntry(e);
            out.write("ok".getBytes());
            out.closeArchiveEntry();
        }
        expect(ArchiveEngine.list(tar, null).get(0).name.equals("x/y.txt"), "tar.xz");

        File docx = new File(root, "d.docx");
        try (ZipArchiveOutputStream out = new ZipArchiveOutputStream(docx)) {
            put(out, "word/document.xml", "<w:document><w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p><w:p><w:r><w:t>World</w:t></w:r></w:p></w:body></w:document>");
        }
        expect(DocumentText.read(docx).equals("Hello\nWorld\n"), "docx text");
        System.out.println("archive and document checks ok");
    }

    private static void put(ZipArchiveOutputStream out, String name, String text) throws Exception {
        out.putArchiveEntry(new ZipArchiveEntry(name));
        out.write(text.getBytes());
        out.closeArchiveEntry();
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()));
    }

    private static void expect(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
