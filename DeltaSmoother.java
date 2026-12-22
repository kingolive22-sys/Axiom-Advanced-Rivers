package ax.ax.river.erosion;

import java.util.stream.IntStream;

/**
 * Smooths the carve delta (carved height minus original height) over dry floodplain and valley cells.
 * The raw cross-section is evaluated from the nearest channel, so where the nearest channel switches
 * (the medial axis of a bend, or between a main channel and an island arm) the surface can jump by the
 * difference in water level. Blurring the delta, not the terrain, removes those seams while keeping the
 * natural relief and the crisp channel and bank edges.
 */
public final class DeltaSmoother {
	private DeltaSmoother() {}

	private static final int LOCKED = Grid.WET | Grid.SILL | Grid.SEAL | Grid.BAR | Grid.LAKE | Grid.NOEDIT;
	private static final int SMOOTH = Grid.VALLEY | Grid.FLOOD;

	/** After erosion: scale each cell's erosion change by its fall-off weight, so nothing outside the corridor changes. */
	public static void confine(Grid g) {
		for (int t = 0; t < g.h.length; t++) {
			if (g.h[t] == null) continue;
			for (int k = 0; k < Grid.TS * Grid.TS; k++) {
				float hc = g.h[t][k];
				if (Float.isNaN(hc) || (g.flag[t][k] & LOCKED) != 0) continue;
				g.h[t][k] = g.base[t][k] + (hc - g.base[t][k]) * g.fall[t][k];
			}
		}
	}

	public static void run(Grid g, int passes) {
		int nt = g.h.length;
		for (int pass = 0; pass < passes; pass++) {
			final float[][] next = new float[nt][];
			IntStream.range(0, nt).parallel().forEach(t -> {
				if (g.h[t] == null) return;
				next[t] = new float[Grid.TS * Grid.TS];
				int tx = g.tx0 + t % g.ntx, tz = g.tz0 + t / g.ntx;
				for (int k = 0; k < Grid.TS * Grid.TS; k++) {
					int f = g.flag[t][k];
					float hc = g.h[t][k];
					next[t][k] = hc;
					if (Float.isNaN(hc) || (f & LOCKED) != 0 || (f & SMOOTH) == 0) continue;
					int x = (tx << Grid.SH) + (k & Grid.MASK), z = (tz << Grid.SH) + (k >> Grid.SH);
					double sum = 0, ws = 0;
					for (int dz = -3; dz <= 3; dz++) {
						for (int dx = -3; dx <= 3; dx++) {
							int nx = x + dx, nz = z + dz;
							float hn = g.h(nx, nz);
							if (Float.isNaN(hn) || (g.flag(nx, nz) & LOCKED) != 0) continue;
							double w = 1.0 / (1 + 0.25 * (dx * dx + dz * dz));
							sum += w * (hn - g.orig(nx, nz));
							ws += w;
						}
					}
					if (ws > 0) next[t][k] = (float) (g.orig[t][k] + sum / ws);
				}
			});
			for (int t = 0; t < nt; t++) {
				if (next[t] != null) System.arraycopy(next[t], 0, g.h[t], 0, next[t].length);
			}
		}
		for (int t = 0; t < nt; t++) if (g.h[t] != null) System.arraycopy(g.h[t], 0, g.base[t], 0, g.h[t].length);
	}
}
