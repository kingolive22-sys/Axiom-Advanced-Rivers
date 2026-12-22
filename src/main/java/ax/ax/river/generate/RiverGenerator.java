package ax.ax.river.generate;

import ax.ax.river.core.Cancel;
import ax.ax.river.core.Noise;
import ax.ax.river.core.Rng;
import ax.ax.river.core.RiverParams;
import ax.ax.river.erosion.Carver;
import ax.ax.river.erosion.Decorator;
import ax.ax.river.erosion.DeltaSmoother;
import ax.ax.river.erosion.Finisher;
import ax.ax.river.erosion.Grid;
import ax.ax.river.erosion.HydraulicErosion;
import ax.ax.river.erosion.Mat;
import ax.ax.river.erosion.SegmentIndex;
import ax.ax.river.erosion.ThermalErosion;
import ax.ax.river.erosion.WaterProfile;
import ax.ax.river.erosion.Weathering;
import ax.ax.river.geometry.Line;
import ax.ax.river.geometry.Reach;
import ax.ax.river.hydrology.FlowAnalysis;
import ax.ax.river.hydrology.MeanderSim;
import ax.ax.river.hydrology.PathPlanner;
import ax.ax.river.hydrology.ProfileBuilder;
import ax.ax.river.hydrology.SplitBuilder;
import ax.ax.river.hydrology.TributaryBuilder;
import ax.ax.river.terrain.CoarseDem;
import ax.ax.river.terrain.ColumnStore;

import java.util.ArrayList;
import java.util.List;

/**
 * The generation pipeline. Stages that need to read the world are separated from pure computation so
 * the caller can read the world on the main thread and run the heavy parts on workers:
 *
 *   coarseRegion -> [scan coarse DEM] -> buildModel -> [scan fine tiles] -> carve
 */
public final class RiverGenerator {
	private RiverGenerator() {}

	/** Area the coarse DEM must cover, in blocks, plus the cell size to use. */
	public record Region(int x0, int z0, int x1, int z1, int cell) {
		public int nx() { return (x1 - x0) / cell + 1; }
		public int nz() { return (z1 - z0) / cell + 1; }
	}

	public static Region coarseRegion(double[] cx, double[] cz, RiverParams p) {
		double minX = Double.MAX_VALUE, minZ = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
		for (int i = 0; i < cx.length; i++) {
			minX = Math.min(minX, cx[i]); maxX = Math.max(maxX, cx[i]);
			minZ = Math.min(minZ, cz[i]); maxZ = Math.max(maxZ, cz[i]);
		}
		if (cx.length == 1 && !p.followToWater) {
			double r = p.riverLength * 0.8;
			minX -= r; maxX += r; minZ -= r; maxZ += r;
		}
		if (p.followToWater) {
			int l = cx.length - 1;
			double r = p.searchDistance;
			minX = Math.min(minX, cx[l] - r); maxX = Math.max(maxX, cx[l] + r);
			minZ = Math.min(minZ, cz[l] - r); maxZ = Math.max(maxZ, cz[l] + r);
		}
		double W = p.avgWidth;
		double meander = p.meandering * W * (1.5 + 2.6 * p.curvature) * 2.4;
		double influence = SegmentIndex.influenceRadius(W, p.floodplainWidth, p.valleyDepth, p);
		double catchment = p.tributaryFrequency > 0.02 ? Math.min(260, W * 40) : 0;
		double buf = PathPlanner.bandRadius(p) + meander + influence + catchment;
		int x0 = (int) Math.floor(minX - buf), z0 = (int) Math.floor(minZ - buf);
		int x1 = (int) Math.ceil(maxX + buf), z1 = (int) Math.ceil(maxZ + buf);
		double area = (double) (x1 - x0) * (z1 - z0);
		int cell = Math.max(1, p.resolution);
		cell = Math.max(cell, (int) Math.ceil(Math.sqrt(area / 1_500_000.0)));
		return new Region(x0, z0, x1, z1, cell);
	}

	/** Stage 2: plan the whole network from the coarse DEM. Pure computation, safe on a worker thread. */
	public static RiverModel buildModel(double[] cx, double[] cz, RiverParams p, CoarseDem dem, Cancel cancel) {
		List<String> warnings = new ArrayList<>();
		FlowAnalysis flow = new FlowAnalysis(dem, p.followToWater);
		cancel.check();
		Line guide = PathPlanner.plan(cx, cz, p, dem, flow, warnings, cancel);
		cancel.check();
		double[] ccx = cx, ccz = cz;
		if (cx.length == 1 || p.followToWater) { // the planner chose the end: hold on to it as well
			ccx = java.util.Arrays.copyOf(cx, cx.length + 1);
			ccz = java.util.Arrays.copyOf(cz, cz.length + 1);
			ccx[cx.length] = guide.x[guide.n - 1];
			ccz[cz.length] = guide.z[guide.n - 1];
		}
		MeanderSim.Result sim = MeanderSim.run(guide, ccx, ccz, p, dem, cancel);
		cancel.check();
		Noise noise = new Noise(Rng.sub(p.seed, 41));
		Reach main = new Reach(Reach.Kind.MAIN, sim.line);
		ProfileBuilder.buildMain(main, p, dem, flow, noise);
		List<Reach> all = new ArrayList<>();
		all.add(main);
		all.addAll(TributaryBuilder.build(main, p, dem, flow, noise, cancel));
		cancel.check();
		all.addAll(SplitBuilder.build(main, p, dem, noise));
		sim.oxbows.addAll(SplitBuilder.abandonedLoops(main, all.subList(1, all.size()), p, dem));
		all.addAll(SplitBuilder.oxbows(main, sim.oxbows, p));
		if (main.line.n < 3) warnings.add("The river is too short; place the control points farther apart.");
		return new RiverModel(all, SegmentIndex.build(all, p), p, warnings);
	}

	/** Stage 4: carve, erode and finish. Pure computation over the already scanned tiles. */
	public static GenerationResult carve(RiverModel model, ColumnStore store, boolean draft, Cancel cancel) {
		RiverParams p = model.params;
		GenerationResult res = new GenerationResult();
		res.warnings.addAll(model.warnings);
		WaterProfile.compute(model.reaches, store, p, res.warnings);
		cancel.check();
		Noise noise = new Noise(Rng.sub(p.seed, 51));
		Grid g = Carver.carve(model.segments, store, p, noise, cancel);
		cancel.check();
		Finisher.floodLakes(g, store);
		DeltaSmoother.run(g, draft ? 4 : 8);
		Weathering.run(g, p, noise);
		double quality = draft ? Math.max(0.05, p.previewQuality * 0.5) : 1.0;
		HydraulicErosion.run(g, p, quality, cancel);
		ThermalErosion.run(g, p, draft ? 2 : 5, cancel);
		DeltaSmoother.confine(g);
		cancel.check();
		Finisher.seal(g, store);
		collect(g, store, noise, res);
		clearCanopies(g, store, res);
		if (p.decoration > 0.01) Decorator.run(g, store, p, res.decor);
		for (Reach r : model.reaches) {
			res.reachCount++;
			switch (r.kind) {
				case MAIN -> res.mainLength = r.length();
				case TRIBUTARY -> res.tributaryCount++;
				case OXBOW -> res.oxbowCount++;
				case THREAD -> res.threadCount++;
			}
		}
		return res;
	}

	private static void collect(Grid g, ColumnStore store, Noise noise, GenerationResult res) {
		Finisher.forEach(g, (x, z, t, k) -> {
			float h = g.h[t][k];
			if (Float.isNaN(h) || !store.valid(x, z)) return;
			int f = g.flag[t][k];
			int g0 = store.ground(x, z), ow = store.water(x, z), top0 = store.top(x, z);
			boolean wet = (f & Grid.WET) != 0;
			int g1, wOut;
			if (wet) {
				int w = g.w[t][k];
				g1 = Math.min((int) Math.floor(h), w - 1);
				wOut = w;
			} else {
				g1 = Math.round(h);
				wOut = (ow != ColumnStore.INVALID && ow > g1) ? ow : ColumnStore.INVALID;
			}
			byte mat = g.mat[t][k];
			int pour = wet ? Finisher.pouringInto(g, x, z) : Grid.NO_W;
			if (pour != Grid.NO_W) res.waterfallHeight = Math.max(res.waterfallHeight, pour - wOut);
			// leave trees and plants alone where the ground would only move by one block, unless that block holds water back
			boolean special = (f & (Grid.WET | Grid.BAR | Grid.BANK | Grid.SILL | Grid.SEAL | Grid.LAKE)) != 0;
			if (!special && Math.abs(g1 - g0) <= 1 && top0 > g0 && !Finisher.holdsWater(g, x, z, g0)) return;
			if (!wet && mat == Mat.KEEP && g1 < g0) {
				// grass holds on gentle ground; steep faces and patches of deep cuts show the layers beneath
				double bare = noise.n2(x * 0.13 + 33, z * 0.13);
				if (Finisher.steepness(g, x, z) >= 1.6 - 1.2 * bare || (g0 - g1 >= 3 && bare > 0.22)) mat = Mat.EXPOSED;
			}
			boolean surfaceChange = mat != Mat.KEEP && (f & (Grid.WET | Grid.BAR | Grid.BANK | Grid.SILL | Grid.SEAL)) != 0;
			boolean waterChange = wet ? wOut != ow : (ow != ColumnStore.INVALID && wOut != ow);
			if (g1 != g0 || waterChange || surfaceChange) {
				g.flag[t][k] = f | Grid.EDITED;
				res.add(x, z, g0, g1, wOut, top0, mat, (byte) (f & 0x7F), pour == Grid.NO_W ? ColumnStore.INVALID : pour);
			}
		});
	}

	private static final int BRANCHES = 5;

	/**
	 * Trees come down whole or not at all: branches go only if the nearest trunk stood on edited ground, and stay
	 * (even over the water) if the tree itself is still standing.
	 */
	private static void clearCanopies(Grid g, ColumnStore store, GenerationResult res) {
		for (int i = 0; i < res.count; i++) {
			int x = res.x[i], z = res.z[i];
			if (store.cover(x, z) == ColumnStore.OVERHANG && !treeRemoved(g, store, x, z)) res.top0[i] = res.g0[i];
		}
		Finisher.forEach(g, (x, z, t, k) -> {
			if ((g.flag[t][k] & Grid.EDITED) == 0 && store.cover(x, z) == ColumnStore.OVERHANG && treeRemoved(g, store, x, z)) {
				res.canopy.add(new int[] { x, z, Math.max(store.ground(x, z), store.water(x, z)) + 1, store.top(x, z) });
			}
		});
	}

	private static boolean treeRemoved(Grid g, ColumnStore store, int x, int z) {
		int best = Integer.MAX_VALUE;
		boolean removed = false;
		for (int dz = -BRANCHES; dz <= BRANCHES; dz++) {
			for (int dx = -BRANCHES; dx <= BRANCHES; dx++) {
				int d = dx * dx + dz * dz;
				if (d >= best || store.cover(x + dx, z + dz) != ColumnStore.TRUNK) continue;
				best = d;
				removed = (g.flag(x + dx, z + dz) & Grid.EDITED) != 0;
			}
		}
		return removed;
	}
}
