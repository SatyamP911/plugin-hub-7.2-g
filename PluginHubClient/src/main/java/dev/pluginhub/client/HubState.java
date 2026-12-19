package dev.pluginhub.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Latest data received from the server, kept between screen opens. */
final class HubState {
    record Hit(String slug, String title, String desc, String author, long downloads, boolean tagged) {}
    record Plug(String name, String version, boolean enabled, boolean self) {}
    record Pending(String name, String reason) {}

    static List<Hit> hits = new ArrayList<>();
    static List<Plug> plugins = new ArrayList<>();
    static List<Pending> pending = new ArrayList<>();

    // Plugins that need a server restart; popup controls the "restart needed" modal.
    static boolean popup = false;
    static String error = "";
    static boolean searching = false;
    static String statusMsg = "";
    static String statusLevel = "info"; // info | ok | error
    static long statusAt = 0;
    static String mc = "";

    // Optional UI appearance preferences kept across screen opens.
    static int themeIdx = 0;
    static boolean compactMode = false;
    static boolean accentBorders = true;
    static boolean showBadges = true;

    static void reset() {
        hits = new ArrayList<>();
        plugins = new ArrayList<>();
        pending = new ArrayList<>();
        popup = false;
        error = "";
        searching = false;
        statusMsg = "";
        statusLevel = "info";
        statusAt = 0;
        mc = "";
        Uploader.reset();
    }

    static void setStatus(String level, String msg) {
        statusLevel = level;
        statusMsg = msg;
        statusAt = System.currentTimeMillis();
    }

    private static boolean hasPending(String name) {
        for (Pending p : pending) {
            if (p.name().equals(name)) return true;
        }
        return false;
    }

    static void apply(JsonObject o) {
        String t = o.has("t") ? o.get("t").getAsString() : "";
        switch (t) {
            case "ready" -> mc = o.has("mc") ? o.get("mc").getAsString() : "";
            case "results" -> {
                List<Hit> next = new ArrayList<>();
                JsonArray arr = o.has("hits") && o.get("hits").isJsonArray() ? o.getAsJsonArray("hits") : new JsonArray();
                for (JsonElement e : arr) {
                    JsonObject h = e.getAsJsonObject();
                    next.add(new Hit(
                            str(h, "slug"),
                            str(h, "title"),
                            str(h, "desc"),
                            str(h, "author"),
                            h.has("downloads") ? h.get("downloads").getAsLong() : 0L,
                            !h.has("tagged") || h.get("tagged").getAsBoolean()
                    ));
                }
                hits = next;
                searching = false;
                error = "";
            }
            case "plugins" -> {
                List<Plug> next = new ArrayList<>();
                JsonArray arr = o.has("plugins") && o.get("plugins").isJsonArray() ? o.getAsJsonArray("plugins") : new JsonArray();
                for (JsonElement e : arr) {
                    JsonObject p = e.getAsJsonObject();
                    next.add(new Plug(
                            str(p, "name"),
                            str(p, "version"),
                            p.has("enabled") && p.get("enabled").getAsBoolean(),
                            p.has("self") && p.get("self").getAsBoolean()
                    ));
                }
                plugins = next;

                if (o.has("pending") && o.get("pending").isJsonArray()) {
                    List<Pending> np = new ArrayList<>();
                    boolean fresh = false;
                    for (JsonElement e : o.getAsJsonArray("pending")) {
                        JsonObject p = e.getAsJsonObject();
                        String name = str(p, "name");
                        if (!hasPending(name)) fresh = true;
                        np.add(new Pending(name, str(p, "reason")));
                    }
                    pending = np;
                    if (fresh) popup = true;
                }
            }
            case "restart_needed", "restart needed" -> {
                String name = str(o, "name");
                if (!hasPending(name)) {
                    pending.add(new Pending(name, str(o, "reason")));
                }
                popup = true;
            }
            case "restarting" -> setStatus("info", "The server is restarting. You will be disconnected in a moment.");
            case "error" -> {
                error = str(o, "msg");
                searching = false;
            }
            case "status" -> {
                String level = o.has("level") ? o.get("level").getAsString() : "info";
                setStatus(level, str(o, "msg"));
                if ("error".equals(level)) Uploader.reset();
            }
            case "up_ready" -> Uploader.onReady();
            case "up_done", "up done" -> Uploader.onDone();
            default -> { }
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    private HubState() {}
}
