package org.pepsoft.worldpainter.studio;

import org.pepsoft.minecraft.Material;
import org.pepsoft.worldpainter.exporting.JavaMinecraftWorld;
import java.io.IOException;
import static java.lang.Math.*;

/** Recompute sky and emissive light after overlays. A 15-cell halo keeps light continuous between tiles. */
final class BlockMesh {
    interface Sink {
        void face(int x,int y,int z,BlockModels.Face face,boolean submerged,int sky,int emission) throws IOException;
    }

    private static void propagate(byte[] light,byte[] opacity,int side,int[] queue) {
        int plane=side*side,tail=0;
        int[] offsets={1,-1,plane,-plane,side,-side};
        for(int p=0;p<light.length;p++) {
            if(light[p]<2 || p%side==0 || p%side==side-1 || p%plane<side || p%plane>=plane-side) continue;
            for(int offset:offsets) {
                int q=p+offset;
                if(q>=0 && q<light.length && light[q]+max(1,opacity[q])<light[p]) {
                    queue[tail++]=p;
                    break;
                }
            }
        }
        // Negative values mark cells already queued, with magnitude stored as the bitwise complement.
        for(int i=0;i<tail;i++) light[queue[i]]=(byte)~light[queue[i]];
        for(int head=0;head<tail;head++) {
            int p=queue[head%queue.length];
            light[p]=(byte)~light[p];
            if(p%side==0 || p%side==side-1 || p%plane<side || p%plane>=plane-side) continue;
            for(int offset:offsets) {
                int q=p+offset;
                if(q<0 || q>=light.length) continue;
                int level=light[p]-max(1,opacity[q]);
                boolean pending=light[q]<0;
                if(level<=(pending?~light[q]:light[q])) continue;
                light[q]=(byte)~level;
                if(!pending) queue[tail++%queue.length]=q;
            }
        }
    }

    static void tile(JavaMinecraftWorld db,BlockModels models,int left,int top,int size,int low,int high,
                     int west,int north,int width,BlockScene scene,Sink sink) throws IOException {
        int pad=16,n=size+2*pad,plane=n*n;
        int base=max(-64,low-pad),roof=min(319,high+pad);
        int length=(roof-base+1)*plane;
        Material[] grid=new Material[length];
        byte[] sky=new byte[length],emission=new byte[length],opacity=new byte[length];
        boolean lit=false;
        for(int k=0;k<n;k++) for(int i=0;i<n;i++) {
            int x=left+i-pad,z=top+k-pad;
            var chunk=db.getChunk(x>>4,z>>4);
            int h=chunk==null?-65:min(319,chunk.getHighestNonAirBlock(x&15,z&15)),sun=15;
            for(int y=max(h,roof);y>=base;y--) {
                Material m=y>h?Material.AIR:chunk.getMaterial(x&15,y,z&15);
                int op=m.air?0:m.leafBlock || m.simpleName.equals("water")?1:max(0,min(15,m.opacity));
                sun=max(0,sun-op);
                if(y>roof) continue;
                int p=i+k*n+(y-base)*plane;
                sky[p]=(byte)sun;
                if(m.air) continue;
                grid[p]=m;
                opacity[p]=(byte)op;
                if(m.blockLight>0) { emission[p]=(byte)m.blockLight; lit=true; }
            }
        }
        int[] queue=new int[length];
        propagate(sky,opacity,n,queue);
        if(lit) propagate(emission,opacity,n,queue);
        int[] delta={1,-1,plane,-plane,n,-n};
        for(int y=low;y<=high;y++) for(int k=0;k<size;k++) for(int i=0;i<size;i++) {
            int p=i+pad+(k+pad)*n+(y-base)*plane;
            var m=grid[p];
            if(m==null) continue;
            int x=left+i,z=top+k;
            if(m.simpleName.equals("wheat") && (y==-64 || grid[p-plane]==null || !grid[p-plane].simpleName.equals("farmland"))) {
                if(scene!=null) scene.invalid++;
                continue;
            }
            int mask=0;
            boolean under=false;
            for(int f=0;f<6;f++) {
                if(f==0 && x==west+width-1 || f==1 && x==west || f==2 && y==high || f==3 && y==low
                        || f==4 && z==north+width-1 || f==5 && z==north) continue;
                var other=grid[p+delta[f]];
                if(other==null) continue;
                boolean same=other.name.equals(m.name);
                if(other.opaque && other.solid && !other.leafBlock && !other.simpleName.endsWith("_stairs")
                        && !other.simpleName.endsWith("_slab") || same && (m.leafBlock || m.simpleName.equals("water") || m.simpleName.equals("glass"))) mask|=1<<f;
                if(f==2 && same && m.simpleName.equals("water")) under=true;
            }
            if(mask==63) continue;
            if(scene!=null) scene.counts.merge(m.simpleName,1,Integer::sum);
            var chunk=db.getChunk(x>>4,z>>4);
            String biome=chunk.isNamedBiomesAvailable()?chunk.getNamedBiome((x&15)>>2,y>>2,(z&15)>>2):"";
            for(var face:models.get(m,biome)) {
                int f=face.cull();
                if(f>=0 && (mask&(1<<f))!=0) continue;
                int q=f<0?p:p+delta[f];
                int a=q<0 || q>=length?15:sky[q],b=q<0 || q>=length?0:emission[q];
                sink.face(x,y,z,face,under,max(a,sky[p]),max(b,emission[p]));
            }
        }
    }
}
