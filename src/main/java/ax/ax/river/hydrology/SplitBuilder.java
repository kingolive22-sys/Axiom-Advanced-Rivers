package ax.ax.river.hydrology;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Line;
import ax.ax.river.geometry.Reach;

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

	public static List<Reach> build(Reach main, RiverParams p, Noise noise) {
		ArrayList<Reach> out = new ArrayList<>();
		if (isBraided(p)) braided(main, p, noise, out);
		else if (p.branching > 0.12f) islands(main, p, noise, out);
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

	private static void islands(Reach main, RiverParams p, Noise noise, List<Reach> out) {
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
			if (!clash && c + hl < L) windows.add(new double[] { c, hl });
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
				double w = p.avgWidth * 0.55 * Math.pow(Math.sin(Math.PI * u), 0.6);
				r.width[i] = w < 2.0 ? 0 : w;
				r.depthF[i] = 0.35;
			}
			out.add(r);
		}
		return out;
	}
}
