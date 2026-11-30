package com.github.krpkbhdn.astrolabe.web;

import java.util.List;

/**
 * {@code n} is the display number: unique among the project's existing items at creation time, so it may be reused after the highest
 * item is deleted. {@code screenshotFile} is null until one is saved; {@code viewport} is null for items left before it was recorded.
 */
public record WebItem(long id, long revisionId, long pageId, int n, ElementAnchor anchor, String comment, List<StyleChange> styleChanges,
        WebItemStatus status, String screenshotFile, WebViewport viewport, WebItemKind kind, List<WebShape> shapes,
        List<ElementAnchor> targets) {

    public WebItem {
        styleChanges = styleChanges == null ? List.of() : List.copyOf(styleChanges);
        kind = kind == null ? WebItemKind.ELEMENT : kind;
        shapes = shapes == null ? List.of() : List.copyOf(shapes);
        targets = targets == null ? List.of() : List.copyOf(targets);
    }

    public WebItem(long id, long revisionId, long pageId, int n, ElementAnchor anchor, String comment, List<StyleChange> styleChanges,
            WebItemStatus status, String screenshotFile, WebViewport viewport) {
        this(id, revisionId, pageId, n, anchor, comment, styleChanges, status, screenshotFile, viewport, WebItemKind.ELEMENT, List.of(), List.of());
    }
}
