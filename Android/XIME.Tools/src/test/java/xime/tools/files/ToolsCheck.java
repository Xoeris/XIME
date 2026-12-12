package xime.tools.files;

import java.io.File;
import java.io.FileInputStream;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.Random;

/**
 * Self check that runs on the desktop ({@code java}) and on a device ({@code app_process}). Arguments: an empty work folder, and for the APK tools also an APK
 * and a PKCS12 keystore (password "android"). The APK results stay in the work folder for aapt2 and apksigner.
 */
public final class ToolsCheck {
    public static void main(String[] args) throws Exception {
        File work = new File(args[0]);
        files(work);
        if (args.length > 2) apks(work, new File(args[1]), new File(args[2]));
        System.out.println("tools checks ok");
    }

    private static void files(File work) throws Exception {
        File source = new File(work, "data.bin");
        byte[] data = new byte[(2 << 20) + 12345];
        new Random(7).nextBytes(data);
        Files.write(source.toPath(), data);

        File parts = new File(work, "parts");
        check(parts.mkdirs());
        check(FileTools.split(source, 1 << 20, parts) == 3);
        File merged = FileTools.merge(new File(parts, "data.bin.001"));
        check(Arrays.equals(Files.readAllBytes(merged.toPath()), data));
        check(new File(parts, "data.bin.002").delete());
        check(merged.delete());
        check(fails(() -> FileTools.merge(new File(parts, "data.bin.001"))), "a missing part must be noticed");
        check(!merged.exists());

        for (int length : new int[]{0, 5, 1 << 20, (2 << 20) + 12345}) {
            File plain = new File(work, "plain" + length);
            Files.write(plain.toPath(), Arrays.copyOf(data, length));
            File locked = FileTools.encrypt(plain, "pässword".toCharArray());
            File opened = FileTools.decrypt(locked, "pässword".toCharArray());
            check(!opened.equals(plain), "decrypting must not overwrite the original");
            check(Arrays.equals(Files.readAllBytes(opened.toPath()), Arrays.copyOf(data, length)));
            check(fails(() -> FileTools.decrypt(locked, "wrong".toCharArray())));
            byte[] cut = Files.readAllBytes(locked.toPath());
            if (length > 1 << 20) {
                // Cut at a chunk boundary: only the last-chunk mark can catch this.
                Files.write(locked.toPath(), Arrays.copyOf(cut, 25 + (1 << 20) + 16));
                check(fails(() -> FileTools.decrypt(locked, "pässword".toCharArray())));
            }
        }

        File abc = new File(work, "abc");
        Files.write(abc.toPath(), "abc".getBytes("UTF-8"));
        check(FileTools.checksums(abc).get("MD5").equals("900150983cd24fb0d6963f7d28e17f72"));
        check(FileTools.checksums(abc).get("CRC32").equals("352441c2"));
        check(FileTools.exportList(Collections.singletonList(parts), new File(work, "list.txt")) == 3);
        check(FileTools.parseMode("0755") == 493);
        check(fails(() -> FileTools.parseMode("888")));
        check(!FileTools.isAccountName("a;rm -rf /") && !FileTools.isAccountName("-R"));
        check(FileTools.quote("it's").equals("'it'\\''s'"));
    }

    private static void apks(File work, File apk, File store) throws Exception {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (FileInputStream in = new FileInputStream(store)) {
            keys.load(in, "android".toCharArray());
        }
        String alias = keys.aliases().nextElement();
        PrivateKey key = (PrivateKey) keys.getKey(alias, "android".toCharArray());
        X509Certificate certificate = (X509Certificate) keys.getCertificate(alias);

        File out = new File(work, "unsigned.apk");
        ApkTools.sign(apk, new File(work, "signed.apk"), key, certificate);

        ApkTools.changePackage(apk, out, "com.example.cloned");
        ApkTools.sign(out, new File(work, "cloned.apk"), key, certificate);

        System.out.println("paths shortened: " + ApkTools.shortenResourcePaths(apk, out));
        ApkTools.sign(out, new File(work, "short.apk"), key, certificate);

        System.out.println("paths restored: " + ApkTools.restoreResourcePaths(new File(work, "short.apk"), out));
        ApkTools.sign(out, new File(work, "restored.apk"), key, certificate);

        System.out.println("multiplexed: " + ApkTools.multiplexResources(apk, out));
        ApkTools.sign(out, new File(work, "multiplexed.apk"), key, certificate);

        String find = System.getProperty("find", "a");
        System.out.println("translated: " + ApkTools.translateXmlStrings(apk, out, s -> s.contains(find) ? s.replace(find, "XIME_TR") : s));
        ApkTools.sign(out, new File(work, "translated.apk"), key, certificate);

        System.out.println("dex deobfuscated: " + ApkTools.deobfuscateDex(apk, out));
        ApkTools.sign(out, new File(work, "deobf.apk"), key, certificate);

        System.out.println("dex decrypted: " + ApkTools.decryptDexStrings(apk, out));
        ApkTools.sign(out, new File(work, "decrypted.apk"), key, certificate);

        ApkTools.injectDocumentsProvider(apk, out);
        ApkTools.sign(out, new File(work, "docprovider.apk"), key, certificate);
        check(fails(() -> ApkTools.injectDocumentsProvider(new File(work, "docprovider.apk"), out)), "duplicate doc provider must fail");

        System.out.println("methods logged: " + ApkTools.injectMethodLogs(apk, out, ""));
        ApkTools.sign(out, new File(work, "logged.apk"), key, certificate);

        System.out.println("dex files: " + ApkTools.redivideDex(apk, out, 0));
        ApkTools.sign(out, new File(work, "dex.apk"), key, certificate);
        System.out.println("dex files at 500 classes: " + ApkTools.redivideDex(apk, out, 500));
        ApkTools.sign(out, new File(work, "dex500.apk"), key, certificate);

        System.out.println("replaced: " + ApkTools.replaceInXml(apk, out, find, "XIMECHECK"));
        ApkTools.sign(out, new File(work, "replaced.apk"), key, certificate);
        check(fails(() -> ApkTools.replaceInXml(apk, out, "no such text 8d1f", "x")));
        check(fails(() -> ApkTools.changePackage(apk, out, "bad name")));
    }

    private static void check(boolean ok) {
        check(ok, "check failed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private interface Attempt {
        void run() throws Exception;
    }

    private static boolean fails(Attempt attempt) {
        try {
            attempt.run();
            return false;
        } catch (Exception expected) {
            return true;
        }
    }
}
