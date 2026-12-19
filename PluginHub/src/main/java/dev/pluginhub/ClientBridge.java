package dev.pluginhub;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Talks to the PluginHub client mod over the plugin channel "pluginhub:main" (UTF-8 JSON).
 * Every message is permission-checked here. The client is never trusted.
 */
final class ClientBridge implements PluginMessageListener, Listener {
    static final String CHANNEL = "pluginhub:main";
    private static final Pattern SLUG = Pattern.compile("^[A-Za-z0-9_\\-]{2,64}$");
    private static final List<String> SORTS = Arrays.asList("relevance", "downloads", "follows", "newest", "updated");
    private static final int MAX_IN = 32_000;        // vanilla caps client->server plugin messages at 32767 bytes
    private static final int MAX_IN_SMALL = 4096;    // everything except upload chunks

    private final PluginHub plugin;
    private final ModrinthClient api;
    private final Installer installer;
    private final UploadManager uploads;
    private final Set<UUID> modUsers = ConcurrentHashMap.newKeySet();
    /** Plugins that can't finish loading until the server restarts (name -> reason). */
    private final Map<String, String> pending = new ConcurrentHashMap<>();
    private boolean restarting = false;

    ClientBridge(PluginHub plugin, ModrinthClient api, Installer installer) {
        this.plugin = plugin;
        this.api = api;
        this.installer = installer;
        this.uploads = new UploadManager(plugin);
        installer.setRestartHook(new Installer.RestartHook() {
            @Override public void needed(String name, String reason) { restartNeeded(name, reason); }
        });
        Bukkit.getScheduler().runTaskTimer(plugin, new Runnable() {
            @Override public void run() { uploads.sweep(); }
        }, 600L, 600L);
    }

    /** Remember a plugin that needs a restart and tell every op who has the client mod. */
    void restartNeeded(String name, String reason) {
        pending.put(name, reason);
        plugin.getLogger().warning(name + " needs a server restart to finish loading: " + reason);
        JsonObject o = new JsonObject();
        o.addProperty("t", "restart_needed");
        o.addProperty("name", name);
        o.addProperty("reason", reason);
        for (UUID id : modUsers) {
            Player p = Bukkit.getPlayer(id);
            if (p != null && p.hasPermission("pluginhub.admin")) send(p, o);
        }
    }

    private void scheduleRestart(Player by) {
        if (restarting) {
            status(by, "info", "A restart is already scheduled.");
            return;
        }
        restarting = true;
        int secs = Math.max(3, plugin.getConfig().getInt("restart.countdown-seconds", 10));
        plugin.getLogger().warning(by.getName() + " requested a server restart through PluginHub.");
        Bukkit.broadcastMessage(ChatColor.YELLOW + "[PluginHub] Server restarting in " + secs
                + " seconds (requested by " + by.getName() + ").");
        JsonObject o = new JsonObject();
        o.addProperty("t", "restarting");
        send(by, o);
        Bukkit.getScheduler().runTaskLater(plugin, new Runnable() {
            @Override public void run() {
                try {
                    Bukkit.spigot().restart();
                } catch (Throwable t) {
                    Bukkit.shutdown();
                }
            }
        }, secs * 20L);
    }

    void shutdown() {
        uploads.shutdown();
    }

    boolean hasClientMod(Player p) {
        return modUsers.contains(p.getUniqueId());
    }

    void open(Player p, String query) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "open");
        o.addProperty("q", query == null ? "" : query);
        send(p, o);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        modUsers.remove(e.getPlayer().getUniqueId());
        uploads.cancel(e.getPlayer().getUniqueId());
    }

    private Installer.Report report(final Player p) {
        return new Installer.Report() {
            @Override public void say(ChatColor color, String msg) {
                status(p, color == ChatColor.RED ? "error" : color == ChatColor.GREEN ? "ok" : "info", msg);
            }
        };
    }

    @Override
    public void onPluginMessageReceived(String channel, final Player player, byte[] message) {
        if (!CHANNEL.equals(channel) || message.length > MAX_IN) return;
        if (!player.hasPermission("pluginhub.admin")) return;

        JsonObject o;
        try {
            o = new JsonParser().parse(new String(message, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String t = str(o, "t");
        if (message.length > MAX_IN_SMALL && !t.equals("up_chunk")) return;

        try {
            if (t.equals("hello")) {
                modUsers.add(player.getUniqueId());
                JsonObject r = new JsonObject();
                r.addProperty("t", "ready");
                r.addProperty("mc", ModrinthClient.mcVersion());
                send(player, r);
                sendPlugins(player);
            } else if (t.equals("list")) {
                sendPlugins(player);
            } else if (t.equals("search")) {
                String sort = str(o, "sort");
                search(player, str(o, "q"), SORTS.contains(sort) ? sort : "relevance");
            } else if (t.equals("install")) {
                String slug = str(o, "slug");
                if (!SLUG.matcher(slug).matches()) return;
                installer.install(player, slug, new Runnable() {
                    @Override public void run() { sendPlugins(player); }
                }, report(player));
            } else if (t.equals("toggle")) {
                Plugin target = Bukkit.getPluginManager().getPlugin(str(o, "name"));
                if (target == null || target == plugin) return;
                boolean enable = o.has("enable") && o.get("enable").getAsBoolean();
                if (enable) Bukkit.getPluginManager().enablePlugin(target);
                else Bukkit.getPluginManager().disablePlugin(target);
                status(player, "ok", target.getName() + (enable ? " turned on." : " turned off."));
                sendPlugins(player);
            } else if (t.equals("up_start")) {
                String err = uploads.start(player, str(o, "name"), o.has("size") ? o.get("size").getAsLong() : -1);
                if (err != null) {
                    status(player, "error", err);
                    upDone(player, false);
                } else {
                    JsonObject r = new JsonObject();
                    r.addProperty("t", "up_ready");
                    send(player, r);
                }
            } else if (t.equals("up_chunk")) {
                String err = uploads.chunk(player, o.get("i").getAsInt(), str(o, "d"));
                if (err != null) {
                    status(player, "error", err);
                    upDone(player, false);
                }
            } else if (t.equals("up_end")) {
                String err = uploads.finish(player, str(o, "sha"), installer, report(player));
                if (err != null) status(player, "error", err);
                upDone(player, err == null);
                sendPlugins(player);
            } else if (t.equals("restart")) {
                if (!player.hasPermission("pluginhub.restart")) {
                    status(player, "error", "You need the pluginhub.restart permission.");
                } else if (!plugin.getConfig().getBoolean("restart.enabled", true)) {
                    status(player, "error", "Restarting from PluginHub is turned off in this server's config.");
                } else {
                    scheduleRestart(player);
                }
            } else if (t.equals("up_abort")) {
                uploads.cancel(player.getUniqueId());
            }
        } catch (RuntimeException e) {
            status(player, "error", "Bad request from client.");
        }
    }

    private void search(final Player player, String q, final String sort) {
        final String query = q.length() > 64 ? q.substring(0, 64) : q;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override public void run() {
                final JsonObject r = new JsonObject();
                try {
                    JsonArray arr = new JsonArray();
                    for (ModrinthClient.Hit h : api.search(query, sort)) {
                        JsonObject j = new JsonObject();
                        j.addProperty("slug", h.slug);
                        j.addProperty("title", h.title);
                        String d = h.description;
                        j.addProperty("desc", d.length() > 120 ? d.substring(0, 119) + "..." : d);
                        j.addProperty("author", h.author);
                        j.addProperty("downloads", h.downloads);
                        j.addProperty("tagged", h.tagged);
                        arr.add(j);
                    }
                    r.addProperty("t", "results");
                    r.add("hits", arr);
                } catch (Exception e) {
                    plugin.getLogger().warning("Modrinth search failed: " + e);
                    r.addProperty("t", "error");
                    r.addProperty("msg", "Modrinth search failed: " + e.getMessage());
                }
                Bukkit.getScheduler().runTask(plugin, new Runnable() {
                    @Override public void run() { send(player, r); }
                });
            }
        });
    }

    private void sendPlugins(Player player) {
        JsonArray arr = new JsonArray();
        for (Plugin pl : Bukkit.getPluginManager().getPlugins()) {
            JsonObject j = new JsonObject();
            j.addProperty("name", pl.getName());
            j.addProperty("version", pl.getDescription().getVersion());
            j.addProperty("enabled", pl.isEnabled());
            j.addProperty("self", pl == plugin);
            arr.add(j);
        }
        JsonArray pend = new JsonArray();
        for (Map.Entry<String, String> e : pending.entrySet()) {
            JsonObject j = new JsonObject();
            j.addProperty("name", e.getKey());
            j.addProperty("reason", e.getValue());
            pend.add(j);
        }
        JsonObject r = new JsonObject();
        r.addProperty("t", "plugins");
        r.add("plugins", arr);
        r.add("pending", pend);
        send(player, r);
    }

    private void status(Player p, String level, String msg) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "status");
        o.addProperty("level", level);
        o.addProperty("msg", msg);
        send(p, o);
    }

    private void upDone(Player p, boolean ok) {
        JsonObject o = new JsonObject();
        o.addProperty("t", "up_done");
        o.addProperty("ok", ok);
        send(p, o);
    }

    private void send(Player p, JsonObject o) {
        if (!p.isOnline()) return;
        byte[] bytes = o.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 30_000) {   // old clients cap server->client plugin messages at 32 KB
            p.sendMessage(ChatColor.RED + "[PluginHub] Response too large.");
            return;
        }
        p.sendPluginMessage(plugin, CHANNEL, bytes);
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
