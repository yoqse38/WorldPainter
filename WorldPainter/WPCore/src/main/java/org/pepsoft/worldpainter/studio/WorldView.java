package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.pepsoft.worldpainter.DefaultPlugin;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;

/** One uncompressed instance per exposed face. Tile boundaries only limit transient memory. */
final class WorldView {
    static Object write(Path root,JsonNode a,Consumer<String> status) throws IOException {
        Path folder=SavedBlocks.locate(root,a.get("save").asText());
        Path dest=Atlas.output(root,a.get("name").asText(),".html");
        int n=a.path("size").asInt(1000),west=a.path("x").asInt()-n/2,north=a.path("z").asInt()-n/2;
        int low=a.path("bottom").asInt(-64),high=a.path("top").asInt(319);
        if(high<low) throw new IOException("Invalid layer range");
        var assets=new BlockModels(Path.of(System.getProperty("studio.assets",root.resolve("assets").toString())));
        Path png=Atlas.output(root,a.get("name").asText(),".png");
        int width=1920;
        double pitch=.72;
        var image=new BlockScene.Raster(assets,width,.36,pitch,Math.min(1360./n,1240./(n*.87+(high-low)*.76)),(low+high)*.5*Math.cos(pitch));
        var ids=new IdentityHashMap<BlockModels.Face,Integer>();
        var faces=new ArrayList<BlockModels.Face>();
        var encoder=Base64.getEncoder();
        String html;
        try(var in=WorldView.class.getResourceAsStream("world-view.html")) {
            html=new String(in.readAllBytes(),StandardCharsets.UTF_8);
        }
        long count=0;
        Path tmp=Files.createTempFile(root,"view-",".tmp");
        try {
            try(var db=new JavaMinecraftWorld(folder.toFile(),0,-64,320,DefaultPlugin.JAVA_ANVIL_1_19,true,192);
                var out=Files.newBufferedWriter(tmp)) {
                out.write(html.substring(0,html.indexOf("@DATA@")).replace("@NAME@",a.get("save").asText()));
                int step=64;
                for(int z=0;z<n;z+=step) for(int x=0;x<n;x+=step) {
                    status.accept("Meshing "+x+", "+z+" of "+n);
                    var dry=new ByteArrayOutputStream();
                    var wet=new ByteArrayOutputStream();
                    int tx=west+x,tz=north+z;
                    BlockMesh.tile(db,assets,tx,tz,step,low,high,west,north,n,null,(u,y,v,f,under,sky,light)->{
                        if(u>=west+n || v>=north+n) return;
                        int shade=(int)(f.light()*(.19+.81*Math.max(sky,light)/15.));
                        image.draw(new BlockScene.Quad(u-west-n/2,y,v-north-n/2,f,under,shade));
                        int id=ids.computeIfAbsent(f,key->{faces.add(key);return faces.size()-1;});
                        if(id>65535) throw new IOException("Too many distinct faces");
                        var b=f.water()?wet:dry;
                        b.write(u-tx); b.write(v-tz);
                        b.write(y+64); b.write((y+64)>>8);
                        b.write(id); b.write(id>>8);
                        b.write(sky); b.write(light); b.write(under?1:0); b.write(0);
                    });
                    count+=(dry.size()+wet.size())/10;
                    if(dry.size()+wet.size()>0) {
                        out.write("["+x+","+z+","+dry.size()/10+",'");
                        wet.writeTo(dry);
                        out.write(encoder.encodeToString(dry.toByteArray()));
                        out.write("'],\n");
                    }
                }
                if(count==0) throw new IOException("Empty view");
                var pixels=new ByteArrayOutputStream();
                try(var data=new DataOutputStream(pixels)) {
                    for(var tex:assets.pixels) for(int c:tex) data.writeInt(c<<8 | c>>>24);
                }
                out.write(html.substring(html.indexOf("@DATA@")+6)
                        .replace("@SIZE@",""+n).replace("@NAME@",a.get("save").asText())
                        .replace("@PIXELS@",encoder.encodeToString(pixels.toByteArray()))
                        .replace("@ANIM@",assets.animation()).replace("@COUNT@",""+count)
                        .replace("@FACES@",new ObjectMapper().writeValueAsString(faces)));
            }
            Files.move(tmp,dest);
        } finally { Files.deleteIfExists(tmp); }
        byte[] bytes=image.png();
        Files.write(png,bytes,StandardOpenOption.CREATE_NEW);
        Map<String,Object> summary=Map.of("png",png.toString(),"viewer",dest.toString(),"faces",count,"size",n,"waterAnimations",assets.frames.size(),
                "fallback",assets.unknown,"bytes",Files.size(dest));
        return a.path("background").asBoolean()?summary:new BlockScene.Result(png,dest,bytes,summary);
    }
}
