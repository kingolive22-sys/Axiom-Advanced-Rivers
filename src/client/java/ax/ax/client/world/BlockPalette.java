package ax.ax.client.world;

import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.IdentityHashMap;

/** Maps BlockStates seen by the scanner to small ints so the (Minecraft-free) engine can carry them around. Main thread only. */
public final class BlockPalette {
	private final ArrayList<BlockState> states = new ArrayList<>();
	private final IdentityHashMap<BlockState, Integer> ids = new IdentityHashMap<>();

	public int id(BlockState s) {
		Integer v = ids.get(s);
		if (v != null) return v;
		int id = states.size();
		states.add(s);
		ids.put(s, id);
		return id;
	}

	public BlockState get(int id) {
		return id >= 0 && id < states.size() ? states.get(id) : null;
	}
}
