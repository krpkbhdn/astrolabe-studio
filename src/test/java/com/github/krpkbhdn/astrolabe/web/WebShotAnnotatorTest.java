package com.github.krpkbhdn.astrolabe.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.krpkbhdn.astrolabe.review.ReviewImageAnnotator;
import com.github.krpkbhdn.astrolabe.web.WebShape.Point;
import com.github.krpkbhdn.astrolabe.web.WebShotAnnotator.Drawn;
import com.github.krpkbhdn.astrolabe.web.WebShotAnnotator.Region;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class WebShotAnnotatorTest {

    private static byte[] white(int w, int h) throws IOException {
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    void rejectsAnImageOverTheSideCapBeforeDecoding() throws IOException {
        var wide = new BufferedImage(ReviewImageAnnotator.MAX_IMAGE_SIDE_PX + 1, 8, BufferedImage.TYPE_BYTE_BINARY);
        var out = new ByteArrayOutputStream();
        ImageIO.write(wide, "png", out);

        assertThatThrownBy(() -> WebShotAnnotator.annotate(out.toByteArray(), new Region(0, 0, 100, 100), List.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("too large");
    }

    private static BufferedImage read(byte[] png) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(png));
    }

    private static boolean red(BufferedImage image, int x, int y) {
        var c = new Color(image.getRGB(x, y), true);
        return c.getRed() > 200 && c.getGreen() < 90 && c.getBlue() < 90;
    }

    private static boolean redNear(BufferedImage image, int x, int y, int radius) {
        for (int dy = -radius; dy <= radius; dy++) {
            for (int dx = -radius; dx <= radius; dx++) {
                if (x + dx >= 0 && y + dy >= 0 && x + dx < image.getWidth() && y + dy < image.getHeight() && red(image, x + dx, y + dy)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Drawn shape(WebShape.Type type, Point... points) {
        return new Drawn(type, List.of(points), 2, 0);
    }

    private static final Region FULL = new Region(0, 0, 100, 100);

    @Test
    void rectEdgeIsRedAndInteriorUntouched() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(100, 100), FULL, List.of(shape(WebShape.Type.RECT, new Point(20, 20), new Point(80, 70)))));

        assertThat(redNear(out, 50, 20, 1)).isTrue();
        assertThat(redNear(out, 20, 45, 1)).isTrue();
        assertThat(red(out, 50, 45)).isFalse();
        assertThat(red(out, 5, 5)).isFalse();
    }

    @Test
    void scalesCssToImagePixelsOnADoubleDensityImage() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(200, 200), FULL, List.of(shape(WebShape.Type.RECT, new Point(20, 20), new Point(80, 70)))));

        assertThat(redNear(out, 100, 40, 2)).isTrue();
        assertThat(redNear(out, 40, 90, 2)).isTrue();
        assertThat(red(out, 20, 20)).isFalse();
    }

    @Test
    void shiftsByTheRegionOrigin() throws IOException {
        var region = new Region(100, 200, 100, 100);

        var out = read(WebShotAnnotator.annotate(white(100, 100), region, List.of(shape(WebShape.Type.RECT, new Point(120, 220), new Point(180, 270)))));

        assertThat(redNear(out, 50, 20, 1)).isTrue();
    }

    @Test
    void drawsArrowHeadNearTheHeadPoint() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(100, 100), FULL, List.of(shape(WebShape.Type.ARROW, new Point(10, 50), new Point(80, 50)))));

        assertThat(redNear(out, 40, 50, 1)).isTrue();
        assertThat(redNear(out, 74, 45, 2)).isTrue();
        assertThat(redNear(out, 74, 55, 2)).isTrue();
        assertThat(red(out, 95, 50)).isFalse();
    }

    @Test
    void drawsFreehandPolylineThroughItsPoints() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(100, 100), FULL,
                List.of(shape(WebShape.Type.FREEHAND, new Point(10, 10), new Point(10, 60), new Point(60, 60)))));

        assertThat(redNear(out, 10, 35, 1)).isTrue();
        assertThat(redNear(out, 35, 60, 1)).isTrue();
        assertThat(red(out, 35, 35)).isFalse();
    }

    @Test
    void drawsEllipseAndRingAroundTheBox() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(100, 100), FULL, List.of(shape(WebShape.Type.ELLIPSE, new Point(20, 20), new Point(80, 80)),
                shape(WebShape.Type.RING, new Point(40, 40), new Point(60, 60)))));

        assertThat(redNear(out, 20, 50, 1)).isTrue();
        assertThat(redNear(out, 34, 50, 1)).isTrue();
        assertThat(red(out, 50, 50)).isFalse();
    }

    @Test
    void outlineGetsABadgeAndNothingLeavesTheImage() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(100, 100), FULL, List.of(Drawn.outline(-50, -50, 300, 300, 3),
                shape(WebShape.Type.RECT, new Point(Double.NaN, 1), new Point(500, 500)))));

        assertThat(out.getWidth()).isEqualTo(100);
        assertThat(redNear(out, 8, 8, 6)).isTrue();
        assertThat(red(out, 50, 50)).isFalse();
    }

    @Test
    void ignoresNonFinitePointsAndEmptyShapes() throws IOException {
        var out = read(WebShotAnnotator.annotate(white(50, 50), new Region(0, 0, 50, 50), List.of(
                shape(WebShape.Type.ARROW, new Point(Double.NaN, 0), new Point(Double.POSITIVE_INFINITY, 4)), shape(WebShape.Type.FREEHAND))));

        assertThat(red(out, 25, 25)).isFalse();
    }

    @Test
    void rejectsBytesThatAreNotAPng() {
        assertThatThrownBy(() -> WebShotAnnotator.annotate(new byte[] {1, 2, 3}, FULL, List.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
