package dev.pluginhub.client;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;

import java.lang.reflect.Method;
import java.nio.file.Path;

/**
 * Opens the operating system's "choose a file" dialog via LWJGL's tinyfd, which ships with Minecraft.
 * It is looked up by reflection so that, if a Minecraft version ever drops it, the mod still loads and the
 * Add-from-PC button falls back to "drag a .jar into the window".
 */
final class FilePicker {
	/** Result of a pick: path chosen, cancelled (path == null), or dialog unavailable. */
	record Result(Path path, boolean unavailable) {}

	static Result pickJar() {
		try {
			Class<?> c = Class.forName("org.lwjgl.util.tinyfd.TinyFileDialogs");
			Method m = c.getMethod("tinyfd_openFileDialog",
					CharSequence.class, CharSequence.class, PointerBuffer.class, CharSequence.class, boolean.class);
			try (MemoryStack stack = MemoryStack.stackPush()) {
				PointerBuffer filters = stack.mallocPointer(1);
				filters.put(stack.UTF8("*.jar")).flip();
				Object r = m.invoke(null, "Choose a server plugin (.jar)", "", filters, "Plugin jars (*.jar)", false);
				return new Result(r == null ? null : Path.of((String) r), false);
			}
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			return new Result(null, true);
		}
	}

	private FilePicker() {}
}
