package ax.ax.client.tool;

import ax.ax.river.core.RiverParams;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Persists the last used river settings in config/ax-river.properties. */
final class ToolConfig {
	private ToolConfig() {}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("ax-river.properties");
	}

	static void load(RiverParams p) {
		Path f = file();
		if (!Files.exists(f)) return;
		Properties props = new Properties();
		try (Reader r = Files.newBufferedReader(f)) {
			props.load(r);
		} catch (IOException e) {
			return;
		}
		for (Field fld : RiverParams.class.getFields()) {
			if (Modifier.isStatic(fld.getModifiers())) continue;
			String v = props.getProperty(fld.getName());
			if (v == null) continue;
			try {
				Class<?> t = fld.getType();
				if (t == float.class) fld.setFloat(p, Float.parseFloat(v));
				else if (t == int.class) fld.setInt(p, Integer.parseInt(v));
				else if (t == long.class) fld.setLong(p, Long.parseLong(v));
				else if (t == boolean.class) fld.setBoolean(p, Boolean.parseBoolean(v));
				else if (t.isEnum()) fld.set(p, enumValue(t, v));
			} catch (Exception ignored) {
				// keep the default for any value that no longer parses
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static <E extends Enum<E>> E enumValue(Class<?> type, String name) {
		return Enum.valueOf((Class<E>) type, name);
	}

	static void save(RiverParams p) {
		Properties props = new Properties();
		for (Field fld : RiverParams.class.getFields()) {
			if (Modifier.isStatic(fld.getModifiers())) continue;
			try {
				props.setProperty(fld.getName(), String.valueOf(fld.get(p)));
			} catch (IllegalAccessException ignored) {
				// public fields only
			}
		}
		try (Writer w = Files.newBufferedWriter(file())) {
			props.store(w, "Ax River tool settings");
		} catch (IOException ignored) {
			// not fatal
		}
	}
}
