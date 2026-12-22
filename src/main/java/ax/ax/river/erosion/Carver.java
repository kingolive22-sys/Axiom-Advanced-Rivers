package ax.ax.river.erosion;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.core.RiverParams.BedStyle;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.ColumnStore;

import java.util.List;
import java.util.stream.IntStream;

/**
 * Rasterises the river system into the working grid. Every cell finds its nearest channel (distance to
 * the channel bank, not to the centerline, so wide and narrow channels blend correctly) and then gets a
 * height from a geomorphic cross-section:
 *
 *  channel  - asymmetric: thalweg pushed towards the cut bank, steep cut bank, shallow point bar on the
 *             inside of bends (exposed as a sandbar when it is high enough), pools at bends
 *  bank     - slope controlled by Bank Slope, steeper on the outer bank
 *  floodplain - near-flat surface just above the water, wider on the inside of bends, keeping some
 *             of the natural relief according to Terrain Influence
 *  valley wall - graded slope back up to the natural terrain, with the total cut softly limited by
 *             Valley Depth
 */
public final class Carver {
	private Carver() {}

	public static Grid carve(SegmentIndex seg, ColumnStore store, RiverParams p, Noise noise, Cancel cancel) {
		int minTx = Integer.MAX_VALUE, minTz = Integer.MAX_VALUE, maxTx = Integer.MIN_VALUE, maxTz = Integer.MIN_VALUE;
		for (long k : seg.byTile.keySet()) {
			minTx = Math.min(minTx, ColumnStore.keyX(k)); maxTx = Math.max(maxTx, ColumnStore.keyX(k));
			minTz = Math.min(minTz, ColumnStore.keyZ(k)); maxTz = Math.max(maxTz, ColumnStore.keyZ(k));
		}
		if (seg.byTile.isEmpty()) return new Grid(0, 0, 1, 1);
		Grid grid = new Grid(minTx, minTz, maxTx - minTx + 1, maxTz - minTz + 1);
		// allocation is sequential, filling is parallel
		long[] keys = seg.byTile.keySet().stream().mapToLong(Long::longValue).sorted().toArray();
		for (long k : keys) grid.allocate(ColumnStore.keyX(k), ColumnStore.keyZ(k));
		IntStream.range(0, keys.length).parallel().forEach(ti -> {
			cancel.check();
			long key = keys[ti];
			fillTile(grid, seg, store, p, noise, ColumnStore.keyX(key), ColumnStore.keyZ(key), seg.byTile.get(key));
		});
		return grid;
	}

	private static byte bedMat(BedStyle style, double depthFrac, double n, boolean inner) {
		switch (style) {
			case ROCK:
				return depthFrac > 0.55 ? (n > 0.2 ? Mat.COBBLE : Mat.STONE) : (n > -0.1 ? Mat.GRAVEL : Mat.COBBLE);
			case GRAVEL:
				return n > 0.45 ? Mat.SAND : Mat.GRAVEL;
			case SAND_GRAVEL:
				return depthFrac > 0.5 ? (n > 0.1 ? Mat.GRAVEL : Mat.SAND) : (n > 0.5 ? Mat.GRAVEL : Mat.SAND);
			case MUD_SAND:
				return depthFrac > 0.6 ? (n > 0.0 ? Mat.CLAY : Mat.MUD) : (inner || n > 0.3 ? Mat.SAND : Mat.MUD);
			case SAND:
			default:
				return depthFrac > 0.7 && n > 0.5 ? Mat.GRAVEL : Mat.SAND;
		}
	}

	private static byte shoreMat(BedStyle style, double n) {
		switch (style) {
			case ROCK: return n > 0.1 ? Mat.COBBLE : Mat.GRAVEL;
			case GRAVEL: return n > 0.5 ? Mat.SAND : Mat.GRAVEL;
			case MUD_SAND: return n > 0.2 ? Mat.MUD : Mat.SAND;
			default: return Mat.SAND;
		}
	}

	private static void fillTile(Grid grid, SegmentIndex seg, ColumnStore store, RiverParams p, Noise noise, int tx, int tz, int[] segs) {
		int ti = grid.tileIndex(tx, tz);
		float[] H = grid.h[ti], B = grid.base[ti], O = grid.orig[ti], FA = grid.fall[ti];
		short[] Wt = grid.w[ti];
		int[] F = grid.flag[ti];
		byte[] M = grid.mat[ti];
		ColumnStore.Tile src = store.tile(tx, tz);
		int x0 = tx << Grid.SH, z0 = tz << Grid.SH;
		BedStyle style = p.bedStyle;
		double[] bestEdge = new double[Grid.TS * Grid.TS];
		int[] bestG = new int[Grid.TS * Grid.TS];
		double[] bestT = new double[Grid.TS * Grid.TS], bestLat = new double[Grid.TS * Grid.TS];
		java.util.Arrays.fill(bestEdge, Double.MAX_VALUE);
		java.util.Arrays.fill(bestG, -1);

		for (int g : segs) {
			double ax = seg.ax[g], az = seg.az[g], dx = seg.bx[g] - ax, dz = seg.bz[g] - az;
			double l2 = dx * dx + dz * dz, len = Math.sqrt(l2);
			double R = seg.radius[g];
			int cx0 = Math.max(0, (int) Math.floor(Math.min(ax, seg.bx[g]) - R - x0));
			int cx1 = Math.min(Grid.TS - 1, (int) Math.ceil(Math.max(ax, seg.bx[g]) + R - x0));
			int cz0 = Math.max(0, (int) Math.floor(Math.min(az, seg.bz[g]) - R - z0));
			int cz1 = Math.min(Grid.TS - 1, (int) Math.ceil(Math.max(az, seg.bz[g]) + R - z0));
			for (int lz = cz0; lz <= cz1; lz++) {
				for (int lx = cx0; lx <= cx1; lx++) {
					double px = x0 + lx + 0.5, pz = z0 + lz + 0.5;
					double t = l2 < 1e-12 ? 0 : Mth2.clamp(((px - ax) * dx + (pz - az) * dz) / l2, 0, 1);
					double qx = ax + dx * t, qz = az + dz * t;
					double d = Math.hypot(px - qx, pz - qz);
					double hw = seg.hwA[g] + (seg.hwB[g] - seg.hwA[g]) * t;
					double edge = d - hw;
					int k = lz * Grid.TS + lx;
					if (edge < bestEdge[k] && d <= R) {
						bestEdge[k] = edge;
						bestG[k] = g;
						bestT[k] = t;
						double cross = dx * (pz - qz) - dz * (px - qx); // >0: cell is on the left of travel direction
						bestLat[k] = len < 1e-9 ? d : (cross >= 0 ? d : -d);
					}
				}
			}
		}

		for (int lz = 0; lz < Grid.TS; lz++) {
			for (int lx = 0; lx < Grid.TS; lx++) {
				int k = lz * Grid.TS + lx;
				int x = x0 + lx, z = z0 + lz;
				if (src == null || !src.valid[k]) {
					H[k] = Float.NaN; B[k] = Float.NaN; O[k] = Float.NaN; F[k] = Grid.NOEDIT;
					continue;
				}
				double T = src.ground[k];
				H[k] = (float) T;
				O[k] = (float) T;
				int g = bestG[k];
				if (g < 0 || src.water[k] != ColumnStore.INVALID) {
					// untouched ground, or an existing lake/ocean: never build banks through open water
					B[k] = (float) T;
					continue;
				}

				Reach r = seg.reach[g];
				int i = seg.idx[g];
				double t = bestT[k], lat = bestLat[k], edge = bestEdge[k];
				double hw = seg.hwA[g] + (seg.hwB[g] - seg.hwA[g]) * t;
				double wFull = 2 * hw;
				int Wl = r.water[t < 0.5 ? i : i + 1];
				double Wf = r.waterF[i] + (r.waterF[i + 1] - r.waterF[i]) * t;
				double depthF = r.depthF[i] + (r.depthF[i + 1] - r.depthF[i]) * t;
				double kappa = r.curv[i] + (r.curv[i + 1] - r.curv[i]) * t;
				boolean lake = !Double.isNaN(r.lake[t < 0.5 ? i : i + 1]);
				double b = Mth2.clamp(Math.abs(kappa) * wFull * 2.5, 0, 1);
				if (r.flat) b *= 0.4;
				boolean inner = lat * kappa > 0;
				double nA = noise.n2(x * 0.11, z * 0.11);
				double nB = noise.n2(x * 0.045 + 40, z * 0.045 - 17);
				double fpw = seg.fpw[g], vd = seg.vd[g];
				double hOut = T;
				double fallW = 1.0;
				int flags = 0;
				byte mat = Mat.KEEP;
				short wOut = Grid.NO_W;

				if (edge <= 0) {
					double shift = -Math.signum(kappa) * 0.3 * b * hw;
					double u = lat >= shift ? (lat - shift) / Math.max(1e-3, hw - shift) : (shift - lat) / Math.max(1e-3, hw + shift);
					u = Mth2.clamp(Math.abs(u), 0, 1);
					double pw = inner ? 1.5 : 2.6;
					double D = Math.min(p.maxDepth * depthF * (1 + 0.35 * b), p.maxDepth * 1.3);
					D = Math.max(D, 1.0);
					double dep = D * (1 - Math.pow(u, pw));
					dep += 0.3 * Math.min(1, D) * nA;
					if (inner && b > 0.3 && r.kind != Reach.Kind.OXBOW) {
						double bar = p.barFrequency * b * D * 1.15 * Mth2.smoothstep(0.2, 1.0, Math.abs(lat) / Math.max(1e-3, hw)) * (0.65 + 0.35 * nB);
						dep -= bar;
					}
					if (dep >= 0.5) {
						double bed = Wl - Math.max(1.0, dep);
						hOut = bed;
						flags |= Grid.WET;
						wOut = (short) Wl;
						if (lake) flags |= Grid.LAKE;
						mat = bedMat(style, dep / D, nA, inner);
					} else {
						hOut = Wl + Mth2.clamp(0.3 - dep * 0.4, 0, 1.0);
						flags |= Grid.BAR;
						mat = shoreMat(style, nA);
					}
				} else {
					double e = edge;
					boolean outer = !inner && b > 0.15;
					double floodH = 1.0 + 1.1 * (0.5 + 0.5 * nB) + (outer ? 1.6 * b : 0);
					double Fl = Wf + floodH;
					double slope = p.bankSlope * (outer ? 1 + 1.2 * b : 1 - 0.35 * b);
					slope = Math.max(0.15, slope);
					double bankRun = (Fl - Wf) / slope;
					double bankTarget = Math.min(Fl, Wf + 0.5 + e * slope);
					double fp = fpw * (1 + 0.5 * b * (inner ? 1 : -0.5)) * (0.7 + 0.6 * (0.5 + 0.5 * nB));
					// Against a mountain or cliff the river only undercuts the foot: the higher the ground, the
					// narrower the flat strip beside the water and the steeper the slope left standing above it.
					double excess = Math.max(0, T - Fl - 3);
					fp /= 1 + excess / 5;
					double res = Mth2.clamp(T - Fl, -2, 2) * 0.35 * p.terrainInfluence;
					double cutOverride = 0;
					if (e <= fp) {
						double target = bankTarget + res * Mth2.smoothstep(bankRun, bankRun + 3, e);
						double raiseLimit = 3 * (1 - Mth2.smoothstep(0.6 * fp, fp, e));
						target = Math.min(target, T + raiseLimit);
						target = Math.max(target, Wl);
						if (T > target) {
							double cut = T - target;
							target = T - vd * Math.tanh(cut / vd);
						}
						hOut = target;
						if (e <= 3.5) flags |= Grid.BANK;
						else flags |= Grid.FLOOD;
					} else {
						double wr = p.wallRatio * (0.85 + 0.3 * nB) / (1 + excess / 8);
						double fpLevel = Fl + res;
						double lowered = fpLevel + (e - fp) / wr;
						if (T > lowered) {
							double cut = T - lowered;
							hOut = T - vd * Math.tanh(cut / vd);
							cutOverride = cut;
						} else {
							hOut = T;
						}
						flags |= Grid.VALLEY;
					}
					// fade every dry change to zero at 'reach' so the edit area has no edge and no cliff
					double fallInner = Math.max(4.0, 0.4 * p.reach);
					fallW = e <= fallInner ? 1.0 : 1.0 - Mth2.smoothstep(fallInner, Math.max(fallInner + 1, p.reach), e);
					hOut = T - fallW * (T - hOut);
					if (hOut < T - 0.5 || hOut > T + 0.5) {
						double dh = T - hOut;
						if (e <= 2.5 + 2 * nA) mat = shoreMat(style, nA + 0.3);
						else if (dh >= 5 && (style == BedStyle.ROCK || style == BedStyle.GRAVEL) && e > fp) mat = Mat.STONE;
						else if (e <= 6 && style != BedStyle.ROCK && nA > 0.35) mat = Mat.COARSE;
					} else if (e <= 1.5 && hOut <= Wl + 1.5) {
						mat = shoreMat(style, nA);
					}
					if (cutOverride > 0 && cutOverride > 12 && style == BedStyle.ROCK) mat = Mat.STONE;
				}
				H[k] = (float) hOut;
				B[k] = (float) hOut;
				FA[k] = (float) fallW;
				Wt[k] = wOut;
				F[k] = flags;
				M[k] = mat;
			}
		}
	}
}
