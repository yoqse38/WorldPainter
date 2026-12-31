# Inspecting a Minecraft Java save

Use **block_atlas** for an offline browser of saved chunks. Use **render_blocks** to give an AI an inline PNG and the same slice as an interactive WebGL file. Both read actual Java 1.19 region data. The older render_map tool remains a quick terrain preview for an unfinished project.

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
| block_atlas | `{"save":"Delta","name":"Delta-Atlas","size":1000}` |
| render_blocks | `{"save":"Delta","name":"Delta-Farm","x":30,"z":7,"span":32,"width":1400,"angle":30,"pitch":28}` |
| read_blocks | `{"save":"Delta","x":20,"z":0,"y":68,"x2":40,"z2":14,"y2":98,"find":"wheat"}` |

Wait for background export to finish before calling the next tool. The optional volumetric pass cuts winding openings by evaluating a three-dimensional density field below high ground. This pass and the optional entity and voxel overlays happen in the newly staged save. Checkpoints contain the WorldPainter terrain and object layers. Use the same options on subsequent exports.

### Whole-world atlas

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

The renderer uses Java blockstate variants and multipart models with parent texture inheritance, rotations and cutout transparency. Weighted random variants choose a representative model. Biome colours, fluid levels, UV locking, shadows and lighting are approximate. Fluids use static frames. Entity meshes, animated block entities and arbitrary NBT editing are outside this renderer. The atlas represents the saved state at generation time and does not simulate game ticks. Rebuild it after exporting a changed world.

### Tests

```powershell
python -B studio/test_blocks.py
python -B studio/test_atlas.py
python -B studio/check_crops.py .local/Delta
python -B studio/verify_save.py .local/Delta 1000
```

The block test creates a temporary farm world. It verifies the PNG, offline atlas, saved palette indices under wheat, a 3 × 3 × 3 water volume, entity NBT, density carving, voxel import and undo. check_crops expects a save containing wheat. The independent region readers target the Java format emitted by this fork.
