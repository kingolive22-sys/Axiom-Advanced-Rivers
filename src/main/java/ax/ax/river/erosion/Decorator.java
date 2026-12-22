package ax.ax.river.erosion;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.core.RiverParams.BedStyle;
import ax.ax.river.terrain.ColumnStore;

import java.util.HashSet;
import java.util.List;

/**
 * Dresses the finished banks: reeds at the waterline, grass and ferns behind them, mossy rocks, fallen logs, and
 * water plants in calm water. Purely a list of extra blocks; it never changes the terrain itself. The Minecraft
 * layer drops plants whose soil turns out to be unsuitable.
 */
public final class Decorator {
	private Decorator() {}

	public static final int REED = 1, GRASS = 2, FERN = 3, ROCK = 4, LOG_X = 5, LOG_Z = 6, SEAGRASS = 7, LILY = 8;

	/** How far from the water plants are placed. */
	private static final int RANGE = 5;

	/** Plants and bushes up to this tall move with the ground instead of being cleared. */
	public static final int PLANT_HEIGHT = 3;

	private static final int[] DX = { 1, -1, 0, 0 }, DZ = { 0, 0, 1, -1 };

	public static void run(Grid g, ColumnStore store, RiverParams p, List<int[]> out) {
		Noise noise = new Noise(Rng.sub(p.seed, 61));
		long salt = Rng.sub(p.seed, 62);
		boolean rocky = p.bedStyle == BedStyle.ROCK || p.bedStyle == BedStyle.GRAVEL;
		double amount = p.decoration;
		HashSet<Long> taken = new HashSet<>();
		Finisher.forEach(g, (x, z, t, k) -> {
			Rng rng = new Rng(salt ^ ColumnStore.key(x, z));
			double roll = rng.nextDouble();
			double patch = Mth2.smoothstep(-0.25, 0.45, noise.n2(x * 0.09, z * 0.09)); // plants grow in groups
			if (g.wet(x, z)) {
				int w = g.w(x, z), depth = w - top(g, store, x, z);
				if (!calm(g, x, z)) return;
				if (depth >= 2 && roll < 0.22 * amount * patch) out.add(new int[] { x, w - depth + 1, z, SEAGRASS });
				else if ((g.flag(x, z) & Grid.LAKE) == 0 && roll > 1 - 0.10 * amount * patch && nextToLand(g, x, z)) out.add(new int[] { x, w + 1, z, LILY });
				return;
			}
			if (!open(g, store, x, z)) return;
			double dist = waterDistance(g, x, z);
			if (dist > RANGE) return;
			int y = top(g, store, x, z) + 1;
			if (dist <= 1 && level(g, x, z, y - 1)) {
				if (roll < (rocky ? 0.15 : 0.6) * amount * patch) {
					int tall = 1 + rng.nextInt(3);
					for (int q = 0; q < tall; q++) add(out, taken, x, y + q, z, REED);
					return;
				}
			}
			if (roll > 1 - 0.0035 * amount) {
				log(g, store, x, y, z, rng, out, taken);
			} else if (roll > 1 - (rocky ? 0.035 : 0.012) * amount) {
				add(out, taken, x, y, z, ROCK);
				for (int d = 0; d < 4; d++) {
					int nx = x + DX[d], nz = z + DZ[d];
					if (rng.nextDouble() < 0.4 && !g.wet(nx, nz) && open(g, store, nx, nz) && top(g, store, nx, nz) + 1 == y) add(out, taken, nx, y, nz, ROCK);
				}
			} else if (dist > 1 && roll < 0.45 * amount * patch) {
				add(out, taken, x, y, z, roll < 0.08 * amount * patch ? FERN : GRASS);
			}
		});
	}

	private static void add(List<int[]> out, HashSet<Long> taken, int x, int y, int z, int code) {
		if (taken.add(ColumnStore.key(x, z) * 31 + y)) out.add(new int[] { x, y, z, code });
	}

	private static void log(Grid g, ColumnStore store, int x, int y, int z, Rng rng, List<int[]> out, HashSet<Long> taken) {
		boolean alongX = rng.nextDouble() < 0.5;
		int len = 3 + rng.nextInt(3);
		for (int q = 0; q < len; q++) {
			int nx = alongX ? x + q : x, nz = alongX ? z : z + q;
			if (g.wet(nx, nz) || !open(g, store, nx, nz) || top(g, store, nx, nz) + 1 != y) return;
			if (taken.contains(ColumnStore.key(nx, nz) * 31 + y)) return;
		}
		for (int q = 0; q < len; q++) add(out, taken, alongX ? x + q : x, y, alongX ? z : z + q, alongX ? LOG_X : LOG_Z);
	}

	/** Top solid block of the finished terrain. */
	private static int top(Grid g, ColumnStore store, int x, int z) {
		if ((g.flag(x, z) & Grid.EDITED) == 0) return store.ground(x, z);
		return g.wet(x, z) ? Math.min((int) Math.floor(g.h(x, z)), g.w(x, z) - 1) : Math.round(g.h(x, z));
	}

	/** Dry ground with nothing standing on it. Edited columns were cleared, except that low plants are put back. */
	private static boolean open(Grid g, ColumnStore store, int x, int z) {
		if (!g.editable(x, z) || store.water(x, z) != ColumnStore.INVALID) return false;
		int tall = store.top(x, z) - store.ground(x, z);
		return tall <= 0 || ((g.flag(x, z) & Grid.EDITED) != 0 && tall > PLANT_HEIGHT);
	}

	private static double waterDistance(Grid g, int x, int z) {
		double best = Double.MAX_VALUE;
		for (int dz = -RANGE; dz <= RANGE; dz++) {
			for (int dx = -RANGE; dx <= RANGE; dx++) {
				if (dx * dx + dz * dz < best * best && g.wet(x + dx, z + dz)) best = Math.hypot(dx, dz);
			}
		}
		return best;
	}

	/** Reeds only grow on a block that touches water at the same height. */
	private static boolean level(Grid g, int x, int z, int y) {
		for (int d = 0; d < 4; d++) if (g.wet(x + DX[d], z + DZ[d]) && g.w(x + DX[d], z + DZ[d]) == y) return true;
		return false;
	}

	private static boolean nextToLand(Grid g, int x, int z) {
		for (int dz = -2; dz <= 2; dz++) for (int dx = -2; dx <= 2; dx++) if (!g.wet(x + dx, z + dz)) return true;
		return false;
	}

	/** No drop anywhere near, so no current that would wash plants away. */
	private static boolean calm(Grid g, int x, int z) {
		int w = g.w(x, z);
		for (int dz = -4; dz <= 4; dz++) {
			for (int dx = -4; dx <= 4; dx++) if (g.wet(x + dx, z + dz) && g.w(x + dx, z + dz) != w) return false;
		}
		return true;
	}
}
