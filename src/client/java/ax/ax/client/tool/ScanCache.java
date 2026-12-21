package ax.ax.client.tool;

import ax.ax.river.generate.RiverGenerator;
import ax.ax.river.terrain.CoarseDem;
import ax.ax.river.terrain.ColumnStore;

import java.util.HashMap;

/** Keeps scanned terrain between regenerations so dragging a slider does not re-read the world. Main thread only. */
final class ScanCache {
	CoarseDem dem;
	RiverGenerator.Region demRegion;
	final HashMap<Long, ColumnStore.Tile> tiles = new HashMap<>();

	void clear() {
		dem = null;
		demRegion = null;
		tiles.clear();
	}

	/** Bounds memory: ~17 KB per tile. */
	void trim() {
		if (tiles.size() > 8000) tiles.clear();
	}
}
