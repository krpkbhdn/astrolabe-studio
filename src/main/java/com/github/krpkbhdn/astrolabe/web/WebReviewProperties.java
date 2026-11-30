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
public record WebReviewProperties(@DefaultValue("600") int outerHtmlLimit,
        @DefaultValue({"display", "position", "width", "height", "margin-top", "margin-right", "margin-bottom", "margin-left",
                "padding-top", "padding-right", "padding-bottom", "padding-left",
                "border-top-width", "border-right-width", "border-bottom-width", "border-left-width",
                "color", "background-color", "font-family", "font-size", "font-weight", "line-height", "opacity", "z-index", "overflow",
                "flex-direction", "gap"}) List<String> computedKeys,
        @DefaultValue("5242880") long maxScreenshotBytes, @DefaultValue("200") int maxItemsPerRevision,
        @DefaultValue("30d") Duration retention, @DefaultValue("3") int maxLiveBrowsers, @DefaultValue("10m") Duration idleBrowserTtl,
        @DefaultValue("20s") Duration screenshotTimeout, @DefaultValue("200") int maxPagesPerProject,
        @DefaultValue("20") int maxShapes, @DefaultValue("200") int maxTargets, @DefaultValue("10") int maxCovers,
        @DefaultValue("512") int maxFreehandPoints, @DefaultValue("20") double maxRel, @DefaultValue("4000") int maxCommentChars) {

    private static final int DEFAULT_MAX_PAGES_PER_PROJECT = 200;
    private static final Duration DEFAULT_RETENTION = Duration.ofDays(30);
    /** Also the default of the browser host when it is opened without the configured value. */
    public static final Duration DEFAULT_SCREENSHOT_TIMEOUT = Duration.ofSeconds(20);
    private static final int DEFAULT_MAX_LIVE_BROWSERS = 3;
    private static final int DEFAULT_MAX_SHAPES = 20;
    private static final int DEFAULT_MAX_TARGETS = 200;
    private static final int DEFAULT_MAX_COVERS = 10;
    private static final int DEFAULT_MAX_FREEHAND_POINTS = 512;
    private static final double DEFAULT_MAX_REL = 20;
    private static final int DEFAULT_MAX_COMMENT_CHARS = 4000;
    private static final Duration DEFAULT_IDLE_BROWSER_TTL = Duration.ofMinutes(10);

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
        computedKeys = List.copyOf(computedKeys);
    }

    /** The limits with the default retention and browser settings. */
    public WebReviewProperties(int outerHtmlLimit, List<String> computedKeys, long maxScreenshotBytes, int maxItemsPerRevision) {
        this(outerHtmlLimit, computedKeys, maxScreenshotBytes, maxItemsPerRevision, DEFAULT_RETENTION, DEFAULT_MAX_LIVE_BROWSERS,
                DEFAULT_IDLE_BROWSER_TTL, DEFAULT_SCREENSHOT_TIMEOUT, DEFAULT_MAX_PAGES_PER_PROJECT,
                DEFAULT_MAX_SHAPES, DEFAULT_MAX_TARGETS, DEFAULT_MAX_COVERS, DEFAULT_MAX_FREEHAND_POINTS, DEFAULT_MAX_REL, DEFAULT_MAX_COMMENT_CHARS);
    }

    /** The 9-argument form with the default annotation limits. */
    public WebReviewProperties(int outerHtmlLimit, List<String> computedKeys, long maxScreenshotBytes, int maxItemsPerRevision,
                               Duration retention, int maxLiveBrowsers, Duration idleBrowserTtl, Duration screenshotTimeout, int maxPagesPerProject) {
        this(outerHtmlLimit, computedKeys, maxScreenshotBytes, maxItemsPerRevision, retention, maxLiveBrowsers, idleBrowserTtl, screenshotTimeout,
                maxPagesPerProject, DEFAULT_MAX_SHAPES, DEFAULT_MAX_TARGETS, DEFAULT_MAX_COVERS, DEFAULT_MAX_FREEHAND_POINTS, DEFAULT_MAX_REL, DEFAULT_MAX_COMMENT_CHARS);
    }
}
