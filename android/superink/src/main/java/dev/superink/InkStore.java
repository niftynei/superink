package dev.superink;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Local editable drafts. Use one store per directory, on a serial I/O worker.
 * A key can be a sheet title or an opaque host-owned draft ID. Use a private
 * directory. This class supplies recovery, not encryption.
 */
public final class InkStore {
    private static final String EXT = ".superink", BACKUP = EXT + ".bak";
    private final File directory;
    private final Set<String> loaded = new HashSet<>(), recovering = new HashSet<>();

    public InkStore(File directory) { this.directory = directory; }

    public static boolean validName(String name) {
        return name != null && name.length() <= 56 && !name.isEmpty() &&
                name.equals(name.trim()) && !name.startsWith(".") &&
                name.matches("[\\p{L}\\p{M}\\p{N} _.-]+");
    }

    private File path(String name, String suffix) {
        if (!validName(name)) throw new IllegalArgumentException("Invalid sheet name");
        return new File(directory,name+suffix);
    }

    public static final class Loaded {
        public final InkDocument document;
        public final boolean recovered;
        private Loaded(InkDocument document, boolean recovered) {
            this.document = document;
            this.recovered = recovered;
        }
    }

    private static InkDocument read(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            return InkDocument.read(in);
        }
    }

    /** Null means neither generation exists. Never silently replace a broken file. */
    public Loaded load(String name) throws IOException {
        File current = path(name,EXT), previous = path(name,BACKUP);
        loaded.remove(name);
        recovering.remove(name);
        if (!current.exists() && !previous.exists()) return null;
        Loaded result;
        try {
            result = new Loaded(read(current),false);
        } catch (IOException damaged) {
            if (!previous.exists()) throw damaged;
            result = new Loaded(read(previous),true);
            recovering.add(name);
        }
        loaded.add(name);
        return result;
    }

    private static void replace(Path from, Path to) throws IOException {
        Files.move(from,to,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    /** Write and sync the new generation before rotating a known good one.
     * If interrupted between renames, load() can open the previous generation. */
    public void save(String name, InkDocument.Snapshot snapshot) throws IOException {
        File current = path(name,EXT), previous = path(name,BACKUP);
        if (!snapshot.fitsStore()) throw new IOException("Sheet exceeds local storage limits");
        if (!loaded.contains(name)) load(name);
        Files.createDirectories(directory.toPath());
        File tmp = path(name,EXT+".tmp");
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                snapshot.writeTo(stream);
                stream.getFD().sync();
            }
            if (!recovering.contains(name) && current.exists())
                replace(current.toPath(),previous.toPath());
            replace(tmp.toPath(),current.toPath());
            loaded.add(name);
            recovering.remove(name);
        } finally {
            Files.deleteIfExists(tmp.toPath());
        }
    }

    public List<String> names() throws IOException {
        Set<String> keys = new HashSet<>();
        if (!directory.exists()) return new ArrayList<>();
        String[] files = directory.list();
        if (files == null) throw new IOException("Cannot list sheets");
        for (String file : files) {
            String suffix = file.endsWith(BACKUP) ? BACKUP : EXT;
            if (!file.endsWith(suffix)) continue;
            String name = file.substring(0,file.length()-suffix.length());
            if (validName(name)) keys.add(name);
        }
        List<String> sorted = new ArrayList<>(keys);
        sorted.sort(String.CASE_INSENSITIVE_ORDER);
        return sorted;
    }

    /** Delete the backup first so a removed draft cannot come back on restart. */
    public void delete(String name) throws IOException {
        Files.deleteIfExists(path(name,EXT+".tmp").toPath());
        Files.deleteIfExists(path(name,BACKUP).toPath());
        Files.deleteIfExists(path(name,EXT).toPath());
        loaded.remove(name);
        recovering.remove(name);
    }
}
