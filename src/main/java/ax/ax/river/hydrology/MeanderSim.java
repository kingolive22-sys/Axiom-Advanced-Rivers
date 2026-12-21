package ax.ax.river.hydrology;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Line;
import ax.ax.river.terrain.CoarseDem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Kinematic meander model.
 *
 * 1. The guide path gets a band-limited, irregular lateral perturbation (several wavelengths, a
 *    low-frequency envelope that leaves some reaches nearly straight, damped on steep ground and
 *    where it would climb valley walls).
 * 2. A bank-migration simulation then grows the bends: every point moves toward its outer bank at a
 *    rate that mixes local curvature with an upstream-weighted curvature history (Howard-Knutson
 *    style), so bends skew downstream and become asymmetric.
 * 3. When two distant parts of the river touch (a neck), a cutoff shortens the river and the abandoned
 *    loop is kept as an oxbow.
 *
 * Control points are anchored: the river always passes through them.
 */
public final class MeanderSim {
	private MeanderSim() {}

	public static final class Result {
		public Line line;
		public final List<Line> oxbows = new ArrayList<>();
	}

	public static double spacing(RiverParams p) {
		return Mth2.clamp(p.avgWidth * 0.45, 1.0, 10.0);
	}

	public static Result run(Line guide, double[] cx, double[] cz, RiverParams p, CoarseDem dem, Cancel cancel) {
		Noise noise = new Noise(Rng.sub(p.seed, 11));
		double W = p.avgWidth;
		double ds = spacing(p);
		Result res = new Result();
		Line l = guide.resample(ds);
		double anchorR = Math.max(3 * W, 8);

		if (p.meandering > 0.03 && l.n > 6) {
			l = perturb(l, cx, cz, p, dem, noise, anchorR);
			int iters = Math.round(30 + 120 * p.complexity);
			l = migrate(l, cx, cz, p, dem, anchorR, iters, res, cancel);
		}
		l = l.smooth(2, 0.4).resample(ds);
		l = PathPlanner.pinControls(l, cx, cz).smooth(1, 0.25);
		res.line = PathPlanner.pinControls(l, cx, cz);
		// keep the largest few oxbows
		res.oxbows.sort((a, b) -> Double.compare(b.length(), a.length()));
		while (res.oxbows.size() > 4) res.oxbows.remove(res.oxbows.size() - 1);
		return res;
	}

	private static double anchorWeight(double x, double z, double[] cx, double[] cz, double anchorR) {
		double d = Double.MAX_VALUE;
		for (int k = 0; k < cx.length; k++) d = Math.min(d, Math.hypot(x - cx[k], z - cz[k]));
		return Mth2.smoothstep(0.35 * anchorR, anchorR, d);
	}

	private static Line perturb(Line l, double[] cx, double[] cz, RiverParams p, CoarseDem dem, Noise noise, double anchorR) {
		int n = l.n;
		double W = p.avgWidth;
		double[] s = l.arc();
		double lambda = W * (9 + 4 * noise.n1(0.37));
		double amp = p.meandering * W * (1.5 + 2.6 * p.curvature);
		double[] h = new double[n];
		for (int i = 0; i < n; i++) h[i] = dem.ground(l.x[i], l.z[i]);
		int k = Math.max(2, (int) (4 * W / Math.max(1e-6, s[n - 1] / (n - 1))));
		double[] nx = new double[n], nz = new double[n], ox = new double[n], oz = new double[n];
		for (int i = 0; i < n; i++) {
			nx[i] = l.nx(i); nz[i] = l.nz(i);
			int a = Math.max(0, i - k), b = Math.min(n - 1, i + k);
			double grad = Math.abs(h[b] - h[a]) / Math.max(1e-6, s[b] - s[a]);
			double slopeF = Mth2.clamp(1 - grad * 8, 0.25, 1);
			double env = 0.15 + 0.85 * Mth2.smoothstep(-0.35, 0.3, noise.n1(s[i] / (lambda * 5) + 3.1));
			double shape = noise.n1(s[i] / lambda + 7.7) + 0.4 * noise.n1(s[i] / (lambda * 0.5) + 13.2);
			double off = amp * env * slopeF * shape * anchorWeight(l.x[i], l.z[i], cx, cz, anchorR);
			// do not climb valley walls
			double px = l.x[i] + nx[i] * off, pz = l.z[i] + nz[i] * off;
			double rise = dem.ground(px, pz) - h[i] - 1.5;
			if (rise > 0) off /= 1 + (0.25 + 0.6 * p.elevationSensitivity) * rise;
			ox[i] = l.x[i] + nx[i] * off;
			oz[i] = l.z[i] + nz[i] * off;
		}
		return limitBends(new Line(ox, oz).smooth(2, 0.5).resample(spacing(p)), p);
	}

	/** Relaxes the line until no bend is tighter than ~1.8 channel widths, so the path can never fold over itself. */
	private static Line limitBends(Line l, RiverParams p) {
		double W = p.avgWidth, ds = spacing(p);
		for (int tries = 0; tries < 14; tries++) {
			double[] k = l.curvature();
			double worst = 0;
			for (double v : k) worst = Math.max(worst, Math.abs(v));
			if (worst * W <= 0.55) break;
			l = l.smooth(3, 0.5).resample(ds);
		}
		return l;
	}

	private static Line migrate(Line l, double[] cx, double[] cz, RiverParams p, CoarseDem dem, double anchorR,
			int iters, Result res, Cancel cancel) {
		double W = p.avgWidth;
		double ds = spacing(p);
		double rate = 0.05 + 0.06 * p.curvature;
		double chord = 0;
		for (int c = 0; c + 1 < cx.length; c++) chord += Math.hypot(cx[c + 1] - cx[c], cz[c + 1] - cz[c]);
		if (cx.length == 1) chord = Math.hypot(l.x[l.n - 1] - l.x[0], l.z[l.n - 1] - l.z[0]);
		// a river stops growing bends once it reaches the sinuosity that the Meandering setting asks for
		double targetSinuosity = 1 + 0.62 * Math.min(1.6, p.meandering);
		double lc = 6 * W;
		for (int it = 0; it < iters; it++) {
			cancel.check();
			int n = l.n;
			double[] kap = l.curvature();
			for (int pass = 0; pass < 2; pass++) {
				double[] t = kap.clone();
				for (int i = 1; i < n - 1; i++) t[i] = 0.25 * kap[i - 1] + 0.5 * kap[i] + 0.25 * kap[i + 1];
				kap = t;
			}
			double decay = Math.exp(-ds / lc);
			double[] om = new double[n];
			for (int i = 1; i < n; i++) om[i] = om[i - 1] * decay + kap[i] * (1 - decay);
			double[] nx = new double[n], nz = new double[n], x = l.x.clone(), z = l.z.clone();
			for (int i = 0; i < n; i++) {
				double q = Mth2.clamp((0.55 * kap[i] + 0.45 * om[i]) * W, -0.5, 0.5);
				double aw = anchorWeight(l.x[i], l.z[i], cx, cz, anchorR);
				if (i == 0 || i == n - 1) aw = 0;
				double move = -rate * q * W * aw;
				double ex = l.x[i] + l.nx(i) * move, ez = l.z[i] + l.nz(i) * move;
				double rise = dem.ground(ex, ez) - dem.ground(l.x[i], l.z[i]) - 2;
				if (rise > 0) move /= 1 + (0.4 + p.elevationSensitivity) * rise;
				x[i] = l.x[i] + l.nx(i) * move;
				z[i] = l.z[i] + l.nz(i) * move;
			}
			Line m = relaxTightBends(new Line(x, z).smooth(1, 0.3), W);
			if (it % 2 == 1) m = cutoff(m, cx, cz, p, anchorR, res);
			if (it % 3 == 2) m = m.resample(ds);
			l = PathPlanner.pinControls(m, cx, cz);
			if (chord > 1 && l.length() / chord >= targetSinuosity) break;
		}
		return l;
	}

	/** Locally smooths any bend tighter than ~1.25 channel widths so loops grow wide instead of closing into rings. */
	private static Line relaxTightBends(Line l, double W) {
		for (int pass = 0; pass < 3; pass++) {
			double[] k = l.curvature();
			boolean[] hot = new boolean[l.n];
			boolean any = false;
			for (int i = 1; i < l.n - 1; i++) {
				if (Math.abs(k[i]) * W > 0.8) {
					any = true;
					for (int j = Math.max(1, i - 2); j <= Math.min(l.n - 2, i + 2); j++) hot[j] = true;
				}
			}
			if (!any) break;
			double[] x = l.x.clone(), z = l.z.clone();
			for (int i = 1; i < l.n - 1; i++) {
				if (!hot[i]) continue;
				x[i] = l.x[i] + 0.5 * (0.5 * (l.x[i - 1] + l.x[i + 1]) - l.x[i]);
				z[i] = l.z[i] + 0.5 * (0.5 * (l.z[i - 1] + l.z[i + 1]) - l.z[i]);
			}
			l = new Line(x, z);
		}
		return l;
	}

	/** Finds one neck where two distant parts of the river touch, cuts the loop out and stores it as an oxbow. */
	private static Line cutoff(Line l, double[] cx, double[] cz, RiverParams p, double anchorR, Result res) {
		double W = p.avgWidth;
		double neck = 1.15 * W, gapMin = 6 * W;
		double cellSize = Math.max(neck, 1);
		double[] s = l.arc();
		HashMap<Long, ArrayList<Integer>> grid = new HashMap<>();
		for (int i = 0; i < l.n; i++) {
			long gx = (long) Math.floor(l.x[i] / cellSize), gz = (long) Math.floor(l.z[i] / cellSize);
			boolean anchored = anchorWeight(l.x[i], l.z[i], cx, cz, anchorR) < 0.5;
			if (!anchored) {
				for (long a = gx - 1; a <= gx + 1; a++) {
					for (long b = gz - 1; b <= gz + 1; b++) {
						ArrayList<Integer> list = grid.get(a * 73856093L ^ b * 19349663L);
						if (list == null) continue;
						for (int j : list) {
							if (s[i] - s[j] > gapMin && Math.hypot(l.x[i] - l.x[j], l.z[i] - l.z[j]) < neck) {
								return doCut(l, j, i, W, res);
							}
						}
					}
				}
			}
			grid.computeIfAbsent(gx * 73856093L ^ gz * 19349663L, kk -> new ArrayList<>()).add(i);
		}
		return l;
	}

	private static Line doCut(Line l, int j, int i, double W, Result res) {
		int loopN = i - j + 1;
		double[] lx = new double[loopN], lz = new double[loopN];
		for (int q = 0; q < loopN; q++) { lx[q] = l.x[j + q]; lz[q] = l.z[j + q]; }
		Line loop = new Line(lx, lz);
		if (loop.length() >= 4 * W) res.oxbows.add(loop);
		int keep = l.n - (i - j - 1);
		double[] nxs = new double[keep], nzs = new double[keep];
		int w = 0;
		for (int q = 0; q <= j; q++) { nxs[w] = l.x[q]; nzs[w++] = l.z[q]; }
		for (int q = i; q < l.n; q++) { nxs[w] = l.x[q]; nzs[w++] = l.z[q]; }
		return new Line(nxs, nzs).smooth(2, 0.5);
	}
}
