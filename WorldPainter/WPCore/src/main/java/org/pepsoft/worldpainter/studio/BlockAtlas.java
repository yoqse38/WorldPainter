package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.DefaultPlugin;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;

import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;

/** An offline, random-access copy of block states, grouped in 16x16 chunk columns. */
final class BlockAtlas {
    private final BlockModels assets;
    private final Map<Material,Integer> ids=new IdentityHashMap<>();
    private final List<Object> palette=new ArrayList<>();
    private final List<Integer> colors=new ArrayList<>();
    private final Base64.Encoder encoder=Base64.getEncoder();

    BlockAtlas(Path root) throws IOException {
        assets=new BlockModels(Path.of(System.getProperty("studio.assets",root.resolve("assets").toString())));
        palette.add(Map.of("name","air","faces",List.of()));
        colors.add(0);
    }

    private int index(Material m) {
        if(m.air) return 0;
        var known=ids.get(m);
        if(known!=null) return known;
        var faces=assets.get(m);
        int id=palette.size();
        if(id>65535) throw new IllegalArgumentException("Too many block variants");
        ids.put(m,id);
        boolean solid=m.opaque && m.solid && !m.leafBlock && !m.simpleName.endsWith("_stairs") && !m.simpleName.endsWith("_slab");
        boolean glass=m.leafBlock || m.simpleName.equals("water") || m.simpleName.equals("glass");
        palette.add(Map.of("name",m.simpleName,"state",SavedBlocks.state(m),"faces",faces,"solid",solid,"glass",glass));
        int r=0,g=0,b=0,count=0;
        var face=faces.stream().filter(f->f.cull()==2).findFirst().orElse(faces.get(0));
        for(int argb:assets.pixels.get(face.texture())) {
            if((argb>>>24)<80) continue;
            r+=argb>>16&255;g+=argb>>8&255;b+=argb&255;count++;
        }
        count=Math.max(1,count);
        colors.add((r/count<<16)|(g/count<<8)|b/count);
        return id;
    }

    Object write(Path root,JsonNode args,java.util.function.Consumer<String> status) throws IOException {
        Path folder=SavedBlocks.locate(root,args.get("save").asText());
        Path dest=Atlas.output(root,args.get("name").asText(),".html");
        int radius=(args.path("size").asInt(1000)+31)/32;
        int side=radius*32;
        int x0=Math.floorDiv(args.path("x").asInt(),16)-radius;
        int z0=Math.floorDiv(args.path("z").asInt(),16)-radius;
        BufferedImage overview=new BufferedImage(side,side,BufferedImage.TYPE_INT_RGB);
        String template;
        try(var in=BlockAtlas.class.getResourceAsStream("block-atlas.html")) {
            if(in==null) throw new IOException("Missing packaged viewer template");
            template=new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
        Path tmp=Files.createTempFile(root,"atlas-",".tmp");
        int chunks=0;
        try {
            try(var db=new JavaMinecraftWorld(folder.toFile(),0,-64,320,DefaultPlugin.JAVA_ANVIL_1_19,true,48);
                var out=Files.newBufferedWriter(tmp)) {
                out.write(template.substring(0,template.indexOf("@CHUNKS@")));
                var raw=new byte[384*512];
                var zip=new Deflater(2);
                try {
                    for(int cz=z0;cz<z0+radius*2;cz++) {
                        status.accept("Packing chunk row "+(cz-z0+1)+"/"+(radius*2));
                        for(int cx=x0;cx<x0+radius*2;cx++) {
                            var chunk=db.getChunk(cx,cz);
                            if(chunk==null) continue;
                            chunks++;
                            int highest=Math.min(319,chunk.getHighestNonAirBlock());
                            if(highest < -64) continue;
                            int cursor=0;
                            for(int y=-64;y<=highest;y++) for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                                int id=index(chunk.getMaterial(x,y,z));
                                raw[cursor++]=(byte)id;
                                raw[cursor++]=(byte)(id>>>8);
                            }
                            for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                                int y=chunk.getHighestNonAirBlock(x,z);
                                if(y< -64 || y>319) continue;
                                int rgb=colors.get(index(chunk.getMaterial(x,y,z)));
                                overview.setRGB((cx-x0)*16+x,(cz-z0)*16+z,rgb);
                            }
                            var bytes=new ByteArrayOutputStream();
                            zip.reset();
                            try(var stream=new DeflaterOutputStream(bytes,zip)) { stream.write(raw,0,cursor); }
                            out.write("'"+cx+","+cz+"':'"+encoder.encodeToString(bytes.toByteArray())+"',\n");
                        }
                    }
                } finally { zip.end(); }
                if(chunks==0) throw new IOException("No chunks found in the requested area");
                var tex=new ByteArrayOutputStream();
                try(var pixels=new DataOutputStream(tex)) {
                    for(var image:assets.pixels) for(int c:image) pixels.writeInt((c<<8)|(c>>>24));
                }
                var png=new ByteArrayOutputStream();
                ImageIO.write(overview,"png",png);
                out.write(template.substring(template.indexOf("@CHUNKS@")+8)
                        .replace("@ANIM@",assets.animation()).replace("@WET@",String.valueOf(!assets.frames.isEmpty()))
                        .replace("@PALETTE@",encoder.encodeToString(new ObjectMapper().writeValueAsBytes(palette)))
                        .replace("@TEXTURES@",encoder.encodeToString(tex.toByteArray()))
                        .replace("@MAP@",encoder.encodeToString(png.toByteArray()))
                        .replace("@WEST@",String.valueOf(x0*16)).replace("@NORTH@",String.valueOf(z0*16))
                        .replace("@SIZE@",String.valueOf(side)));
            }
            Files.move(tmp,dest);
        } finally { Files.deleteIfExists(tmp); }
        return Map.of("viewer",dest.toString(),"chunks",chunks,"states",palette.size(),"unresolved",assets.unknown);
    }
}
