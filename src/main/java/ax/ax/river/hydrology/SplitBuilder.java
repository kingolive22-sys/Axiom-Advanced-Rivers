package ax.ax.river.hydrology;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Line;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.CoarseDem;

import java.util.ArrayList;
import java.util.List;

/**
 * Channel splitting. Creates (a) braided belts of interlaced threads that repeatedly split and merge,
 * (b) island windows where the main channel divides in two and rejoins, and (c) oxbow lakes from the
 * meander cutoffs. The main reach keeps its centerline but loses width where its flow has been
 * handed to threads.
 */
public final class SplitBuilder {
	private SplitBuilder() {}

	public static boolean isBraided(RiverParams p) {
		return p.branching >= 0.75f;
	}

	public static List<Reach> build(Reach main, RiverParams p, CoarseDem dem, Noise noise) {
		ArrayList<Reach> out = new ArrayList<>();
		if (isBraided(p)) braided(main, p, noise, out);
		else if (p.branching > 0.12f) islands(main, p, dem, noise, out);
		return out;
	}

	private static Reach thread(Reach main, double[] offset, double[] width, double depthF) {
		int n = main.line.n;
		double[] x = new double[n], z = new double[n];
		for (int i = 0; i < n; i++) {
			x[i] = main.line.x[i] + main.line.nx(i) * offset[i];
			z[i] = main.line.z[i] + main.line.nz(i) * offset[i];
		}
		Reach r = new Reach(Reach.Kind.THREAD, new Line(x, z));
		r.parent = main;
		r.parentIdx = 0;
		r.flat = true;
		for (int i = 0; i < n; i++) {
			r.width[i] = width[i];
			r.depthF[i] = Math.min(main.depthF[i] * depthF, 1.0);
		}
		return r;
	}

	private static void braided(Reach main, RiverParams p, Noise noise, List<Reach> out) {
		int n = main.line.n;
		int threads = 2 + (int) Math.round((p.branching - 0.5) * 4); // 3..4 at full branching
		threads = Math.max(2, Math.min(4, threads));
		double[] belt = main.width.clone();
		for (int k = 0; k < threads; k++) {
			double q = threads == 1 ? 0 : -0.7 + 1.4 * k / (threads - 1);
			double[] off = new double[n], w = new double[n];
			for (int i = 0; i < n; i++) {
				double s = main.arc[i];
				double b = belt[i] * 0.5 * 0.92;
				double env = 0.2 + 0.8 * Mth2.smoothstep(-0.25, 0.55, noise.n1(s / (belt[i] * 9) + 30 + k * 7.3));
				double wander = noise.n1(s / (belt[i] * (1.3 + 0.45 * k)) + 50 + k * 13.7);
				off[i] = b * Mth2.clamp(q + 0.95 * wander, -1, 1) * (0.55 + 0.45 * env);
				w[i] = Math.max(2.0, belt[i] * 0.36 / threads * (1 + 0.35 * noise.n1(s / (belt[i] * 3) + 70 + k)) * 1.25);
			}
			out.add(thread(main, off, w, 0.85));
		}
		for (int i = 0; i < n; i++) main.width[i] = 0; // the belt is carried entirely by the threads
	}

	/** Both arms of an island need room: no hillside within reach of either side. */
	private static boolean openGround(Reach main, double centre, double half, CoarseDem dem) {
		for (int i = 0; i < main.line.n; i++) {
			if (Math.abs(main.arc[i] - centre) > half) continue;
			double base = dem.ground(main.line.x[i], main.line.z[i]), off = 1.6 * main.width[i];
			for (int side = -1; side <= 1; side += 2) {
				for (double f = 0.5; f <= 1; f += 0.5) {
					if (dem.ground(main.line.x[i] + main.line.nx(i) * off * f * side, main.line.z[i] + main.line.nz(i) * off * f * side) > base + 7) return false;
				}
			}
		}
		return true;
	}

	private static void islands(Reach main, RiverParams p, CoarseDem dem, Noise noise, List<Reach> out) {
		int n = main.line.n;
		double L = main.length(), W = p.avgWidth;
		int count = (int) Math.min(8, Math.round(p.branching * L / (30 * W)));
		if (count < 1 && p.branching > 0.3 && L > 25 * W) count = 1;
		Rng rng = new Rng(Rng.sub(p.seed, 23));
		ArrayList<double[]> windows = new ArrayList<>();
		for (int tries = 0; tries < count * 8 && windows.size() < count; tries++) {
			double hl = W * rng.range(2.5, 5);
			double c = rng.range(hl + 4 * W, Math.max(hl + 4 * W + 1, L - hl - 4 * W));
			boolean clash = false;
			for (double[] w : windows) if (Math.abs(w[0] - c) < w[1] + hl + 3 * W) clash = true;
			if (!clash && c + hl < L && openGround(main, c, hl, dem)) windows.add(new double[] { c, hl });
		}
		if (windows.isEmpty()) return;
		double[] bump = new double[n];
		for (int i = 0; i < n; i++) {
			for (double[] w : windows) {
				double u = (main.arc[i] - (w[0] - w[1])) / (2 * w[1]);
				if (u > 0 && u < 1) bump[i] = Math.max(bump[i], Math.pow(Math.sin(Math.PI * u), 2));
			}
		}
		double[] origW = main.width.clone();
		double sepScale = 0.75 + 0.55 * p.islandFrequency;
		double[] offA = new double[n], offB = new double[n], wA = new double[n], wB = new double[n];
		for (int i = 0; i < n; i++) {
			double sep = origW[i] * sepScale * bump[i];
			double asym = 1 + 0.25 * noise.n1(main.arc[i] / (W * 4) + 90);
			offA[i] = sep * asym;
			offB[i] = -sep / asym;
			double tw = origW[i] * 0.68 * Mth2.clamp(1.25 * bump[i], 0, 1);
			wA[i] = tw < 2.0 ? 0 : tw;
			wB[i] = tw < 2.0 ? 0 : tw * (0.9 + 0.2 * noise.n1(main.arc[i] / (W * 3) + 33));
			main.width[i] = origW[i] * Mth2.clamp(1 - 1.15 * bump[i], 0, 1);
			if (main.width[i] < 2.0) main.width[i] = 0;
		}
		out.add(thread(main, offA, wA, 0.9));
		out.add(thread(main, offB, wB, 0.9));
	}

	/**
	 * Oxbow lakes left behind by earlier courses of the river: horseshoe loops on level ground beside the channel,
	 * their two ends pointing at the bank they were cut off from.
	 */
	public static List<Line> abandonedLoops(Reach main, List<Reach> others, RiverParams p, CoarseDem dem) {
		ArrayList<Line> out = new ArrayList<>();
		double W = p.avgWidth, L = main.length();
		if (p.oxbowLakes < 0.02 || L < 15 * W) return out;
		int want = (int) Math.max(1, Math.round(p.oxbowLakes * L / (28 * W)));
		Rng rng = new Rng(Rng.sub(p.seed, 29));
		ArrayList<double[]> centres = new ArrayList<>();
		for (int tries = 0; tries < want * 60 && out.size() < want; tries++) {
			int i = (int) rng.range(main.line.n * 0.08, main.line.n * 0.92);
			double side = rng.nextDouble() < 0.5 ? -1 : 1, size = rng.range(1.5, 2.3) * W, lean = rng.range(-0.35, 0.35);
			double stretch = rng.range(0.75, 1.05), squash = rng.range(-0.12, 0.12);
			double tx = main.line.tx(i), tz = main.line.tz(i), nx = main.line.nx(i) * side, nz = main.line.nz(i) * side;
			double off = main.width[i] * 0.5 + 0.9 * W + 0.85 * size;
			double cx = main.line.x[i] + nx * off, cz = main.line.z[i] + nz * off;
			boolean ok = true;
			for (double[] c : centres) if (Math.hypot(c[0] - cx, c[1] - cz) < 7 * W) ok = false;
			int m = 40;
			double[] x = new double[m], z = new double[m];
			double base = dem.ground(main.line.x[i], main.line.z[i]);
			for (int q = 0; q < m && ok; q++) {
				double a = Math.toRadians(-145 + 290.0 * q / (m - 1));
				double out1 = size * Math.cos(a), along = size * stretch * (Math.sin(a) + squash * Math.sin(2 * a)) + lean * out1;
				x[q] = cx + nx * out1 + tx * along;
				z[q] = cz + nz * out1 + tz * along;
				double h = dem.ground(x[q], z[q]);
				if (h < base - 2.5 || h > base + 4 || !dem.isValidAt(x[q], z[q]) || dem.waterAt(x[q], z[q]) != CoarseDem.NO_WATER) ok = false;
				if (ok && !clear(main, x[q], z[q], 0.75 * W)) ok = false;
				for (Reach r : others) if (ok && !clear(r, x[q], z[q], 0.75 * W)) ok = false;
			}
			if (!ok) continue;
			centres.add(new double[] { cx, cz });
			out.add(new Line(x, z));
		}
		return out;
	}

	private static boolean clear(Reach r, double x, double z, double gap) {
		for (int i = 0; i < r.line.n; i++) {
			if (Math.hypot(r.line.x[i] - x, r.line.z[i] - z) < r.width[i] * 0.5 + gap) return false;
		}
		return true;
	}

	/** Abandoned meander loops become shallow, disconnected oxbow lakes. */
	public static List<Reach> oxbows(Reach main, List<Line> loops, RiverParams p) {
		ArrayList<Reach> out = new ArrayList<>();
		for (Line raw : loops) {
			double ds = Mth2.clamp(p.avgWidth * 0.35, 1.0, 8.0);
			Line l = raw.smooth(3, 0.5).resample(ds);
			Reach r = new Reach(Reach.Kind.OXBOW, l);
			r.parent = main;
			r.flat = true;
			for (int i = 0; i < l.n; i++) {
				double u = l.n == 1 ? 0 : (double) i / (l.n - 1);
				double w = p.avgWidth * 0.6 * Math.pow(Math.sin(Math.PI * u), 0.6);
				r.width[i] = w < 2.0 ? 0 : w;
				r.depthF[i] = 0.35;
			}
			out.add(r);
		}
		return out;
	}
}
