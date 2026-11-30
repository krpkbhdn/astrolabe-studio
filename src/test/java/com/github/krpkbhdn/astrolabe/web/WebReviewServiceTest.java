package com.github.krpkbhdn.astrolabe.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.krpkbhdn.astrolabe.config.AppProperties;
import com.github.krpkbhdn.astrolabe.review.ReviewStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class WebReviewServiceTest {

    private static final String URL = "http://localhost:5173/settings?utm_source=x";
    private static final String KEY = "http://localhost:5173/settings";
    private static final byte[] PNG = TestPng.tiny();

    private static final String PRAGMAS = "?foreign_keys=on&busy_timeout=10000";

    @TempDir
    static Path shared;

    @TempDir
    Path temp;

    DriverManagerDataSource dataSource;
    JdbcClient jdbc;
    WebReviewService service;
    long projectId;

    @BeforeAll
    static void migrateTemplate() {
        Flyway.configure().dataSource(new DriverManagerDataSource("jdbc:sqlite:" + shared.resolve("template.db"))).load().migrate();
    }

    @BeforeEach
    void setUp() throws Exception {
        Files.copy(shared.resolve("template.db"), temp.resolve("test.db"));
        dataSource = new DriverManagerDataSource("jdbc:sqlite:" + temp.resolve("test.db") + PRAGMAS);
        jdbc = JdbcClient.create(dataSource);
        var properties = new WebReviewProperties(600, List.of("display"), 1024, 3);
        service = new WebReviewService(jdbc, new TransactionTemplate(new DataSourceTransactionManager(dataSource)), properties,
                new WebScreenshotStore(new AppProperties(temp), properties), new WebFeedbackWriter(properties));
        projectId = newProject("app");
    }

    private long newProject(String name) {
        jdbc.sql("INSERT INTO project (name, path, created_at) VALUES (?, ?, 'now')").param(name).param(temp.resolve(name).toString()).update();
        return jdbc.sql("SELECT id FROM project WHERE name = ?").param(name).query(Long.class).single();
    }

    private static ElementAnchor anchor() {
        return new ElementAnchor("button.save", "/html/body/button", "button", new ElementAnchor.SourceHint("Save", "Save.tsx", 42),
                new ElementAnchor.Rect(1, 2, 3, 4), "", "Save", "<button>", Map.of("display", "block"));
    }

    private WebItem add(String comment) {
        return service.addItem(projectId, URL, "Settings", anchor(), comment, List.of(new StyleChange("color", "#000", "#fff")));
    }

    @Test
    void addItemStoresAnchorChangesAndUpsertsPage() {
        var fired = new AtomicInteger();
        service.subscribe(fired::incrementAndGet);

        var first = add("one");
        var second = service.addItem(projectId, "http://localhost:5173/settings/", "New title", anchor(), "two", List.of());

        assertThat(first.n()).isEqualTo(1);
        assertThat(second.n()).isEqualTo(2);
        assertThat(second.pageId()).isEqualTo(first.pageId());
        assertThat(first.anchor()).isEqualTo(anchor());
        assertThat(first.styleChanges()).containsExactly(new StyleChange("color", "#000", "#fff"));
        assertThat(service.pages(projectId)).singleElement().satisfies(page -> {
            assertThat(page.pageKey()).isEqualTo(KEY);
            assertThat(page.title()).isEqualTo("New title");
            assertThat(page.lastUrl()).isEqualTo("http://localhost:5173/settings/");
        });
        assertThat(fired.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void addItemRejectsUnsafeUrlAndFullRevision() {
        assertThatThrownBy(() -> service.addItem(projectId, "javascript:alert(1)", "", anchor(), "", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        add("1");
        add("2");
        add("3");
        assertThatThrownBy(() -> add("4")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("3 items");
    }

    @Test
    void currentRevisionIsCreatedOnceAndStartNextNeedsNoPending() {
        var first = service.currentRevision(projectId);

        assertThat(service.currentRevision(projectId).id()).isEqualTo(first.id());
        assertThat(first.number()).isEqualTo(1);
        assertThat(first.status()).isEqualTo(ReviewStatus.PENDING);
        assertThatThrownBy(() -> service.startNextRevision(projectId)).isInstanceOf(IllegalStateException.class);

        add("x");
        service.prepareFeedback(first.id());
        var next = service.startNextRevision(projectId);
        assertThat(next.number()).isEqualTo(2);
        assertThat(service.currentRevision(projectId).id()).isEqualTo(next.id());
        assertThat(service.revisions(projectId)).extracting(WebRevision::number).containsExactly(2, 1);
    }

    @Test
    void prepareFeedbackMarksSentAndRejectsEmptyRevision() throws Exception {
        var item = add("fix it");
        service.saveScreenshot(item.id(), PNG);
        var revision = service.currentRevision(projectId);

        var feedback = service.prepareFeedback(revision.id());

        assertThat(Files.readString(feedback.markdown())).contains("### 1  `button.save`", "comment: `fix it`", "shot: `item-1.png`");
        assertThat(service.findRevision(revision.id()).orElseThrow()).satisfies(r -> {
            assertThat(r.status()).isEqualTo(ReviewStatus.SENT);
            assertThat(r.sentAt()).isNotNull();
        });
        assertThat(service.allItems(revision.id())).extracting(WebItem::status).containsExactly(WebItemStatus.SENT);
        assertThatThrownBy(() -> service.prepareFeedback(revision.id())).isInstanceOf(IllegalStateException.class).hasMessageContaining("already sent");
        var emptyNext = service.startNextRevision(projectId);
        assertThatThrownBy(() -> service.prepareFeedback(emptyNext.id())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no open items");
    }

    @Test
    void approveSettlesSentItemsAndKeepsThemInOverlay() {
        var item = add("a");
        var revision = service.currentRevision(projectId);
        service.prepareFeedback(revision.id());

        service.approve(revision.id());

        assertThat(service.findRevision(revision.id()).orElseThrow().status()).isEqualTo(ReviewStatus.APPROVED);
        assertThat(service.items(projectId, KEY)).extracting(WebItem::id, WebItem::status).containsExactly(
                org.assertj.core.groups.Tuple.tuple(item.id(), WebItemStatus.DONE));
    }

    @Test
    void reopeningAnOlderItemMovesItToTheCurrentRevisionWithStableNumber() {
        var item = add("a");
        var first = service.currentRevision(projectId);
        service.prepareFeedback(first.id());
        service.approve(first.id());

        service.setStatus(item.id(), WebItemStatus.OPEN);

        var current = service.currentRevision(projectId);
        assertThat(current.number()).isEqualTo(2);
        assertThat(service.allItems(current.id())).singleElement().satisfies(moved -> {
            assertThat(moved.id()).isEqualTo(item.id());
            assertThat(moved.n()).isEqualTo(1);
            assertThat(moved.status()).isEqualTo(WebItemStatus.OPEN);
        });
        assertThat(service.allItems(first.id())).isEmpty();
        assertThat(add("b").n()).isEqualTo(2);
    }

    @Test
    void dismissedItemsLeaveTheOverlayAndDeleteRemovesRowAndScreenshot() {
        var item = add("a");
        service.saveScreenshot(item.id(), PNG);
        var file = temp.resolve("web-review/" + projectId + "/" + item.revisionId() + "/item-1.png");
        assertThat(file).exists();

        service.setStatus(item.id(), WebItemStatus.DISMISSED);
        assertThat(service.items(projectId, KEY)).isEmpty();

        service.deleteItem(item.id());
        assertThat(service.allItems(item.revisionId())).isEmpty();
        assertThat(file).doesNotExist();
    }

    @Test
    void updateItemChangesCommentAndStyleChanges() {
        var item = add("a");

        service.updateItem(item.id(), "b", List.of());

        assertThat(service.allItems(item.revisionId())).singleElement().satisfies(updated -> {
            assertThat(updated.comment()).isEqualTo("b");
            assertThat(updated.styleChanges()).isEmpty();
        });
    }

    @Test
    void concurrentAddsGetDistinctNumbers() throws Exception {
        var pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            var futures = java.util.stream.IntStream.range(0, 3).mapToObj(i -> pool.submit(() -> add("c" + i).n())).toList();
            var numbers = new java.util.ArrayList<Integer>();
            for (var future : futures) {
                numbers.add(future.get());
            }
            assertThat(numbers).containsExactlyInAnyOrder(1, 2, 3);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void saveScreenshotAfterDeleteLeavesNoFile() {
        var item = add("a");
        service.deleteItem(item.id());

        assertThatThrownBy(() -> service.saveScreenshot(item.id(), PNG)).isInstanceOf(IllegalArgumentException.class);
        assertThat(temp.resolve("web-review/" + projectId + "/" + item.revisionId() + "/item-1.png")).doesNotExist();
    }

    @Test
    void saveScreenshotRejectsNonPng() {
        var item = add("a");

        assertThatThrownBy(() -> service.saveScreenshot(item.id(), new byte[] {1, 2})).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void reopenIsRefusedWhenTheCurrentRevisionIsFull() {
        var old = add("old");
        service.prepareFeedback(service.currentRevision(projectId).id());
        service.startNextRevision(projectId);
        add("1");
        add("2");
        add("3");

        assertThatThrownBy(() -> service.setStatus(old.id(), WebItemStatus.OPEN)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("3 items");
    }

    @Test
    void nullCommentOrChangesAreRejected() {
        assertThatThrownBy(() -> service.addItem(projectId, URL, "", anchor(), null, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addItem(projectId, URL, "", anchor(), "", null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void blankCommentIsAcceptedForDrawingAndSelection() {
        var drawing = service.addItem(projectId, URL, "", anchor(), "", List.of(), null, WebItemKind.DRAWING, List.of(shape(WebShape.Type.RING, 0)), List.of());
        var selection = service.addItem(projectId, URL, "", anchor(), "  ", List.of(), null, WebItemKind.SELECTION, List.of(), List.of(anchor()));

        assertThat(drawing.comment()).isEmpty();
        assertThat(selection.comment()).isBlank();
    }

    @Test
    void itemAddedAfterPrepareGoesToTheNextRevisionAndNotIntoTheSentMarkdown() throws Exception {
        add("first");
        var revision = service.currentRevision(projectId);
        var feedback = service.prepareFeedback(revision.id());

        var late = add("late");

        assertThat(late.revisionId()).isNotEqualTo(revision.id());
        assertThat(service.allItems(late.revisionId())).extracting(WebItem::status).containsExactly(WebItemStatus.OPEN);
        assertThat(Files.readString(feedback.markdown())).contains("first").doesNotContain("late");
    }

    @Test
    void failedMarkdownWriteRollsTheStatusChangesBack() {
        var failing = org.mockito.Mockito.mock(WebFeedbackWriter.class);
        org.mockito.Mockito.when(failing.write(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenThrow(new java.io.UncheckedIOException(new java.io.IOException("disk")));
        var properties = new WebReviewProperties(600, List.of("display"), 1024, 3);
        var service = new WebReviewService(jdbc, new TransactionTemplate(new DataSourceTransactionManager(dataSource)), properties,
                new WebScreenshotStore(new AppProperties(temp), properties), failing);
        var item = service.addItem(projectId, URL, "", anchor(), "x", List.of());

        assertThatThrownBy(() -> service.prepareFeedback(item.revisionId())).isInstanceOf(java.io.UncheckedIOException.class);

        assertThat(service.findRevision(item.revisionId()).orElseThrow().status()).isEqualTo(ReviewStatus.PENDING);
        assertThat(service.allItems(item.revisionId())).extracting(WebItem::status).containsExactly(WebItemStatus.OPEN);
    }

    @Test
    void approveRequiresASentRevision() {
        add("a");
        var revision = service.currentRevision(projectId);

        assertThatThrownBy(() -> service.approve(revision.id())).isInstanceOf(IllegalStateException.class);
        assertThat(service.allItems(revision.id())).extracting(WebItem::status).containsExactly(WebItemStatus.OPEN);
    }

    @Test
    void setStatusAllowsOnlyDismissAndReopen() {
        var item = add("a");

        assertThatThrownBy(() -> service.setStatus(item.id(), WebItemStatus.DONE)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.setStatus(item.id(), WebItemStatus.SENT)).isInstanceOf(IllegalStateException.class);
        service.setStatus(item.id(), WebItemStatus.DISMISSED);
        service.setStatus(item.id(), WebItemStatus.OPEN);
        assertThat(service.allItems(item.revisionId())).extracting(WebItem::status).containsExactly(WebItemStatus.OPEN);
    }

    @Test
    void storedPageUrlIsTheRealNavigableUrl() {
        service.addItem(projectId, "http://me:pw@localhost:5173/a?token=abc&x=1", "", anchor(), "", List.of());

        assertThat(service.pages(projectId)).singleElement().satisfies(page -> {
            assertThat(page.lastUrl()).isEqualTo("http://me:pw@localhost:5173/a?token=abc&x=1");
            assertThat(page.pageKey()).isEqualTo("http://localhost:5173/a?token=abc&x=1");
        });
    }

    @Test
    void touchPageKeepsOnlyTheNewestPagesWithoutItems() {
        var properties = new WebReviewProperties(600, List.of("display"), 1024, 3, Duration.ofDays(30), 3, Duration.ofMinutes(10),
                Duration.ofSeconds(20), 2);
        var limited = new WebReviewService(jdbc, new TransactionTemplate(new DataSourceTransactionManager(dataSource)), properties,
                new WebScreenshotStore(new AppProperties(temp), properties), new WebFeedbackWriter(properties));
        limited.addItem(projectId, "http://localhost:5173/with-item", "Item", anchor(), "c", List.of());
        for (var name : List.of("a", "b", "c", "d")) {
            limited.touchPage(projectId, "http://localhost:5173/" + name, name);
        }

        assertThat(limited.pages(projectId)).extracting(WebPage::title).contains("Item", "d").doesNotContain("a");
        assertThat(limited.pages(projectId)).hasSizeLessThanOrEqualTo(3);
    }

    @Test
    void touchPageUpsertsWithoutTouchingRevisionsAndFiresOnlyOnChange() {
        var fired = new AtomicInteger();
        service.subscribe(fired::incrementAndGet);

        service.touchPage(projectId, "http://localhost:5173/a", "A");
        service.touchPage(projectId, "http://localhost:5173/a", "A");
        service.touchPage(projectId, "http://localhost:5173/a/", "A2");

        assertThat(fired.get()).isEqualTo(2);
        assertThat(service.revisions(projectId)).isEmpty();
        assertThat(service.pages(projectId)).singleElement().satisfies(page -> {
            assertThat(page.title()).isEqualTo("A2");
            assertThat(page.lastUrl()).isEqualTo("http://localhost:5173/a/");
        });
    }

    @Test
    void updateItemRequiresAnExistingOpenItemAndFiresOnlyForRealChanges() {
        var fired = new AtomicInteger();
        var item = add("a");
        service.subscribe(fired::incrementAndGet);

        assertThatThrownBy(() -> service.updateItem(9999, "x", List.of())).isInstanceOf(IllegalArgumentException.class);
        service.setStatus(item.id(), WebItemStatus.DISMISSED);
        fired.set(0);
        assertThatThrownBy(() -> service.updateItem(item.id(), "x", List.of())).isInstanceOf(IllegalStateException.class);

        assertThat(fired.get()).isZero();
    }

    @Test
    void aCorruptItemRowIsSkippedAndTheRestStillLoads() {
        var good = add("good");
        var bad = add("bad");
        jdbc.sql("UPDATE web_review_item SET anchor_json = 'not json' WHERE id = ?").param(bad.id()).update();
        jdbc.sql("UPDATE web_review_item SET style_changes_json = '{' WHERE id = ?").param(good.id()).update();
        var third = add("third");

        assertThat(service.allItems(third.revisionId())).extracting(WebItem::id).containsExactly(third.id());
        assertThat(service.items(projectId, KEY)).extracting(WebItem::id).containsExactly(third.id());
        service.deleteItem(bad.id());
        assertThat(jdbc.sql("SELECT COUNT(*) FROM web_review_item").query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void deleteApprovedBeforePrunesOnlyOldApprovedRevisionsWithTheirFiles() throws Exception {
        var item = add("old");
        service.saveScreenshot(item.id(), PNG);
        var oldRevision = service.currentRevision(projectId);
        var feedback = service.prepareFeedback(oldRevision.id());
        service.approve(oldRevision.id());
        var sent = service.startNextRevision(projectId);
        var sentItem = add("sent");
        service.prepareFeedback(sent.id());
        var pending = service.startNextRevision(projectId);
        add("pending");
        jdbc.sql("UPDATE web_review_revision SET settled_at = '2020-01-01 00:00:00' WHERE id = ?").param(oldRevision.id()).update();
        jdbc.sql("UPDATE web_review_revision SET settled_at = '2020-01-01 00:00:00' WHERE id = ?").param(sent.id()).update();
        var folder = temp.resolve("web-review/" + projectId + "/" + oldRevision.id());
        assertThat(folder).exists();

        var removed = service.deleteApprovedBefore(java.time.Instant.parse("2021-01-01T00:00:00Z"));

        assertThat(removed).isEqualTo(1);
        assertThat(service.findRevision(oldRevision.id())).isEmpty();
        assertThat(folder).doesNotExist();
        assertThat(feedback.markdown()).doesNotExist();
        assertThat(service.findRevision(sent.id())).isPresent();
        assertThat(service.findRevision(pending.id())).isPresent();
        assertThat(service.allItems(sent.id())).extracting(WebItem::id).containsExactly(sentItem.id());
    }

    @Test
    void deleteRevisionRemovesItsItemsAndFilesAndLeavesOthers() {
        var item = add("first");
        service.saveScreenshot(item.id(), PNG);
        var first = service.currentRevision(projectId);
        service.prepareFeedback(first.id());
        var second = service.startNextRevision(projectId);
        var kept = add("second");
        var folder = temp.resolve("web-review/" + projectId + "/" + first.id());
        assertThat(folder).exists();

        service.deleteRevision(first.id());

        assertThat(service.findRevision(first.id())).isEmpty();
        assertThat(service.allItems(first.id())).isEmpty();
        assertThat(folder).doesNotExist();
        assertThat(service.findRevision(second.id())).isPresent();
        assertThat(service.allItems(second.id())).extracting(WebItem::id).containsExactly(kept.id());
    }

    @Test
    void deleteRevisionRemovesApprovedAndSentRevisionsAndNotifiesListeners() {
        var approvedItem = add("a");
        service.saveScreenshot(approvedItem.id(), PNG);
        var approved = service.currentRevision(projectId);
        service.prepareFeedback(approved.id());
        service.approve(approved.id());
        var sent = service.startNextRevision(projectId);
        var sentItem = add("s");
        service.saveScreenshot(sentItem.id(), PNG);
        service.prepareFeedback(sent.id());
        var pending = service.startNextRevision(projectId);
        var keptItem = add("p");
        var fired = new AtomicInteger();
        service.subscribe(fired::incrementAndGet);

        service.deleteRevision(approved.id());
        service.deleteRevision(sent.id());

        assertThat(fired.get()).isEqualTo(2);
        assertThat(service.findRevision(approved.id())).isEmpty();
        assertThat(service.findRevision(sent.id())).isEmpty();
        assertThat(temp.resolve("web-review/" + projectId + "/" + approved.id())).doesNotExist();
        assertThat(temp.resolve("web-review/" + projectId + "/" + sent.id())).doesNotExist();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM web_review_item WHERE revision_id IN (?, ?)").param(approved.id()).param(sent.id())
                .query(Integer.class).single()).isZero();
        assertThat(service.findRevision(pending.id())).isPresent();
        assertThat(service.allItems(pending.id())).extracting(WebItem::id).containsExactly(keptItem.id());
    }

    @Test
    void deleteRevisionOfUnknownIdDoesNothing() {
        add("x");
        var fired = new AtomicInteger();
        service.subscribe(fired::incrementAndGet);

        service.deleteRevision(987654L);

        assertThat(service.revisions(projectId)).hasSize(1);
        assertThat(fired.get()).isZero();
    }

    @Test
    void afterDeletingThePendingRevisionTheNextItemCreatesANewOne() {
        var pending = service.currentRevision(projectId);
        add("gone");

        service.deleteRevision(pending.id());
        var item = add("again");

        assertThat(service.revisions(projectId)).hasSize(1);
        var current = service.currentRevision(projectId);
        assertThat(current.id()).isNotEqualTo(pending.id());
        assertThat(current.status()).isEqualTo(ReviewStatus.PENDING);
        assertThat(item.revisionId()).isEqualTo(current.id());
    }

    @Test
    void pagesAreOrderedByLastVisit() {
        service.addItem(projectId, "http://localhost:5173/a", "", anchor(), "", List.of());
        service.addItem(projectId, "http://localhost:5173/b", "", anchor(), "", List.of());
        jdbc.sql("UPDATE web_review_page SET last_visited_at = '2024-01-01 00:00:01.000' WHERE page_key LIKE '%/b'").update();
        jdbc.sql("UPDATE web_review_page SET last_visited_at = '2024-01-01 00:00:00.000' WHERE page_key LIKE '%/a'").update();
        service.touchPage(projectId, "http://localhost:5173/a", "");

        assertThat(service.pages(projectId)).extracting(WebPage::pageKey).containsExactly("http://localhost:5173/b", "http://localhost:5173/a");
    }

    @Test
    void bindSessionIsStored() {
        var revision = service.currentRevision(projectId);

        service.bindSession(revision.id(), "s1");

        assertThat(service.findRevision(revision.id()).orElseThrow().astrolabeSessionId()).isEqualTo("s1");
    }

    @Test
    void removingTheProjectCascades() {
        add("a");

        jdbc.sql("DELETE FROM project WHERE id = ?").param(projectId).update();

        assertThat(jdbc.sql("SELECT COUNT(*) FROM web_review_revision").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM web_review_page").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM web_review_item").query(Integer.class).single()).isZero();
    }

    @Test
    void duplicateItemNumberInARevisionIsRejected() {
        var item = add("a");

        assertThatThrownBy(() -> jdbc.sql("INSERT INTO web_review_item (revision_id, page_id, n, anchor_json, screenshot_file)"
                + " SELECT revision_id, page_id, n, '{}', 'dup.png' FROM web_review_item WHERE id = ?").param(item.id()).update())
                .hasMessageContaining("UNIQUE");
    }

    @Test
    void numbersAreCountedPerProject() {
        add("a");
        var other = newProject("other");

        var item = service.addItem(other, URL, "", anchor(), "", List.of());

        assertThat(item.n()).isEqualTo(1);
    }

    @Test
    void viewportRoundTripsAndOldItemsReadNull() {
        var viewport = new WebViewport(390, 844, "iPhone 14", DeviceCategory.MOBILE);

        var withViewport = service.addItem(projectId, URL, "", anchor(), "a", List.of(), viewport);
        var free = service.addItem(projectId, URL, "", anchor(), "b", List.of(), new WebViewport(1280, 720, null, DeviceCategory.DESKTOP));
        var without = add("c");

        assertThat(withViewport.viewport()).isEqualTo(viewport);
        assertThat(free.viewport()).isEqualTo(new WebViewport(1280, 720, null, DeviceCategory.DESKTOP));
        assertThat(without.viewport()).isNull();
    }

    private static WebShape shape(WebShape.Type type, int points) {
        var rel = java.util.stream.IntStream.range(0, points).mapToObj(i -> new WebShape.Point(i * 0.1, 0.5)).toList();
        return new WebShape(type, anchor(), rel, rel, 3, List.of(anchor()));
    }

    private WebItem addDrawing(List<WebShape> shapes) {
        return service.addItem(projectId, URL, "", anchor(), "d", List.of(), null, WebItemKind.DRAWING, shapes, List.of());
    }

    @Test
    void drawingAndSelectionRoundTripShapesAndTargets() {
        var drawing = addDrawing(List.of(shape(WebShape.Type.ARROW, 2), shape(WebShape.Type.RING, 0)));
        var selection = service.addItem(projectId, URL, "", anchor(), "s", List.of(), null, WebItemKind.SELECTION, List.of(), List.of(anchor(), anchor()));

        var read = service.allItems(drawing.revisionId());

        assertThat(read).extracting(WebItem::kind).containsExactly(WebItemKind.DRAWING, WebItemKind.SELECTION);
        assertThat(read.get(0).shapes()).isEqualTo(drawing.shapes()).hasSize(2);
        assertThat(read.get(0).shapes().get(0).covers()).containsExactly(anchor());
        assertThat(read.get(1).targets()).hasSize(2);
        assertThat(selection.shapes()).isEmpty();
        assertThat(add("plain").kind()).isEqualTo(WebItemKind.ELEMENT);
    }

    @Test
    void rootAnchoredShapeMayHaveEmptyRelButNeedsDocPoints() {
        var points = List.of(new WebShape.Point(1, 2), new WebShape.Point(3, 4));
        var rootRect = new WebShape(WebShape.Type.RECT, anchor(), List.of(), points, 1, List.of());
        var neither = new WebShape(WebShape.Type.RECT, anchor(), List.of(), List.of(), 1, List.of());
        var wrongCount = new WebShape(WebShape.Type.RECT, anchor(), List.of(), List.of(new WebShape.Point(1, 2)), 1, List.of());
        var nonFiniteDoc = new WebShape(WebShape.Type.RECT, anchor(), List.of(), List.of(new WebShape.Point(1, 2), new WebShape.Point(Double.NaN, 4)), 1, List.of());

        assertThat(addDrawing(List.of(rootRect)).shapes()).hasSize(1);
        assertThatThrownBy(() -> addDrawing(List.of(neither))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(wrongCount))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(nonFiniteDoc))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void annotationValidationRejectsBadInput() {
        var nan = new WebShape(WebShape.Type.RECT, anchor(), List.of(new WebShape.Point(Double.NaN, 0), new WebShape.Point(1, 1)), List.of(), 1, List.of());
        var far = new WebShape(WebShape.Type.RECT, anchor(), List.of(new WebShape.Point(21, 0), new WebShape.Point(1, 1)), List.of(), 1, List.of());
        var manyCovers = new WebShape(WebShape.Type.RING, anchor(), List.of(), List.of(), 1, java.util.Collections.nCopies(11, anchor()));

        assertThatThrownBy(() -> addDrawing(List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(shape(WebShape.Type.RECT, 3)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(shape(WebShape.Type.RING, 1)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(shape(WebShape.Type.FREEHAND, 513)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(nan))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(far))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(List.of(manyCovers))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> addDrawing(java.util.Collections.nCopies(21, shape(WebShape.Type.RING, 0)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addItem(projectId, URL, "", anchor(), "", List.of(), null, WebItemKind.SELECTION, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addItem(projectId, URL, "", anchor(), "", List.of(), null, WebItemKind.SELECTION, List.of(),
                java.util.Collections.nCopies(201, anchor()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void drawingStartsAPendingRevisionOnDemandAlsoAfterSentAndApproved() {
        assertThat(service.revisions(projectId)).isEmpty();
        var first = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        service.prepareFeedback(first.revisionId());
        var afterSent = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        service.approve(first.revisionId());
        service.prepareFeedback(afterSent.revisionId());
        service.approve(afterSent.revisionId());
        var afterApproved = addDrawing(List.of(shape(WebShape.Type.RING, 0)));

        assertThat(afterSent.revisionId()).isNotEqualTo(first.revisionId());
        assertThat(afterApproved.revisionId()).isNotIn(first.revisionId(), afterSent.revisionId());
        assertThat(service.revisions(projectId)).hasSize(3);
        assertThat(service.currentRevision(projectId).id()).isEqualTo(afterApproved.revisionId());
    }

    @Test
    void updateDrawingReplacesShapesAndAnchor() {
        var drawing = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var other = new ElementAnchor("a.other", "/html/body/a", "a", new ElementAnchor.SourceHint("O", "O.tsx", 1),
                new ElementAnchor.Rect(5, 6, 7, 8), "", "Other", "<a>", Map.of("display", "inline"));
        var replaced = new WebShape(WebShape.Type.RECT, other, List.of(new WebShape.Point(0, 0), new WebShape.Point(1, 1)), List.of(), 2, List.of());

        var updated = service.updateDrawing(drawing.id(), List.of(replaced, shape(WebShape.Type.RING, 0)));

        assertThat(updated.shapes()).hasSize(2);
        assertThat(updated.anchor()).isEqualTo(other);
        assertThat(service.allItems(drawing.revisionId()).get(0).shapes()).isEqualTo(updated.shapes());
    }

    @Test
    void updateDrawingRejectsBadShapesWrongKindAndSettledItems() {
        var drawing = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var element = add("plain");
        var selection = service.addItem(projectId, URL, "", anchor(), "s", List.of(), null, WebItemKind.SELECTION, List.of(), List.of(anchor()));
        var ring = List.of(shape(WebShape.Type.RING, 0));

        assertThatThrownBy(() -> service.updateDrawing(drawing.id(), List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateDrawing(drawing.id(), List.of(shape(WebShape.Type.RECT, 3)))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateDrawing(9999, ring)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateDrawing(element.id(), ring)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.updateDrawing(selection.id(), ring)).isInstanceOf(IllegalStateException.class);
        service.prepareFeedback(drawing.revisionId());
        assertThatThrownBy(() -> service.updateDrawing(drawing.id(), ring)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void updateCommentSetsAndClearsTheCommentKeepingStyleChanges() {
        var drawing = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var element = add("old");

        assertThat(service.updateComment(drawing.id(), "fix this").comment()).isEqualTo("fix this");
        assertThat(service.updateComment(drawing.id(), "").comment()).isEmpty();
        var kept = service.updateComment(element.id(), "new");
        assertThat(kept.comment()).isEqualTo("new");
        assertThat(kept.styleChanges()).hasSize(1);
        assertThatThrownBy(() -> service.updateComment(drawing.id(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateComment(9999, "x")).isInstanceOf(IllegalArgumentException.class);
        service.prepareFeedback(drawing.revisionId());
        assertThatThrownBy(() -> service.updateComment(drawing.id(), "late")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void updateCommentCapsLengthAndRefusesBlankForElements() {
        var element = add("old");
        var drawing = addDrawing(List.of(shape(WebShape.Type.RING, 0)));

        assertThatThrownBy(() -> service.updateComment(element.id(), " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateComment(drawing.id(), "x".repeat(4001))).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.updateComment(drawing.id(), " ").comment()).isEqualTo(" ");
    }

    @Test
    void updateDrawingDropsTheStaleScreenshot() {
        var drawing = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        service.saveScreenshot(drawing.id(), PNG);
        assertThat(service.allItems(drawing.revisionId()).get(0).screenshotFile()).isNotNull();

        service.updateDrawing(drawing.id(), List.of(shape(WebShape.Type.RING, 0), shape(WebShape.Type.RING, 0)));

        assertThat(service.allItems(drawing.revisionId()).get(0).screenshotFile()).isNull();
    }

    @Test
    void mergeDrawingsReplacesTheTargetAndDeletesAbsorbedItemsAtomically() {
        var target = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var absorbed = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        service.saveScreenshot(target.id(), PNG);
        var fired = new AtomicInteger();
        service.subscribe(fired::incrementAndGet);

        var merged = service.mergeDrawings(target.id(), List.of(shape(WebShape.Type.RING, 0), shape(WebShape.Type.ARROW, 2)), "", List.of(absorbed.id()));

        assertThat(merged.shapes()).hasSize(2);
        assertThat(merged.comment()).isEmpty();
        assertThat(merged.screenshotFile()).isNull();
        assertThat(service.allItems(target.revisionId())).extracting(WebItem::id).containsExactly(target.id());
        assertThat(fired.get()).isEqualTo(1);
    }

    @Test
    void mergeDrawingsChangesNothingWhenAnAbsorbedItemIsNotMergeable() {
        var target = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var good = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var element = add("plain");

        assertThatThrownBy(() -> service.mergeDrawings(target.id(), List.of(shape(WebShape.Type.RECT, 2)), "c", List.of(good.id(), element.id())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.mergeDrawings(target.id(), List.of(shape(WebShape.Type.RECT, 2)), "c", List.of(good.id(), 9999L)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(service.allItems(target.revisionId())).extracting(WebItem::id).containsExactly(target.id(), good.id(), element.id());
        assertThat(service.allItems(target.revisionId()).get(0).shapes()).isEqualTo(target.shapes());
        assertThat(service.allItems(target.revisionId()).get(0).comment()).isEqualTo(target.comment());
    }

    @Test
    void mergeDrawingsRejectsTooManyShapesAndChangesNothing() {
        var target = addDrawing(List.of(shape(WebShape.Type.RING, 0)));
        var absorbed = addDrawing(List.of(shape(WebShape.Type.RING, 0)));

        assertThatThrownBy(() -> service.mergeDrawings(target.id(), java.util.Collections.nCopies(21, shape(WebShape.Type.RING, 0)), "c",
                List.of(absorbed.id()))).isInstanceOf(IllegalArgumentException.class);

        assertThat(service.allItems(target.revisionId())).extracting(WebItem::id).containsExactly(target.id(), absorbed.id());
    }

    @Test
    void deleteItemOfProjectRequiresAnOwnedOpenItem() {
        var open = add("a");
        var other = newProject("other");
        var sent = add("b");
        service.setStatus(sent.id(), WebItemStatus.DISMISSED);

        assertThatThrownBy(() -> service.deleteItem(other, open.id())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deleteItem(projectId, 9999)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.deleteItem(projectId, sent.id())).isInstanceOf(IllegalStateException.class);
        service.deleteItem(projectId, open.id());

        assertThat(service.allItems(open.revisionId())).extracting(WebItem::id).containsExactly(sent.id());
    }

    @Test
    void annotationLimitsComeFromTheProperties() {
        assertThat(service.annotationLimits()).isEqualTo(new AnnotationLimits(20, 10, 200, 512));
    }

    @Test
    void viewportRejectsNonPositiveOrHugeSizes() {
        assertThatThrownBy(() -> new WebViewport(0, 10, null, DeviceCategory.MOBILE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WebViewport(10, WebViewport.MAX_SIDE + 1, null, DeviceCategory.MOBILE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WebViewport(10, 10, "x".repeat(WebViewport.MAX_NAME_CHARS + 1), DeviceCategory.MOBILE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
