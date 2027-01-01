package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import org.pepsoft.worldpainter.*;
import org.pepsoft.worldpainter.layers.*;
import org.pepsoft.worldpainter.layers.bo2.Bo2ObjectTube;
import org.pepsoft.worldpainter.layers.bo2.Schem;
import org.pepsoft.worldpainter.objects.WPObject;
import org.pepsoft.worldpainter.exporting.JavaWorldExporter;

import java.awt.Color;
import java.awt.Point;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.zip.ZipFile;

import static java.lang.Math.*;
import static org.pepsoft.worldpainter.Dimension.Anchor.NORMAL_DETAIL;

/** Deterministic terrain recipes. Generate tiles independently, then join in coordinate order. */
final class Atlas {
    final int size,seed,sea,peaks,erosion;
    final boolean rivers,biomes,forest,caves,roads,buildings;
    final String style;
    final Path root;
    final Consumer<String> progress;
    final List<String> used=new ArrayList<>();
    final List<String> skipped=new ArrayList<>();
    private Bo2Layer trees,houses,ruins,redwoods,details;
    final AtomicInteger reused=new AtomicInteger();
    private final Path cache;

    Atlas(JsonNode a,Path root,Consumer<String> progress) {
        this.root=root;
        this.progress=progress;
        size=a.path("size").asInt(1000);
        seed=a.path("seed").asInt(817);
        sea=a.path("sea").asInt(62);
        style=a.path("style").asText("ISLAND");
        peaks=a.path("mountains").asInt(116);
        erosion=a.path("erosion").asInt(2);
        rivers=a.path("rivers").asBoolean(true);
        forest=a.path("forest").asBoolean(true);
        biomes=a.path("biomes").asBoolean(true);
        caves=a.path("caves").asBoolean(true);
        roads=a.path("roads").asBoolean(true);
        buildings=a.path("settlements").asBoolean(true);
        cache=a.path("diskCache").asBoolean(true)?root.resolve("terrain-cache").resolve(
                "v2-"+style+"-"+size+"-"+seed+"-"+sea+"-"+peaks+"-"+erosion+"-"+rivers+"-"+roads):null;
        if(a.path("assets").asBoolean(false)) {
            if(forest) {
                trees=pack("Moss grove","Mossy Trees/",12);
                redwoods=pack("Highland redwoods","redwood forest/",8);
            }
            if(buildings) {
                houses=pack("Hamlets","Medieval No Interior/",10);
                ruins=pack("Old stones","Ruins/",6);
                details=pack("Wayside","wsp_medieval",15);
            }
        }
    }

    private Bo2Layer pack(String title,String match,int limit) {
        List<WPObject> objects=new ArrayList<>();
        String pack=match.startsWith("wsp_")?"World Edit Essential Pack.zip":
                match.startsWith("redwood")?"Ultimate WP starter pack.zip":"Worldpainter Aesthetic Build Pack.zip";
        Path zip=root.resolve("assets").resolve(pack);
        try(var archive=new ZipFile(zip.toFile())) {
            for(var e:Collections.list(archive.entries())) {
                if(!e.getName().contains(match) || !e.getName().endsWith(".schem") || e.getSize()>1000000) continue;
                try(var input=archive.getInputStream(e)) {
                    var obj=Schem.load(input,title+objects.size());
                    var d=obj.getDimensions();
                    if(d.x>32 || d.y>32 || d.z>60 || obj.getEntities()!=null && !obj.getEntities().isEmpty()
                            || obj.getTileEntities()!=null && !obj.getTileEntities().isEmpty()) continue;
                    if(title.equals("Hamlets") || title.equals("Old stones")) {
                        obj.setAttribute(WPObject.ATTRIBUTE_COLLISION_MODE,WPObject.COLLISION_MODE_NONE);
                        obj.setAttribute(WPObject.ATTRIBUTE_EXTEND_FOUNDATION,true);
                    }
                    objects.add(obj);
                    used.add(e.getName());
                    if(objects.size()==limit) break;
                } catch(Exception ex) { skipped.add(e.getName()+" "+ex); }
            }
        } catch(IOException ex) { skipped.add(ex.toString()); }
        if(objects.isEmpty()) return null;
        return layer(title,objects);
    }

    static Bo2Layer layer(String name,List<WPObject> objects) {
        var layer=new Bo2Layer(new Bo2ObjectTube(name,objects),name,new Color(0x579767));
        layer.setDensity(1);
        return layer;
    }

    static void addLayer(Dimension d, Bo2Layer layer) {
        var layers=new ArrayList<>(d.getCustomLayers());
        layers.add(layer);
        d.setCustomLayers(layers);
    }

    static void border(World2 world,int size) {
        world.getBorderSettings().setSize(size);
        world.getBorderSettings().setSizeLerpTarget(size);
        world.getBorderSettings().setCentreX(0);
        world.getBorderSettings().setCentreY(0);
    }

    World2 generate(World2 previous) throws Exception {
        int half=(size+255)/256, count=4*half*half;
        if(count*16384L*18>Runtime.getRuntime().maxMemory()*.65) {
            throw new IllegalArgumentException("Insufficient JVM heap for this many tiles. Increase -Xmx or reduce size.");
        }
        if(cache!=null) {
            if(Files.isSymbolicLink(cache.getParent()) || Files.isSymbolicLink(cache)) throw new IOException("Cache links are not supported");
            Files.createDirectories(cache);
        }
        var factory=TileFactoryFactory.createFlatTileFactory(seed,Terrain.GRASS,-64,320,sea+4,sea,false,false);
        var world=previous==null?new World2(DefaultPlugin.JAVA_ANVIL_1_19,seed,factory):previous;
        if(previous==null) {
            world.setName("Atlas "+seed);
            world.setCreateGoodiesChest(false);
            world.setAllowCheats(true);
        }
        var d=world.getDimension(NORMAL_DETAIL);
        var old=previous==null?null:previous.getDimension(NORMAL_DETAIL);
        List<Tile> additions=new ArrayList<>();
        var done=new AtomicInteger();
        var pool=new ForkJoinPool(min(6,Runtime.getRuntime().availableProcessors()));
        try {
            for(int row=-half;row<half;row++) {
                int ty=row;
                Tile[] tiles=pool.submit(()->IntStream.range(-half,half).parallel().mapToObj(tx->{
                    Tile tile=old!=null && old.isTilePresent(tx,ty)?null:tile(tx,ty);
                    progress.accept("Terrain tiles "+done.incrementAndGet()+"/"+count);
                    return tile;
                }).toArray(Tile[]::new)).get();
                for(Tile t:tiles) if(t!=null) additions.add(t);
            }
        } finally { pool.shutdown(); }
        for(Tile t:additions) d.addTile(t);
        border(world,size);
        for(var layer:new Bo2Layer[]{trees,houses,ruins,redwoods,details}) if(layer!=null) addLayer(d,layer);
        if(buildings && old==null) settlements(d,old);
        world.setSpawnPoint(old==null?new Point(0,0):previous.getSpawnPoint());
        return world;
    }

    private double hash(int x,int z) {
        int h=x*73856093 ^ z*19349663 ^ seed*83492791;
        h=(h^(h>>>16))*0x7feb352d;
        h=(h^(h>>>15))*0x846ca68b;
        return (h^(h>>>16))/2147483648.0;
    }

    static double smooth(double x) {
        x=max(0,min(1,x));
        return x*x*(3-2*x);
    }

    private double noise(double x,double z,double scale) {
        x/=scale;z/=scale;
        int i=(int)floor(x), j=(int)floor(z);
        double a=smooth(x-i), b=smooth(z-j);
        return (1-b)*((1-a)*hash(i,j)+a*hash(i+1,j))+b*((1-a)*hash(i,j+1)+a*hash(i+1,j+1));
    }

    private double river(double z) {
        return size*(.165+.042*sin(z*14/size)+.017*cos(z*41/size));
    }

    private double road(double x) { return size*.045*sin(x*17/size); }

    private double elevation(int x,int z) {
        if(style.equals("FLAT")) return sea+5;
        double u=x/(double)size,v=z/(double)size;
        double n=noise(x,z,117),m=noise(x,z,41),f=noise(x,z,13);
        double coast=hypot(u,v)+.061*n+.024*m+.009*f;
        double land=style.equals("ISLAND") ? 1-smooth((coast-.31)/.19) : 1;
        double ridge=1-abs(noise(x+41*m,z+32*n,88));
        double belt=exp(-pow((v+.19+.058*sin(u*13)+.044*m)/.115,2));
        double h=sea-25+land*(45+13*n+6*m+2*f+noise(x,z,5)
                +peaks*belt*(.26+.74*ridge*ridge)*(.8+.18*m+.08*f));
        if(rivers && v>-.27) {
            double k=smooth((abs(x-river(z))-max(4,size*.009))/max(18,size*.042));
            h+=min(0,sea-5-h)*(1-k)*smooth((v+.27)/.11);
        }

        double centre=smooth((hypot(x,z)-14)/45);
        h=(sea+14)*(1-centre)+h*centre;
        if(roads && abs(u)<.29) {
            double mix=smooth((abs(z-road(x))-3)/24);
            double grade=sea+14+4*sin(u*13);
            h+=(grade-h)*(1-mix)*smooth((.29-abs(u))/.035);
        }
        return max(-58,min(305,h));
    }

    private float[] heights(int tx,int ty) {
        Path path=cache==null?null:cache.resolve(tx+"_"+ty+".grid");
        if(path!=null && Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) {
            try(var input=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
                float[] grid=new float[16384];
                for(int i=0;i<grid.length;i++) {
                    float value=input.readFloat();
                    if(!Float.isFinite(value) || value < -58 || value > 305) throw new IOException("Invalid height");
                    grid[i]=value;
                }
                reused.incrementAndGet();
                return grid;
            } catch(IOException ignored) {
                // Ignore incomplete cache entries. Never read Java objects from the cache.
            }
        }
        int side=128+2*erosion;
        float[] field=new float[side*side],next=new float[field.length];
        for(int j=0;j<side;j++) for(int i=0;i<side;i++) {
            field[i+j*side]=(float)elevation(tx*128+i-erosion,ty*128+j-erosion);
        }
        // Thermal relaxation with a halo so tile boundaries have identical neighbours.
        for(int pass=1;pass<=erosion;pass++) {
            for(int j=pass;j<side-pass;j++) for(int i=pass;i<side-pass;i++) {
                int p=i+j*side;
                float h=field[p];
                next[p]=h+.16f*(flux(field[p-1]-h)+flux(field[p+1]-h)+flux(field[p-side]-h)+flux(field[p+side]-h));
            }
            float[] swap=field;field=next;next=swap;
        }
        float[] grid=new float[16384];
        for(int j=0;j<128;j++) System.arraycopy(field,erosion+(j+erosion)*side,grid,j*128,128);
        if(path!=null && !Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {
            try {
                Path temp=Files.createTempFile(cache,"grid-",".tmp");
                try {
                    try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                        for(float value:grid) out.writeFloat(value);
                    }
                    Files.move(temp,path);
                } finally { Files.deleteIfExists(temp); }
            } catch(FileAlreadyExistsException ignored) {
                // Another generation completed this tile first.
            } catch(IOException ex) { throw new UncheckedIOException(ex); }
        }
        return grid;
    }

    private Tile tile(int tx,int ty) {
        Tile t=new Tile(tx,ty,-64,320);
        float[] grid=heights(tx,ty);
        for(int j=0;j<128;j++) for(int i=0;i<128;i++) {
            int x=tx*128+i,z=ty*128+j;
            float h=grid[i+j*128];
            boolean path=roads && abs(x)<size*.26 && abs(z-road(x))<=2.5;
            double moisture=noise(x+700,z-500,76);
            boolean snow=h>sea+74+moisture*12;
            boolean desert=biomes && z>size*.12 && moisture<-.18;
            Terrain ground=path?Terrain.GRAVEL:snow?Terrain.DEEP_SNOW:h>sea+46?Terrain.ROCK:
                    h<=sea+2 || desert?Terrain.SAND:Terrain.GRASS;
            t.setHeight(i,j,h);
            t.setWaterLevel(i,j,sea);
            t.setTerrain(i,j,ground);
            if(biomes) t.setLayerValue(Biome.INSTANCE,i,j,h<sea?0:snow?12:desert?2:h>sea+46?3:moisture>.28?4:1);
            if(caves && h>sea+10) t.setLayerValue(Caves.INSTANCE,i,j,4);
            if(forest && ground==Terrain.GRASS && moisture>-.08 && hypot(x,z)>16 && (!roads || abs(z-road(x))>10)) {
                if(redwoods!=null && z<0 && hash(x,z)<-.996) t.setLayerValue(redwoods,i,j,15);
                else if(trees!=null && hash(x,z)>.993) t.setLayerValue(trees,i,j,15);
                else if(moisture>.22) t.setLayerValue(z<0?PineForest.INSTANCE:DeciduousForest.INSTANCE,i,j,3);
            }
        }
        return t;
    }

    private static float flux(float delta) { return copySign(max(0,abs(delta)-.75f),delta); }

    private void settlements(Dimension d,Dimension old) {
        for(int n=-1;n<=1;n++) {
            int cx=n*size/4,cz=(int)round(road(cx));
            for(int sign:new int[]{-1,1}) {
                int z=cz+sign*23;
                var layer=sign<0?houses:ruins;
                if(layer==null || old!=null && old.isTilePresent(cx>>7,z>>7)) continue;
                float grade=max(sea+4,d.getHeightAt(cx,cz));
                for(int a=-32;a<=32;a++) for(int b=-32;b<=32;b++) {
                    int x=cx+a,y=z+b;
                    double k=smooth((max(abs(a),abs(b))-14)/18.0);
                    d.setHeightAt(x,y,(float)(grade*(1-k)+k*d.getHeightAt(x,y)));
                    if(k==0) d.setTerrainAt(x,y,Terrain.GRASS);
                    if(trees!=null) d.setLayerValueAt(trees,x,y,0);
                    if(redwoods!=null) d.setLayerValueAt(redwoods,x,y,0);
                    d.setLayerValueAt(PineForest.INSTANCE,x,y,0);
                    d.setLayerValueAt(DeciduousForest.INSTANCE,x,y,0);
                }
                d.setLayerValueAt(layer,cx,z,15);
                if(details!=null) d.setLayerValueAt(details,cx+13,cz+sign*7,15);
            }
        }
    }

    static Path output(Path root,String name,String suffix) throws IOException {
        if(!name.matches("[A-Za-z0-9_-]{1,48}") || name.matches("(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) {
            throw new IllegalArgumentException("Use a simple output name");
        }
        Path p=root.resolve(name+suffix);
        if(Files.exists(p,LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(p.toString());
        return p;
    }

    static Object export(World2 world,Path root,String name,JsonNode options,Voxels overlay) throws Exception {
        Path dest=output(root,name,"");
        for(int i=0;i<Terrain.CUSTOM_TERRAIN_COUNT;i++) Terrain.setCustomMaterial(i,world.getMixedMaterial(i));
        Path staging=Files.createTempDirectory(root,"export-");
        new JavaWorldExporter(world,null).export(staging.toFile(),name,null,null);
        Path folder=staging.resolve(name);
        if(!Files.isRegularFile(folder.resolve("level.dat"))) throw new IOException("Missing level.dat");
        var stats=VolumePass.finish(folder,world,options,overlay);
        Files.move(folder,dest);
        Files.delete(staging);
        return Map.of("volume",stats,"folder",dest.toString(),"border",world.getBorderSettings().getSize(),"platform",world.getPlatform().displayName);
    }
}
