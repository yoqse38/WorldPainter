package org.pepsoft.worldpainter.studio;

import org.jnbt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.pepsoft.worldpainter.studio.Voxels.*;

/** Block-only Sponge schematic library. Load only trusted local NBT files. */
final class Blueprints {
    private final Path folder;

    Blueprints(Path folder) { this.folder=folder.toAbsolutePath().normalize(); }

    Path folder() { return folder; }

    private Path file(String name) throws IOException {
        if(!name.matches("[a-zA-Z0-9_-]{1,64}") || name.matches("(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]")) {
            throw new IllegalArgumentException("Use 1–64 letters, numbers, hyphens or underscores");
        }
        Files.createDirectories(folder);
        Path path=folder.resolve(name+".schem");
        if(Files.isSymbolicLink(folder) || Files.isSymbolicLink(path)) throw new IOException("Links are not supported");
        return path;
    }

    List<String> list() throws IOException {
        if(!Files.isDirectory(folder)) return List.of();
        try(var files=Files.list(folder)) {
            return files.filter(p->Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
                    .map(p->p.getFileName().toString()).filter(s->s.matches("[a-zA-Z0-9_-]{1,64}\\.schem"))
                    .map(s->s.substring(0,s.length()-6)).sorted().limit(500).toList();
        }
    }

    Object save(String name,P start,int width,int height,int depth,Voxels voxels) throws IOException {
        Path path=file(name);
        Map<String,Tag> tags=new HashMap<>(), palette=new HashMap<>();
        tags.put("Version",new IntTag("Version",2));
        tags.put("DataVersion",new IntTag("DataVersion",3465));
        tags.put("Width",new ShortTag("Width",(short)width));
        tags.put("Height",new ShortTag("Height",(short)height));
        tags.put("Length",new ShortTag("Length",(short)depth));
        tags.put("Offset",new IntArrayTag("Offset",new int[3]));
        ByteArrayOutputStream data=new ByteArrayOutputStream();
        for(int j=0;j<height;j++) for(int k=0;k<depth;k++) for(int i=0;i<width;i++) {
            String s=voxels.get(start.add(i,j,k));
            int id=((IntTag)palette.computeIfAbsent(s,key->new IntTag(key,palette.size()))).getValue();
            while(id>=128) {
                data.write(128 | (id & 127));
                id >>>= 7;
            }
            data.write(id);
        }
        tags.put("Palette",new CompoundTag("Palette",palette));
        tags.put("PaletteMax",new IntTag("PaletteMax",palette.size()));
        tags.put("BlockData",new ByteArrayTag("BlockData",data.toByteArray()));
        for(String key:List.of("BlockEntities","Entities")) tags.put(key,new ListTag<>(key,CompoundTag.class,List.of()));
        Path temp=Files.createTempFile(folder,"blueprint-", ".tmp");
        try {
            try(var out=new NBTOutputStream(new GZIPOutputStream(Files.newOutputStream(temp)))) {
                out.writeTag(new CompoundTag("Schematic",tags));
            }
            Files.move(temp,path);
        } finally {
            Files.deleteIfExists(temp);
        }
        return Map.of("saved",name,"size",List.of(width,height,depth),"palette",palette.size());
    }

    void load(String name,P origin,Map<P,String> out,boolean skip) throws IOException {
        Path path=file(name);
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)>8388608) throw new IOException("Missing or oversized blueprint");
        CompoundTag root;
        try(var input=new GZIPInputStream(Files.newInputStream(path))) {
            byte[] bytes=input.readNBytes(16777217);
            if(bytes.length>16777216) throw new IOException("Oversized blueprint");
            try(var nbt=new NBTInputStream(new ByteArrayInputStream(bytes))) {
                root=(CompoundTag)nbt.readTag();
            }
        }
        if(root.containsTag("Schematic")) root=(CompoundTag)root.getTag("Schematic");
        int version=((IntTag)root.getTag("Version")).getValue();
        if(version<1 || version>3) throw new IOException("Expected Sponge schematic v1–3");
        int width=((ShortTag)root.getTag("Width")).getValue(), height=((ShortTag)root.getTag("Height")).getValue(),
                depth=((ShortTag)root.getTag("Length")).getValue();
        if(width<1 || height<1 || depth<1 || (long)width*height*depth>131072) throw new IOException("Invalid blueprint volume");
        CompoundTag body=version==3?(CompoundTag)root.getTag("Blocks"):root;
        Map<Integer,String> states=new HashMap<>();
        ((CompoundTag)body.getTag("Palette")).getValue().forEach((s,t)->states.put(((IntTag)t).getValue(),state(s)));
        byte[] data=((ByteArrayTag)body.getTag(version==3?"Data":"BlockData")).getValue();
        int pos=0;
        for(int j=0;j<height;j++) for(int k=0;k<depth;k++) for(int i=0;i<width;i++) {
            int id=0,shift=0,b;
            do {
                if(pos>=data.length || shift>28) throw new IOException("Malformed block data");
                b=data[pos++] & 255;
                id|=(b&127)<<shift;
                shift+=7;
            } while(b>=128);
            String s=states.get(id);
            if(s==null) throw new IOException("Missing palette entry");
            if(!skip || !s.equals(AIR)) out.put(origin.add(i,j,k),s);
        }
    }
}
