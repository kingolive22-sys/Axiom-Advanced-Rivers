package ax.ax.river.terrain;

import java.util.HashMap;
import java.util.Map;

/**
 * Sparse, tile-based storage of per-column world data (ground, water, vegetation top, surface block id).
 * Only tiles that intersect the river corridor are ever allocated, which keeps memory proportional to the
 * river, not to its bounding box. Tiles are 32x32 columns.
 */
public final class ColumnStore {
	public static final int TS = 32;
	public static final int SHIFT = 5;
	public static final int INVALID = Integer.MIN_VALUE;

	/** What stands on a column: a tree trunk, or only branches reaching over it from a tree elsewhere. */
	public static final byte TRUNK = 1, OVERHANG = 2;

	public static final class Tile {
		public final int[] ground = new int[TS * TS];
		public final int[] water = new int[TS * TS];   // top water y or INVALID
		public final int[] top = new int[TS * TS];     // highest non-air block y (vegetation included)
		public final int[] state = new int[TS * TS];   // palette id of the ground's top block
		public final byte[] cover = new byte[TS * TS]; // 0, TRUNK or OVERHANG
		public final boolean[] valid = new boolean[TS * TS];

		public Tile() {
			java.util.Arrays.fill(water, INVALID);
		}

		/** Fill one column; local coordinates 0..31. A tile must not be modified once it has been adopted by a store. */
		public void set(int lx, int lz, boolean ok, int groundY, int waterY, int topY, int stateId, byte coverKind) {
			int k = (lz << SHIFT) | lx;
			valid[k] = ok;
			ground[k] = groundY;
			water[k] = waterY;
			top[k] = topY;
			state[k] = stateId;
			cover[k] = coverKind;
		}
	}

	/** Share an already filled, immutable tile (tiles are cached between generation jobs). */
	public void adopt(long key, Tile tile) {
		tiles.put(key, tile);
	}

	private final Map<Long, Tile> tiles = new HashMap<>();

	public static long key(int tx, int tz) {
		return ((long) tx << 32) | (tz & 0xFFFFFFFFL);
	}

	public static int keyX(long k) { return (int) (k >> 32); }
	public static int keyZ(long k) { return (int) k; }

	public Tile tile(int tx, int tz) {
		return tiles.get(key(tx, tz));
	}

	/** Not thread-safe: only the scanning thread may call this. */
	public Tile ensure(int tx, int tz) {
		return tiles.computeIfAbsent(key(tx, tz), k -> new Tile());
	}

	public boolean hasTile(int tx, int tz) {
		return tiles.containsKey(key(tx, tz));
	}

	public Iterable<Map.Entry<Long, Tile>> entries() {
		return tiles.entrySet();
	}

	public int tileCount() {
		return tiles.size();
	}

	public void put(int x, int z, boolean ok, int ground, int water, int top, int state) {
		Tile t = ensure(x >> SHIFT, z >> SHIFT);
		int k = ((z & (TS - 1)) << SHIFT) | (x & (TS - 1));
		t.valid[k] = ok;
		t.ground[k] = ground;
		t.water[k] = water;
		t.top[k] = top;
		t.state[k] = state;
	}

	private int slot(Tile t, int x, int z) {
		return ((z & (TS - 1)) << SHIFT) | (x & (TS - 1));
	}

	public boolean valid(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t != null && t.valid[slot(t, x, z)];
	}

	public int ground(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t == null ? INVALID : t.ground[slot(t, x, z)];
	}

	public int water(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t == null ? INVALID : t.water[slot(t, x, z)];
	}

	public int top(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t == null ? INVALID : t.top[slot(t, x, z)];
	}

	public byte cover(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t == null ? 0 : t.cover[slot(t, x, z)];
	}

	public int state(int x, int z) {
		Tile t = tile(x >> SHIFT, z >> SHIFT);
		return t == null ? -1 : t.state[slot(t, x, z)];
	}
}
