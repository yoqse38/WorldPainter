package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pepsoft.worldpainter.*;
import org.pepsoft.worldpainter.plugins.WPPluginManager;

import java.awt.Point;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.pepsoft.worldpainter.Dimension.Anchor.NORMAL_DETAIL;

/** Local stdio MCP server. Paths are chosen by the operator at startup only. */
public final class StudioServer {
    private static final ObjectMapper JSON = new ObjectMapper();
    private World2 world;
    private Dimension dimension;
    private final Voxels voxels;
    private volatile String progress = "Idle";
    private volatile Object jobResult;
    private volatile boolean busy;
    private final Map<String,Path> checkpoints=new HashMap<>();
    private final Map<String, JsonNode> recipes = new HashMap<>();
    private final Path output;
    private Brush.Patch undo, redo;
    private final Map<String, Map<String, Object>> tools = new LinkedHashMap<>();

    private StudioServer(World2 world, Path output) {
        this.world = world;
        this.output = output;
        dimension = Objects.requireNonNull(world.getDimension(NORMAL_DETAIL), "No surface dimension");
        voxels = new Voxels(output.resolveSibling("blueprints"), dimension);
        var recipe=new LinkedHashMap<String,Object>();
        recipe.put("size",integer(256,16384));
        recipe.put("seed",integer(Integer.MIN_VALUE,Integer.MAX_VALUE));
        recipe.put("style",choice(new String[]{"ISLAND","CONTINENT","FLAT"}));
        recipe.put("mountains",integer(0,180));
        recipe.put("sea",integer(32,100));
        recipe.put("erosion",integer(0,12));
        for(String option:List.of("rivers","biomes","forest","caves","roads","settlements","assets","background","diskCache","autoCheckpoint")) {
            recipe.put(option,Map.of("type","boolean"));
        }
        var label=Map.of("type","string","maxLength",48);
        recipe.put("name",label);
        register("create_world","Replace in-memory surface with a seeded Java world. Save first. size is exact square border, tiles padded to 128. Default 1000. assets opts into trusted local packs. Optional background and recipe name.",recipe,"size");
        register("expand_world","Expand a studio-generated terrain preserving existing tiles. Use original seed and style. Back up first.",recipe,"size");
        register("checkpoints","List available named snapshots in this session.",Map.of());
        register("checkpoint","Write a new named .world snapshot beside configured output.",Map.of("name",label),"name");
        register("job_status","Poll a background job. Wait until busy is false.",Map.of());
        register("render_map","ORBIT writes an interactive offline HTML terrain mesh. PNG mode RELIEF projects 3D terrain and approximate canopy, not exported blocks. Other modes are overhead. Use span to zoom.",
                Map.of("name",label,"mode",choice(new String[]{"ORBIT","RELIEF","OVERHEAD","HEIGHT","SLOPE","BIOME","OBJECTS"}),
                        "angle",integer(-360,360),"width",integer(256,2048),"span",integer(16,16384),
                        "x",integer(-30000000,30000000),"y",integer(-30000000,30000000)),"name");
        var variant=new LinkedHashMap<>(recipe);
        variant.put("source",label);
        register("regenerate","Rebuild a named recipe with selected settings overridden. Replaces working surface. Checkpoint manual edits first.",variant,"source","name");
        register("recipes","List generation recipes stored in this session.",Map.of());
        register("restore_checkpoint","Reload a checkpoint created in this session. Replaces working terrain.",Map.of("name",label),"name");
        var coord=integer(-8192,8192);
        var nbt=new LinkedHashMap<String,Object>();
        nbt.put("save",label);
        nbt.put("target",choice(new String[]{"level","region","entities","poi","playerdata","data"}));
        nbt.put("file",Map.of("type","string","maxLength",96));
        nbt.put("dimension",choice(new String[]{"overworld","nether","end"}));
        nbt.put("cx",coord);
        nbt.put("cz",coord);
        nbt.put("path",Map.of("type","array","maxItems",128,"items",Map.of("type","string","maxLength",65535)));
        register("nbt_read","Read Java NBT from level.dat, playerdata or data by file stem, or region/entities/poi at chunk cx,cz. Path segments are keys or decimal indices.",nbt,"save");
        var change=new LinkedHashMap<>(nbt);
        change.remove("path");
        change.put("name",label);
        change.put("edits",Map.of("type","string","maxLength",4194304));
        register("nbt_edit","Copy trusted save to name with edits JSON array of {op:set|insert|remove,path:[key,index],tag:{type,value}}. Lists need element type and typed children. Numeric arrays take raw numbers. Quote longs.",change,"save","name","edits");
        register("grade_path","Grade along XYZ control points with level core, smooth margins and object clearance. Y is elevation. Checkpoint first.",
                Map.of("points",Map.of("type","array","minItems",1,"maxItems",64,"items",Map.of("type","object","required",List.of("x","y","z"),"additionalProperties",false,
                        "properties",Map.of("x",coord,"z",coord,"y",integer(-54,300)))),"radius",integer(1,128),"blend",integer(1,128),
                        "terrain",choice(new String[]{"grass","gravel","sand","rock","dirt"}),"biome",integer(0,50)),"points","radius");
        register("generate_farm","Add a level irrigated wheat field as a native layer at horizontal X,Z on dry terrain.",
                Map.of("x",coord,"z",coord,"width",integer(7,48),"length",integer(5,48)),"x","z");
        register("world_view","Return a whole-world PNG and write a WebGL viewer of uncompressed 1:1 exposed block faces, animated water, biome colours and sky/emissive lighting. Exact size centred at X/Z. Defaults to 1000 and full vertical range.",
                Map.of("save",label,"name",label,"size",integer(16,1024),"x",coord,"z",coord,"bottom",integer(-64,319),"top",integer(-64,319),"background",Map.of("type","boolean")),"save","name");
        register("block_atlas","Pack actual Java chunks into an offline navigable WebGL viewer, all 384 levels. size is rounded to whole chunks. Optional background job.",
                Map.of("name",label,"save",label,"x",coord,"z",coord,"size",integer(32,1024),"background",Map.of("type","boolean")),"save","name");
        register("render_blocks","Read real blocks from a trusted exported Java 1.19 save beside the output. X/Z centre, optional inclusive bottom/top. Returns PNG and local WebGL viewer.",
                blockOptions(label,coord),"save","name","x","z");
        register("scatter_blueprints","Add a native WorldPainter object layer from a trusted local .schem. Sample dry sites in span centred on x,y. level flattens foundations. Save first.",
                Map.of("name",label,"x",coord,"y",coord,"span",integer(1,16384),"spacing",integer(1,512),
                        "count",integer(1,10000),"seed",coord,"level",Map.of("type","boolean"),"tolerance",integer(0,64)),"name","x","y");
        register("simulate_erosion","Hydraulic droplet erosion centred on x,y. Checkpoint before editing.",
                Map.of("x",coord,"y",coord,"span",integer(16,2048),"iterations",integer(1,10),"seed",coord),"x","y");
        register("generate_road","Grade a gravel route using A* with slope and water penalties. Crossings are raised causeways.",
                Map.of("x",coord,"y",coord,"x2",coord,"y2",coord,"radius",integer(1,8)),"x","y","x2","y2");
        register("generate_city","Generate a street grid of procedural houses on dry land. blocks is lots per side. Checkpoint first.",
                Map.of("x",coord,"y",coord,"blocks",integer(1,24),"seed",coord),"x","y");
        register("custom_layers","List native custom object layers and export visibility. Index is local to this world.",Map.of());
        register("set_layer","Show or hide an existing custom layer in the editor and optionally include it in Minecraft export.",
                Map.of("index",integer(0,65535),"visible",Map.of("type","boolean"),"export",Map.of("type","boolean")),"index");
        register("audit_world","Measure gravel network components and potential unsupported object anchors on current terrain.",
                Map.of("x",coord,"y",coord,"span",integer(16,2048)));
        var xyz = new LinkedHashMap<String,Object>();
        for (String key : List.of("x","y","z")) xyz.put(key,integer(-4096,4096));
        register("voxel_selection","Save a new absolute 3D mask. Sweep radius along XYZ points, optionally combine with source and other masks. GROW and SHRINK change source by one face-adjacent layer. Use selection on voxel_apply or preview.",
                Map.of("name",label,"source",label,"other",label,"radius",integer(0,24),"mode",choice(new String[]{"ADD","REMOVE","INTERSECT","GROW","SHRINK"}),
                        "points",Map.of("type","array","maxItems",512,"items",Map.of("type","object","properties",xyz,"required",List.of("x","y","z"),"additionalProperties",false))),"name");
        register("voxel_sample","Read one block in the separate 3D workspace. Y is up.",xyz,"x","y","z");
        var box = new LinkedHashMap<>(xyz);
        for (String key : List.of("x2","y2","z2")) box.put(key,integer(-4096,4096));
        var bool=Map.of("type","boolean");
        var mob=Map.of("type","object","additionalProperties",false,"required",List.of("id","x","y","z"),
                "properties",Map.of("id",choice(new String[]{"cow","sheep","pig","chicken","villager","fox","rabbit","horse","armor_stand"}),
                        "x",integer(-8192,8192),"z",integer(-8192,8192),"y",integer(-64,319),
                        "customName",Map.of("type","string","maxLength",48),"noAI",bool,"silent",bool,"yaw",integer(-180,180)));
        register("export_minecraft","Export a new Java save. volumetric adds 3D caves. includeVoxels writes solid blocks at absolute XYZ. Optional replaceBox also clears absent blocks inside it. entities uses Minecraft XYZ.",
                Map.of("name",label,"background",bool,"volumetric",bool,"includeVoxels",bool,
                        "replaceBox",Map.of("type","object","properties",box,"required",List.of("x","y","z","x2","y2","z2"),"additionalProperties",false),
                        "entities",Map.of("type","array","maxItems",256,"items",mob)),"name");
        var savedBox=new LinkedHashMap<>(box);
        savedBox.put("save",label);
        register("import_blocks","Import a trusted saved box including air at absolute XYZ into the voxel workspace. Undoable. Include the soil below wheat.",savedBox,"save","x","y","z","x2","y2","z2");
        var sampleBox=new LinkedHashMap<>(savedBox);
        sampleBox.put("find",Map.of("type","string","maxLength",128));
        register("read_blocks","Read saved block states and entity positions in an inclusive XYZ box. Optional find filters the first 128 positions by block ID.",sampleBox,"save","x","y","z");
        register("voxel_scan","Count states and sample up to 128 non-air positions in an inclusive box.",box,"x","y","z");
        var save = new LinkedHashMap<>(box);
        save.put("name",Map.of("type","string","maxLength",64));
        register("blueprint_save","Save an inclusive XYZ box to a new named Sponge .schem file. Use a simple name without extension.",save,
                "name","x","y","z","x2","y2","z2");
        register("blueprint_list","List trusted local blueprint names for PASTE.",Map.of());
        register("voxel_undo","Undo a 3D edit.",Map.of());
        register("voxel_redo","Redo a 3D edit.",Map.of());
        var args = new LinkedHashMap<>(save);
        args.put("action",choice(Voxels.Action.values()));
        args.put("combine",choice(new String[]{"REPLACE","UNION","SUBTRACT","INTERSECT"}));
        for (String key : List.of("block","second","mask")) args.put(key,Map.of("type","string","maxLength",256));
        for (String key : List.of("dx","dy","dz")) args.put(key,integer(-4096,4096));
        args.put("copies",integer(1,32));
        args.put("density",integer(0,100));
        args.put("seed",integer(-4096,4096));
        args.put("skipAir",Map.of("type","boolean"));
        args.put("selection",label);
        args.put("symmetry",choice(new String[]{"NONE","X","Z"}));
        String help = " Separate voxel workspace, Y up. XYZ through optional x2,y2,z2 inclusive. BOX sets block (default stone). "
                + "Optional mask matches destination state. selection clips destinations to a saved voxel_selection. TWIST uses dx degrees, SHEAR and BEND use dx,dz offsets, TAPER uses density as top width percentage. PASTE uses name at XYZ. CLONE/MOVE/STACK/EXTRUDE use dx,dy,dz per copy. "
                + "ROTATE clockwise about box minimum, MIRROR flips X. skipAir defaults true. TERRAIN samples surface, second is top. "
                + "Use blueprint_save to persist. save_copy only saves terrain.";
        register("voxel_preview","Preview a 3D operation."+help,args,"action","x","y","z");
        register("voxel_apply","Apply a 3D operation."+help,args,"action","x","y","z");
        register("voxel_batch","Apply up to 16 voxel operations atomically as one undoable edit. Set preview true for a dry run.",
                Map.of("steps",Map.of("type","array","minItems",1,"maxItems",16,"items",tools.get("voxel_apply").get("inputSchema")),
                        "preview",Map.of("type","boolean")),"steps");
        var xy = Map.<String, Object>of("x", integer(-30000000, 30000000), "y", integer(-30000000, 30000000));
        var edit = new LinkedHashMap<>(xy);
        edit.put("radius", integer(1, 128));
        edit.put("tool", choice(Brush.Tool.values()));
        edit.put("shape", choice(Brush.Shape.values()));
        edit.put("pattern", Map.of("type","string","maxLength",33023,
                "description","TEXT uses up to 80 characters at radius font size. STAMP uses equal-width hex rows like 040/4f4/040, 0 transparent, f full strength."));
        edit.put("amount", integer(-4096, 4096));
        Terrain[] surfaces = Arrays.stream(Terrain.values()).filter(t -> !t.isCustom()).toArray(Terrain[]::new);
        edit.put("terrain", choice(surfaces));
        edit.put("mask", choice(surfaces));
        edit.put("dx", integer(-1000000, 1000000));
        edit.put("dy", integer(-1000000, 1000000));
        edit.put("seed", integer(Integer.MIN_VALUE, Integer.MAX_VALUE));
        edit.put("points", Map.of("type", "array", "maxItems", 128, "items",
                Map.of("type", "array", "minItems", 2, "maxItems", 2, "items", integer(-30000000, 30000000))));
        register("world_info", "Surface tile bounds (128 blocks per tile) and height limits.", Map.of());
        register("sample", "Read one surface cell. Horizontal coordinates are WorldPainter X,Y.", xy, "x", "y");
        register("survey", "Read a height grid from the northwest corner x,y. Rows run south, columns east. Missing tiles return null.",
                Map.of("x", xy.get("x"), "y", xy.get("y"), "width", integer(1,64), "height", integer(1,64),
                        "step", integer(1,128)), "x","y","width","height");
        register("measure", "Measure horizontal and 3D distance from x,y to x+dx,y+dy.", Map.of(
                "x", xy.get("x"), "y", xy.get("y"), "dx", xy.get("x"), "dy", xy.get("y")), "x","y","dx","dy");
        String options = " Default circle, radius 8, amount 1, terrain GRASS. Amount is signed height delta, "
                + "absolute FLATTEN/WATER level, BIOME ID 0..255, ANNOTATE 0..15, NOISE percent or STACK count 1..8. "
                + "Mask filters source terrain. CLONE/MOVE/STACK use dx,dy offsets. PATH/LASSO use absolute [x,y] points.";
        register("preview", "Calculate changes without writing." + options, edit, "x","y","tool");
        register("apply", "Edit in memory. Preview first. MOVE resets source to minimum height." + options, edit, "x","y","tool");
        register("undo", "Undo the last applied patch (one level).", Map.of());
        register("redo", "Reapply the undone patch.", Map.of());
        register("save_copy", "Save the session to the configured new output file once. Never overwrites.", Map.of());
    }

    private static Map<String,Object> blockOptions(Object label,Object coord) {
        var map=new LinkedHashMap<String,Object>();
        map.put("save",label); map.put("name",label);
        map.put("x",coord); map.put("z",coord);
        map.put("span",integer(8,160)); map.put("width",integer(320,2048));
        map.put("bottom",integer(-64,319)); map.put("top",integer(-64,319));
        map.put("angle",integer(-360,360)); map.put("pitch",integer(-85,90));
        map.put("interactive",Map.of("type","boolean"));
        return map;
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type","integer","minimum",min,"maximum",max);
    }

    private static Map<String, Object> choice(Object[] values) {
        return Map.of("type","string","enum",values);
    }

    private void register(String name, String description, Map<String, Object> properties, String... required) {
        tools.put(name, Map.of("name",name,"description",description,"inputSchema",
                Map.of("type","object","properties",properties,"required",required,"additionalProperties",false)));
    }

    private static void validate(JsonNode value, JsonNode schema) {
        switch (schema.path("type").asText()) {
            case "object" -> {
                if (!value.isObject()) throw new IllegalArgumentException("Expected arguments object");
                for (JsonNode key : schema.path("required")) {
                    if (!value.has(key.asText())) throw new IllegalArgumentException("Missing " + key.asText());
                }
                value.fields().forEachRemaining(e -> validate(e.getValue(), schema.path("properties").path(e.getKey())));
            }
            case "boolean" -> {
                if (!value.isBoolean()) throw new IllegalArgumentException("Expected boolean");
            }
            case "integer" -> {
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < schema.path("minimum").asInt()
                        || value.intValue() > schema.path("maximum").asInt()) throw new IllegalArgumentException("Integer outside bounds");
            }
            case "array" -> {
                if (!value.isArray() || value.size() < schema.path("minItems").asInt()
                        || value.size() > schema.path("maxItems").asInt()) throw new IllegalArgumentException("Invalid point list");
                for (JsonNode item : value) validate(item, schema.path("items"));
            }
            case "string" -> {
                if (schema.has("maxLength") && value.isTextual() && value.asText().length() <= schema.get("maxLength").asInt()) return;
                for (JsonNode option : schema.path("enum")) if (option.equals(value)) return;
                throw new IllegalArgumentException("Unknown option " + value);
            }
            default -> throw new IllegalArgumentException("Unexpected argument");
        }
    }

    private Object call(String name, JsonNode a) throws Exception {
        validate(a, JSON.valueToTree(tools.get(name).get("inputSchema")));
        if(name.equals("job_status")) return Map.of("busy",busy,"progress",progress,"result",jobResult==null?"":jobResult);
        if(busy) throw new IllegalStateException("A background job is active");
        if(a.path("background").asBoolean(false)) {
            busy=true;
            progress="Starting";
            jobResult=null;
            new Thread(()->{
                try {
                    jobResult=operation(name,a);
                    progress="Finished";
                } catch(Exception e) {
                    e.printStackTrace(System.err);
                    progress="Failed";
                    jobResult=e.toString();
                } finally { busy=false; }
            },"World generation").start();
            return Map.of("started",name);
        }
        return operation(name,a);
    }

    private Object operation(String name,JsonNode a) throws Exception {
        Path root=output.getParent();
        String label=a.path("name").asText("Atlas");
        switch(name) {
            case "custom_layers","set_layer" -> {
                var layers=dimension.getCustomLayers();
                if(name.equals("set_layer")) {
                    int index=a.get("index").intValue();
                    if(index>=layers.size()) throw new IllegalArgumentException("Unknown layer");
                    var layer=layers.get(index);
                    if(a.has("visible")) layer.setHide(!a.get("visible").asBoolean());
                    if(a.has("export")) layer.setExport(a.get("export").asBoolean());
                }
                List<Object> result=new ArrayList<>();
                for(int i=0;i<layers.size();i++) {
                    var layer=layers.get(i);
                    result.add(Map.of("index",i,"name",layer.getName(),"visible",!layer.isHide(),"export",layer.isExport()));
                }
                return result;
            }
            case "audit_world" -> { return Planning.audit(dimension,a); }
            case "nbt_read","nbt_edit" -> { return TagEditor.run(root,a,name.equals("nbt_edit")); }
            case "grade_path" -> { undo=redo=null; return Planning.grade(dimension,a); }
            case "generate_farm" -> {
                undo=redo=null;
                return Planning.farm(dimension,root,a);
            }
            case "generate_city" -> {
                undo=redo=null;
                return Planning.city(dimension,root,a);
            }
            case "checkpoints" -> { return checkpoints.keySet(); }
            case "recipes" -> { return recipes; }
            case "regenerate" -> {
                JsonNode base=recipes.get(a.path("source").asText());
                if(base==null) throw new IllegalArgumentException("Unknown source recipe");
                var adjusted=(com.fasterxml.jackson.databind.node.ObjectNode)base.deepCopy();
                adjusted.setAll((com.fasterxml.jackson.databind.node.ObjectNode)a);
                adjusted.remove("source");
                return operation("create_world",adjusted);
            }
            case "restore_checkpoint" -> {
                Path file=checkpoints.get(label);
                if(file==null || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)) throw new IllegalArgumentException("Unknown checkpoint");
                var io=new WorldIO();
                io.load(Files.newInputStream(file));
                world=io.getWorld();
                dimension=world.getDimension(NORMAL_DETAIL);
                voxels.setTerrain(dimension);
                undo=redo=null;
                return Map.of("restored",label);
            }
            case "scatter_blueprints","simulate_erosion","generate_road" -> {
                Object result=switch(name) {
                    case "simulate_erosion" -> Landscape.erosion(dimension,a);
                    case "generate_road" -> Landscape.route(dimension,a);
                    default -> Landscape.scatter(dimension,root,a);
                };
                undo=redo=null;
                return result;
            }
            case "create_world","expand_world" -> {
                var atlas=new Atlas(a,root,p->progress=p);
                boolean expanding=name.equals("expand_world");
                if(expanding && (atlas.size<=world.getBorderSettings().getSize() || dimension.getMinHeight()!=-64 || dimension.getMaxHeight()!=320)) {
                    throw new IllegalArgumentException("Expected larger size and Studio height range");
                }
                String backup="";
                if(a.path("autoCheckpoint").asBoolean(expanding || !recipes.isEmpty())) {
                    backup="auto-"+UUID.randomUUID();
                    operation("checkpoint",JSON.createObjectNode().put("name",backup));
                }
                world=atlas.generate(expanding?world:null);
                dimension=world.getDimension(NORMAL_DETAIL);
                voxels.setTerrain(dimension);
                undo=redo=null;
                recipes.put(label,a.deepCopy());
                return Map.of("border",atlas.size,"tiles",dimension.getTileCount(),"seed",atlas.seed,
                        "assets",atlas.used,"warnings",atlas.skipped,"recipe",label,"previousCheckpoint",backup,"cachedTiles",atlas.reused.get());
            }
            case "read_blocks","import_blocks" -> { return SavedBlocks.query(root,a,name.equals("import_blocks")?voxels:null); }
            case "world_view" -> { return WorldView.write(root,a,p->progress=p); }
            case "block_atlas" -> { return new BlockAtlas(root).write(root,a,p->progress=p); }
            case "render_blocks" -> { return BlockScene.render(root,a); }
            case "render_map" -> {
                return AtlasPreview.render(dimension,a,Atlas.output(root,label,"ORBIT".equals(a.path("mode").asText())?".html":".png"),world.getBorderSettings().getSize());
            }
            case "checkpoint" -> {
                Path dest=Atlas.output(root,label,".world");
                Path temp=Files.createTempFile(root,"snapshot-",".tmp");
                try {
                    new WorldIO(world).save(Files.newOutputStream(temp));
                    Files.move(temp,dest);
                } finally { Files.deleteIfExists(temp); }
                checkpoints.put(label,dest);
                return Map.of("saved",dest.toString());
            }
            case "export_minecraft" -> {
                progress="Writing Java regions";
                return Atlas.export(world,root,label,a,a.path("includeVoxels").asBoolean()?voxels:null);
            }
        }
        if (name.equals("voxel_batch")) return voxels.batch(a.get("steps"),a.path("preview").asBoolean());
        if (name.startsWith("voxel_") || name.startsWith("blueprint_")) return voxels.run(name,a);
        int x = a.path("x").asInt(), y = a.path("y").asInt();
        int dx = a.path("dx").asInt(), dy = a.path("dy").asInt();
        switch (name) {
            case "world_info" -> {
                var r = dimension.getExtent();
                return Map.of("name",world.getName(),"border",world.getBorderSettings().getSize(),"minHeight",dimension.getMinHeight(),
                        "maxHeightExclusive",dimension.getMaxHeight(),"tileBoundsXYWH",List.of(r.x,r.y,r.width,r.height));
            }
            case "sample" -> { return Brush.Cell.read(dimension,x,y); }
            case "survey" -> {
                int step = a.path("step").asInt(1);
                Float[][] heights = new Float[a.get("height").intValue()][a.get("width").intValue()];
                for (int row = 0; row < heights.length; row++) {
                    for (int col = 0; col < heights[row].length; col++) {
                        int u = x + col * step, v = y + row * step;
                        if (dimension.isTilePresent(u >> 7, v >> 7)) {
                            heights[row][col] = dimension.getHeightAt(u, v);
                        }
                    }
                }
                return Map.of("heights", heights, "step", step);
            }
            case "measure" -> {
                double dz = Brush.Cell.read(dimension,x+dx,y+dy).height() - Brush.Cell.read(dimension,x,y).height();
                double horizontal = Math.hypot(dx,dy);
                return Map.of("horizontal",horizontal,"heightDelta",dz,"distance",Math.hypot(horizontal,dz));
            }
            case "undo", "redo" -> {
                boolean reverse = name.equals("undo");
                var patch = reverse ? undo : redo;
                if (patch == null) throw new IllegalStateException("Nothing to " + name);
                patch.apply(dimension, reverse);
                undo = reverse ? null : patch;
                redo = reverse ? patch : null;
                return Map.of("changed",patch.after().size());
            }
            case "save_copy" -> {
                Path tmp = Files.createTempFile(output.getParent(),"studio-", ".tmp");
                try {
                    new WorldIO(world).save(Files.newOutputStream(tmp));
                    Files.move(tmp, output);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                return Map.of("saved",output.getFileName().toString());
            }
            default -> {
                List<Point> points = new ArrayList<>();
                for (JsonNode p : a.path("points")) points.add(new Point(p.get(0).asInt(), p.get(1).asInt()));
                var brush = new Brush(Brush.Tool.valueOf(a.get("tool").asText()),
                        Brush.Shape.valueOf(a.path("shape").asText("CIRCLE")), x,y,a.path("radius").asInt(8),
                        a.path("amount").asInt(1), Terrain.valueOf(a.path("terrain").asText("GRASS")),
                        a.has("mask") ? Terrain.valueOf(a.get("mask").asText()) : null, dx,dy,a.path("seed").asInt(),points,
                        a.path("pattern").asText(""));
                var patch = brush.plan(dimension);
                if (name.equals("apply") && !patch.after().isEmpty()) {
                    patch.apply(dimension,false);
                    undo = patch;
                    redo = null;
                }
                return Map.of("changed",patch.after().size(),"examples",patch.after().keySet().stream().limit(5)
                        .map(p -> Map.of("x",p.x,"y",p.y,"before",patch.before().get(p),"after",patch.after().get(p))).toList());
            }
        }
    }

    private Object respond(JsonNode request) {
        JsonNode id = request.path("id"), params = request.path("params");
        Object result;
        switch (request.path("method").asText()) {
            case "initialize" -> {
                String version = params.path("protocolVersion").asText();
                result = Map.of("protocolVersion", Set.of("2024-11-05","2025-03-26","2025-06-18","2025-11-25").contains(version)
                        ? version : "2025-06-18", "capabilities",Map.of("tools",Map.of()),
                        "serverInfo",Map.of("name","worldpainter-studio","version","0.1.0"));
            }
            case "ping" -> result = Map.of();
            case "tools/list" -> result = Map.of("tools",tools.values());
            case "tools/call" -> {
                String name = params.path("name").asText();
                if (!tools.containsKey(name)) return error(id,-32602,"Unknown tool");
                try {
                    Object value = call(name,params.has("arguments") ? params.get("arguments") : JSON.createObjectNode());
                    if(value instanceof BlockScene.Result scene) {
                        result=Map.of("isError",false,"content",List.of(Map.of("type","text","text",JSON.writeValueAsString(scene.summary())),
                                Map.of("type","image","mimeType","image/png","data",Base64.getEncoder().encodeToString(scene.bytes()))));
                    } else if(value instanceof AtlasPreview.Frame page && page.png()==null) {
                        result=content(JSON.writeValueAsString(Map.of("viewer",page.path().toString())),false);
                    } else if(value instanceof AtlasPreview.Frame frame) {
                        result=Map.of("isError",false,"content",List.of(Map.of("type","text","text",frame.path().toString()),
                                Map.of("type","image","mimeType","image/png","data",Base64.getEncoder().encodeToString(frame.png()))));
                    } else result = content(JSON.writeValueAsString(value),false);
                } catch (Exception e) {
                    e.printStackTrace(System.err);
                    result = content(e.toString(),true);
                }
            }
            default -> { return error(id,-32601,"Unknown method"); }
        }
        return Map.of("jsonrpc","2.0","id",id,"result",result);
    }

    private static Object content(String text, boolean failed) {
        return Map.of("content",List.of(Map.of("type","text","text",text)),"isError",failed);
    }

    private static Object error(JsonNode id, int code, String message) {
        return Map.of("jsonrpc","2.0","id",id,"error",Map.of("code",code,"message",message));
    }

    public static void main(String[] args) throws Exception {
        PrintStream protocol = System.out;
        System.setOut(System.err);
        if (args.length != 2) throw new IllegalArgumentException("Usage: StudioServer <trusted.world|--new> <new-output.world>");
        Path output = Path.of(args[1]).toAbsolutePath();
        if (!args[1].endsWith(".world")) throw new IllegalArgumentException("Choose a fresh .world output");
        Class.forName("org.pepsoft.worldpainter.DefaultPlugin");
        Configuration config = new Configuration();
        Configuration.setInstance(config);
        WPPluginManager.initialise(config.getUuid(), WPContext.INSTANCE);
        World2 world;
        if (args[0].equals("--new")) {
            var factory = TileFactoryFactory.createFlatTileFactory(1L, Terrain.GRASS,-64,320,64,62,false,false);
            world = new World2(DefaultPlugin.JAVA_ANVIL_1_18,1L,factory);
            world.setName("Studio");
            for (int i = -2; i < 2; i++) for (int j = -2; j < 2; j++) {
                world.getDimension(NORMAL_DETAIL).addTile(factory.createTile(i,j));
            }
        } else {
            WorldIO io = new WorldIO();
            io.load(Files.newInputStream(Path.of(args[0])));
            world = io.getWorld();
        }
        var server = new StudioServer(world,output);
        var input = new BufferedReader(new InputStreamReader(System.in,UTF_8));
        for (String line; (line = input.readLine()) != null;) {
            Object reply;
            try {
                JsonNode request = JSON.readTree(line);
                if (request.isObject() && request.has("method") && !request.has("id")) continue;
                reply = request.path("jsonrpc").asText().equals("2.0") && request.path("method").isTextual()
                        ? server.respond(request) : error(JSON.nullNode(),-32600,"Invalid request");
            } catch (IOException ex) {
                reply = error(JSON.nullNode(),-32700,"Parse error");
            }
            protocol.write((JSON.writeValueAsString(reply) + "\n").getBytes(UTF_8));
            protocol.flush();
        }
    }
}
