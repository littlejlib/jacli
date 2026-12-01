package littlejlib.jacli.proj;

import module java.base;

/** Runs maven as a child process. {@code mvn} on this machine is the AOT launcher, a drop-in for stock mvn. */
public final class Mvn {

    private Mvn() { }

    public static final int TIMEOUT_SECONDS = 240;

    /** Where each module writes its own classpath, relative to that module. */
    static final String MODULE_CP = "target/jacli-classpath.txt";

    /**
     * The compile classpath of the project and every module, merged, into {@code outFile}.
     * <p>
     * A single absolute {@code mdep.outputFile} was written once per module of a reactor, each overwriting
     * the last, so the file held only the classpath of whichever module Maven built last. In the ccsuite
     * reactor that is the aggregator pom, which has no dependencies: the file came back empty, read as
     * "maven failed", and the fallback walk left Lombok out (PRP jacli-C, 000C03 issue 2). A relative path
     * is resolved against each module's own directory, so every module keeps its own file, and they are
     * merged here in reactor order with duplicates dropped.
     */
    public static boolean buildClasspath(Path projectDir, List<Path> moduleRoots, Path outFile, boolean offline,
                                         Consumer<String> log) {
        var dirs = new ArrayList<Path>();
        dirs.add(projectDir);
        moduleRoots.stream().filter(m -> !dirs.contains(m)).forEach(dirs::add);
        for (var d : dirs) {
            try {
                Files.deleteIfExists(d.resolve(MODULE_CP));
            } catch (IOException e) {
                // cannot delete it: the merge below may then read last run's copy for this module
            }
        }
        var args = new ArrayList<String>(List.of("mvn", "-q"));
        if (offline) args.add("-o");
        args.add("dependency:build-classpath");
        args.add("-Dmdep.outputFile=" + MODULE_CP);
        args.add("-Dmdep.includeScope=compile");
        args.add("-Dmdep.pathSeparator=" + File.pathSeparator);
        if (!Proc.run(projectDir, args, TIMEOUT_SECONDS, "mvn", log)) return false;
        var merged = new LinkedHashSet<String>();
        var wrote = false;
        for (var d : dirs) {
            var f = d.resolve(MODULE_CP);
            if (!Files.isRegularFile(f)) continue;
            wrote = true;
            try {
                for (var e : Files.readString(f).strip().split(Pattern.quote(File.pathSeparator)))
                    if (!e.isBlank()) merged.add(e.strip());
            } catch (IOException e) {
                // one unreadable module file costs that module's jars, not the whole classpath
            }
        }
        // Maven ran and wrote the files: an empty classpath is a project with no dependencies, not a failure
        if (!wrote) return false;
        try {
            Files.writeString(outFile, String.join(File.pathSeparator, merged));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static boolean isWindows() { return Proc.isWindows(); }
}
