package ax.ax.river.erosion;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.RiverParams;

import java.util.stream.IntStream;

/** Thermal (talus) relaxation: material slides off slopes steeper than the angle of repose. Jacobi style, so it is order independent. */
public final class ThermalErosion {
	private ThermalErosion() {}

	private static final int LOCKED = Grid.WET | Grid.SILL | Grid.SEAL | Grid.BAR | Grid.LAKE | Grid.NOEDIT;

	public static void run(Grid g, RiverParams p, int iterations, Cancel cancel) {
		double talus = p.bankSlope > 1.0 ? 1.8 : 1.2 + 0.6 * p.bankSlope;
		if (p.bedStyle == RiverParams.BedStyle.ROCK) talus += 0.8;
		int nt = g.ntx * g.ntz;
		float[][] delta = new float[nt][];
		for (int it = 0; it < iterations; it++) {
			cancel.check();
			final double tl = talus;
			IntStream.range(0, nt).parallel().forEach(t -> {
				if (g.h[t] == null) return;
				if (delta[t] == null) delta[t] = new float[Grid.TS * Grid.TS];
				int tx = g.tx0 + t % g.ntx, tz = g.tz0 + t / g.ntx;
				for (int k = 0; k < Grid.TS * Grid.TS; k++) {
					int x = (tx << Grid.SH) + (k & Grid.MASK), z = (tz << Grid.SH) + (k >> Grid.SH);
					int f = g.flag[t][k];
					float hc = g.h[t][k];
					if (Float.isNaN(hc) || (f & Grid.NOEDIT) != 0) { delta[t][k] = 0; continue; }
					double d = 0;
					int[] ox = { 1, -1, 0, 0 }, oz = { 0, 0, 1, -1 };
					for (int q = 0; q < 4; q++) {
						float hn = g.h(x + ox[q], z + oz[q]);
						if (Float.isNaN(hn)) continue;
						int fn = g.flag(x + ox[q], z + oz[q]);
						double diff = hc - hn;
						// a cell gives material away when higher, receives when lower; locked cells never change
						if ((f & LOCKED) == 0 && diff > tl && (fn & LOCKED) == 0) d -= 0.2 * (diff - tl);
						if ((f & LOCKED) == 0 && -diff > tl && (fn & LOCKED) == 0) d += 0.2 * (-diff - tl);
					}
					delta[t][k] = (float) d;
				}
			});
			IntStream.range(0, nt).parallel().forEach(t -> {
				if (g.h[t] == null) return;
				for (int k = 0; k < Grid.TS * Grid.TS; k++) if (!Float.isNaN(g.h[t][k])) g.h[t][k] += delta[t][k];
			});
		}
	}
}
