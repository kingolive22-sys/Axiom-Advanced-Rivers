package ax.ax.river.generate;

import java.util.ArrayList;
import java.util.List;

/** Compact column-edit list produced by the generator (primitive arrays, no per-column objects). */
public final class GenerationResult {
	public int count;
	public int[] x = new int[1024], z = new int[1024], g0 = new int[1024], g1 = new int[1024], water = new int[1024], top0 = new int[1024];
	public byte[] mat = new byte[1024], flags = new byte[1024];
	public final List<String> warnings = new ArrayList<>();
	public int reachCount, tributaryCount, oxbowCount, threadCount;
	public double mainLength;

	public void add(int px, int pz, int og, int ng, int w, int t0, byte m, byte f) {
		if (count == x.length) {
			int n = count * 2;
			x = java.util.Arrays.copyOf(x, n); z = java.util.Arrays.copyOf(z, n);
			g0 = java.util.Arrays.copyOf(g0, n); g1 = java.util.Arrays.copyOf(g1, n);
			water = java.util.Arrays.copyOf(water, n); top0 = java.util.Arrays.copyOf(top0, n);
			mat = java.util.Arrays.copyOf(mat, n); flags = java.util.Arrays.copyOf(flags, n);
		}
		x[count] = px; z[count] = pz; g0[count] = og; g1[count] = ng; water[count] = w; top0[count] = t0;
		mat[count] = m; flags[count] = f;
		count++;
	}

	/** Stable hash of the whole result, for determinism tests. */
	public long checksum() {
		long h = 1125899906842597L;
		for (int i = 0; i < count; i++) {
			h = 31 * h + x[i]; h = 31 * h + z[i]; h = 31 * h + g1[i]; h = 31 * h + water[i]; h = 31 * h + mat[i];
		}
		return h;
	}
}
