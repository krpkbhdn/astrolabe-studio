package com.github.krpkbhdn.astrolabe.web;

/** The per-item annotation limits (shapes per drawing, covered elements per shape, targets per selection, points per freehand shape). */
public record AnnotationLimits(int maxShapes, int maxCovers, int maxTargets, int maxPoints) {
}
