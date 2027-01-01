package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pepsoft.minecraft.Material;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.lang.Math.*;

/** Resolve local Java blockstate variants, multipart models and parent texture references. */
final class BlockModels {
    record Face(float[] xyz,float[] uv,int texture,int cull,int light,boolean water) {}
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final List<String> names=List.of("east","west","up","down","south","north");
    static final int[][] dirs={{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
    private final Path assets;
    private final Map<String,JsonNode> files=new HashMap<>();
    private record Climate(int grass,int foliage,int water) {}
    private static final Climate PLAIN=new Climate(0x91bd59,0x77ab2f,0x3f76e4);
    private static final Climate WOODS=new Climate(0x79c05a,0x59ae30,0x3f76e4);
    private static final Climate DRY=new Climate(0xbfb755,0xaea42a,0x3f76e4);
    private static final Climate COLD=new Climate(0x80b497,0x60a17b,0x3d57d6);
    private static final Climate MARSH=new Climate(0x6a7039,0x6a7039,0x617b64);
    private static final Climate TROPICAL=new Climate(0x59c93c,0x30bb0b,0x43d5ee);
    private final Map<Climate,Map<Material,List<Face>>> models=new HashMap<>();
    final Map<Integer,Integer> frames=new TreeMap<>();
    private Climate climate=PLAIN;
    private final Map<String,Integer> ids=new LinkedHashMap<>();
    final List<int[]> pixels=new ArrayList<>();
    final Set<String> unknown=new TreeSet<>();

    BlockModels(Path assets) throws IOException {
        this.assets=assets;
        if(!Files.isRegularFile(assets.resolve("blockstates/wheat.json"))) throw new IOException("Run studio/assets.ps1 to install local rendering assets");
    }

    private static String id(String s) {
        s=s.replace("minecraft:","").replace("block/","");
        return s.matches("[a-z0-9_]+")?s:"missing";
    }

    private JsonNode file(String key) {
        return files.computeIfAbsent(key,k->{
            var path=assets.resolve(k+".json");
            try { if(Files.isRegularFile(path)) return JSON.readTree(path.toFile()); }
            catch(IOException ex) { throw new UncheckedIOException(ex); }
            return JSON.createObjectNode();
        });
    }

    private int texture(String ref,int tint,boolean water) {
        String name=id(ref);
        return ids.computeIfAbsent(name+"#"+tint,key->{
            int base=pixels.size();
            var path=assets.resolve("textures/block/"+name+".png");
            try {
                BufferedImage image=Files.isRegularFile(path)?ImageIO.read(path.toFile()):null;
                if(image==null) unknown.add(name);
                int count=water && image!=null?max(1,image.getHeight()/image.getWidth()):1;
                if(count>1) frames.put(base,count);
                for(int frame=0;frame<count;frame++) {
                    int[] rgb=new int[256];
                    pixels.add(rgb);
                    for(int i=0;i<256;i++) {
                        int x=i%16,y=i/16;
                        int v=image==null?0xff967d68:image.getRGB(x*image.getWidth()/16,frame*image.getWidth()+y*min(image.getHeight(),image.getWidth())/16);
                        int alpha=water?165:v>>>24;
                        rgb[i]=(alpha<<24)|((((v>>16)&255)*((tint>>16)&255)/255)<<16)
                                |((((v>>8)&255)*((tint>>8)&255)/255)<<8)|(v&255)*(tint&255)/255;
                    }
                }
            } catch(IOException e) { throw new UncheckedIOException(e); }
            return base;
        });
    }

    List<Face> get(Material m) { return get(m,""); }

    List<Face> get(Material m,String biome) {
        climate=switch(biome==null?"":biome) {
            case "minecraft:forest","minecraft:birch_forest","minecraft:dark_forest","minecraft:flower_forest" -> WOODS;
            case "minecraft:desert","minecraft:badlands","minecraft:savanna" -> DRY;
            case "minecraft:snowy_plains","minecraft:taiga","minecraft:windswept_hills","minecraft:frozen_river","minecraft:cold_ocean" -> COLD;
            case "minecraft:swamp","minecraft:mangrove_swamp" -> MARSH;
            case "minecraft:jungle","minecraft:warm_ocean" -> TROPICAL;
            default -> PLAIN;
        };
        return models.computeIfAbsent(climate,k->new IdentityHashMap<>()).computeIfAbsent(m,this::resolve);
    }

    String animation() {
        StringBuilder code=new StringBuilder();
        frames.forEach((start,count)->code.append("if(abs(layer-").append(start).append(".)<.1) return layer+mod(tick,").append(count).append(".);"));
        return code+"return layer;";
    }

    private static boolean match(JsonNode condition,Map<String,String> props) {
        if(condition.has("OR")) {
            for(var node:condition.get("OR")) if(match(node,props)) return true;
            return false;
        }
        for(var it=condition.fields();it.hasNext();) {
            var e=it.next();
            if(!Arrays.asList(e.getValue().asText().split("\\|")).contains(props.get(e.getKey()))) return false;
        }
        return true;
    }

    private List<Face> resolve(Material m) {
        var result=new ArrayList<Face>();
        var props=m.getProperties()==null?Map.<String,String>of():m.getProperties();
        if(m.simpleName.equals("water") || m.simpleName.equals("lava")) {
            boolean water=m.simpleName.equals("water");
            for(int f=0;f<6;f++) {
                String ref=m.simpleName+((f==2 || f==3)?"_still":"_flow");
                int tex=texture(ref,water?climate.water:0xffffff,water);
                result.add(new Face(corners(f,0,0,0,1,.89f,1),uv(0,0,16,16,0),tex,f,light(f),water));
            }
            return result;
        }
        var state=file("blockstates/"+id(m.simpleName));
        if(state.has("variants")) {
            JsonNode best=null;
            int score=-1;
            for(var it=state.path("variants").fields();it.hasNext();) {
                var e=it.next();
                int hits=0;
                for(String check:e.getKey().split(",")) {
                    String[] kv=check.split("=");
                    if(kv.length<2 || !props.containsKey(kv[0])) continue;
                    if(!kv[1].equals(props.get(kv[0]))) {hits=-1;break;}
                    hits++;
                }
                if(hits>score) { score=hits;best=e.getValue(); }
            }
            if(best!=null) append(result,best,m);
        }
        for(var part:state.path("multipart")) if(match(part.path("when"),props)) append(result,part.get("apply"),m);
        if(result.isEmpty()) {
            unknown.add(m.simpleName);
            int tex=texture(m.simpleName,0xffffff,false);
            for(int f=0;f<6;f++) result.add(new Face(corners(f,0,0,0,1,1,1),uv(0,0,16,16,0),tex,f,light(f),false));
        }
        return result;
    }

    private void append(List<Face> out,JsonNode choice,Material m) {
        if(choice.isArray()) choice=choice.get(0);
        String model=id(choice.path("model").asText());
        Map<String,String> textures=new HashMap<>();
        JsonNode elements=null;
        for(int i=0;i<16;i++) {
            var obj=file("models/block/"+model);
            obj.path("textures").fields().forEachRemaining(e->textures.putIfAbsent(e.getKey(),e.getValue().asText()));
            if(elements==null && obj.has("elements")) elements=obj.get("elements");
            if(!obj.has("parent")) break;
            model=id(obj.get("parent").asText());
        }
        if(elements==null) return;
        int rx=choice.path("x").asInt(),ry=choice.path("y").asInt();
        for(var elem:elements) {
            var a=elem.get("from");var b=elem.get("to");
            float x=a.get(0).floatValue()/16,y=a.get(1).floatValue()/16,z=a.get(2).floatValue()/16;
            float X=b.get(0).floatValue()/16,Y=b.get(1).floatValue()/16,Z=b.get(2).floatValue()/16;
            for(int f=0;f<6;f++) {
                var face=elem.path("faces").get(names.get(f));
                if(face==null) continue;
                String ref=face.path("texture").asText();
                for(int l=0;l<12 && ref.startsWith("#");l++) ref=textures.getOrDefault(ref.substring(1),"missing");
                int tint=face.has("tintindex")?(m.simpleName.equals("spruce_leaves")?0x619961:m.simpleName.equals("birch_leaves")?0x80a755:m.leafBlock?climate.foliage:climate.grass):0xffffff;
                float[] pos=corners(f,x,y,z,X,Y,Z);
                var rot=elem.path("rotation");
                if(rot.has("angle")) {
                    int axis="xyz".indexOf(rot.get("axis").asText());
                    var origin=rot.get("origin");
                    rotate(pos,axis,rot.get("angle").asDouble(),origin.get((axis+1)%3).floatValue()/16,
                            origin.get((axis+2)%3).floatValue()/16,rot.path("rescale").asBoolean());
                }
                rotate(pos,0,-rx,.5f,.5f,false);
                rotate(pos,1,-ry,.5f,.5f,false);
                int dir=direction(f,rx,ry);
                int cull=face.has("cullface")?direction(names.indexOf(face.get("cullface").asText()),rx,ry):-1;
                int turn=face.path("rotation").asInt();
                var coords=face.path("uv");
                float[] st=coords.isArray()?uv(coords.get(0).floatValue(),coords.get(1).floatValue(),coords.get(2).floatValue(),coords.get(3).floatValue(),turn)
                        :switch(f) {
                            case 0 -> uv(16-16*Z,16-16*Y,16-16*z,16-16*y,turn);
                            case 1 -> uv(16*z,16-16*Y,16*Z,16-16*y,turn);
                            case 2,3 -> uv(16*x,16*z,16*X,16*Z,turn);
                            case 4 -> uv(16*x,16-16*Y,16*X,16-16*y,turn);
                            default -> uv(16-16*X,16-16*Y,16-16*x,16-16*y,turn);
                        };
                out.add(new Face(pos,st,texture(ref,tint,false),cull,elem.path("shade").asBoolean(true)?light(dir):240,false));
            }
        }
    }

    private static int light(int f) { return new int[]{174,198,255,123,214,182}[f]; }
    private static int direction(int f,int rx,int ry) {
        int[] d=dirs[f];float[] v={d[0],d[1],d[2]};
        rotate(v,0,-rx,0,0,false);rotate(v,1,-ry,0,0,false);
        for(int k=0;k<3;k++) if(abs(v[k])>.5) return 2*k+(v[k]<0?1:0);
        return f;
    }
    private static void rotate(float[] p,int axis,double angle,float u,float v,boolean scale) {
        if(angle==0) return;
        double c=cos(toRadians(angle)),s=sin(toRadians(angle)),r=scale?1/c:1;
        for(int i=0;i<p.length;i+=3) {
            int j=i+(axis+1)%3,k=i+(axis+2)%3;
            float a=p[j]-u,b=p[k]-v;
            p[j]=(float)((a*c-b*s)*r+u);p[k]=(float)((a*s+b*c)*r+v);
        }
    }
    private static float[] uv(float u,float v,float U,float V,int turn) {
        float[] st={u,v,U,v,U,V,u,V},res=new float[8];
        for(int i=0;i<8;i++) res[i]=st[(i+turn/45)%8];
        return res;
    }
    private static float[] corners(int f,float x,float y,float z,float X,float Y,float Z) {
        return switch(f) {
            case 0 -> new float[]{X,Y,Z, X,Y,z, X,y,z, X,y,Z};
            case 1 -> new float[]{x,Y,z, x,Y,Z, x,y,Z, x,y,z};
            case 2 -> new float[]{x,Y,z, X,Y,z, X,Y,Z, x,Y,Z};
            case 3 -> new float[]{x,y,Z, X,y,Z, X,y,z, x,y,z};
            case 4 -> new float[]{x,Y,Z, X,Y,Z, X,y,Z, x,y,Z};
            default -> new float[]{X,Y,z, x,Y,z, x,y,z, X,y,z};
        };
    }
}
