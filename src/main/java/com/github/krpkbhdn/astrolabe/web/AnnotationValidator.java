package com.github.krpkbhdn.astrolabe.web;

import java.util.List;
import java.util.Objects;

/** The trust boundary for drawn marks and selections: kinds, counts, finite and bounded coordinates, comment length. */
class AnnotationValidator {

    private static final double MAX_WIDTH_CSS = 100;
    private static final double MAX_DOC_COORDINATE = 1e6;

    private final WebReviewProperties properties;

    AnnotationValidator(WebReviewProperties properties) {
        this.properties = properties;
    }

    AnnotationLimits limits() {
        return new AnnotationLimits(properties.maxShapes(), properties.maxCovers(), properties.maxTargets(), properties.maxFreehandPoints(),
                properties.maxRel());
    }

    void requireAnnotation(WebItemKind kind, List<WebShape> shapes, List<ElementAnchor> targets) {
        if (kind == null || shapes == null || targets == null || shapes.stream().anyMatch(Objects::isNull) || targets.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("The item needs a kind, shapes and targets (possibly empty).");
        }
        if (shapes.size() > properties.maxShapes() || targets.size() > properties.maxTargets()) {
            throw new IllegalArgumentException("Too many shapes or targets.");
        }
        if (kind == WebItemKind.DRAWING && shapes.isEmpty() || kind == WebItemKind.SELECTION && targets.isEmpty()) {
            throw new IllegalArgumentException("A " + kind + " item needs " + (kind == WebItemKind.DRAWING ? "a shape." : "a target."));
        }
        shapes.forEach(this::requireShape);
    }

    void requireComment(String comment) {
        if (comment == null) {
            throw new IllegalArgumentException("The comment must not be null.");
        }
        if (comment.length() > properties.maxCommentChars()) {
            throw new IllegalArgumentException("The comment is longer than " + properties.maxCommentChars() + " characters.");
        }
    }

    private void requireShape(WebShape shape) {
        if (shape.type() == null || shape.anchor() == null || !(shape.width() >= 0 && shape.width() <= MAX_WIDTH_CSS)
                || shape.covers().size() > properties.maxCovers() || shape.covers().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("A shape needs a type, an anchor, a width of 0 to " + MAX_WIDTH_CSS + " and at most "
                    + properties.maxCovers() + " covered elements.");
        }
        // Root-anchored shapes have no relative points (the page draws them from doc), so each list is empty or complete, never both empty.
        var needed = shape.type() != WebShape.Type.RING;
        if (!validCount(shape.type(), shape.rel().size()) || !validCount(shape.type(), shape.doc().size())
                || needed && shape.rel().isEmpty() && shape.doc().isEmpty()) {
            throw new IllegalArgumentException("A " + shape.type() + " shape has an invalid number of points.");
        }
        if (shape.rel().stream().anyMatch(p -> !inside(p, properties.maxRel())) || shape.doc().stream().anyMatch(p -> !inside(p, MAX_DOC_COORDINATE))) {
            throw new IllegalArgumentException("Shape points must be finite, relative ones within " + properties.maxRel() + " and document ones within "
                    + MAX_DOC_COORDINATE + ".");
        }
    }

    private boolean validCount(WebShape.Type type, int count) {
        return switch (type) {
            case RECT, ELLIPSE, ARROW -> count == 0 || count == 2;
            case FREEHAND -> count <= properties.maxFreehandPoints();
            case RING -> count == 0;
        };
    }

    private static boolean inside(WebShape.Point p, double bound) {
        return p != null && Double.isFinite(p.x()) && Double.isFinite(p.y()) && Math.abs(p.x()) <= bound && Math.abs(p.y()) <= bound;
    }
}
