package ax.ax.river.erosion;

/** Surface material codes chosen by the generator; the Minecraft layer maps them to blocks. */
public final class Mat {
	private Mat() {}

	public static final byte KEEP = 0;    // keep whatever the column's original top block was
	public static final byte GRASS = 1;
	public static final byte DIRT = 2;
	public static final byte SAND = 3;
	public static final byte GRAVEL = 4;
	public static final byte CLAY = 5;
	public static final byte MUD = 6;
	public static final byte STONE = 7;
	public static final byte COARSE = 8;
	public static final byte COBBLE = 9;
	public static final byte EXPOSED = 10; // whatever the world already has at that depth: the layers the river cut into
}
