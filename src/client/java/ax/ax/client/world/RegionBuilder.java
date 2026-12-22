package ax.ax.client.world;

import ax.ax.river.erosion.Decorator;
import ax.ax.river.erosion.Mat;
import ax.ax.river.generate.GenerationResult;
import ax.ax.river.terrain.ColumnStore;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;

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
	private final HashMap<Long, BlockState> surface = new HashMap<>(); // new top block of every dry edited column
	private long skippedColumn = Long.MIN_VALUE; // reeds are several blocks tall: skip them all if the first cannot stand
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
	private int next;
	public long blocks;

	public RegionBuilder(GenerationResult res, ColumnStore store, BlockPalette palette, BlockRegion region) {
		this.res = res; this.store = store; this.palette = palette; this.region = region;
	}

	public BlockRegion region() { return region; }
	public int total() { return res.count + res.canopy.size() + res.decor.size(); }
	public int done() { return next; }

	/** @return true once every column has been emitted */
	public boolean step(ClientLevel level, long budgetNanos) {
		long end = System.nanoTime() + budgetNanos;
		while (next < total()) {
			int extra = next - res.count, canopies = res.canopy.size();
			if (extra < 0) emit(level, next);
			else if (extra < canopies) clearCanopy(res.canopy.get(extra));
			else emitDecor(res.decor.get(extra - canopies));
			next++;
			if ((next & 63) == 0 && System.nanoTime() > end) break;
		}
		return next >= total();
	}

	private void put(int x, int y, int z, BlockState s) {
		region.addBlock(x, y, z, s);
		blocks++;
	}

	private void emitDecor(int[] d) {
		long column = ColumnStore.key(d[0], d[2]);
		if (d[3] == Decorator.REED && column == skippedColumn) return;
		BlockState ground = surface.get(column);
		if (ground == null) ground = palette.get(store.state(d[0], d[2]));
		BlockState s = Materials.decor(d[3], ground);
		if (s != null) put(d[0], d[1], d[2], s);
		else skippedColumn = column;
	}

	private void clearCanopy(int[] c) {
		for (int y = c[2]; y <= c[3]; y++) put(c[0], y, c[1], Materials.AIR);
	}

	private void emit(ClientLevel level, int i) {
		int x = res.x[i], z = res.z[i], g0 = res.g0[i], g1 = res.g1[i], w = res.water[i], t0 = res.top0[i];
		byte mat = res.mat[i];
		boolean wet = w != ColumnStore.INVALID;
		int pour = res.pour[i];
		int clearTop = Math.max(Math.max(Math.max(t0, g0), wet ? w : Integer.MIN_VALUE), pour);
		for (int y = g1 + 1; y <= clearTop; y++) {
			put(x, y, z, wet && y <= w ? Materials.WATER : y < pour ? Materials.FALLING : y == pour ? Materials.SPILL : Materials.AIR);
		}

		BlockState original = palette.get(store.state(x, z));
		BlockState top = Materials.top(mat, original, wet && w > g1);
		if (mat == Mat.EXPOSED && g1 < g0) top = layer(level, x, g1, z, g0 - g1);
		put(x, g1, z, top);

		if (g1 > g0) {
			BlockState fill = Materials.fill(mat, original);
			for (int y = g0; y < g1; y++) put(x, y, z, fill);
		} else if (mat != Mat.EXPOSED && g1 < g0) {
			// a thin cover over the layers that are really there
			BlockState sub = Materials.fill(mat, original);
			int layers = Materials.isSoil(mat) ? (g0 - g1 >= 2 ? 2 : 0) : (mat == Mat.STONE || mat == Mat.COBBLE ? 0 : 2);
			for (int k = 1; k <= layers; k++) put(x, g1 - k, z, sub);
		}
		if (wet) return;
		surface.put(ColumnStore.key(x, z), top);
		// grass, flowers and bushes move with the ground they grow on
		if (top == original && t0 > g0 && t0 - g0 <= Decorator.PLANT_HEIGHT && pour == ColumnStore.INVALID) {
			for (int y = g0 + 1; y <= t0; y++) {
				BlockState plant = level.getBlockState(pos.set(x, y, z));
				if (!plant.isAir() && plant.getFluidState().isEmpty()) put(x, y - g0 + g1, z, plant);
			}
		}
	}

	/** The block the world already has at the new surface, or a plausible one where there is a cave or liquid. */
	private BlockState layer(ClientLevel level, int x, int y, int z, int depth) {
		BlockState s = level.getBlockState(pos.set(x, y, z));
		if (s.blocksMotion() && s.getFluidState().isEmpty()) return s;
		return depth <= 3 ? Materials.DIRT : Materials.STONE;
	}
}
