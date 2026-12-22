package ax.ax.river.core;

import java.util.Arrays;

/**
 * Every user-facing setting. All distances are in blocks. The same params + the same seed + the same
 * terrain always produce exactly the same river.
 */
public final class RiverParams {
	public enum BedStyle { ROCK, GRAVEL, SAND_GRAVEL, MUD_SAND, SAND }

	public RiverPreset preset = RiverPreset.FOREST_RIVER;
	public BedStyle bedStyle = BedStyle.SAND_GRAVEL;

	// --- river shape ---
	public float riverLength = 600;      // only used when a single control point is placed
	public float avgWidth = 11;
	public float minWidth = 5;
	public float maxWidth = 24;
	public float maxDepth = 4;
	public float meandering = 0.7f;      // 0..1.5
	public float curvature = 0.6f;       // 0..1
	public float complexity = 0.6f;      // 0..1  (simulation iterations / detail)

	// --- features ---
	public boolean followToWater = false; // the river continues downhill from the last point until it reaches water
	public float searchDistance = 600;    // how far away followToWater looks for water
	public boolean waterfalls = true;     // gather steep descents into real falls
	public float fallHeight = 5;          // smallest descent that becomes a waterfall
	public float decoration = 0.5f;       // 0..1 reeds, plants, mossy rocks and fallen logs along the banks
	public float sandyBanks = 0.15f;      // 0..1 how much of the shore is sand or gravel instead of the local ground
	public float oxbowLakes = 0.3f;       // 0..1 abandoned meander loops beside the river

	// --- terrain ---
	public float erosionStrength = 0.45f; // 0..1
	public float bankSlope = 0.6f;        // rise / run of the banks
	public float floodplainWidth = 22;
	public float valleyDepth = 9;
	public float reach = 40f;             // hard limit (blocks past the bank) on how far terrain may be changed
	public float terrainInfluence = 0.5f; // 0..1 how much natural relief survives in the floodplain
	public float elevationSensitivity = 0.5f; // 0..1 how strongly the path avoids hills

	// --- hydrology ---
	public boolean fixedWaterLevel = false;
	public int waterLevel = 62;
	public float waterOffset = 0;         // blocks added to the automatic water level
	public float tributaryFrequency = 0.4f; // 0..1
	public float drainageInfluence = 0.5f;  // 0..1
	public float downstreamWidening = 0.5f; // 0..1
	public float branching = 0.1f;          // 0..1

	// --- generation ---
	public long seed = 1234;
	public int resolution = 2;            // analysis grid cell size in blocks (1,2,4,8)
	public float previewQuality = 0.5f;   // draft quality used while sliders are being dragged
	public float scale = 1.0f;            // multiplies every size

	// --- preset-specific character (not sliders) ---
	public float wallRatio = 2.2f;        // run per unit of rise on valley walls
	public float barFrequency = 0.4f;     // point bars and sandbars
	public float islandFrequency = 0.0f;
	public float riffle = 0.2f;           // bed roughness / rapids

	public RiverParams copy() {
		RiverParams p = new RiverParams();
		p.preset = preset; p.bedStyle = bedStyle;
		p.riverLength = riverLength; p.avgWidth = avgWidth; p.minWidth = minWidth; p.maxWidth = maxWidth;
		p.maxDepth = maxDepth; p.meandering = meandering; p.curvature = curvature; p.complexity = complexity;
		p.followToWater = followToWater; p.searchDistance = searchDistance; p.waterfalls = waterfalls; p.fallHeight = fallHeight;
		p.decoration = decoration; p.oxbowLakes = oxbowLakes; p.sandyBanks = sandyBanks;
		p.reach = reach; p.erosionStrength = erosionStrength; p.bankSlope = bankSlope; p.floodplainWidth = floodplainWidth;
		p.valleyDepth = valleyDepth; p.terrainInfluence = terrainInfluence; p.elevationSensitivity = elevationSensitivity;
		p.fixedWaterLevel = fixedWaterLevel; p.waterLevel = waterLevel; p.waterOffset = waterOffset;
		p.tributaryFrequency = tributaryFrequency; p.drainageInfluence = drainageInfluence;
		p.downstreamWidening = downstreamWidening; p.branching = branching;
		p.seed = seed; p.resolution = resolution; p.previewQuality = previewQuality; p.scale = scale;
		p.wallRatio = wallRatio; p.barFrequency = barFrequency; p.islandFrequency = islandFrequency; p.riffle = riffle;
		return p;
	}

	/** Parameters with the global scale applied to every dimension. The generator only ever sees this form. */
	public RiverParams effective() {
		RiverParams p = copy();
		float s = scale;
		p.riverLength *= s; p.avgWidth *= s; p.minWidth *= s; p.maxWidth *= s; p.maxDepth *= s;
		p.floodplainWidth *= s; p.valleyDepth *= s; p.reach *= s;
		p.minWidth = Math.min(p.minWidth, p.avgWidth);
		p.maxWidth = Math.max(p.maxWidth, p.avgWidth);
		return p;
	}

	/** Stable hash of everything that influences the generated result. */
	public long fingerprint() {
		return Arrays.hashCode(new Object[] {
			followToWater, searchDistance, waterfalls, fallHeight, decoration, oxbowLakes, sandyBanks,
			reach, preset, bedStyle, riverLength, avgWidth, minWidth, maxWidth, maxDepth, meandering, curvature, complexity,
			erosionStrength, bankSlope, floodplainWidth, valleyDepth, terrainInfluence, elevationSensitivity,
			fixedWaterLevel, waterLevel, waterOffset, tributaryFrequency, drainageInfluence, downstreamWidening,
			branching, seed, resolution, scale, wallRatio, barFrequency, islandFrequency, riffle
		});
	}

	public static RiverParams forPreset(RiverPreset preset) {
		RiverParams p = new RiverParams();
		p.preset = preset;
		switch (preset) {
			case MOUNTAIN_STREAM -> {
				p.oxbowLakes = 0;
				p.bedStyle = BedStyle.ROCK;
				p.avgWidth = 5; p.minWidth = 2; p.maxWidth = 9; p.maxDepth = 2.5f;
				p.meandering = 0.55f; p.curvature = 0.65f; p.complexity = 0.7f;
				p.erosionStrength = 0.7f; p.bankSlope = 1.3f; p.floodplainWidth = 4; p.valleyDepth = 14;
				p.terrainInfluence = 0.85f; p.elevationSensitivity = 0.75f;
				p.tributaryFrequency = 0.25f; p.downstreamWidening = 0.2f; p.branching = 0.03f;
				p.wallRatio = 1.2f; p.barFrequency = 0.2f; p.riffle = 0.9f; p.riverLength = 350;
			}
			case ALPINE_RIVER -> {
				p.oxbowLakes = 0.1f;
				p.bedStyle = BedStyle.GRAVEL;
				p.avgWidth = 10; p.minWidth = 4; p.maxWidth = 22; p.maxDepth = 3.5f;
				p.meandering = 0.45f; p.curvature = 0.5f; p.complexity = 0.55f;
				p.erosionStrength = 0.6f; p.bankSlope = 0.9f; p.floodplainWidth = 16; p.valleyDepth = 16;
				p.terrainInfluence = 0.65f; p.elevationSensitivity = 0.6f;
				p.tributaryFrequency = 0.35f; p.downstreamWidening = 0.4f; p.branching = 0.25f;
				p.wallRatio = 1.6f; p.barFrequency = 0.8f; p.islandFrequency = 0.2f; p.riffle = 0.6f; p.riverLength = 600;
			}
			case FOREST_RIVER -> {
				p.oxbowLakes = 0.3f;
				p.bedStyle = BedStyle.SAND_GRAVEL;
				p.avgWidth = 11; p.minWidth = 5; p.maxWidth = 24; p.maxDepth = 4;
				p.meandering = 0.75f; p.curvature = 0.6f; p.complexity = 0.6f;
				p.erosionStrength = 0.45f; p.bankSlope = 0.6f; p.floodplainWidth = 22; p.valleyDepth = 9;
				p.terrainInfluence = 0.5f; p.elevationSensitivity = 0.5f;
				p.tributaryFrequency = 0.4f; p.downstreamWidening = 0.5f; p.branching = 0.1f;
				p.wallRatio = 2.2f; p.barFrequency = 0.4f; p.riffle = 0.25f; p.riverLength = 700;
			}
			case PLAINS_RIVER -> {
				p.oxbowLakes = 0.6f;
				p.bedStyle = BedStyle.MUD_SAND;
				p.avgWidth = 18; p.minWidth = 8; p.maxWidth = 40; p.maxDepth = 4.5f;
				p.meandering = 0.95f; p.curvature = 0.7f; p.complexity = 0.65f;
				p.erosionStrength = 0.4f; p.bankSlope = 0.4f; p.floodplainWidth = 45; p.valleyDepth = 6;
				p.terrainInfluence = 0.3f; p.elevationSensitivity = 0.35f;
				p.tributaryFrequency = 0.3f; p.downstreamWidening = 0.6f; p.branching = 0.15f;
				p.wallRatio = 3.5f; p.barFrequency = 0.55f; p.islandFrequency = 0.1f; p.riffle = 0.08f; p.riverLength = 1200;
			}
			case LARGE_MEANDERING -> {
				p.oxbowLakes = 1.0f;
				p.bedStyle = BedStyle.SAND;
				p.avgWidth = 32; p.minWidth = 14; p.maxWidth = 64; p.maxDepth = 7;
				p.meandering = 1.2f; p.curvature = 0.8f; p.complexity = 0.75f;
				p.erosionStrength = 0.5f; p.bankSlope = 0.4f; p.floodplainWidth = 80; p.valleyDepth = 8;
				p.terrainInfluence = 0.25f; p.elevationSensitivity = 0.3f;
				p.tributaryFrequency = 0.35f; p.downstreamWidening = 0.7f; p.branching = 0.35f;
				p.wallRatio = 4.0f; p.barFrequency = 1.0f; p.islandFrequency = 0.6f; p.riffle = 0.05f; p.riverLength = 2400;
			}
			case BRAIDED -> {
				p.oxbowLakes = 0;
				p.bedStyle = BedStyle.GRAVEL;
				p.avgWidth = 40; p.minWidth = 18; p.maxWidth = 80; p.maxDepth = 2.5f;
				p.meandering = 0.25f; p.curvature = 0.3f; p.complexity = 0.8f;
				p.erosionStrength = 0.35f; p.bankSlope = 0.3f; p.floodplainWidth = 60; p.valleyDepth = 6;
				p.terrainInfluence = 0.25f; p.elevationSensitivity = 0.3f;
				p.tributaryFrequency = 0.3f; p.downstreamWidening = 0.5f; p.branching = 1.0f;
				p.wallRatio = 3.5f; p.barFrequency = 1.0f; p.islandFrequency = 0.8f; p.riffle = 0.1f; p.riverLength = 1500;
			}
			default -> { }
		}
		return p;
	}

	/** Copies the preset values into this instance while keeping seed, resolution, scale and quality settings. */
	public void applyPreset(RiverPreset preset) {
		if (preset == RiverPreset.CUSTOM) {
			this.preset = RiverPreset.CUSTOM;
			return;
		}
		RiverParams q = forPreset(preset);
		q.seed = seed; q.resolution = resolution; q.previewQuality = previewQuality; q.scale = scale;
		q.fixedWaterLevel = fixedWaterLevel; q.waterLevel = waterLevel; q.waterOffset = waterOffset;
		RiverParams c = q.copy();
		this.preset = c.preset; this.bedStyle = c.bedStyle;
		this.riverLength = c.riverLength; this.avgWidth = c.avgWidth; this.minWidth = c.minWidth; this.maxWidth = c.maxWidth;
		this.maxDepth = c.maxDepth; this.meandering = c.meandering; this.curvature = c.curvature; this.complexity = c.complexity;
		this.erosionStrength = c.erosionStrength; this.bankSlope = c.bankSlope; this.floodplainWidth = c.floodplainWidth;
		this.valleyDepth = c.valleyDepth; this.terrainInfluence = c.terrainInfluence;
		this.elevationSensitivity = c.elevationSensitivity; this.tributaryFrequency = c.tributaryFrequency;
		this.drainageInfluence = c.drainageInfluence; this.downstreamWidening = c.downstreamWidening;
		this.branching = c.branching; this.wallRatio = c.wallRatio; this.barFrequency = c.barFrequency;
		this.islandFrequency = c.islandFrequency; this.riffle = c.riffle;
		this.oxbowLakes = c.oxbowLakes;
	}
}
