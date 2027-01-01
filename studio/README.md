# Surface Studio

This fork adds a WorldPainter surface editor and a local Model Context Protocol server. The code is an independent implementation. It does not load Axiom or require a Minecraft client.

See [saved block rendering, farms and 3D inspection](BLOCKS.md) for Mojang assets and the interactive block atlas.

See [World generation and Java export](ATLAS.md) for large terrain, interactive previews, checkpoints, asset packs, procedural cities and tests.

## Windows quick start

Use JDK 17 on PATH. From the repository root, run these commands in PowerShell with a fresh .local directory. The two dependencies stay local.

```powershell
New-Item -ItemType Directory -Force .local
Invoke-WebRequest https://www.worldpainter.net/files/worldpainter_2.27.1.zip -OutFile .local/wp.zip
Expand-Archive .local/wp.zip .local/wp
Invoke-WebRequest https://repo.maven.apache.org/maven2/org/jetbrains/annotations/24.0.1/annotations-24.0.1.jar -OutFile .local/annotations.jar
./studio/build.ps1
./.local/WorldPainter-Studio.cmd
```

The build compiles the changed classes against the 2.27.1 distribution and puts them first on the classpath. Keep the distribution in place. Rebuild after moving the folder. For the full Maven build of the development tree, see [BUILDING.md](../BUILDING.md).

## Block Studio

Launch **.local/Block-Studio.cmd** or choose **Tools → Block Studio** in WorldPainter. The standalone editor starts empty. The WorldPainter menu also supplies a surface for the TERRAIN operation. The fork uses a separate Studio settings profile and skips the official install4j update and usage reporting service.

* Coordinates are Minecraft X, Y, Z with Y up. In Surface Studio the two horizontal coordinates are X and Y. TERRAIN maps them to X and Z and fills below the sampled heights with your chosen block, using Second for the surface.
* Left click places a block on a visible face or the working plane. Right click removes it. Shift click sets the start and samples the state. Ctrl click sets the opposite corner. Scroll to zoom. Turn rotates the view. Hide above Y exposes interior layers.
* Enter a block ID such as minecraft:oak_stairs[facing=north]. The adjacent mask field optionally restricts edits to a matching destination state. Use the cyan outline to check the inclusive selection. Preview reports the change count. Apply commits. Undo and redo track the voxel workspace separately.
* **Save box** creates a new Sponge v2 schematic in .local/blueprints. Choose **Library**, select a name, then **Paste at start**. Use a fresh name to save a revision. Only use trusted schematic files. The loader accepts block palettes and byte-array block data in Sponge v1–3. It discards entities, block entities, offsets and metadata. The writer labels states with DataVersion 3465 and does no version translation.
* The app and MCP share saved files. Their working copies remain separate. When the MCP output path changes, its library is the blueprints directory alongside that path. Use blueprint_save before closing the session. The terrain save_copy command does not store voxel edits.

### 3D MCP tools

| Tool | Purpose |
| --- | --- |
| voxel_sample, voxel_scan | Read a state or summarize an inclusive box |
| voxel_preview, voxel_apply | Plan or commit an operation |
| voxel_batch | Run 1–16 steps as one undoable edit. Set preview to true for a dry run |
| voxel_undo, voxel_redo | Traverse up to 32 edits subject to the history size limit |
| blueprint_list, blueprint_save | List schematics or save an inclusive box to a new name |

Example arguments for voxel_batch

```json
{"steps":[
  {"action":"SHELL","x":0,"y":0,"z":0,"x2":8,"y2":5,"z2":8,"block":"stone_bricks"},
  {"action":"ERASE","x":4,"y":1,"z":0,"x2":4,"y2":3,"z2":0}
]}
```

Then call blueprint_save with {"name":"Hut","x":0,"y":0,"z":0,"x2":8,"y2":5,"z2":8}. Restore it with voxel_apply and {"action":"PASTE","name":"Hut","x":20,"y":0,"z":0}. The optional skipAir flag defaults to true.

Shapes include BOX, SHELL, WALLS, ELLIPSOID, CYLINDER, CONE, LINE, DOME, TUBE and ROCK. FLOOD replaces connected matching states from the first corner. ERASE clears blocks. HOLLOW removes enclosed blocks. SURFACE recolours exposed blocks. FLUID fills empty cells in an ellipsoid with static water. SHATTER randomly removes blocks. WELD closes one-block gaps. SMOOTH, MELT and BLEND use immediate neighbours. GRADIENT blends two states vertically and NOISE uses density in percent. Use seed for repeatable results.

CLONE and MOVE take dx, dy, dz offsets. STACK and EXTRUDE repeat by that vector for copies steps. ROTATE turns a box clockwise around Y and reanchors it to its minimum corner. MIRROR reverses X. The symmetry option reflects additional writes across X or Z at the start. Facing and simple axis properties transform, but complex states such as rails and stair corners may need manual adjustment.

The workspace allows 262144 solid blocks within ±4096 on each axis. A selection can cover 131072 cells. Blocks use optional local cube textures with colour fallbacks. Some offline Axiom features remain incomplete, including live entity simulation, complete model rendering, physics and arbitrary script brushes. The MCP supports typed NBT edits, persistent selection masks and four deformation modes as described in [the block guide](BLOCKS.md). There is no in-game integration.

## Desktop

Open a world, centre the view and choose **Tools → Surface Studio**. Coordinates follow WorldPainter X and Y. Preview the footprint, then apply or return to the settings. Green marks higher cells, orange lower cells and blue changes with no height difference. Use WorldPainter Undo to reverse an edit when undo is enabled.

Try ELEVATE with radius 32 and amount 12. Use a negative amount to carve. Try PATH with points `-30,0 0,15 30,0`, radius 3 and PAINT to draw a trail. For STAMP, use ELEVATE with `00400/04840/48f84/04840/00400`. Each hex digit gives a weight from zero to full strength. Zero skips the cell. TEXT uses radius as font size.

## Connect an AI client

Merge the worldpainter entry from the generated `.local/mcp.json` into a client that accepts mcpServers JSON, or use its command and arguments in a stdio client. The server starts a separate in-memory session. It has no connection to an open editor. The default creates a 512 × 512 flat map centred around the origin. Replace --new with an absolute path to a **trusted** .world file to edit its surface dimension. WorldPainter uses Java deserialization. Avoid untrusted files and worlds requiring third-party plugins.

The final argument sets a new .world output path. The client cannot change paths through tool calls. Save once per session, then choose a fresh output before restarting. Open the saved copy in WorldPainter for inspection or export. Unsaved changes disappear on exit.

| MCP tool | Purpose |
| --- | --- |
| world_info | Read tile bounds and height range |
| sample | Inspect height, terrain, water, biome and annotation |
| survey | Read up to 64 × 64 heights with adjustable spacing |
| measure | Measure distance and elevation change |
| preview | Count affected cells and see up to five before/after samples |
| apply | Calculate and apply an edit in memory |
| undo / redo | Reverse or restore the last edit |
| save_copy | Write the configured new world file |

Example arguments for preview and then apply

```json
{"tool":"ELEVATE","shape":"CIRCLE","x":0,"y":0,"radius":32,"amount":12,"mask":"GRASS"}
```

## Coverage and limits

| Workflow | Implemented |
| --- | --- |
| Selection | Circle, box, diamond, ring, polyline path, polygon lasso, text and height stamp. Optional source terrain mask. Flood fill follows four connected neighbours matching the seed terrain within the selection. |
| Sculpting | Weighted elevation, constant extrusion, flatten, smooth, melt, roughen, rock, X slope and distortion |
| Painting | Terrain, radial gradient, seeded noise, flood fill, biome ID, water level and annotation colour |
| Transforms | Clone, move, stack, mirror X or Y and rotate 90 degrees. Offsets are in blocks per copy. Mirrors and rotations copy to transformed coordinates around the centre. |
| Measurement | MCP horizontal and 3D distance between surface points |

Transforms transfer only height, terrain, water level, biome and annotation. **Move resets the source** to minimum height and water level, grass, automatic biome and no annotation. Other layers stay at their original coordinates. Test on a copy. Selections skip missing tiles. A missing destination rejects the entire transform. Brush bounds are limited to 100,000 cells, radius 128, paths to 128 points and stacks to eight copies.

Surface tools operate on height fields. Use Block Studio for cavities and overhangs.

## Tests

After building, run with Python 3 and a JDK. Tests create temporary worlds, check protocol messages and undo, save and reopen a map, exercise all operation and selection names and verify preview colours without starting the desktop.

```powershell
$config = Get-Content .local/mcp.json -Raw | ConvertFrom-Json
$classPath = $config.mcpServers.worldpainter.args[2]
python studio/test_server.py $classPath
javac -proc:none -cp $classPath -d .local/test studio/PreviewTest.java
java "-Djava.awt.headless=true" -cp ".local/test;$classPath" org.pepsoft.worldpainter.PreviewTest
```
