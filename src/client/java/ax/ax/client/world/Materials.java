package ax.ax.client.world;

import ax.ax.river.erosion.Decorator;
import ax.ax.river.erosion.Mat;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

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

	private static final BlockState REED = Blocks.SUGAR_CANE.defaultBlockState();
	private static final BlockState GRASS_TUFT = Blocks.SHORT_GRASS.defaultBlockState();
	private static final BlockState FERN = Blocks.FERN.defaultBlockState();
	private static final BlockState ROCK = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
	private static final BlockState LOG_X = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
	private static final BlockState LOG_Z = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.Z);
	private static final BlockState SEAGRASS = Blocks.SEAGRASS.defaultBlockState();
	private static final BlockState LILY = Blocks.LILY_PAD.defaultBlockState();
	/** Water spilling over an edge, and the falling column below it, as the game itself would form them. */
	public static final BlockState SPILL = WATER.setValue(LiquidBlock.LEVEL, 1);
	public static final BlockState FALLING = WATER.setValue(LiquidBlock.LEVEL, 8);

	/** Block for a {@link Decorator} code, or null if it cannot stand on {@code ground}. */
	public static BlockState decor(int code, BlockState ground) {
		boolean dirt = ground != null && (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.DIRT) || ground.is(Blocks.COARSE_DIRT)
			|| ground.is(Blocks.PODZOL) || ground.is(Blocks.MUD));
		return switch (code) {
			case Decorator.REED -> dirt || ground != null && ground.is(Blocks.SAND) ? REED : null;
			case Decorator.GRASS -> dirt ? GRASS_TUFT : null;
			case Decorator.FERN -> dirt ? FERN : null;
			case Decorator.ROCK -> ROCK;
			case Decorator.LOG_X -> LOG_X;
			case Decorator.LOG_Z -> LOG_Z;
			case Decorator.SEAGRASS -> SEAGRASS;
			case Decorator.LILY -> LILY;
			default -> null;
		};
	}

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
}
