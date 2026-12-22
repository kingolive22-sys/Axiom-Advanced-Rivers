package ax.ax.river.erosion;

import ax.ax.river.terrain.ColumnStore;

import java.util.ArrayDeque;
import java.util.ArrayList;

/**
 * Final guarantees: lake flooding, open water steps, and leak-free banks.
 *
 * Minecraft source blocks spread sideways into any air next to them, so next to every water cell each
 * 4-neighbour must be water, or solid at the water level or higher. Where the level steps down along the
 * river the two pools touch directly, and the upper one spills into the lower as a small cascade.
 */
public final class Finisher {
	private Finisher() {}

	private static final int[] DX = { 1, -1, 0, 0 }, DZ = { 0, 0, 1, -1 };

	/** Largest height difference to a neighbour, measured to the water surface where that is wet. */
	public static double steepness(Grid g, int x, int z) {
		double h = g.h(x, z), most = 0;
		for (int d = 0; d < 4; d++) {
			int nx = x + DX[d], nz = z + DZ[d];
			double n = g.wet(nx, nz) ? g.w(nx, nz) : g.h(nx, nz);
			if (!Double.isNaN(n)) most = Math.max(most, Math.abs(h - n));
		}
		return most;
	}

	/** True if water beside this dry cell stands higher than {@code ground}. */
	public static boolean holdsWater(Grid g, int x, int z, int ground) {
		for (int d = 0; d < 4; d++) if (g.wet(x + DX[d], z + DZ[d]) && g.w(x + DX[d], z + DZ[d]) > ground) return true;
		return false;
	}

	/** Level of the highest water pouring into this wet cell from beside it, or NO_W. */
	public static short pouringInto(Grid g, int x, int z) {
		short best = Grid.NO_W, own = g.w(x, z);
		for (int d = 0; d < 4; d++) {
			if (g.wet(x + DX[d], z + DZ[d]) && g.w(x + DX[d], z + DZ[d]) > Math.max(own, best)) best = g.w(x + DX[d], z + DZ[d]);
		}
		return best;
	}

	private static int sourcesAt(Grid g, int x, int z, int level) {
		int c = 0;
		for (int d = 0; d < 4; d++) {
			int nx = x + DX[d], nz = z + DZ[d];
			if (g.has(nx, nz) && g.wet(nx, nz) && g.w(nx, nz) == level) c++;
		}
		return c;
	}

	public static void floodLakes(Grid g, ColumnStore store) {
		ArrayDeque<int[]> q = new ArrayDeque<>();
		forEach(g, (x, z, t, k) -> {
			if ((g.flag[t][k] & (Grid.WET | Grid.LAKE)) == (Grid.WET | Grid.LAKE)) q.add(new int[] { x, z });
		});
		int cap = 300_000;
		while (!q.isEmpty() && cap-- > 0) {
			int[] c = q.poll();
			short w = g.w(c[0], c[1]);
			for (int d = 0; d < 4; d++) {
				int x = c[0] + DX[d], z = c[1] + DZ[d];
				if (!g.editable(x, z) || g.wet(x, z) || g.fall(x, z) <= 0) continue; // stay inside the edit reach
				if (store.water(x, z) != ColumnStore.INVALID) continue; // already water: never repaint existing lakes or seabed
				if (g.h(x, z) < w - 0.5f) {
					g.setFlag(x, z, (g.flag(x, z) | Grid.WET | Grid.LAKE) & ~(Grid.BANK | Grid.VALLEY | Grid.BAR));
					g.setW(x, z, w);
					g.setH(x, z, Math.min(g.h(x, z), w - 1f));
					g.setMat(x, z, Mat.EXPOSED);
					q.add(new int[] { x, z });
				}
			}
		}
	}

	/**
	 * Enforces the leak-free invariant: for every water cell and each of its four neighbours, the neighbour
	 * must be water, or solid up to the water level.
	 *
	 *  - dry neighbour lower than the water      -> raise it to the water level (bank)
	 *  - lower cell between two higher sources   -> raise its water (see above)
	 *  - our water next to an existing lake      -> adopt the lake's level so the two bodies join
	 */
	public static void seal(Grid g, ColumnStore store) {
		for (int iter = 0; iter < 400; iter++) {
			ArrayList<int[]> wet = new ArrayList<>();
			forEach(g, (x, z, t, k) -> {
				if ((g.flag[t][k] & Grid.WET) != 0) wet.add(new int[] { x, z });
			});
			int changes = 0;
			for (int[] c : wet) {
				int x = c[0], z = c[1];
				for (int d = 0; d < 4; d++) {
					int nx = x + DX[d], nz = z + DZ[d];
					if (!g.has(nx, nz)) continue;
					int w = g.w(x, z);
					if (g.wet(nx, nz)) {
						// Drops stay open so water spills over them. But a lower cell touching two sources one block
						// higher turns into a source in game (and overflows), so raise it now; its banks get sealed too.
						if (g.w(nx, nz) <= w - 2 && g.h(x, z) < w - 1) {
							g.setH(x, z, w - 1f); // rock lip: one block of water pours over a taller drop
							changes++;
						}
						if (g.w(nx, nz) == w - 1 && sourcesAt(g, nx, nz, w) >= 2) {
							// Water tied to an existing lake or ocean cannot rise, so the upper cell steps down instead.
							// Tied cells only ever go down and the rest only up, so this cannot cycle.
							if ((g.flag(nx, nz) & Grid.LAKE) != 0 || store.water(nx, nz) != ColumnStore.INVALID) {
								g.setW(x, z, (short) (w - 1));
								g.setH(x, z, Math.min(g.h(x, z), w - 2f));
								g.orFlag(x, z, Grid.LAKE);
							} else {
								g.setW(nx, nz, (short) w);
							}
							changes++;
						}
						continue;
					}
					int ow = store.water(nx, nz);
					if (ow != ColumnStore.INVALID) { // an existing lake or ocean
						if (ow != w) {
							g.setW(x, z, (short) ow);
							g.setH(x, z, Math.min(g.h(x, z), ow - 1f));
							g.orFlag(x, z, Grid.LAKE);
							changes++;
						}
						continue;
					}
					if (g.editable(nx, nz) && g.h(nx, nz) < w) {
						g.setH(nx, nz, w);
						g.orFlag(nx, nz, Grid.SEAL);
						changes++;
					}
				}
			}
			// existing lakes/oceans must not lose their banks to our carving either
			ArrayList<int[]> raise = new ArrayList<>();
			forEach(g, (x, z, t, k) -> {
				if ((g.flag[t][k] & Grid.WET) != 0) return;
				int ow = store.water(x, z);
				if (ow == ColumnStore.INVALID) return;
				for (int d = 0; d < 4; d++) {
					int nx = x + DX[d], nz = z + DZ[d];
					if (!g.editable(nx, nz) || g.wet(nx, nz) || store.water(nx, nz) != ColumnStore.INVALID) continue;
					if (g.h(nx, nz) < ow) raise.add(new int[] { nx, nz, ow });
				}
			});
			for (int[] r : raise) {
				if (g.h(r[0], r[1]) < r[2]) {
					g.setH(r[0], r[1], r[2]);
					g.orFlag(r[0], r[1], Grid.SEAL);
					changes++;
				}
			}
			if (changes == 0) break;
		}
	}

	public interface CellVisitor {
		void visit(int x, int z, int tile, int slot);
	}

	public static void forEach(Grid g, CellVisitor v) {
		for (int tz = g.tz0; tz < g.tz0 + g.ntz; tz++) {
			for (int tx = g.tx0; tx < g.tx0 + g.ntx; tx++) {
				int t = g.tileIndex(tx, tz);
				if (g.h[t] == null) continue;
				for (int k = 0; k < Grid.TS * Grid.TS; k++) {
					if ((g.flag[t][k] & Grid.NOEDIT) != 0) continue;
					v.visit((tx << Grid.SH) + (k & Grid.MASK), (tz << Grid.SH) + (k >> Grid.SH), t, k);
				}
			}
		}
	}
}
