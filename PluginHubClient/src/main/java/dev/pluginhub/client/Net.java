package dev.pluginhub.client;

import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.nio.charset.StandardCharsets;

/** Raw-bytes payload on "pluginhub:main", matching what Bukkit/Paper plugin messaging sends and expects. */
final class Net {
	static final Identifier CHANNEL = Identifier.fromNamespaceAndPath("pluginhub", "main");

	record Packet(byte[] data) implements CustomPacketPayload {
		static final CustomPacketPayload.Type<Packet> TYPE = new CustomPacketPayload.Type<>(CHANNEL);

		/** Plugin messages carry no length prefix: the payload is simply "the rest of the packet". */
		static final StreamCodec<FriendlyByteBuf, Packet> CODEC = new StreamCodec<>() {
			@Override
			public Packet decode(FriendlyByteBuf buf) {
				byte[] bytes = new byte[buf.readableBytes()];
				buf.readBytes(bytes);
				return new Packet(bytes);
			}

			@Override
			public void encode(FriendlyByteBuf buf, Packet value) {
				buf.writeBytes(value.data);
			}
		};

		@Override
		public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	static void send(JsonObject o) {
		ClientPlayNetworking.send(new Packet(o.toString().getBytes(StandardCharsets.UTF_8)));
	}

	static JsonObject msg(String type) {
		JsonObject o = new JsonObject();
		o.addProperty("t", type);
		return o;
	}

	private Net() {}
}
