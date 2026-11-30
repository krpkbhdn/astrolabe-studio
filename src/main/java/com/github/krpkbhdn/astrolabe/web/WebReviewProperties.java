package com.github.krpkbhdn.astrolabe.web;

import static com.github.krpkbhdn.astrolabe.config.PropertyRules.positive;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tunables of the web review: how much page markup reaches the feedback, screenshot and revision limits, how many browsers stay alive
 * and how long an idle one is kept, and how long approved revisions are kept (PENDING and SENT ones are never pruned).
 */
@ConfigurationProperties("astrolabe.web-review")
public record WebReviewProperties(@DefaultValue("" + WebReviewProperties.DEFAULT_OUTER_HTML_LIMIT) int outerHtmlLimit,
        @DefaultValue({"display", "position", "width", "height", "margin-top", "margin-right", "margin-bottom", "margin-left",
                "padding-top", "padding-right", "padding-bottom", "padding-left",
                "border-top-width", "border-right-width", "border-bottom-width", "border-left-width",
                "color", "background-color", "font-family", "font-size", "font-weight", "line-height", "opacity", "z-index", "overflow",
                "flex-direction", "gap"}) List<String> computedKeys,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_SCREENSHOT_BYTES) long maxScreenshotBytes,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_ITEMS_PER_REVISION) int maxItemsPerRevision,
        @DefaultValue(WebReviewProperties.DEFAULT_RETENTION_DAYS + "d") Duration retention, @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_LIVE_BROWSERS) int maxLiveBrowsers,
        @DefaultValue(WebReviewProperties.DEFAULT_IDLE_BROWSER_TTL_MINUTES + "m") Duration idleBrowserTtl,
        @DefaultValue(WebReviewProperties.DEFAULT_SCREENSHOT_TIMEOUT_SECONDS + "s") Duration screenshotTimeout,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_PAGES_PER_PROJECT) int maxPagesPerProject,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_SHAPES) int maxShapes, @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_TARGETS) int maxTargets,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_COVERS) int maxCovers, @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_FREEHAND_POINTS) int maxFreehandPoints,
        @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_REL) double maxRel, @DefaultValue("" + WebReviewProperties.DEFAULT_MAX_COMMENT_CHARS) int maxCommentChars,
        @DefaultValue("" + WebReviewProperties.DEFAULT_SHOT_SHORT_SIDE) int shotShortSide,
        @DefaultValue("" + WebReviewProperties.DEFAULT_SHOT_LONG_SIDE) int shotLongSide,
        @DefaultValue("" + WebReviewProperties.DEFAULT_SHOT_WARN_COUNT) int shotWarnCount,
        @DefaultValue(WebReviewProperties.DEFAULT_SHOT_FRAME_WAIT_MILLIS + "ms") Duration shotFrameWait) {

    public static final int DEFAULT_OUTER_HTML_LIMIT = 600;
    public static final long DEFAULT_MAX_SCREENSHOT_BYTES = 5_242_880L;
    public static final int DEFAULT_MAX_ITEMS_PER_REVISION = 200;
    public static final int DEFAULT_MAX_PAGES_PER_PROJECT = 200;
    public static final int DEFAULT_RETENTION_DAYS = 30;
    public static final int DEFAULT_MAX_LIVE_BROWSERS = 3;
    public static final int DEFAULT_IDLE_BROWSER_TTL_MINUTES = 10;
    public static final int DEFAULT_SCREENSHOT_TIMEOUT_SECONDS = 20;
    /** Also the default of the browser host when it is opened without the configured value. */
    public static final Duration DEFAULT_SCREENSHOT_TIMEOUT = Duration.ofSeconds(DEFAULT_SCREENSHOT_TIMEOUT_SECONDS);
    public static final int DEFAULT_MAX_SHAPES = 20;
    public static final int DEFAULT_MAX_TARGETS = 200;
    public static final int DEFAULT_MAX_COVERS = 10;
    public static final int DEFAULT_MAX_FREEHAND_POINTS = 512;
    public static final double DEFAULT_MAX_REL = 20;
    public static final int DEFAULT_MAX_COMMENT_CHARS = 4000;
    public static final int DEFAULT_SHOT_SHORT_SIDE = 768;
    public static final int DEFAULT_SHOT_LONG_SIDE = 1568;
    public static final int DEFAULT_SHOT_WARN_COUNT = 50;
    public static final int DEFAULT_SHOT_FRAME_WAIT_MILLIS = 500;
    private static final Duration DEFAULT_SHOT_FRAME_WAIT = Duration.ofMillis(DEFAULT_SHOT_FRAME_WAIT_MILLIS);

    @ConstructorBinding
    public WebReviewProperties {
        positive("astrolabe.web-review.outer-html-limit", outerHtmlLimit);
        positive("astrolabe.web-review.max-screenshot-bytes", maxScreenshotBytes);
        positive("astrolabe.web-review.max-items-per-revision", maxItemsPerRevision);
        positive("astrolabe.web-review.retention", retention);
        positive("astrolabe.web-review.max-live-browsers", maxLiveBrowsers);
        positive("astrolabe.web-review.idle-browser-ttl", idleBrowserTtl);
        positive("astrolabe.web-review.screenshot-timeout", screenshotTimeout);
        positive("astrolabe.web-review.max-pages-per-project", maxPagesPerProject);
        positive("astrolabe.web-review.max-shapes", maxShapes);
        positive("astrolabe.web-review.max-targets", maxTargets);
        positive("astrolabe.web-review.max-covers", maxCovers);
        positive("astrolabe.web-review.max-freehand-points", maxFreehandPoints);
        if (!(maxRel > 0)) {
            throw new IllegalArgumentException("astrolabe.web-review.max-rel must be positive, got: " + maxRel);
        }
        positive("astrolabe.web-review.max-comment-chars", maxCommentChars);
        positive("astrolabe.web-review.shot-short-side", shotShortSide);
        positive("astrolabe.web-review.shot-long-side", shotLongSide);
        positive("astrolabe.web-review.shot-warn-count", shotWarnCount);
        positive("astrolabe.web-review.shot-frame-wait", shotFrameWait);
        computedKeys = List.copyOf(computedKeys);
    }

    /** The limits with the default retention and browser settings. */
    public WebReviewProperties(int outerHtmlLimit, List<String> computedKeys, long maxScreenshotBytes, int maxItemsPerRevision) {
        this(outerHtmlLimit, computedKeys, maxScreenshotBytes, maxItemsPerRevision, Duration.ofDays(DEFAULT_RETENTION_DAYS), DEFAULT_MAX_LIVE_BROWSERS,
                Duration.ofMinutes(DEFAULT_IDLE_BROWSER_TTL_MINUTES), DEFAULT_SCREENSHOT_TIMEOUT, DEFAULT_MAX_PAGES_PER_PROJECT,
                DEFAULT_MAX_SHAPES, DEFAULT_MAX_TARGETS, DEFAULT_MAX_COVERS, DEFAULT_MAX_FREEHAND_POINTS, DEFAULT_MAX_REL, DEFAULT_MAX_COMMENT_CHARS,
                DEFAULT_SHOT_SHORT_SIDE, DEFAULT_SHOT_LONG_SIDE, DEFAULT_SHOT_WARN_COUNT, DEFAULT_SHOT_FRAME_WAIT);
    }

    /** The form without the screenshot tunables. */
    public WebReviewProperties(int outerHtmlLimit, List<String> computedKeys, long maxScreenshotBytes, int maxItemsPerRevision,
                               Duration retention, int maxLiveBrowsers, Duration idleBrowserTtl, Duration screenshotTimeout, int maxPagesPerProject,
                               int maxShapes, int maxTargets, int maxCovers, int maxFreehandPoints, double maxRel, int maxCommentChars) {
        this(outerHtmlLimit, computedKeys, maxScreenshotBytes, maxItemsPerRevision, retention, maxLiveBrowsers, idleBrowserTtl, screenshotTimeout,
                maxPagesPerProject, maxShapes, maxTargets, maxCovers, maxFreehandPoints, maxRel, maxCommentChars,
                DEFAULT_SHOT_SHORT_SIDE, DEFAULT_SHOT_LONG_SIDE, DEFAULT_SHOT_WARN_COUNT, DEFAULT_SHOT_FRAME_WAIT);
    }

    /** The 9-argument form with the default annotation limits. */
    public WebReviewProperties(int outerHtmlLimit, List<String> computedKeys, long maxScreenshotBytes, int maxItemsPerRevision,
                               Duration retention, int maxLiveBrowsers, Duration idleBrowserTtl, Duration screenshotTimeout, int maxPagesPerProject) {
        this(outerHtmlLimit, computedKeys, maxScreenshotBytes, maxItemsPerRevision, retention, maxLiveBrowsers, idleBrowserTtl, screenshotTimeout,
                maxPagesPerProject, DEFAULT_MAX_SHAPES, DEFAULT_MAX_TARGETS, DEFAULT_MAX_COVERS, DEFAULT_MAX_FREEHAND_POINTS, DEFAULT_MAX_REL, DEFAULT_MAX_COMMENT_CHARS,
                DEFAULT_SHOT_SHORT_SIDE, DEFAULT_SHOT_LONG_SIDE, DEFAULT_SHOT_WARN_COUNT, DEFAULT_SHOT_FRAME_WAIT);
    }
}
