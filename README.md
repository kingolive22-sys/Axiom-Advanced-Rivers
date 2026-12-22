# Ax River – procedural river generator for Axiom

A client-side Fabric mod that adds a **River Generator** tool to [Axiom](https://axiom.moulberry.com/).
Draw a path across the landscape and get a hydrology-driven river system: meanders, changing width and
depth, floodplains, valleys, erosion, point bars, sandbars, islands, tributaries, oxbows and natural
mouths into lakes and oceans — with a live preview and Axiom's normal undo/redo.

Targets: Minecraft 26.2, Fabric Loader ≥ 0.20.1, Java 25, Axiom (client API 2.0.x).

## Build (no local setup needed)
This project has **not yet been compiled with Gradle or launched in Minecraft** (the environment it was written in
could not reach the Fabric/Mojang servers). To get the jar without installing anything:
push the project to a GitHub repository; the included `.github/workflows/build.yml` builds it with Java 25 and
publishes `ax-river-*.jar` under *Actions -> latest run -> Artifacts*. Or run `./gradlew build` locally
(JDK 25); the jar is `build/libs/ax-river-<version>.jar` (use the one without `-sources`).
If the build reports an unknown Minecraft method, see "Known limitations" -> *Unverified against Minecraft 26.2*.

## Install
1. Install Fabric Loader, Fabric API and Axiom for Minecraft 26.2.
2. Drop the built `ax-river-<version>.jar` into `mods/`.
3. Start the game. In Axiom's editor mode the tool appears as **River Generator**.

## Use
| Input | Action |
|---|---|
| Right click | add a control point on the terrain |
| Enter | place the river (enabled when the *full quality* preview is ready) |
| Delete | remove the last control point |

* **One point**: the river flows downhill from it along the drainage path for *River length* blocks.
* **Two or more points**: the river is routed between them, avoiding hills (strength = *Elevation sensitivity*),
  then meandered. It always passes through your points. Points can be edited numerically in the panel.
* Every change cancels the running job and starts a fast **draft**; after a short pause the **full quality**
  version is generated. The final preview *is* the block region that gets committed, so it is exact.
* Same settings + same seed = identical river. *New seed* gives a different one.
* Presets: Mountain Stream, Alpine River, Forest River, Plains River, Large Meandering River, Braided River.
* Settings persist in `config/ax-river.properties`.

### Menu and hologram
The panel starts in a **simple menu** (preset, width, depth, windiness, terrain edit reach, seed, hologram).
Tick **Advanced options** for every setting. After the first control point a translucent **hologram** of the river
is shown in the world (toggle it and set its opacity in the panel); Enter places exactly what the hologram shows.

### Features
* **Follow terrain down to water**: click once and the river runs downhill until it reaches a lake, river or ocean
  (puddles are ignored). With several points it passes through them first. A hollow too deep to leave ends in a pond.
* **Mountains and cliffs** are gone around when there is a way; the river only undercuts the foot of the slope. The
  panel warns when there is no way around. *Elevation sensitivity* sets how large a detour is allowed.
* **Waterfalls** gather steep descents into tall falls with a plunge pool (*Smallest waterfall* sets the minimum).
* **Bank decoration**: reeds, grass, ferns, mossy rocks, fallen logs, seagrass and lily pads.
* **Natural banks**: the shore is the ground that was already there, and steep cuts show the layers the world really has
  at that depth. *Sand on banks* adds beaches, mostly inside bends. *Erosion* sets how rough things get: gullies, slumps,
  ledges and a ragged shoreline. Low plants move with the ground, and trees are removed whole or left standing.
* **Oxbow lakes**: abandoned loops beside the river, on fairly level ground.

**Terrain edit reach** is a hard limit (in blocks beyond the river bank) on how far terrain may be changed. Changes
fade smoothly to nothing at that distance, erosion never acts outside it, existing lakes/ocean floors are never
repainted, and trees or plants are left alone where the ground would move by only one block. Raise it for wider valleys.

### Settings
River shape (length, average/min/max width, max depth, meandering, curvature, complexity) · Terrain (erosion,
bank slope, floodplain width, valley depth, terrain influence, elevation sensitivity) · Hydrology (automatic
or fixed water level, tributary frequency, drainage influence, downstream widening, branching) · Generation
(seed, resolution 1/2/4/8, draft quality, scale).

## How it works
`src/main/java/ax/ax/river` is a pure-Java engine with **no Minecraft dependency**:

| Package | Role |
|---|---|
| `terrain` | `CoarseDem` (analysis grid) and `ColumnStore` (sparse 32×32 tiles; only tiles near the river exist) |
| `hydrology` | priority-flood depression filling, D8 flow + accumulation, terrain-aware A* path planning, kinematic meander migration with neck cutoffs (oxbows), width/depth profiles, drainage-based tributaries, island/braid splitting |
| `erosion` | water-level profile, cross-section carver (cut bank, point bar, thalweg shift, floodplain, valley wall), carve-delta smoothing, particle hydraulic erosion, thermal erosion, lake flooding, leak-proof sealing |
| `generate` | the pipeline and result container |

`src/client/java/ax/ax/client` is the Axiom/Minecraft layer: `axiom` (service lookup), `world` (column scanner,
palette, block mapping, time-sliced `BlockRegion` builder) and `tool` (the `CustomTool`, ImGui panel, staged job).

Threading: world *reads* and `BlockRegion` building happen on the main thread in ≈6 ms slices; all heavy math
runs on Axiom's shared pool, is polled (never awaited) and is cancelled cooperatively. Nothing writes to the
world except Axiom's own `pushBlockRegionChange`.

Water guarantees: every water cell's four neighbours are water, or solid up to that level (no spilling onto
land, no holes). Water levels never rise downstream; where they step down the pools touch directly, so the
water cascades over the step. Existing lakes/oceans are joined, never built through.

## Development
`./devtools/run.sh forest FOREST_RIVER` compiles the engine with a plain JDK 25 and renders a river on a
synthetic landscape to `/tmp/forest.png`, checking determinism, seed sensitivity and water leaks.
`./devtools/run.sh stress` runs cancellation / resolution / huge-river checks.
`AxiomClientAPI/` is a copy (MIT) of the API sources the tool was written against.
Build the mod with `./gradlew build`.

## Known limitations
* **Unverified against Minecraft 26.2 / Axiom 26.2**: the Axiom and ImGui calls were type-checked against the real
  API sources, but the ~8 Minecraft calls in `world/WorldScanner.java` and `world/Materials.java` were written from
  memory of the 1.21.x/26.x API and may need a rename. The public Axiom API targets 26.1; compatibility with the
  Axiom build for 26.2 is assumed, not tested.
* Only loaded chunks can be read: columns in unloaded chunks are skipped. Stay within render distance
  or "Rescan terrain" after loading more.
* Control points can be added, deleted and edited numerically, but the Axiom API has no gizmo-drag hook,
  so they cannot be dragged in the 3D view.
* Generated terrain only replaces the surface layers: caves under the carved area are not repaired.
* Very large rivers read many columns on the main thread; expect the "Reading terrain" stage to take a few seconds.
* Fine scanned terrain is cached between regenerations; if you change the world by other means, press *Rescan terrain*.
