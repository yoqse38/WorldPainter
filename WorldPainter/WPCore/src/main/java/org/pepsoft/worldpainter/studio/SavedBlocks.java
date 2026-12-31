package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.DefaultPlugin;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static java.lang.Math.*;

/** Bounded queries against trusted Java 1.19 exports. Y is vertical. */
final class SavedBlocks {
    static Path locate(Path root,String save) throws IOException {
        if(!save.matches("[A-Za-z0-9_-]{1,48}")) throw new IOException("Expected a simple export name");
        Path path=root.resolve(save);
        if(Files.isSymbolicLink(path) || !Files.isDirectory(path.resolve("region"),LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(path.resolve("level.dat"),LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing export");
        return path;
    }

    static String state(Material m) {
        if(m.air) return Voxels.AIR;
        if(m.getProperties()==null || m.getProperties().isEmpty()) return m.name;
        var props=new StringJoiner(",",m.name+"[","]");
        new TreeMap<>(m.getProperties()).forEach((k,v)->props.add(k+"="+v));
        return props.toString();
    }

    record Box(int x,int y,int z,int u,int v,int w) {
        static Box from(JsonNode a) {
            int x=a.get("x").asInt(),y=a.get("y").asInt(),z=a.get("z").asInt();
            int u=a.path("x2").asInt(x),v=a.path("y2").asInt(y),w=a.path("z2").asInt(z);
            if((abs(x-u)+1L)*(abs(y-v)+1)*(abs(z-w)+1)>131072 || min(y,v)<-64 || max(y,v)>319) {
                throw new IllegalArgumentException("Maximum 131072 blocks, Y -64 through 319");
            }
            return new Box(min(x,u),min(y,v),min(z,w),max(x,u),max(y,v),max(z,w));
        }
    }

    static Object query(Path root,JsonNode a,Voxels target) throws IOException {
        var b=Box.from(a);
        Path world=locate(root,a.get("save").asText());
        Map<Material,String> states=new HashMap<>();
        Map<String,Integer> counts=new TreeMap<>();
        Map<Voxels.P,String> cells=new HashMap<>();
        List<Object> positions=new ArrayList<>(),entities=new ArrayList<>();
        Set<Long> seen=new HashSet<>();
        String find=a.path("find").asText("");
        try(var db=new JavaMinecraftWorld(world.toFile(),0,-64,320,DefaultPlugin.JAVA_ANVIL_1_19,true,32)) {
            for(int x=b.x;x<=b.u;x++) for(int z=b.z;z<=b.w;z++) {
                var chunk=db.getChunk(x>>4,z>>4);
                if(chunk==null) throw new IOException("No chunk at "+x+", "+z);
                if(seen.add(((long)(x>>4)<<32) ^ (z>>4))) {
                    for(var e:chunk.getEntities()) {
                        var p=e.getPos();
                        if(entities.size()<64 && p[0]>=b.x && p[0]<b.u+1 && p[1]>=b.y && p[1]<b.v+1 && p[2]>=b.z && p[2]<b.w+1) {
                            entities.add(Map.of("id",e.getId(),"position",p));
                        }
                    }
                }
                for(int y=b.y;y<=b.v;y++) {
                    Material m=chunk.getMaterial(x&15,y,z&15);
                    String s=states.computeIfAbsent(m,SavedBlocks::state);
                    counts.merge(s,1,Integer::sum);
                    if(positions.size()<128 && (find.isEmpty() || find.equals(m.name) || find.equals(m.simpleName))) {
                        positions.add(Map.of("xyz",List.of(x,y,z),"state",s));
                    }
                    if(target!=null) cells.put(new Voxels.P(x,y,z),s);
                }
            }
        }
        if(target!=null) return target.importCells(cells);
        return Map.of("counts",counts,"positions",positions,"entities",entities);
    }
}
