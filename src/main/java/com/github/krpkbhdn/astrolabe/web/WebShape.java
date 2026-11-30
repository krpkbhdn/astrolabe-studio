package com.github.krpkbhdn.astrolabe.web;

import java.util.List;

/**
 * One drawn mark. {@code rel} holds fractions (u, v) of the anchor's border box, {@code doc} document CSS pixels; {@code covers} are
 * lite anchors of the elements the mark encloses.
 */
public record WebShape(Type type, ElementAnchor anchor, List<Point> rel, List<Point> doc, double width, List<ElementAnchor> covers) {

    public enum Type { FREEHAND, RECT, ELLIPSE, ARROW, RING }

    public record Point(double x, double y) {
    }

    public WebShape {
        rel = rel == null ? List.of() : List.copyOf(rel);
        doc = doc == null ? List.of() : List.copyOf(doc);
        covers = covers == null ? List.of() : List.copyOf(covers);
    }
}
