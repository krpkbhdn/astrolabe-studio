package com.github.krpkbhdn.astrolabe.web;

import java.util.List;

/**
 * Advisory guess what a freehand stroke means, from its path against the anchor element's box (fractions u, v of the box; root-anchored
 * strokes have no rel, so the doc points are normalised by the anchor rect instead).
 */
public enum FreehandIntent {
    CROSS_OUT("crossing out (remove)"),
    STRIKE_THROUGH("strike-through (remove)"),
    UNDERLINE("underline"),
    CIRCLE_AROUND("circle around (focus)"),
    SCRIBBLE("scribble over");

    /** Cross-out: the stroke's box must cover this share of the anchor width and height. */
    static final double CROSS_MIN_COVER = 0.6;
    /** Cross-out by zigzag, X or scribble: at least this many direction changes along one axis. */
    static final int CROSS_MIN_TURNS = 2;
    /** A diagonal line counts as straight when its path is at most this many times its chord. */
    static final double STRAIGHT_MAX_RATIO = 1.1;
    /** Strike-through: share of the anchor width the stroke spans. */
    static final double STRIKE_MIN_WIDTH = 0.7;
    /** Strike-through and underline: the stroke's height is at most this share of the anchor height. */
    static final double HORIZONTAL_MAX_SPREAD = 0.2;
    /** Strike-through: mean v lies in this middle band (about 40 % of the height). */
    static final double STRIKE_BAND_MIN = 0.3;
    static final double STRIKE_BAND_MAX = 0.7;
    /** Underline: mean v lies in the bottom quarter (and just below it); it must span this share of the width. */
    static final double UNDERLINE_BAND_MIN = 0.75;
    static final double UNDERLINE_MIN_WIDTH = 0.3;
    /** Circle: start and end are within this share of the stroke box diagonal; the box encloses this share of the anchor. */
    static final double CLOSED_MAX_GAP = 0.15;
    static final double CIRCLE_MIN_COVER = 0.7;
    static final int MIN_POINTS = 2;
    static final int MIN_CLOSED_POINTS = 4;
    /** Movement below this (box fractions) does not count as a change of direction. */
    static final double TURN_EPSILON = 0.02;

    private final String label;

    FreehandIntent(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static FreehandIntent of(WebShape shape) {
        var anchor = shape.anchor();
        var points = shape.rel().size() >= MIN_POINTS ? shape.rel() : normalised(shape.doc(), anchor == null ? null : anchor.rect());
        return of(points);
    }

    /** Points are fractions of the anchor box. */
    static FreehandIntent of(List<WebShape.Point> input) {
        var points = input.stream().filter(p -> Double.isFinite(p.x()) && Double.isFinite(p.y())).toList();
        if (points.size() < MIN_POINTS) {
            return SCRIBBLE;
        }
        var minX = points.stream().mapToDouble(WebShape.Point::x).min().orElse(0);
        var maxX = points.stream().mapToDouble(WebShape.Point::x).max().orElse(0);
        var minY = points.stream().mapToDouble(WebShape.Point::y).min().orElse(0);
        var maxY = points.stream().mapToDouble(WebShape.Point::y).max().orElse(0);
        var coverW = overlapWithUnit(minX, maxX);
        var coverH = overlapWithUnit(minY, maxY);
        var first = points.get(0);
        var last = points.get(points.size() - 1);
        var gap = Math.hypot(last.x() - first.x(), last.y() - first.y());
        var diagonal = Math.hypot(maxX - minX, maxY - minY);
        var meanY = points.stream().mapToDouble(WebShape.Point::y).average().orElse(0);
        var spread = maxY - minY;

        if (points.size() >= MIN_CLOSED_POINTS && diagonal > 0 && gap <= CLOSED_MAX_GAP * diagonal
                && coverW >= CIRCLE_MIN_COVER && coverH >= CIRCLE_MIN_COVER) {
            return CIRCLE_AROUND;
        }
        if (coverW >= CROSS_MIN_COVER && coverH >= CROSS_MIN_COVER
                && (Math.max(turns(points, true), turns(points, false)) >= CROSS_MIN_TURNS || pathLength(points) <= STRAIGHT_MAX_RATIO * gap)) {
            return CROSS_OUT;
        }
        if (coverW >= STRIKE_MIN_WIDTH && spread <= HORIZONTAL_MAX_SPREAD && meanY >= STRIKE_BAND_MIN && meanY <= STRIKE_BAND_MAX) {
            return STRIKE_THROUGH;
        }
        if (coverW >= UNDERLINE_MIN_WIDTH && spread <= HORIZONTAL_MAX_SPREAD && meanY >= UNDERLINE_BAND_MIN) {
            return UNDERLINE;
        }
        return SCRIBBLE;
    }

    private static List<WebShape.Point> normalised(List<WebShape.Point> doc, ElementAnchor.Rect rect) {
        if (rect == null || !(rect.w() > 0) || !(rect.h() > 0)) {
            return List.of();
        }
        return doc.stream().map(p -> new WebShape.Point((p.x() - rect.x()) / rect.w(), (p.y() - rect.y()) / rect.h())).toList();
    }

    private static double overlapWithUnit(double min, double max) {
        return Math.max(0, Math.min(max, 1) - Math.max(min, 0));
    }

    /** Direction reversals along one axis; a move counts only once it exceeds the epsilon since the last counted point. */
    private static int turns(List<WebShape.Point> points, boolean horizontal) {
        var turns = 0;
        var direction = 0;
        var reference = horizontal ? points.get(0).x() : points.get(0).y();
        for (var point : points) {
            var value = horizontal ? point.x() : point.y();
            var delta = value - reference;
            if (Math.abs(delta) > TURN_EPSILON) {
                var sign = delta > 0 ? 1 : -1;
                if (direction != 0 && sign != direction) {
                    turns++;
                }
                direction = sign;
                reference = value;
            }
        }
        return turns;
    }

    private static double pathLength(List<WebShape.Point> points) {
        var length = 0.0;
        for (var i = 1; i < points.size(); i++) {
            length += Math.hypot(points.get(i).x() - points.get(i - 1).x(), points.get(i).y() - points.get(i - 1).y());
        }
        return length;
    }
}
