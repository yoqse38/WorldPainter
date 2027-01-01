package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static java.lang.Math.*;

/** Sparse block workspace in Minecraft XYZ coordinates (Y up). */
public final class Voxels {
    public enum Action { FARM, HOUSE, BRIDGE, BOX, SHELL, WALLS, ELLIPSOID, CYLINDER, CONE, LINE, FLOOD, ERASE,
        DOME, TUBE, ROCK, WELD, MELT, SHATTER, BLEND, FLUID, SURFACE, HOLLOW,
        CLONE, MOVE, STACK, ROTATE, MIRROR, EXTRUDE, SMOOTH, NOISE, GRADIENT, TERRAIN, PASTE, TWIST, SHEAR, BEND, TAPER }
    public record P(int x, int y, int z) {
        P add(int i, int j, int k) { return new P(x+i, y+j, z+k); }
    }
    record Change(Map<P,String> old, Map<P,String> next) {}
    public static final String AIR = "minecraft:air";
    final Map<P,String> blocks = new HashMap<>();
    private final Deque<Change> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private final Blueprints library;
    private org.pepsoft.worldpainter.Dimension terrain;
    void setTerrain(org.pepsoft.worldpainter.Dimension terrain) { this.terrain=terrain; }

    public Voxels(Path folder, org.pepsoft.worldpainter.Dimension terrain) {
        library = new Blueprints(folder);
        this.terrain = terrain;
    }

    static String state(String text) {
        if (text.length() > 256 || !text.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+(?:\\[[a-z0-9_]+=[a-z0-9_-]+(?:,[a-z0-9_]+=[a-z0-9_-]+)*\\])?")) {
            throw new IllegalArgumentException("Expected a block ID with optional [key=value,...]");
        }
        return text.contains(":") ? text : "minecraft:" + text;
    }

    private static int n(JsonNode a, String key, int fallback) {
        if (!a.has(key)) return fallback;
        var v = a.get(key);
        if (!v.isIntegralNumber() || !v.canConvertToInt() || abs(v.longValue()) > 4096) {
            throw new IllegalArgumentException("Invalid coordinate " + key);
        }
        return v.intValue();
    }

    public String get(P p) { return blocks.getOrDefault(p,AIR); }

    private void write(Map<P,String> patch) {
        patch.forEach((p,s) -> {
            if (s.equals(AIR)) blocks.remove(p);
            else blocks.put(p,s);
        });
    }

    /** Evaluate a bounded list of operations on a scratch copy and commit only its final diff. */
    Object batch(JsonNode steps, boolean preview) throws IOException {
        var scratch=new Voxels(library.folder(),terrain);
        scratch.blocks.putAll(blocks);
        for(JsonNode step:steps) {
            scratch.run("voxel_apply",step);
            scratch.undo.clear();
        }
        Map<P,String> diff=new HashMap<>();
        for(P p:blocks.keySet()) if(!scratch.blocks.containsKey(p)) diff.put(p,AIR);
        scratch.blocks.forEach((p,s)->{ if(!get(p).equals(s)) diff.put(p,s); });
        return commit(diff,!preview);
    }

    public Object run(String tool, JsonNode a) throws IOException {
        if (tool.equals("voxel_selection")) return Selection.save(library.folder(),a);
        if (tool.equals("blueprint_list")) return library.list();
        if (tool.equals("voxel_undo") || tool.equals("voxel_redo")) {
            boolean back = tool.equals("voxel_undo");
            Change c = (back ? undo : redo).removeLast();
            write(back ? c.old : c.next);
            (back ? redo : undo).addLast(c);
            return Map.of("changed",c.old.size(),"total",blocks.size());
        }
        int x=n(a,"x",0), y=n(a,"y",0), z=n(a,"z",0);
        int u=n(a,"x2",x), v=n(a,"y2",y), w=n(a,"z2",z);
        P start = new P(x,y,z);
        if (tool.equals("voxel_sample")) return Map.of("state",get(start),"total",blocks.size());
        int X=min(x,u), Y=min(y,v), Z=min(z,w);
        int width=abs(u-x)+1, height=abs(v-y)+1, depth=abs(w-z)+1;
        long volume=(long)width*height*depth;
        if (volume>131072) throw new IllegalArgumentException("Selection exceeds 131072 blocks");
        String name=a.path("name").asText("");
        if (tool.equals("blueprint_save")) {
            return library.save(name,new P(X,Y,Z),width,height,depth,this);
        }
        if (tool.equals("voxel_scan")) {
            Map<String,Integer> counts = new TreeMap<>();
            List<Object> examples = new ArrayList<>();
            for (int i=X;i<X+width;i++) for (int j=Y;j<Y+height;j++) for (int k=Z;k<Z+depth;k++) {
                P p=new P(i,j,k);
                String s=get(p);
                counts.merge(s,1,Integer::sum);
                if (!s.equals(AIR) && examples.size()<128) examples.add(Map.of("at",p,"state",s));
            }
            return Map.of("counts",counts,"sample",examples);
        }
        Action action=Action.valueOf(a.path("action").asText());
        int dx=n(a,"dx",0), dy=n(a,"dy",0), dz=n(a,"dz",0);
        int copies=n(a,"copies",1);
        if (copies<1 || copies>32 || volume*copies>262144) throw new IllegalArgumentException("Reduce copies or volume");
        String block=state(a.path("block").asText("stone"));
        String second=state(a.path("second").asText("grass_block"));
        String mask=a.has("mask") ? state(a.get("mask").asText()) : null;
        boolean skip=a.path("skipAir").asBoolean(true);
        Map<P,String> out=new LinkedHashMap<>();
        Random rng=new Random(a.path("seed").asLong());
        if (action==Action.PASTE) {
            library.load(name,start,out,skip);
        } else if (action==Action.LINE) {
            int steps=max(1,max(width,max(height,depth))-1);
            for(int i=0;i<=steps;i++) {
                double t=(double)i/steps;
                out.put(start.add((int)round((u-x)*t),(int)round((v-y)*t),(int)round((w-z)*t)),block);
            }
        } else if (action==Action.FLOOD) {
            var queue=new ArrayDeque<P>();
            queue.add(start);
            while(!queue.isEmpty()) {
                P p=queue.removeFirst();
                if (p.x<X || p.y<Y || p.z<Z || p.x>=X+width || p.y>=Y+height || p.z>=Z+depth
                        || out.containsKey(p) || !get(p).equals(get(start))) continue;
                out.put(p,block);
                for(int sign:new int[]{-1,1}) {
                    queue.add(p.add(sign,0,0)); queue.add(p.add(0,sign,0)); queue.add(p.add(0,0,sign));
                }
            }
        } else {
            for(int j=0;j<height;j++) for(int k=0;k<depth;k++) for(int i=0;i<width;i++) {
                P p=new P(X+i,Y+j,Z+k);
                String old=get(p);
                double r=pow((2*i+1.0-width)/width,2)+pow((2*k+1.0-depth)/depth,2);
                boolean edge=i==0 || k==0 || i==width-1 || k==depth-1;
                switch(action) {
                    case TWIST, SHEAR, BEND, TAPER -> {
                        // Inverse sampling avoids holes on expanded edges. The box is also the clipping volume.
                        double t=j/(double)max(1,height-1),cx=(width-1)*.5,cz=(depth-1)*.5;
                        double fx=i-cx,fz=k-cz;
                        if(action==Action.TWIST) {
                            double angle=toRadians(dx)*t;
                            fx=(i-cx)*cos(angle)+(k-cz)*sin(angle);
                            fz=(k-cz)*cos(angle)-(i-cx)*sin(angle);
                        } else if(action==Action.TAPER) {
                            double scale=1-t*(1-max(1,a.path("density").asInt(50))*.01);
                            fx/=scale; fz/=scale;
                        } else {
                            double shift=action==Action.BEND?t*t:t;
                            fx-=shift*dx; fz-=shift*dz;
                        }
                        int sx=(int)round(cx+fx),sz=(int)round(cz+fz);
                        out.put(p,sx<0 || sx>=width || sz<0 || sz>=depth?AIR:get(new P(X+sx,Y+j,Z+sz)));
                    }
                    case FARM -> {
                        if(width<5 || depth<5 || height<2) throw new IllegalArgumentException("Farm needs at least 5 by 2 by 5");
                        int channels=(width+6)/9;
                        int lane=(i-1)*channels/(width-2);
                        boolean ditch=i==1+(2*lane+1)*(width-2)/(2*channels);
                        if(j==0) out.put(p,edge?"minecraft:oak_planks":ditch?"minecraft:water[level=0]":"minecraft:farmland[moisture=7]");
                        if(j==1) out.put(p,edge || ditch?AIR:"minecraft:wheat[age="+(5+rng.nextInt(3))+"]");
                    }
                    case HOUSE -> {
                        if(width<5 || depth<5 || height<7) throw new IllegalArgumentException("House needs at least 5 by 7 by 5");
                        int eaves=height-1-min(width/2,height/3);
                        int roof=eaves+min(min(i,width-1-i),height-1-eaves);
                        boolean corner=(i==0 || i==width-1) && (k==0 || k==depth-1);
                        String s=AIR;
                        if(j==0) s=block;
                        else if(j==roof || j<roof && j>=eaves && edge) s=second;
                        else if(j<eaves) {
                            if(corner) s="minecraft:spruce_log";
                            else if(edge) {
                                s=j%4==2 && (i+k)%3==1?"minecraft:glass":block;
                                if(k==0 && i==width/2 && j<=2) s=AIR;
                            } else if(j%4==0 && i!=1) s=second;
                            else if(i==1 && k==depth-2) s="minecraft:ladder[facing=east]";
                        }
                        out.put(p,s);
                    }
                    case BRIDGE -> {
                        double t=i/(double)max(1,width-1);
                        int deck=(int)round(max(0,height-3)*4*t*(1-t));
                        if(j==deck) out.put(p,block);
                        else if(j<deck && i%8==0 && (k==0 || k==depth-1)) out.put(p,block);
                        else if(j==deck+1 && (k==0 || k==depth-1)) out.put(p,second);
                    }
                    case DOME -> { if(r+pow((j+.5)/height,2)<=1) out.put(p,block); }
                    case TUBE -> {
                        double inner=pow((2*i+1.0-width)/max(1,width-2),2)+pow((2*k+1.0-depth)/max(1,depth-2),2);
                        if(r<=1 && (inner>1 || min(width,depth)<=2)) out.put(p,block);
                    }
                    case ROCK -> {
                        double distance=r+pow((2*j+1.0-height)/height,2);
                        if(distance<=.72+.42*rng.nextDouble()) out.put(p,block);
                    }
                    case FLUID -> {
                        if(old.equals(AIR) && r+pow((2*j+1.0-height)/height,2)<=1) out.put(p,"minecraft:water");
                    }
                    case SHATTER -> {
                        if(!old.equals(AIR) && rng.nextInt(100)<a.path("density").asInt(50)) out.put(p,AIR);
                    }
                    case SURFACE,HOLLOW,WELD,MELT,BLEND -> {
                        var adjacent=List.of(get(p.add(-1,0,0)),get(p.add(1,0,0)),get(p.add(0,-1,0)),
                                get(p.add(0,1,0)),get(p.add(0,0,-1)),get(p.add(0,0,1)));
                        int air=Collections.frequency(adjacent,AIR);
                        if(action==Action.WELD && old.equals(AIR)) {
                            for(int side=0;side<6;side+=2) {
                                if(!adjacent.get(side).equals(AIR) && !adjacent.get(side+1).equals(AIR)) out.put(p,block);
                            }
                        } else if(!old.equals(AIR)) {
                            if(action==Action.SURFACE && air>0) out.put(p,block);
                            if(action==Action.HOLLOW && air==0) out.put(p,AIR);
                            if(action==Action.MELT && air>=3) out.put(p,AIR);
                            if(action==Action.BLEND) {
                                String best=old;
                                for(String candidate:adjacent) {
                                    if(!candidate.equals(AIR) && Collections.frequency(adjacent,candidate)>Collections.frequency(adjacent,best)) best=candidate;
                                }
                                out.put(p,best);
                            }
                        }
                    }
                    case BOX -> out.put(p,block);
                    case ERASE -> out.put(p,AIR);
                    case SHELL -> { if(edge || j==0 || j==height-1) out.put(p,block); }
                    case WALLS -> { if(edge) out.put(p,block); }
                    case ELLIPSOID -> { if(r+pow((2*j+1.0-height)/height,2)<=1) out.put(p,block); }
                    case CYLINDER -> { if(r<=1) out.put(p,block); }
                    case CONE -> { if(r<=pow(1.0-(double)j/height,2)) out.put(p,block); }
                    case NOISE -> { if(rng.nextDouble()<a.path("density").asInt(50)/100.0) out.put(p,block); }
                    case GRADIENT -> out.put(p,rng.nextDouble()<j/(double)max(1,height-1)?second:block);
                    case TERRAIN -> {
                        if (terrain==null || !terrain.isTilePresent(p.x>>7,p.z>>7)) throw new IllegalArgumentException("No surface tile");
                        int h=terrain.getIntHeightAt(p.x,p.z);
                        out.put(p,p.y>h ? AIR : p.y==h ? second : block);
                    }
                    case SMOOTH -> {
                        int filled=0;
                        for(int s:new int[]{-1,1}) {
                            if(!get(p.add(s,0,0)).equals(AIR)) filled++;
                            if(!get(p.add(0,s,0)).equals(AIR)) filled++;
                            if(!get(p.add(0,0,s)).equals(AIR)) filled++;
                        }
                        if(filled<=1) out.put(p,AIR);
                        if(filled>=5 && old.equals(AIR)) out.put(p,block);
                    }
                    case CLONE, MOVE, STACK, EXTRUDE, ROTATE, MIRROR -> {
                        if(skip && old.equals(AIR)) continue;
                        int repeat=(action==Action.STACK || action==Action.EXTRUDE)?copies:1;
                        for(int m=1;m<=repeat;m++) {
                            P dest=switch(action) {
                                case ROTATE -> new P(X+depth-1-k,Y+j,Z+i);
                                case MIRROR -> new P(X+width-1-i,Y+j,Z+k);
                                default -> p;
                            };
                            out.put(dest.add(dx*m,dy*m,dz*m),orient(old,action));
                        }
                    }
                }
            }
            if(action==Action.MOVE || action==Action.ROTATE || action==Action.MIRROR) {
                for(P p:blocks.keySet()) {
                    if(p.x>=X && p.y>=Y && p.z>=Z && p.x<X+width && p.y<Y+height && p.z<Z+depth) out.putIfAbsent(p,AIR);
                }
            }
        }
        if((mask!=null || a.has("selection")) && (action==Action.MOVE || action==Action.ROTATE || action==Action.MIRROR)) {
            throw new IllegalArgumentException("Destination masks cannot be used with destructive transforms");
        }
        String symmetry=a.path("symmetry").asText("NONE");
        if(!symmetry.equals("NONE")) {
            var reflected=new HashMap<P,String>();
            out.forEach((p,s)->reflected.put(symmetry.equals("X") ? new P(2*x-p.x,p.y,p.z)
                    : new P(p.x,p.y,2*z-p.z),orient(s,Action.MIRROR,symmetry.equals("Z"))));
            reflected.forEach(out::putIfAbsent);
        }
        switch(a.path("combine").asText("REPLACE")) {
            case "UNION" -> out.entrySet().removeIf(e->e.getValue().equals(AIR) || blocks.containsKey(e.getKey()));
            case "SUBTRACT" -> {
                out.values().removeIf(AIR::equals);
                out.replaceAll((p,s)->AIR);
            }
            case "INTERSECT" -> {
                Map<P,String> shape=new HashMap<>(out);
                out.clear();
                for(P p:blocks.keySet()) {
                    if(p.x>=X && p.y>=Y && p.z>=Z && p.x<X+width && p.y<Y+height && p.z<Z+depth
                            && shape.getOrDefault(p,AIR).equals(AIR)) out.put(p,AIR);
                }
            }
        }
        if(a.has("selection")) {
            var selected=Selection.read(library.folder(),a.get("selection").asText());
            out.keySet().retainAll(selected);
        }
        out.entrySet().removeIf(e->get(e.getKey()).equals(e.getValue()) || mask!=null && !get(e.getKey()).equals(mask));
        return validateAndCommit(out,tool.equals("voxel_apply"));
    }

    Object importCells(Map<P,String> cells) {
        return validateAndCommit(cells,true);
    }

    private Object validateAndCommit(Map<P,String> out,boolean apply) {
        // Validate the result, including a paste or move that contains both soil and crops.
        for(P p:new ArrayList<>(out.keySet())) {
            if(crop(out.get(p))) {
                P below=p.add(0,-1,0);
                if(!soil(out.getOrDefault(below,get(below)))) throw new IllegalArgumentException("Wheat requires farmland directly below "+p);
            }
            P above=p.add(0,1,0);
            if(!soil(out.get(p)) && crop(get(above)) && !out.containsKey(above)) out.put(above,AIR);
        }
        return commit(out,apply);
    }

    static boolean crop(String state) { return state.equals("minecraft:wheat") || state.startsWith("minecraft:wheat["); }
    static boolean soil(String state) { return state.equals("minecraft:farmland") || state.startsWith("minecraft:farmland["); }

    private Object commit(Map<P,String> out, boolean apply) {
        Map<P,String> before=new HashMap<>();
        int size=blocks.size();
        for(P p:out.keySet()) {
            if(max(abs(p.x),max(abs(p.y),abs(p.z)))>4096) throw new IllegalArgumentException("Destination outside ±4096");
            before.put(p,get(p));
            if(!blocks.containsKey(p)) size++;
            if(out.get(p).equals(AIR)) size--;
        }
        if(size>262144) throw new IllegalArgumentException("Workspace exceeds 262144 solid blocks");
        if(apply && !out.isEmpty()) {
            write(out);
            redo.clear();
            undo.addLast(new Change(before,out));
            while(undo.size()>32 || undo.stream().mapToInt(c->c.old.size()).sum()>524288) undo.removeFirst();
        }
        return Map.of("changed",out.size(),"resultSize",size,"examples",out.keySet().stream().limit(8)
                .map(p->Map.of("at",p,"before",before.get(p),"after",out.get(p))).toList());
    }

    private static String orient(String s,Action action) { return orient(s,action,false); }

    private static String orient(String s,Action action,boolean z) {
        if(!s.contains("[") || action!=Action.ROTATE && action!=Action.MIRROR) return s;
        String[] compass={"north","east","south","west"};
        for(int i=0;i<4;i++) {
            int target=action==Action.ROTATE ? (i+1)%4 : (z?6-i:4-i)%4;
            if(s.contains("facing="+compass[i])) return s.replace("facing="+compass[i],"facing="+compass[target]);
        }
        if(action==Action.ROTATE) return s.contains("axis=x") ? s.replace("axis=x","axis=z") : s.replace("axis=z","axis=x");
        return s;
    }
}
