package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.pepsoft.worldpainter.studio.Voxels.P;

/** Persistent sets of absolute voxel coordinates shared by batch and individual edits. */
final class Selection {
    private static final int LIMIT=131072;

    private static Path file(Path root,String name) throws IOException {
        if(!name.matches("[a-zA-Z0-9_-]{1,48}") || Files.isSymbolicLink(root)) throw new IOException("Invalid selection");
        return root.resolve("mask-"+name+".sel");
    }

    static Set<P> read(Path root,String name) throws IOException {
        var path=file(root,name);
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing selection");
        var result=new HashSet<P>();
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            int count=in.readInt();
            if(count<0 || count>LIMIT) throw new IOException("Invalid selection size");
            for(int i=0;i<count;i++) result.add(new P(in.readShort(),in.readShort(),in.readShort()));
        }
        return result;
    }

    private static void add(Set<P> cells,P p) {
        if(Math.abs(p.x())>4096 || Math.abs(p.y())>4096 || Math.abs(p.z())>4096) throw new IllegalArgumentException("Selection outside workspace");
        cells.add(p);
        if(cells.size()>LIMIT) throw new IllegalArgumentException("Selection exceeds 131072 cells");
    }

    static Object save(Path root,JsonNode args) throws IOException {
        Files.createDirectories(root);
        var path=file(root,args.get("name").asText());
        Set<P> cells=args.has("source")?read(root,args.get("source").asText()):new HashSet<>();
        Set<P> stroke=new HashSet<>();
        int radius=args.path("radius").asInt();
        P previous=null;
        long work=0;
        for(JsonNode point:args.path("points")) {
            P end=new P(point.get("x").asInt(),point.get("y").asInt(),point.get("z").asInt());
            if(previous==null) previous=end;
            int dx=end.x()-previous.x(),dy=end.y()-previous.y(),dz=end.z()-previous.z();
            int steps=Math.max(1,Math.max(Math.abs(dx),Math.max(Math.abs(dy),Math.abs(dz))));
            work+=(steps+1)*(long)Math.pow(radius*2+1,3);
            if(work>8000000) throw new IllegalArgumentException("Reduce stroke size");
            for(int j=0;j<=steps;j++) {
                double t=(double)j/steps;
                P p=previous.add((int)Math.round(dx*t),(int)Math.round(dy*t),(int)Math.round(dz*t));
                for(int u=-radius;u<=radius;u++) for(int v=-radius;v<=radius;v++) for(int w=-radius;w<=radius;w++) {
                    if(u*u+v*v+w*w<=radius*radius) add(stroke,p.add(u,v,w));
                }
            }
            previous=end;
        }
        if(args.has("other")) for(P p:read(root,args.get("other").asText())) add(stroke,p);
        switch(args.path("mode").asText("ADD")) {
            case "REMOVE" -> cells.removeAll(stroke);
            case "INTERSECT" -> cells.retainAll(stroke);
            case "GROW","SHRINK" -> {
                boolean grow=args.get("mode").asText().equals("GROW");
                var before=Set.copyOf(cells);
                for(var p:before) for(int[] d:BlockModels.dirs) {
                    P q=p.add(d[0],d[1],d[2]);
                    if(grow) add(cells,q);
                    else if(!before.contains(q)) cells.remove(p);
                }
            }
            default -> { for(P p:stroke) add(cells,p); }
        }
        try(var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)))) {
            out.writeInt(cells.size());
            for(P p:cells) {out.writeShort(p.x());out.writeShort(p.y());out.writeShort(p.z());}
        }
        return Map.of("name",args.get("name").asText(),"cells",cells.size());
    }
}
