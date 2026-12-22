package ax.ax.client.tool;

import ax.ax.client.axiom.AxiomServices;
import ax.ax.client.world.BlockPalette;
import ax.ax.client.world.RegionBuilder;
import ax.ax.client.world.WorldScanner;
import ax.ax.river.core.Cancel;
import ax.ax.river.core.RiverParams;
import ax.ax.river.generate.GenerationResult;
import ax.ax.river.generate.RiverGenerator;
import ax.ax.river.generate.RiverModel;
import ax.ax.river.terrain.CoarseDem;
import ax.ax.river.terrain.ColumnStore;
import com.moulberry.axiomclientapi.regions.BlockRegion;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ForkJoinPool;

/**
 * One generation attempt. World reads happen on the main thread in short time slices (step); all the
 * heavy computation runs on Axiom's shared worker pool and is polled, never waited on, so the game
 * never freezes. Cancelling just flips a token: workers stop at their next check.
 */
final class RiverJob {
	enum Stage { COARSE, PLAN, FINE, CARVE, BUILD, DONE, FAILED, CANCELLED }

	final boolean draft;
	final Cancel cancel = new Cancel();
	Stage stage;
	String error = "";
	GenerationResult result;
	RegionBuilder builder;

	private final double[] cx, cz;
	private final RiverParams p;
	private final ScanCache cache;
	private final WorldScanner scanner;
	private final BlockPalette palette;
	private final ForkJoinPool pool;
	private final Logger log;
	private final RiverGenerator.Region region;
	private final CoarseDem dem;
	private int coarseNext;
	private Future<RiverModel> planFuture;
	private Future<GenerationResult> carveFuture;
	private RiverModel model;
	private ColumnStore store;
	private final ArrayDeque<Long> pendingTiles = new ArrayDeque<>();
	private int totalTiles;

	RiverJob(double[] cx, double[] cz, RiverParams effective, boolean draft, ScanCache cache, WorldScanner scanner,
			BlockPalette palette, ForkJoinPool pool, Logger log) {
		this.cx = cx; this.cz = cz; this.p = effective; this.draft = draft;
		this.cache = cache; this.scanner = scanner; this.palette = palette; this.pool = pool; this.log = log;
		this.region = RiverGenerator.coarseRegion(cx, cz, effective);
		if (cache.dem != null && region.equals(cache.demRegion)) {
			dem = cache.dem;
			startPlan();
		} else {
			dem = new CoarseDem(region.x0(), region.z0(), region.cell(), region.nx(), region.nz());
			stage = Stage.COARSE;
		}
	}

	boolean finished() {
		return stage == Stage.DONE || stage == Stage.FAILED || stage == Stage.CANCELLED;
	}

	void cancel() {
		cancel.cancel();
		if (planFuture != null) planFuture.cancel(true);
		if (carveFuture != null) carveFuture.cancel(true);
		if (builder != null) builder.region().clear();
		stage = Stage.CANCELLED;
	}

	/** 0..1 overall progress, for the status line. */
	float progress() {
		return switch (stage) {
			case COARSE -> 0.20f * coarseNext / Math.max(1, dem.nx * dem.nz);
			case PLAN -> 0.25f;
			case FINE -> 0.30f + 0.20f * (totalTiles - pendingTiles.size()) / Math.max(1, totalTiles);
			case CARVE -> 0.60f;
			case BUILD -> 0.70f + 0.30f * builder.done() / Math.max(1, builder.total());
			default -> 1f;
		};
	}

	String stageLabel() {
		return switch (stage) {
			case COARSE -> "Reading terrain";
			case PLAN -> "Planning river network";
			case FINE -> "Reading valley columns";
			case CARVE -> "Carving and eroding";
			case BUILD -> "Building preview";
			case DONE -> "Done";
			case FAILED -> "Failed";
			case CANCELLED -> "Cancelled";
		};
	}

	private void fail(Throwable t) {
		if (t instanceof CancellationException) {
			stage = Stage.CANCELLED;
			return;
		}
		Throwable c = t instanceof ExecutionException && t.getCause() != null ? t.getCause() : t;
		if (c instanceof CancellationException) {
			stage = Stage.CANCELLED;
			return;
		}
		error = c.getClass().getSimpleName() + ": " + c.getMessage();
		log.error("River generation failed", c);
		stage = Stage.FAILED;
	}

	private void startPlan() {
		stage = Stage.PLAN;
		planFuture = pool.submit(() -> RiverGenerator.buildModel(cx, cz, p, dem, cancel));
	}

	/** Advance on the main thread for at most {@code budgetNanos}. */
	void step(ClientLevel level, long budgetNanos) {
		long end = System.nanoTime() + budgetNanos;
		try {
			switch (stage) {
				case COARSE -> stepCoarse(level, end);
				case PLAN -> {
					if (planFuture.isDone()) {
						model = planFuture.get();
						startFine();
					}
				}
				case FINE -> stepFine(level, end);
				case CARVE -> {
					if (carveFuture.isDone()) {
						result = carveFuture.get();
						if (result.count == 0) {
							builder = new RegionBuilder(result, store, palette, AxiomServices.newBlockRegion());
							stage = Stage.DONE;
						} else {
							builder = new RegionBuilder(result, store, palette, AxiomServices.newBlockRegion());
							stage = Stage.BUILD;
						}
					}
				}
				case BUILD -> {
					if (builder.step(level, Math.max(1_000_000L, end - System.nanoTime()))) stage = Stage.DONE;
				}
				default -> { }
			}
		} catch (Throwable t) {
			fail(t);
		}
	}

	private void stepCoarse(ClientLevel level, long end) {
		int total = dem.nx * dem.nz;
		while (coarseNext < total) {
			int i = coarseNext % dem.nx, j = coarseNext / dem.nx;
			scanner.scan(level, dem.sampleX(i), dem.sampleZ(j));
			dem.set(i, j, scanner.ok, scanner.ok ? scanner.ground : 0, scanner.ok ? scanner.water : CoarseDem.NO_WATER);
			coarseNext++;
			if ((coarseNext & 127) == 0 && System.nanoTime() > end) return;
		}
		cache.dem = dem;
		cache.demRegion = region;
		startPlan();
	}

	private void startFine() {
		store = new ColumnStore();
		ArrayList<Long> need = new ArrayList<>(model.tiles());
		Collections.sort(need);
		cache.trim();
		for (long k : need) {
			ColumnStore.Tile t = cache.tiles.get(k);
			if (t != null) store.adopt(k, t);
			else pendingTiles.add(k);
		}
		totalTiles = pendingTiles.size();
		stage = Stage.FINE;
	}

	private void stepFine(ClientLevel level, long end) {
		while (!pendingTiles.isEmpty()) {
			long key = pendingTiles.poll();
			int tx = ColumnStore.keyX(key), tz = ColumnStore.keyZ(key);
			ColumnStore.Tile tile = new ColumnStore.Tile();
			for (int lz = 0; lz < ColumnStore.TS; lz++) {
				for (int lx = 0; lx < ColumnStore.TS; lx++) {
					scanner.scan(level, tx * ColumnStore.TS + lx, tz * ColumnStore.TS + lz);
					tile.set(lx, lz, scanner.ok, scanner.ok ? scanner.ground : 0, scanner.ok ? scanner.water : ColumnStore.INVALID,
						scanner.ok ? scanner.top : 0, scanner.ok ? scanner.state : -1, scanner.ok ? scanner.cover : 0);
				}
			}
			cache.tiles.put(key, tile);
			store.adopt(key, tile);
			if (System.nanoTime() > end) return;
		}
		stage = Stage.CARVE;
		carveFuture = pool.submit(() -> RiverGenerator.carve(model, store, draft, cancel));
	}

	BlockRegion region() {
		return builder == null ? null : builder.region();
	}

	ColumnStore store() {
		return store;
	}
}
