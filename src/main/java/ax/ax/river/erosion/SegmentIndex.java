package ax.ax.river.erosion;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.RiverParams;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.ColumnStore;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Flattens every channel segment of every reach and indexes them by 32x32 tile, so each tile can be
 * rasterised independently (and therefore in parallel and deterministically). Also determines the set of
 * tiles that the river can possibly touch, which is what the world scanner has to read.
 */
public final class SegmentIndex {
	public int count;
	public Reach[] reach;
	public int[] idx;
	public double[] ax, az, bx, bz, hwA, hwB, radius, fpw, vd;
	public final Map<Long, int[]> byTile = new HashMap<>();

	public static double influenceRadius(double hw, double fpw, double vd, RiverParams p) {
		double bankRun = 3.5 / Math.max(0.2, p.bankSlope);
		double full = hw + bankRun + fpw * 1.8 + vd * p.wallRatio * 1.35 + 6;
		return Math.min(full, hw + p.reach); // never touch terrain farther than 'reach' blocks from the bank
	}

	public static SegmentIndex build(List<Reach> reaches, RiverParams p) {
		SegmentIndex s = new SegmentIndex();
		int total = 0;
		for (Reach r : reaches) total += Math.max(0, r.line.n - 1);
		s.reach = new Reach[total];
		s.idx = new int[total];
		s.ax = new double[total]; s.az = new double[total]; s.bx = new double[total]; s.bz = new double[total];
		s.hwA = new double[total]; s.hwB = new double[total]; s.radius = new double[total];
		s.fpw = new double[total]; s.vd = new double[total];
		int c = 0;
		for (Reach r : reaches) {
			double sizeF;
			switch (r.kind) {
				case MAIN -> sizeF = 1.0;
				case TRIBUTARY -> sizeF = 0.0; // computed per segment below
				case THREAD -> sizeF = 1.0;
				default -> sizeF = 0.3;
			}
			for (int i = 0; i < r.line.n - 1; i++) {
				double wa = r.width[i], wb = r.width[i + 1];
				if (Math.max(wa, wb) < 1.0) continue;
				double sf = r.kind == Reach.Kind.TRIBUTARY
					? Mth2.clamp(Math.sqrt(Math.max(wa, wb) / Math.max(1.0, p.avgWidth)), 0.3, 1.1)
					: sizeF;
				s.reach[c] = r; s.idx[c] = i;
				s.ax[c] = r.line.x[i]; s.az[c] = r.line.z[i]; s.bx[c] = r.line.x[i + 1]; s.bz[c] = r.line.z[i + 1];
				s.hwA[c] = wa * 0.5; s.hwB[c] = wb * 0.5;
				s.fpw[c] = p.floodplainWidth * sf;
				s.vd[c] = Math.max(1.0, p.valleyDepth * sf);
				s.radius[c] = influenceRadius(Math.max(s.hwA[c], s.hwB[c]), s.fpw[c], s.vd[c], p);
				c++;
			}
		}
		s.count = c;
		ArrayList<Integer>[] unused = null;
		HashMap<Long, ArrayList<Integer>> tmp = new HashMap<>();
		for (int g = 0; g < c; g++) {
			double R = s.radius[g];
			int tx0 = (int) Math.floor((Math.min(s.ax[g], s.bx[g]) - R) / ColumnStore.TS);
			int tx1 = (int) Math.floor((Math.max(s.ax[g], s.bx[g]) + R) / ColumnStore.TS);
			int tz0 = (int) Math.floor((Math.min(s.az[g], s.bz[g]) - R) / ColumnStore.TS);
			int tz1 = (int) Math.floor((Math.max(s.az[g], s.bz[g]) + R) / ColumnStore.TS);
			for (int tz = tz0; tz <= tz1; tz++) {
				for (int tx = tx0; tx <= tx1; tx++) {
					double cx = (tx + 0.5) * ColumnStore.TS, cz = (tz + 0.5) * ColumnStore.TS;
					double d = distToSegment(cx, cz, s.ax[g], s.az[g], s.bx[g], s.bz[g]);
					if (d <= R + ColumnStore.TS * 0.7072) {
						tmp.computeIfAbsent(ColumnStore.key(tx, tz), k -> new ArrayList<>()).add(g);
					}
				}
			}
		}
		for (Map.Entry<Long, ArrayList<Integer>> e : tmp.entrySet()) {
			int[] a = new int[e.getValue().size()];
			for (int i = 0; i < a.length; i++) a[i] = e.getValue().get(i);
			s.byTile.put(e.getKey(), a);
		}
		return s;
	}

	public static double distToSegment(double px, double pz, double ax, double az, double bx, double bz) {
		double dx = bx - ax, dz = bz - az;
		double l2 = dx * dx + dz * dz;
		double t = l2 < 1e-12 ? 0 : Mth2.clamp(((px - ax) * dx + (pz - az) * dz) / l2, 0, 1);
		return Math.hypot(px - (ax + dx * t), pz - (az + dz * t));
	}
}
