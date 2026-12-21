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
		for (int i = 0; i < n; i++) {
			double s = r.arc[i];
			double wn = Mth2.clamp((w[i] - p.minWidth) / Math.max(1e-3, p.maxWidth - p.minWidth), 0, 1);
			double pool = 0.85 + 0.25 * noise.n1(s / (W * 6) + 9.1);
			double rough = 1 + p.riffle * 0.5 * noise.n1(s / (W * 1.6) + 4.4);
			r.depthF[i] = Mth2.clamp((0.30 + 0.70 * Math.pow(wn, 0.7)) * pool * rough, 0.25, 1.15);
			double dep = flow.depressionAt(r.line.x[i], r.line.z[i]);
			if (dep > 1.5) r.lake[i] = flow.filledAt(r.line.x[i], r.line.z[i]);
		}
	}
}
