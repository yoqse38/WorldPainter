package org.pepsoft.worldpainter;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.pepsoft.worldpainter.layers.bo2.Schem;
import org.pepsoft.worldpainter.studio.*;
import javax.swing.*;
import java.awt.Window;
import java.nio.file.Files;

/** Run in an isolated test profile. No desktop input events are generated. */
public final class StartupTest {
    public static void main(String[] args) throws Exception {
        var folder=Files.createTempDirectory("schem-check");
        var voxels=new Voxels(folder,null);
        var a=new ObjectMapper().createObjectNode().put("action","SHELL").put("name","sample")
                .put("x2",3).put("y2",4).put("z2",5);
        voxels.run("voxel_apply",a);
        voxels.run("blueprint_save",a);
        var file=folder.resolve("sample.schem");
        var schematic=Schem.load(file.toFile());
        if(!schematic.getMask(3,5,4) || schematic.getMask(1,1,1)) throw new AssertionError("Schematic mismatch");
        Files.delete(file);
        Files.delete(folder);
        System.out.println("WorldPainter read the schematic successfully.");
        SwingUtilities.invokeAndWait(()->{
            var editor=new BlockStudio(null);
            editor.pack();
            editor.dispose();
        });
        System.out.println("Block Studio constructed.");
        if (!"studio-test".equals(System.getProperty("org.pepsoft.worldpainter.classifier"))) {
            throw new IllegalArgumentException("Set test classifier");
        }
        var watchdog=new Thread(()->{
            try { Thread.sleep(20000); Thread.getAllStackTraces().forEach((t,frames)->{
                if(t.getName().startsWith("AWT-Event")) for(var f:frames) System.err.println(f);
            }); } catch(InterruptedException ignored) {}
            Runtime.getRuntime().halt(2);
        });
        watchdog.setDaemon(true);
        watchdog.start();
        SwingUtilities.invokeLater(()->new Timer(250,e->{
            for(Window window:Window.getWindows()) {
                if(window instanceof App && window.isShowing()) {
                    System.out.println("WorldPainter desktop reached visible App.");
                    System.exit(0);
                }
            }
        }).start());
        Main.main(new String[0]);
    }
}
