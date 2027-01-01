# Inspecting a Minecraft Java save

Use **world_view** for a complete 1:1 mesh and inline PNG. Use **block_atlas** for an offline browser of saved chunks. Use **render_blocks** to give an AI an inline PNG and the same slice as an interactive WebGL file. Both read actual Java 1.19 region data. The older render_map tool remains a quick terrain preview for an unfinished project.

## Local setup

After [building Studio](README.md), run the following in the repository root.

```powershell
./studio/assets.ps1
./studio/build.ps1
```

The asset script looks up Java 1.19 in [Mojang's version manifest](https://piston-meta.mojang.com/mc/game/version_manifest_v2.json), verifies the temporary client archive against the published SHA-1 and unpacks block PNGs, blockstates and models under .local/assets. It never runs the client. Existing local resources take precedence. Local resources, world files, and the generated HTML files that embed selected textures stay outside Git. The Minecraft client is unnecessary for generation and inspection.

Refresh the client entry from .local/mcp.json and restart the stdio process. The new configuration points at the rendering resources even if output goes to a different directory. Use trusted local saves and packs only. The pack switch reads these optional ZIPs from the assets directory next to the configured output file.

* Worldpainter Aesthetic Build Pack.zip provides mossy trees, hamlets and ruins.
* Ultimate WP starter pack.zip provides redwoods.
* World Edit Essential Pack.zip provides roadside models.

## Generate, inspect and edit

These calls use fresh names. Existing output files are never replaced. Use X and Z for horizontal block coordinates and Y for elevation. The surface painting tools still call the two horizontal axes X and Y.

| Tool | Arguments |
| --- | --- |
| create_world | `{"size":1000,"seed":817,"assets":true,"name":"Delta"}` |
| generate_farm | `{"x":30,"z":7,"width":21,"length":15}` |
| checkpoint | `{"name":"Delta"}` |
| export_minecraft | `{"name":"Delta","volumetric":true,"background":true}` |
| job_status | `{}` |
| world_view | `{"save":"Delta","name":"Delta-Complete","size":1000}` |
| block_atlas | `{"save":"Delta","name":"Delta-Atlas","size":1000}` |
| render_blocks | `{"save":"Delta","name":"Delta-Farm","x":30,"z":7,"span":32,"width":1400,"angle":30,"pitch":28}` |
| read_blocks | `{"save":"Delta","x":20,"z":0,"y":68,"x2":40,"z2":14,"y2":98,"find":"wheat"}` |

Wait for background export to finish before calling the next tool. The optional volumetric pass cuts winding openings by evaluating a three-dimensional density field below high ground. This pass and the optional entity and voxel overlays happen in the newly staged save. Checkpoints contain the WorldPainter terrain and object layers. Use the same options on subsequent exports.

### Whole-world view

Open the generated HTML in WebGL 2. One block is one world unit in every axis. The viewer stores a raw, base64-encoded instance for every exposed face, sharing model and texture tables. It omits buried faces and has no geometry compression, decimation or distance sampling. The default covers X and Z from -500 through 499 and Y from -64 through 319. The maximum side is 1024. Set x and z to move the centre or bottom and top to remesh a vertical slice. Face count determines memory and GPU requirements. The harbour example uses about 128 MB of HTML.

Drag to orbit, Shift-drag to pan and scroll over a landmark to zoom. Fit world restores the camera. The daylight slider changes the balance between sky and block light. Disable water animation to save GPU work. Synchronous calls also return a PNG for visual inspection. With background enabled, job_status returns the paths after generation.

### Author a harbour

Run `python -B studio/harbour.py MyHarbour` from the repository root with a fresh name after local setup. The example uses grade_path to cut the inlet, prepare terraces and lay connected roads. It uses voxel_batch to build an arched bridge, a windmill, a beacon, houses, an orchard and moorings. The .world checkpoint holds the terrain and object layers. Keep the script for rebuilding the final voxel and entity pass. The Minecraft save includes those edits. To inspect it call world_view with save MyHarbour and a fresh viewer name.

grade_path accepts points such as `[{"x":-20,"y":68,"z":0},{"x":10,"y":72,"z":4}]`. Set radius for the level core, blend for the smooth shoulder, terrain for the surface and optionally biome for a numeric biome ID. It clears tree and cave layers around the core. Checkpoint first.

### Persistent selections and deformation

Call voxel_selection with name, radius and a list of XYZ points to save a swept 3D stroke. For example, `{"name":"Arch","radius":2,"points":[{"x":0,"y":0,"z":0},{"x":4,"y":5,"z":0},{"x":8,"y":0,"z":0}]}` creates a mask. Supply selection Arch to voxel_preview, voxel_apply or a voxel_batch step. The edit box and absolute mask both restrict writes. Crop support validation still applies. MOVE, MIRROR and ROTATE reject destination masks. Reuse source and other mask names with ADD, REMOVE or INTERSECT. GROW and SHRINK expand or erode source by one layer. Each result needs a new name.

TWIST rotates progressively up the box by dx degrees. BEND and SHEAR use dx and dz as the top displacement, with quadratic and linear falloff respectively. TAPER uses density as the final width percentage with a minimum of 1. All four resample and clip to the supplied box. Include padding for sideways motion. Block orientation properties are preserved.

### Java NBT

Use trusted closed saves. nbt_read accepts save, target, and an optional path of string keys and decimal indices. Targets include level, region, entities, poi, data and playerdata. For a region supply cx and cz in chunk coordinates. For data and playerdata supply file without the .dat suffix. Dimension options are overworld, nether and end for dimension-specific files.

Use nbt_edit with a fresh name and edits containing a JSON-encoded array. This Python example changes an existing save copy.

```python
edits = [
    dict(op="set", path=["Data","LevelName"], tag=dict(type="string", value="Harbour")),
    dict(op="set", path=["Data","Time"], tag=dict(type="long", value="6000"))
]
call("nbt_edit", save="Delta", name="HarbourCopy", target="level", edits=json.dumps(edits))
```

Each edit is set, insert or remove. Compounds contain named typed tags. Lists have an element type and an array of typed tags. Numeric arrays contain scalar values. Supported types are byte, short, int, long, float, double, string, byte_array, int_array, long_array, list and compound. Quote 64-bit integers to avoid precision loss. The editor checks types and bounds, but cannot guarantee valid game semantics. Avoid changing coordinates or version metadata without a migration plan. Limits include 16 MiB per decoded document, 128 levels of nesting, two million items per array or list, and 4 MiB of edit text. External oversized chunk files and mod-specific dimensions are outside this workflow.

### Local cutaway atlas

Open the HTML locally in a browser with WebGL 2 and DecompressionStream. The atlas includes compressed chunk columns with all nonempty heights, a material palette, geometry and textures. A 1000-block request covers the enclosing 1024 × 1024 area. For larger worlds, use additional atlas files centred at different X/Z coordinates. Each file covers up to 1024 blocks per side.

* Click the overview map or enter coordinates to load a different neighbourhood. Choose 24, 48, 80 or 112 blocks per side. Only the selected neighbourhood is meshed.
* Drag to orbit, Shift-drag to pan and scroll to zoom. Cut at Y rebuilds the exposed surfaces at a chosen elevation. Depth controls how far below the lowest visible column the slice extends. Select Surface to return to the top.
* Open a particular view by appending `?x=-135&z=80&span=80&depth=16` to the local URL. An optional cut parameter sets the top elevation.

### AI inspection

render_blocks reads an 8–160 block wide square and up to 192 vertical levels. Optional bottom and top select an inclusive Y range. By default the vertical window follows the centre column. Use smaller windows for dense geometry. The reply includes inline PNG bytes, the viewer path, visible block counts, exposed water face counts, unsupported wheat and fallback materials. Set interactive false for a PNG alone. read_blocks returns a full histogram for a box up to 131072 cells. The first 128 matching positions include individual state properties. It also reports up to 64 entities. Use the histogram for exact counts. Render counts only include potentially visible blocks.

### Import and overlays

import_blocks takes save, x, y, z, x2, y2, z2. It imports a box at absolute coordinates including air. Include soil under any wheat. Undo with voxel_undo. For a new export of the current WorldPainter project, set includeVoxels true to overlay solid workspace cells. To retain deletions, supply replaceBox with the six box coordinates as well. The box is cleared before applying the overlay. Blocks that require block entity data are excluded from overlay edits. Importing a selection does not load the full source project. Start the server with its original trusted .world file when editing an earlier project.

FARM builds a two-layer irrigated field in the voxel editor. generate_farm levels a site and places the field as a native object layer. Wheat is validated against the resulting soil both when editing and during Java export. Removing its farmland clears the crop. Invalid wheat is removed during export and counted in the result. Water has separate still and flow textures. The renderer hides internal water faces and extends submerged sides to full height.

The optional entities array on export_minecraft supports up to 256 records with id, x, y and z. The schema lists supported animals, villagers and armour stands. Optional customName, yaw, silent and noAI fields set typed entity data. Coordinates must be inside loaded chunks. Choose an unobstructed position.

### Fidelity limits

The renderer uses Java blockstate variants and multipart models with parent texture inheritance, rotations and cutout transparency. Weighted random variants choose a representative model. Biome colours, fluid levels, UV locking, shadows and lighting are approximate. Interactive water uses frames from the local texture strips. PNGs show one frame. The world and close-up views propagate skylight and emissive light and use grouped biome tints. The local cutaway atlas uses simpler directional lighting and fixed tint. Entity meshes and animated block entities are outside this renderer. The atlas represents the saved state at generation time and does not simulate game ticks. Rebuild it after exporting a changed world.

### Tests

```powershell
python -B studio/test_blocks.py
python -B studio/test_atlas.py
python -B studio/check_crops.py .local/Delta
python -B studio/verify_save.py .local/Delta 1000
```

The block test creates a temporary farm world. It verifies the PNG, offline atlas, saved palette indices under wheat, a 3 × 3 × 3 water volume, entity NBT, density carving, voxel import and undo. check_crops expects a save containing wheat. The independent region readers target the Java format emitted by this fork.
