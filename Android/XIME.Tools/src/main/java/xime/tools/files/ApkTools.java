package xime.tools.files;

import com.android.apksig.ApkSigner;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import com.reandroid.apk.ApkModule;
import com.reandroid.apk.DexFileInputSource;
import com.reandroid.apk.ResFile;
import com.reandroid.archive.ByteInputSource;
import com.reandroid.archive.InputSource;
import com.reandroid.arsc.chunk.PackageBlock;
import com.reandroid.arsc.chunk.TableBlock;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlDocument;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.item.StringItem;
import com.reandroid.arsc.value.ValueType;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Rewrites APK files, free of Android classes. Each method reads {@code in} and writes a new, <em>unsigned</em>
 * {@code out}; {@link #sign} has to follow before the result can be installed. The input is never changed.
 */
public final class ApkTools {
    private ApkTools() {
    }

    /**
     * Signs with the v1, v2 and v3 schemes, replacing any signature, and aligns uncompressed entries (4 bytes, native
     * libraries 16 KB), which is what zipalign does.
     */
    public static void sign(File in, File out, PrivateKey key, X509Certificate certificate) throws Exception {
        ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder("XIME", key,
                Collections.singletonList(certificate)).build();
        new ApkSigner.Builder(Collections.singletonList(signer))
                .setInputApk(in)
                .setOutputApk(out)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .setAlignmentPreserved(false)
                .setLibraryPageAlignmentBytes(16384)
                .build()
                .sign();
    }

    public static boolean isPackageName(String name) {
        return name.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+") && name.length() <= 127;
    }

    /**
     * Gives the app another package name, so that it installs beside the original: the manifest and resource table
     * are renamed, relative class names are written out in full, and provider authorities and the app's own
     * permissions move with the name. Code that spells out the old name keeps doing so.
     */
    public static void changePackage(File in, File out, String newName) throws IOException {
        if (!isPackageName(newName)) throw new IOException("\"" + newName + "\" is not a valid package name");
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            AndroidManifestBlock manifest = apk.getAndroidManifest();
            String old = manifest.getPackageName();
            if (newName.equals(old)) throw new IOException("The app already has that package name");

            Set<String> ownPermissions = new HashSet<>();
            for (ResXmlElement element : elements(manifest)) {
                String tag = element.getName();
                if (!"permission".equals(tag) && !"permission-tree".equals(tag) && !"permission-group".equals(tag)) {
                    continue;
                }
                for (ResXmlAttribute attribute : attributes(element)) {
                    if ("name".equals(attribute.getName()) && attribute.getValueType() == ValueType.STRING) {
                        ownPermissions.add(attribute.getValueAsString());
                    }
                }
            }

            Map<String, String> authorities = new HashMap<>();
            for (ResXmlElement element : elements(manifest)) {
                String tag = element.getName();
                for (ResXmlAttribute attribute : attributes(element)) {
                    if (attribute.getValueType() != ValueType.STRING) continue;
                    String name = attribute.getName();
                    String value = attribute.getValueAsString();
                    if (value == null) continue;
                    if (isClassAttribute(tag, name)) {
                        // The system resolves short class names against the package, which is about to change.
                        if (value.startsWith(".")) attribute.setValueAsString(old + value);
                        else if (value.indexOf('.') < 0) attribute.setValueAsString(old + "." + value);
                    } else if ("provider".equals(tag) && "authorities".equals(name)) {
                        StringBuilder renamed = new StringBuilder();
                        for (String authority : value.split(";")) {
                            // Two installed apps may not share an authority, so each one has to change.
                            String next = authority.contains(old) ? authority.replace(old, newName)
                                    : newName + "." + authority;
                            authorities.put(authority, next);
                            if (renamed.length() > 0) renamed.append(';');
                            renamed.append(next);
                        }
                        attribute.setValueAsString(renamed.toString());
                    } else if (ownPermissions.contains(value)) {
                        attribute.setValueAsString(value.contains(old) ? value.replace(old, newName)
                                : newName + "." + value);
                    }
                }
            }
            manifest.setPackageName(newName);
            manifest.refreshFull();
            if (apk.hasTableBlock()) {
                TableBlock table = apk.getTableBlock();
                for (PackageBlock block : table.listPackages()) {
                    if (old.equals(block.getName())) block.setName(newName);
                }
                // Authorities are often repeated in resources, such as a search provider's XML or a string.
                for (StringItem item : table.getStringPool()) {
                    String next = authorities.get(item.get());
                    if (next != null) item.set(next);
                }
                table.refresh();
            }
            apk.writeApk(out);
        }
    }

    private static boolean isClassAttribute(String tag, String name) {
        switch (tag) {
            case "application":
                return "name".equals(name) || "backupAgent".equals(name) || "appComponentFactory".equals(name)
                        || "manageSpaceActivity".equals(name) || "zygotePreloadName".equals(name);
            case "activity":
            case "service":
            case "receiver":
            case "provider":
                return "name".equals(name) || "parentActivityName".equals(name);
            case "activity-alias":
                return "targetActivity".equals(name) || "name".equals(name) || "parentActivityName".equals(name);
            case "instrumentation":
                return "name".equals(name);
            default:
                return false;
        }
    }

    /**
     * Resource confusion and minification: moves every file under res/ to a short, meaningless path (r/a.xml) and
     * points the resource table at it. Code that opens a resource file by its path would stop finding it.
     *
     * @return the number of files moved
     */
    public static int shortenResourcePaths(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            if (!apk.hasTableBlock()) throw new IOException("This APK has no resource table");
            Set<String> taken = new HashSet<>();
            for (InputSource source : apk.getZipEntryMap().listInputSources()) taken.add(source.getAlias());
            int next = 0;
            int moved = 0;
            for (ResFile file : apk.listResFiles()) {
                String path = file.getFilePath();
                String name = path.substring(path.lastIndexOf('/') + 1);
                int dot = name.indexOf('.');
                // The whole ending is kept: ".9.png" tells the system a picture can be stretched.
                String extension = dot < 0 ? "" : name.substring(dot);
                String target;
                do {
                    target = "r/" + Integer.toString(next++, 36) + extension;
                } while (taken.contains(target));
                if (target.length() >= path.length()) continue;
                file.setFilePath(target);
                moved++;
            }
            apk.getTableBlock().refresh();
            apk.writeApk(out);
            return moved;
        }
    }

    /**
     * Replaces text in every binary XML file (manifest excluded) and in string resources.
     *
     * @return the number of strings changed
     */
    public static int replaceInXml(File in, File out, String find, String replacement) throws IOException {
        if (find.isEmpty()) throw new IOException("Enter the text to look for");
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            int changed = 0;
            Set<String> filePaths = new HashSet<>();
            if (apk.hasTableBlock()) {
                for (ResFile file : apk.listResFiles()) filePaths.add(file.getFilePath());
                for (StringItem item : apk.getTableBlock().getStringPool()) {
                    String value = item.get();
                    // File paths live in the same pool; changing one would lose the file.
                    if (value == null || filePaths.contains(value) || !value.contains(find)) continue;
                    item.set(value.replace(find, replacement));
                    changed++;
                }
                for (ResFile file : apk.listResFiles()) {
                    if (!file.isBinaryXml()) continue;
                    String path = file.getFilePath();
                    ResXmlDocument document = apk.loadResXmlDocument(path);
                    int here = 0;
                    for (ResXmlElement element : elements(document)) {
                        for (ResXmlAttribute attribute : attributes(element)) {
                            if (attribute.getValueType() != ValueType.STRING) continue;
                            String value = attribute.getValueAsString();
                            if (value == null || !value.contains(find)) continue;
                            attribute.setValueAsString(value.replace(find, replacement));
                            here++;
                        }
                    }
                    if (here == 0) continue;
                    document.refreshFull();
                    ByteInputSource source = new ByteInputSource(document.getBytes(), path);
                    source.setMethod(apk.getZipEntryMap().getInputSource(path).getMethod());
                    apk.add(source);
                    changed += here;
                }
                apk.getTableBlock().refresh();
            }
            if (changed == 0) throw new IOException("\"" + find + "\" was not found");
            apk.writeApk(out);
            return changed;
        }
    }

    static List<ResXmlElement> elements(ResXmlDocument document) {
        List<ResXmlElement> all = new ArrayList<>();
        for (Iterator<?> top = document.getElements(); top.hasNext(); ) collect((ResXmlElement) top.next(), all);
        return all;
    }

    private static void collect(ResXmlElement element, List<ResXmlElement> into) {
        into.add(element);
        for (Iterator<?> children = element.getElements(); children.hasNext(); ) {
            collect((ResXmlElement) children.next(), into);
        }
    }

    static List<ResXmlAttribute> attributes(ResXmlElement element) {
        List<ResXmlAttribute> all = new ArrayList<>();
        for (Iterator<ResXmlAttribute> i = element.getAttributes(); i.hasNext(); ) all.add(i.next());
        return all;
    }

    /**
     * Dex redivision: deals the classes into classes.dex, classes2.dex, … again. With {@code classesPerDex} 0 each
     * file is filled to the format's limit, giving as few files as possible. Meant for apps with Android 5 or newer
     * as their minimum; older systems need particular classes in the first file.
     *
     * @return the number of dex files written
     */
    public static int redivideDex(File in, File out, int classesPerDex) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            List<DexFileInputSource> old = apk.listDexFiles();
            if (old.isEmpty()) throw new IOException("This APK has no code (no classes.dex)");
            List<DexBackedClassDef> classes = new ArrayList<>();
            com.android.tools.smali.dexlib2.Opcodes opcodes = null;
            Set<String> seen = new HashSet<>();
            for (DexFileInputSource source : old) {
                DexBackedDexFile dex;
                try (InputStream stream = new BufferedInputStream(source.openStream())) {
                    dex = DexBackedDexFile.fromInputStream(null, stream);
                }
                // The newest format among the files, so no instruction is out of place in the result.
                if (opcodes == null || dex.getOpcodes().api > opcodes.api) opcodes = dex.getOpcodes();
                for (DexBackedClassDef type : dex.getClasses()) {
                    // The system only ever loads the first definition of a class.
                    if (seen.add(type.getType())) classes.add(type);
                }
            }
            List<byte[]> written = new ArrayList<>();
            DexPool pool = new DexPool(opcodes);
            int inPool = 0;
            for (DexBackedClassDef type : classes) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Cancelled");
                pool.mark();
                pool.internClass(type);
                if (inPool > 0 && (pool.hasOverflowed() || classesPerDex > 0 && inPool >= classesPerDex)) {
                    pool.reset();
                    written.add(bytes(pool));
                    pool = new DexPool(opcodes);
                    pool.internClass(type);
                    inPool = 0;
                }
                inPool++;
            }
            written.add(bytes(pool));
            for (DexFileInputSource source : old) apk.getZipEntryMap().remove(source.getAlias());
            for (int i = 0; i < written.size(); i++) {
                apk.add(new ByteInputSource(written.get(i), i == 0 ? "classes.dex" : "classes" + (i + 1) + ".dex"));
            }
            apk.writeApk(out);
            return written.size();
        }
    }

    private static byte[] bytes(DexPool pool) throws IOException {
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return java.util.Arrays.copyOf(store.getBuffer(), store.getSize());
    }

    /**
     * Resource anti-confusion: restores obfuscated resource paths (such as {@code r/0.xml}) back to standard
     * {@code res/<type><qualifiers>/<name><ext>} paths using the resource table metadata.
     *
     * @return the number of resource files restored
     */
    public static int restoreResourcePaths(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            if (!apk.hasTableBlock()) throw new IOException("This APK has no resource table");
            Set<String> taken = new HashSet<>();
            for (InputSource source : apk.getZipEntryMap().listInputSources()) taken.add(source.getAlias());
            int restored = 0;
            for (ResFile file : apk.listResFiles()) {
                String path = file.getFilePath();
                String built = file.buildPath();
                if (built == null || built.isEmpty() || built.equals(path)) continue;
                String target = built;
                if (taken.contains(target)) {
                    int dot = built.lastIndexOf('.');
                    String base = dot < 0 ? built : built.substring(0, dot);
                    String ext = dot < 0 ? "" : built.substring(dot);
                    int n = 1;
                    while (taken.contains(base + "_" + n + ext)) n++;
                    target = base + "_" + n + ext;
                }
                taken.remove(path);
                taken.add(target);
                file.setFilePath(target);
                restored++;
            }
            apk.getTableBlock().refresh();
            apk.writeApk(out);
            return restored;
        }
    }

    /**
     * Data multiplexing: finds resource files with identical content and extension, points duplicates in
     * {@code resources.arsc} to a single shared ZIP entry, and removes the redundant ZIP entries.
     *
     * @return the number of duplicate resource files merged
     */
    public static int multiplexResources(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            if (!apk.hasTableBlock()) throw new IOException("This APK has no resource table");
            Map<String, String> canonicalByKey = new HashMap<>();
            List<String> toRemove = new ArrayList<>();
            int merged = 0;
            for (ResFile file : apk.listResFiles()) {
                String path = file.getFilePath();
                InputSource source = apk.getZipEntryMap().getInputSource(path);
                if (source == null) continue;
                byte[] data = readAllBytes(source);
                String name = path.substring(path.lastIndexOf('/') + 1);
                int dot = name.indexOf('.');
                String ext = dot < 0 ? "" : name.substring(dot).toLowerCase();
                String key = ext + ":" + sha256Hex(data);
                String canonical = canonicalByKey.get(key);
                if (canonical == null) {
                    canonicalByKey.put(key, path);
                } else if (!canonical.equals(path)) {
                    file.setFilePath(canonical);
                    toRemove.add(path);
                    merged++;
                }
            }
            for (String dup : toRemove) {
                apk.getZipEntryMap().remove(dup);
            }
            apk.getTableBlock().refresh();
            apk.writeApk(out);
            return merged;
        }
    }

    public interface StringTranslator {
        String translate(String text) throws IOException;
    }

    /**
     * Translates non-path string resources in {@code resources.arsc} and binary XML attributes under {@code res/}.
     *
     * @return the number of strings translated
     */
    public static int translateXmlStrings(File in, File out, StringTranslator translator) throws IOException {
        if (translator == null) throw new IOException("Translator is required");
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            if (!apk.hasTableBlock()) throw new IOException("This APK has no resource table");
            int changed = 0;
            Set<String> filePaths = new HashSet<>();
            for (ResFile file : apk.listResFiles()) filePaths.add(file.getFilePath());

            for (StringItem item : apk.getTableBlock().getStringPool()) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Cancelled");
                String value = item.get();
                if (value == null || value.trim().isEmpty() || filePaths.contains(value) || isTechnicalString(value)) continue;
                String translated = translator.translate(value);
                if (translated != null && !translated.equals(value)) {
                    item.set(translated);
                    changed++;
                }
            }
            for (ResFile file : apk.listResFiles()) {
                if (!file.isBinaryXml()) continue;
                String path = file.getFilePath();
                ResXmlDocument document = apk.loadResXmlDocument(path);
                int here = 0;
                for (ResXmlElement element : elements(document)) {
                    for (ResXmlAttribute attribute : attributes(element)) {
                        if (attribute.getValueType() != ValueType.STRING) continue;
                        String value = attribute.getValueAsString();
                        if (value == null || value.trim().isEmpty() || isTechnicalString(value)) continue;
                        String translated = translator.translate(value);
                        if (translated != null && !translated.equals(value)) {
                            attribute.setValueAsString(translated);
                            here++;
                        }
                    }
                }
                if (here == 0) continue;
                document.refreshFull();
                ByteInputSource source = new ByteInputSource(document.getBytes(), path);
                source.setMethod(apk.getZipEntryMap().getInputSource(path).getMethod());
                apk.add(source);
                changed += here;
            }
            apk.getTableBlock().refresh();
            apk.writeApk(out);
            return changed;
        }
    }

    private static boolean isTechnicalString(String s) {
        String t = s.trim();
        if (t.startsWith("res/") || t.startsWith("r/") || t.startsWith("http://") || t.startsWith("https://")) return true;
        if (t.startsWith("androidx.") || t.startsWith("android.") || t.startsWith("com.")) return !t.contains(" ");
        return false;
    }

    private static byte[] readAllBytes(InputSource source) throws IOException {
        try (InputStream in = source.openStream(); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) != -1; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static String sha256Hex(byte[] data) throws IOException {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** DEX anti-confusion: normalizes obfuscated/illegal identifiers and restores missing sourceFile names. */
    public static int deobfuscateDex(File in, File out) throws IOException {
        return ApkDexTools.deobfuscateDex(in, out);
    }

    /** Decrypts simple static DEX string-decryptor calls into plain {@code const-string} instructions. */
    public static int decryptDexStrings(File in, File out) throws IOException {
        return ApkDexTools.decryptDexStrings(in, out);
    }

    /** Injects a {@code DocumentsProvider} exposing the app's data directory via Android's Files picker. */
    public static void injectDocumentsProvider(File in, File out) throws IOException {
        ApkDexTools.injectDocumentsProvider(in, out);
    }

    /** Injects {@code android.util.Log.d("XIME", "<Class>.<method>")} entry logging into matching classes. */
    public static int injectMethodLogs(File in, File out, String classPrefix) throws IOException {
        return ApkDexTools.injectMethodLogs(in, out, classPrefix);
    }
}
