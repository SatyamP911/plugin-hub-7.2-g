package dev.pluginhub.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;

public final class PluginHubClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		PayloadTypeRegistry.clientboundPlay().register(Net.Packet.TYPE, Net.Packet.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Net.Packet.TYPE, Net.Packet.CODEC);

		// Tell the server's PluginHub plugin we exist. It only answers to ops.
		ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
			HubState.reset();
			Net.send(Net.msg("hello"));
		});
		ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> HubState.reset());

		// Uploads send one chunk per tick, even if the screen is closed meanwhile.
		ClientTickEvents.END_CLIENT_TICK.register(client -> Uploader.tick());

		// Handlers run on the render thread, so touching the UI directly is safe.
		ClientPlayNetworking.registerGlobalReceiver(Net.Packet.TYPE, (payload, context) -> {
			JsonObject o;
			try {
				o = JsonParser.parseString(new String(payload.data(), StandardCharsets.UTF_8)).getAsJsonObject();
			} catch (Exception e) {
				return;
			}
			handle(context.client(), o);
		});
	}

	private static void handle(Minecraft mc, JsonObject o) {
		String t = o.has("t") ? o.get("t").getAsString() : "";
		if (t.equals("open")) {
			String q = o.has("q") ? o.get("q").getAsString() : "";
			mc.gui.setScreen(new HubScreen(q));
			return;
		}
		HubState.apply(o);
	}
}
