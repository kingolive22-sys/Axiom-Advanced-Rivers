package ax.ax.river.core;

/** Small deterministic SplitMix64 generator. Never uses global state, so results are reproducible. */
public final class Rng {
	private long state;

	public Rng(long seed) {
		this.state = mix(seed ^ 0x5DEECE66DL);
	}

	public static long mix(long z) {
		z += 0x9E3779B97F4A7C15L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	/** Derive an independent sub-seed for a named stage. */
	public static long sub(long seed, int stage) {
		return mix(seed * 31L + stage * 0x9E3779B1L);
	}

	public long nextLong() {
		state += 0x9E3779B97F4A7C15L;
		long z = state;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	public double nextDouble() {
		return (nextLong() >>> 11) * 0x1.0p-53;
	}

	public int nextInt(int bound) {
		return (int) ((nextLong() >>> 33) % bound);
	}

	public double range(double a, double b) {
		return a + (b - a) * nextDouble();
	}
}
