package ax.ax.river.terrain;

/**
 * Coarse elevation grid used for hydrology and path planning. Cell (i,j) is sampled at the block column
 * returned by {@link #sampleX(int)} / {@link #sampleZ(int)}. Filled by whoever owns the world (the
 * Minecraft scanner, or a synthetic terrain in tests).
 */
public final class CoarseDem {
	public static final int NO_WATER = Integer.MIN_VALUE;

	public final int x0, z0, cell, nx, nz;
	public final float[] h;       // ground height (floor below any water)
	public final boolean[] valid;
	public final int[] water;     // top water block y, or NO_WATER

	public CoarseDem(int x0, int z0, int cell, int nx, int nz) {
		this.x0 = x0; this.z0 = z0; this.cell = cell; this.nx = nx; this.nz = nz;
		this.h = new float[nx * nz];
		this.valid = new boolean[nx * nz];
		this.water = new int[nx * nz];
		java.util.Arrays.fill(water, NO_WATER);
	}

	/** Copy in which every cell has the highest ground within {@code radius} blocks: what a channel that wide would hit. */
	public CoarseDem widened(double radius) {
		int r = (int) Math.round(radius / cell);
		if (r < 1) return this;
		CoarseDem rows = new CoarseDem(x0, z0, cell, nx, nz), out = new CoarseDem(x0, z0, cell, nx, nz);
		for (int j = 0; j < nz; j++) for (int i = 0; i < nx; i++) rows.h[idx(i, j)] = highest(h, i, j, r, 0);
		for (int j = 0; j < nz; j++) for (int i = 0; i < nx; i++) out.h[idx(i, j)] = highest(rows.h, i, j, 0, r);
		System.arraycopy(valid, 0, out.valid, 0, valid.length);
		System.arraycopy(water, 0, out.water, 0, water.length);
		return out;
	}

	private float highest(float[] src, int i, int j, int ri, int rj) {
		float best = src[idx(i, j)];
		for (int b = Math.max(0, j - rj); b <= Math.min(nz - 1, j + rj); b++) {
			for (int a = Math.max(0, i - ri); a <= Math.min(nx - 1, i + ri); a++) {
				if (valid[idx(a, b)]) best = Math.max(best, src[idx(a, b)]);
			}
		}
		return best;
	}

	public int sampleX(int i) { return x0 + i * cell + cell / 2; }
	public int sampleZ(int j) { return z0 + j * cell + cell / 2; }
	public int idx(int i, int j) { return j * nx + i; }

	public int cellI(double x) { return (int) Math.floor((x - x0) / cell); }
	public int cellJ(double z) { return (int) Math.floor((z - z0) / cell); }
	public boolean inside(int i, int j) { return i >= 0 && j >= 0 && i < nx && j < nz; }

	public void set(int i, int j, boolean ok, float ground, int waterY) {
		int k = idx(i, j);
		valid[k] = ok;
		h[k] = ground;
		water[k] = waterY;
	}

	/** Nearest valid cell index to the continuous position, or -1. */
	private int nearest(double x, double z) {
		int i = Math.max(0, Math.min(nx - 1, cellI(x)));
		int j = Math.max(0, Math.min(nz - 1, cellJ(z)));
		return idx(i, j);
	}

	/** Bilinearly interpolated ground height; falls back to nearest valid data. */
	public double ground(double x, double z) {
		double fx = (x - x0) / cell - 0.5, fz = (z - z0) / cell - 0.5;
		int i = (int) Math.floor(fx), j = (int) Math.floor(fz);
		double tx = fx - i, tz = fz - j;
		double sum = 0, wsum = 0;
		for (int dj = 0; dj <= 1; dj++) {
			for (int di = 0; di <= 1; di++) {
				int ii = Math.max(0, Math.min(nx - 1, i + di));
				int jj = Math.max(0, Math.min(nz - 1, j + dj));
				int k = idx(ii, jj);
				if (!valid[k]) continue;
				double w = (di == 0 ? 1 - tx : tx) * (dj == 0 ? 1 - tz : tz);
				sum += w * h[k];
				wsum += w;
			}
		}
		if (wsum > 1e-9) return sum / wsum;
		return h[nearest(x, z)];
	}

	public boolean isValidAt(double x, double z) {
		return valid[nearest(x, z)];
	}

	public int waterAt(double x, double z) {
		return water[nearest(x, z)];
	}
}
