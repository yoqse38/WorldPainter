# Generating and exporting worlds with MCP

The stdio server built by [build.ps1](build.ps1) has 40 tools. Use the generated `.local/mcp.json` in a compatible MCP client. Reload any earlier client configuration so it uses the rebuilt JAR. A running Java process must be restarted to load changes.

## From a blank map to Minecraft Java Edition

Call these tools in sequence in **one MCP session**. Each object below is the tool's arguments. Output names must be new and contain 1–48 ASCII letters, digits, underscores or hyphens. Files go beside the configured output path. The default directory is `.local`.

| Tool | Arguments |
| --- | --- |
| create_world | `{"name":"Coast","size":1000,"seed":817,"style":"ISLAND","mountains":116,"erosion":2,"assets":false}` |
| simulate_erosion | `{"x":-85,"y":-160,"span":320,"iterations":3}` |
| generate_road | `{"x":-250,"y":40,"x2":-120,"y2":135,"radius":2}` |
| generate_city | `{"x":-115,"y":115,"blocks":3}` |
| audit_world | `{"span":1000}` |
| render_map | `{"name":"Coast3D","mode":"RELIEF","width":1600}` |
| render_map | `{"name":"CoastOrbit","mode":"ORBIT"}` |
| checkpoint | `{"name":"Coast"}` |
| export_minecraft | `{"name":"Coast","background":true}` |
| job_status | `{}` |

Poll job_status until busy is false and check progress and result. Only status calls are accepted during a job. Background mode also works for create_world, regenerate and expand_world. Keep the server alive. Generation reports tile progress. Export reports its stage. A failed export may leave an isolated export-* staging directory.

The save folder contains level.dat and Anvil region files. Generated worlds target the WorldPainter Java 1.19–1.20.4 platform, using data version 3105. Close Minecraft before copying the folder into your chosen Java installation's saves directory. A ZIP should be unpacked to one directory containing level.dat. The server does not install the save or run Minecraft.

## Boundaries and resources

* Horizontal coordinates are WorldPainter X and Y, corresponding to Minecraft X and Z. A size of 1000 defines a centred playable square from -500 through 499 on both axes. Its 64 WorldPainter tiles cover 1024 × 1024 blocks. Minecraft stores whole chunks. The extra twelve blocks on each side sit outside the configured border. Generation takes a single square size. Use even sizes for integer border edges.
* The accepted range is 256–16384. Larger requests are subject to a JVM heap check. The 1000 case was verified through export. Scale smoke tests generated a 4096 island and an 8192 flat world. The default JVM heap here rejected 16384. A larger heap needs sufficient physical memory too. A successful generation does not guarantee enough memory for export.
* Workers generate independent tiles, including a halo for the thermal erosion filter. The terrain-cache folder holds raw float height grids keyed by generation settings. Each tile takes 64 KiB. Identical jobs reuse completed grids after interruption. Set diskCache to false to disable this. The assembled WorldPainter project still resides in RAM.
* expand_world keeps existing tiles and adds new ones. Use the same seed and settings. The new landmass scales to the new size, so check seams in the preview. Expansion does not re-place settlements on the new tiles.

## Terrain and structures

Choose ISLAND, CONTINENT or FLAT. The parameters sea, mountains and erosion adjust sea level, ridge amplitude and thermal erosion iterations. The booleans rivers, biomes, forest, caves, roads and settlements control passes. FLAT fixes the ground height. Disable other passes when a bare plane is needed. The island river follows a carved meander. Caves and native object layers are realized during Minecraft export. Hydraulic erosion is a separate local droplet simulation. generate_road routes around steep or wet ground using A* and raises crossings. Existing road grades and house foundations can change the terrain.

The optional assets switch reads **trusted local** Sponge files from `assets/Worldpainter Aesthetic Build Pack.zip` beside the configured output. It also reads redwoods and roadside details from the [optional local packs](BLOCKS.md). It selects mossy trees, medieval buildings and ruins, excluding schematics with entities or block entities. Check the returned assets and warnings. No third-party content is bundled. The settlements pass uses this pack. generate_city instead synthesizes houses and streets without external assets. Its blocks parameter counts lots per side. It skips submerged lots.

Use blueprint_save from the voxel workspace, then scatter_blueprints with a name and centre x,y. Configure count, span, seed, spacing, level and tolerance. Anchors describe placement attempts. WorldPainter may skip objects due to collisions. Use custom_layers to inspect current indexes and set_layer to change visible and export independently. The changes affect native custom layers. Levelling and other terrain edits remain in place.

Block Studio can use a local block PNG directory via `./studio/build.ps1 -BlockTextures C:/path/to/textures/block`. It projects matching PNGs onto cubes with fallback colours for missing files. Special block models, animation and biome tinting are not reproduced. HOUSE and BRIDGE create voxel structures within a box. BRIDGE arches along X. The voxel combine option supports REPLACE, UNION, SUBTRACT and INTERSECT. Intersection is clipped to the supplied box.

## Iteration and recovery

* render_map modes RELIEF, OVERHEAD, HEIGHT, SLOPE, BIOME and OBJECTS return inline PNGs and write files. ORBIT creates an offline HTML height mesh for a WebGL browser. Use x,y,span to inspect a region. The default span is capped at 4096. These previews show terrain and estimated canopy. OBJECTS marks layer anchors. Use [block_atlas or render_blocks](BLOCKS.md) for saved block geometry.
* audit_world counts connected gravel components and flags object anchors with nearby drops. These are heuristics for review. Gravel can occur without a road, and an anchor can have a valid overhang. Inspect the reported coordinates before editing.
* recipes lists named in-memory parameters. regenerate copies a source recipe under a new name with overrides. Example `{"source":"Coast","name":"Bare","forest":false,"roads":false}`. This rebuilds terrain. Later manual changes are not replayed.
* The first create_world replaces the initial surface. Save any existing work first or specify autoCheckpoint true. Further generations and expansions default to an automatic .world checkpoint. checkpoints lists session snapshots and restore_checkpoint takes a name. To resume after restarting, give the trusted .world path in place of --new. The voxel workspace uses separate .schem files. Large edits clear surface undo history, so checkpoint before them.

## Tests

After building, run the commands below. test_atlas.py uses a temporary folder without assets by default. Passing an existing output directory and a new simple label enables assets and keeps the generated project, previews and save. The independent verifier checks level metadata, decompresses each region chunk, checks coordinates and status, and inspects block palettes. It does not launch the game.

```powershell
python -B studio/test_atlas.py
python -B studio/test_atlas.py .local MyIsland
python -B studio/verify_save.py .local/MyIsland 1000
```
