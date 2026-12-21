package ax.ax.river.geometry;

/** One channel of the river system: a centerline with per-sample width, depth and water level. */
public final class Reach {
	public enum Kind { MAIN, TRIBUTARY, THREAD, OXBOW }

	public final Kind kind;
	public Line line;
	public double[] width;      // full channel width at each sample (0 = channel absent here)
	public double[] depthF;     // 0..~1.2 multiplier of max depth
	public double[] lake;       // NaN, or the level of a lake / depression the river passes through
	public int[] water;         // water surface y per sample (filled in during carving)
	public double[] waterF;     // continuous water surface used to shape banks and floodplain
	public double[] arc;
	public double[] curv;
	public Reach parent;        // tributaries / threads / oxbows connect to a parent
	public int parentIdx;
	public boolean endsInWater;
	public boolean flat;        // oxbows and threads use fixed shapes

	public Reach(Kind kind, Line line) {
		this.kind = kind;
		setLine(line);
	}

	public void setLine(Line l) {
		this.line = l;
		this.arc = l.arc();
		this.curv = l.curvature();
		this.width = new double[l.n];
		this.depthF = new double[l.n];
		this.lake = new double[l.n];
		java.util.Arrays.fill(lake, Double.NaN);
		this.water = new int[l.n];
		this.waterF = new double[l.n];
	}

	public double length() {
		return arc[arc.length - 1];
	}
}
