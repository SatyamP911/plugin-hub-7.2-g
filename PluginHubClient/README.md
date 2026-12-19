# PluginHub Client (Fabric, Minecraft 26.3)

Companion client mod for the PluginHub server plugin. When an op with this mod runs `/ph`, the server
opens this screen instead of the chest GUI: sidebar, live search box, scrolling rows, Install / Turn on-off buttons.

Needs: Fabric Loader 0.20.1+, Fabric API 0.169.0+26.3, Java 25 (what 26.x ships with), and the PluginHub
plugin on the server.

Build: `./gradlew build` (Java 25). Jar: `build/libs/pluginhub-client-0.5.0.jar`.

Protocol: JSON over the plugin channel `pluginhub:main`. The server checks `pluginhub.admin` on every message, so a
modified client can't do more than an op already can. Installs still go through the server's host allow-list and
checksum verification. Independent of Hotwire: no Hotwire code or textures.
