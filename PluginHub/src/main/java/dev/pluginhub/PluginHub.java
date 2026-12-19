package dev.pluginhub;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class PluginHub extends JavaPlugin implements CommandExecutor, TabCompleter {

    private Installer installer;
    private Gui gui;
    private ClientBridge bridge;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        ModrinthClient api = new ModrinthClient(this);
        installer = new Installer(this, api);
        gui = new Gui(this, api, installer);
        getServer().getPluginManager().registerEvents(gui, this);
        bridge = new ClientBridge(this, api, installer);
        getServer().getMessenger().registerIncomingPluginChannel(this, ClientBridge.CHANNEL, bridge);
        getServer().getMessenger().registerOutgoingPluginChannel(this, ClientBridge.CHANNEL);
        getServer().getPluginManager().registerEvents(bridge, this);
        PluginCommand cmd = getCommand("pluginhub");
        if (cmd != null) {
            cmd.setExecutor(this);
            cmd.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        if (bridge != null) bridge.shutdown();
    }

    private void say(CommandSender to, ChatColor color, String msg) {
        to.sendMessage(color + "[PluginHub] " + msg);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("pluginhub.admin")) {
            say(sender, ChatColor.RED, "You don't have permission.");
            return true;
        }
        PluginManager pm = Bukkit.getPluginManager();
        String sub = args.length == 0 ? "gui" : args[0].toLowerCase();
        String rest = args.length > 1 ? join(Arrays.copyOfRange(args, 1, args.length)) : "";

        if (sub.equals("gui") || sub.equals("search")) {
            if (!(sender instanceof Player)) {
                say(sender, ChatColor.RED, "The GUI is in-game only. From console use: install <slug>");
                return true;
            }
            Player p = (Player) sender;
            if (bridge.hasClientMod(p)) {
                bridge.open(p, rest);   // companion client mod is installed: use its screen
            } else {
                gui.openSearch(p, rest);
            }
        } else if (sub.equals("install")) {
            if (rest.trim().isEmpty()) {
                say(sender, ChatColor.RED, "Usage: /ph install <modrinth-slug>");
                return true;
            }
            installer.install(sender, rest.trim());
        } else if (sub.equals("list")) {
            for (Plugin pl : pm.getPlugins()) {
                say(sender, pl.isEnabled() ? ChatColor.GREEN : ChatColor.RED,
                        pl.getName() + " v" + pl.getDescription().getVersion()
                                + (pl.isEnabled() ? "" : " (disabled)"));
            }
        } else if (sub.equals("enable") || sub.equals("disable") || sub.equals("reload")) {
            Plugin target = pm.getPlugin(rest.trim());
            if (target == null) {
                say(sender, ChatColor.RED, "No such plugin: " + rest);
                return true;
            }
            if (target == this) {
                say(sender, ChatColor.RED, "PluginHub won't modify itself.");
                return true;
            }
            if (sub.equals("disable")) {
                pm.disablePlugin(target);
                say(sender, ChatColor.YELLOW, target.getName() + " disabled until the next restart.");
            } else {
                if (sub.equals("reload")) pm.disablePlugin(target);
                pm.enablePlugin(target);
                say(sender, ChatColor.GREEN, target.getName() + (sub.equals("reload")
                        ? " restarted (onDisable then onEnable; the jar is not re-read)." : " enabled."));
            }
        } else {
            say(sender, ChatColor.RED,
                    "Usage: /ph [search <query>|install <slug>|list|enable <name>|disable <name>|reload <name>]");
        }
        return true;
    }

    private static String join(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (String s : parts) sb.append(sb.length() > 0 ? " " : "").append(s);
        return sb.toString();
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!sender.hasPermission("pluginhub.admin")) return out;
        if (args.length == 1) {
            for (String s : Arrays.asList("search", "install", "list", "enable", "disable", "reload"))
                if (s.startsWith(args[0].toLowerCase())) out.add(s);
        } else if (args.length == 2 && Arrays.asList("enable", "disable", "reload").contains(args[0].toLowerCase())) {
            for (Plugin pl : Bukkit.getPluginManager().getPlugins())
                if (pl.getName().toLowerCase().startsWith(args[1].toLowerCase())) out.add(pl.getName());
        }
        return out;
    }
}
