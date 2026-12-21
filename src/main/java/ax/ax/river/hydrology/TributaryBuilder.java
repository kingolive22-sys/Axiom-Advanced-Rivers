package ax.ax.river.hydrology;

import ax.ax.river.core.Cancel;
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
 * Builds tributaries from the real drainage network: cells that drain directly into the river and have
 * a large upstream catchment become confluences, and each tributary is traced upstream along the
 * highest-accumulation inflow until its catchment gets too small. Widths follow sqrt(discharge), and
 * tributaries may have their own (smaller) tributaries.
 */
public final class TributaryBuilder {
	private TributaryBuilder() {}

	public static List<Reach> build(Reach main, RiverParams p, CoarseDem dem, FlowAnalysis flow, Noise noise, Cancel cancel) {
		ArrayList<Reach> out = new ArrayList<>();
		if (p.tributaryFrequency < 0.02) return out;
		boolean[] used = new boolean[dem.nx * dem.nz];
		int depth = p.complexity > 0.45 ? 2 : 1;
		grow(main, p, dem, flow, noise, used, out, 1, depth, cancel);
		return out;
	}

	private static void grow(Reach parent, RiverParams p, CoarseDem dem, FlowAnalysis flow, Noise noise, boolean[] used,
			List<Reach> out, int level, int maxLevel, Cancel cancel) {
		int nx = dem.nx, nz = dem.nz;
		int[] owner = new int[nx * nz];
		java.util.Arrays.fill(owner, -1);
		Line pl = parent.line;
		for (int i = 0; i < pl.n; i++) {
			double hw = Math.max(parent.width[i], 1) * 0.5;
			int rad = (int) Math.ceil(hw / dem.cell);
			int ci = dem.cellI(pl.x[i]), cj = dem.cellJ(pl.z[i]);
			for (int dj = -rad; dj <= rad; dj++) {
				for (int di = -rad; di <= rad; di++) {
					int a = ci + di, b = cj + dj;
					if (!dem.inside(a, b)) continue;
					int k = dem.idx(a, b);
					if (owner[k] < 0) owner[k] = i;
					used[k] = true;
				}
			}
		}
		// candidate confluences: dry cells that drain straight into the parent channel
		ArrayList<int[]> cands = new ArrayList<>();
		int maxAcc = 1;
		for (int k = 0; k < nx * nz; k++) {
			if (owner[k] >= 0 || !dem.valid[k] || dem.water[k] != CoarseDem.NO_WATER) continue;
			int t = flow.dir[k];
			if (t < 0 || owner[t] < 0) continue;
			cands.add(new int[] { flow.acc[k], k, owner[t] });
			maxAcc = Math.max(maxAcc, flow.acc[k]);
		}
		if (cands.isEmpty()) return;
		cands.sort((a, b) -> a[0] != b[0] ? Integer.compare(b[0], a[0]) : Integer.compare(a[1], b[1]));

		double L = parent.length();
		double W = Math.max(parent.width[parent.line.n / 2], p.avgWidth * 0.6);
		double levelScale = level == 1 ? 1.0 : 0.45;
		int maxCount = (int) Math.round(p.tributaryFrequency * (L / (14 * W)) * 1.5 * levelScale);
		maxCount = Math.max(0, Math.min(level == 1 ? 14 : 5, maxCount));
		if (maxCount == 0 && p.tributaryFrequency > 0.1 && level == 1) maxCount = 1;
		double accThr = Math.max(6, maxAcc * 0.04 * (1 - 0.7 * p.tributaryFrequency) * (1.2 - 0.6 * p.drainageInfluence));
		double minSpacing = Math.max(10 * W, L / (maxCount + 1.0) * 0.6) * (level == 1 ? 1 : 0.5);
		ArrayList<Double> takenArc = new ArrayList<>();
		ArrayList<Reach> created = new ArrayList<>();
		for (int[] c : cands) {
			if (created.size() >= maxCount) break;
			cancel.check();
			if (c[0] < accThr) break;
			double arc = parent.arc[c[2]];
			boolean ok = true;
			for (double t : takenArc) if (Math.abs(t - arc) < minSpacing) { ok = false; break; }
			if (!ok || used[c[1]]) continue;
			Reach r = trace(parent, c, maxAcc, p, dem, flow, noise, used, accThr);
			if (r == null) continue;
			takenArc.add(arc);
			created.add(r);
		}
		out.addAll(created);
		if (level < maxLevel) {
			for (Reach r : created) {
				if (r.length() > 12 * p.avgWidth * 0.5) grow(r, p, dem, flow, noise, used, out, level + 1, maxLevel, cancel);
			}
		}
	}

	private static Reach trace(Reach parent, int[] cand, int maxAcc, RiverParams p, CoarseDem dem, FlowAnalysis flow,
			Noise noise, boolean[] used, double accThr) {
		int nx = dem.nx;
		ArrayList<Integer> cells = new ArrayList<>();
		int cur = cand[1];
		double Wp = Math.max(parent.width[cand[2]], 2);
		double maxLen = p.avgWidth * (20 + 60 * p.drainageInfluence) * (0.5 + p.tributaryFrequency);
		double srcAcc = Math.max(2, accThr * 0.25);
		double len = 0;
		cells.add(cur);
		while (len < maxLen) {
			int best = -1;
			for (int d = 0; d < 8; d++) {
				int a = cur % nx + FlowAnalysis.di(d), b = cur / nx + FlowAnalysis.dj(d);
				if (!dem.inside(a, b)) continue;
				int m = dem.idx(a, b);
				if (flow.dir[m] != cur || used[m] || !dem.valid[m]) continue;
				if (best < 0 || flow.acc[m] > flow.acc[best] || (flow.acc[m] == flow.acc[best] && m < best)) best = m;
			}
			if (best < 0 || flow.acc[best] < srcAcc) break;
			cells.add(best);
			len += dem.cell * 1.2;
			cur = best;
		}
		if (cells.size() < 4) return null;
		for (int k : cells) used[k] = true;

		int m = cells.size();
		double[] px = new double[m + 1], pz = new double[m + 1];
		for (int q = 0; q < m; q++) {
			int k = cells.get(m - 1 - q); // source first
			px[q] = dem.sampleX(k % nx);
			pz[q] = dem.sampleZ(k / nx);
		}
		px[m] = parent.line.x[cand[2]];
		pz[m] = parent.line.z[cand[2]];
		double ratio = Mth2.clamp(Math.sqrt(cand[0] / (maxAcc * 1.5)), 0.28, 0.7);
		double wMouth = Math.max(2.5, Wp * ratio);
		double ds = Mth2.clamp(wMouth * 0.45, 1.0, 8.0);
		Line l = new Line(px, pz).smooth(5, 0.5).resample(ds).smooth(2, 0.5);
		// tributaries wander a little
		double[] s = l.arc();
		double[] x = l.x.clone(), z = l.z.clone();
		double lam = wMouth * 9;
		for (int i = 1; i < l.n - 1; i++) {
			double off = 0.9 * wMouth * p.meandering * noise.n1(s[i] / lam + cand[1] * 0.013) * Mth2.smoothstep(0, 5 * wMouth, s[l.n - 1] - s[i]);
			x[i] += l.nx(i) * off;
			z[i] += l.nz(i) * off;
		}
		l = new Line(x, z).smooth(2, 0.5);

		// reject streams that simply run alongside the parent instead of draining into it
		int near = 0, counted = 0;
		double nearR = 6 * Math.max(wMouth, Wp * 0.5);
		for (int i = 0; i < l.n; i++) {
			if (s[l.n - 1] - s[i] < 5 * wMouth) continue;
			counted++;
			double dmin = Double.MAX_VALUE;
			for (int q = 0; q < parent.line.n; q += 2) {
				dmin = Math.min(dmin, Math.hypot(l.x[i] - parent.line.x[q], l.z[i] - parent.line.z[q]));
			}
			if (dmin < nearR) near++;
		}
		if (counted > 0 && near > 0.35 * counted) {
			for (int k : cells) used[k] = false;
			return null;
		}

		Reach r = new Reach(Reach.Kind.TRIBUTARY, l);
		r.parent = parent;
		r.parentIdx = cand[2];
		int n = l.n;
		for (int i = 0; i < n; i++) {
			double f = n == 1 ? 1 : (double) i / (n - 1); // 0 source .. 1 mouth
			int ci = Math.min(m - 1, Math.max(0, (int) Math.round((1 - f) * (m - 1))));
			double accRatio = Math.sqrt(flow.acc[cells.get(ci)] / (double) Math.max(1, cand[0]));
			double w = wMouth * Mth2.clamp(accRatio, 0.2, 1.0);
			w *= 0.45 + 0.55 * Mth2.smoothstep(0, 3 * wMouth, r.arc[i]);
			r.width[i] = Math.max(2.0, w);
			r.depthF[i] = Mth2.clamp(Math.pow(r.width[i] / Math.max(1e-3, p.avgWidth), 0.6), 0.3, 0.9);
		}
		// the last sample sits on the parent centerline
		r.width[n - 1] = Math.max(r.width[n - 1], wMouth);
		return r;
	}
}
