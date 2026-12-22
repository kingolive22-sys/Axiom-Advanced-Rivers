package ax.ax.river.hydrology;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.CoarseDem;

/** Computes the width and depth profile of the main channel (and marks lakes / river mouths). */
public final class ProfileBuilder {
	private ProfileBuilder() {}

	public static void buildMain(Reach r, RiverParams p, CoarseDem dem, FlowAnalysis flow, Noise noise) {
		int n = r.line.n;
		double W = p.avgWidth, L = Math.max(1, r.length());
		double[] w = new double[n];
		double rv = Math.max(10, 3 * W);
		int endI = n - 1;
		r.endsInWater = dem.waterAt(r.line.x[endI], r.line.z[endI]) != CoarseDem.NO_WATER;
		for (int i = 0; i < n; i++) {
			double s = r.arc[i];
			double t = s / L;
			double base = W * (1 + 0.9 * p.downstreamWidening * (t - 0.5));
			double var = 1 + 0.30 * noise.fbm1(s / (W * 18) + 5.5, 3) * 1.6 + 0.12 * noise.n1(s / (W * 5) + 2.2);
			double bend = 1 + 0.35 * Mth2.clamp(Math.abs(r.curv[i]) * W * 3, 0, 1);
			double px = r.line.x[i], pz = r.line.z[i];
			double hc = dem.ground(px, pz);
			double hl = dem.ground(px + r.line.nx(i) * rv, pz + r.line.nz(i) * rv);
			double hr = dem.ground(px - r.line.nx(i) * rv, pz - r.line.nz(i) * rv);
			double relief = ((hl + hr) * 0.5 - hc) / rv;
			double conf = 1 - 0.3 * Mth2.clamp(relief / 0.6, 0, 1);
			double taper = 0.5 + 0.5 * Mth2.smoothstep(0, 4 * W, s);
			double width = base * var * bend * conf * taper;
			if (p.followToWater && !r.endsInWater) width *= 1 + 1.2 * Mth2.smoothstep(L - 5 * W, L - W, s); // end pond
			if (r.endsInWater) width *= 1 + 1.1 * Mth2.smoothstep(L - 6 * W, L, s);
			w[i] = Mth2.clamp(width, p.minWidth, r.endsInWater ? p.maxWidth * 1.8 : p.maxWidth);
		}
		// gradual changes only
		for (int pass = 0; pass < 3; pass++) {
			double[] t = w.clone();
			for (int i = 1; i < n - 1; i++) t[i] = 0.25 * w[i - 1] + 0.5 * w[i] + 0.25 * w[i + 1];
			w = t;
		}
		r.width = w;
		int[] lakes = containedLakes(r, p, dem, flow);
		for (int i = 0; i < n; i++) {
			double s = r.arc[i];
			double wn = Mth2.clamp((w[i] - p.minWidth) / Math.max(1e-3, p.maxWidth - p.minWidth), 0, 1);
			double pool = 0.85 + 0.25 * noise.n1(s / (W * 6) + 9.1);
			double rough = 1 + p.riffle * 0.5 * noise.n1(s / (W * 1.6) + 4.4);
			r.depthF[i] = Mth2.clamp((0.30 + 0.70 * Math.pow(wn, 0.7)) * pool * rough, 0.25, 1.15);
			double dep = flow.depressionAt(r.line.x[i], r.line.z[i]);
			if (dep > 1.5 && lakes[flow.cellAt(r.line.x[i], r.line.z[i])] == 1) r.lake[i] = flow.filledAt(r.line.x[i], r.line.z[i]);
		}
	}

	/**
	 * Marks the hollows the river may fill to the brim (1): those that lie entirely within the edit reach.
	 * The river cuts through the lip of any larger one instead of drowning the whole valley.
	 */
	private static int[] containedLakes(Reach r, RiverParams p, CoarseDem dem, FlowAnalysis flow) {
		int[] state = new int[dem.nx * dem.nz];
		boolean[] near = new boolean[state.length];
		int rad = (int) Math.floor((p.avgWidth * 0.5 + 0.7 * p.reach) / dem.cell);
		for (int i = 0; i < r.line.n; i++) {
			int ci = dem.cellI(r.line.x[i]), cj = dem.cellJ(r.line.z[i]);
			for (int dj = -rad; dj <= rad; dj++) {
				for (int di = -rad; di <= rad; di++) {
					if (di * di + dj * dj <= rad * rad && dem.inside(ci + di, cj + dj)) near[dem.idx(ci + di, cj + dj)] = true;
				}
			}
		}
		java.util.ArrayList<Integer> cells = new java.util.ArrayList<>();
		for (int i = 0; i < r.line.n; i++) {
			int start = flow.cellAt(r.line.x[i], r.line.z[i]);
			if (state[start] != 0 || flow.depressionDepth(start) <= 0.5) continue;
			cells.clear();
			cells.add(start);
			state[start] = 1;
			boolean fits = true;
			for (int q = 0; q < cells.size(); q++) {
				int k = cells.get(q);
				if (!near[k]) fits = false;
				for (int d = 0; d < 8; d++) {
					int a = k % dem.nx + FlowAnalysis.di(d), b = k / dem.nx + FlowAnalysis.dj(d);
					if (!dem.inside(a, b)) continue;
					int m = dem.idx(a, b);
					if (state[m] != 0 || flow.depressionDepth(m) <= 0.5) continue;
					state[m] = 1;
					cells.add(m);
				}
			}
			if (!fits) for (int k : cells) state[k] = 2;
		}
		return state;
	}
}
