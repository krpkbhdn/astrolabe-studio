package com.github.krpkbhdn.astrolabe.web;

import com.github.krpkbhdn.astrolabe.review.ReviewStatus;
import com.github.krpkbhdn.astrolabe.web.WebReviewRepository.ItemRef;
import com.github.krpkbhdn.astrolabe.workspace.ChangeListeners;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Web review: picked page elements with comments and CSS changes, grouped into numbered revisions that are sent to an agent.
 * Files are touched only after the database change committed, best effort, so a failure never leaves a row without its bookkeeping.
 */
@Service
@EnableConfigurationProperties(WebReviewProperties.class)
public class WebReviewService {

    private static final Logger LOG = LoggerFactory.getLogger(WebReviewService.class);

    private final WebReviewRepository repository;
    private final TransactionTemplate transaction;
    private final WebReviewProperties properties;
    private final WebScreenshotStore screenshots;
    private final WebFeedbackWriter feedbackWriter;
    private final ChangeListeners listeners = new ChangeListeners("Web review");
    private final ReentrantLock itemLock = new ReentrantLock();

    public WebReviewService(JdbcClient jdbc, TransactionTemplate transaction, WebReviewProperties properties, WebScreenshotStore screenshots,
                            WebFeedbackWriter feedbackWriter) {
        this.repository = new WebReviewRepository(jdbc);
        this.transaction = transaction;
        this.properties = properties;
        this.screenshots = screenshots;
        this.feedbackWriter = feedbackWriter;
    }

    public BrowserLimits browserLimits() {
        return new BrowserLimits(properties.maxLiveBrowsers(), properties.idleBrowserTtl());
    }

    /** The annotation limits the page editor must respect; read from the service so the UI never mirrors the constants. */
    public AnnotationLimits annotationLimits() {
        return new AnnotationLimits(properties.maxShapes(), properties.maxCovers(), properties.maxTargets(), properties.maxFreehandPoints());
    }

    public Duration screenshotTimeout() {
        return properties.screenshotTimeout();
    }

    /** The project's PENDING revision, created when missing; there is never more than one. */
    public WebRevision currentRevision(long projectId) {
        var existing = repository.pendingRevision(projectId);
        if (existing.isPresent()) {
            return existing.get();
        }
        var revision = transaction.execute(status -> repository.pendingOrNewRevision(projectId));
        listeners.fire();
        return revision;
    }

    public List<WebRevision> revisions(long projectId) {
        return repository.revisions(projectId);
    }

    public Optional<WebRevision> findRevision(long revisionId) {
        return repository.findRevision(revisionId);
    }

    /** Overlay items of one page: OPEN, SENT and DONE of every revision. */
    public List<WebItem> items(long projectId, String pageKey) {
        return repository.overlayItems(projectId, pageKey);
    }

    public List<WebItem> allItems(long revisionId) {
        return repository.revisionItems(revisionId);
    }

    /** Pages ordered by last visit, the most recently visited last. */
    public List<WebPage> pages(long projectId) {
        return repository.pages(projectId);
    }

    /** Records a visit: upserts the page with its real URL and title and moves it last; listeners fire only for a new page or a changed URL or title. */
    public void touchPage(long projectId, String url, String title) {
        var pageKey = PageKey.of(url);
        var changed = transaction.execute(status -> {
            var upsert = repository.upsertPage(projectId, pageKey, url.strip(), title == null ? "" : title);
            if (upsert.changed()) {
                repository.prunePages(projectId, properties.maxPagesPerProject());
            }
            return upsert.changed();
        });
        if (changed) {
            listeners.fire();
        }
    }

    public WebItem addItem(long projectId, String url, String title, ElementAnchor anchor, String comment, List<StyleChange> changes) {
        return addItem(projectId, url, title, anchor, comment, changes, null);
    }

    /**
     * @param viewport where the item was left, null when unknown
     * @throws IllegalArgumentException for a URL that is not http, https or file, or when the pending revision is full
     */
    public WebItem addItem(long projectId, String url, String title, ElementAnchor anchor, String comment, List<StyleChange> changes,
            WebViewport viewport) {
        return addItem(projectId, url, title, anchor, comment, changes, viewport, WebItemKind.ELEMENT, List.of(), List.of());
    }

    /**
     * @param anchor the element for ELEMENT, the first shape's anchor for DRAWING, the common ancestor of the targets for SELECTION
     * @throws IllegalArgumentException also for a kind without its shapes or targets, or shapes with bad points or counts
     */
    public WebItem addItem(long projectId, String url, String title, ElementAnchor anchor, String comment, List<StyleChange> changes,
            WebViewport viewport, WebItemKind kind, List<WebShape> shapes, List<ElementAnchor> targets) {
        requireContent(anchor, comment, changes);
        requireAnnotation(kind, shapes, targets);
        var pageKey = PageKey.of(url);
        WebItem item;
        itemLock.lock();
        try {
            item = transaction.execute(status -> {
                var revision = repository.pendingOrNewRevision(projectId);
                requireRoom(revision.id());
                var page = repository.upsertPage(projectId, pageKey, url.strip(), title == null ? "" : title);
                return repository.insertItem(projectId, revision.id(), page.id(), anchor, comment, changes, viewport, kind, shapes, targets);
            });
        } finally {
            itemLock.unlock();
        }
        listeners.fire();
        return item;
    }

    /** @throws IllegalArgumentException for an unknown item @throws IllegalStateException when the item is not OPEN */
    public void updateItem(long itemId, String comment, List<StyleChange> changes) {
        requireContent(comment, changes);
        transaction.executeWithoutResult(status -> {
            var ref = repository.itemRef(itemId).orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
            if (ref.status() != WebItemStatus.OPEN) {
                throw new IllegalStateException("Only an open item can be edited.");
            }
            repository.updateContent(itemId, comment, changes);
        });
        listeners.fire();
    }

    /**
     * Replaces the shapes of an OPEN DRAWING item of a PENDING revision (a merged or redrawn mark); the anchor becomes the first shape's.
     * @throws IllegalArgumentException for an unknown item or shapes that fail the creation checks
     * @throws IllegalStateException when the item is not an OPEN DRAWING of a PENDING revision
     */
    public WebItem updateDrawing(long itemId, List<WebShape> shapes) {
        requireAnnotation(WebItemKind.DRAWING, shapes, List.of());
        itemLock.lock();
        try {
            var result = transaction.execute(status -> {
                var current = requireEditable(itemId);
                if (current.kind() != WebItemKind.DRAWING) {
                    throw new IllegalStateException("Only a drawing has shapes to replace.");
                }
                var ref = repository.itemRef(itemId).orElseThrow();
                repository.updateShapes(itemId, shapes.get(0).anchor(), shapes);
                return new Edited(repository.findItem(itemId).orElseThrow(), List.of(ref));
            });
            dropScreenshots(result.refs());
            listeners.fire();
            return result.item();
        } finally {
            itemLock.unlock();
        }
    }

    /**
     * Merges drawings in one transaction: the target takes the shapes and comment, the absorbed items are deleted and the target's now
     * stale screenshot is dropped. Nothing changes unless every absorbed item is an OPEN DRAWING of the target's revision.
     * @throws IllegalArgumentException for an unknown target, bad shapes or a too long comment
     * @throws IllegalStateException when the target is not editable or an absorbed item is not mergeable
     */
    public WebItem mergeDrawings(long targetId, List<WebShape> shapes, String comment, List<Long> absorbedIds) {
        requireAnnotation(WebItemKind.DRAWING, shapes, List.of());
        requireComment(comment);
        if (absorbedIds == null || absorbedIds.stream().anyMatch(Objects::isNull) || absorbedIds.contains(targetId)) {
            throw new IllegalArgumentException("The absorbed items must be other items than the target.");
        }
        itemLock.lock();
        try {
            var result = transaction.execute(status -> {
                var target = requireEditable(targetId);
                if (target.kind() != WebItemKind.DRAWING) {
                    throw new IllegalStateException("Only a drawing has shapes to replace.");
                }
                var refs = new ArrayList<ItemRef>();
                refs.add(repository.itemRef(targetId).orElseThrow());
                for (var absorbedId : new LinkedHashSet<>(absorbedIds)) {
                    var absorbed = repository.findItem(absorbedId).orElseThrow(() -> new IllegalStateException("Item not mergeable: " + absorbedId));
                    if (absorbed.status() != WebItemStatus.OPEN || absorbed.kind() != WebItemKind.DRAWING || absorbed.revisionId() != target.revisionId()) {
                        throw new IllegalStateException("Item not mergeable: " + absorbedId);
                    }
                    refs.add(repository.itemRef(absorbedId).orElseThrow());
                    repository.deleteItem(absorbedId);
                }
                repository.updateShapes(targetId, shapes.get(0).anchor(), shapes);
                repository.updateComment(targetId, comment);
                return new Edited(repository.findItem(targetId).orElseThrow(), refs);
            });
            dropScreenshots(result.refs());
            listeners.fire();
            return result.item();
        } finally {
            itemLock.unlock();
        }
    }

    private void dropScreenshots(List<ItemRef> refs) {
        refs.forEach(ref -> bestEffort(() -> screenshots.delete(ref.projectId(), ref.revisionId(), ref.n())));
    }

    /**
     * Sets the comment of an OPEN item of a PENDING revision, blank allowed only for DRAWING and SELECTION (auto-saved marks start without one); style changes stay.
     * @throws IllegalArgumentException for an unknown item or a null comment @throws IllegalStateException when the item is not editable
     */
    public WebItem updateComment(long itemId, String comment) {
        requireComment(comment);
        var item = transaction.execute(status -> {
            if (requireEditable(itemId).kind() == WebItemKind.ELEMENT && comment.isBlank()) {
                throw new IllegalArgumentException("An element item needs a comment.");
            }
            repository.updateComment(itemId, comment);
            return repository.findItem(itemId).orElseThrow();
        });
        listeners.fire();
        return item;
    }

    private WebItem requireEditable(long itemId) {
        var item = repository.findItem(itemId).orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
        if (item.status() != WebItemStatus.OPEN || !repository.isPending(item.revisionId())) {
            throw new IllegalStateException("Only an open item of the pending revision can be edited.");
        }
        return item;
    }

    /**
     * User-driven moves only: any item can be dismissed or reopened (OPEN, which moves an item of an older revision into the current PENDING
     * one); SENT and DONE are set by {@link #prepareFeedback} and {@link #approve} alone.
     * @throws IllegalStateException for a request to set SENT or DONE
     */
    public void setStatus(long itemId, WebItemStatus status) {
        if (status != WebItemStatus.OPEN && status != WebItemStatus.DISMISSED) {
            throw new IllegalStateException("An item becomes " + status + " only by sending or approving its revision.");
        }
        itemLock.lock();
        try {
            var move = transaction.execute(s -> {
                var ref = repository.itemRef(itemId).orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
                if (ref.status() == status) {
                    return Optional.<ScreenshotMove>empty();
                }
                var revisionId = ref.revisionId();
                Optional<ScreenshotMove> moved = Optional.empty();
                if (status == WebItemStatus.OPEN && !repository.isPending(revisionId)) {
                    revisionId = repository.pendingOrNewRevision(ref.projectId()).id();
                    requireRoom(revisionId);
                    moved = Optional.of(new ScreenshotMove(ref, revisionId));
                }
                repository.moveAndSetStatus(itemId, status, revisionId);
                return moved;
            });
            move.ifPresent(m -> bestEffort(() -> screenshots.move(m.ref().projectId(), m.ref().revisionId(), m.toRevisionId(), m.ref().n())));
        } finally {
            itemLock.unlock();
        }
        listeners.fire();
    }

    public void deleteItem(long itemId) {
        deleteChecked(null, itemId);
    }

    /** @throws IllegalArgumentException for an unknown item or one of another project @throws IllegalStateException when the item is not OPEN */
    public void deleteItem(long projectId, long itemId) {
        deleteChecked(projectId, itemId);
    }

    private void deleteChecked(Long requiredProjectId, long itemId) {
        var deleted = false;
        itemLock.lock();
        try {
            var ref = repository.itemRef(itemId);
            if (requiredProjectId != null) {
                var owned = ref.filter(r -> r.projectId() == requiredProjectId)
                        .orElseThrow(() -> new IllegalArgumentException("Item not found in the project: " + itemId));
                if (owned.status() != WebItemStatus.OPEN) {
                    throw new IllegalStateException("Only an open item can be deleted here.");
                }
            }
            if (ref.isPresent() && Boolean.TRUE.equals(transaction.execute(status -> repository.deleteItem(itemId)))) {
                bestEffort(() -> screenshots.delete(ref.get().projectId(), ref.get().revisionId(), ref.get().n()));
                deleted = true;
            }
        } finally {
            itemLock.unlock();
        }
        if (deleted) {
            listeners.fire();
        }
    }

    /**
     * Held under the item lock so a concurrent delete cannot leave an orphan file or a stale image under a reused number.
     * @throws IllegalArgumentException when the bytes are not a PNG or too large, or the item is gone
     */
    public void saveScreenshot(long itemId, byte[] png) {
        itemLock.lock();
        try {
            var ref = repository.itemRef(itemId).orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));
            var file = screenshots.save(ref.projectId(), ref.revisionId(), ref.n(), png);
            repository.setScreenshot(itemId, file);
        } finally {
            itemLock.unlock();
        }
        listeners.fire();
    }

    /**
     * In one transaction: marks exactly the OPEN items it read and the revision SENT, then writes the markdown from that same list, so a
     * failed write rolls everything back and an item added meanwhile lands in the next revision.
     * @throws IllegalStateException when the revision is not PENDING (e.g. already sent)
     * @throws IllegalArgumentException for an unknown revision or one without open items
     */
    public WebFeedback prepareFeedback(long revisionId) {
        var feedback = transaction.execute(status -> {
            var revision = repository.findRevision(revisionId).orElseThrow(() -> new IllegalArgumentException("Revision not found: " + revisionId));
            if (revision.status() != ReviewStatus.PENDING) {
                throw new IllegalStateException("Revision r" + revision.number() + " was already sent.");
            }
            var items = repository.revisionItems(revisionId).stream().filter(item -> item.status() == WebItemStatus.OPEN).toList();
            if (items.isEmpty()) {
                throw new IllegalArgumentException("Revision r" + revision.number() + " has no open items to send.");
            }
            items.forEach(item -> repository.markSent(item.id()));
            repository.markRevisionSent(revisionId);
            return feedbackWriter.write(repository.projectName(revision.projectId()), revision, repository.pages(revision.projectId()), items,
                    screenshots.directory(revision.projectId(), revisionId));
        });
        listeners.fire();
        return feedback;
    }

    public void bindSession(long revisionId, String astrolabeSessionId) {
        repository.bindSession(revisionId, astrolabeSessionId);
        listeners.fire();
    }

    /** @throws IllegalStateException when the revision is not SENT, so OPEN items of a PENDING revision are never stranded */
    public void approve(long revisionId) {
        transaction.executeWithoutResult(s -> {
            var revision = repository.findRevision(revisionId).orElseThrow(() -> new IllegalArgumentException("Revision not found: " + revisionId));
            if (revision.status() != ReviewStatus.SENT) {
                throw new IllegalStateException("Only a sent revision can be approved.");
            }
            repository.approveRevision(revisionId);
        });
        listeners.fire();
    }

    /** @throws IllegalStateException when the project already has a PENDING revision */
    public WebRevision startNextRevision(long projectId) {
        var revision = transaction.execute(status -> {
            if (repository.pendingRevision(projectId).isPresent()) {
                throw new IllegalStateException("A pending revision already exists.");
            }
            try {
                return repository.createRevision(projectId);
            } catch (DataIntegrityViolationException e) {
                throw new IllegalStateException("A pending revision already exists.", e);
            }
        });
        listeners.fire();
        return revision;
    }

    /** Deletes a revision of any status with its items, screenshots and markdown; a no-op for an unknown id. */
    public void deleteRevision(long revisionId) {
        itemLock.lock();
        try {
            var revision = repository.findRevision(revisionId);
            if (revision.isEmpty()) {
                return;
            }
            transaction.executeWithoutResult(status -> repository.deleteRevision(revisionId));
            bestEffort(() -> screenshots.deleteRevision(revision.get().projectId(), revisionId, revision.get().number()));
        } finally {
            itemLock.unlock();
        }
        listeners.fire();
    }

    /** Deletes APPROVED revisions settled before the cutoff with their items, screenshots and markdown; PENDING and SENT ones are never touched. */
    public int deleteApprovedBefore(Instant cutoff) {
        var old = repository.approvedBefore(cutoff);
        if (old.isEmpty()) {
            return 0;
        }
        transaction.executeWithoutResult(status -> old.forEach(revision -> repository.deleteRevision(revision.id())));
        old.forEach(revision -> bestEffort(() -> screenshots.deleteRevision(revision.projectId(), revision.id(), revision.number())));
        listeners.fire();
        return old.size();
    }

    /** @return unsubscribe handle; the callback fires on any thread after a change made here */
    public Runnable subscribe(Runnable onChange) {
        return listeners.add(onChange);
    }

    private void requireRoom(long revisionId) {
        if (repository.itemCount(revisionId) >= properties.maxItemsPerRevision()) {
            throw new IllegalArgumentException("This revision already has " + properties.maxItemsPerRevision() + " items: send it first.");
        }
    }

    private boolean validCount(WebShape.Type type, int count) {
        return switch (type) {
            case RECT, ELLIPSE, ARROW -> count == 2;
            case FREEHAND -> count >= 1 && count <= properties.maxFreehandPoints();
            case RING -> count == 0;
        };
    }

    private void requireContent(ElementAnchor anchor, String comment, List<StyleChange> changes) {
        if (anchor == null) {
            throw new IllegalArgumentException("The item needs an element.");
        }
        requireContent(comment, changes);
    }

    private void requireAnnotation(WebItemKind kind, List<WebShape> shapes, List<ElementAnchor> targets) {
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

    private void requireShape(WebShape shape) {
        if (shape.type() == null || shape.anchor() == null || !Double.isFinite(shape.width()) || shape.covers().size() > properties.maxCovers()
                || shape.covers().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("A shape needs a type, an anchor, a finite width and at most " + properties.maxCovers() + " covered elements.");
        }
        // Root-anchored shapes have no relative points (the page draws them from doc), so either list may carry the points.
        if (!validCount(shape.type(), shape.rel().size()) && !validCount(shape.type(), shape.doc().size())
                || shape.rel().size() > properties.maxFreehandPoints() || shape.doc().size() > properties.maxFreehandPoints()) {
            throw new IllegalArgumentException("A " + shape.type() + " shape has an invalid number of points.");
        }
        if (shape.rel().stream().anyMatch(p -> p == null || !Double.isFinite(p.x()) || !Double.isFinite(p.y())
                || Math.abs(p.x()) > properties.maxRel() || Math.abs(p.y()) > properties.maxRel())
                || shape.doc().stream().anyMatch(p -> p == null || !Double.isFinite(p.x()) || !Double.isFinite(p.y()))) {
            throw new IllegalArgumentException("Shape points must be finite and relative points within " + properties.maxRel() + ".");
        }
    }

    private void requireContent(String comment, List<StyleChange> changes) {
        if (comment == null || changes == null || changes.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("The item needs a comment and a list of style changes (possibly empty).");
        }
        requireComment(comment);
    }

    private void requireComment(String comment) {
        if (comment == null) {
            throw new IllegalArgumentException("The comment must not be null.");
        }
        if (comment.length() > properties.maxCommentChars()) {
            throw new IllegalArgumentException("The comment is longer than " + properties.maxCommentChars() + " characters.");
        }
    }

    private static void bestEffort(Runnable fileOperation) {
        try {
            fileOperation.run();
        } catch (UncheckedIOException e) {
            LOG.warn("A web review file could not be updated: {}", e.getCause().getClass().getSimpleName());
        }
    }

    private record Edited(WebItem item, List<ItemRef> refs) {
    }

    private record ScreenshotMove(ItemRef ref, long toRevisionId) {
    }
}
