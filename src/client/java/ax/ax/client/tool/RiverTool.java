package ax.ax.client.tool;

import ax.ax.client.axiom.AxiomServices;
import ax.ax.client.world.BlockPalette;
import ax.ax.client.world.WorldScanner;
import ax.ax.river.core.RiverParams;
import ax.ax.river.core.RiverPreset;
import ax.ax.river.generate.GenerationResult;
import com.moulberry.axiomclientapi.CustomTool;
import com.moulberry.axiomclientapi.Effects;
import com.moulberry.axiomclientapi.IAxiomWorldRenderContext;
import com.moulberry.axiomclientapi.pathers.BallShape;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import com.moulberry.axiomclientapi.regions.BooleanRegion;
import imgui.moulberry92.ImGui;
import imgui.moulberry92.type.ImInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ForkJoinPool;

/**
 * The Axiom "River" tool.
 *
 *  Right click  add a control point (a single point makes the river flow downhill from it)
 *  Enter        place the river (only enabled once the full-quality preview is ready)
 *  Delete       remove the last control point
 *
 * Any change to a setting or a point cancels the running job and starts a fast draft preview; once the
 * input has been still for a moment the full quality version is generated. The final preview is exactly
 * what gets committed, via Axiom's undo-able BlockRegion change.
 */
public final class RiverTool implements CustomTool {
	private static final Logger LOG = LoggerFactory.getLogger("ax-river");
	private static final long DRAFT_DELAY = 120_000_000L, FINAL_DELAY = 650_000_000L, SAVE_DELAY = 2_000_000_000L;

	private final RiverParams params = new RiverParams();
	private final List<int[]> points = new ArrayList<>();
	private final ScanCache cache = new ScanCache();
	private final BlockPalette palette = new BlockPalette();
	private final WorldScanner scanner = new WorldScanner(palette);

	private RiverJob job;
	private BlockRegion shown;
	private boolean shownFinal;
	private GenerationResult shownResult;
	private long shownBlocks;
	private BooleanRegion marker;

	private long lastFp = Long.MIN_VALUE, lastChange;
	private boolean wantDraft, wantFinal, saveDue;
	private boolean advanced = false;
	private boolean hologram = true;
	private float holoOpacity = 0.55f;
	private String message = "Right-click terrain to place the first point.";

	// ImGui scratch holders
	private final float[] f1 = new float[1];
	private final int[] i1 = new int[1];
	private final ImInt presetIdx = new ImInt(), resIdx = new ImInt(), seedInput = new ImInt();

	public RiverTool() {
		ToolConfig.load(params);
		presetIdx.set(params.preset.ordinal());
		seedInput.set((int) params.seed);
		resIdx.set(switch (params.resolution) { case 1 -> 0; case 2 -> 1; case 4 -> 2; default -> 3; });
	}

	@Override
	public String name() {
		return "River Generator";
	}

	// ---------------------------------------------------------------- input

	@Override
	public boolean callUseTool() {
		BlockHitResult hit = AxiomServices.tools().raycastBlock();
		if (hit == null) return false;
		BlockPos p = hit.getBlockPos();
		points.add(new int[] { p.getX(), p.getY(), p.getZ() });
		message = params.followToWater ? "Finding the way down to water..." : points.size() == 1 ? "Add more points to draw the path, or wait for a downhill river from this point."
			: "Adjust the settings, then press Enter to place the river.";
		return true;
	}

	@Override
	public boolean callDelete() {
		if (points.isEmpty()) return false;
		points.remove(points.size() - 1);
		return true;
	}

	@Override
	public boolean callConfirm() {
		if (!shownFinal || shown == null || shownResult == null || shownResult.count == 0) {
			message = job != null ? "Still generating - wait for the full quality preview." : "Nothing to place yet.";
			return true;
		}
		AxiomServices.tools().pushBlockRegionChange(shown);
		message = "River placed (" + shownBlocks + " blocks). Undo with Axiom's undo.";
		shown = null; // Axiom owns the region now
		shownFinal = false;
		shownResult = null;
		points.clear();
		cache.clear();
		lastFp = Long.MIN_VALUE;
		ToolConfig.save(params);
		return true;
	}

	@Override
	public void reset() {
		cancelJob();
		if (shown != null) {
			shown.clear();
			shown = null;
		}
		shownFinal = false;
		shownResult = null;
		cache.clear(); // the world may have changed while another tool was active
		lastFp = Long.MIN_VALUE;
		ToolConfig.save(params);
	}

	private void cancelJob() {
		if (job != null) {
			job.cancel();
			job = null;
		}
	}

	// ---------------------------------------------------------------- per frame

	private long fingerprint() {
		long h = params.fingerprint();
		for (int[] p : points) h = h * 31 + Arrays.hashCode(p);
		return h * 31 + points.size();
	}

	@Override
	public void render(IAxiomWorldRenderContext rc) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null) return;
		tick(level);

		if (marker == null) {
			marker = AxiomServices.regions().createBoolean();
			BallShape.SPHERE.fillRegion(marker, 1);
		}
		for (int i = 0; i < points.size(); i++) {
			int[] p = points.get(i);
			marker.render(rc, Vec3.atLowerCornerOf(new BlockPos(p[0], p[1], p[2])), i == points.size() - 1 ? Effects.BLUE : Effects.RED);
		}
		if (shown != null && hologram) {
			float a = shownFinal ? holoOpacity : holoOpacity * 0.75f;
			shown.render(rc, Vec3.ZERO, a, Math.min(1f, 0.3f + a * 0.5f));
		}
	}

	private void tick(ClientLevel level) {
		long now = System.nanoTime();
		long fp = fingerprint();
		if (fp != lastFp) {
			lastFp = fp;
			lastChange = now;
			cancelJob();
			wantDraft = !points.isEmpty();
			wantFinal = false;
			shownFinal = false;
			saveDue = true;
			if (points.isEmpty() && shown != null) { // nothing left to preview
				shown.clear();
				shown = null;
				shownResult = null;
				message = "Right-click terrain to place the first point.";
			}
		}
		if (job == null && wantDraft && now - lastChange > DRAFT_DELAY) {
			startJob(true);
			wantDraft = false;
		}
		if (job == null && wantFinal && now - lastChange > FINAL_DELAY) {
			startJob(false);
			wantFinal = false;
		}
		if (job != null) {
			job.step(level, 6_000_000L);
			if (job.finished()) finishJob();
		}
		if (saveDue && now - lastChange > SAVE_DELAY) {
			saveDue = false;
			ToolConfig.save(params);
		}
	}

	private void startJob(boolean draft) {
		double[] cx = new double[points.size()], cz = new double[points.size()];
		for (int i = 0; i < cx.length; i++) {
			cx[i] = points.get(i)[0] + 0.5;
			cz[i] = points.get(i)[2] + 0.5;
		}
		ForkJoinPool pool = AxiomServices.tools().getSharedPoolThreadExecutor();
		job = new RiverJob(cx, cz, params.effective(), draft, cache, scanner, palette, pool, LOG);
		message = draft ? "Generating draft preview..." : "Generating full quality preview...";
	}

	private void finishJob() {
		RiverJob j = job;
		job = null;
		switch (j.stage) {
			case DONE -> {
				BlockRegion old = shown;
				shown = j.region();
				shownResult = j.result;
				shownBlocks = j.builder.blocks;
				shownFinal = !j.draft;
				if (old != null) old.clear();
				if (j.draft) wantFinal = true;
				if (j.result.count == 0) message = "This river would not change any blocks here (is the area loaded?).";
				else message = shownFinal ? "Preview ready - press Enter to place the river." : "Draft preview (refining...)";
			}
			case FAILED -> message = "Generation failed: " + j.error;
			default -> { }
		}
	}

	// ---------------------------------------------------------------- UI

	private float sf(String label, float v, float min, float max) {
		f1[0] = v;
		ImGui.sliderFloat(label, f1, min, max);
		return f1[0];
	}

	private int si(String label, int v, int min, int max) {
		i1[0] = v;
		ImGui.sliderInt(label, i1, min, max);
		return i1[0];
	}

	private static void tip(String text) {
		if (ImGui.isItemHovered()) ImGui.setTooltip(text);
	}

	private void seedInput() {
		if (ImGui.inputInt("Random seed", seedInput)) params.seed = seedInput.get();
		tip("The same seed and settings always give the same river.");
		if (ImGui.button("New seed")) {
			params.seed = (int) (System.nanoTime() ^ (System.nanoTime() >>> 17));
			seedInput.set((int) params.seed);
		}
		tip("Try a different river along the same points.");
	}

	/** Extras that work with every preset, so changing them does not switch the preset to Custom. */
	private void displayFeatures() {
		if (ImGui.checkbox("Follow terrain down to water", params.followToWater)) params.followToWater = !params.followToWater;
		tip("Click once where the river should start. It runs downhill by itself until it reaches a lake, river or ocean.\nWith more points it goes through them first, then carries on from the last one.");
		if (params.followToWater) {
			params.searchDistance = si("Water search distance", (int) params.searchDistance, 100, 1500);
			tip("How far away to look for water. Only loaded chunks can be searched.");
		}
		if (ImGui.checkbox("Waterfalls", params.waterfalls)) params.waterfalls = !params.waterfalls;
		tip("Gathers steep descents into tall falls with a plunge pool. Off: many small steps.");
		if (params.waterfalls) {
			params.fallHeight = si("Smallest waterfall", Math.round(params.fallHeight), 2, 30);
			tip("Descents of at least this many blocks become a waterfall.");
		}
		params.sandyBanks = sf("Sand on banks", params.sandyBanks, 0, 1);
		tip("0: banks are made only of the surrounding ground. 1: full beaches.");
		params.decoration = sf("Bank decoration", params.decoration, 0, 1);
		tip("Reeds, grass, ferns, mossy rocks, fallen logs and water plants. 0 turns it off.");
		params.reach = sf("Terrain edit reach", params.reach, 8, 200);
		tip("Terrain further than this from the bank is never changed.");
		seedInput();
	}

	@Override
	public void displayImguiOptions() {
		long before = params.fingerprint();
		ImGui.text(params.followToWater ? "Right click where the river starts. Enter: place   Delete: remove last point"
			: "Right click: add point   Enter: place   Delete: remove last point");
		ImGui.separator();

		boolean presetChanged = false;
		if (ImGui.combo("Environment preset", presetIdx, RiverPreset.labels())) {
			params.applyPreset(RiverPreset.values()[presetIdx.get()]);
			presetChanged = true;
		}

		if (!advanced) {
			float w0 = params.avgWidth;
			float w1 = sf("Width", w0, 2, 150);
			if (w1 != w0 && w0 > 0) { // keep min/max width in proportion
				float k = w1 / w0;
				params.avgWidth = w1;
				params.minWidth *= k;
				params.maxWidth *= k;
			}
			params.maxDepth = sf("Depth", params.maxDepth, 1, 30);
			params.meandering = sf("Windiness", params.meandering, 0, 1.5f);
			params.erosionStrength = sf("Erosion", params.erosionStrength, 0, 1);
			tip("How weathered the banks and cut slopes look: gullies, slumps, ledges and a ragged shoreline.");
			params.oxbowLakes = sf("Oxbow lakes", params.oxbowLakes, 0, 1);
			tip("Curved lakes left behind where the river used to run. They need fairly flat ground.");
		}
		boolean changed = params.fingerprint() != before;
		displayFeatures();
		if (!changed) before = params.fingerprint();

		if (ImGui.checkbox("Hologram preview", hologram)) hologram = !hologram;
		if (hologram) holoOpacity = sf("Hologram opacity", holoOpacity, 0.15f, 1f);
		if (ImGui.checkbox("Advanced options", advanced)) advanced = !advanced;

		if (advanced && ImGui.collapsingHeader("River shape")) {
			params.riverLength = si("River length (1 point)", (int) params.riverLength, 50, 6000);
			params.avgWidth = sf("Average width", params.avgWidth, 2, 150);
			params.minWidth = sf("Minimum width", params.minWidth, 1, 150);
			params.maxWidth = sf("Maximum width", params.maxWidth, 2, 300);
			params.maxDepth = sf("Maximum depth", params.maxDepth, 1, 30);
			params.meandering = sf("Meandering intensity", params.meandering, 0, 1.5f);
			params.curvature = sf("Curvature", params.curvature, 0, 1);
			params.complexity = sf("River complexity", params.complexity, 0, 1);
		}
		if (advanced && ImGui.collapsingHeader("Terrain")) {
			params.erosionStrength = sf("Erosion strength", params.erosionStrength, 0, 1);
			params.bankSlope = sf("Bank slope", params.bankSlope, 0.15f, 2.5f);
			params.floodplainWidth = sf("Floodplain width", params.floodplainWidth, 0, 250);
			params.valleyDepth = sf("Valley depth", params.valleyDepth, 1, 60);
			params.terrainInfluence = sf("Terrain influence", params.terrainInfluence, 0, 1);
			params.elevationSensitivity = sf("Elevation sensitivity", params.elevationSensitivity, 0, 1);
		}
		if (advanced && ImGui.collapsingHeader("Hydrology")) {
			boolean auto = !params.fixedWaterLevel;
			if (ImGui.checkbox("Automatic water level", auto)) params.fixedWaterLevel = auto;
			if (params.fixedWaterLevel) params.waterLevel = si("Water level (Y)", params.waterLevel, -64, 320);
			else params.waterOffset = sf("Water level offset", params.waterOffset, -10, 10);
			params.tributaryFrequency = sf("Tributary frequency", params.tributaryFrequency, 0, 1);
			params.drainageInfluence = sf("Drainage influence", params.drainageInfluence, 0, 1);
			params.downstreamWidening = sf("Downstream widening", params.downstreamWidening, 0, 1);
			params.branching = sf("River branching", params.branching, 0, 1);
			params.oxbowLakes = sf("Oxbow lakes", params.oxbowLakes, 0, 1);
		}
		if (advanced && ImGui.collapsingHeader("Generation")) {
			if (ImGui.combo("Generation resolution", resIdx, new String[] { "1 block (finest)", "2 blocks", "4 blocks", "8 blocks (fastest)" })) {
				params.resolution = 1 << resIdx.get();
			}
			params.previewQuality = sf("Preview quality", params.previewQuality, 0.1f, 1f);
			params.scale = sf("Generation scale", params.scale, 0.25f, 4f);
		}

		if (advanced && ImGui.collapsingHeader("Control points (" + points.size() + ")")) {
			int remove = -1;
			for (int i = 0; i < points.size(); i++) {
				ImGui.pushID(i);
				ImGui.setNextItemWidth(220);
				ImGui.dragInt3("##pt", points.get(i), 1f);
				ImGui.sameLine();
				if (ImGui.smallButton("X")) remove = i;
				ImGui.popID();
			}
			if (remove >= 0) points.remove(remove);
		}

		params.minWidth = Math.min(params.minWidth, params.avgWidth);
		params.maxWidth = Math.max(params.maxWidth, params.avgWidth);
		if (!presetChanged && params.fingerprint() != before) {
			params.preset = RiverPreset.CUSTOM;
			presetIdx.set(RiverPreset.CUSTOM.ordinal());
		}

		ImGui.separator();
		if (ImGui.button("Undo last point")) callDelete();
		ImGui.sameLine();
		if (ImGui.button("Reverse direction")) {
			java.util.Collections.reverse(points);
		}
		ImGui.sameLine();
		if (ImGui.button("Clear points")) points.clear();
		ImGui.sameLine();
		if (ImGui.button("Rescan terrain")) {
			cache.clear();
			lastFp = Long.MIN_VALUE;
		}

		boolean canPlace = shownFinal && shown != null && shownResult != null && shownResult.count > 0 && job == null;
		ImGui.beginDisabled(!canPlace);
		if (ImGui.button("Place river (Enter)")) callConfirm();
		ImGui.endDisabled();

		ImGui.separator();
		ImGui.text(message);
		if (job != null) ImGui.text(job.stageLabel() + "  " + (int) (job.progress() * 100) + "%");
		if (shownResult != null) {
			ImGui.text(String.format("Main channel %.0f blocks, %d tributaries, %d threads, %d oxbows",
				shownResult.mainLength, shownResult.tributaryCount, shownResult.threadCount, shownResult.oxbowCount));
			if (shownResult.waterfallHeight > 1) ImGui.text("Tallest waterfall: " + shownResult.waterfallHeight + " blocks");
			ImGui.text(shownResult.count + " columns, " + shownBlocks + " blocks");
			for (String w : shownResult.warnings) ImGui.text("! " + w);
		}
	}
}
