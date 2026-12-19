package dev.pluginhub;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Styled chest GUI fallback (used when the player has no client mod).
 * Avoids InventoryView so it works cleanly across versions.
 */
final class Gui implements Listener {
    private static final class ResultsHolder implements InventoryHolder {
        final List<ModrinthClient.Hit> hits;
        Inventory inv;
        ResultsHolder(List<ModrinthClient.Hit> hits) { this.hits = hits; }
        @Override public Inventory getInventory() { return inv; }
    }

    private static final class ConfirmHolder implements InventoryHolder {
        final ModrinthClient.Hit hit;
        Inventory inv;
        ConfirmHolder(ModrinthClient.Hit hit) { this.hit = hit; }
        @Override public Inventory getInventory() { return inv; }
    }

    private final PluginHub plugin;
    private final ModrinthClient api;
    private final Installer installer;

    Gui(PluginHub plugin, ModrinthClient api, Installer installer) {
        this.plugin = plugin;
        this.api = api;
        this.installer = installer;
    }

    void openSearch(final Player player, final String query) {
        Installer.tell(plugin, player, ChatColor.GRAY, "Searching Modrinth for '" + query + "'...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, new Runnable() {
            @Override public void run() {
                try {
                    final List<ModrinthClient.Hit> hits = api.search(query);
                    Bukkit.getScheduler().runTask(plugin, new Runnable() {
                        @Override public void run() {
                            if (!player.isOnline()) return;
                            if (hits.isEmpty()) {
                                player.sendMessage(ChatColor.YELLOW + "[PluginHub] No plugins found for Minecraft " + ModrinthClient.mcVersion() + ".");
                                return;
                            }
                            showResults(player, hits, query);
                        }
                    });
                } catch (Exception e) {
                    Installer.tell(plugin, player, ChatColor.RED, "Search failed: " + e.getMessage());
                }
            }
        });
    }

    private void showResults(Player player, List<ModrinthClient.Hit> hits, String query) {
        ResultsHolder holder = new ResultsHolder(hits);
        Inventory inv = Bukkit.createInventory(holder, 54, title(ChatColor.DARK_GRAY + "▪ " + ChatColor.LIGHT_PURPLE + "PluginHub" + ChatColor.DARK_GRAY + " | " + ChatColor.WHITE + query));
        holder.inv = inv;

        // Sleek bottom navigation bar
        ItemStack filler = item(Material.BLACK_STAINED_GLASS_PANE, " ", new ArrayList<String>());
        for (int i = 45; i < 54; i++) inv.setItem(i, filler);
        inv.setItem(49, item(Material.PAPER, ChatColor.AQUA + "Search Summary", Arrays.asList(
                ChatColor.GRAY + "Query: " + ChatColor.WHITE + query,
                ChatColor.GRAY + "Matches: " + ChatColor.GREEN + Math.min(45, hits.size()) + " plugins",
                ChatColor.GRAY + "MC Version: " + ChatColor.YELLOW + ModrinthClient.mcVersion()
        )));

        for (int i = 0; i < Math.min(45, hits.size()); i++) {
            ModrinthClient.Hit h = hits.get(i);
            inv.setItem(i, item(Material.ENCHANTED_BOOK, ChatColor.LIGHT_PURPLE + h.title, Arrays.asList(
                    ChatColor.DARK_GRAY + "────────────────────────",
                    ChatColor.GRAY + "Author: " + ChatColor.WHITE + h.author,
                    ChatColor.GRAY + "Downloads: " + ChatColor.AQUA + h.downloads,
                    "",
                    ChatColor.WHITE + shorten(h.description, 46),
                    "",
                    ChatColor.GREEN + "▸ Click to install",
                    ChatColor.DARK_GRAY + "────────────────────────"
            )));
        }
        player.openInventory(inv);
    }

    private void showConfirm(Player player, ModrinthClient.Hit hit) {
        ConfirmHolder holder = new ConfirmHolder(hit);
        Inventory inv = Bukkit.createInventory(holder, 27, title(ChatColor.DARK_RED + "Install " + shorten(hit.title, 18) + "?"));
        holder.inv = inv;

        ItemStack border = item(Material.GRAY_STAINED_GLASS_PANE, " ", new ArrayList<String>());
        for (int i = 0; i < 27; i++) inv.setItem(i, border);

        inv.setItem(11, item(Material.LIME_CONCRETE, ChatColor.GREEN + "✔ Confirm Install", Arrays.asList(
                ChatColor.GRAY + "Downloads from Modrinth,",
                ChatColor.GRAY + "verifies checksum, and loads",
                ChatColor.GRAY + "into the running server."
        )));

        inv.setItem(13, item(Material.ENCHANTED_BOOK, ChatColor.LIGHT_PURPLE + hit.title, Arrays.asList(
                ChatColor.GRAY + "by " + ChatColor.WHITE + hit.author,
                ChatColor.WHITE + shorten(hit.description, 46),
                "",
                ChatColor.RED + "⚠ Plugins have full server access.",
                ChatColor.RED + "Only install trusted projects."
        )));

        inv.setItem(15, item(Material.RED_CONCRETE, ChatColor.RED + "✖ Cancel", Arrays.asList(
                ChatColor.GRAY + "Close this menu without",
                ChatColor.GRAY + "making any changes."
        )));

        player.openInventory(inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getInventory();
        InventoryHolder holder = top.getHolder();
        if (!(holder instanceof ResultsHolder) && !(holder instanceof ConfirmHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player)) return;
        Player player = (Player) e.getWhoClicked();
        if (!player.hasPermission("pluginhub.admin")) {
            player.closeInventory();
            return;
        }
        if (e.getClickedInventory() != top) return;
        int slot = e.getSlot();
        if (holder instanceof ResultsHolder) {
            ResultsHolder rh = (ResultsHolder) holder;
            if (slot >= 0 && slot < Math.min(45, rh.hits.size())) {
                showConfirm(player, rh.hits.get(slot));
            }
        } else {
            ConfirmHolder ch = (ConfirmHolder) holder;
            if (slot == 11) {
                player.closeInventory();
                installer.install(player, ch.hit.slug);
            } else if (slot == 15) {
                player.closeInventory();
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder holder = e.getInventory().getHolder();
        if (holder instanceof ResultsHolder || holder instanceof ConfirmHolder) e.setCancelled(true);
    }

    private static String title(String s) {
        return s.length() <= 32 ? s : s.substring(0, 32);
    }

    private static ItemStack item(Material mat, String name, List<String> lore) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "...";
    }
}
