package littlejlib.jacli.claude;

import module java.base;
import littlejlib.jacli.proj.Home;
import littlejlib.jacli.release.Version;

/**
 * Carries the guidance of a new jacli into Claude Code without anyone running {@code jacli claude install}
 * again (PRP jacli-D). The prompt, the skill and the hook texts live inside the jar, so an update brings
 * new ones; the first run of a new version rewrites the user-scope install, if there is one, from them.
 * <p>
 * The cost on every other run is reading one small file. Only an install that is already there is
 * refreshed: someone who never installed, or uninstalled, is left alone. A project-scope install is
 * not found from here; {@code jacli claude status --scope project} reports it stale.
 */
public final class ClaudeSync {

    private ClaudeSync() { }

    public static void afterUpdate() {
        try {
            var marker = Home.file("claude-synced-version");
            var version = Version.number();
            if (Files.exists(marker) && Files.readString(marker).strip().equals(version)) return;
            var p = Place.user(Place.defaultConfigDir());
            var installed = Files.exists(p.prompt()) || Memory.has(Installer.read(p.claudeMd()), p.importLine());
            if (installed) {
                var log = new Installer(p, false).install();
                if (!log.isEmpty())
                    System.err.println("jacli: " + version + " refreshed its Claude Code guidance (" + log.size()
                            + " file(s)); new sessions pick it up");
            }
            Files.writeString(marker, version);
        } catch (IOException | RuntimeException e) {
            // never let this cost a command; the next run tries again
        }
    }
}
