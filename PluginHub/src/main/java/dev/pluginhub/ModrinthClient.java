package dev.pluginhub;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Bukkit;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Modrinth v2 API wrapper (Java 8, no extra libraries). Blocking: call off the main thread. */
final class ModrinthClient {
    private static final String BASE = "https://api.modrinth.com/v2";

    static final class Hit {
        final String slug, title, description, author;
        final long downloads;
        /** true = the project lists this server's Minecraft version; false = loader matches but version isn't tagged. */
        final boolean tagged;
        Hit(String slug, String title, String description, String author, long downloads, boolean tagged) {
            this.slug = slug; this.title = title; this.description = description;
            this.author = author; this.downloads = downloads; this.tagged = tagged;
        }
    }

    static final class Project {
        final String id, slug, title;
        Project(String id, String slug, String title) { this.id = id; this.slug = slug; this.title = title; }
    }

    static final class Release {
        final String version, filename, url, sha512;
        final List<String> requiredDeps;
        /** true = newest build for the loader, but not tagged for this Minecraft version. */
        final boolean untagged;
        Release(String version, String filename, String url, String sha512, List<String> requiredDeps, boolean untagged) {
            this.version = version; this.filename = filename; this.url = url;
            this.sha512 = sha512; this.requiredDeps = requiredDeps; this.untagged = untagged;
        }
    }

    private final PluginHub plugin;

    ModrinthClient(PluginHub plugin) {
        this.plugin = plugin;
    }

    /** "1.21.1-R0.1-SNAPSHOT" -> "1.21.1". Works on Spigot and Paper, old and new. */
    static String mcVersion() {
        return Bukkit.getBukkitVersion().split("-")[0];
    }

    String userAgent() {
        return "PluginHub/" + plugin.getDescription().getVersion() + " (Minecraft server plugin)";
    }

    HttpURLConnection open(String url, int readTimeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestProperty("User-Agent", userAgent());
        c.setConnectTimeout(10_000);
        c.setReadTimeout(readTimeoutMs);
        c.setInstanceFollowRedirects(true);
        return c;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private JsonElement get(String path) throws IOException {
        HttpURLConnection c = open(BASE + path, 20_000);
        int code = c.getResponseCode();
        if (code == 404) throw new IOException("Not found on Modrinth.");
        if (code != 200) throw new IOException("Modrinth returned HTTP " + code);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return new JsonParser().parse(new String(out.toByteArray(), StandardCharsets.UTF_8));
    }

    private List<String> loaders() {
        return plugin.getConfig().getStringList("loaders");
    }

    private String loadersJson() {
        List<String> l = loaders();
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < l.size(); i++) sb.append(i > 0 ? "," : "").append('"').append(l.get(i)).append('"');
        return sb.append(']').toString();
    }

    List<Hit> search(String query) throws IOException {
        return search(query, "relevance");
    }

    /**
     * sort: relevance | downloads | follows | newest | updated.
     * Plugins tagged for this exact Minecraft version come first; if there are few, plugins that match the loader but
     * aren't tagged for this version yet are appended (marked tagged=false).
     */
    List<Hit> search(String query, String sort) throws IOException {
        int limit = Math.min(45, plugin.getConfig().getInt("search-limit", 45));
        List<Hit> out = searchOnce(query, sort, true, limit);
        if (out.size() >= limit || !plugin.getConfig().getBoolean("allow-untagged-releases", true)) return out;
        try {
            Set<String> seen = new HashSet<>();
            for (Hit h : out) seen.add(h.slug);
            for (Hit h : searchOnce(query, sort, false, limit)) {
                if (out.size() >= limit) break;
                if (seen.add(h.slug)) out.add(h);
            }
        } catch (IOException e) {
            if (out.isEmpty()) throw e;
        }
        return out;
    }

    private List<Hit> searchOnce(String query, String sort, boolean versionFacet, int limit) throws IOException {
        StringBuilder loaderFacet = new StringBuilder();
        for (String l : loaders()) {
            if (loaderFacet.length() > 0) loaderFacet.append(',');
            loaderFacet.append("\"categories:").append(l).append('"');
        }
        String facets = "[[\"project_type:plugin\"],[" + loaderFacet + "]"
                + (versionFacet ? ",[\"versions:" + mcVersion() + "\"]" : "") + "]";
        JsonObject root = get("/search?query=" + enc(query) + "&limit=" + limit
                + "&index=" + enc(sort) + "&facets=" + enc(facets)).getAsJsonObject();
        List<Hit> out = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray("hits")) {
            JsonObject h = e.getAsJsonObject();
            out.add(new Hit(
                    h.get("slug").getAsString(),
                    h.get("title").getAsString(),
                    h.has("description") ? h.get("description").getAsString() : "",
                    h.has("author") ? h.get("author").getAsString() : "?",
                    h.has("downloads") ? h.get("downloads").getAsLong() : 0,
                    versionFacet));
        }
        return out;
    }

    Project project(String idOrSlug) throws IOException {
        JsonObject p = get("/project/" + enc(idOrSlug)).getAsJsonObject();
        return new Project(p.get("id").getAsString(), p.get("slug").getAsString(), p.get("title").getAsString());
    }

    /** Newest release for this Minecraft version; failing that (if allowed) newest for the loader; else null. */
    Release latestRelease(String projectId) throws IOException {
        Release r = fetchRelease(projectId, true);
        if (r == null && plugin.getConfig().getBoolean("allow-untagged-releases", true)) {
            r = fetchRelease(projectId, false);
        }
        return r;
    }

    private Release fetchRelease(String projectId, boolean strict) throws IOException {
        String path = "/project/" + enc(projectId) + "/version?loaders=" + enc(loadersJson())
                + (strict ? "&game_versions=" + enc("[\"" + mcVersion() + "\"]") : "");
        JsonArray versions = get(path).getAsJsonArray();
        if (versions.size() == 0) return null;

        JsonObject chosen = versions.get(0).getAsJsonObject();
        for (JsonElement e : versions) {
            JsonObject v = e.getAsJsonObject();
            if ("release".equals(v.get("version_type").getAsString())) {
                chosen = v;
                break;
            }
        }

        JsonArray files = chosen.getAsJsonArray("files");
        if (files.size() == 0) return null;
        JsonObject file = files.get(0).getAsJsonObject();
        for (JsonElement e : files) {
            JsonObject f = e.getAsJsonObject();
            if (f.has("primary") && f.get("primary").getAsBoolean()) {
                file = f;
                break;
            }
        }

        List<String> deps = new ArrayList<>();
        for (JsonElement e : chosen.getAsJsonArray("dependencies")) {
            JsonObject d = e.getAsJsonObject();
            if ("required".equals(d.get("dependency_type").getAsString())
                    && d.has("project_id") && !d.get("project_id").isJsonNull()) {
                deps.add(d.get("project_id").getAsString());
            }
        }

        return new Release(
                chosen.get("version_number").getAsString(),
                file.get("filename").getAsString(),
                file.get("url").getAsString(),
                file.getAsJsonObject("hashes").get("sha512").getAsString(),
                deps,
                !strict);
    }
}
