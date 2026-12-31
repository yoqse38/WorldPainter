package org.pepsoft.worldpainter.studio;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.HashMap;
import java.util.Map;

/** Optional local resource pack, never included in the distribution. */
final class BlockTextures {
    private final String folder=System.getProperty("studio.textures","");
    private final Map<String, BufferedImage> cache=new HashMap<>();

    private BufferedImage read(String key) {
        Path p=Path.of(folder,key+".png");
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)) return null;
        try {
            var img=ImageIO.read(p.toFile());
            if(img==null) return null;
            int size=minSide(img);
            return img.getSubimage(0,0,size,size);
        } catch(IOException e) {
            return null;
        }
    }

    private static int minSide(BufferedImage img) { return Math.min(img.getWidth(),img.getHeight()); }

    private BufferedImage texture(String key) {
        if(!cache.containsKey(key)) cache.put(key,read(key));
        return cache.get(key);
    }

    boolean draw(Graphics g,String state,boolean top,int shade,Point[] poly) {
        if(folder.isEmpty() || !state.startsWith("minecraft:")) return false;
        String id=state.substring(10);
        int end=id.indexOf('[');
        if(end>=0) id=id.substring(0,end);
        if(!id.matches("[a-z0-9_]+")) return false;
        boolean water=id.equals("water");
        if(water) id=top?"water_still":"water_flow";
        if(id.equals("farmland")) id=top?(state.contains("moisture=7")?"farmland_moist":"farmland"):"dirt";
        if(id.equals("wheat")) {
            int start=state.indexOf("age=");
            id="wheat_stage"+(start>=0 && start+4<state.length()?state.charAt(start+4):'0');
        }
        BufferedImage img=texture(id+(top?"_top":"_side"));
        if(img==null) img=texture(id);
        if(img==null) return false;
        Point origin=poly[0],right=poly[1],bottom=poly[3];
        double s=img.getWidth();
        Graphics2D ctx=(Graphics2D)g.create();
        try {
            ctx.transform(new AffineTransform((right.x-origin.x)/s,(right.y-origin.y)/s,
                    (bottom.x-origin.x)/s,(bottom.y-origin.y)/s,origin.x,origin.y));
            ctx.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            ctx.drawImage(img,0,0,null);
            if(water) {
                ctx.setColor(new Color(40,135,220,158));
                ctx.fillRect(0,0,(int)s,(int)s);
            }
            if(shade>0) {
                ctx.setColor(new Color(0,0,0,shade));
                ctx.fillRect(0,0,(int)s,(int)s);
            }
        } finally { ctx.dispose(); }
        return true;
    }
}
