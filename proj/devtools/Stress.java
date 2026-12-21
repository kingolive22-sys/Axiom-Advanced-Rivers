import ax.ax.river.core.*;
import ax.ax.river.generate.*;
import ax.ax.river.terrain.*;
import java.util.concurrent.*;

public class Stress {
	public static void main(String[] a) throws Exception {
		long[] ms = new long[2];
		// 1. single control point: should route downhill and produce a river of roughly riverLength
		RiverParams p = RiverParams.forPreset(RiverPreset.FOREST_RIVER);
		p.riverLength = 500;
		GenerationResult r = Harness.run(new double[]{300}, new double[]{450}, p, false, ms);
		System.out.printf("single point: main %.0f blocks (asked 500), cols %d, leaks %d, %d ms%n", r.mainLength, r.count, Harness.leaks(r), ms[0]);

		// 2. resolution settings all work and stay leak free
		for (int res : new int[]{1, 4, 8}) {
			RiverParams q = RiverParams.forPreset(RiverPreset.PLAINS_RIVER); q.resolution = res;
			GenerationResult x = Harness.run(new double[]{120,650,1250}, new double[]{420,560,520}, q, false, ms);
			System.out.printf("resolution %d: %d ms, main %.0f, leaks %d%n", res, ms[0], x.mainLength, Harness.leaks(x));
		}

		// 3. draft vs final
		RiverParams d = RiverParams.forPreset(RiverPreset.FOREST_RIVER);
		GenerationResult dr = Harness.run(new double[]{120,650,1250}, new double[]{420,560,520}, d, true, ms);
		System.out.printf("draft: %d ms, cols %d, leaks %d%n", ms[0], dr.count, Harness.leaks(dr));

		// 4. scale + water level options
		RiverParams s = RiverParams.forPreset(RiverPreset.FOREST_RIVER); s.scale = 2f; s.fixedWaterLevel = true; s.waterLevel = 60;
		GenerationResult sr = Harness.run(new double[]{120,650,1250}, new double[]{420,560,520}, s, false, ms);
		System.out.printf("scale 2 + fixed water 60: %d ms, cols %d, leaks %d%n", ms[0], sr.count, Harness.leaks(sr));

		// 5. cancellation: cancel shortly after start, must stop quickly
		RiverParams big = RiverParams.forPreset(RiverPreset.LARGE_MEANDERING).effective();
		double[] cx = {120,650,1250}, cz = {420,560,520};
		RiverGenerator.Region reg = RiverGenerator.coarseRegion(cx, cz, big);
		CoarseDem dem = Harness.coarse(reg);
		Cancel c = new Cancel();
		ExecutorService ex = Executors.newSingleThreadExecutor();
		Future<?> f = ex.submit(() -> { RiverModel m = RiverGenerator.buildModel(cx, cz, big, dem, c);
			ColumnStore st = Harness.fine(m.tiles()); return RiverGenerator.carve(m, st, false, c); });
		Thread.sleep(1500); long t0 = System.nanoTime(); c.cancel();
		try { f.get(); System.out.println("cancel: finished before cancel took effect"); }
		catch (ExecutionException e) { System.out.printf("cancel: stopped in %d ms (%s)%n", (System.nanoTime()-t0)/1_000_000, e.getCause().getClass().getSimpleName()); }
		ex.shutdown();

		// 6. very large river: 3000 x 1600 blocks diagonal
		RiverParams h = RiverParams.forPreset(RiverPreset.LARGE_MEANDERING);
		Runtime rt = Runtime.getRuntime(); System.gc(); long m0 = rt.totalMemory() - rt.freeMemory();
		GenerationResult hr = Harness.run(new double[]{0, 1500, 3000}, new double[]{200, 900, 1200}, h, false, ms);
		long m1 = rt.totalMemory() - rt.freeMemory();
		System.out.printf("huge: %d ms, %d tiles, main %.0f blocks, cols %d, leaks %d, heap +%d MB%n", ms[0], ms[1], hr.mainLength, hr.count, Harness.leaks(hr), (m1 - m0) / 1_000_000);
	}
}
