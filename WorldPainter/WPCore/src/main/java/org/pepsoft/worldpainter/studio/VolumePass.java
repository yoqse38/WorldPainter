package org.pepsoft.worldpainter.studio;

import org.pepsoft.minecraft.Chunk;
import org.pepsoft.minecraft.Entity;
import org.jnbt.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.World2;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;
import java.nio.file.Path;
import java.util.*;
import static java.lang.Math.*;
import static org.pepsoft.worldpainter.Dimension.Anchor.NORMAL_DETAIL;

/** Final edits run only on a new, unpublished export in the staging directory. */
final class VolumePass {
    private VolumePass() {}

    static Map<String,Object> finish(Path folder,World2 world,JsonNode options,Voxels overlay) {
        boolean density=options.path("volumetric").asBoolean();
        Dimension d=world.getDimension(NORMAL_DETAIL);
        int carved=0,removed=0,crops=0,placed=0;
        var example=new ArrayList<Integer>();
        try(var db=new JavaMinecraftWorld(folder.toFile(),0,d.getMinHeight(),d.getMaxHeight(),world.getPlatform(),false,96)) {
            if(options.has("replaceBox")) {
                if(overlay==null) throw new IllegalArgumentException("replaceBox requires includeVoxels");
                var box=SavedBlocks.Box.from(options.get("replaceBox"));
                for(int x=box.x();x<=box.u();x++) for(int z=box.z();z<=box.w();z++) {
                    Chunk chunk=db.getChunkForEditing(x>>4,z>>4);
                    if(chunk==null) throw new IllegalArgumentException("Box crosses unloaded chunk");
                    for(int y=box.y();y<=box.v();y++) {
                        if(chunk.getMaterial(x&15,y,z&15).tileEntity) throw new IllegalArgumentException("Box includes a block entity");
                        chunk.setMaterial(x&15,y,z&15,Material.AIR);
                    }
                    chunk.setLightPopulated(false);
                }
            }
            for(JsonNode spec:options.path("entities")) {
                int x=spec.get("x").asInt(),y=spec.get("y").asInt(),z=spec.get("z").asInt();
                var chunk=db.getChunkForEditing(x>>4,z>>4);
                if(chunk==null || y<d.getMinHeight() || y>=d.getMaxHeight()) throw new IllegalArgumentException("Entity outside export");
                var e=new Entity("minecraft:"+spec.get("id").asText());
                e.setPos(new double[]{x+.5,y,z+.5});
                e.setRot(new float[]{spec.path("yaw").asInt(),0});
                var uuid=UUID.randomUUID();
                long h=uuid.getMostSignificantBits(),l=uuid.getLeastSignificantBits();
                var tag=e.toNBT();
                tag.setTag("UUID",new IntArrayTag("UUID",new int[]{(int)(h>>>32),(int)h,(int)(l>>>32),(int)l}));
                tag.setTag("PersistenceRequired",new ByteTag("PersistenceRequired",(byte)1));
                if(spec.has("customName")) tag.setTag("CustomName",new StringTag("CustomName",
                        TextNode.valueOf(spec.get("customName").asText()).toString()));
                if(spec.path("noAI").asBoolean()) tag.setTag("NoAI",new ByteTag("NoAI",(byte)1));
                if(spec.path("silent").asBoolean()) tag.setTag("Silent",new ByteTag("Silent",(byte)1));
                chunk.getEntities().add(e);
            }
            if(overlay!=null) {
                Map<String,Material> states=new HashMap<>();
                for(var entry:overlay.blocks.entrySet()) {
                    var p=entry.getKey();
                    if(p.y()<d.getMinHeight() || p.y()>=d.getMaxHeight() || !db.isChunkPresent(p.x()>>4,p.z()>>4)) {
                        throw new IllegalArgumentException("Voxel outside export at "+p);
                    }
                    var chunk=db.getChunkForEditing(p.x()>>4,p.z()>>4);
                    Material material=states.computeIfAbsent(entry.getValue(),VolumePass::parse);
                    if(material.tileEntity || chunk.getMaterial(p.x()&15,p.y(),p.z()&15).tileEntity) throw new IllegalArgumentException("Overlay includes a block entity");
                    chunk.setMaterial(p.x()&15,p.y(),p.z()&15,material);
                    chunk.setLightPopulated(false);
                    placed++;
                }
            }
            double phase=floorMod(d.getMinecraftSeed(),6283L)/1000.;
            for(var tile:d.getTiles()) for(int cx=0;cx<8;cx++) for(int cz=0;cz<8;cz++) {
                int u=tile.getX()*8+cx,v=tile.getY()*8+cz;
                Chunk chunk=db.getChunk(u,v);
                if(chunk==null) continue;
                boolean editing=false;
                for(int i=0;i<16;i++) for(int k=0;k<16;k++) {
                    int x=u*16+i,z=v*16+k;
                    int ground=d.getIntHeightAt(x,z),water=d.getWaterLevelAt(x,z);
                    int top=min(chunk.getHighestNonAirBlock(i,k),d.getMaxHeight()-1);
                    for(int y=top;y>=d.getMinHeight();y--) {
                        var m=chunk.getMaterial(i,y,k);
                        if(m.air) continue;
                        if(m.name.equals("minecraft:wheat")) {
                            if(y>d.getMinHeight() && chunk.getMaterial(i,y-1,k).name.equals("minecraft:farmland")) {
                                crops++;
                            } else {
                                if(!editing) {chunk=db.getChunkForEditing(u,v);editing=true;}
                                chunk.setMaterial(i,y,k,Material.AIR);
                                removed++;
                            }
                        }
                        if(!density || y<=max(water+3,d.getMinHeight()+5) || y>ground-3 || y<ground-72
                                || ground<water+22 || !(m.terrain || m.resource) || m.tileEntity) continue;
                        if(overlay!=null && overlay.blocks.containsKey(new Voxels.P(x,y,z))) continue;
                        // Two intertwined, warped implicit surfaces. Their intersection cuts
                        // tubular openings through steep slopes while leaving rock above.
                        double a=sin(x*.053+phase+sin(z*.078+y*.045))+.64*cos(z*.045-y*.062);
                        double b=cos(y*.129+sin(x*.085+phase))+.65*sin(z*.072+x*.035);
                        double r=.42+.13*sin(x*.11+z*.068+y*.091);
                        if(a*a+b*b>r*r) continue;
                        if(!editing) {chunk=db.getChunkForEditing(u,v);editing=true;}
                        chunk.setMaterial(i,y,k,Material.AIR);
                        if(example.isEmpty() && ground-y>8) example.addAll(List.of(x,y,z));
                        carved++;
                    }
                }
                if(editing) chunk.setLightPopulated(false);
            }
        }
        return Map.of("entities",options.path("entities").size(),"carved",carved,"cavityXYZ",example,"wheat",crops,"unsupportedWheatRemoved",removed,"overlaid",placed);
    }

    static Material parse(String state) {
        int bracket=state.indexOf('[');
        if(bracket<0) return Material.get(state);
        Map<String,String> props=new TreeMap<>();
        for(String property:state.substring(bracket+1,state.length()-1).split(",")) {
            String[] kv=property.split("=");
            props.put(kv[0],kv[1]);
        }
        return Material.get(state.substring(0,bracket),props);
    }
}
