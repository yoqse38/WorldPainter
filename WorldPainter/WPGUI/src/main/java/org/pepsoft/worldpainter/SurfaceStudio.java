package org.pepsoft.worldpainter;

import org.pepsoft.worldpainter.studio.Brush;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;

import static javax.swing.JOptionPane.*;

final class SurfaceStudio {
    private SurfaceStudio() {}

    static void showDialog(Component owner, Dimension dimension, Point centre) {
        var tool = new JComboBox<>(Brush.Tool.values());
        var shape = new JComboBox<>(Brush.Shape.values());
        var x = new JTextField(Integer.toString(centre.x));
        var y = new JTextField(Integer.toString(centre.y));
        var radius = new JTextField("16");
        var amount = new JTextField("8");
        var seed = new JTextField("0");
        var dx = new JTextField("32");
        var dy = new JTextField("0");
        var points = new JTextField(22);
        var pattern = new JTextField();
        var surfaces = Arrays.stream(Terrain.values()).filter(t -> !t.isCustom()).toArray(Terrain[]::new);
        var terrain = new JComboBox<>(surfaces);
        var mask = new JComboBox<Object>();
        mask.addItem("Any terrain");
        for (Terrain t : surfaces) mask.addItem(t);
        JPanel fields = new JPanel(new GridLayout(0, 2, 10, 5));
        add(fields, "Operation", tool);
        add(fields, "Selection", shape);
        add(fields, "Centre X / Y", pair(x, y));
        add(fields, "Radius (1–128)", radius);
        JLabel label = new JLabel();
        fields.add(label);
        fields.add(amount);
        add(fields, "Paint terrain", terrain);
        add(fields, "Only on", mask);
        add(fields, "Offset X / Y", pair(dx, dy));
        add(fields, "Seed", seed);
        add(fields, "Path or lasso (x,y x,y …)", points);
        add(fields, "Text or stamp (040/4f4/040)", pattern);
        Runnable update = () -> {
            Brush.Tool op = (Brush.Tool) tool.getSelectedItem();
            label.setText(switch (op) {
                case FLATTEN, WATER -> "Target level";
                case ANNOTATE -> "Colour (0–15)";
                case BIOME -> "Biome ID (0–255)";
                case STACK -> "Copies (1–8)";
                case NOISE -> "Density (%)";
                case DISTORT -> "Displacement";
                case EXTRUDE, ELEVATE, SLOPE, ROCK, ROUGHEN -> "Height change";
                default -> "—";
            });
            amount.setEnabled(!label.getText().equals("—"));
            terrain.setEnabled(switch (op) {
                case PAINT, GRADIENT, NOISE, FLOOD_FILL -> true;
                default -> false;
            });
            dx.setEnabled(op == Brush.Tool.CLONE || op == Brush.Tool.MOVE || op == Brush.Tool.STACK);
            dy.setEnabled(dx.isEnabled());
            seed.setEnabled(op == Brush.Tool.ROCK || op == Brush.Tool.GRADIENT || op == Brush.Tool.NOISE
                    || op == Brush.Tool.ROUGHEN || op == Brush.Tool.DISTORT);
            points.setEnabled(shape.getSelectedItem() == Brush.Shape.PATH || shape.getSelectedItem() == Brush.Shape.LASSO);
            pattern.setEnabled(shape.getSelectedItem() == Brush.Shape.TEXT || shape.getSelectedItem() == Brush.Shape.STAMP);
        };
        update.run();
        tool.addActionListener(e -> update.run());
        shape.addActionListener(e -> update.run());
        while (showOptionDialog(owner, fields, "Surface Studio", OK_CANCEL_OPTION, PLAIN_MESSAGE, null,
                new String[]{"Preview", "Cancel"}, "Preview") == 0) {
            try {
                var vertices = new ArrayList<Point>();
                if (points.isEnabled() && !points.getText().isBlank()) {
                    for (String point : points.getText().trim().split("\\s+")) {
                        String[] parts = point.split(",", -1);
                        if (parts.length != 2) throw new IllegalArgumentException("Enter points as x,y pairs separated by spaces");
                        vertices.add(new Point(Integer.parseInt(parts[0]), Integer.parseInt(parts[1])));
                    }
                }
                var brush = new Brush((Brush.Tool) tool.getSelectedItem(), (Brush.Shape) shape.getSelectedItem(),
                        number(x), number(y), number(radius), number(amount), (Terrain) terrain.getSelectedItem(),
                        mask.getSelectedItem() instanceof Terrain t ? t : null, number(dx), number(dy), number(seed), vertices,
                        pattern.getText());
                var patch = brush.plan(dimension);
                if (patch.after().isEmpty()) {
                    showMessageDialog(owner, "No cells would change.");
                    continue;
                }
                Object[] preview = {new JLabel(new ImageIcon(render(patch))),
                        patch.after().size() + " cells will change.   Green rises   •   Orange falls   •   Blue changes surface data",
                        brush.tool() == Brush.Tool.MOVE ? "Move clears the source to grass at minimum height." : ""};
                if (showOptionDialog(owner, preview, "Preview · " + brush.tool(), OK_CANCEL_OPTION, PLAIN_MESSAGE,
                        null, new String[]{"Apply", "Back"}, "Back") == 0) {
                    patch.apply(dimension, false);
                    return;
                }
            } catch (IllegalArgumentException ex) {
                showMessageDialog(owner, ex.getMessage(), "Check brush settings", ERROR_MESSAGE);
            }
        }
    }

    static BufferedImage render(Brush.Patch patch) {
        Rectangle bounds = new Rectangle(-1, -1);
        patch.after().keySet().forEach(bounds::add);
        double scale = Math.min(360.0 / (bounds.width + 1), 260.0 / (bounds.height + 1));
        var image = new BufferedImage(380, 280, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(new Color(0x172231));
            g.fillRect(0, 0, 380, 280);
            int size = (int) Math.ceil(scale);
            patch.after().forEach((p, cell) -> {
                float delta = cell.height() - patch.before().get(p).height();
                g.setColor(new Color(delta > 0 ? 0x58d7ae : delta < 0 ? 0xffab67 : 0x6ebaff));
                g.fillRect((int) (190 + (p.x - bounds.getCenterX() - .5) * scale),
                        (int) (140 + (p.y - bounds.getCenterY() - .5) * scale), size, size);
            });
        } finally {
            g.dispose();
        }
        return image;
    }

    private static int number(JTextField field) {
        return field.isEnabled() ? Integer.parseInt(field.getText().trim()) : 0;
    }

    private static void add(JPanel panel, String text, JComponent input) {
        panel.add(new JLabel(text));
        panel.add(input);
    }

    private static JPanel pair(JTextField first, JTextField second) {
        JPanel pair = new JPanel(new GridLayout(1, 2, 4, 0));
        pair.add(first);
        pair.add(second);
        return pair;
    }
}
