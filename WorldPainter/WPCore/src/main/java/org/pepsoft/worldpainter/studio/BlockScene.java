package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.DefaultPlugin;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.lang.Math.*;

/** A clipped mesh taken directly from the saved Anvil blocks, shared by PNG and WebGL. */
final class BlockScene {
    record Quad(int x,int y,int z,BlockModels.Face face,boolean submerged) {}
    record Result(Path png,Path html,byte[] bytes,Map<String,Object> summary) {}
    final List<Quad> quads=new ArrayList<>();
    final BlockModels models;
    final int span,low,high,x,z;
    final Map<String,Integer> counts=new TreeMap<>();
    int sides,tops,invalid;
    double yaw,pitch;

    private BlockScene(Path assets,Path world,JsonNode a) throws IOException {
        models=new BlockModels(assets);
        span=a.path("span").asInt(64);
        x=a.path("x").asInt();z=a.path("z").asInt();
        yaw=toRadians(a.path("angle").asInt(30));pitch=toRadians(a.path("pitch").asInt(33));
        try(var db=new JavaMinecraftWorld(world.toFile(),0,-64,320,DefaultPlugin.JAVA_ANVIL_1_19,true,144)) {
            if(!db.isChunkPresent(x>>4,z>>4)) throw new IOException("No chunk at the requested centre");
            int surface=db.getHighestNonAirBlock(x,z);
            low=a.path("bottom").asInt(max(-64,surface-16));
            high=a.path("top").asInt(min(319,surface+48));
            if(high<low || high-low>191) throw new IllegalArgumentException("Use a vertical slice 1–192 blocks high");
            int plane=span*span;
            Material[] grid=new Material[plane*(high-low+1)];
            for(int i=0;i<span;i++) for(int k=0;k<span;k++) {
                int xx=x+i-span/2,zz=z+k-span/2;
                var chunk=db.getChunk(xx>>4,zz>>4);
                if(chunk==null) continue;
                for(int j=low;j<=high;j++) {
                    var m=chunk.getMaterial(xx&15,j,zz&15);
                    if(m.air) continue;
                    if(m.simpleName.equals("wheat") && (j==-64 || !chunk.getMaterial(xx&15,j-1,zz&15).simpleName.equals("farmland"))) {
                        invalid++;
                        continue;
                    }
                    grid[i+k*span+(j-low)*plane]=m;
                }
            }
            int[] offsets={1,-1,plane,-plane,span,-span};
            for(int p=0;p<grid.length;p++) {
                var m=grid[p];
                if(m==null) continue;
                int i=p%span,k=p/span%span,j=p/plane+low,occluded=0;
                boolean submerged=false;
                for(int f=0;f<6;f++) {
                    if((f==0 && i==span-1)||(f==1 && i==0)||(f==2 && j==high)||(f==3 && j==low)
                            || (f==4 && k==span-1)||(f==5 && k==0)) continue;
                    var other=grid[p+offsets[f]];
                    if(other==null) continue;
                    boolean same=other.name.equals(m.name);
                    if(other.opaque && other.solid && !other.leafBlock && !other.simpleName.endsWith("_stairs") &&
                            !other.simpleName.endsWith("_slab") || same && (m.leafBlock || m.simpleName.equals("water") || m.simpleName.equals("glass"))) {
                        occluded|=1<<f;
                    }
                    if(f==2 && same && m.simpleName.equals("water")) submerged=true;
                }
                if(occluded==63) continue;
                counts.merge(m.simpleName,1,Integer::sum);
                for(var face:models.get(m)) {
                    if(face.cull()>=0 && (occluded&(1<<face.cull()))!=0) continue;
                    if(face.water()) {
                        if(face.cull()==2) tops++;
                        else if(face.cull()!=3) sides++;
                    }
                    quads.add(new Quad(i-span/2,j,k-span/2,face,submerged));
                    if(quads.size()>300000) throw new IOException("Too much geometry. Reduce span or vertical range");
                }
            }
        }
        if(quads.isEmpty()) throw new IOException("No visible blocks in slice");
        quads.sort(Comparator.comparing(q->q.face.water()));
    }

    static Result render(Path root,JsonNode a) throws IOException {
        String label=a.get("name").asText(),save=a.get("save").asText();
        Path world=SavedBlocks.locate(root,save);
        Path png=Atlas.output(root,label,".png");
        Path html=a.path("interactive").asBoolean(true)?Atlas.output(root,label,".html"):null;
        var scene=new BlockScene(Path.of(System.getProperty("studio.assets",root.resolve("assets").toString())),world,a);
        byte[] bytes=scene.render(a.path("width").asInt(1280));
        if(html!=null) BlockViewer.write(html,scene);
        Files.write(png,bytes,StandardOpenOption.CREATE_NEW);
        return new Result(png,html,bytes,Map.of("png",png.toString(),"viewer",html==null?"":html.toString(),
                "faces",scene.quads.size(),"waterSides",scene.sides,"waterTops",scene.tops,
                "invalidWheat",scene.invalid,"fallback",scene.models.unknown,"visibleBlocks",scene.counts,
                "bottom",scene.low,"top",scene.high));
    }

    static double y(Quad q,int v) {
        float h=q.face.xyz()[v*3+1];
        return q.y+(q.submerged && h>0?1:h);
    }

    private byte[] render(int w) throws IOException {
        int h=w*3/4;
        int[] rgb=new int[w*h];
        float[] depth=new float[rgb.length];
        Arrays.fill(depth,Float.NEGATIVE_INFINITY);
        for(int j=0;j<h;j++) {
            int v=round(36f*j/h);
            Arrays.fill(rgb,w*j,w*(j+1),0xb9d2e3+v*0x010000+v/2*256+v/4);
        }
        double cs=cos(yaw),sn=sin(yaw),cp=cos(pitch),sp=sin(pitch);
        double minY=Double.MAX_VALUE,maxY=-minY;
        for(var q:quads) {
            double screen=q.y*cp-(q.x*sn+q.z*cs)*sp;
            minY=min(minY,screen);maxY=max(maxY,screen+1);
        }
        double zoom=min(.93*w/(span*(abs(cs)+abs(sn))),h*.91/(maxY-minY));
        double[] sx=new double[4],sy=new double[4],sz=new double[4];
        for(var q:quads) {
            var f=q.face;
            var uv=f.uv();
            for(int n=0;n<4;n++) {
                double px=q.x+f.xyz()[3*n],py=y(q,n),pz=q.z+f.xyz()[3*n+2];
                double along=px*sn+pz*cs;
                sx[n]=w*.5+zoom*(px*cs-pz*sn);
                sy[n]=h*.5-zoom*(py*cp-along*sp-(minY+maxY)*.5);
                sz[n]=py*sp+along*cp;
            }
            int[] pixels=models.pixels.get(f.texture());
            double ax=sx[1]-sx[0],ay=sy[1]-sy[0],bx=sx[3]-sx[0],by=sy[3]-sy[0],det=ax*by-bx*ay;
            if(abs(det)<1e-7) continue;
            int l=max(0,(int)min(min(sx[0],sx[1]),min(sx[2],sx[3])));
            int r=min(w-1,(int)max(max(sx[0],sx[1]),max(sx[2],sx[3])));
            int t=max(0,(int)min(min(sy[0],sy[1]),min(sy[2],sy[3])));
            int bottom=min(h-1,(int)max(max(sy[0],sy[1]),max(sy[2],sy[3])));
            for(int j=t;j<=bottom;j++) for(int i=l;i<=r;i++) {
                double a=i+.5-sx[0],b=j+.5-sy[0],u=(a*by-b*bx)/det,v=(ax*b-ay*a)/det;
                if(u<0 || u>1 || v<0 || v>1) continue;
                int p=i+j*w;
                float zValue=(float)(sz[0]+u*(sz[1]-sz[0])+v*(sz[3]-sz[0]));
                if(zValue<depth[p]-.00001f) continue;
                int tx=(int)floor(uv[0]+u*(uv[2]-uv[0])+v*(uv[6]-uv[0]));
                int ty=(int)floor(uv[1]+u*(uv[3]-uv[1])+v*(uv[7]-uv[1]));
                int color=pixels[(ty&15)*16+(tx&15)],alpha=color>>>24;
                if(alpha<80) continue;
                int light=f.light();
                int tint=(((color>>16&255)*light/255)<<16)|(((color>>8&255)*light/255)<<8)|(color&255)*light/255;
                if(f.water()) {
                    int bg=rgb[p];
                    tint=((((tint&0xff00ff)*alpha+(bg&0xff00ff)*(256-alpha))>>>8)&0xff00ff)
                            |((((tint&0xff00)*alpha+(bg&0xff00)*(256-alpha))>>>8)&0xff00);
                }
                rgb[p]=tint;
                depth[p]=zValue;
            }
        }
        var img=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        img.setRGB(0,0,w,h,rgb,0,w);
        var output=new ByteArrayOutputStream();
        ImageIO.write(img,"png",output);
        return output.toByteArray();
    }
}
