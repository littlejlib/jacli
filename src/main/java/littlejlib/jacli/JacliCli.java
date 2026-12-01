package littlejlib.jacli;

import module java.base;
import littlejlib.jacli.daemon.*;
import littlejlib.jacli.release.*;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

@Command(name = "jacli", mixinStandardHelpOptions = true, versionProvider = Version.class,
        synopsisSubcommandLabel = "<verb>",
        description = "jacli (jack-lee) - java assist cli. Compiler-accurate code navigation over java/maven projects.",
        subcommands = { TreeCmd.class, ApiCmd.class, RefsCmd.class, DefCmd.class, SrcCmd.class, AtCmd.class,
                CallersCmd.class, CalleesCmd.class, ImplsCmd.class, UnusedCmd.class, DepsCmd.class,
                ReleasableCmd.class, DiscoverCmd.class, ScopeCmd.class, IndexCmd.class, ProjectsCmd.class,
                CacheCmd.class, StatusCmd.class, DaemonCmd.class, TutorialCmd.class, littlejlib.jacli.claude.ClaudeCmd.class,
                InstallCmd.class, UpdateCmd.class, littlejlib.jacli.journal.JournalCmd.class })
public final class JacliCli implements Callable<Integer> {

    @Option(names = "--brief", description = "Print the short help. This is now the default; kept so older invocations still work.")
    boolean brief;

    @Option(names = "--full", description = "Print the full tutorial, the same text as jacli tutorial.")
    boolean full;

    public static void main(String[] args) throws IOException {
        if (args.length > 0 && args[0].equals(Launcher.SERVE)) {
            Server.main(args);
            return;
        }
        utf8Out();
        args = verbFirst(args);
        var argv = List.of(args);
        if (argv.isEmpty() || !argv.getFirst().equals("claude")) littlejlib.jacli.claude.ClaudeSync.afterUpdate();
        if (wantsNotice(argv)) UpdateNotice.start();
        var t0 = System.nanoTime();
        if (runsLocally(argv)) exit(journaled(args, t0, "local"));
        var log = logger(argv);
        try {
            var response = Client.send(argv, true, log);
            System.out.print(response.stdout());
            System.err.print(response.stderr());
            littlejlib.jacli.journal.Journal.call(argv, littlejlib.jacli.proj.Cwd.get(), response.exit(),
                    response.stdout(), response.stderr(), (System.nanoTime() - t0) / 1_000_000, "daemon");
            exit(response.exit());
        } catch (IOException e) {
            System.err.println("jacli: daemon unavailable (" + e.getMessage()
                    + "); answering in this process, which is slower");
            exit(journaled(args, t0, "fallback: daemon unavailable (" + e.getMessage() + ")"));
        }
    }

    /** {@link #runHere}, with what it printed kept (a bounded copy) so the journal sees what the caller saw. */
    static int journaled(String[] args, long t0, String path) {
        var argv = List.of(args);
        if (!littlejlib.jacli.journal.Journal.wants(argv)) return runHere(args);
        var out = new Tee(System.out);
        var err = new Tee(System.err);
        var realOut = System.out;
        var realErr = System.err;
        int code;
        try {
            System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
            code = runHere(args);
        } finally {
            System.setOut(realOut);
            System.setErr(realErr);
        }
        littlejlib.jacli.journal.Journal.call(argv, littlejlib.jacli.proj.Cwd.get(), code, out.kept(), err.kept(),
                (System.nanoTime() - t0) / 1_000_000, path);
        return code;
    }

    /** Writes through, and keeps the first 64 KB: the header, warnings and errors are always at the top. */
    static final class Tee extends OutputStream {
        static final int KEEP = 64 * 1024;
        final OutputStream through;
        final ByteArrayOutputStream copy = new ByteArrayOutputStream();

        Tee(OutputStream through) { this.through = through; }

        @Override public void write(int b) throws IOException {
            through.write(b);
            if (copy.size() < KEEP) copy.write(b);
        }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            through.write(b, off, len);
            var room = KEEP - copy.size();
            if (room > 0) copy.write(b, off, Math.min(room, len));
        }

        @Override public void flush() throws IOException { through.flush(); }

        String kept() { return copy.toString(StandardCharsets.UTF_8); }
    }

    /**
     * {@code jacli --direct def X} and {@code jacli -p dir refs Y} are what a caller writes by habit (git and
     * most CLIs take global flags first), and picocli refused them as unknown options of the top command.
     * Every option belongs to the verb, so the verb is simply moved to the front. Found in the journal
     * (PRP jacli-C/D): the tool should accept the natural spelling rather than be taught around it.
     */
    static String[] verbFirst(String[] args) {
        if (args.length < 2 || !args[0].startsWith("-") || TOP_OPTIONS.contains(args[0])) return args;
        var verbs = Arrays.stream(JacliCli.class.getAnnotation(Command.class).subcommands())
                .map(c -> c.getAnnotation(Command.class))
                .flatMap(c -> Stream.concat(Stream.of(c.name()), Arrays.stream(c.aliases())))
                .collect(Collectors.toSet());
        for (int i = 1; i < args.length; i++) {
            if (!verbs.contains(args[i])) continue;
            var out = new ArrayList<String>();
            out.add(args[i]);
            for (int k = 0; k < args.length; k++) if (k != i) out.add(args[k]);
            return out.toArray(String[]::new);
        }
        return args;
    }

    static final Set<String> TOP_OPTIONS = Set.of("-h", "--help", "-V", "--version", "--full", "--brief");

    static void exit(int code) {
        UpdateNotice.show();
        System.exit(code);
    }

    /** Not for the commands that manage jacli itself, nor for the hooks, which run on every prompt. */
    static boolean wantsNotice(List<String> args) {
        return args.isEmpty() || !Set.of("install", "update", "claude", "daemon", "--version", "-V").contains(args.getFirst());
    }

    /**
     * In-process runs need the same progress the daemon sends over the wire — {@code --direct} and the
     * fallback when no daemon can be reached are exactly the slow paths, so they are the last place
     * that should be silent. Here the sink is simply stderr, with no framing in between.
     */
    static int runHere(String[] args) {
        littlejlib.jacli.query.Fmt.beginAnswer();
        littlejlib.jacli.core.Progress.sink(note -> {
            System.err.println("jacli: " + note);
            System.err.flush();
        });
        try {
            return commandLine().execute(args);
        } finally {
            littlejlib.jacli.core.Progress.sink(null);
        }
    }

    /**
     * One place both entry points build the parser, so a run inside the daemon cannot be configured
     * differently from a run in this process. {@link littlejlib.jacli.daemon.Captured} was already
     * assembling its own, which is how the subcommands ended up without the help option below.
     */
    public static CommandLine commandLine() {
        var cli = new CommandLine(new JacliCli()).setCaseInsensitiveEnumValuesAllowed(true);
        cli.getSubcommands().values().forEach(JacliCli::addHelpOption);
        cli.setParameterExceptionHandler(JacliCli::shortUsageError);
        return cli;
    }

    /**
     * picocli answered a mistyped option with the verb's whole usage, about 70 lines, which a small model
     * then has to read past to find the one line that matters (PRP jacli-D, Haiku run 2026-12-01). Now: the
     * error, picocli's own suggestions, and where the full help is.
     */
    static int shortUsageError(CommandLine.ParameterException ex, String[] args) {
        var cmd = ex.getCommandLine();
        var err = cmd.getErr();
        err.println("jacli: " + ex.getMessage());
        CommandLine.UnmatchedArgumentException.printSuggestions(ex, err);
        err.println("jacli: " + cmd.getCommandSpec().qualifiedName() + " --help   lists every option, with examples");
        err.flush();
        return cmd.getCommandSpec().exitCodeOnInvalidInput();
    }

    /**
     * The tutorial tells the reader to run {@code jacli <verb> --help}, and every verb rejected it with
     * exit 2: the standard help mixin is declared on this command only, so picocli never gave the
     * subcommands a {@code -h}. Only the usage-help option is added, not the whole mixin, because the
     * mixin's {@code -V} would print nothing on a subcommand that carries no version of its own.
     */
    static void addHelpOption(CommandLine sub) {
        var spec = sub.getCommandSpec();
        if (spec.findOption("--help") != null) return;
        spec.addOption(CommandLine.Model.OptionSpec.builder("-h", "--help").usageHelp(true)
                .description("Show this help message and exit.").build());
    }

    /**
     * What must not be forwarded: help and version (no index needed), daemon control (it would ask
     * the daemon to manage itself), and the explicit escape hatches, whose whole point is to bypass
     * the resident process.
     */
    static boolean runsLocally(List<String> args) {
        if (args.isEmpty() || args.getFirst().startsWith("-")) return true;
        if (Set.of("daemon", "claude", "install", "update", "journal").contains(args.getFirst())) return true;
        return args.stream().anyMatch(a -> a.equals("--direct") || a.equals("--syntactic")
                || a.equals("--help") || a.equals("-h"));
    }

    static Consumer<String> logger(List<String> args) {
        var verbose = args.contains("-v") || args.contains("--verbose");
        return verbose ? s -> System.err.println("jacli: " + s) : s -> { };
    }

    /**
     * jacli's own text is ASCII, but it echoes source lines, and a source line can hold anything a
     * java string literal can. On Windows System.out defaults to the console codepage, which would
     * mangle those, so write UTF-8 explicitly and let the terminal's chcp decide only how it looks.
     */
    static void utf8Out() {
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    }

    @Override
    public Integer call() {
        System.out.print(full && !brief ? Tutorial.full() : Tutorial.brief());
        return 0;
    }
}
