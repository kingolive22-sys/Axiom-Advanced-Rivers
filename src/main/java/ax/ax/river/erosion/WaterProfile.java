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
					// level with the river, but never above the ground the old loop lies in
					int level = r.parent.water[best];
					for (int i = 0; i < r.line.n; i++) level = Math.min(level, groundAt(store, r.line.x[i], r.line.z[i], level));
					java.util.Arrays.fill(r.water, level);
					java.util.Arrays.fill(r.waterF, level);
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
		double W = p.avgWidth;
		if (parent != null) { // small streams follow the ground more closely than the main river
			W = 0;
			for (double v : r.width) W += v / n;
		}
		W = Math.max(2, W);
		int k = Math.max(1, (int) Math.round(Math.max(4 * W, 12) / Math.max(0.5, ds)));
		double[] gs = new double[n];
		for (int i = 0; i < n; i++) {
			double sum = 0;
			int c = 0;
			for (int j = Math.max(0, i - k); j <= Math.min(n - 1, i + k); j++) { sum += g[j]; c++; }
			gs[i] = sum / c;
			if (p.waterfalls) { // a median keeps cliff edges sharp where the mean would turn them into ramps
				int k2 = Math.max(1, k / 2), a = Math.max(0, i - k2), b = Math.min(n - 1, i + k2);
				double[] part = java.util.Arrays.copyOfRange(g, a, b + 1);
				java.util.Arrays.sort(part);
				gs[i] = part[part.length / 2];
			}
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
				int cap = mouth + (int) Math.ceil(dist * 0.8);
				w[i] = Math.min(w[i], cap);
				w[i] = Math.max(w[i], mouth);
				wf[i] = Math.max(Math.min(wf[i], mouth + dist * 0.8), mouth);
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
		if (parent == null && !p.fixedWaterLevel) {
			int deepest = 0;
			for (int i = 1; i < n; i++) if (g[i] - w[i] > g[deepest] - w[deepest]) deepest = i;
			int cut = (int) (g[deepest] - w[deepest]);
			if (cut > 12) warnings.add("No way around: the river has to cut " + cut + " blocks deep near x " + (int) r.line.x[deepest]
				+ ", z " + (int) r.line.z[deepest] + ". Move a point, or raise Elevation sensitivity.");
		}
		if (p.waterfalls && !p.fixedWaterLevel) gatherFalls(r, w, p, W, ds);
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

	/**
	 * Turns steep descents into level pools separated by single tall drops. The upper pool is held at the lip and
	 * the whole descent of the next stretch is taken at once; the plunge pool below is scoured deeper.
	 */
	private static void gatherFalls(Reach r, int[] w, RiverParams p, double W, double ds) {
		int n = w.length, stretch = Math.max(2, (int) Math.round(Math.max(10, 2 * W) / Math.max(0.5, ds)));
		int min = Math.max(2, Math.round(p.fallHeight));
		for (int i = 1; i < n; i++) {
			if (w[i] >= w[i - 1]) continue;
			if (w[i - 1] - w[Math.min(n - 1, i + stretch)] < min) continue;
			// carry the upper pool on to the real edge instead of digging the fall back into the slope
			int upper = w[i], lip = i;
			while (lip < n - 1 && w[lip + 1] >= upper - 1) lip++;
			for (int j = i; j <= lip; j++) w[j] = upper;
			i = lip + 1;
			int end = Math.min(n - 1, i + stretch), bottom = w[end];
			if (i >= n - 1) break;
			if (upper - bottom < min) { i--; continue; }
			for (int j = i; j < end; j++) w[j] = bottom;
			int pool = Math.max(1, (int) Math.round(1.2 * W / Math.max(0.5, ds)));
			for (int j = i; j < Math.min(n, i + pool); j++) r.depthF[j] = Math.min(1.3, r.depthF[j] * 1.6);
			i = end;
		}
	}
}
