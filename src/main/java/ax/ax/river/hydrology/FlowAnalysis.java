package ax.ax.river.hydrology;

import ax.ax.river.terrain.CoarseDem;

import java.util.PriorityQueue;

/**
 * Hydrology on the coarse DEM: priority-flood depression filling, D8 flow directions and flow
 * accumulation (the number of upstream cells draining through a cell, i.e. a drainage-area estimate).
 * Existing lakes/oceans and the grid border act as outlets.
 */
public final class FlowAnalysis {
	private static final int[] DI = { 1, 1, 0, -1, -1, -1, 0, 1 };
	private static final int[] DJ = { 0, 1, 1, 1, 0, -1, -1, -1 };

	public final CoarseDem dem;
	public final float[] filled;   // depression-filled surface
	public final int[] dir;        // index of the downstream cell, -1 = outlet
	public final int[] acc;        // accumulated upstream cell count (including itself)

	public final boolean[] outlet; // cells where the drainage network ends
	public boolean foundWater;     // toWater mode only: there is a usable water body in range

	/** Water bodies smaller than this (blocks squared) are puddles that a river does not end in. */
	private static final int MIN_WATER_AREA = 150;

	public FlowAnalysis(CoarseDem dem) {
		this(dem, false);
	}

	/** @param toWater drain everything to existing water bodies instead of also off the edge of the area */
	public FlowAnalysis(CoarseDem dem, boolean toWater) {
		this.dem = dem;
		int n = dem.nx * dem.nz;
		filled = new float[n];
		dir = new int[n];
		acc = new int[n];
		outlet = new boolean[n];
		if (toWater) markWater();
		run();
	}

	private void markWater() {
		int n = outlet.length, need = Math.max(2, MIN_WATER_AREA / (dem.cell * dem.cell));
		boolean[] seen = new boolean[n];
		int[] q = new int[n];
		for (int k = 0; k < n; k++) {
			if (seen[k] || dem.water[k] == CoarseDem.NO_WATER) continue;
			int head = 0, tail = 0;
			q[tail++] = k;
			seen[k] = true;
			while (head < tail) {
				int c = q[head++];
				for (int d = 0; d < 8; d++) {
					int a = c % dem.nx + DI[d], b = c / dem.nx + DJ[d];
					if (!dem.inside(a, b)) continue;
					int m = dem.idx(a, b);
					if (seen[m] || dem.water[m] == CoarseDem.NO_WATER) continue;
					seen[m] = true;
					q[tail++] = m;
				}
			}
			if (tail < need) continue;
			for (int i = 0; i < tail; i++) outlet[q[i]] = true;
			foundWater = true;
		}
	}

	private static long key(float h, int idx) {
		long q = (long) ((h + 4096f) * 512f);
		return (q << 24) | idx;
	}

	private void run() {
		int nx = dem.nx, nz = dem.nz, n = nx * nz;
		boolean[] done = new boolean[n];
		PriorityQueue<Long> pq = new PriorityQueue<>();
		for (int j = 0; j < nz; j++) {
			for (int i = 0; i < nx; i++) {
				int k = dem.idx(i, j);
				if (!foundWater) outlet[k] = i == 0 || j == 0 || i == nx - 1 || j == nz - 1 || dem.water[k] != CoarseDem.NO_WATER || !dem.valid[k];
				float h = dem.valid[k] ? dem.h[k] : -64f;
				if (dem.water[k] != CoarseDem.NO_WATER) h = dem.water[k];
				filled[k] = h;
				if (outlet[k]) {
					done[k] = true;
					pq.add(key(h, k));
				}
			}
		}
		final float eps = 0.002f;
		while (!pq.isEmpty()) {
			int k = (int) (pq.poll() & 0xFFFFFF);
			int i = k % nx, j = k / nx;
			for (int d = 0; d < 8; d++) {
				int a = i + DI[d], b = j + DJ[d];
				if (a < 0 || b < 0 || a >= nx || b >= nz) continue;
				int m = dem.idx(a, b);
				if (done[m] || (foundWater && !dem.valid[m])) continue;
				done[m] = true;
				float h = dem.valid[m] ? dem.h[m] : filled[k];
				filled[m] = Math.max(h, filled[k] + eps);
				pq.add(key(filled[m], m));
			}
		}
		// D8 steepest descent on the filled surface
		for (int j = 0; j < nz; j++) {
			for (int i = 0; i < nx; i++) {
				int k = dem.idx(i, j);
				if (outlet[k]) {
					dir[k] = -1;
					continue;
				}
				double best = 0;
				int bi = -1;
				for (int d = 0; d < 8; d++) {
					if (!dem.inside(i + DI[d], j + DJ[d])) continue;
					int m = dem.idx(i + DI[d], j + DJ[d]);
					double dist = (DI[d] != 0 && DJ[d] != 0) ? 1.4142 : 1.0;
					double slope = (filled[k] - filled[m]) / dist;
					if (slope > best) { best = slope; bi = m; }
				}
				dir[k] = bi;
			}
		}
		// accumulation: process from high to low
		Integer[] order = new Integer[n];
		for (int k = 0; k < n; k++) order[k] = k;
		java.util.Arrays.sort(order, (p, q) -> {
			int c = Float.compare(filled[q], filled[p]);
			return c != 0 ? c : Integer.compare(p, q);
		});
		java.util.Arrays.fill(acc, 1);
		for (int idx : order) {
			int t = dir[idx];
			if (t >= 0) acc[t] += acc[idx];
		}
	}

	/** Depression (lake) depth at a cell: filled surface minus real ground. */
	public double depressionDepth(int k) {
		return dem.valid[k] ? filled[k] - dem.h[k] : 0;
	}

	public int cellAt(double x, double z) {
		int i = Math.max(0, Math.min(dem.nx - 1, dem.cellI(x)));
		int j = Math.max(0, Math.min(dem.nz - 1, dem.cellJ(z)));
		return dem.idx(i, j);
	}

	public double filledAt(double x, double z) {
		int i = Math.max(0, Math.min(dem.nx - 1, dem.cellI(x)));
		int j = Math.max(0, Math.min(dem.nz - 1, dem.cellJ(z)));
		return filled[dem.idx(i, j)];
	}

	public double depressionAt(double x, double z) {
		int i = Math.max(0, Math.min(dem.nx - 1, dem.cellI(x)));
		int j = Math.max(0, Math.min(dem.nz - 1, dem.cellJ(z)));
		return depressionDepth(dem.idx(i, j));
	}

	public static int di(int d) { return DI[d]; }
	public static int dj(int d) { return DJ[d]; }
}
