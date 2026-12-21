package ax.ax.river.core;

/** Tiny math helpers (named Mth2 to avoid any clash with Minecraft's Mth). */
public final class Mth2 {
	private Mth2() {}

	public static double clamp(double v, double lo, double hi) {
		return v < lo ? lo : Math.min(v, hi);
	}

	public static double lerp(double a, double b, double t) {
		return a + (b - a) * t;
	}

	public static double smoothstep(double e0, double e1, double x) {
		double t = clamp((x - e0) / (e1 - e0), 0, 1);
		return t * t * (3 - 2 * t);
	}
}
