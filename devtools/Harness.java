import ax.ax.river.core.*;
import ax.ax.river.generate.*;
import ax.ax.river.geometry.Reach;
import ax.ax.river.terrain.*;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;

/** Dev-only harness: synthetic world -> full pipeline -> PNG renders + invariant checks. */
public class Harness {
	static final Noise N = new Noise(777);
	static final int SEA = 62;

	static int ground(int x, int z) {
		double h = 86 - 0.0165 * x + 0.004 * (z - 500) + 9 * N.fbm2(x / 140.0, z / 140.0, 4) + 2.5 * N.fbm2(x / 35.0, z / 35.0, 2);
		// a broad valley running west-east to give the river somewhere to live
		h -= 7 * Math.exp(-Math.pow((z - 520) / 140.0, 2));
		return (int) Math.floor(h);
	}
	static int water(int x, int z) { return ground(x, z) < SEA ? SEA : ColumnStore.INVALID; }

	static CoarseDem coarse(RiverGenerator.Region r) {
		CoarseDem d = new CoarseDem(r.x0(), r.z0(), r.cell(), r.nx(), r.nz());
		for (int j = 0; j < d.nz; j++) for (int i = 0; i < d.nx; i++) {
			int x = d.sampleX(i), z = d.sampleZ(j);
			int w = water(x, z);
			d.set(i, j, true, ground(x, z), w == ColumnStore.INVALID ? CoarseDem.NO_WATER : w);
		}
		return d;
	}

	static ColumnStore fine(Set<Long> tiles) {
		ColumnStore s = new ColumnStore();
		for (long k : tiles) {
			int tx = ColumnStore.keyX(k), tz = ColumnStore.keyZ(k);
			for (int lz = 0; lz < 32; lz++) for (int lx = 0; lx < 32; lx++) {
				int x = tx * 32 + lx, z = tz * 32 + lz;
				int g = ground(x, z), w = water(x, z);
				s.put(x, z, true, g, w, Math.max(g, w == ColumnStore.INVALID ? g : w) + 1, 0);
			}
		}
		return s;
	}

	static GenerationResult run(double[] cx, double[] cz, RiverParams ui, boolean draft, long[] ms) {
		long t0 = System.nanoTime();
		RiverParams p = ui.effective();
		RiverGenerator.Region reg = RiverGenerator.coarseRegion(cx, cz, p);
		CoarseDem dem = coarse(reg);
		RiverModel m = RiverGenerator.buildModel(cx, cz, p, dem, new Cancel());
		ColumnStore st = fine(m.tiles());
		GenerationResult r = RiverGenerator.carve(m, st, draft, new Cancel());
		ms[0] = (System.nanoTime() - t0) / 1_000_000;
		ms[1] = st.tileCount();
		return r;
	}

	static int leaks(GenerationResult r) {
		Map<Long, int[]> edit = new HashMap<>();
		for (int i = 0; i < r.count; i++) edit.put(((long) r.x[i] << 32) ^ (r.z[i] & 0xFFFFFFFFL), new int[] { r.g1[i], r.water[i] });
		int bad = 0;
		for (int i = 0; i < r.count; i++) {
			if (r.water[i] == ColumnStore.INVALID) continue;
			int W = r.water[i];
			int[][] nb = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };
			for (int[] d : nb) {
				int x = r.x[i] + d[0], z = r.z[i] + d[1];
				int[] e = edit.get(((long) x << 32) ^ (z & 0xFFFFFFFFL));
				int g = e != null ? e[0] : ground(x, z);
				int w = e != null ? e[1] : water(x, z);
				boolean viol = (w == ColumnStore.INVALID) ? g < W : w < W;
				if (viol) { bad++; if (System.getenv("LEAKDBG") != null && bad <= 12) System.out.printf("  leak at (%d,%d) W=%d  nb(%d,%d) ground=%d water=%s edited=%b ownGround=%d%n", r.x[i], r.z[i], W, x, z, g, w == ColumnStore.INVALID ? "none" : String.valueOf(w), e != null, r.g1[i]); }
			}
		}
		return bad;
	}

	static void render(GenerationResult r, String file, int x0, int z0, int x1, int z1, int scale) {
		int w = (x1 - x0) / scale, h = (z1 - z0) / scale;
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		int[][] G = new int[x1 - x0 + 2][z1 - z0 + 2];
		int[][] Wt = new int[x1 - x0 + 2][z1 - z0 + 2];
		for (int x = x0; x < x1 + 2; x++) for (int z = z0; z < z1 + 2; z++) {
			G[x - x0][z - z0] = ground(x, z); Wt[x - x0][z - z0] = water(x, z);
		}
		for (int i = 0; i < r.count; i++) {
			int x = r.x[i] - x0, z = r.z[i] - z0;
			if (x < 0 || z < 0 || x >= x1 - x0 + 2 || z >= z1 - z0 + 2) continue;
			G[x][z] = r.g1[i]; Wt[x][z] = r.water[i];
		}
		for (int py = 0; py < h; py++) for (int px = 0; px < w; px++) {
			int x = px * scale, z = py * scale;
			int g = G[x][z];
			double sh = (G[x][z] - G[Math.min(x + 1, G.length - 1)][z]) * 0.9 + (G[x][z] - G[x][Math.min(z + 1, G[0].length - 1)]) * 0.9;
			double light = Math.max(0.35, Math.min(1.25, 0.9 + sh * 0.11));
			int rr, gg, bb;
			if (Wt[x][z] != ColumnStore.INVALID) {
				double d = Math.min(8, Wt[x][z] - g) / 8.0;
				rr = (int) (70 - 50 * d); gg = (int) (150 - 80 * d); bb = (int) (230 - 60 * d);
			} else {
				double t = Math.max(0, Math.min(1, (g - 58) / 30.0));
				rr = (int) ((95 + 70 * t) * light); gg = (int) ((150 - 20 * t) * light); bb = (int) ((70 + 50 * t) * light);
			}
			img.setRGB(px, py, (clamp(rr) << 16) | (clamp(gg) << 8) | clamp(bb));
		}
		try { ImageIO.write(img, "png", new File(file)); } catch (Exception e) { throw new RuntimeException(e); }
	}
	static int clamp(int v) { return Math.max(0, Math.min(255, v)); }

	public static void main(String[] a) throws Exception {
		String name = a[0];
		RiverPreset preset = RiverPreset.valueOf(a[1]);
		RiverParams p = RiverParams.forPreset(preset);
		if (a.length > 2) p.seed = Long.parseLong(a[2]);
		double[] cx = { 120, 650, 1250 }, cz = { 420, 560, 520 };
		if (preset == RiverPreset.MOUNTAIN_STREAM) { cx = new double[] { 150, 520 }; cz = new double[] { 450, 540 }; }
		long[] ms = new long[2];
		GenerationResult r = run(cx, cz, p, false, ms);
		int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
		for (int i = 0; i < r.count; i++) { minX = Math.min(minX, r.x[i]); maxX = Math.max(maxX, r.x[i]); minZ = Math.min(minZ, r.z[i]); maxZ = Math.max(maxZ, r.z[i]); }
		int sc = Math.max(1, (maxX - minX) / 1400);
		render(r, "/tmp/" + name + ".png", minX - 10, minZ - 10, maxX + 10, maxZ + 10, sc);
		String crop = System.getenv("CROP");
		if (crop != null) { String[] c = crop.split(","); render(r, "/tmp/" + name + "_zoom.png", Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]), 1); }
		long sum1 = r.checksum();
		GenerationResult r2 = run(cx, cz, p, false, new long[2]);
		RiverParams q = p.copy(); q.seed = p.seed + 1;
		GenerationResult r3 = run(cx, cz, q, false, new long[2]);
		System.out.printf("%s: %d ms, %d tiles, %d columns edited, main length %.0f, tribs %d, oxbows %d, threads %d, leaks %d, deterministic %b, seedChanges %b%n",
			name, ms[0], ms[1], r.count, r.mainLength, r.tributaryCount, r.oxbowCount, r.threadCount, leaks(r), sum1 == r2.checksum(), sum1 != r3.checksum());
		for (String w : r.warnings) System.out.println("  warning: " + w);
	}
}
