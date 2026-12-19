# Getting the jars

1. Create a new GitHub repo and upload everything in this folder, including the hidden `.github` folder.
2. Open the repo's **Actions** tab, then the latest "Build jars" run (about 3-5 minutes).
3. Download the artifacts at the bottom:
   - `PluginHub-server-plugin`      -> your server's `plugins/` folder (Spigot/Paper/Purpur, 1.13 up to 26.3)
   - `PluginHub-client-mod-26.3`    -> your Minecraft `mods/` folder (Fabric Loader 0.20.1+, Fabric API 0.169.0+26.3, Java 25)

If a job fails, open it, copy the red error lines and send them to me.

Local builds: plugin `mvn -f PluginHub/pom.xml package` (JDK 21+); client `cd PluginHubClient && ./gradlew build` (JDK 25).
