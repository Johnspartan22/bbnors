package org.bbnors.api.lab;

import org.bbnors.api.script.Script;
import org.bbnors.api.script.ScriptManifest;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiles Script Lab sources (ordinary Java, the same API as the example scripts) in memory and
 * loads them in a restricted class loader. No plugin rebuild, no extra dependencies.
 *
 * <h3>Why Java and not an embedded JavaScript engine</h3>
 * <ul>
 *   <li>Scripts use the exact same {@code Script} / {@code ScriptContext} API as compiled scripts,
 *       with no binding layer to keep in sync — a Lab script can be moved into
 *       {@code bbnors-examples} unchanged.</li>
 *   <li>Zero dependencies: {@code javax.tools} ships with every JDK. Nashorn (removed from the JDK
 *       in 15) or GraalJS would add megabytes of jars to a plugin that currently has none.</li>
 *   <li>Real compile errors with line and column, and stack-trace line numbers at runtime.</li>
 * </ul>
 * Requirement: RuneLite must run on a JDK, not a stripped JRE. The development launcher
 * ({@code gradlew run}) does. {@link #available()} reports whether a compiler is present.
 *
 * <h3>What scripts can see</h3>
 * Compile classpath and runtime class loader expose only the JDK and the bbnors modules
 * ({@code org.bbnors.api/core/engine/motion}). RuneLite and adapter classes are not visible, so a
 * script cannot call the RuneLite client directly (and cannot block its thread). This is a
 * guard rail, <b>not a security sandbox</b>: scripts are trusted code running with the same
 * permissions as RuneLite (files, network, reflection, {@code System.exit}). Only run scripts you
 * wrote or have read.
 */
public final class ScriptCompiler {

    /** Package prefixes a Lab script may load at runtime. */
    static final List<String> ALLOWED_PREFIXES = List.of(
            "java.", "javax.",
            "org.bbnors.api.", "org.bbnors.core.", "org.bbnors.engine.", "org.bbnors.motion.");
    /** Explicitly hidden even though a prefix above would allow them. */
    static final List<String> DENIED_PREFIXES = List.of("org.bbnors.runelite.", "net.runelite.");

    /** One compiler message. Line/column are 1-based; 0 if unknown. */
    public record Problem(Diagnostic.Kind kind, long line, long column, String message) {
        public boolean isError() {
            return kind == Diagnostic.Kind.ERROR;
        }

        @Override
        public String toString() {
            return (line > 0 ? "line " + line + (column > 0 ? ":" + column : "") + ": " : "")
                    + kind.name().toLowerCase(Locale.ROOT) + ": " + message;
        }
    }

    /** Result of a compile. {@link #factory()} creates fresh script instances (one per run). */
    public record Result(boolean success, List<Problem> problems, String className, String scriptName,
                         ScriptManifest manifest, Supplier<Script> factory, long millis) {

        public List<Problem> errors() {
            return problems.stream().filter(Problem::isError).toList();
        }
    }

    private static final Pattern PUBLIC_CLASS = Pattern.compile(
            "^\\s*public\\s+(?:final\\s+|abstract\\s+)*(?:class|record)\\s+(\\w+)", Pattern.MULTILINE);
    private static final Pattern ANY_CLASS = Pattern.compile(
            "^\\s*(?:final\\s+)?(?:class|record)\\s+(\\w+)", Pattern.MULTILINE);
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    private final ClassLoader parent;
    private final List<Path> classpath;

    /** Uses the class loader that loaded bbnors itself as the parent. */
    public ScriptCompiler() {
        this(ScriptCompiler.class.getClassLoader());
    }

    public ScriptCompiler(ClassLoader parent) {
        this.parent = new FilteringClassLoader(parent);
        this.classpath = bbnorsClasspath();
    }

    /** True if a Java compiler is available in this JVM. */
    public static boolean available() {
        return ToolProvider.getSystemJavaCompiler() != null;
    }

    /** Compiles {@code source}; {@code name} is used in messages (normally the saved script name). */
    public Result compile(String name, String source) {
        long t0 = System.nanoTime();
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        if (javac == null) {
            return fail(t0, new Problem(Diagnostic.Kind.ERROR, 0, 0,
                    "No Java compiler in this JVM. Run RuneLite on a full JDK 21 (e.g. './gradlew run' from the plugin project); "
                            + "a stripped runtime (JRE) cannot compile Lab scripts."));
        }
        String simple = className(source, name);
        Matcher pk = PACKAGE.matcher(source);
        String pkg = pk.find() ? pk.group(1) : "";
        String fqcn = pkg.isEmpty() ? simple : pkg + "." + simple;

        DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
        StandardJavaFileManager std = javac.getStandardFileManager(diags, Locale.ROOT, StandardCharsets.UTF_8);
        MemoryFileManager fm = new MemoryFileManager(std);
        List<String> options = new ArrayList<>(List.of("-g", "-proc:none", "-Xlint:all,-serial,-processing", "-encoding", "UTF-8",
                "--release", "21"));
        if (!classpath.isEmpty()) {
            options.add("-classpath");
            options.add(String.join(File.pathSeparator, classpath.stream().map(Path::toString).toList()));
        }
        StringWriter out = new StringWriter();
        JavaFileObject unit = new SourceFile(fqcn, source);
        boolean ok;
        try {
            ok = javac.getTask(out, fm, diags, options, null, List.of(unit)).call();
        } catch (RuntimeException e) {
            return fail(t0, new Problem(Diagnostic.Kind.ERROR, 0, 0, "compiler crashed: " + e));
        }
        List<Problem> problems = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : diags.getDiagnostics()) {
            problems.add(new Problem(d.getKind(), Math.max(0, d.getLineNumber()), Math.max(0, d.getColumnNumber()),
                    d.getMessage(Locale.ROOT)));
        }
        if (!ok) {
            return new Result(false, problems, fqcn, name, null, null, ms(t0));
        }
        LabClassLoader loader = new LabClassLoader(parent, fm.classes, name + ".java");
        Class<? extends Script> type;
        try {
            type = findScriptClass(loader, fm.classes.keySet(), fqcn);
        } catch (ReflectiveOperationException | LinkageError e) {
            problems.add(new Problem(Diagnostic.Kind.ERROR, 0, 0, "could not load the compiled class: " + e));
            return new Result(false, problems, fqcn, name, null, null, ms(t0));
        }
        if (type == null) {
            problems.add(new Problem(Diagnostic.Kind.ERROR, 0, 0,
                    "no script class found: declare a non-abstract class that implements Script "
                            + "(or extends TreeScript / TaskScript) with a public no-argument constructor"));
            return new Result(false, problems, fqcn, name, null, null, ms(t0));
        }
        Constructor<? extends Script> ctor;
        try {
            ctor = type.getDeclaredConstructor();
            ctor.setAccessible(true);
        } catch (NoSuchMethodException e) {
            problems.add(new Problem(Diagnostic.Kind.ERROR, 0, 0, type.getSimpleName() + " needs a no-argument constructor"));
            return new Result(false, problems, fqcn, name, null, null, ms(t0));
        }
        ScriptManifest m = type.getAnnotation(ScriptManifest.class);
        String display = m != null && !m.name().isBlank() ? m.name() : type.getSimpleName();
        Supplier<Script> factory = () -> {
            try {
                return ctor.newInstance();
            } catch (ReflectiveOperationException e) {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                throw new IllegalStateException("could not create " + type.getSimpleName() + ": " + c, c);
            }
        };
        return new Result(true, problems, type.getName(), display, m, factory, ms(t0));
    }

    /**
     * Formats a runtime exception from a Lab script with the script's own line numbers, e.g.
     * {@code NullPointerException at MyScript.loop (line 42)}.
     *
     * @param className the compiled class name ({@link Result#className()})
     */
    public static String describeRuntimeError(Throwable t, String className) {
        StringBuilder sb = new StringBuilder();
        Throwable root = t;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        sb.append(root.getClass().getSimpleName());
        if (root.getMessage() != null) sb.append(": ").append(root.getMessage());
        String simple = className == null ? "" : className.substring(className.lastIndexOf('.') + 1);
        String file = simple + ".java";
        for (StackTraceElement e : root.getStackTrace()) {
            if (file.equals(e.getFileName())) {
                sb.append("  at ").append(e.getClassName().replaceAll(".*\\.", "")).append('.').append(e.getMethodName())
                        .append(" (line ").append(e.getLineNumber()).append(')');
                break;
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ internals

    private static Result fail(long t0, Problem p) {
        return new Result(false, List.of(p), null, null, null, null, ms(t0));
    }

    private static long ms(long t0) {
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    static String className(String source, String fallback) {
        Matcher m = PUBLIC_CLASS.matcher(source);
        if (m.find()) return m.group(1);
        m = ANY_CLASS.matcher(source);
        if (m.find()) return m.group(1);
        return fallback;
    }

    @SuppressWarnings("unchecked")
    private static Class<? extends Script> findScriptClass(ClassLoader loader, Set<String> names, String preferred)
            throws ClassNotFoundException {
        List<String> order = new ArrayList<>();
        if (names.contains(preferred)) order.add(preferred);
        for (String n : names) if (!n.equals(preferred)) order.add(n);
        for (String n : order) {
            Class<?> c = Class.forName(n, false, loader);
            if (Script.class.isAssignableFrom(c) && !c.isInterface() && !Modifier.isAbstract(c.getModifiers())
                    && (c.getEnclosingClass() == null || Modifier.isStatic(c.getModifiers()))) {
                return (Class<? extends Script>) c;
            }
        }
        return null;
    }

    /** Directories / jars containing the bbnors modules, for the compile classpath. */
    static List<Path> bbnorsClasspath() {
        Set<Path> out = new LinkedHashSet<>();
        for (Class<?> c : new Class<?>[]{Script.class, org.bbnors.core.geom.Rect.class,
                org.bbnors.engine.InteractionEngine.class, org.bbnors.motion.Motion.class}) {
            CodeSource cs = c.getProtectionDomain().getCodeSource();
            if (cs == null || cs.getLocation() == null) continue;
            try {
                out.add(Path.of(cs.getLocation().toURI()));
            } catch (URISyntaxException | IllegalArgumentException ignored) {
                // non-file code source (unusual): fall back to the JVM classpath below
            }
        }
        if (out.isEmpty()) {
            for (String p : System.getProperty("java.class.path", "").split(File.pathSeparator)) {
                if (!p.isBlank()) out.add(Path.of(p));
            }
        }
        return List.copyOf(out);
    }

    private static final class SourceFile extends SimpleJavaFileObject {
        private final String code;

        SourceFile(String fqcn, String code) {
            super(URI.create("string:///" + fqcn.replace('.', '/') + Kind.SOURCE.extension), Kind.SOURCE);
            this.code = code;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return code;
        }
    }

    private static final class ClassFile extends SimpleJavaFileObject {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        ClassFile(String name) {
            super(URI.create("mem:///" + name.replace('.', '/') + Kind.CLASS.extension), Kind.CLASS);
        }

        @Override
        public OutputStream openOutputStream() {
            return bytes;
        }
    }

    private static final class MemoryFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        final Map<String, ClassFile> classes = new LinkedHashMap<>();

        MemoryFileManager(StandardJavaFileManager m) {
            super(m);
        }

        @Override
        public JavaFileObject getJavaFileForOutput(Location location, String className, JavaFileObject.Kind kind, FileObject sibling) {
            if (location == StandardLocation.CLASS_OUTPUT && kind == JavaFileObject.Kind.CLASS) {
                ClassFile f = new ClassFile(className);
                classes.put(className, f);
                return f;
            }
            try {
                return super.getJavaFileForOutput(location, className, kind, sibling);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Defines the compiled classes; everything else comes from the filtered parent. */
    private static final class LabClassLoader extends ClassLoader {
        private final Map<String, ClassFile> classes;

        LabClassLoader(ClassLoader parent, Map<String, ClassFile> classes, String sourceName) {
            super("bbnors-lab:" + sourceName, parent);
            this.classes = classes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            ClassFile f = classes.get(name);
            if (f == null) throw new ClassNotFoundException(name);
            byte[] b = f.bytes.toByteArray();
            return defineClass(name, b, 0, b.length);
        }
    }

    /** Parent loader that only exposes the JDK and the bbnors modules. */
    static final class FilteringClassLoader extends ClassLoader {
        private final ClassLoader delegate;

        FilteringClassLoader(ClassLoader delegate) {
            super("bbnors-lab-filter", null);
            this.delegate = delegate;
        }

        static boolean allowed(String name) {
            for (String d : DENIED_PREFIXES) if (name.startsWith(d)) return false;
            for (String a : ALLOWED_PREFIXES) if (name.startsWith(a)) return true;
            return false;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!allowed(name)) {
                throw new ClassNotFoundException(name + " is not available to Lab scripts (only the JDK and the bbnors API are)");
            }
            return delegate.loadClass(name);
        }
    }
}
