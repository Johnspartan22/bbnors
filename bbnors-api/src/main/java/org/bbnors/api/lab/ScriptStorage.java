package org.bbnors.api.lab;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Saves Script Lab scripts as plain {@code .java} files in one folder, so they survive RuneLite
 * restarts and can also be edited with any text editor.
 *
 * <pre>
 *   ~/.runelite/bbnors/scripts/
 *       BankTest.java
 *       MyChopper.java
 *       lab.properties        ← Lab state (last selected script, ...)
 *       .trash/               ← deleted scripts are moved here, not destroyed
 * </pre>
 *
 * Writes are atomic (temp file + move), so a crash never leaves a half-written script.
 * Thread-safe: every method is synchronized.
 */
public final class ScriptStorage {

    /** Allowed script names: letters, digits, '_' and '-', 1-60 chars, starting with a letter. */
    public static final Pattern NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_-]{0,59}");
    public static final String EXTENSION = ".java";
    private static final String STATE_FILE = "lab.properties";
    private static final String TRASH = ".trash";

    /** One saved script. */
    public record StoredScript(String name, Path file, Instant modified, long sizeBytes) { }

    private final Path dir;

    public ScriptStorage(Path dir) throws IOException {
        this.dir = dir;
        Files.createDirectories(dir);
    }

    public Path directory() {
        return dir;
    }

    /** All saved scripts, sorted by name. */
    public synchronized List<StoredScript> list() throws IOException {
        List<StoredScript> out = new ArrayList<>();
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*" + EXTENSION)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) continue;
                String file = p.getFileName().toString();
                String name = file.substring(0, file.length() - EXTENSION.length());
                if (!NAME.matcher(name).matches()) continue;
                out.add(new StoredScript(name, p, Files.getLastModifiedTime(p).toInstant(), Files.size(p)));
            }
        }
        out.sort(Comparator.comparing(s -> s.name().toLowerCase()));
        return out;
    }

    public synchronized boolean exists(String name) {
        return NAME.matcher(name).matches() && Files.isRegularFile(file(name));
    }

    /** Creates a new script from {@link ScriptTemplates#newScript(String)}. Fails if the name is taken. */
    public synchronized StoredScript create(String name) throws IOException {
        return create(name, ScriptTemplates.newScript(name));
    }

    public synchronized StoredScript create(String name, String source) throws IOException {
        checkName(name);
        if (Files.exists(file(name))) {
            throw new IOException("a script named '" + name + "' already exists");
        }
        return save(name, source);
    }

    public synchronized String load(String name) throws IOException {
        checkName(name);
        try {
            return Files.readString(file(name), StandardCharsets.UTF_8);
        } catch (NoSuchFileException e) {
            throw new IOException("no saved script named '" + name + "'", e);
        }
    }

    /** Saves (creates or overwrites) atomically. */
    public synchronized StoredScript save(String name, String source) throws IOException {
        checkName(name);
        Path target = file(name);
        Path tmp = Files.createTempFile(dir, "." + name, ".tmp");
        try {
            Files.writeString(tmp, source, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
        return new StoredScript(name, target, Files.getLastModifiedTime(target).toInstant(), Files.size(target));
    }

    /**
     * Renames a script file. The class name inside is not changed automatically (a script's class
     * name does not have to match its file name).
     */
    public synchronized StoredScript rename(String from, String to) throws IOException {
        checkName(from);
        checkName(to);
        if (from.equals(to)) return info(from).orElseThrow();
        if (!Files.exists(file(from))) throw new IOException("no saved script named '" + from + "'");
        if (Files.exists(file(to)) && !from.equalsIgnoreCase(to)) throw new IOException("a script named '" + to + "' already exists");
        Files.move(file(from), file(to), StandardCopyOption.REPLACE_EXISTING);
        Properties st = loadState();
        if (from.equals(st.getProperty("selected"))) {
            st.setProperty("selected", to);
            saveState(st);
        }
        return info(to).orElseThrow();
    }

    /** Moves a script to {@code .trash/} (timestamped), so a mis-click never destroys work. */
    public synchronized void delete(String name) throws IOException {
        checkName(name);
        Path f = file(name);
        if (!Files.exists(f)) throw new IOException("no saved script named '" + name + "'");
        Path trash = dir.resolve(TRASH);
        Files.createDirectories(trash);
        String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now());
        Files.move(f, trash.resolve(name + "-" + stamp + EXTENSION), StandardCopyOption.REPLACE_EXISTING);
    }

    public synchronized Optional<StoredScript> info(String name) throws IOException {
        if (!exists(name)) return Optional.empty();
        Path p = file(name);
        FileTime t = Files.getLastModifiedTime(p);
        return Optional.of(new StoredScript(name, p, t.toInstant(), Files.size(p)));
    }

    /**
     * Copies the bundled example test scripts (BankTest, WalkTest, InteractionTest,
     * InventoryTest, ApiProbe) into the folder, skipping any that already exist so user edits
     * are never overwritten.
     *
     * @return names of the scripts that were added
     */
    public synchronized List<String> installExamples() throws IOException {
        List<String> added = new ArrayList<>();
        for (String name : bundledExampleNames()) {
            if (exists(name)) continue;
            String src = bundledExample(name);
            if (src != null) {
                save(name, src);
                added.add(name);
            }
        }
        return added;
    }

    /** Names of the example scripts shipped inside the bbnors-api jar. */
    public static List<String> bundledExampleNames() throws IOException {
        try (InputStream in = ScriptStorage.class.getResourceAsStream("examples/index.txt")) {
            if (in == null) return List.of();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::trim)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
        }
    }

    /** Source of a bundled example, or null. */
    public static String bundledExample(String name) throws IOException {
        try (InputStream in = ScriptStorage.class.getResourceAsStream("examples/" + name + EXTENSION)) {
            return in == null ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // ------------------------------------------------------------------ Lab state

    /** Small persistent key/value state for the Lab UI (selected script, editor font size, ...). */
    public synchronized String state(String key, String def) {
        return loadState().getProperty(key, def);
    }

    public synchronized void setState(String key, String value) throws IOException {
        Properties p = loadState();
        if (value == null) p.remove(key);
        else p.setProperty(key, value);
        saveState(p);
    }

    private Properties loadState() {
        Properties p = new Properties();
        Path f = dir.resolve(STATE_FILE);
        if (Files.exists(f)) {
            try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            } catch (IOException ignored) {
                // corrupt state file: start fresh, never block the Lab
            }
        }
        return p;
    }

    private void saveState(Properties p) throws IOException {
        Path f = dir.resolve(STATE_FILE);
        Path tmp = Files.createTempFile(dir, ".lab", ".tmp");
        try (OutputStream out = Files.newOutputStream(tmp)) {
            p.store(out, "bbnors Script Lab state");
        }
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }

    // ------------------------------------------------------------------ helpers

    private Path file(String name) {
        return dir.resolve(name + EXTENSION);
    }

    private static void checkName(String name) throws IOException {
        if (name == null || !NAME.matcher(name).matches()) {
            throw new IOException("invalid script name '" + name + "': use letters, digits, '_' or '-' (start with a letter, max 60)");
        }
    }
}
