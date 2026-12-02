package xime.tools.files;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The file manager's tools, free of Android classes. No operation ever overwrites a file: a taken name gets a number,
 * and a failed or cancelled operation removes what it had written.
 */
public final class FileTools {
    private FileTools() {
    }

    private static final byte[] MAGIC = {'X', 'E', 'N', 'C', '1'};
    private static final int CHUNK = 1 << 20;
    private static final int TAG = 16;
    private static final int ITERATIONS = 210_000;
    /** The end of an encrypted file's name. */
    public static final String ENCRYPTED = ".xenc";
    private static final Pattern PART = Pattern.compile("^(.+)\\.(\\d{3,})$");

    /** The given file, or "name (1).ext" and so on while the name is taken. */
    public static File freeName(File wanted) {
        if (!wanted.exists()) return wanted;
        String name = wanted.getName();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File next = new File(wanted.getParentFile(), stem + " (" + i + ")" + extension);
            if (!next.exists()) return next;
        }
    }

    private static void stopIfCancelled() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
    }

    /** Cuts a file into name.001, name.002, … of at most {@code partBytes} each; returns the number of parts. */
    public static int split(File file, long partBytes, File directory) throws IOException {
        if (partBytes <= 0) throw new IOException("The part size must be more than zero");
        long parts = Math.max(1, (file.length() + partBytes - 1) / partBytes);
        if (parts > 999) throw new IOException("That makes " + parts + " parts; use a larger part size (999 at most)");
        for (int i = 1; i <= parts; i++) {
            File part = new File(directory, partName(file.getName(), i));
            if (part.exists()) throw new IOException(part.getName() + " already exists");
        }
        byte[] buffer = new byte[1 << 16];
        int made = 0;
        boolean done = false;
        try (InputStream in = new FileInputStream(file)) {
            for (int i = 1; i <= parts; i++) {
                made = i;
                try (OutputStream out = new FileOutputStream(new File(directory, partName(file.getName(), i)))) {
                    long left = partBytes;
                    int read;
                    while (left > 0 && (read = in.read(buffer, 0, (int) Math.min(buffer.length, left))) > 0) {
                        stopIfCancelled();
                        out.write(buffer, 0, read);
                        left -= read;
                    }
                }
            }
            done = true;
        } finally {
            if (!done) {
                for (int i = 1; i <= made; i++) new File(directory, partName(file.getName(), i)).delete();
            }
        }
        return (int) parts;
    }

    private static String partName(String name, int number) {
        return name + String.format(Locale.ROOT, ".%03d", number);
    }

    /** Whether the file is the first part of a split file. */
    public static boolean isFirstPart(String name) {
        Matcher part = PART.matcher(name);
        return part.matches() && Integer.parseInt(part.group(2)) == 1;
    }

    /** Joins name.001, name.002, … back into one file beside them. */
    public static File merge(File firstPart) throws IOException {
        if (!isFirstPart(firstPart.getName())) throw new IOException("Choose the part ending in .001");
        Matcher match = PART.matcher(firstPart.getName());
        match.matches();
        String base = match.group(1);
        File directory = firstPart.getParentFile();
        File target = freeName(new File(directory, base));
        boolean done = false;
        byte[] buffer = new byte[1 << 16];
        try (OutputStream out = new FileOutputStream(target)) {
            int number = 1;
            for (File part = firstPart; part.isFile(); part = new File(directory, partName(base, ++number))) {
                try (InputStream in = new FileInputStream(part)) {
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        stopIfCancelled();
                        out.write(buffer, 0, read);
                    }
                }
            }
            // A part after a gap means the set is incomplete, and the result would be silently broken.
            String[] names = directory.list();
            if (names != null) {
                for (String name : names) {
                    Matcher other = PART.matcher(name);
                    if (other.matches() && other.group(1).equals(base) && Integer.parseInt(other.group(2)) > number) {
                        throw new IOException("Part " + partName(base, number) + " is missing");
                    }
                }
            }
            done = true;
        } finally {
            if (!done) target.delete();
        }
        return target;
    }

    private static SecretKeySpec key(char[] password, byte[] salt) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(password, salt, ITERATIONS, 256);
        try {
            return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(spec).getEncoded(), "AES");
        } finally {
            spec.clearPassword();
        }
    }

    /**
     * One chunk's cipher. The nonce counts the chunks, so they cannot be reordered, and the last chunk is marked, so a
     * shortened file does not decrypt.
     */
    private static Cipher chunkCipher(int mode, SecretKeySpec key, byte[] noncePrefix, long number, boolean last)
            throws GeneralSecurityException {
        byte[] nonce = Arrays.copyOf(noncePrefix, 12);
        for (int i = 0; i < 8; i++) nonce[11 - i] = (byte) (number >>> (8 * i));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG * 8, nonce));
        cipher.updateAAD(new byte[]{(byte) (last ? 1 : 0)});
        return cipher;
    }

    private static int fill(InputStream in, byte[] buffer) throws IOException {
        int total = 0;
        int read;
        while (total < buffer.length && (read = in.read(buffer, total, buffer.length - total)) > 0) total += read;
        return total;
    }

    /** AES-256-GCM with a key derived from the password; writes name.xenc beside the file and keeps the original. */
    public static File encrypt(File file, char[] password) throws IOException, GeneralSecurityException {
        File target = freeName(new File(file.getParentFile(), file.getName() + ENCRYPTED));
        SecureRandom random = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] prefix = new byte[4];
        random.nextBytes(salt);
        random.nextBytes(prefix);
        SecretKeySpec key = key(password, salt);
        boolean done = false;
        try (InputStream in = new BufferedInputStream(new FileInputStream(file));
             OutputStream out = new FileOutputStream(target)) {
            out.write(MAGIC);
            out.write(salt);
            out.write(prefix);
            byte[] current = new byte[CHUNK];
            byte[] next = new byte[CHUNK];
            int length = fill(in, current);
            for (long number = 0; ; number++) {
                stopIfCancelled();
                int following = length == CHUNK ? fill(in, next) : 0;
                boolean last = following == 0;
                out.write(chunkCipher(Cipher.ENCRYPT_MODE, key, prefix, number, last).doFinal(current, 0, length));
                if (last) break;
                byte[] swap = current;
                current = next;
                next = swap;
                length = following;
            }
            done = true;
        } finally {
            if (!done) target.delete();
        }
        return target;
    }

    public static File decrypt(File file, char[] password) throws IOException, GeneralSecurityException {
        String name = file.getName();
        name = name.endsWith(ENCRYPTED) ? name.substring(0, name.length() - ENCRYPTED.length()) : name + ".decrypted";
        File target = freeName(new File(file.getParentFile(), name));
        boolean done = false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            byte[] magic = new byte[MAGIC.length];
            byte[] salt = new byte[16];
            byte[] prefix = new byte[4];
            try {
                in.readFully(magic);
                in.readFully(salt);
                in.readFully(prefix);
            } catch (EOFException e) {
                throw new IOException("Not a file encrypted by this app");
            }
            if (!Arrays.equals(magic, MAGIC)) throw new IOException("Not a file encrypted by this app");
            SecretKeySpec key = key(password, salt);
            long left = file.length() - MAGIC.length - salt.length - prefix.length;
            byte[] chunk = new byte[CHUNK + TAG];
            try (OutputStream out = new FileOutputStream(target)) {
                for (long number = 0; ; number++) {
                    stopIfCancelled();
                    int length = (int) Math.min(chunk.length, left);
                    if (length < TAG) throw new IOException("The file is damaged or incomplete");
                    in.readFully(chunk, 0, length);
                    left -= length;
                    boolean last = left == 0;
                    out.write(chunkCipher(Cipher.DECRYPT_MODE, key, prefix, number, last).doFinal(chunk, 0, length));
                    if (last) break;
                }
            } catch (AEADBadTagException e) {
                throw new IOException("Wrong password, or the file is damaged");
            }
            done = true;
        } finally {
            if (!done) target.delete();
        }
        return target;
    }

    /** MD5, SHA-1, SHA-256 and CRC32, in hex, from one pass over the file. */
    public static Map<String, String> checksums(File file) throws IOException, GeneralSecurityException {
        String[] names = {"MD5", "SHA-1", "SHA-256"};
        MessageDigest[] digests = new MessageDigest[names.length];
        for (int i = 0; i < names.length; i++) digests[i] = MessageDigest.getInstance(names[i]);
        CRC32 crc = new CRC32();
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) > 0) {
                stopIfCancelled();
                crc.update(buffer, 0, read);
                for (MessageDigest digest : digests) digest.update(buffer, 0, read);
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < names.length; i++) result.put(names[i], hex(digests[i].digest()));
        result.put("CRC32", String.format(Locale.ROOT, "%08x", crc.getValue()));
        return result;
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return text.toString();
    }

    /** Writes a tab separated list (type, size, modified, path) of the files and everything inside the folders. */
    public static int exportList(List<File> files, File target) throws IOException {
        SimpleDateFormat date = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        int[] count = {0};
        boolean done = false;
        try (java.io.Writer out = new java.io.OutputStreamWriter(new FileOutputStream(target), "UTF-8")) {
            out.write("type\tsize\tmodified\tpath\n");
            for (File file : files) list(file, out, date, count, 0);
            done = true;
        } finally {
            if (!done) target.delete();
        }
        return count[0];
    }

    private static void list(File file, java.io.Writer out, SimpleDateFormat date, int[] count, int depth)
            throws IOException {
        stopIfCancelled();
        boolean directory = file.isDirectory();
        out.write((directory ? "dir" : "file") + "\t" + (directory ? 0 : file.length()) + "\t"
                + date.format(new Date(file.lastModified())) + "\t" + file.getAbsolutePath() + "\n");
        count[0]++;
        // A link to a folder is listed but not followed, so a loop cannot go on for ever.
        if (!directory || depth > 64
                || !file.getCanonicalFile().getName().equals(file.getName())) return;
        File[] children = file.listFiles();
        if (children == null) return;
        Arrays.sort(children);
        for (File child : children) list(child, out, date, count, depth + 1);
    }

    /** The word quoted for a shell, whatever characters it holds. */
    public static String quote(String word) {
        return "'" + word.replace("'", "'\\''") + "'";
    }

    /** "755" or "0644" as a number, or an exception that says what is wrong. */
    public static int parseMode(String text) {
        if (!text.matches("[0-7]{3,4}")) {
            throw new IllegalArgumentException("Use 3 or 4 digits from 0 to 7, such as 644 or 0755");
        }
        return Integer.parseInt(text, 8);
    }

    /** A user or group name or number that is safe to put in a command. */
    public static boolean isAccountName(String text) {
        return text.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*");
    }
}
