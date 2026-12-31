package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.Terrain;
import org.pepsoft.worldpainter.layers.*;
import org.pepsoft.worldpainter.layers.bo2.Schem;
import org.pepsoft.worldpainter.objects.WPObject;

import javax.vecmath.Point3i;
import java.awt.Point;
import java.nio.file.*;
import java.util.*;
import static java.lang.Math.*;

/** Terrain-aware operations on the current dimension. */
final class Landscape {
    private Landscape() {}

    static Object scatter(Dimension d, Path root, JsonNode a) throws Exception {
        String name=a.get("name").asText();
        if(!name.matches("[A-Za-z0-9_-]{1,48}") || name.matches("(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) {
            throw new IllegalArgumentException("Expected a blueprint name");
        }
        Path dir=root.resolve("blueprints"),file=dir.resolve(name+".schem");
        if(Files.isSymbolicLink(dir) || !Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || Files.size(file)>8388608) {
            throw new IllegalArgumentException("Missing or oversized blueprint");
        }
        var obj=Schem.load(file.toFile());
        var dims=obj.getDimensions();
        int radius=max(dims.x,dims.y)/2+1;
        if(radius>64 || dims.z>192 || (long)dims.x*dims.y*dims.z>131072) throw new IllegalArgumentException("Oversized blueprint");
        obj.setAttribute(WPObject.ATTRIBUTE_OFFSET,new Point3i(-dims.x/2,-dims.y/2,0));
        if(a.path("level").asBoolean(true)) obj.setAttribute(WPObject.ATTRIBUTE_COLLISION_MODE,WPObject.COLLISION_MODE_NONE);
        var layer=Atlas.layer(name,List.of(obj));
        int count=a.path("count").asInt(1),span=a.path("span").asInt(1);
        int cx=a.path("x").asInt(), cz=a.path("y").asInt();
        var rng=new Random(a.path("seed").asInt(817));
        var anchors=new ArrayList<Point>();
        int spacing=max(2*radius,a.path("spacing").asInt(20));
        Set<Point> occupied=new HashSet<>();
        for(int i=0;i<min(100000,count*40) && anchors.size()<count;i++) {
            int x=cx+rng.nextInt(span)-span/2,z=cz+rng.nextInt(span)-span/2;
            int gx=floorDiv(x,spacing),gz=floorDiv(z,spacing);
            if(occupied.contains(new Point(gx,gz)) || !d.isTilePresent(x>>7,z>>7)) continue;
            int h=d.getIntHeightAt(x,z);
            if(h<=d.getWaterLevelAt(x,z) || h+dims.z>=d.getMaxHeight()) continue;
            boolean ok=true;
            for(int dx:new int[]{-radius,0,radius}) for(int dz:new int[]{-radius,0,radius}) {
                if(!d.isTilePresent((x+dx)>>7,(z+dz)>>7) || abs(d.getHeightAt(x+dx,z+dz)-h)>a.path("tolerance").asInt(3)) ok=false;
            }
            if(!ok) continue;
            anchors.add(new Point(x,z));
            for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) occupied.add(new Point(gx+dx,gz+dz));
        }
        if(!anchors.isEmpty()) Atlas.addLayer(d,layer);
        for(Point p:anchors) {
            int h=d.getIntHeightAt(p.x,p.y);
            if(a.path("level").asBoolean(true)) {
                for(int i=-radius;i<=radius;i++) for(int j=-radius;j<=radius;j++) {
                    d.setHeightAt(p.x+i,p.y+j,h);
                    clearPlants(d,p.x+i,p.y+j);
                }
            }
            d.setLayerValueAt(layer,p.x,p.y,15);
        }
        return Map.of("requested",count,"anchors",anchors.size(),"examples",anchors.stream().limit(12).map(p->List.of(p.x,p.y)).toList());
    }

    private static void clearPlants(Dimension d,int x,int y) {
        d.setLayerValueAt(PineForest.INSTANCE,x,y,0);
        d.setLayerValueAt(DeciduousForest.INSTANCE,x,y,0);
    }

    static Object erosion(Dimension d,JsonNode a) {
        int side=a.path("span").asInt(256),x=a.path("x").asInt()-side/2,y=a.path("y").asInt()-side/2;
        float[] h=new float[side*side];
        for(int i=0;i<h.length;i++) {
            h[i]=d.getHeightAt(x+i%side,y+i/side);
            if(h[i]<d.getMinHeight()) throw new IllegalArgumentException("Selection includes missing tile");
        }
        int passes=a.path("iterations").asInt(2);
        Random rng=new Random(a.path("seed").asInt(817));
        int[] offsets={-1,1,-side,side,-side-1,-side+1,side-1,side+1};
        // Droplets pick up sediment on steep ground and deposit it as flow slows.
        for(int drop=0;drop<h.length*passes/10;drop++) {
            int p=rng.nextInt(h.length);
            float sediment=0,water=1;
            for(int k=0;k<48 && p>side && p<h.length-side && p%side!=0 && p%side!=side-1;k++) {
                int next=p;
                for(int off:offsets) if(h[p+off]<h[next]) next=p+off;
                if(next==p) break;
                float capacity=(h[p]-h[next])*water*.65f;
                float transfer=min(.25f,(capacity-sediment)*.22f);
                h[p]-=transfer;
                sediment+=transfer;
                p=next;
                water*=.95f;
            }
            h[p]+=sediment;
        }
        for(int i=0;i<h.length;i++) d.setHeightAt(x+i%side,y+i/side,max(d.getMinHeight(),min(d.getMaxHeight()-1,h[i])));
        return Map.of("cells",h.length,"droplets",h.length*passes/10);
    }

    record Node(int index,double cost,double estimate) {}
    static Object route(Dimension d,JsonNode a) {
        int x=a.get("x").asInt(),z=a.get("y").asInt(),tx=a.get("x2").asInt(),tz=a.get("y2").asInt();
        int scale=max(1,max(abs(x-tx),abs(z-tz))/512);
        int width=abs(x-tx)/scale+65,depth=abs(z-tz)/scale+65;
        int left=min(x,tx)-32*scale,top=min(z,tz)-32*scale;
        int start=(x-left)/scale+(z-top)/scale*width,end=(tx-left)/scale+(tz-top)/scale*width;
        double[] best=new double[width*depth];
        int[] prev=new int[best.length];
        Arrays.fill(best,Double.POSITIVE_INFINITY);
        best[start]=0;
        var pq=new PriorityQueue<Node>(Comparator.comparingDouble(Node::estimate));
        pq.add(new Node(start,0,0));
        while(!pq.isEmpty()) {
            Node node=pq.poll();
            int p=node.index;
            if(p==end) break;
            if(node.cost>best[p]) continue;
            int i=p%width,j=p/width;
            float h=d.getHeightAt(left+i*scale,top+j*scale);
            if(h<d.getMinHeight()) continue;
            for(int di=-1;di<=1;di++) for(int dj=-1;dj<=1;dj++) {
                if(i+di<0 || i+di>=width || j+dj<0 || j+dj>=depth) continue;
                int q=p+di+dj*width,xx=left+(i+di)*scale,zz=top+(j+dj)*scale;
                float next=d.getHeightAt(xx,zz);
                if(next<d.getMinHeight()) continue;
                double step=hypot(di,dj)*scale+3*abs(next-h)+max(0,d.getWaterLevelAt(xx,zz)-next)*2;
                if(best[p]+step<best[q]) {
                    best[q]=best[p]+step;
                    prev[q]=p;
                    pq.add(new Node(q,best[q],best[q]+hypot(xx-(left+end%width*scale),zz-(top+end/width*scale))));
                }
            }
        }
        if(!Double.isFinite(best[end])) throw new IllegalArgumentException("No route within loaded tiles");
        List<Point> line=new ArrayList<>();
        int lastX=tx,lastZ=tz;
        for(int p=end;;p=prev[p]) {
            int u=p==start?x:left+p%width*scale,v=p==start?z:top+p/width*scale;
            int steps=max(1,max(abs(u-lastX),abs(v-lastZ)));
            for(int k=0;k<steps;k++) line.add(new Point(lastX+(u-lastX)*k/steps,lastZ+(v-lastZ)*k/steps));
            lastX=u;lastZ=v;
            if(p==start) break;
        }
        line.add(new Point(x,z));
        int radius=a.path("radius").asInt(2);
        float[] grade=new float[line.size()];
        for(int i=0;i<line.size();i++) {
            Point p=line.get(i);
            if(!d.isTilePresent(p.x>>7,p.y>>7)) throw new IllegalArgumentException("Route crosses missing tile");
            grade[i]=max(d.getWaterLevelAt(p.x,p.y)+1,d.getHeightAt(p.x,p.y));
        }
        for(int i=1;i<grade.length;i++) grade[i]=max(grade[i],grade[i-1]-.5f);
        for(int i=grade.length-2;i>=0;i--) grade[i]=max(grade[i],grade[i+1]-.5f);
        int crossings=0;
        for(int k=0;k<line.size();k++) {
            var p=line.get(k);
            if(d.getWaterLevelAt(p.x,p.y)>=d.getHeightAt(p.x,p.y)) crossings++;
            for(int i=-radius;i<=radius;i++) for(int j=-radius;j<=radius;j++) {
                int u=p.x+i,v=p.y+j;
                if(i*i+j*j>radius*radius || !d.isTilePresent(u>>7,v>>7)) continue;
                d.setHeightAt(u,v,min(grade[k],d.getMaxHeight()-1));
                d.setTerrainAt(u,v,Terrain.GRAVEL);
                clearPlants(d,u,v);
            }
        }
        return Map.of("pathCells",line.size(),"raisedCrossings",crossings);
    }
}
