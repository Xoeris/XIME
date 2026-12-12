package xime.studio;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Projects on disk: one folder each, holding {@code project.json} (whatever the app writes), an optional thumbnail and
 * any files that belong to the project, such as recordings.
 */
public final class ProjectStore {
    private static final String DOCUMENT = "project.json";

    private final File root;

    public ProjectStore(File root) {
        this.root = root;
    }

    public String newId() {
        return UUID.randomUUID().toString();
    }

    /** The project's folder, created if needed. */
    public File folder(String id) {
        File folder = new File(root, id);
        //noinspection ResultOfMethodCallIgnored
        folder.mkdirs();
        return folder;
    }

    public File thumbnail(String id) {
        return new File(new File(root, id), "thumb.jpg");
    }

    /** Replaces the document in one step, so a crash while saving keeps the previous version. */
    public synchronized void save(String id, String json) throws IOException {
        File folder = folder(id);
        File temp = new File(folder, DOCUMENT + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        if (!temp.renameTo(new File(folder, DOCUMENT))) throw new IOException("Could not save the project");
    }

    /** The saved document, or null if there is none. */
    public synchronized String load(String id) {
        File file = new File(new File(root, id), DOCUMENT);
        if (!file.isFile()) return null;
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** Ids of saved projects, most recently saved first. */
    public List<String> list() {
        List<File> documents = new ArrayList<>();
        File[] folders = root.listFiles(File::isDirectory);
        if (folders != null) {
            for (File folder : folders) {
                File document = new File(folder, DOCUMENT);
                if (document.isFile()) documents.add(document);
            }
        }
        documents.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        List<String> ids = new ArrayList<>();
        for (File document : documents) ids.add(document.getParentFile().getName());
        return ids;
    }

    public synchronized void delete(String id) {
        File folder = new File(root, id);
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
        //noinspection ResultOfMethodCallIgnored
        folder.delete();
    }
}
