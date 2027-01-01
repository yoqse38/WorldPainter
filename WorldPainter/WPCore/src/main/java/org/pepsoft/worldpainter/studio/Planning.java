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

final class Planning {
    private Planning() {}

    static Object grade(Dimension d,JsonNode a) {
        var points=a.get("points");
        int radius=a.get("radius").asInt(),blend=a.path("blend").asInt(12),r=radius+blend;
        Terrain ground=switch(a.path("terrain").asText()) {
            case "gravel" -> Terrain.GRAVEL;
            case "rock" -> Terrain.ROCK;
            case "sand" -> Terrain.SAND;
            case "dirt" -> Terrain.DIRT;
            default -> Terrain.GRASS;
        };
        record Sample(double distance,double height) {}
        Map<Point,Sample> cells=new HashMap<>();
        for(int i=0;i<points.size();i++) {
            var p=points.get(max(0,i-1));
            var q=points.get(i);
            int x=p.get("x").asInt(),z=p.get("z").asInt(),y=p.get("y").asInt();
            int dx=q.get("x").asInt()-x,dz=q.get("z").asInt()-z,dy=q.get("y").asInt()-y;
            if(hypot(dx,dz)>1024) throw new IllegalArgumentException("Split long segments");
            for(int u=min(0,dx)-r;u<=max(0,dx)+r;u++) for(int v=min(0,dz)-r;v<=max(0,dz)+r;v++) {
                double t=max(0,min(1,(double)(u*dx+v*dz)/max(1,dx*dx+dz*dz)));
                double dist=hypot(u-dx*t,v-dz*t);
                if(dist>=r) continue;
                var key=new Point(x+u,z+v);
                if(!d.isTilePresent(key.x>>7,key.y>>7) || cells.size()>500000) throw new IllegalArgumentException("Outside terrain or too large");
                var old=cells.get(key);
                if(old==null || old.distance>dist) cells.put(key,new Sample(dist,y+t*dy));
            }
        }
        cells.forEach((p,v)->{
            double k=Atlas.smooth((v.distance-radius)/blend);
            d.setHeightAt(p.x,p.y,(float)(k*d.getHeightAt(p.x,p.y)+(1-k)*v.height));
            if(v.distance<=radius+5) {
                clear(d,p.x,p.y);
                d.setLayerValueAt(Caves.INSTANCE,p.x,p.y,0);
            }
            if(v.distance<=radius) {
                d.setTerrainAt(p.x,p.y,ground);
                if(a.has("biome")) d.setLayerValueAt(Biome.INSTANCE,p.x,p.y,a.get("biome").asInt());
            }
        });
        return Map.of("columns",cells.size());
    }

    /** Synthesize ordinary WorldPainter custom objects in a scratch library. */
    static Object city(Dimension d,Path root,JsonNode a) throws Exception {
        int cx=a.get("x").intValue(),cy=a.get("y").intValue(),n=a.path("blocks").asInt(4);
        int seed=a.path("seed").asInt(817);
        Random random=new Random(seed);
        int side=n*22,x0=cx-side/2,z0=cy-side/2;
        for(int x=x0-2;x<=x0+side+2;x++) for(int z=z0-2;z<=z0+side+2;z++) {
            if(!d.isTilePresent(x>>7,z>>7)) throw new IllegalArgumentException("City grid crosses missing tiles");
        }
        var objects=new ArrayList<WPObject>();
        Path scratch=Files.createTempDirectory(root,"buildings-");
        try {
            for(int i=0;i<5;i++) {
                var scene=new Voxels(scratch,null);
                int height=6+4*(i%3);
                var box=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                        .put("action","HOUSE").put("block",i%2==0?"stone_bricks":"bricks").put("second","spruce_planks")
                        .put("x2",10).put("y2",height+5).put("z2",10).put("name","home"+i);
                scene.run("voxel_apply",box);
                scene.run("blueprint_save",box);
                Path path=scratch.resolve("home"+i+".schem");
                try {
                    var obj=Schem.load(path.toFile());
                    obj.setAttribute(WPObject.ATTRIBUTE_OFFSET,new Point3i(-5,-5,0));
                    objects.add(obj);
                } finally { Files.deleteIfExists(path); }
            }
        } finally { Files.deleteIfExists(scratch); }
        var layer=Atlas.layer("District "+cx+" "+cy,objects);
        Atlas.addLayer(d,layer);
        int count=0;
        for(int i=0;i<n;i++) for(int j=0;j<n;j++) {
            int x=x0+11+i*22,z=z0+11+j*22;
            int grade=d.getIntHeightAt(x,z);
            if(grade<=d.getWaterLevelAt(x,z) || grade+21>=d.getMaxHeight() || random.nextInt(10)==0) continue;
            for(int u=-10;u<=10;u++) for(int v=-10;v<=10;v++) {
                double k=Atlas.smooth((max(abs(u),abs(v))-6)/4.0);
                d.setHeightAt(x+u,z+v,(float)(grade*(1-k)+d.getHeightAt(x+u,z+v)*k));
                clear(d,x+u,z+v);
            }
            d.setLayerValueAt(layer,x,z,15);
            count++;
        }
        for(int i=0;i<=n;i++) for(int j=-2;j<=side+2;j++) for(int k=-2;k<=2;k++) {
            street(d,x0+i*22+k,z0+j);
            street(d,x0+j,z0+i*22+k);
        }
        return Map.of("buildings",count,"lots",n*n,"side",side,"layer",layer.getName());
    }

    static Object farm(Dimension d,Path root,JsonNode a) throws Exception {
        int x=a.get("x").asInt(),z=a.get("z").asInt(),w=a.path("width").asInt(19),depth=a.path("length").asInt(15);
        int x0=x-w/2,z0=z-depth/2;
        for(int i=-10;i<w+10;i++) for(int k=-10;k<depth+10;k++) {
            if(!d.isTilePresent((x0+i)>>7,(z0+k)>>7)) throw new IllegalArgumentException("Farm crosses a missing tile");
        }
        int ground=d.getIntHeightAt(x,z);
        if(ground<=d.getWaterLevelAt(x,z) || ground+2>=d.getMaxHeight()) throw new IllegalArgumentException("Choose dry ground");
        Path scratch=Files.createTempDirectory(root,"field-"),path=scratch.resolve("field.schem");
        Schem obj;
        try {
            var voxels=new Voxels(scratch,null);
            var args=com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("name","field")
                    .put("action","FARM").put("x2",w-1).put("y2",1).put("z2",depth-1).put("seed",x^z);
            voxels.run("voxel_apply",args);
            voxels.run("blueprint_save",args);
            obj=Schem.load(path.toFile());
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(scratch);
        }
        obj.setAttribute(WPObject.ATTRIBUTE_RANDOM_ROTATION,false);
        obj.setAttribute(WPObject.ATTRIBUTE_COLLISION_MODE,WPObject.COLLISION_MODE_NONE);
        obj.setAttribute(WPObject.ATTRIBUTE_OFFSET,new Point3i(-w/2,-depth/2,0));
        var layer=Atlas.layer("Wheat "+x+" "+z,List.of(obj));
        for(int i=-10;i<w+10;i++) for(int k=-10;k<depth+10;k++) {
            int u=x0+i,v=z0+k;
            double mix=Atlas.smooth(max(max(-i,i-w+1),max(-k,k-depth+1))/10.);
            if(mix==0) d.setTerrainAt(u,v,Terrain.GRASS);
            d.setHeightAt(u,v,(float)((1-mix)*ground+mix*d.getHeightAt(u,v)));
            if(mix<.5) clear(d,u,v);
        }
        Atlas.addLayer(d,layer);
        d.setLayerValueAt(layer,x,z,15);
        return Map.of("layer",layer.getName(),"farmlandY",ground+1,"cropY",ground+2);
    }

    private static void clear(Dimension d,int x,int z) {
        d.setLayerValueAt(PineForest.INSTANCE,x,z,0);
        d.setLayerValueAt(DeciduousForest.INSTANCE,x,z,0);
        for(var layer:d.getCustomLayers()) if(layer instanceof Bo2Layer) d.setLayerValueAt(layer,x,z,0);
    }

    private static void street(Dimension d,int x,int z) {
        clear(d,x,z);
        d.setHeightAt(x,z,max(d.getHeightAt(x,z),d.getWaterLevelAt(x,z)+1));
        d.setTerrainAt(x,z,Terrain.GRAVEL);
    }

    static Object audit(Dimension d,JsonNode a) {
        int size=a.path("span").asInt(1000),x0=a.path("x").asInt()-size/2,z0=a.path("y").asInt()-size/2;
        int missing=0,wet=0,steep=0,roads=0,anchors=0,risks=0;
        var layers=d.getCustomLayers().stream().filter(l->l instanceof Bo2Layer).map(l->(Bo2Layer)l).toList();
        var checks=new ArrayList<List<Integer>>();
        BitSet paths=new BitSet(size*size);
        for(int j=0;j<size;j++) for(int i=0;i<size;i++) {
            int x=x0+i,z=z0+j;
            if(!d.isTilePresent(x>>7,z>>7)) {missing++;continue;}
            int h=d.getIntHeightAt(x,z);
            if(h<d.getWaterLevelAt(x,z)) wet++;
            if(i>0 && abs(d.getHeightAt(x-1,z)-h)>3) steep++;
            if(d.getTerrainAt(x,z)==Terrain.GRAVEL) {
                paths.set(j*size+i);
                roads++;
            }
            for(var l:layers) if(d.getLayerValueAt(l,x,z)>0) {
                anchors++;
                var dims=l.getObjectProvider().getAllObjects().get(0).getDimensions();
                int r=max(1,min(dims.x,dims.y)/2);
                if(min(min(d.getHeightAt(x-r,z),d.getHeightAt(x+r,z)),min(d.getHeightAt(x,z-r),d.getHeightAt(x,z+r)))<h-2) {
                    risks++;
                    if(checks.size()<24) checks.add(List.of(x,z));
                }
            }
        }
        int groups=0,largest=0;
        var queue=new ArrayDeque<Integer>();
        for(int first=paths.nextSetBit(0);first>=0;first=paths.nextSetBit(first+1)) {
            groups++;
            int cells=0;
            paths.clear(first);queue.add(first);
            while(!queue.isEmpty()) {
                int p=queue.remove();
                cells++;
                for(int offset:new int[]{1,-1,size,-size}) {
                    int q=p+offset;
                    if(q<0 || q>=size*size || abs(q%size-p%size)>1 || !paths.get(q)) continue;
                    paths.clear(q);queue.add(q);
                }
            }
            largest=max(largest,cells);
        }
        return Map.of("missing",missing,"waterCells",wet,"steepEastEdges",steep,"roadCells",roads,
                "gravelComponents",groups,"largestComponent",largest,"objectAnchors",anchors,
                "possibleUnsupportedObjects",risks,"checkXY",checks);
    }
}
