package ax.ax.river.erosion;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;

import java.util.ArrayList;

/**
 * Particle-based hydraulic erosion (rain droplets that pick up and drop sediment while running downhill)
 * restricted to dry valley/bank cells. It roughens carved slopes into natural gullies and drops alluvium
 * on the floodplain. Single threaded and seeded, so the result is deterministic.
 */
public final class HydraulicErosion {
	private HydraulicErosion() {}

	private static final int LOCKED = Grid.WET | Grid.SILL | Grid.SEAL | Grid.BAR | Grid.LAKE | Grid.NOEDIT;

	public static void run(Grid g, RiverParams p, double quality, Cancel cancel) {
		ArrayList<int[]> starts = new ArrayList<>();
		for (int tz = g.tz0; tz < g.tz0 + g.ntz; tz++) {
			for (int tx = g.tx0; tx < g.tx0 + g.ntx; tx++) {
				int t = g.tileIndex(tx, tz);
				if (g.h[t] == null) continue;
				for (int k = 0; k < Grid.TS * Grid.TS; k++) {
					int f = g.flag[t][k];
					if ((f & LOCKED) == 0 && (f & (Grid.VALLEY | Grid.BANK)) != 0 && !Float.isNaN(g.h[t][k])) {
						starts.add(new int[] { (tx << Grid.SH) + (k & Grid.MASK), (tz << Grid.SH) + (k >> Grid.SH) });
					}
				}
			}
		}
		if (starts.isEmpty()) return;
		int drops = (int) Math.min(250_000, starts.size() * 0.25 * p.erosionStrength * quality);
		if (drops < 1) return;
		Rng rng = new Rng(Rng.sub(p.seed, 31));
		double strength = 0.15 + 0.5 * p.erosionStrength;
		double maxErode = 1.0 + 3.0 * p.erosionStrength, maxDeposit = 1.5;
		for (int d = 0; d < drops; d++) {
			if ((d & 2047) == 0) cancel.check();
			int[] s = starts.get(rng.nextInt(starts.size()));
			double px = s[0] + rng.nextDouble(), pz = s[1] + rng.nextDouble();
			double dx = 0, dz = 0, speed = 1, water = 1, sed = 0;
			for (int life = 0; life < 32; life++) {
				int ix = (int) Math.floor(px), iz = (int) Math.floor(pz);
				double fx = px - ix, fz = pz - iz;
				float h00 = g.h(ix, iz), h10 = g.h(ix + 1, iz), h01 = g.h(ix, iz + 1), h11 = g.h(ix + 1, iz + 1);
				if (Float.isNaN(h00) || Float.isNaN(h10) || Float.isNaN(h01) || Float.isNaN(h11)) break;
				double gx = (h10 - h00) * (1 - fz) + (h11 - h01) * fz;
				double gz = (h01 - h00) * (1 - fx) + (h11 - h10) * fx;
				double h = h00 * (1 - fx) * (1 - fz) + h10 * fx * (1 - fz) + h01 * (1 - fx) * fz + h11 * fx * fz;
				dx = dx * 0.1 - gx * 0.9;
				dz = dz * 0.1 - gz * 0.9;
				double len = Math.hypot(dx, dz);
				if (len < 1e-6) {
					double a = rng.nextDouble() * Math.PI * 2;
					dx = Math.cos(a); dz = Math.sin(a);
				} else { dx /= len; dz /= len; }
				double nx = px + dx, nz = pz + dz;
				int jx = (int) Math.floor(nx), jz = (int) Math.floor(nz);
				float n00 = g.h(jx, jz), n10 = g.h(jx + 1, jz), n01 = g.h(jx, jz + 1), n11 = g.h(jx + 1, jz + 1);
				if (Float.isNaN(n00) || Float.isNaN(n10) || Float.isNaN(n01) || Float.isNaN(n11)) break;
				if ((g.flag(jx, jz) & Grid.WET) != 0) break; // entered the river: sediment is carried away
				double gxn = nx - jx, gzn = nz - jz;
				double nh = n00 * (1 - gxn) * (1 - gzn) + n10 * gxn * (1 - gzn) + n01 * (1 - gxn) * gzn + n11 * gxn * gzn;
				double dh = nh - h;
				double cap = Math.max(-dh, 0.02) * speed * water * 4;
				if (sed > cap || dh > 0) {
					double dep = dh > 0 ? Math.min(dh, sed) : (sed - cap) * 0.3;
					sed -= dep;
					bump(g, ix, iz, fx, fz, dep, maxDeposit, maxErode);
				} else {
					double er = Math.min((cap - sed) * 0.3 * strength, -dh);
					er = Math.min(er, 0.6);
					sed += erodeBrush(g, ix, iz, fx, fz, er, maxErode);
				}
				speed = Math.sqrt(Math.max(0, speed * speed - dh * 4));
				water *= 0.98;
				px = nx; pz = nz;
				if (speed < 0.01) break;
			}
		}
	}

	private static boolean free(Grid g, int x, int z) {
		return (g.flag(x, z) & LOCKED) == 0 && !Float.isNaN(g.h(x, z));
	}

	private static void bump(Grid g, int ix, int iz, double fx, double fz, double amount, double maxDep, double maxEr) {
		double[] w = { (1 - fx) * (1 - fz), fx * (1 - fz), (1 - fx) * fz, fx * fz };
		int[] ox = { 0, 1, 0, 1 }, oz = { 0, 0, 1, 1 };
		for (int c = 0; c < 4; c++) {
			int x = ix + ox[c], z = iz + oz[c];
			if (!free(g, x, z)) continue;
			float nv = (float) (g.h(x, z) + amount * w[c]);
			g.setH(x, z, Math.min(nv, g.base(x, z) + (float) maxDep));
		}
	}

	private static double erodeBrush(Grid g, int ix, int iz, double fx, double fz, double amount, double maxEr) {
		double taken = 0, wsum = 0;
		double[] ws = new double[9];
		int c = 0;
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++, c++) {
				double dist = Math.hypot(dx - (fx - 0.5), dz - (fz - 0.5));
				ws[c] = Math.max(0, 1.6 - dist);
				wsum += ws[c];
			}
		}
		c = 0;
		for (int dz = -1; dz <= 1; dz++) {
			for (int dx = -1; dx <= 1; dx++, c++) {
				int x = ix + dx, z = iz + dz;
				if (!free(g, x, z) || ws[c] <= 0) continue;
				double take = amount * ws[c] / wsum;
				float nv = (float) Math.max(g.h(x, z) - take, g.base(x, z) - maxEr);
				taken += g.h(x, z) - nv;
				g.setH(x, z, nv);
			}
		}
		return taken;
	}
}
