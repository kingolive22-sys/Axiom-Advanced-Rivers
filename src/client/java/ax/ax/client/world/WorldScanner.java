package ax.ax.client.world;

import ax.ax.river.terrain.ColumnStore;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

/**
 * Reads one world column at a time (main thread only). The result is the real ground height: leaves,
 * logs, plants and water are looked through; the surface water level and the top of vegetation are
 * recorded separately so the generator can clear trees and keep lakes consistent.
 */
public final class WorldScanner {
	private final BlockPalette palette;
	private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

	public boolean ok;
	public int ground, water, top, state;
	public byte cover;

	public WorldScanner(BlockPalette palette) {
		this.palette = palette;
	}

	public void scan(ClientLevel level, int x, int z) {
		ok = false;
		water = ColumnStore.INVALID;
		if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) return;
		int minY = level.getMinY();
		int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
		top = y;
		boolean log = false; // whether the lowest block looked through so far is a log
		int lowest = y + 1;
		for (; y >= minY; y--) {
			pos.set(x, y, z);
			BlockState s = level.getBlockState(pos);
			if (s.isAir()) continue;
			FluidState f = s.getFluidState();
			if (!f.isEmpty()) {
				if (water == ColumnStore.INVALID && f.is(FluidTags.WATER)) water = y;
				continue;
			}
			if (s.is(BlockTags.LEAVES) || s.is(BlockTags.LOGS) || !s.blocksMotion()) {
				log = s.is(BlockTags.LOGS);
				lowest = y;
				continue;
			}
			ground = y;
			state = palette.id(s);
			cover = top <= y || water != ColumnStore.INVALID && top <= water ? 0 : lowest > y + 1 ? ColumnStore.OVERHANG : log ? ColumnStore.TRUNK : 0;
			ok = true;
			return;
		}
	}
}
