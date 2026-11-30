package com.github.krpkbhdn.astrolabe.web;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import javax.imageio.ImageIO;

/** Draws the user's marks and element outlines onto a web screenshot, in the same red as the review annotator. Pure Java2D. */
public final class WebShotAnnotator {

    static final int MAX_SIDE_PX = 16_384;
    private static final long MAX_PIXELS = 64_000_000L;
    private static final Color MARK_COLOR = new Color(230, 30, 40);
    private static final Color HALO_COLOR = new Color(255, 255, 255, 200);
    private static final double MIN_STROKE_PX = 2;
    private static final double HALO_PX = 1.5;
    private static final double RING_PADDING_CSS = 6;
    private static final double OUTLINE_RADIUS_CSS = 4;
    private static final float[] DASH_CSS = {6f, 4f};
    private static final int MIN_BADGE_PX = 16;
    private static final double BADGE_CSS = 18;
    private static final double ARROW_HEAD_STROKES = 5;

    private WebShotAnnotator() {
    }

    /** The captured area in viewport CSS pixels; the image is assumed to cover exactly this area. */
    public record Region(double cssX, double cssY, double cssWidth, double cssHeight) {
    }

    /**
     * One thing to draw, in viewport CSS pixels. {@code type} null means an element outline whose {@code points} are two opposite corners;
     * {@code number} above 0 adds a badge at the first point.
     */
    public record Drawn(WebShape.Type type, List<WebShape.Point> points, double width, int number) {

        public Drawn {
            points = points == null ? List.of() : List.copyOf(points);
        }

        public static Drawn outline(double x, double y, double w, double h, int number) {
            return new Drawn(null, List.of(new WebShape.Point(x, y), new WebShape.Point(x + w, y + h)), 0, number);
        }
    }

    /** Reads only the header, so a decompression bomb never allocates its pixels. */
    private static void requireSaneSize(byte[] png) throws IOException {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(png))) {
            var readers = in == null ? java.util.Collections.<javax.imageio.ImageReader>emptyIterator() : ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw new IllegalArgumentException("Unreadable screenshot");
            }
            var reader = readers.next();
            try {
                reader.setInput(in);
                long w = reader.getWidth(0);
                long h = reader.getHeight(0);
                if (w > MAX_SIDE_PX || h > MAX_SIDE_PX || w * h > MAX_PIXELS) {
                    throw new IllegalArgumentException("Screenshot too large: " + w + "x" + h);
                }
            } finally {
                reader.dispose();
            }
        }
    }

    /** @throws IllegalArgumentException when the bytes are not a readable PNG or the region is empty */
    public static byte[] annotate(byte[] png, Region region, List<Drawn> drawn) {
        BufferedImage original;
        try {
            requireSaneSize(png);
            original = ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException e) {
            throw new IllegalArgumentException("Unreadable screenshot", e);
        }
        if (original == null) {
            throw new IllegalArgumentException("Unreadable screenshot");
        }
        if (!(region.cssWidth() > 0) || !(region.cssHeight() > 0)) {
            throw new IllegalArgumentException("Empty capture region");
        }
        var canvas = new BufferedImage(original.getWidth(), original.getHeight(), BufferedImage.TYPE_INT_ARGB);
        var g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.drawImage(original, 0, 0, null);
            var scale = original.getWidth() / region.cssWidth();
            drawn.forEach(d -> draw(g, d, region, scale));
        } finally {
            g.dispose();
        }
        var out = new ByteArrayOutputStream();
        try {
            ImageIO.write(canvas, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static void draw(Graphics2D g, Drawn drawn, Region region, double scale) {
        var pts = drawn.points().stream().filter(p -> Double.isFinite(p.x()) && Double.isFinite(p.y()))
                .map(p -> new WebShape.Point((p.x() - region.cssX()) * scale, (p.y() - region.cssY()) * scale)).toList();
        if (pts.isEmpty()) {
            return;
        }
        var stroke = Math.max(MIN_STROKE_PX, drawn.width() * scale);
        Shape shape;
        BasicStroke pen;
        if (drawn.type() == null) {
            var box = box(pts, 0);
            shape = new RoundRectangle2D.Double(box.getX(), box.getY(), box.getWidth(), box.getHeight(), OUTLINE_RADIUS_CSS * scale, OUTLINE_RADIUS_CSS * scale);
            pen = new BasicStroke((float) MIN_STROKE_PX, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, scaled(DASH_CSS, scale), 0f);
            stroke = MIN_STROKE_PX;
        } else {
            pen = new BasicStroke((float) stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND);
            shape = switch (drawn.type()) {
                case FREEHAND -> polyline(pts);
                case RECT -> box(pts, 0);
                case ELLIPSE -> {
                    var box = box(pts, 0);
                    yield new Ellipse2D.Double(box.getX(), box.getY(), box.getWidth(), box.getHeight());
                }
                case ARROW -> arrow(pts, stroke);
                case RING -> {
                    var box = box(pts, RING_PADDING_CSS * scale);
                    var radius = Math.min(box.getWidth(), box.getHeight()) / 4;
                    yield new RoundRectangle2D.Double(box.getX(), box.getY(), box.getWidth(), box.getHeight(), radius, radius);
                }
            };
        }
        g.setStroke(new BasicStroke((float) (pen.getLineWidth() + 2 * HALO_PX), pen.getEndCap(), pen.getLineJoin(), pen.getMiterLimit(), pen.getDashArray(), 0f));
        g.setColor(HALO_COLOR);
        g.draw(shape);
        g.setStroke(pen);
        g.setColor(MARK_COLOR);
        g.draw(shape);
        if (drawn.number() > 0) {
            var bounds = g.getDeviceConfiguration().getBounds();
            badge(g, drawn.number(), pts.get(0), Math.max(MIN_BADGE_PX, (int) Math.round(BADGE_CSS * scale)), bounds.width, bounds.height);
        }
    }

    private static Shape polyline(List<WebShape.Point> pts) {
        var path = new Path2D.Double();
        path.moveTo(pts.get(0).x(), pts.get(0).y());
        if (pts.size() == 1) {
            path.lineTo(pts.get(0).x(), pts.get(0).y());
        }
        pts.stream().skip(1).forEach(p -> path.lineTo(p.x(), p.y()));
        return path;
    }

    /** Shaft from the first to the last point plus a triangular head at the last one. */
    private static Shape arrow(List<WebShape.Point> pts, double stroke) {
        var tail = pts.get(0);
        var head = pts.get(pts.size() - 1);
        var path = new Path2D.Double();
        path.moveTo(tail.x(), tail.y());
        path.lineTo(head.x(), head.y());
        var angle = Math.atan2(head.y() - tail.y(), head.x() - tail.x());
        var size = stroke * ARROW_HEAD_STROKES;
        for (var side : new double[] {Math.PI * 5 / 6, -Math.PI * 5 / 6}) {
            path.moveTo(head.x(), head.y());
            path.lineTo(head.x() + size * Math.cos(angle + side), head.y() + size * Math.sin(angle + side));
        }
        return path;
    }

    private static Rectangle2D box(List<WebShape.Point> pts, double pad) {
        var minX = pts.stream().mapToDouble(WebShape.Point::x).min().orElse(0);
        var minY = pts.stream().mapToDouble(WebShape.Point::y).min().orElse(0);
        var maxX = pts.stream().mapToDouble(WebShape.Point::x).max().orElse(0);
        var maxY = pts.stream().mapToDouble(WebShape.Point::y).max().orElse(0);
        return new Rectangle2D.Double(minX - pad, minY - pad, maxX - minX + 2 * pad, maxY - minY + 2 * pad);
    }

    private static float[] scaled(float[] dash, double scale) {
        var out = new float[dash.length];
        for (int i = 0; i < dash.length; i++) {
            out[i] = (float) Math.max(1, dash[i] * scale);
        }
        return out;
    }

    private static void badge(Graphics2D g, int number, WebShape.Point at, int size, int width, int height) {
        var x = (int) Math.max(0, Math.min(Math.max(0, width - size), Math.round(at.x())));
        var y = (int) Math.max(0, Math.min(Math.max(0, height - size), Math.round(at.y())));
        g.setColor(MARK_COLOR);
        g.fillOval(x, y, size, size);
        g.setColor(Color.WHITE);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(1, size * 3 / 5)));
        FontMetrics metrics = g.getFontMetrics();
        var text = Integer.toString(number);
        g.drawString(text, x + (size - metrics.stringWidth(text)) / 2, y + (size - metrics.getHeight()) / 2 + metrics.getAscent());
    }
}
