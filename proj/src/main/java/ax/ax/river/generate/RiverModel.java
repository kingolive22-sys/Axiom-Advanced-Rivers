package ax.ax.river.generate;

import ax.ax.river.core.RiverParams;
import ax.ax.river.erosion.SegmentIndex;
import ax.ax.river.geometry.Reach;

import java.util.List;

/** The planned river network (geometry only) and the tiles the world scanner has to read for it. */
public final class RiverModel {
	public final List<Reach> reaches;
	public final SegmentIndex segments;
	public final RiverParams params;
	public final List<String> warnings;

	public RiverModel(List<Reach> reaches, SegmentIndex segments, RiverParams params, List<String> warnings) {
		this.reaches = reaches; this.segments = segments; this.params = params; this.warnings = warnings;
	}

	public java.util.Set<Long> tiles() {
		return segments.byTile.keySet();
	}
}
