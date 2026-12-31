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
    private final World2 world;
    private final Dimension dimension;
    private final Voxels voxels;
    private final Path output;
    private Brush.Patch undo, redo;
    private final Map<String, Map<String, Object>> tools = new LinkedHashMap<>();

    private StudioServer(World2 world, Path output) {
        this.world = world;
        this.output = output;
        dimension = Objects.requireNonNull(world.getDimension(NORMAL_DETAIL), "No surface dimension");
        voxels = new Voxels(output.resolveSibling("blueprints"), dimension);
        var xyz = new LinkedHashMap<String,Object>();
        for (String key : List.of("x","y","z")) xyz.put(key,integer(-4096,4096));
        register("voxel_sample","Read one block in the separate 3D workspace. Y is up.",xyz,"x","y","z");
        var box = new LinkedHashMap<>(xyz);
        for (String key : List.of("x2","y2","z2")) box.put(key,integer(-4096,4096));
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
        for (String key : List.of("block","second","mask")) args.put(key,Map.of("type","string","maxLength",256));
        for (String key : List.of("dx","dy","dz")) args.put(key,integer(-4096,4096));
        args.put("copies",integer(1,32));
        args.put("density",integer(0,100));
        args.put("seed",integer(-4096,4096));
        args.put("skipAir",Map.of("type","boolean"));
        args.put("symmetry",choice(new String[]{"NONE","X","Z"}));
        String help = " Separate voxel workspace, Y up. XYZ through optional x2,y2,z2 inclusive. BOX sets block (default stone). "
                + "Optional mask matches destination state. PASTE uses name at XYZ. CLONE/MOVE/STACK/EXTRUDE use dx,dy,dz per copy. "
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

    private Object call(String name, JsonNode a) throws IOException {
        validate(a, JSON.valueToTree(tools.get(name).get("inputSchema")));
        if (name.equals("voxel_batch")) return voxels.batch(a.get("steps"),a.path("preview").asBoolean());
        if (name.startsWith("voxel_") || name.startsWith("blueprint_")) return voxels.run(name,a);
        int x = a.path("x").asInt(), y = a.path("y").asInt();
        int dx = a.path("dx").asInt(), dy = a.path("dy").asInt();
        switch (name) {
            case "world_info" -> {
                var r = dimension.getExtent();
                return Map.of("name",world.getName(),"minHeight",dimension.getMinHeight(),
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
                    result = content(JSON.writeValueAsString(value),false);
                } catch (Exception e) {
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
