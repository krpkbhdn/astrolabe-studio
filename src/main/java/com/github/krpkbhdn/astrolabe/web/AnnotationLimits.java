package com.github.krpkbhdn.astrolabe.web;

/**
 * The annotation limits the service enforces, read from {@link WebReviewProperties}: shapes per drawing, covered elements per shape,
 * targets per selection, points per freehand shape and the largest relative coordinate.
 */
public record AnnotationLimits(int maxShapes, int maxCovers, int maxTargets, int maxPoints, double maxRel) {
}
