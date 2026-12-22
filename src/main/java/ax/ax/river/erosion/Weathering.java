package ax.ax.river.erosion;

import ax.ax.river.core.Mth2;
import ax.ax.river.core.Noise;
import ax.ax.river.core.RiverParams;

import java.util.stream.IntStream;

/**
 * Breaks up the smooth sides of a fresh cut the way rain and frost do: gullies running down to the water, harder
 * layers standing out as ledges, and uneven ground in between. Works on the cut only, in proportion to its depth,
 * so untouched land stays untouched. Runs after the smoother (which would erase it) and before erosion (which
 * softens it).
 */
public final class Weathering {
	private Weathering() {}

	private static final int LOCKED = Grid.WET | Grid.SILL | Grid.SEAL | Grid.BAR | Grid.LAKE | Grid.NOEDIT;
	private static final double LAYER = 3;

	public static void run(Grid g, RiverParams p, Noise noise) {
		double strength = 0.4 + 1.1 * p.erosionStrength;
		if (p.erosionStrength < 0.01) return;
		IntStream.range(0, g.h.length).parallel().forEach(t -> {
			if (g.h[t] == null) return;
			int tx = g.tx0 + t % g.ntx, tz = g.tz0 + t / g.ntx;
			for (int k = 0; k < Grid.TS * Grid.TS; k++) {
				float h = g.h[t][k];
				if (Float.isNaN(h) || (g.flag[t][k] & LOCKED) != 0) continue;
				double cut = g.orig[t][k] - h;
				if (cut < 0.75) continue;
				int x = (tx << Grid.SH) + (k & Grid.MASK), z = (tz << Grid.SH) + (k >> Grid.SH);
				double wobble = 2.5 * noise.n2(x * 0.12, z * 0.12), along = g.along[t][k] + wobble;
				// a gully wherever the noise crosses zero, so they are narrow, irregular and never evenly spaced
				double gully = Math.pow(Math.max(0, 1 - 3.2 * Math.abs(noise.n1(along / 11 + 7))), 1.5);
				double v = h - strength * gully * Math.min(4, 0.8 * cut);
				v += strength * 1.5 * noise.n2(x * 0.19 + 60, z * 0.19) * Mth2.clamp(cut / 2, 0, 1);
				double rock = Mth2.smoothstep(3, 7, cut) * Mth2.smoothstep(-0.2, 0.3, noise.n2(x * 0.05 + 15, z * 0.05));
				if (rock > 0) {
					double tilt = v + 1.5 * noise.n2(x * 0.03, z * 0.03 + 90), layer = Math.floor(tilt / LAYER);
					double f = tilt / LAYER - layer;
					double ledge = (layer + Mth2.smoothstep(0.5, 0.95, f)) * LAYER - tilt + v;
					v = Mth2.lerp(v, ledge, Mth2.clamp(0.8 * strength * rock, 0, 0.85));
				}
				v = Math.min(v, g.orig[t][k]);
				g.h[t][k] = g.base[t][k] = (float) (h + (v - h) * g.fall[t][k]);
			}
		});
	}
}
