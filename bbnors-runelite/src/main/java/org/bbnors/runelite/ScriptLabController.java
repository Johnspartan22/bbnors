package org.bbnors.runelite;

import org.bbnors.api.lab.ScriptCompiler;
import org.bbnors.api.lab.ScriptStorage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Coordinates the Script Lab: storage, compilation, and launching through the plugin. UI classes
 * call this; it never touches the game client. Compilation runs on a background thread so the
 * Swing UI and the RuneLite client thread are never blocked by javac.
 */
final class ScriptLabController {

    private final ScriptStorage storage;
    private final ScriptCompiler compiler;
    private final ScriptLauncher launcher;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bbnors-lab-compiler");
        t.setDaemon(true);
        return t;
    });
    private volatile String runningClass;

    ScriptLabController(Path dir, ScriptLauncher launcher) throws IOException {
        this.storage = new ScriptStorage(dir);
        this.compiler = new ScriptCompiler(ScriptLabController.class.getClassLoader());
        this.launcher = launcher;
        if (storage.list().isEmpty()) {
            storage.installExamples();
        }
    }

    ScriptStorage storage() {
        return storage;
    }

    boolean compilerAvailable() {
        return ScriptCompiler.available();
    }

    List<ScriptStorage.StoredScript> list() throws IOException {
        return storage.list();
    }

    /** Class name of the Lab script currently running (for runtime error line numbers), or null. */
    String runningClass() {
        return runningClass;
    }

    /** Compiles off the UI thread. */
    CompletableFuture<ScriptCompiler.Result> compile(String name, String source) {
        return CompletableFuture.supplyAsync(() -> compiler.compile(name, source), worker);
    }

    /**
     * Saves, compiles and (if it compiled) starts the script. {@code onResult} gets the compile
     * result on the worker thread (callers hop to the EDT).
     */
    void saveCompileRun(String name, String source, Consumer<ScriptCompiler.Result> onResult) {
        worker.execute(() -> {
            ScriptCompiler.Result r;
            try {
                storage.save(name, source);
                storage.setState("selected", name);
                r = compiler.compile(name, source);
            } catch (IOException | RuntimeException e) {
                r = new ScriptCompiler.Result(false, List.of(new ScriptCompiler.Problem(
                        javax.tools.Diagnostic.Kind.ERROR, 0, 0, "could not save/compile: " + e.getMessage())),
                        null, null, null, null, 0);
            }
            if (r.success()) {
                runningClass = r.className();
                String id = r.manifest() != null && !r.manifest().id().isBlank() ? r.manifest().id() : "lab-" + name.toLowerCase();
                launcher.launch(id, "Lab: " + r.scriptName(), r.factory(), r.className());
            }
            onResult.accept(r);
        });
    }

    void stop() {
        launcher.stop();
    }

    void pause() {
        launcher.pause();
    }

    void resume() {
        launcher.resume();
    }

    void togglePause() {
        launcher.togglePause();
    }

    void shutdown() {
        worker.shutdownNow();
    }
}
