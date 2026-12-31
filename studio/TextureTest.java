package org.pepsoft.worldpainter.studio;

import java.awt.Point;
import java.awt.image.BufferedImage;
import java.util.HashSet;

public final class TextureTest {
    public static void main(String[] args) {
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
    }
}
