package ax.ax.river.hydrology;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.Mth2;
import ax.ax.river.core.RiverParams;
import ax.ax.river.erosion.SegmentIndex;
import ax.ax.river.geometry.Line;
import ax.ax.river.terrain.CoarseDem;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Turns the user's control points into a terrain-aware guide path. Between control points an A* search
 * on the coarse DEM prefers low ground, penalises slope and especially climbing, and is confined to a
 * band around the user's drawn path (the band grows with Elevation Sensitivity). A single control point
 * is routed downhill along the steepest drainage path instead.
 */
public final class PathPlanner {
	private PathPlanner() {}

	/** Band half-width in blocks that the planner may deviate from the drawn path. */
	public static double bandRadius(RiverParams p) {
		return 80 + 200 * p.elevationSensitivity + 3 * p.avgWidth;
	}

	public static Line plan(double[] cx, double[] cz, RiverParams p, CoarseDem dem, FlowAnalysis flow, List<String> warnings, Cancel cancel) {
		double ds = Math.max(dem.cell, Math.min(10, p.avgWidth * 0.45));
		int last = cx.length - 1;
		if (p.followToWater) {
			Line tail = toWater(cx[last], cz[last], p, dem, flow, ds, warnings, cancel);
			return last == 0 ? tail : join(between(cx, cz, p, dem, ds, cancel), tail).resample(ds);
		}
		if (last == 0) return downhill(cx[0], cz[0], p, dem, flow, ds);
		return between(cx, cz, p, dem, ds, cancel);
	}

	private static Line join(Line a, Line b) {
		double[] x = java.util.Arrays.copyOf(a.x, a.n + b.n - 1), z = java.util.Arrays.copyOf(a.z, a.n + b.n - 1);
		System.arraycopy(b.x, 1, x, a.n, b.n - 1);
		System.arraycopy(b.z, 1, z, a.n, b.n - 1);
		return new Line(x, z);
	}

	private static Line between(double[] cx, double[] cz, RiverParams p, CoarseDem ground, double ds, Cancel cancel) {
		CoarseDem dem = ground.widened(0.35 * p.avgWidth);
		Line guide = Line.catmullRom(cx, cz, Math.max(1, dem.cell));
		if (p.elevationSensitivity < 0.03) return guide.resample(ds);

		double band = bandRadius(p);
		ArrayList<double[]> out = new ArrayList<>();
		for (int s = 0; s < cx.length - 1; s++) {
			cancel.check();
			Line seg = Line.catmullRom(new double[] { cx[s], cx[s + 1] }, new double[] { cz[s], cz[s + 1] }, Math.max(1, dem.cell));
			List<double[]> path = astar(cx[s], cz[s], cx[s + 1], cz[s + 1], band, p.elevationSensitivity, dem, cancel);
			if (path == null) path = toList(seg);
			if (s > 0 && !path.isEmpty()) path.remove(0);
			out.addAll(path);
		}
		double[] px = new double[out.size()], pz = new double[out.size()];
		for (int i = 0; i < px.length; i++) { px[i] = out.get(i)[0]; pz[i] = out.get(i)[1]; }
		// exact control points
		px[0] = cx[0]; pz[0] = cz[0]; px[px.length - 1] = cx[cx.length - 1]; pz[pz.length - 1] = cz[cz.length - 1];
		Line l = new Line(px, pz).smooth(6, 0.5).resample(ds).smooth(4, 0.5);
		// keep the interior control points exactly on the line
		return pinControls(l, cx, cz);
	}

	/** Moves the sample nearest to every control point onto it, then relaxes the neighbourhood. */
	public static Line pinControls(Line l, double[] cx, double[] cz) {
		double[] x = l.x.clone(), z = l.z.clone();
		for (int c = 0; c < cx.length; c++) {
			int best = 0;
			double bd = Double.MAX_VALUE;
			for (int i = 0; i < l.n; i++) {
				double d = Math.hypot(l.x[i] - cx[c], l.z[i] - cz[c]);
				if (d < bd) { bd = d; best = i; }
			}
			x[best] = cx[c]; z[best] = cz[c];
		}
		return new Line(x, z);
	}

	private static List<double[]> toList(Line l) {
		ArrayList<double[]> r = new ArrayList<>();
		for (int i = 0; i < l.n; i++) r.add(new double[] { l.x[i], l.z[i] });
		return r;
	}

	/**
	 * Cheapest way from A to B. Every cell remembers the lowest ground its path has crossed so far: water cannot
	 * climb back up, so any higher ground from there on has to be dug through, and digging is what costs most.
	 * That makes the river go around mountains and find the gaps between them.
	 */
	private static List<double[]> astar(double ax, double az, double bx, double bz, double band, double sens, CoarseDem dem, Cancel cancel) {
		int nx = dem.nx, nz = dem.nz;
		int sI = Math.max(0, Math.min(nx - 1, dem.cellI(ax)));
		int sJ = Math.max(0, Math.min(nz - 1, dem.cellJ(az)));
		int eI = Math.max(0, Math.min(nx - 1, dem.cellI(bx)));
		int eJ = Math.max(0, Math.min(nz - 1, dem.cellJ(bz)));
		int start = dem.idx(sI, sJ), goal = dem.idx(eI, eJ);

		float[] g = new float[nx * nz];
		int[] from = new int[nx * nz];
		boolean[] closed = new boolean[nx * nz];
		java.util.Arrays.fill(g, Float.MAX_VALUE);
		java.util.Arrays.fill(from, -1);
		PriorityQueue<long[]> pq = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
		g[start] = 0;
		float[] low = new float[nx * nz];
		low[start] = dem.valid[start] ? dem.h[start] : Float.MAX_VALUE;
		double dig = 0.4 + 0.6 * sens;
		pq.add(new long[] { 0, start });
		int expanded = 0;
		while (!pq.isEmpty()) {
			long[] top = pq.poll();
			int k = (int) top[1];
			if (closed[k]) continue;
			closed[k] = true;
			if (k == goal) break;
			if ((++expanded & 1023) == 0) cancel.check();
			int i = k % nx, j = k / nx;
			for (int d = 0; d < 8; d++) {
				int a = i + FlowAnalysis.di(d), b = j + FlowAnalysis.dj(d);
				if (!dem.inside(a, b)) continue;
				int m = dem.idx(a, b);
				if (closed[m]) continue;
				double dev = SegmentIndex.distToSegment(dem.sampleX(a), dem.sampleZ(b), ax, az, bx, bz);
				if (dev > band) continue;
				double dist = dem.cell * ((FlowAnalysis.di(d) != 0 && FlowAnalysis.dj(d) != 0) ? 1.4142 : 1.0);
				double hk = dem.valid[k] ? dem.h[k] : dem.h[m], hm = dem.valid[m] ? dem.h[m] : hk;
				double slope = (hm - hk) / dist;       // positive = climbing
				double c = dist * (1 + 7 * sens * Math.abs(slope) + 30 * sens * Math.max(0, slope));
				c += dist * dig * Math.max(0, hm - low[k] - 1);
				double dv = dev / band;
				c *= 1 + dv * dv;
				if (!dem.valid[m]) c *= 20;
				float ng = g[k] + (float) c;
				if (ng < g[m]) {
					g[m] = ng;
					from[m] = k;
					low[m] = Math.min(low[k], (float) hm);
					double heur = Math.hypot(a - eI, b - eJ) * dem.cell;
					pq.add(new long[] { (long) ((ng + heur) * 1024), m });
				}
			}
		}
		if (from[goal] < 0 && goal != start) return null;
		ArrayList<double[]> rev = new ArrayList<>();
		for (int k = goal; k != -1; k = from[k]) rev.add(new double[] { dem.sampleX(k % nx), dem.sampleZ(k / nx) });
		java.util.Collections.reverse(rev);
		rev.set(0, new double[] { ax, az });
		rev.set(rev.size() - 1, new double[] { bx, bz });
		return rev;
	}

	/** Single control point: follow the steepest drainage path downhill for roughly riverLength blocks. */
	private static Line downhill(double x, double z, RiverParams p, CoarseDem dem, FlowAnalysis flow, double ds) {
		int i = Math.max(0, Math.min(dem.nx - 1, dem.cellI(x)));
		int j = Math.max(0, Math.min(dem.nz - 1, dem.cellJ(z)));
		int k = dem.idx(i, j);
		ArrayList<double[]> pts = new ArrayList<>();
		pts.add(new double[] { x, z });
		double len = 0;
		double[] last = pts.get(0);
		int guard = dem.nx * dem.nz;
		while (flow.dir[k] >= 0 && len < p.riverLength && guard-- > 0) {
			k = flow.dir[k];
			double px = dem.sampleX(k % dem.nx), pz = dem.sampleZ(k / dem.nx);
			len += Math.hypot(px - last[0], pz - last[1]);
			last = new double[] { px, pz };
			pts.add(last);
		}
		if (pts.size() < 3) {
			// nothing to flow into (flat or edge): head in +x so the user still gets something
			pts.add(new double[] { x + p.riverLength * 0.5, z });
		}
		double[] px = new double[pts.size()], pz = new double[pts.size()];
		for (int q = 0; q < px.length; q++) { px[q] = pts.get(q)[0]; pz[q] = pts.get(q)[1]; }
		return new Line(px, pz).smooth(8, 0.5).resample(ds).smooth(3, 0.5);
	}

	/**
	 * Follows the drainage from (x, z) down to the nearest water body it leads to. Shallow hollows on the way are
	 * crossed; in a hollow too deep to spill out of, the river ends at the lowest point instead.
	 */
	private static Line toWater(double x, double z, RiverParams p, CoarseDem dem, FlowAnalysis flow, double ds, List<String> warnings, Cancel cancel) {
		int nx = dem.nx;
		int k = dem.idx(Math.max(0, Math.min(nx - 1, dem.cellI(x))), Math.max(0, Math.min(dem.nz - 1, dem.cellJ(z))));
		double maxPit = Math.max(8, 2 * p.maxDepth);
		ArrayList<double[]> pts = new ArrayList<>();
		pts.add(new double[] { x, z });
		String end = flow.foundWater ? null : "No water found in range: the river just runs downhill. Raise the water search distance or load more chunks.";
		while (!flow.outlet[k] && flow.dir[k] >= 0) {
			if (flow.depressionDepth(k) > maxPit) {
				int low = lowestInHollow(k, dem, flow);
				List<double[]> down = astar(dem.sampleX(k % nx), dem.sampleZ(k / nx), dem.sampleX(low % nx), dem.sampleZ(low / nx), 200, 1, dem, cancel);
				if (down != null) pts.addAll(down);
				end = "The river reached a deep hollow with no way out, so it ends at the lowest point in a pond.";
				break;
			}
			k = flow.dir[k];
			pts.add(new double[] { dem.sampleX(k % nx), dem.sampleZ(k / nx) });
		}
		if (end != null) warnings.add(end);
		if (pts.size() == 1) pts.add(new double[] { x + 4, z });
		double[] px = new double[pts.size()], pz = new double[pts.size()];
		for (int q = 0; q < px.length; q++) { px[q] = pts.get(q)[0]; pz[q] = pts.get(q)[1]; }
		return new Line(px, pz).smooth(8, 0.5).resample(ds).smooth(3, 0.5);
	}

	private static int lowestInHollow(int start, CoarseDem dem, FlowAnalysis flow) {
		boolean[] seen = new boolean[dem.nx * dem.nz];
		java.util.ArrayDeque<Integer> q = new java.util.ArrayDeque<>();
		q.add(start);
		seen[start] = true;
		int low = start;
		while (!q.isEmpty()) {
			int k = q.poll();
			if (dem.h[k] < dem.h[low]) low = k;
			for (int d = 0; d < 8; d++) {
				int a = k % dem.nx + FlowAnalysis.di(d), b = k / dem.nx + FlowAnalysis.dj(d);
				if (!dem.inside(a, b)) continue;
				int m = dem.idx(a, b);
				if (seen[m] || !dem.valid[m] || flow.depressionDepth(m) < 0.5) continue;
				seen[m] = true;
				q.add(m);
			}
		}
		return low;
	}

	/** Clamps helper used by callers that need a sane scan region. */
	public static double clamp(double v, double a, double b) {
		return Mth2.clamp(v, a, b);
	}
}
