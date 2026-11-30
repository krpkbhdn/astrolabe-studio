package com.github.krpkbhdn.astrolabe.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class AnnotationValidatorTest {

    private final AnnotationValidator validator = new AnnotationValidator(new WebReviewProperties(600, List.of("display"), 1024, 3));

    private static ElementAnchor anchor() {
        return new ElementAnchor("button.save", "/html/body/button", "button", null, new ElementAnchor.Rect(1, 2, 3, 4), "", "Save", "<button>",
                Map.of("display", "block"));
    }

    private static List<WebShape.Point> points(int count) {
        return IntStream.range(0, count).mapToObj(i -> new WebShape.Point(i * 0.1, 0.5)).toList();
    }

    private static WebShape shape(WebShape.Type type, List<WebShape.Point> rel, List<WebShape.Point> doc) {
        return new WebShape(type, anchor(), rel, doc, 3, List.of());
    }

    private void drawing(WebShape... shapes) {
        validator.requireAnnotation(WebItemKind.DRAWING, List.of(shapes), List.of());
    }

    @Test
    void limitsCarryEveryConfiguredBound() {
        assertThat(validator.limits()).isEqualTo(new AnnotationLimits(20, 10, 200, 512, 20));
    }

    @Test
    void acceptsRelOrDocPointsOfTheRightCount() {
        assertThatCode(() -> drawing(shape(WebShape.Type.ARROW, points(2), List.of()), shape(WebShape.Type.RECT, List.of(), points(2)),
                shape(WebShape.Type.ARROW, points(2), points(2)), shape(WebShape.Type.FREEHAND, List.of(), points(512)),
                shape(WebShape.Type.RING, List.of(), List.of()))).doesNotThrowAnyException();
    }

    @Test
    void rejectsAShapeWhoseRelAndDocDisagreeOnTheCount() {
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.ARROW, points(2), points(1)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, points(1), points(2)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsMissingOrMiscountedPoints() {
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, List.of(), List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.FREEHAND, List.of(), List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, points(3), points(3)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RING, points(1), List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.FREEHAND, points(513), List.of()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNonFiniteAndOutOfRangeCoordinates() {
        var nan = List.of(new WebShape.Point(Double.NaN, 0), new WebShape.Point(1, 1));
        var farRel = List.of(new WebShape.Point(21, 0), new WebShape.Point(1, 1));
        var farDoc = List.of(new WebShape.Point(2e6, 0), new WebShape.Point(1, 1));

        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, nan, List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, farRel, List.of()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, List.of(), nan))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> drawing(shape(WebShape.Type.RECT, List.of(), farDoc))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABadWidth() {
        for (var width : new double[] {-1, 101, Double.NaN, Double.POSITIVE_INFINITY}) {
            var shape = new WebShape(WebShape.Type.RING, anchor(), List.of(), List.of(), width, List.of());
            assertThatThrownBy(() -> drawing(shape)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsTooManyCoversShapesAndTargets() {
        var manyCovers = new WebShape(WebShape.Type.RING, anchor(), List.of(), List.of(), 1, Collections.nCopies(11, anchor()));

        assertThatThrownBy(() -> drawing(manyCovers)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.requireAnnotation(WebItemKind.DRAWING,
                Collections.nCopies(21, shape(WebShape.Type.RING, List.of(), List.of())), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.requireAnnotation(WebItemKind.SELECTION, List.of(), Collections.nCopies(201, anchor())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void requiresShapesForDrawingsAndTargetsForSelections() {
        assertThatThrownBy(() -> validator.requireAnnotation(WebItemKind.DRAWING, List.of(), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.requireAnnotation(WebItemKind.SELECTION, List.of(), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.requireAnnotation(null, List.of(), List.of())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void capsTheCommentLength() {
        assertThatCode(() -> validator.requireComment("x".repeat(4000))).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.requireComment("x".repeat(4001))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> validator.requireComment(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
