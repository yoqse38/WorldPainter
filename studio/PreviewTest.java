package org.pepsoft.worldpainter;

import org.pepsoft.worldpainter.studio.Brush;
import java.awt.Point;
import java.util.HashMap;

public class PreviewTest {
    public static void main(String[] args) throws Exception {
        var app = Class.forName("org.pepsoft.worldpainter.App", false, PreviewTest.class.getClassLoader());
        if (!app.getProtectionDomain().getCodeSource().getLocation().toString().contains("surface-studio.jar")) {
            throw new AssertionError("Original GUI precedes the overlay on the classpath");
        }
        for (PrivateContext provider : Main.privateContexts()) {
            throw new AssertionError("Unexpected private updater " + provider);
        }
        var before = new HashMap<Point, Brush.Cell>();
        var after = new HashMap<Point, Brush.Cell>();
        for (int x = -1; x <= 1; x++) {
            before.put(new Point(x, 0), new Brush.Cell(60, null, 62, 255, 0));
            after.put(new Point(x, 0), new Brush.Cell(60 + x, null, 62, 255, 1));
        }
        var image = SurfaceStudio.render(new Brush.Patch(before, after));
        int[] colours = {0xffab67, 0x6ebaff, 0x58d7ae};
        for (int i = 0; i < 3; i++) {
            if ((image.getRGB(70 + i * 120, 140) & 0xffffff) != colours[i]) {
                throw new AssertionError("Incorrect preview colour at " + i);
            }
        }
        System.out.println("Passed GUI overlay and headless preview checks.");
    }
}
