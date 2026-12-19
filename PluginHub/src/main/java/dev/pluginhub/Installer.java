package dev.pluginhub;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginLoadOrder;
import org.bukkit.plugin.PluginManager;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Downloads, verifies and live-loads plugins. */
final class Installer {
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9._+\\- ]+\\.jar$");

    /** Progress sink. Always invoked on the main thread. */
    interface Report {
        void say(ChatColor color, String msg);
    }

    /** Called (main thread) when a plugin can't finish loading while the server runs. */
    interface RestartHook {
        void needed(String name, String reason);
    }

    private final PluginHub plugin;
    private final ModrinthClient api;
    private volatile RestartHook restartHook;

    Installer(PluginHub plugin, ModrinthClient api) {
        this.plugin = plugin;
        this.api = api;
    }

    void setRestartHook(RestartHook hook) {
        this.restartHook = hook;
    }

    private void needsRestart(String name, String reason) {
        RestartHook h = restartHook;
        if (h != null) h.needed(name, reason);
    }

    static void tell(final PluginHub plugin, final CommandSender to, final ChatColor color, final String msg) {
        Bukkit.getScheduler().runTask(plugin, new Runnable() {
            @Override public void run() {
                to.sendMessage(color + "[PluginHub] " + msg);
            }
        });
    }

    /** Chat message to the sender, plus an optional extra sink (e.g. the client mod's status bar). */
    Report reporter(final CommandSender sender, final Report extra) {
        return new Report() {
            @Override public void say(final ChatColor color, final String msg) {
                Bukkit.getScheduler().runTask(plugin, new Runnable() {
                    @Override public void run() {
                        sender.sendMessage(color + "[PluginHub] " + msg);
                        if (extra != null) extra.say(color, msg);
                    }
                });
            }
        };
    }

    void install(CommandSender sender, String slug) {
        install(sender, slug, null, null);
    }

    /** afterLoad runs on the main thread once loading finished (or failed). */
    void install(final CommandSender sender, final String slug, final Runnable afterLoad, Report extra) {
        final Report r = reporter(sender, extra);
        r.say(ChatColor.GRAY, "Looking up '" + slug + "' on Modrinth...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override public void run() {
                try {
                    final List<Path> files = new ArrayList<>();
                    collect(slug, 0, new HashSet<String>(), files, r);
                    Bukkit.getScheduler().runTask(plugin, new Runnable() {
                        @Override public void run() {
                            loadAll(files, r);
                            if (afterLoad != null) afterLoad.run();
                        }
                    });
                } catch (Exception e) {
                    r.say(ChatColor.RED, "Install failed: " + e.getMessage());
                    if (afterLoad != null) Bukkit.getScheduler().runTask(plugin, afterLoad);
                }
            }
        });
    }

    /** Main thread: load and enable one jar that is already inside the plugins folder. */
    boolean loadFile(Path file, Report r) {
        return loadOne(file, r);
    }

    private void collect(String idOrSlug, int depth, Set<String> seen, List<Path> files, Report r) throws Exception {
        if (depth > plugin.getConfig().getInt("max-dependency-depth", 3)) return;

        ModrinthClient.Project p = api.project(idOrSlug);
        if (!seen.add(p.id)) return;

        if (isInstalled(p)) {
            if (depth == 0) r.say(ChatColor.YELLOW, p.title + " is already installed.");
            return;
        }

        ModrinthClient.Release rel = api.latestRelease(p.id);
        if (rel == null) {
            throw new IOException("No compatible release of " + p.title + " for Minecraft " + ModrinthClient.mcVersion());
        }

        for (String dep : rel.requiredDeps) collect(dep, depth + 1, seen, files, r);

        if (rel.untagged) {
            r.say(ChatColor.YELLOW, p.title + " isn't tagged for Minecraft " + ModrinthClient.mcVersion()
                    + " yet. Installing its newest build anyway; it may not work.");
        }
        r.say(ChatColor.GRAY, "Downloading " + p.title + " " + rel.version + "...");
        files.add(download(rel));
    }

    private boolean isInstalled(final ModrinthClient.Project p) throws Exception {
        return Bukkit.getScheduler().callSyncMethod(plugin, new java.util.concurrent.Callable<Boolean>() {
            @Override public Boolean call() {
                for (Plugin pl : Bukkit.getPluginManager().getPlugins()) {
                    String n = pl.getName();
                    if (n.equalsIgnoreCase(p.slug) || n.equalsIgnoreCase(p.title.replace(" ", ""))
                            || n.equalsIgnoreCase(p.title)) return true;
                }
                return false;
            }
        }).get();
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private Path download(ModrinthClient.Release r) throws Exception {
        URI uri = URI.create(r.url);
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || !plugin.getConfig().getStringList("allowed-hosts").contains(uri.getHost())) {
            throw new IOException("Refusing to download from untrusted host: " + uri.getHost());
        }
        if (!SAFE_NAME.matcher(r.filename).matches()) {
            throw new IOException("Refusing unsafe file name: " + r.filename);
        }

        Path pluginsDir = plugin.getDataFolder().getParentFile().toPath().toAbsolutePath().normalize();
        Path target = pluginsDir.resolve(r.filename).normalize();
        if (!pluginsDir.equals(target.getParent())) throw new IOException("Bad target path.");
        if (Files.exists(target)) throw new IOException(r.filename + " already exists in the plugins folder.");

        Files.createDirectories(plugin.getDataFolder().toPath());
        Path tmp = Files.createTempFile(plugin.getDataFolder().toPath(), "dl-", ".part");
        try {
            HttpURLConnection c = api.open(r.url, 120_000);
            if (c.getResponseCode() != 200) throw new IOException("Download failed: HTTP " + c.getResponseCode());

            MessageDigest sha = MessageDigest.getInstance("SHA-512");
            try (InputStream in = c.getInputStream(); OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    sha.update(buf, 0, n);
                    out.write(buf, 0, n);
                }
            }
            if (!hex(sha.digest()).equalsIgnoreCase(r.sha512)) {
                throw new IOException("Checksum mismatch for " + r.filename + ". File discarded.");
            }
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE);
            return target;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private void loadAll(List<Path> files, Report r) {
        for (Path file : files) loadOne(file, r);
    }

    private boolean loadOne(Path file, Report r) {
        PluginManager pm = Bukkit.getPluginManager();
        String jar = file.getFileName().toString();
        try {
            Plugin loaded = pm.loadPlugin(file.toFile());
            if (loaded == null) throw new IllegalStateException("Server returned no plugin.");
            pm.enablePlugin(loaded);
            if (loaded.isEnabled()) {
                r.say(ChatColor.GREEN, "Installed and enabled " + loaded.getName()
                        + " v" + loaded.getDescription().getVersion());
                if (loaded.getDescription().getLoad() == PluginLoadOrder.STARTUP) {
                    needsRestart(loaded.getName(), "It is designed to load at server startup, so it may only work "
                            + "fully after a restart.");
                }
                return true;
            }
            r.say(ChatColor.RED, loaded.getName() + " loaded but failed to enable. Check the console.");
            needsRestart(loaded.getName(), "It loaded but could not start. A restart may fix it (check the console "
                    + "for the error if it doesn't).");
        } catch (Exception | LinkageError e) {
            r.say(ChatColor.RED, jar + " was saved but could not be loaded live (" + e.getMessage()
                    + "). It will load on the next restart.");
            needsRestart(jar, "It can't be loaded while the server is running. It is saved and will load after "
                    + "a restart.");
        }
        return false;
    }
}
