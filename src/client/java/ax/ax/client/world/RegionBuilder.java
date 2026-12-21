package ax.ax.client.world;

import ax.ax.river.erosion.Mat;
import ax.ax.river.generate.GenerationResult;
import ax.ax.river.terrain.ColumnStore;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Turns the generator's per-column edits into blocks in an Axiom BlockRegion. Runs on the main thread
 * in small time slices so that big rivers never stall the game. The same region is used for the live
 * preview and for the final commit, so the preview is exactly what gets placed.
 */
public final class RegionBuilder {
	private final GenerationResult res;
	private final ColumnStore store;
	private final BlockPalette palette;
	private final BlockRegion region;
	private int next;
	public long blocks;

	public RegionBuilder(GenerationResult res, ColumnStore store, BlockPalette palette, BlockRegion region) {
		this.res = res; this.store = store; this.palette = palette; this.region = region;
	}

	public BlockRegion region() { return region; }
	public int total() { return res.count; }
	public int done() { return next; }

	/** @return true once every column has been emitted */
	public boolean step(long budgetNanos) {
		long end = System.nanoTime() + budgetNanos;
		while (next < res.count) {
			emit(next++);
			if ((next & 63) == 0 && System.nanoTime() > end) break;
		}
		return next >= res.count;
	}

	private void put(int x, int y, int z, BlockState s) {
		region.addBlock(x, y, z, s);
		blocks++;
	}

	private void emit(int i) {
		int x = res.x[i], z = res.z[i], g0 = res.g0[i], g1 = res.g1[i], w = res.water[i], t0 = res.top0[i];
		byte mat = res.mat[i];
		boolean wet = w != ColumnStore.INVALID;
		int clearTop = Math.max(Math.max(t0, g0), wet ? w : Integer.MIN_VALUE);
		for (int y = g1 + 1; y <= clearTop; y++) put(x, y, z, wet && y <= w ? Materials.WATER : Materials.AIR);

		BlockState original = palette.get(store.state(x, z));
		put(x, g1, z, Materials.top(mat, original, wet && w > g1));

		BlockState sub = Materials.sub(mat);
		if (g1 > g0) {
			for (int y = g0; y < g1; y++) put(x, y, z, sub);
		} else {
			boolean soil = Materials.isSoil(mat);
			int layers = soil ? (g0 - g1 >= 2 ? 2 : 0) : (mat == Mat.STONE || mat == Mat.COBBLE ? 0 : 2);
			for (int k = 1; k <= layers; k++) put(x, g1 - k, z, sub);
		}
	}
}
