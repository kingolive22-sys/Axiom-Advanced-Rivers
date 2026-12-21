package ax.ax.river.core;

public enum RiverPreset {
	CUSTOM("Custom"),
	MOUNTAIN_STREAM("Mountain Stream"),
	ALPINE_RIVER("Alpine River"),
	FOREST_RIVER("Forest River"),
	PLAINS_RIVER("Plains River"),
	LARGE_MEANDERING("Large Meandering River"),
	BRAIDED("Braided River");

	public final String label;

	RiverPreset(String label) {
		this.label = label;
	}

	public static String[] labels() {
		RiverPreset[] v = values();
		String[] s = new String[v.length];
		for (int i = 0; i < v.length; i++) s[i] = v[i].label;
		return s;
	}
}
