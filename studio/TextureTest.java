package org.pepsoft.worldpainter.studio;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Arrays;
import java.nio.file.Path;
import org.pepsoft.minecraft.Material;

public final class TextureTest {
    public static void main(String[] args) throws Exception {
        var img=new BufferedImage(64,64,BufferedImage.TYPE_INT_RGB);
        var g=img.createGraphics();
        var textures=new BlockTextures();
        Point[] face={new Point(32,0),new Point(63,16),new Point(32,32),new Point(1,16)};
        if(!textures.draw(g,"minecraft:stone_bricks",true,0,face)) throw new AssertionError("No stone texture");
        if(textures.draw(g,"minecraft:../outside",true,0,face)) throw new AssertionError("Invalid texture name");
        g.dispose();
        var colors=new HashSet<Integer>();
        for(int i=1;i<63;i++) colors.add(img.getRGB(i,16));
        if(colors.size()<3) throw new AssertionError("Flat colour");
        System.out.println("Passed local block texture projection and path validation.");
        if(System.getProperty("studio.assets")==null) return;
        var models=new BlockModels(Path.of(System.getProperty("studio.assets")));
        for(String id:new String[]{"grass_block","oak_leaves","water"}) {
            Material block=Material.get("minecraft:"+id);
            var forest=models.get(block,"minecraft:forest");
            var wetland=models.get(block,"minecraft:swamp");
            boolean different=false;
            for(int i=0;i<forest.size();i++) {
                if(!Arrays.equals(models.pixels.get(forest.get(i).texture()),
                        models.pixels.get(wetland.get(i).texture()))) different=true;
            }
            if(!different) throw new AssertionError("Missing biome tint on "+id);
        }
        if(models.frames.size()!=4) throw new AssertionError("Expected still and flowing water in two biomes");
        for(var strip:models.frames.entrySet()) {
            int first=strip.getKey();
            if(Arrays.equals(models.pixels.get(first),models.pixels.get(first+strip.getValue()/2)))
                throw new AssertionError("Identical water frames");
        }
        System.out.println("Passed grass, foliage, water tint and animation frame checks.");
    }
}
