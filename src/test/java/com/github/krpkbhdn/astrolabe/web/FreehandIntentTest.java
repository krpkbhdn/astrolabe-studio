package com.github.krpkbhdn.astrolabe.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FreehandIntentTest {

    private static List<WebShape.Point> points(double... xy) {
        var list = new java.util.ArrayList<WebShape.Point>();
        for (int i = 0; i < xy.length; i += 2) {
            list.add(new WebShape.Point(xy[i], xy[i + 1]));
        }
        return list;
    }

    @Test
    void anXOverACardIsACrossOut() {
        assertThat(FreehandIntent.of(points(0, 0, 1, 1, 1, 0, 0, 1))).isEqualTo(FreehandIntent.CROSS_OUT);
    }

    @Test
    void aCornerToCornerDiagonalIsACrossOut() {
        assertThat(FreehandIntent.of(points(0, 0, 1, 1))).isEqualTo(FreehandIntent.CROSS_OUT);
    }

    @Test
    void aHorizontalLineThroughTheMiddleOfAHeadingIsAStrikeThrough() {
        assertThat(FreehandIntent.of(points(0, 0.5, 0.5, 0.52, 1, 0.5))).isEqualTo(FreehandIntent.STRIKE_THROUGH);
    }

    @Test
    void aHorizontalLineUnderALabelIsAnUnderline() {
        assertThat(FreehandIntent.of(points(0, 0.95, 0.5, 0.97, 1, 0.95))).isEqualTo(FreehandIntent.UNDERLINE);
    }

    @Test
    void aClosedLoopAroundAButtonIsACircle() {
        assertThat(FreehandIntent.of(points(-0.1, 0.5, 0.5, -0.2, 1.1, 0.5, 0.5, 1.2, -0.1, 0.52))).isEqualTo(FreehandIntent.CIRCLE_AROUND);
    }

    @Test
    void aSmallClosedLoopInsideTheBoxIsAttentionNotACrossOut() {
        assertThat(FreehandIntent.of(points(0.2, 0.5, 0.5, 0.2, 0.8, 0.5, 0.5, 0.8, 0.2, 0.52))).isEqualTo(FreehandIntent.CIRCLE_AROUND);
        assertThat(FreehandIntent.CIRCLE_AROUND.label()).contains("attention").doesNotContain("remove");
    }

    @Test
    void aZigzagOutsideTheBoxIsAScribble() {
        assertThat(FreehandIntent.of(points(3, 3, 4, 4, 3, 4, 4, 3))).isEqualTo(FreehandIntent.SCRIBBLE);
    }

    @Test
    void emptyAndSinglePointStrokesDoNotThrow() {
        assertThat(FreehandIntent.of(List.of())).isEqualTo(FreehandIntent.SCRIBBLE);
        assertThat(FreehandIntent.of(points(0.5, 0.5))).isEqualTo(FreehandIntent.SCRIBBLE);
    }

    @Test
    void rootAnchoredStrokesAreNormalisedByTheAnchorRect() {
        var anchor = new ElementAnchor("div", "/x", "div", null, new ElementAnchor.Rect(100, 200, 50, 40), "", "", "", Map.of());
        var shape = new WebShape(WebShape.Type.FREEHAND, anchor, List.of(), points(100, 200, 150, 240), 3, List.of());
        var noRect = new WebShape(WebShape.Type.FREEHAND, new ElementAnchor("div", "/x", "div", null, null, "", "", "", Map.of()), List.of(),
                points(100, 200, 150, 240), 3, List.of());

        assertThat(FreehandIntent.of(shape)).isEqualTo(FreehandIntent.CROSS_OUT);
        assertThat(FreehandIntent.of(noRect)).isEqualTo(FreehandIntent.SCRIBBLE);
    }
}
