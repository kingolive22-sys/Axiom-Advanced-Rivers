package ax.ax.river.erosion;

import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.ColumnStore;

import java.util.List;

/**
 * Chooses the water surface y for every sample of every reach.
 *
 * The main channel level is the running minimum of the (smoothed) ground height along the flow
 * direction, so a river never climbs and where the terrain rises the valley is cut deeper instead.
 * Existing lakes/oceans and filled depressions pin the level. Tributaries are forced down to the level of
 * the channel they join; threads share the main level; oxbows copy the local main level.
 */
public final class WaterProfile {
	private WaterProfile() {}

	public static void compute(List<Reach> reaches, ColumnStore store, RiverParams p, List<String> warnings) {
		Reach main = reaches.get(0);
		computeFlowing(main, store, p, null, warnings);
		for (Reach r : reaches) {
			switch (r.kind) {
				case MAIN -> { }
				case TRIBUTARY -> computeFlowing(r, store, p, r.parent, warnings);
				case THREAD -> {
					for (int i = 0; i < r.line.n; i++) {
						int pi = Math.min(i, r.parent.line.n - 1);
						r.water[i] = r.parent.water[pi];
						r.waterF[i] = r.parent.waterF[pi];
					}
				}
				case OXBOW -> {
					int best = 0;
					double bd = Double.MAX_VALUE;
					double mx = r.line.x[r.line.n / 2], mz = r.line.z[r.line.n / 2];
					for (int i = 0; i < r.parent.line.n; i++) {
						double d = Math.hypot(r.parent.line.x[i] - mx, r.parent.line.z[i] - mz);
						if (d < bd) { bd = d; best = i; }
					}
					java.util.Arrays.fill(r.water, r.parent.water[best]);
					java.util.Arrays.fill(r.waterF, r.parent.waterF[best]);
				}
			}
		}
	}

	private static int groundAt(ColumnStore store, double x, double z, int fallback) {
		int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
		if (store.valid(xi, zi)) return store.ground(xi, zi);
		return fallback;
	}

	private static void computeFlowing(Reach r, ColumnStore store, RiverParams p, Reach parent, List<String> warnings) {
		int n = r.line.n;
		double[] g = new double[n];
		int last = Integer.MIN_VALUE;
		for (int i = 0; i < n; i++) {
			int v = groundAt(store, r.line.x[i], r.line.z[i], Integer.MIN_VALUE);
			if (v != Integer.MIN_VALUE) last = v;
			g[i] = v == Integer.MIN_VALUE ? last : v;
		}
		for (int i = n - 1; i >= 0; i--) {
			if (g[i] == Integer.MIN_VALUE) g[i] = last;
			else last = (int) g[i];
		}
		double ds = r.length() / Math.max(1, n - 1);
		double W = Math.max(2, p.avgWidth);
		int k = Math.max(1, (int) Math.round(Math.max(4 * W, 12) / Math.max(0.5, ds)));
		double[] gs = new double[n];
		for (int i = 0; i < n; i++) {
			double sum = 0;
			int c = 0;
			for (int j = Math.max(0, i - k); j <= Math.min(n - 1, i + k); j++) { sum += g[j]; c++; }
			gs[i] = sum / c;
		}
		int[] raw = new int[n];
		int endLevel = Integer.MIN_VALUE;
		for (int i = 0; i < n; i++) {
			raw[i] = (int) Math.floor(gs[i] - 1.0);
			int ow = store.water((int) Math.floor(r.line.x[i]), (int) Math.floor(r.line.z[i]));
			if (ow != ColumnStore.INVALID) raw[i] = ow;
			if (!Double.isNaN(r.lake[i])) raw[i] = (int) Math.floor(r.lake[i]);
		}
		int lastOw = store.water((int) Math.floor(r.line.x[n - 1]), (int) Math.floor(r.line.z[n - 1]));
		if (lastOw != ColumnStore.INVALID && parent == null) endLevel = lastOw;
		double[] wf = new double[n];
		wf[0] = gs[0] - 1.0;
		for (int i = 1; i < n; i++) wf[i] = Math.min(wf[i - 1], gs[i] - 1.0);
		for (int i = 0; i < n; i++) if (raw[i] != (int) Math.floor(gs[i] - 1.0)) wf[i] = raw[i]; // pinned by lakes / oceans
		for (int i = 1; i < n; i++) wf[i] = Math.min(wf[i], wf[i - 1] + (raw[i] != (int) Math.floor(gs[i] - 1.0) ? 1e9 : 0));
		int[] w = new int[n];
		w[0] = raw[0];
		for (int i = 1; i < n; i++) w[i] = Math.min(w[i - 1], raw[i]);
		if (endLevel != Integer.MIN_VALUE) for (int i = 0; i < n; i++) { w[i] = Math.max(w[i], endLevel); wf[i] = Math.max(wf[i], endLevel); }
		if (parent != null) {
			int mouth = parent.water[Math.min(r.parentIdx, parent.line.n - 1)];
			for (int i = 0; i < n; i++) {
				double dist = r.arc[n - 1] - r.arc[i];
				int cap = mouth + (int) Math.ceil(dist * 0.15);
				w[i] = Math.min(w[i], cap);
				w[i] = Math.max(w[i], mouth);
				wf[i] = Math.max(Math.min(wf[i], mouth + dist * 0.15), mouth);
			}
			w[n - 1] = mouth;
		}
		if (p.fixedWaterLevel && parent == null) {
			java.util.Arrays.fill(w, p.waterLevel);
			java.util.Arrays.fill(wf, p.waterLevel);
		} else if (parent == null) {
			int off = Math.round(p.waterOffset);
			for (int i = 0; i < n; i++) { w[i] += off; wf[i] += p.waterOffset; }
			for (int i = 1; i < n; i++) { w[i] = Math.min(w[i], w[i - 1]); wf[i] = Math.min(wf[i], wf[i - 1]); }
		}
		// smooth the continuous surface so floodplains slope gently, but never below the integer channel level
		for (int pass = 0; pass < 4; pass++) {
			double[] t = wf.clone();
			for (int i = 1; i < n - 1; i++) t[i] = 0.25 * wf[i - 1] + 0.5 * wf[i] + 0.25 * wf[i + 1];
			wf = t;
		}
		for (int i = 0; i < n; i++) wf[i] = Math.max(wf[i], w[i]);
		r.water = w;
		r.waterF = wf;
		if (parent == null && gs[n - 1] > gs[0] + 4 && r.kind == Reach.Kind.MAIN && !p.fixedWaterLevel) {
			warnings.add("The river ends higher than it starts (+" + (int) (gs[n - 1] - gs[0])
				+ " blocks). It will cut a deep channel; consider reversing the direction.");
		}
	}
}
