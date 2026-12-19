package dev.pluginhub.client;

import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;

/** Sends a jar from this PC to the server in small chunks (one per tick) over the plugin channel. */
final class Uploader {
	private enum State { IDLE, WAIT_READY, SENDING, WAIT_DONE }

	private static final int CHUNK = 20 * 1024;              // 20 KiB raw -> ~27 KB base64, under the 32 KB packet cap
	private static final long MAX_SIZE = 64L * 1024 * 1024;  // client-side sanity limit; the server enforces its own

	private static State state = State.IDLE;
	private static byte[] data;
	private static String name = "";
	private static String sha = "";
	private static int offset;
	private static int idx;

	static boolean active() {
		return state != State.IDLE;
	}

	static String name() {
		return name;
	}

	static int percent() {
		return data == null || data.length == 0 ? 0 : (int) (100L * offset / data.length);
	}

	static void begin(Path file) throws IOException {
		if (active()) throw new IOException("An upload is already running.");
		String n = file.getFileName().toString();
		if (!n.toLowerCase(Locale.ROOT).endsWith(".jar")) throw new IOException("Only .jar files can be uploaded.");
		long size = Files.size(file);
		if (size <= 0 || size > MAX_SIZE) throw new IOException("That file is empty or bigger than 64 MB.");

		byte[] bytes = Files.readAllBytes(file);
		try {
			StringBuilder sb = new StringBuilder();
			for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) sb.append(String.format("%02x", b));
			sha = sb.toString();
		} catch (Exception e) {
			throw new IOException("Could not hash the file.");
		}
		data = bytes;
		name = n;
		offset = 0;
		idx = 0;
		state = State.WAIT_READY;

		JsonObject o = Net.msg("up_start");
		o.addProperty("name", n);
		o.addProperty("size", bytes.length);
		Net.send(o);
		HubState.setStatus("info", "Asking the server to accept " + n + "...");
	}

	static void onReady() {
		if (state == State.WAIT_READY) state = State.SENDING;
	}

	/** Called every client tick (also while the screen is closed). */
	static void tick() {
		if (state != State.SENDING) return;
		try {
			int len = Math.min(CHUNK, data.length - offset);
			JsonObject o = Net.msg("up_chunk");
			o.addProperty("i", idx);
			o.addProperty("d", Base64.getEncoder().encodeToString(Arrays.copyOfRange(data, offset, offset + len)));
			Net.send(o);
			offset += len;
			idx++;
			if (offset >= data.length) {
				JsonObject end = Net.msg("up_end");
				end.addProperty("sha", sha);
				Net.send(end);
				state = State.WAIT_DONE;
			}
		} catch (RuntimeException e) {   // e.g. we left the server mid-upload
			reset();
		}
	}

	static void onDone() {
		reset();
	}

	static void reset() {
		state = State.IDLE;
		data = null;
		offset = 0;
		idx = 0;
	}

	private Uploader() {}
}
