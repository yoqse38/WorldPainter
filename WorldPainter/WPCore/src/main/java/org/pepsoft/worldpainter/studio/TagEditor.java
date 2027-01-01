package org.pepsoft.worldpainter.studio;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.pepsoft.minecraft.RegionFile;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Typed Java NBT. Preserve list element types even when empty, and quote 64-bit values. */
final class TagEditor {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final List<String> TYPES=List.of("end","byte","short","int","long","float","double","byte_array",
            "string","list","compound","int_array","long_array");

    static ObjectNode read(DataInputStream in,int id,int depth) throws IOException {
        if(depth>128 || id<1 || id>12) throw new IOException("Invalid tag or depth");
        var tag=JSON.createObjectNode().put("type",TYPES.get(id));
        switch(id) {
            case 1 -> tag.put("value",in.readByte());
            case 2 -> tag.put("value",in.readShort());
            case 3 -> tag.put("value",in.readInt());
            case 4 -> tag.put("value",Long.toString(in.readLong()));
            case 5 -> tag.put("value",Float.toString(in.readFloat()));
            case 6 -> tag.put("value",Double.toString(in.readDouble()));
            case 8 -> tag.put("value",in.readUTF());
            case 10 -> {
                var obj=tag.putObject("value");
                for(int child;(child=in.readUnsignedByte())!=0;) {
                    String key=in.readUTF();
                    if(obj.has(key)) throw new IOException("Duplicate compound key");
                    obj.set(key,read(in,child,depth+1));
                }
            }
            default -> {
                int child=id==9?in.readUnsignedByte():0;
                if(id==9) tag.put("element",TYPES.get(child));
                var list=tag.putArray("value");
                int n=in.readInt();
                if(n<0 || n>2000000) throw new IOException("Invalid length");
                for(int i=0;i<n;i++) switch(id) {
                    case 7 -> list.add(in.readByte());
                    case 11 -> list.add(in.readInt());
                    case 12 -> list.add(Long.toString(in.readLong()));
                    default -> list.add(read(in,child,depth+1));
                }
            }
        }
        return tag;
    }

    private static int type(JsonNode tag) {
        int id=TYPES.indexOf(tag.path("type").asText());
        if(id<=0 || !tag.hasNonNull("value")) throw new IllegalArgumentException("Expected typed tag with value");
        return id;
    }

    static void write(DataOutputStream out,JsonNode tag,int depth) throws IOException {
        if(depth>128) throw new IOException("Excessive depth");
        var v=tag.get("value");
        int id=type(tag);
        switch(id) {
            case 1 -> out.writeByte(Byte.parseByte(v.asText()));
            case 2 -> out.writeShort(Short.parseShort(v.asText()));
            case 3 -> out.writeInt(Integer.parseInt(v.asText()));
            case 4 -> out.writeLong(Long.parseLong(v.asText()));
            case 5 -> out.writeFloat(Float.parseFloat(v.asText()));
            case 6 -> out.writeDouble(Double.parseDouble(v.asText()));
            case 8 -> {
                if(!v.isTextual()) throw new IOException("Expected string");
                out.writeUTF(v.asText());
            }
            case 10 -> {
                if(!v.isObject()) throw new IOException("Expected compound");
                for(var fields=v.fields();fields.hasNext();) {
                    var e=fields.next();
                    out.writeByte(type(e.getValue()));
                    out.writeUTF(e.getKey());
                    write(out,e.getValue(),depth+1);
                }
                out.writeByte(0);
            }
            default -> {
                if(!v.isArray()) throw new IOException("Expected array");
                int child=TYPES.indexOf(tag.path("element").asText());
                if(id==9) {
                    if(child<0 || child==0 && v.size()!=0) throw new IOException("Invalid list element type");
                    out.writeByte(child);
                }
                out.writeInt(v.size());
                for(var e:v) switch(id) {
                    case 7 -> out.writeByte(Byte.parseByte(e.asText()));
                    case 11 -> out.writeInt(Integer.parseInt(e.asText()));
                    case 12 -> out.writeLong(Long.parseLong(e.asText()));
                    default -> {
                        if(type(e)!=child) throw new IOException("Mixed list types");
                        write(out,e,depth+1);
                    }
                }
            }
        }
    }

    private static JsonNode find(JsonNode tag,JsonNode path,int n) throws IOException {
        for(int i=0;i<n;i++) {
            var value=tag.path("value");
            String key=path.get(i).asText();
            tag=value.isArray()?value.get(Integer.parseInt(key)):value.get(key);
            if(tag==null) throw new IOException("Missing path segment "+key);
        }
        return tag;
    }

    private static JsonNode patch(JsonNode root,JsonNode edit) throws IOException {
        var path=edit.path("path");
        if(!path.isArray()) throw new IOException("Expected path array");
        String op=edit.path("op").asText();
        boolean remove=op.equals("remove"),insert=op.equals("insert");
        var v=edit.get("tag");
        if(!remove && (v==null || !insert && !op.equals("set"))) throw new IOException("Expected set, insert or remove");
        if(path.isEmpty()) {
            if(!op.equals("set") || type(v)!=10) throw new IOException("Root must be compound");
            return v;
        }
        String key=path.get(path.size()-1).asText();
        var parent=find(root,path,path.size()-1).path("value");
        if(parent instanceof ObjectNode obj) {
            if(insert && obj.has(key) || remove && !obj.has(key)) throw new IOException("Invalid compound edit");
            if(remove) obj.remove(key); else obj.set(key,v);
        } else if(parent instanceof ArrayNode list) {
            int i=Integer.parseInt(key);
            if(i<0 || i>=list.size()+(insert?1:0)) throw new IOException("Index out of range");
            if(remove) list.remove(i); else if(insert) list.insert(i,v); else list.set(i,v);
        } else throw new IOException("Expected container");
        return root;
    }

    static Object run(Path root,JsonNode a,boolean edit) throws IOException {
        Path src=SavedBlocks.locate(root,a.get("save").asText());
        String kind=a.path("target").asText("level");
        boolean level=kind.equals("level") || kind.equals("data") || kind.equals("playerdata");
        if(!level && !(a.has("cx") && a.has("cz"))) throw new IOException("Specify chunk coordinates cx,cz");
        int x=a.path("cx").asInt(),z=a.path("cz").asInt();
        Path dimension=Path.of(switch(a.path("dimension").asText()) {
            case "nether" -> "DIM-1";
            case "end" -> "DIM1";
            default -> "";
        });
        Path rel;
        if(!level) rel=dimension.resolve(kind).resolve("r."+(x>>5)+"."+(z>>5)+".mca");
        else if(kind.equals("level")) rel=Path.of("level.dat");
        else {
            String stem=a.path("file").asText();
            if(!stem.matches("[A-Za-z0-9_-]{1,96}") || stem.matches("(?i)CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]"))
                throw new IOException("Supply a simple .dat file stem");
            rel=(kind.equals("data")?dimension:Path.of("")).resolve(kind).resolve(stem+".dat");
        }
        Path file=src.resolve(rel);
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) || !file.toRealPath().startsWith(src.toRealPath())) throw new IOException("Missing NBT file");
        JsonNode tag;
        String name;
        try(var region=level?null:new RegionFile(file.toFile(),true);
            var stream=level?new GZIPInputStream(Files.newInputStream(file)):region.getChunkDataInputStream(x&31,z&31)) {
            if(stream==null) throw new IOException("Missing chunk");
            byte[] data=stream.readNBytes(16777217);
            if(data.length>16777216) throw new IOException("NBT exceeds 16 MiB");
            var in=new DataInputStream(new ByteArrayInputStream(data));
            if(in.readUnsignedByte()!=10) throw new IOException("Expected root compound");
            name=in.readUTF();
            tag=read(in,10,0);
            if(in.available()!=0) throw new IOException("Trailing NBT bytes");
        }
        if(!edit) {
            var path=a.path("path");
            return Map.of("rootName",name,"tag",find(tag,path,path.size()));
        }
        var edits=JSON.readTree(a.get("edits").asText());
        if(!edits.isArray() || edits.isEmpty()) throw new IOException("Expected edit array");
        for(var e:edits) tag=patch(tag,e);
        var data=new ByteArrayOutputStream();
        var out=new DataOutputStream(data);
        out.writeByte(10);
        out.writeUTF(name);
        write(out,tag,0);
        if(data.size()>16777216) throw new IOException("NBT exceeds 16 MiB");
        Path dest=Atlas.output(root,a.get("name").asText(),"");
        Path tmp=Files.createTempDirectory(root,"nbt-");
        try {
            try(var files=Files.walk(src)) {
                for(Path p:files.toList()) {
                    if(p.equals(src) || p.getFileName().toString().equals("session.lock")) continue;
                    if(Files.isSymbolicLink(p) || !p.toRealPath().startsWith(src.toRealPath())) throw new IOException("Unexpected link");
                    Files.copy(p,tmp.resolve(src.relativize(p)));
                }
            }
            try(var region=level?null:new RegionFile(tmp.resolve(rel).toFile(),false);
                var stream=level?new GZIPOutputStream(Files.newOutputStream(tmp.resolve(rel))):region.getChunkDataOutputStream(x&31,z&31)) {
                data.writeTo(stream);
            }
            if(!level) try(var region=new RegionFile(tmp.resolve(rel).toFile(),true);
                          var in=region.getChunkDataInputStream(x&31,z&31)) {
                if(in==null || !Arrays.equals(in.readAllBytes(),data.toByteArray())) throw new IOException("Region write failed");
            }
            Files.move(tmp,dest);
        } finally {
            if(Files.exists(tmp)) try(var paths=Files.walk(tmp)) {
                for(Path p:paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
        return Map.of("save",dest.toString(),"edits",edits.size());
    }
}
