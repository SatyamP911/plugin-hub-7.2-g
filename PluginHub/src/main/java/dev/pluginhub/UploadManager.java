package dev.pluginhub;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Receives a plugin jar from a client in chunks ("Add from PC").
 * The file is checked (size, name, checksum, must be a real plugin jar) before it ever touches plugins/.
 */
final class UploadManager {
    private static final Pattern SAFE_NAME = Pattern.compile("^[A-Za-z0-9_+\\- ][A-Za-z0-9._+\\- ]{0,99}\\.jar$");

    private static final class Job {
        final Path tmp;
        final OutputStream out;
        final String name;
        final long size;
        final MessageDigest sha;
        long received;
        int nextIdx;
        long lastActivity = System.currentTimeMillis();

        Job(Path tmp, OutputStream out, String name, long size, MessageDigest sha) {
            this.tmp = tmp; this.out = out; this.name = name; this.size = size; this.sha = sha;
        }
    }

    private final PluginHub plugin;
    private final Map<UUID, Job> jobs = new ConcurrentHashMap<>();

    UploadManager(PluginHub plugin) {
        this.plugin = plugin;
    }

    private Path pluginsDir() {
        return plugin.getDataFolder().getParentFile().toPath().toAbsolutePath().normalize();
    }

    /** Returns an error message, or null if the upload may begin. */
    String start(Player p, String name, long size) {
        FileConfiguration c = plugin.getConfig();
        if (!c.getBoolean("uploads.enabled", true)) return "Uploads are turned off in this server's PluginHub config.";
        if (!p.hasPermission("pluginhub.upload")) return "You need the pluginhub.upload permission to upload plugins.";
        List<String> allow = c.getStringList("uploads.allowed-players");
        if (!allow.isEmpty()) {
            boolean ok = allow.contains(p.getUniqueId().toString());
            for (String a : allow) if (a.equalsIgnoreCase(p.getName())) ok = true;
            if (!ok) return "You are not on this server's upload allow-list.";
        }
        long max = c.getLong("uploads.max-size-mb", 25) * 1024L * 1024L;
        if (size <= 0 || size > max) return "File must be between 1 byte and " + (max / 1024 / 1024) + " MB.";
        if (!SAFE_NAME.matcher(name).matches()) {
            return "Bad file name. Use letters, digits, . _ + - or spaces, and end with .jar.";
        }
        Path target = pluginsDir().resolve(name).normalize();
        if (!pluginsDir().equals(target.getParent())) return "Bad file name.";
        if (Files.exists(target)) return name + " already exists in the plugins folder.";

        cancel(p.getUniqueId());
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
            Path tmp = Files.createTempFile(plugin.getDataFolder().toPath(), "up-", ".part");
            OutputStream out = Files.newOutputStream(tmp);
            jobs.put(p.getUniqueId(), new Job(tmp, out, name, size, MessageDigest.getInstance("SHA-256")));
            return null;
        } catch (Exception e) {
            return "Server could not prepare the upload: " + e.getMessage();
        }
    }

    String chunk(Player p, int idx, String base64) {
        Job j = jobs.get(p.getUniqueId());
        if (j == null) return "No upload in progress.";
        if (idx != j.nextIdx) { cancel(p.getUniqueId()); return "Upload chunks arrived out of order."; }
        try {
            byte[] data = Base64.getDecoder().decode(base64);
            if (j.received + data.length > j.size) { cancel(p.getUniqueId()); return "Upload is larger than announced."; }
            j.out.write(data);
            j.sha.update(data);
            j.received += data.length;
            j.nextIdx++;
            j.lastActivity = System.currentTimeMillis();
            return null;
        } catch (Exception e) {
            cancel(p.getUniqueId());
            return "Upload failed: " + e.getMessage();
        }
    }

    /** Validates and installs the finished upload. Returns an error message, or null on success. */
    String finish(Player p, String shaHex, Installer installer, Installer.Report report) {
        Job j = jobs.remove(p.getUniqueId());
        if (j == null) return "No upload in progress.";
        try {
            j.out.close();
            if (j.received != j.size) throw new IOException("Upload incomplete (" + j.received + " of " + j.size + " bytes).");
            StringBuilder sb = new StringBuilder();
            for (byte b : j.sha.digest()) sb.append(String.format("%02x", b));
            if (!sb.toString().equalsIgnoreCase(shaHex)) throw new IOException("Checksum mismatch. File discarded.");

            try (ZipFile z = new ZipFile(j.tmp.toFile())) {
                if (z.getEntry("plugin.yml") == null && z.getEntry("paper-plugin.yml") == null) {
                    throw new IOException("That jar has no plugin.yml, so it isn't a server plugin.");
                }
            } catch (java.util.zip.ZipException e) {
                throw new IOException("That file is not a valid jar.");
            }

            Path target = pluginsDir().resolve(j.name).normalize();
            if (Files.exists(target)) throw new IOException(j.name + " already exists in the plugins folder.");
            Files.move(j.tmp, target, StandardCopyOption.ATOMIC_MOVE);

            plugin.getLogger().warning(p.getName() + " (" + p.getUniqueId() + ") uploaded plugin " + j.name
                    + " (" + j.size + " bytes, sha256 " + sb + ")");
            report.say(ChatColor.GRAY, "Upload received. Loading " + j.name + "...");
            installer.loadFile(target, report);
            return null;
        } catch (Exception e) {
            try { Files.deleteIfExists(j.tmp); } catch (IOException ignored) { }
            return e.getMessage();
        }
    }

    void cancel(UUID id) {
        Job j = jobs.remove(id);
        if (j == null) return;
        try { j.out.close(); } catch (IOException ignored) { }
        try { Files.deleteIfExists(j.tmp); } catch (IOException ignored) { }
    }

    void sweep() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Job>> it = jobs.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Job> e = it.next();
            if (now - e.getValue().lastActivity > 60_000) {
                UUID id = e.getKey();
                Player p = Bukkit.getPlayer(id);
                cancel(id);
                if (p != null) p.sendMessage(ChatColor.RED + "[PluginHub] Upload timed out.");
            }
        }
    }

    void shutdown() {
        for (UUID id : jobs.keySet()) cancel(id);
    }
}
