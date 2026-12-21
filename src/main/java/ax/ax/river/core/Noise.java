package ax.ax.river.core;

/** Seeded gradient noise (1D and 2D). Immutable after construction, safe to share between threads. */
public final class Noise {
	private final int[] perm = new int[512];
	private final double[] g1 = new double[256];
	private final double[] gx = new double[256];
	private final double[] gz = new double[256];

	public Noise(long seed) {
		Rng r = new Rng(seed);
		int[] p = new int[256];
		for (int i = 0; i < 256; i++) p[i] = i;
		for (int i = 255; i > 0; i--) {
			int j = r.nextInt(i + 1);
			int t = p[i]; p[i] = p[j]; p[j] = t;
		}
		for (int i = 0; i < 512; i++) perm[i] = p[i & 255];
		for (int i = 0; i < 256; i++) {
			g1[i] = r.nextDouble() * 2 - 1;
			double a = r.nextDouble() * Math.PI * 2;
			gx[i] = Math.cos(a);
			gz[i] = Math.sin(a);
		}
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6 - 15) + 10);
	}

	/** Smooth 1D noise in roughly [-1, 1]. */
	public double n1(double x) {
		int xi = (int) Math.floor(x);
		double xf = x - xi;
		double a = g1[perm[xi & 255]] * xf;
		double b = g1[perm[(xi + 1) & 255]] * (xf - 1);
		double v = (a + (b - a) * fade(xf)) * 2.0;
		return Math.max(-1, Math.min(1, v));
	}

	/** Smooth 2D noise in roughly [-1, 1]. */
	public double n2(double x, double z) {
		int xi = (int) Math.floor(x), zi = (int) Math.floor(z);
		double xf = x - xi, zf = z - zi;
		int h00 = perm[perm[xi & 255] + (zi & 255)];
		int h10 = perm[perm[(xi + 1) & 255] + (zi & 255)];
		int h01 = perm[perm[xi & 255] + ((zi + 1) & 255)];
		int h11 = perm[perm[(xi + 1) & 255] + ((zi + 1) & 255)];
		double d00 = gx[h00] * xf + gz[h00] * zf;
		double d10 = gx[h10] * (xf - 1) + gz[h10] * zf;
		double d01 = gx[h01] * xf + gz[h01] * (zf - 1);
		double d11 = gx[h11] * (xf - 1) + gz[h11] * (zf - 1);
		double u = fade(xf), v = fade(zf);
		double a = d00 + (d10 - d00) * u;
		double b = d01 + (d11 - d01) * u;
		double r = (a + (b - a) * v) * 1.41;
		return Math.max(-1, Math.min(1, r));
	}

	public double fbm1(double x, int octaves) {
		double sum = 0, amp = 1, norm = 0, f = 1;
		for (int i = 0; i < octaves; i++) {
			sum += amp * n1(x * f + i * 17.31);
			norm += amp;
			amp *= 0.5;
			f *= 2.03;
		}
		return sum / norm;
	}

	public double fbm2(double x, double z, int octaves) {
		double sum = 0, amp = 1, norm = 0, f = 1;
		for (int i = 0; i < octaves; i++) {
			sum += amp * n2(x * f + i * 31.7, z * f - i * 11.3);
			norm += amp;
			amp *= 0.5;
			f *= 2.03;
		}
		return sum / norm;
	}
}
