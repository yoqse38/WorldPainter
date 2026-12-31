# Surface Studio

This fork adds a WorldPainter surface editor and a local Model Context Protocol server. The code is an independent implementation. It does not load Axiom or require a Minecraft client.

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

This is partial Axiom-style coverage. The implementation edits height fields. It lacks arbitrary 3D block selections and modelling, cavities, block-state manipulation, entity and NBT tools, live placement symmetry, continuous freehand input, blueprint libraries, script brushes, fluid simulation, vegetation automation, shatter and weld tools, multiplayer, flight and game camera controls. MCP does not control Minecraft, the desktop or the GUI undo history.

## Tests

After building, run with Python 3 and a JDK. Tests create temporary worlds, check protocol messages and undo, save and reopen a map, exercise all operation and selection names and verify preview colours without starting the desktop.

```powershell
$config = Get-Content .local/mcp.json -Raw | ConvertFrom-Json
$classPath = $config.mcpServers.worldpainter.args[2]
python studio/test_server.py $classPath
javac -proc:none -cp $classPath -d .local/test studio/PreviewTest.java
java "-Djava.awt.headless=true" -cp ".local/test;$classPath" org.pepsoft.worldpainter.PreviewTest
```
