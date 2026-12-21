package ax.ax.river.geometry;

/** A 2D polyline (x/z block coordinates) with the geometric helpers river generation needs. */
public final class Line {
	public final double[] x, z;
	public final int n;

	public Line(double[] x, double[] z) {
		this.x = x; this.z = z; this.n = x.length;
	}

	public double[] arc() {
		double[] s = new double[n];
		for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
		return s;
	}

	public double length() {
		double l = 0;
		for (int i = 1; i < n; i++) l += Math.hypot(x[i] - x[i - 1], z[i] - z[i - 1]);
		return l;
	}

	/** Evenly spaced resampling (both end points preserved). */
	public Line resample(double ds) {
		double[] s = arc();
		double total = s[n - 1];
		if (total < 1e-6) return this;
		int m = Math.max(2, (int) Math.round(total / ds) + 1);
		double[] rx = new double[m], rz = new double[m];
		int seg = 0;
		for (int k = 0; k < m; k++) {
			double t = total * k / (m - 1);
			while (seg < n - 2 && s[seg + 1] < t) seg++;
			double span = s[seg + 1] - s[seg];
			double f = span < 1e-9 ? 0 : (t - s[seg]) / span;
			rx[k] = x[seg] + (x[seg + 1] - x[seg]) * f;
			rz[k] = z[seg] + (z[seg + 1] - z[seg]) * f;
		}
		return new Line(rx, rz);
	}

	/** Laplacian smoothing; end points stay fixed. */
	public Line smooth(int iterations, double alpha) {
		double[] a = x.clone(), b = z.clone();
		double[] a2 = new double[n], b2 = new double[n];
		for (int it = 0; it < iterations; it++) {
			a2[0] = a[0]; b2[0] = b[0]; a2[n - 1] = a[n - 1]; b2[n - 1] = b[n - 1];
			for (int i = 1; i < n - 1; i++) {
				a2[i] = a[i] + alpha * (0.5 * (a[i - 1] + a[i + 1]) - a[i]);
				b2[i] = b[i] + alpha * (0.5 * (b[i - 1] + b[i + 1]) - b[i]);
			}
			double[] t = a; a = a2; a2 = t;
			t = b; b = b2; b2 = t;
		}
		return new Line(a, b);
	}

	public double tx(int i) {
		int a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
		double dx = x[b] - x[a], dz = z[b] - z[a];
		double l = Math.hypot(dx, dz);
		return l < 1e-9 ? 1 : dx / l;
	}

	public double tz(int i) {
		int a = Math.max(0, i - 1), b = Math.min(n - 1, i + 1);
		double dx = x[b] - x[a], dz = z[b] - z[a];
		double l = Math.hypot(dx, dz);
		return l < 1e-9 ? 0 : dz / l;
	}

	/** Left-hand normal x component (left = counter-clockwise when looking along +x, +z up). */
	public double nx(int i) { return -tz(i); }
	public double nz(int i) { return tx(i); }

	/** Signed curvature (1/blocks); positive = turning towards the left normal. */
	public double[] curvature() {
		double[] k = new double[n];
		for (int i = 1; i < n - 1; i++) {
			double ax = x[i] - x[i - 1], az = z[i] - z[i - 1];
			double bx = x[i + 1] - x[i], bz = z[i + 1] - z[i];
			double cx = x[i + 1] - x[i - 1], cz = z[i + 1] - z[i - 1];
			double cross = ax * bz - az * bx;
			double den = Math.hypot(ax, az) * Math.hypot(bx, bz) * Math.hypot(cx, cz);
			k[i] = den < 1e-9 ? 0 : 2 * cross / den;
		}
		if (n > 2) { k[0] = k[1]; k[n - 1] = k[n - 2]; }
		return k;
	}

	/** Catmull-Rom spline through the given points, sampled at roughly ds spacing. */
	public static Line catmullRom(double[] px, double[] pz, double ds) {
		int m = px.length;
		if (m == 1) return new Line(new double[] { px[0] }, new double[] { pz[0] });
		if (m == 2) return new Line(px.clone(), pz.clone()).resample(ds);
		java.util.ArrayList<double[]> pts = new java.util.ArrayList<>();
		for (int i = 0; i < m - 1; i++) {
			double x0 = px[Math.max(0, i - 1)], z0 = pz[Math.max(0, i - 1)];
			double x1 = px[i], z1 = pz[i], x2 = px[i + 1], z2 = pz[i + 1];
			double x3 = px[Math.min(m - 1, i + 2)], z3 = pz[Math.min(m - 1, i + 2)];
			int steps = Math.max(4, (int) (Math.hypot(x2 - x1, z2 - z1) / Math.max(1, ds) * 2));
			for (int s = 0; s < steps; s++) {
				double t = (double) s / steps, t2 = t * t, t3 = t2 * t;
				double ex = 0.5 * ((2 * x1) + (-x0 + x2) * t + (2 * x0 - 5 * x1 + 4 * x2 - x3) * t2 + (-x0 + 3 * x1 - 3 * x2 + x3) * t3);
				double ez = 0.5 * ((2 * z1) + (-z0 + z2) * t + (2 * z0 - 5 * z1 + 4 * z2 - z3) * t2 + (-z0 + 3 * z1 - 3 * z2 + z3) * t3);
				pts.add(new double[] { ex, ez });
			}
		}
		pts.add(new double[] { px[m - 1], pz[m - 1] });
		double[] rx = new double[pts.size()], rz = new double[pts.size()];
		for (int i = 0; i < rx.length; i++) { rx[i] = pts.get(i)[0]; rz[i] = pts.get(i)[1]; }
		return new Line(rx, rz).resample(ds);
	}
}
