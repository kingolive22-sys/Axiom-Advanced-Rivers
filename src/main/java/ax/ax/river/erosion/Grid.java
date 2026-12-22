package ax.ax.river.erosion;

/**
 * Sparse working heightfield. Only tiles that intersect the corridor are allocated; cells outside any
 * tile read as NaN and are never modified.
 */
public final class Grid {
	public static final int TS = 32, SH = 5, MASK = 31;

	public static final int WET = 1, BAR = 2, BANK = 4, VALLEY = 8, SILL = 16, SEAL = 32, LAKE = 64, NOEDIT = 128, FLOOD = 256, EDITED = 512;
	public static final short NO_W = Short.MIN_VALUE;

	public final int tx0, tz0, ntx, ntz;
	public final float[][] h, base, orig, fall;
	/** Position along the nearest channel (each bank has its own range), for features that run down to the water. */
	public final float[][] along;
	public final short[][] w;
	public final int[][] flag;
	public final byte[][] mat;

	public Grid(int tx0, int tz0, int ntx, int ntz) {
		this.tx0 = tx0; this.tz0 = tz0; this.ntx = ntx; this.ntz = ntz;
		int n = ntx * ntz;
		h = new float[n][]; base = new float[n][]; orig = new float[n][]; fall = new float[n][]; along = new float[n][]; w = new short[n][]; flag = new int[n][]; mat = new byte[n][];
	}

	public int tileIndex(int tx, int tz) {
		int a = tx - tx0, b = tz - tz0;
		if (a < 0 || b < 0 || a >= ntx || b >= ntz) return -1;
		return b * ntx + a;
	}

	public boolean allocated(int tx, int tz) {
		int t = tileIndex(tx, tz);
		return t >= 0 && h[t] != null;
	}

	public int allocate(int tx, int tz) {
		int t = tileIndex(tx, tz);
		if (t < 0) throw new IllegalArgumentException("tile outside grid");
		h[t] = new float[TS * TS];
		base[t] = new float[TS * TS];
		orig[t] = new float[TS * TS];
		fall[t] = new float[TS * TS];
		along[t] = new float[TS * TS];
		w[t] = new short[TS * TS];
		flag[t] = new int[TS * TS];
		mat[t] = new byte[TS * TS];
		java.util.Arrays.fill(w[t], NO_W);
		return t;
	}

	private int tile(int x, int z) {
		return tileIndex(x >> SH, z >> SH);
	}

	private static int slot(int x, int z) {
		return ((z & MASK) << SH) | (x & MASK);
	}

	public boolean has(int x, int z) {
		int t = tile(x, z);
		return t >= 0 && h[t] != null;
	}

	public float h(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? Float.NaN : h[t][slot(x, z)];
	}

	public void setH(int x, int z, float v) {
		int t = tile(x, z);
		if (t >= 0 && h[t] != null) h[t][slot(x, z)] = v;
	}

	public float base(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? Float.NaN : base[t][slot(x, z)];
	}

	public float orig(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? Float.NaN : orig[t][slot(x, z)];
	}

	public float fall(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? 0 : fall[t][slot(x, z)];
	}

	public int flag(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? NOEDIT : flag[t][slot(x, z)];
	}

	public void setFlag(int x, int z, int f) {
		int t = tile(x, z);
		if (t >= 0 && h[t] != null) flag[t][slot(x, z)] = f;
	}

	public void orFlag(int x, int z, int f) {
		int t = tile(x, z);
		if (t >= 0 && h[t] != null) flag[t][slot(x, z)] |= f;
	}

	public short w(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? NO_W : w[t][slot(x, z)];
	}

	public void setW(int x, int z, short v) {
		int t = tile(x, z);
		if (t >= 0 && h[t] != null) w[t][slot(x, z)] = v;
	}

	public byte mat(int x, int z) {
		int t = tile(x, z);
		return t < 0 || h[t] == null ? 0 : mat[t][slot(x, z)];
	}

	public void setMat(int x, int z, byte m) {
		int t = tile(x, z);
		if (t >= 0 && h[t] != null) mat[t][slot(x, z)] = m;
	}

	public boolean wet(int x, int z) {
		return (flag(x, z) & WET) != 0;
	}

	public boolean editable(int x, int z) {
		int f = flag(x, z);
		return (f & NOEDIT) == 0 && has(x, z) && !Float.isNaN(h(x, z));
	}

	public static int slotOf(int x, int z) {
		return slot(x, z);
	}
}
