# PluginHub

In-game plugin browser and live installer for Spigot / Paper / Purpur and other forks, Minecraft 1.13 through the latest. Searches Modrinth, downloads the jar,
verifies its SHA-512 checksum, and loads it into the running server without a restart.

## Build
    mvn package
The jar is `target/PluginHub-0.3.0.jar`. Drop it in `plugins/` and start the server once.

## Commands (permission `pluginhub.admin`, default op; alias `/ph`)
| Command | What it does |
|---|---|
| `/ph` or `/ph search <query>` | Opens the GUI. Click a plugin, then confirm. |
| `/ph install <slug>` | Installs by Modrinth slug (works from console too). |
| `/ph list` | Lists loaded plugins. |
| `/ph enable\|disable\|reload <name>` | Toggle a loaded plugin. `reload` runs onDisable then onEnable only. |

## Safety built in
- Ops only, with a confirm screen before every install.
- Downloads only over HTTPS from hosts in `allowed-hosts` (default: cdn.modrinth.com).
- SHA-512 must match what Modrinth published, otherwise the file is discarded.
- File names are validated and existing jars are never overwritten.
- Required dependencies are installed first (depth-limited).
- Still: a plugin has full access to your server. Only install ones you trust.

## Known limits
- Not every plugin supports live loading. Ones using `paper-plugin.yml`, or that hook deeply into
  other plugins, may only load after a restart. PluginHub tells you when that happens.
- Updating or removing an already-loaded jar live isn't supported (the jar stays locked / classes stay loaded).
- Non-Modrinth dependencies (e.g. Vault from other sources) must be installed manually.
