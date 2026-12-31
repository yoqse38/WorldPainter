package org.pepsoft.worldpainter.studio;

import org.pepsoft.worldpainter.Dimension;
import org.pepsoft.worldpainter.Terrain;
import org.pepsoft.worldpainter.layers.Annotations;
import org.pepsoft.worldpainter.layers.Biome;

import java.awt.Point;
import java.awt.Polygon;
import java.util.*;

import static java.lang.Math.*;

/** A bounded surface edit. Calculate the entire patch against the original dimension before writing. */
public record Brush(Tool tool, Shape shape, int x, int y, int radius, int amount, Terrain terrain,
                    Terrain mask, int dx, int dy, int seed, List<Point> points, String pattern) {
    public enum Tool {
        ELEVATE, EXTRUDE, FLATTEN, SMOOTH, MELT, ROUGHEN, ROCK, SLOPE, DISTORT,
        PAINT, GRADIENT, NOISE, FLOOD_FILL, BIOME, WATER, ANNOTATE, CLONE, MOVE,
        MIRROR_X, MIRROR_Y, ROTATE_90, STACK
    }
    public enum Shape { CIRCLE, BOX, DIAMOND, RING, PATH, LASSO, TEXT, STAMP }

    public Brush {
        Objects.requireNonNull(tool);
        Objects.requireNonNull(shape);
        Objects.requireNonNull(terrain);
        points = List.copyOf(points);
        if (radius < 1 || radius > 128 || abs((long) amount) > 4096 || terrain.isCustom()
                || abs((long) dx) > 1000000 || abs((long) dy) > 1000000 || points.size() > 128) {
            throw new IllegalArgumentException("Check radius (1..128), amount, terrain, offset or point count");
        }
        checkCoordinates(x, y);
        if (tool == Tool.NOISE && (amount < 0 || amount > 100)) {
            throw new IllegalArgumentException("Density must be 0..100");
        }
        if (shape == Shape.TEXT && (pattern.isBlank() || pattern.length() > 80)) {
            throw new IllegalArgumentException("Enter 1–80 characters");
        }
        if (shape == Shape.STAMP && (pattern.length() > 33023 || !pattern.matches("[0-9a-fA-F/]+"))) {
            throw new IllegalArgumentException("Use hexadecimal height rows, e.g. 040/4f4/040");
        }
        points.forEach(p -> checkCoordinates(p.x, p.y));
        if ((shape == Shape.PATH && points.size() < 2) || (shape == Shape.LASSO && points.size() < 3)) {
            throw new IllegalArgumentException("Supply at least two path points or three lasso vertices");
        }
        if (tool == Tool.BIOME && (amount < 0 || amount > 255)
                || tool == Tool.ANNOTATE && (amount < 0 || amount > 15)
                || tool == Tool.STACK && (amount < 1 || amount > 8)) {
            throw new IllegalArgumentException("Biome 0..255, annotation 0..15, stack count 1..8");
        }
    }

    private static void checkCoordinates(int x, int y) {
        if (abs((long) x) > 30000000 || abs((long) y) > 30000000) {
            throw new IllegalArgumentException("Coordinate outside supported range");
        }
    }

    public record Cell(float height, Terrain terrain, int water, int biome, int annotation) {
        public static Cell read(Dimension d, int x, int y) {
            if (!d.isTilePresent(x >> 7, y >> 7)) {
                throw new IllegalArgumentException("Missing tile at " + x + ", " + y);
            }
            return new Cell(d.getHeightAt(x, y), d.getTerrainAt(x, y), d.getWaterLevelAt(x, y),
                    d.getLayerValueAt(Biome.INSTANCE, x, y), d.getLayerValueAt(Annotations.INSTANCE, x, y));
        }

        void write(Dimension d, Point p, Cell old) {
            if (height != old.height) d.setHeightAt(p.x, p.y, height);
            if (terrain != old.terrain) d.setTerrainAt(p.x, p.y, terrain);
            if (water != old.water) d.setWaterLevelAt(p.x, p.y, water);
            if (biome != old.biome) d.setLayerValueAt(Biome.INSTANCE, p.x, p.y, biome);
            if (annotation != old.annotation) d.setLayerValueAt(Annotations.INSTANCE, p.x, p.y, annotation);
        }
    }

    public record Patch(Map<Point, Cell> before, Map<Point, Cell> after) {
        public void apply(Dimension d, boolean reverse) {
            if (after.isEmpty()) return;
            var source = reverse ? after : before;
            var target = reverse ? before : after;
            d.rememberChanges();
            d.setEventsInhibited(true);
            try {
                target.forEach((p, cell) -> cell.write(d, p, source.get(p)));
            } catch (RuntimeException ex) {
                source.forEach((p, cell) -> cell.write(d, p, target.get(p)));
                throw ex;
            } finally {
                d.setEventsInhibited(false);
                d.armSavePoint();
            }
        }
    }

    public Patch plan(Dimension d) {
        if ((tool == Tool.FLATTEN || tool == Tool.WATER)
                && (amount < d.getMinHeight() || amount >= d.getMaxHeight())) {
            throw new IllegalArgumentException("Target outside dimension height limits");
        }
        var selected = selection(d);
        if (tool == Tool.FLOOD_FILL) {
            var connected = new HashMap<Point, Double>();
            var queue = new ArrayDeque<Point>();
            queue.add(new Point(x, y));
            Terrain start = Cell.read(d, x, y).terrain;
            while (!queue.isEmpty()) {
                Point p = queue.remove();
                Double weight = selected.remove(p);
                if (weight == null || d.getTerrainAt(p.x, p.y) != start) continue;
                connected.put(p, weight);
                queue.add(new Point(p.x + 1, p.y));
                queue.add(new Point(p.x - 1, p.y));
                queue.add(new Point(p.x, p.y + 1));
                queue.add(new Point(p.x, p.y - 1));
            }
            selected = connected;
        }
        Map<Point, Cell> after = new LinkedHashMap<>(), before = new LinkedHashMap<>();
        if (tool == Tool.MOVE) {
            // Clear first so that overlapping destinations always win.
            for (Point p : selected.keySet()) {
                after.put(p, new Cell(d.getMinHeight(), Terrain.GRASS, d.getMinHeight(), 255, 0));
            }
        }
        int copies = tool == Tool.STACK ? amount : 1;
        if (selected.size() * copies > 100000) throw new IllegalArgumentException("Reduce stack size");
        for (var entry : selected.entrySet()) {
            Point p = entry.getKey();
            Cell old = Cell.read(d, p.x, p.y);
            for (int i = 1; i <= copies; i++) {
                Point target = switch (tool) {
                    case CLONE, MOVE, STACK -> new Point(p.x + i * dx, p.y + i * dy);
                    case MIRROR_X -> new Point(2 * x - p.x, p.y);
                    case MIRROR_Y -> new Point(p.x, 2 * y - p.y);
                    case ROTATE_90 -> new Point(x - (p.y - y), y + (p.x - x));
                    default -> p;
                };
                after.put(target, edit(d, p, old, entry.getValue()));
            }
        }
        after.entrySet().removeIf(e -> {
            Point p = e.getKey();
            Cell old = Cell.read(d, p.x, p.y);
            if (old.equals(e.getValue())) return true;
            before.put(p, old);
            return false;
        });
        return new Patch(before, after);
    }

    private Map<Point, Double> selection(Dimension d) {
        if (shape == Shape.TEXT || shape == Shape.STAMP) return rasterSelection(d);
        Polygon polygon = new Polygon();
        points.forEach(p -> polygon.addPoint(p.x, p.y));
        var bounds = new java.awt.Rectangle(x, y, 0, 0);
        if (shape == Shape.PATH || shape == Shape.LASSO) bounds = polygon.getBounds();
        if (shape != Shape.LASSO) bounds.grow(radius, radius);
        if ((bounds.width + 1L) * (bounds.height + 1L) > 100000) {
            throw new IllegalArgumentException("Selection bounds exceed 100000 cells");
        }
        Map<Point, Double> result = new LinkedHashMap<>();
        for (int a = bounds.x; a <= bounds.x + bounds.width; a++) {
            for (int b = bounds.y; b <= bounds.y + bounds.height; b++) {
                if (!d.isTilePresent(a >> 7, b >> 7) || mask != null && d.getTerrainAt(a, b) != mask) continue;
                double distance = switch (shape) {
                    case BOX -> max(abs(a - x), abs(b - y));
                    case DIAMOND -> abs(a - x) + abs(b - y);
                    case CIRCLE -> hypot(a - x, b - y);
                    case RING -> abs(hypot(a - x, b - y) - radius) <= 0.5 ? 0 : radius + 1;
                    case LASSO -> polygon.contains(a + .5, b + .5) ? 0 : radius + 1;
                    case PATH -> distanceToPath(a, b);
                    default -> throw new IllegalStateException();
                };
                if (distance <= radius) result.put(new Point(a, b), 1 - distance / (radius + 1));
            }
        }
        return result;
    }

    private Map<Point, Double> rasterSelection(Dimension d) {
        int width, height;
        java.awt.Shape glyphs = null;
        String[] rows = pattern.split("/", -1);
        if (shape == Shape.TEXT) {
            var font = new java.awt.Font("SansSerif", java.awt.Font.BOLD, radius);
            var context = new java.awt.font.FontRenderContext(null, false, true);
            var outline = font.createGlyphVector(context, pattern).getOutline();
            var box = outline.getBounds();
            glyphs = java.awt.geom.AffineTransform.getTranslateInstance(-box.x, -box.y).createTransformedShape(outline);
            width = box.width;
            height = box.height;
        } else {
            width = rows[0].length();
            height = rows.length;
            if (width == 0 || width > 256 || height > 256 || Arrays.stream(rows).anyMatch(row -> row.length() != width)) {
                throw new IllegalArgumentException("Stamp rows must have equal width, maximum 256 by 256");
            }
        }
        if (width * height > 100000) throw new IllegalArgumentException("Reduce text size");
        Map<Point, Double> result = new LinkedHashMap<>();
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                double weight = glyphs == null ? Character.digit(rows[j].charAt(i), 16) / 15.0
                        : glyphs.contains(i + .5, j + .5) ? 1 : 0;
                int a = x + i - width / 2, b = y + j - height / 2;
                if (weight > 0 && d.isTilePresent(a >> 7, b >> 7) && (mask == null || d.getTerrainAt(a, b) == mask)) {
                    result.put(new Point(a, b), weight);
                }
            }
        }
        return result;
    }

    private double distanceToPath(int a, int b) {
        double distance = Double.POSITIVE_INFINITY;
        for (int i = 1; i < points.size(); i++) {
            Point u = points.get(i - 1), v = points.get(i);
            distance = min(distance, java.awt.geom.Line2D.ptSegDist(u.x, u.y, v.x, v.y, a, b));
        }
        return distance;
    }

    private Cell edit(Dimension d, Point p, Cell c, double weight) {
        int a = p.x, b = p.y;
        double h = c.height;
        int water = c.water, biome = c.biome, annotation = c.annotation;
        Terrain surface = c.terrain;
        Random random = new Random(seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL));
        switch (tool) {
            case ELEVATE -> h += amount * weight;
            case EXTRUDE -> h += amount;
            case FLATTEN -> h = amount;
            case SLOPE -> h += amount * max(-1, min(1, (a - x) / (double) radius));
            case ROUGHEN -> h += amount * weight * (random.nextDouble() * 2 - 1);
            case ROCK -> {
                h += amount * sqrt(weight * (2 - weight)) * (.8 + .2 * random.nextDouble());
                surface = Terrain.ROCK;
            }
            case SMOOTH, MELT -> {
                double sum = 0;
                int n = 0;
                for (int i = a - 1; i <= a + 1; i++) {
                    for (int j = b - 1; j <= b + 1; j++) {
                        if (d.isTilePresent(i >> 7, j >> 7)) {
                            sum += d.getHeightAt(i, j);
                            n++;
                        }
                    }
                }
                double delta = sum / n - h;
                h += (tool == Tool.MELT ? min(0, delta) : delta) * weight;
            }
            case DISTORT -> {
                int u = a + (int) round(amount * weight * sin((b + (double) seed) / 5));
                int v = b + (int) round(amount * weight * cos((a + (double) seed) / 5));
                if (d.isTilePresent(u >> 7, v >> 7)) return Cell.read(d, u, v);
            }
            case PAINT, FLOOD_FILL -> surface = terrain;
            case GRADIENT -> { if (random.nextDouble() < weight) surface = terrain; }
            case NOISE -> { if (random.nextDouble() * 100 < amount) surface = terrain; }
            case BIOME -> biome = amount;
            case WATER -> water = amount;
            case ANNOTATE -> annotation = amount;
        }
        h = max(d.getMinHeight(), min(d.getMaxHeight() - 1, h));
        return new Cell((float) (round(h * 256) / 256.0), surface, water, biome, annotation);
    }
}
