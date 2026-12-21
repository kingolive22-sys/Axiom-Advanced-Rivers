package ax.ax.client.world;

import ax.ax.river.erosion.Mat;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Maps the generator's material codes onto blocks. */
public final class Materials {
	private Materials() {}

	public static final BlockState AIR = Blocks.AIR.defaultBlockState();
	public static final BlockState WATER = Blocks.WATER.defaultBlockState();
	private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
	private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();
	private static final BlockState SAND = Blocks.SAND.defaultBlockState();
	private static final BlockState GRAVEL = Blocks.GRAVEL.defaultBlockState();
	private static final BlockState CLAY = Blocks.CLAY.defaultBlockState();
	private static final BlockState MUD = Blocks.MUD.defaultBlockState();
	private static final BlockState STONE = Blocks.STONE.defaultBlockState();
	private static final BlockState COARSE = Blocks.COARSE_DIRT.defaultBlockState();
	private static final BlockState COBBLE = Blocks.COBBLESTONE.defaultBlockState();

	public static boolean isSoil(byte mat) {
		return mat == Mat.KEEP || mat == Mat.GRASS || mat == Mat.DIRT || mat == Mat.COARSE;
	}

	/** Block at the new surface. {@code original} is the column's original top block (may be null). */
	public static BlockState top(byte mat, BlockState original, boolean underWater) {
		BlockState s = switch (mat) {
			case Mat.GRASS -> GRASS;
			case Mat.DIRT -> DIRT;
			case Mat.SAND -> SAND;
			case Mat.GRAVEL -> GRAVEL;
			case Mat.CLAY -> CLAY;
			case Mat.MUD -> MUD;
			case Mat.STONE -> STONE;
			case Mat.COARSE -> COARSE;
			case Mat.COBBLE -> COBBLE;
			default -> original != null ? original : GRASS;
		};
		if (underWater && (s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.PODZOL) || s.is(Blocks.MYCELIUM) || s.is(Blocks.SNOW_BLOCK))) return DIRT;
		return s;
	}

	public static BlockState sub(byte mat) {
		return switch (mat) {
			case Mat.SAND -> SAND;
			case Mat.GRAVEL -> GRAVEL;
			case Mat.CLAY -> CLAY;
			case Mat.MUD -> MUD;
			case Mat.STONE, Mat.COBBLE -> STONE;
			default -> DIRT;
		};
	}

	/** Unused helper kept for callers that need a Block rather than a state. */
	public static Block blockOf(BlockState s) {
		return s.getBlock();
	}
}
