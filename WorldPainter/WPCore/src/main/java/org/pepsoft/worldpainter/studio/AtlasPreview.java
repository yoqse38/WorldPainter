package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.Terrain;
import org.pepsoft.worldpainter.layers.*;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.lang.Math.*;

/** Orthographic height-field renderer. Trace each screen column from foreground to horizon. */
final class AtlasPreview {
    record Frame(Path path,byte[] png) {}
    private static int rgb(double r,double g,double b) {
        return ((int)min(255,max(0,r))<<16)|((int)min(255,max(0,g))<<8)|(int)min(255,max(0,b));
    }
    private static int blend(int a,int b,double k) {
        k=max(0,min(1,k));
        return rgb((a>>16)*(1-k)+(b>>16)*k,((a>>8)&255)*(1-k)+((b>>8)&255)*k,(a&255)*(1-k)+(b&255)*k);
    }
    private static int shade(int a,double k) {
        return rgb((a>>16)*k,((a>>8)&255)*k,(a&255)*k);
    }

    static Frame render(Dimension d,JsonNode args,Path file,int border) throws IOException {
        int size=args.path("span").asInt(min(4096,border)), n=min(size,1536);
        int cx=args.path("x").asInt(),cz=args.path("y").asInt();
        double step=(double)size/n;
        String mode=args.path("mode").asText("RELIEF");
        boolean perspective=mode.equals("RELIEF") || mode.equals("ORBIT");
        int width=args.path("width").asInt(1400),height=perspective?width*3/4:width;
        var image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        float[] h=new float[n*n];
        int[] palette=new int[h.length];
        var layers=d.getCustomLayers();
        double high=-1000,low=1000;
        for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
            int p=i+j*n,x=cx+(int)floor(i*step-size*.5),z=cz+(int)floor(j*step-size*.5);
            if(!d.isTilePresent(x>>7,z>>7)) { h[p]=-10000;continue; }
            float ground=d.getHeightAt(x,z);
            int water=d.getWaterLevelAt(x,z);
            var t=d.getTerrainAt(x,z);
            int bits=(x*73856093)^(z*19349663);
            bits=(bits^(bits>>>16))*0x7feb352d;
            double jitter=(bits>>>8)/16777216.0;
            boolean wet=ground<water;
            h[p]=wet?water:ground;
            int c=wet?blend(0x44c8bc,0x144c78,(water-ground)/23.0):
                    t==Terrain.GRAVEL?0xc2a37c:t==Terrain.DEEP_SNOW?0xe2eef5:t==Terrain.SAND?0xe6cd92:
                    t==Terrain.ROCK || t==Terrain.STONE?0x868581:blend(0x89b862,0xa2b373,(ground-water)/40);
            if(!wet && (d.getLayerValueAt(DeciduousForest.INSTANCE,x,z)>0 || d.getLayerValueAt(PineForest.INSTANCE,x,z)>0)) {
                c=blend(0x22554d,0x487846,jitter);
                if(perspective) h[p]+=1+1.7*jitter;
            }
            if(mode.equals("BIOME")) {
                int id=d.getLayerValueAt(Biome.INSTANCE,x,z);
                c=switch(id) {
                    case 0 -> 0x2b7095; case 1 -> 0x9cc26e; case 2 -> 0xe7c583;
                    case 3 -> 0x8b8182; case 4 -> 0x316149; case 12 -> 0xd6f3ff;
                    default -> java.awt.Color.HSBtoRGB(id*.618f,.47f,.85f)&0xffffff;
                };
            }
            if(mode.equals("HEIGHT")) h[p]=ground;
            if(mode.equals("OBJECTS")) {
                c=shade(c,.55);
                for(var layer:layers) if(layer instanceof Bo2Layer && d.getLayerValueAt(layer,x,z)>0) c=0xffcd43;
            }
            high=max(high,h[p]);low=min(low,h[p]);
            palette[p]=shade(c,1+(jitter-.5)*(wet?.025:.065));
        }
        if(high<low) throw new IllegalArgumentException("No tiles in this view");
        for(int j=1;j<n-1;j++) for(int i=1;i<n-1;i++) {
            int p=i+j*n;
            if(h[p]<-9000) continue;
            double dx=(h[p+1]-h[p-1])/(2*step), dz=(h[p+n]-h[p-n])/(2*step);
            double slope=hypot(dx,dz);
            if(mode.equals("HEIGHT")) palette[p]=blend(0x12223b,0xe3f9d4,(h[p]-low)/max(1,high-low));
            else if(mode.equals("SLOPE")) palette[p]=blend(0x163d42,0xffae57,atan(slope)*.79);
            else if(!mode.equals("BIOME")) {
                double sun=(.78+dx*.53+dz*.32)/sqrt(1+slope*slope);
                double light=.55+.62*max(0,sun);
                for(int k=2;k<min(48,min(i,j));k+=3) {
                    if(h[p-k*n-k]>h[p]+step*k*.94+2) { light*=.78;break; }
                }
                palette[p]=shade(palette[p],light);
            }
        }
        if(mode.equals("ORBIT")) {
            Orbit.save(file,h,palette,n,size);
            return new Frame(file,null);
        }
        if(!perspective) {
            for(int y=0;y<height;y++) for(int x=0;x<width;x++) image.setRGB(x,y,palette[x*n/width+(y*n/height)*n]);
        } else {
            double angle=toRadians(args.path("angle").asInt(24)),cs=cos(angle),sn=sin(angle);
            double scale=width*.93/(n*(abs(cs)+abs(sn)));
            double vertical=min(width*.21/max(1,high-low),scale/step*1.7);
            for(int y=0;y<height;y++) {
                int bg=blend(0xcedfe6,0xf3f0e5,y/(double)height);
                for(int x=0;x<width;x++) image.setRGB(x,y,bg);
            }
            for(int x=0;x<width;x++) {
                double a=(x-width*.5)/scale;
                int ceiling=height;
                for(double b=.71*n;b>=-.71*n;b-=.42) {
                    int i=(int)floor(n*.5+a*cs+b*sn),j=(int)floor(n*.5-a*sn+b*cs);
                    if(i<0 || j<0 || i>=n || j>=n) continue;
                    int p=i+j*n;
                    if(h[p]<-9000) continue;
                    double plane=height*.56+b*scale*.54;
                    int top=(int)round(plane-(h[p]-low)*vertical);
                    if(top>=ceiling) continue;
                    int color=blend(palette[p],0xd4e5ef,.14*(.7-b/n));
                    int bottom=ceiling==height?min(height,(int)(plane+width*.022)):ceiling;
                    for(int y=max(0,top);y<bottom;y++) {
                        int c=ceiling==height && y>top+1?shade(0x344858,1.1-.35*(y-top)/max(1.0,bottom-top)):color;
                        image.setRGB(x,y,c);
                    }
                    ceiling=top;
                }
            }
        }
        var bytes=new ByteArrayOutputStream();
        ImageIO.write(image,"png",bytes);
        Files.write(file,bytes.toByteArray(),StandardOpenOption.CREATE_NEW);
        return new Frame(file,bytes.toByteArray());
    }
}
