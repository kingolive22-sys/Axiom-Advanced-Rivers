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
 * 1. The guide path is bent into a sine-generated meander curve sized by channel width, with drifting
 *    wavelength and swing, damped on steep ground and where it would climb valley walls.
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

	public static Result run(Line guide, double[] cx, double[] cz, RiverParams p, CoarseDem ground, Cancel cancel) {
		CoarseDem dem = ground.widened(0.35 * p.avgWidth);
		double allowed = deepestCut(guide, dem) + hill(p);
		Result r = attempt(guide, cx, cz, p, dem, cancel);
		// in a narrow pass big bends can end up inside the mountain: calm the river until it fits
		RiverParams q = p.copy();
		for (int i = 0; i < 2 && deepestCut(r.line, dem) > allowed; i++) {
			q.meandering = i == 0 ? p.meandering * 0.4f : 0;
			r = attempt(guide, cx, cz, q, dem, cancel);
		}
		return r;
	}

	/** Most blocks of ground standing above the level the water has already dropped to, along the whole line. */
	private static double deepestCut(Line l, CoarseDem dem) {
		double level = Double.MAX_VALUE, worst = 0;
		for (int i = 0; i < l.n; i++) {
			double h = dem.ground(l.x[i], l.z[i]);
			level = Math.min(level, h);
			worst = Math.max(worst, h - level);
		}
		return worst;
	}

	private static Result attempt(Line guide, double[] cx, double[] cz, RiverParams p, CoarseDem dem, Cancel cancel) {
		Noise noise = new Noise(Rng.sub(p.seed, 11));
		double W = p.avgWidth;
		double ds = spacing(p);
		Result res = new Result();
		Line l = guide.resample(ds);
		double anchorR = Math.max(3 * W, 8);

		if (p.meandering > 0.03 && l.n > 6) {
			double valley = l.length(); // sinuosity is measured along the valley, not as the crow flies
			l = perturb(l, cx, cz, p, dem, noise, anchorR);
			int iters = Math.round(30 + 120 * p.complexity);
			l = migrate(l, cx, cz, p, dem, anchorR, valley, iters, res, cancel);
		}
		l = l.smooth(2, 0.4).resample(ds);
		if (p.elevationSensitivity > 0.03) l = slideOffHighGround(l, cx, cz, p, dem);
		l = PathPlanner.pinControls(l, cx, cz).smooth(1, 0.25);
		res.line = PathPlanner.pinControls(l, cx, cz);
		// keep the largest few oxbows
		res.oxbows.sort((a, b) -> Double.compare(b.length(), a.length()));
		while (res.oxbows.size() > 4) res.oxbows.remove(res.oxbows.size() - 1);
		return res;
	}

	/** Rises up to this many blocks are ordinary relief the valley cuts through; anything taller is gone around. */
	private static double hill(RiverParams p) {
		return 2 + Math.min(12, p.valleyDepth) * (1 - 0.6 * p.elevationSensitivity);
	}

	/**
	 * Bends and corner smoothing can push the line into a hillside. Wherever the ground stands well above the level
	 * the water has already dropped to, move that part sideways towards the lower side.
	 */
	private static Line slideOffHighGround(Line l, double[] cx, double[] cz, RiverParams p, CoarseDem dem) {
		double W = p.avgWidth, ds = spacing(p), probe = Math.max(dem.cell * 1.5, 0.75 * W), slack = hill(p);
		for (int it = 0; it < 40; it++) {
			double[] x = l.x.clone(), z = l.z.clone();
			double level = Double.MAX_VALUE;
			boolean any = false;
			for (int i = 1; i < l.n - 1; i++) {
				double h = dem.ground(l.x[i], l.z[i]);
				level = Math.min(level, h);
				if (h - level < slack) continue;
				double nx = l.nx(i), nz = l.nz(i), step = 0;
				// look a little further out each time until one side is clearly lower
				for (int r = 1; r <= 4 && step == 0; r++) {
					double a = dem.ground(l.x[i] + nx * probe * r, l.z[i] + nz * probe * r);
					double b = dem.ground(l.x[i] - nx * probe * r, l.z[i] - nz * probe * r);
					if (Math.min(a, b) < h - 0.5) step = a < b ? 1 : -1;
				}
				step *= Math.min(0.3 * W, 1 + 0.15 * (h - level)) * anchorWeight(l.x[i], l.z[i], cx, cz, 2 * W);
				if (step == 0) continue;
				x[i] += nx * step;
				z[i] += nz * step;
				any = true;
			}
			if (!any) break;
			l = relaxTightBends(new Line(x, z).smooth(2, 0.5).resample(ds), W);
		}
		return l;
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
		// Real meanders repeat every ~11 channel widths; more curvature packs them a little tighter.
		double lambda = W * (13 - 4 * p.curvature);
		// swing angle of a sine-generated curve; aimed high because damping and control points flatten some of it
		double sinuosity = 1 + 0.8 * Math.min(1.6, p.meandering);
		double omega = 2.2 * Math.sqrt((sinuosity - 1) / sinuosity);
		double phase = 2 * Math.PI * noise.n1(5.3);
		double[] h = new double[n];
		for (int i = 0; i < n; i++) h[i] = dem.ground(l.x[i], l.z[i]);
		int k = Math.max(2, (int) (4 * W / Math.max(1e-6, s[n - 1] / (n - 1))));
		double[] swing = new double[n], across = new double[n], forward = new double[n];
		double[] nx = new double[n], nz = new double[n], ox = new double[n], oz = new double[n];
		for (int i = 0; i < n; i++) {
			nx[i] = l.nx(i); nz[i] = l.nz(i);
			int a = Math.max(0, i - k), b = Math.min(n - 1, i + k);
			double grad = Math.abs(h[b] - h[a]) / Math.max(1e-6, s[b] - s[a]);
			double slopeF = Mth2.clamp(1 - grad * 8, 0.25, 1);
			double env = 0.6 + 0.4 * Mth2.smoothstep(-0.35, 0.3, noise.n1(s[i] / (lambda * 3) + 3.1));
			// no two bends alike: wavelength and swing drift slowly along the river
			if (i > 0) phase += 2 * Math.PI * (s[i] - s[i - 1]) / (lambda * (1 + 0.55 * noise.n1(s[i] / lambda + 13.2)));
			double[] b2 = bend(phase, omega * (1 + 0.45 * noise.n1(s[i] / lambda + 7.7)));
			double weight = lambda * env * slopeF * anchorWeight(l.x[i], l.z[i], cx, cz, anchorR);
			double along = b2[0] * weight, off = b2[1] * weight;
			// do not swing into valley walls: stop where the ground starts to climb
			double clear = 0;
			for (int q = 1; q <= 6; q++) {
				double f = q / 6.0;
				if (dem.ground(l.x[i] + nx[i] * off * f, l.z[i] + nz[i] * off * f) - h[i] > hill(p)) break;
				clear = f;
			}
			swing[i] = clear;
			across[i] = off;
			forward[i] = along;
		}
		// ease in and out of the narrow places instead of kinking
		for (int pass = 0; pass < 2 * k; pass++) {
			double[] t = swing.clone();
			for (int i = 1; i < n - 1; i++) t[i] = Math.min(swing[i], 0.25 * swing[i - 1] + 0.5 * swing[i] + 0.25 * swing[i + 1]);
			swing = t;
		}
		for (int i = 0; i < n; i++) {
			double off = across[i] * swing[i], along = forward[i] * swing[i];
			ox[i] = l.x[i] + nx[i] * off + l.tx(i) * along;
			oz[i] = l.z[i] + nz[i] * off + l.tz(i) * along;
		}
		Line out = new Line(ox, oz).smooth(2, 0.5).resample(spacing(p));
		for (int i = 0; i < 4; i++) out = relaxTightBends(out, p.avgWidth).resample(spacing(p));
		return out;
	}

	/**
	 * Sine-generated curve (Langbein-Leopold) with Kinoshita's third harmonic, which leans bends upstream as
	 * real ones do. Returns {along, across} offsets from a straight course, as fractions of one wavelength.
	 */
	private static double[] bend(double phase, double omega) {
		int steps = 64;
		double t = phase / (2 * Math.PI);
		t -= Math.floor(t);
		double sumX = 0, sumZ = 0, x = 0, z = 0, half = 0;
		double[] cos = new double[steps], sin = new double[steps];
		for (int i = 0; i < steps; i++) {
			double f = 2 * Math.PI * (i + 0.5) / steps;
			double a = omega * Math.sin(f) + omega * omega * omega * (Math.cos(3 * f) / 32 - Math.sin(3 * f) / 192);
			cos[i] = Math.cos(a);
			sin[i] = Math.sin(a);
			sumX += cos[i];
			sumZ += sin[i];
		}
		for (int i = 0; i < steps; i++) {
			double part = Mth2.clamp(t * steps - i, 0, 1);
			x += part * (cos[i] - sumX / steps);
			z += part * (sin[i] - sumZ / steps);
			if (i < steps / 2) half += sin[i] - sumZ / steps;
		}
		// divide by the chord (sumX) so one repeat of the pattern spans one wavelength
		double k = 1 / Math.max(0.25 * steps, sumX);
		return new double[] { x * k, (z - half / 2) * k };
	}

	private static Line migrate(Line l, double[] cx, double[] cz, RiverParams p, CoarseDem dem, double anchorR,
			double chord, int iters, Result res, Cancel cancel) {
		double W = p.avgWidth;
		double ds = spacing(p);
		double rate = 0.05 + 0.06 * p.curvature;
		// a river stops growing bends once it reaches the sinuosity that the Meandering setting asks for
		double targetSinuosity = 1 + 0.65 * Math.min(1.6, p.meandering);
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
			if (it % 2 == 1) m = cutoff(m, cx, cz, p, dem, anchorR, res);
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
	private static Line cutoff(Line l, double[] cx, double[] cz, RiverParams p, CoarseDem dem, double anchorR, Result res) {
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
							if (s[i] - s[j] > gapMin && Math.hypot(l.x[i] - l.x[j], l.z[i] - l.z[j]) < neck
									&& dem.ground((l.x[i] + l.x[j]) / 2, (l.z[i] + l.z[j]) / 2) - dem.ground(l.x[i], l.z[i]) < hill(p)) {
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
