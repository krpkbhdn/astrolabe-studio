package com.github.krpkbhdn.astrolabe.ui.web

import java.awt.image.BufferedImage
import kotlin.math.abs
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import tools.jackson.databind.JsonNode

/** Drawn shapes in the real Chromium, read from painted pixels: `ASTROLABE_REAL_JCEF=1 ./gradlew test --tests '*InspectorAnnotationsRealTest'`. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InspectorAnnotationsRealTest {
    private val browser = RealBrowserHarness("annotations", "annotations.html", WIDTH, HEIGHT)
    private val json = browser.json

    @BeforeAll
    fun startBrowser() = browser.start()

    @AfterAll
    fun stopBrowser() = browser.stop()

    @BeforeEach
    fun reset() {
        if (browser.viewWidth != WIDTH) browser.resize(WIDTH)
        evaluate(
            "(window.__astrolabe.setLimits($LIMITS), window.__astrolabe.setAnnotations([]), window.__astrolabe.setOptions({showAll: false, similar: false, showBox: false})," +
                "window.scrollTo(0, 0), document.getElementById('scroller').scrollTop = 0," +
                "['doomed', 'route', 'deep', 'fixedbar'].forEach(function (i) { var e = document.getElementById(i); if (e) e.remove(); })," +
                "new Promise(function (r) { setTimeout(r, 0); }))",   // timers queued by earlier tests (navigation) fire first
        )
    }

    private fun evaluate(expression: String): JsonNode = browser.evaluate(expression)

    private fun shot(): BufferedImage = browser.shot()

    private fun spec(type: String, points: Array<out Pair<Int, Int>>) =
        "{type: '$type', points: ${points.joinToString(",", "[", "]") { "{x: ${it.first}, y: ${it.second}}" }}, width: 3}"

    private fun anchor(type: String, vararg points: Pair<Int, Int>): JsonNode =
        browser.ask("window.__astrolabe.anchorShape('r1', ${spec(type, points)})", "shapeAnchored").get("shape")
            .also { assertThat(it.isNull).describedAs("shape for $type").isFalse() }

    private fun itemJs(id: String, vararg shapes: JsonNode) =
        "{id: '$id', n: 1, status: 'open', kind: 'DRAWING', anchor: {selector: 'html', rect: {x: 0, y: 0, w: 1, h: 1}}, shapes: [${shapes.joinToString(",")}], targets: []}"

    /** Saves the items without waiting for a frame. */
    private fun setItems(vararg items: Pair<String, JsonNode>) =
        evaluate("(window.__astrolabe.setAnnotations([" + items.joinToString(",") { (id, shape) -> itemJs(id, shape) } + "]), 1)")

    private fun showItems(vararg items: Pair<String, JsonNode>) {
        setItems(*items)
        browser.settle()
    }

    private fun show(shape: JsonNode) = showItems("s1" to shape)

    private fun BufferedImage.red(xDip: IntRange, yDip: IntRange): Int {
        val scale = width.toDouble() / browser.viewWidth
        var n = 0
        for (x in (xDip.first * scale).toInt()..(xDip.last * scale).toInt()) for (y in (yDip.first * scale).toInt()..(yDip.last * scale).toInt()) {
            val p = getRGB(x.coerceIn(0, width - 1), y.coerceIn(0, height - 1))
            if (abs(((p shr 16) and 0xff) - 0xE6) < TOLERANCE && abs(((p shr 8) and 0xff) - 0x1E) < TOLERANCE && abs((p and 0xff) - 0x28) < TOLERANCE) n++
        }
        return n
    }

    private fun BufferedImage.blue(): Int {
        var n = 0
        for (x in 0 until width) for (y in 0 until height) {
            val p = getRGB(x, y)
            if (abs(((p shr 16) and 0xff) - 0x2F) < TOLERANCE && abs(((p shr 8) and 0xff) - 0x81) < TOLERANCE && abs((p and 0xff) - 0xF7) < TOLERANCE) n++
        }
        return n
    }

    private fun addBox() = evaluate(
        "(function () { var d = document.createElement('div'); d.id = 'doomed'; d.style.cssText = 'position:absolute;left:400px;top:320px;width:200px;height:100px;background:#eee'; document.body.appendChild(d); return 1; })()",
    )

    private val everywhere = 0..<WIDTH
    private val fullHeight = 0..<HEIGHT

    private fun ask(call: String, type: String): JsonNode = browser.ask("window.__astrolabe.$call", type)

    private fun hit(x: Int, y: Int): String? = ask("hitMark('h', $x, $y)", "markHit").get("id").let { if (it == null || it.isNull) null else it.asString() }

    private fun crossing(type: String, vararg points: Pair<Int, Int>): List<String> =
        ask("intersectingMarks('i', ${spec(type, points)})", "marksIntersect").get("ids").let { a -> (0 until a.size()).map { a.get(it).asString() } }

    private fun boxes(vararg ids: String): JsonNode = ask("markBoxes('b', [${ids.joinToString(",") { "'$it'" }}])", "markBoxes").get("boxes")

    private fun types(messages: List<String>) = messages.map { json.readTree(it).get("type").asString() }

    @Test
    fun anchors_follow_what_was_drawn_around() {
        val rect = anchor("RECT", 37 to 37, 245 to 145)
        assertThat(rect.get("anchor").get("selector").asString()).contains("card").doesNotContain("scroller")
        assertThat(rect.get("rel").size()).isEqualTo(2)

        val arrow = anchor("ARROW", 60 to 70, 190 to 115)
        assertThat(arrow.get("anchor").get("selector").asString()).contains("card")

        val freehand = anchor("FREEHAND", 30 to 272, 80 to 288, 130 to 272, 180 to 288, 230 to 272)
        assertThat(freehand.get("anchor").get("selector").asString()).contains("head")

        val wide = anchor("RECT", 30 to 30, 600 to 480)
        assertThat(wide.get("anchor").get("selector").asString()).isEqualTo("html")
        assertThat(wide.get("rel").size()).isZero()

        val ring = anchor("RING", 190 to 115)
        assertThat(ring.get("anchor").get("selector").asString()).contains("btn")
    }

    @Test
    fun a_shape_with_an_over_long_anchor_selector_falls_back_to_the_document_and_still_paints() {
        evaluate("(window.__deep('deep', 'position:absolute;left:400px;top:200px;width:200px', '', 'height:100px;background:#ddd'), 1)")

        val rect = anchor("RECT", 405 to 205, 595 to 295)

        assertThat(rect.get("anchor").get("selector").asString()).describedAs("the host would cut a longer selector").isEqualTo("html")
        assertThat(rect.get("rel").size()).isZero()
        assertThat(rect.get("doc").size()).isEqualTo(2)
        show(rect)
        assertThat(shot().red(380..620, 190..310)).isGreaterThan(20)
    }

    @Test
    fun a_shape_beyond_the_relative_limit_of_its_anchor_falls_back_to_the_document() {
        val wide = anchor("RECT", 37 to 37, 262 to 145)   // 1.11 of the card's width
        assertThat(wide.get("anchor").get("selector").asString()).contains("card")

        evaluate("(window.__astrolabe.setLimits({maxRel: 1.05}), 1)")
        val limited = anchor("RECT", 37 to 37, 262 to 145)

        assertThat(limited.get("anchor").get("selector").asString()).isEqualTo("html")
        assertThat(limited.get("rel").size()).isZero()
    }

    @Test
    fun the_host_limit_for_shapes_per_item_is_obeyed() {
        val near = anchor("RECT", 37 to 37, 245 to 145)
        val far = anchor("RECT", 396 to 316, 604 to 424)
        evaluate("(window.__astrolabe.setLimits({maxShapes: 1}), window.__astrolabe.setAnnotations([${itemJs("two", near, far)}]), 1)")

        val box = boxes("two").get(0)

        assertThat(box.get("x").asDouble() + box.get("w").asDouble()).describedAs("only the first shape is kept").isLessThan(300.0)
    }

    @Test
    fun a_shape_on_a_fixed_element_stays_with_it_when_the_page_scrolls() {
        evaluate(
            "(function () { var d = document.createElement('div'); d.id = 'fixedbar'; d.style.cssText = 'position:fixed;left:400px;top:300px;width:200px;height:100px;background:#eee'; document.body.appendChild(d); return 1; })()",
        )
        val rect = anchor("RECT", 410 to 310, 590 to 390)
        assertThat(rect.get("anchor").get("selector").asString()).contains("fixedbar")
        assertThat(rect.get("rel").size()).isEqualTo(2)
        show(rect)
        assertThat(shot().red(400..600, 300..400)).isGreaterThan(20)

        evaluate("(window.scrollTo(0, 100), 1)")
        val scrolled = shot()

        assertThat(scrolled.red(400..600, 300..400)).describedAs("still on the bar").isGreaterThan(20)
        assertThat(scrolled.red(400..600, 190..296)).describedAs("not moved with the document").isZero()
    }

    @Test
    fun a_shape_in_an_inner_scroller_stays_whole_while_its_anchor_shows_hides_when_scrolled_out_and_returns() {
        show(anchor("RECT", 37 to 37, 245 to 145))
        assertThat(shot().red(everywhere, fullHeight)).isGreaterThan(20)

        evaluate("(document.getElementById('scroller').scrollTop = 40, 1)")
        val whole = shot()
        assertThat(whole.red(everywhere, fullHeight)).isGreaterThan(0)
        assertThat(whole.red(37..245, 0..17)).describedAs("the sides of the rect above the scroller are not cut").isGreaterThan(0)

        evaluate("(document.getElementById('scroller').scrollTop = 600, 1)")
        assertThat(shot().red(everywhere, fullHeight)).describedAs("scrolled out").isZero()

        evaluate("(document.getElementById('scroller').scrollTop = 0, 1)")
        assertThat(shot().red(everywhere, fullHeight)).isGreaterThan(20)
    }

    @Test
    fun a_rect_extending_beyond_its_card_is_drawn_and_hit_there() {
        val rect = anchor("RECT", 37 to 37, 262 to 145)   // the card ends at 240
        assertThat(rect.get("anchor").get("selector").asString()).contains("card")
        showItems("r" to rect)
        assertThat(shot().red(250..266, 60..120)).describedAs("right edge beyond the card").isGreaterThan(20)
        assertThat(hit(262, 90)).describedAs("hit where it is drawn").isEqualTo("r")
        assertThat(boxes("r").get(0).get("x").asDouble() + boxes("r").get(0).get("w").asDouble()).isGreaterThanOrEqualTo(262.0)
    }

    @Test
    fun hovering_a_commented_pin_or_mark_shows_its_tooltip_and_clearing_hides_it() {
        val rect = anchor("RECT", 37 to 37, 245 to 145)
        fun item(id: String, comment: String) =
            "{id: '$id', n: 1, status: 'open', kind: 'DRAWING', comment: ${json.writeValueAsString(comment)}, anchor: {selector: 'html', rect: {x: 0, y: 0, w: 1, h: 1}}, shapes: [$rect], targets: []}"

        evaluate("(window.__astrolabe.setAnnotations([${item("c", "  Make this\nbigger  ")}]), 1)")
        browser.settle()
        assertThat(evaluate("window.__astrolabe.hoverAt(37, 90)").asString()).isEqualTo("Make this\nbigger")
        assertThat(evaluate("window.__astrolabe.hoverAt(500, 500)").asString()).describedAs("nothing there").isEmpty()
        evaluate("(window.__astrolabe.hoverAt(37, 90), window.__astrolabe.hoverClear(), 1)")
        assertThat(evaluate("window.__astrolabe.hoverAt(500, 500)").asString()).isEmpty()
        evaluate("(window.__astrolabe.setAnnotations([${item("c", "   ")}]), 1)")
        browser.settle()
        assertThat(evaluate("window.__astrolabe.hoverAt(37, 90)").asString()).describedAs("blank comment").isEmpty()
        evaluate("(window.__astrolabe.setAnnotations([${item("c", "x".repeat(500))}]), 1)")
        browser.settle()
        assertThat(evaluate("window.__astrolabe.hoverAt(37, 90)").asString()).hasSize(301).endsWith("…")
    }

    @Test
    fun saving_the_same_pin_again_keeps_its_hover_so_leaving_it_still_reports() {
        val pin = "{id: 'p1', n: 1, status: 'open', kind: 'ELEMENT', anchor: {selector: '#card', rect: {x: 40, y: 40, w: 200, h: 100}}, comment: 'x'}"
        evaluate("(window.__astrolabe.setAnnotations([$pin]), 1)")
        browser.settle()
        assertThat(types(browser.posts("window.__astrolabe.pointer('move', 40, 40)"))).containsExactly("annotationHover")

        evaluate("(window.__astrolabe.setAnnotations([$pin]), 1)")

        assertThat(types(browser.posts("window.__astrolabe.pointer('leave', 0, 0)"))).containsExactly("annotationLeave")
    }

    @Test
    fun mark_boxes_follow_a_saved_shape_through_an_inner_scroll_and_omit_hidden_ones() {
        showItems("s1" to anchor("RECT", 37 to 37, 245 to 145))
        val before = boxes("s1")
        assertThat(before.size()).isEqualTo(1)
        val y0 = before.get(0).get("y").asDouble()

        // a small scroll: the shape stays inside the scroller, whose clip would otherwise cut the reported box
        evaluate("(document.getElementById('scroller').scrollTop = 10, 1)")
        val moved = boxes("s1")
        assertThat(moved.size()).isEqualTo(1)
        assertThat(moved.get(0).get("y").asDouble()).isCloseTo(y0 - 10, org.assertj.core.data.Offset.offset(2.0))

        evaluate("(document.getElementById('scroller').scrollTop = 600, 1)")
        assertThat(boxes("s1").size()).describedAs("scrolled out").isZero()
    }

    @Test
    fun a_document_anchored_shape_moves_with_the_page_scroll() {
        show(anchor("RECT", 30 to 30, 600 to 480))
        assertThat(shot().red(40..560, 26..34)).isGreaterThan(20)

        evaluate("(window.scrollTo(0, 100), 1)")
        val after = shot()
        assertThat(after.red(40..560, 26..34)).isZero()
        assertThat(after.red(40..560, 376..384)).isGreaterThan(20)
    }

    @Test
    fun a_resize_keeps_the_shape_relative_to_its_element() {
        show(anchor("RECT", 16 to 316, 280 to 424))   // card3 is 40vw wide: 20..276 at 640
        assertThat(shot().red(272..284, 340..380)).isGreaterThan(5)

        browser.resize(480)
        val narrow = shot()   // 40vw of 480 = 192: right edge 212
        assertThat(narrow.red(200..232, 340..380)).isGreaterThan(5)
        assertThat(narrow.red(272..284, 340..380)).isZero()
    }

    @Test
    fun a_removed_element_hides_its_shape() {
        addBox()
        show(anchor("RECT", 396 to 316, 604 to 424))
        assertThat(shot().red(380..620, 300..440)).isGreaterThan(20)

        evaluate("(document.getElementById('doomed').remove(), 1)")

        assertThat(shot().red(everywhere, fullHeight)).isZero()
    }

    @Test
    fun an_spa_route_change_that_replaces_the_content_hides_the_shape_and_clearing_removes_it() {
        addBox()
        show(anchor("RECT", 396 to 316, 604 to 424))
        assertThat(shot().red(380..620, 300..440)).isGreaterThan(20)

        evaluate("(history.pushState({}, '', '#route2'), document.getElementById('doomed').remove(), 1)")
        assertThat(shot().red(everywhere, fullHeight)).isZero()

        evaluate("(window.__astrolabe.setAnnotations([]), 1)")
        assertThat(shot().red(everywhere, fullHeight)).isZero()
    }

    @Test
    fun replacing_the_state_with_the_same_url_is_no_navigation_and_a_real_change_posts_once() {
        val same = browser.postsAfterTimers("history.replaceState({}, '', location.href)")
        assertThat(types(same)).doesNotContain("navigated")

        val changed = browser.postsAfterTimers("(history.pushState({}, '', '#a'), history.replaceState({}, '', '#b'))")

        val navigations = changed.map { json.readTree(it) }.filter { it.get("type").asString() == "navigated" }
        assertThat(navigations).describedAs("both calls of one task make one navigation").hasSize(1)
        assertThat(navigations.single().get("url").asString()).endsWith("#b")
    }

    @Test
    fun hit_mark_finds_a_stroke_a_rect_outline_and_a_small_rect_interior_only() {
        addBox()
        val stroke = anchor("FREEHAND", 30 to 272, 80 to 272, 130 to 272, 180 to 272, 230 to 272)
        val big = anchor("RECT", 396 to 316, 604 to 424)
        val small = anchor("RECT", 30 to 440, 100 to 470)
        showItems("stroke" to stroke, "big" to big, "small" to small)

        assertThat(hit(130, 272)).isEqualTo("stroke")
        assertThat(hit(130, 300)).describedAs("outside the stroke").isNull()
        assertThat(hit(500, 316)).describedAs("big rect outline").isEqualTo("big")
        assertThat(hit(500, 370)).describedAs("big rect interior").isNull()
        assertThat(hit(65, 455)).describedAs("small rect interior").isEqualTo("small")
    }

    @Test
    fun intersecting_marks_needs_a_real_crossing() {
        addBox()
        val stroke = anchor("FREEHAND", 30 to 272, 80 to 272, 130 to 272, 180 to 272, 230 to 272)
        val big = anchor("RECT", 396 to 316, 604 to 424)
        val ellipse = anchor("ELLIPSE", 40 to 440, 240 to 500)
        showItems("stroke" to stroke, "big" to big, "ellipse" to ellipse)

        assertThat(crossing("FREEHAND", 130 to 250, 130 to 300)).contains("stroke")
        assertThat(crossing("FREEHAND", 30 to 400, 230 to 400)).describedAs("far stroke").isEmpty()
        assertThat(crossing("FREEHAND", 450 to 350, 550 to 380)).describedAs("inside the bbox, off the outline").isEmpty()
        assertThat(crossing("FREEHAND", 500 to 300, 500 to 330)).contains("big")
        assertThat(crossing("FREEHAND", 140 to 430, 140 to 450)).describedAs("ellipse boundary").contains("ellipse")
    }

    @Test
    fun a_ring_boundary_crossing_hits() {
        showItems("ring" to anchor("RING", 190 to 115))
        val top = evaluate(
            "(function () { for (var y = 0; y <= 120; y++) { window.__log.length = 0; window.__astrolabe.hitMark('h', 190, y); if (JSON.parse(window.__log[0]).id === 'ring') return y; } return -1; })()",
        ).asInt()
        assertThat(top).describedAs("ring never hit on x=190").isGreaterThanOrEqualTo(0)
        assertThat(crossing("FREEHAND", 190 to top - 15, 190 to top + 3)).contains("ring")
    }

    @Test
    fun a_scrolled_out_mark_never_answers() {
        showItems("m" to anchor("RECT", 37 to 37, 245 to 145))
        assertThat(hit(37, 90)).isEqualTo("m")
        assertThat(boxes("m").size()).isEqualTo(1)

        evaluate("(document.getElementById('scroller').scrollTop = 600, 1)")
        assertThat(hit(37, 90)).isNull()
        assertThat(crossing("FREEHAND", 37 to 20, 37 to 150)).isEmpty()
        assertThat(boxes("m").size()).isZero()
    }

    @Test
    fun selecting_marks_paints_a_box_and_clearing_removes_it() {
        addBox()
        showItems("m" to anchor("RECT", 396 to 316, 604 to 424))
        evaluate("(window.__astrolabe.setSelectedMarks([]), 1)")
        val plain = shot().blue()
        evaluate("(window.__astrolabe.setSelectedMarks(['m']), 1)")
        val selected = shot().blue()
        assertThat(selected).isGreaterThan(plain + 20)
        evaluate("(window.__astrolabe.setSelectedMarks([]), 1)")
        assertThat(shot().blue()).isEqualTo(plain)
    }

    @Test
    fun mark_boxes_wrap_the_mark_with_a_margin_and_follow_an_inner_scroll() {
        showItems("m" to anchor("RECT", 37 to 37, 245 to 145))
        val before = boxes("m").get(0)
        assertThat(before.get("x").asDouble()).isLessThanOrEqualTo(37.0 - 4 + 1)
        assertThat(before.get("y").asDouble()).isLessThanOrEqualTo(37.0 - 4 + 1)
        assertThat(before.get("x").asDouble() + before.get("w").asDouble()).isGreaterThanOrEqualTo(245.0 + 4 - 1)
        assertThat(before.get("y").asDouble() + before.get("h").asDouble()).isGreaterThanOrEqualTo(145.0 + 4 - 1)

        evaluate("(document.getElementById('scroller').scrollTop = 10, 1)")
        val moved = boxes("m")
        assertThat(moved.size()).isEqualTo(1)
        assertThat(moved.get(0).get("y").asDouble()).isCloseTo(before.get("y").asDouble() - 10, org.assertj.core.data.Offset.offset(2.0))
    }

    private val countCreates = "(function () { var n = 0, o = document.createElement; document.createElement = function () { n++; return o.apply(document, arguments); };" +
        " window.__created = function () { var r = n; n = 0; return r; }; window.__restoreCreate = function () { document.createElement = o; }; return 1; })()"

    @Test
    fun the_same_data_twice_changes_nothing_and_builds_no_new_nodes() {
        addBox()
        val a = anchor("RECT", 37 to 37, 245 to 145)
        val b = anchor("RECT", 396 to 316, 604 to 424)
        showItems("a" to a, "b" to b)
        val first = shot()
        val redA = first.red(20..260, 20..160)
        val redB = first.red(380..620, 300..440)
        assertThat(redA).isGreaterThan(20)
        assertThat(redB).isGreaterThan(20)
        evaluate(countCreates)
        try {
            setItems("a" to a, "b" to b)
            assertThat(evaluate("window.__created()").asInt()).describedAs("nodes built by an identical call").isZero()
            val second = shot()
            assertThat(second.red(20..260, 20..160)).isEqualTo(redA)
            assertThat(second.red(380..620, 300..440)).isEqualTo(redB)
        } finally {
            evaluate("(window.__restoreCreate(), 1)")
        }
    }

    @Test
    fun adding_an_item_keeps_the_existing_one_painted_and_builds_only_the_new_pin() {
        addBox()
        val a = anchor("RECT", 37 to 37, 245 to 145)
        val b = anchor("RECT", 396 to 316, 604 to 424)
        showItems("a" to a)
        val before = shot()
        val redA = before.red(20..260, 20..160)
        assertThat(redA).isGreaterThan(20)
        assertThat(before.red(380..620, 300..440)).isZero()
        evaluate(countCreates)
        try {
            setItems("a" to a, "b" to b)
            assertThat(evaluate("window.__created()").asInt()).describedAs("only the new item's pin and box").isLessThanOrEqualTo(2)
        } finally {
            evaluate("(window.__restoreCreate(), 1)")
        }
        val after = shot()
        assertThat(after.red(20..260, 20..160)).isEqualTo(redA)
        assertThat(after.red(380..620, 300..440)).isGreaterThan(20)
    }

    @Test
    fun removing_an_item_removes_only_its_shape() {
        addBox()
        val a = anchor("RECT", 37 to 37, 245 to 145)
        val b = anchor("RECT", 396 to 316, 604 to 424)
        showItems("a" to a, "b" to b)
        val both = shot()
        val redA = both.red(20..260, 20..160)
        assertThat(both.red(380..620, 300..440)).isGreaterThan(20)
        showItems("a" to a)
        val only = shot()
        assertThat(only.red(380..620, 300..440)).describedAs("removed shape").isZero()
        assertThat(only.red(20..260, 20..160)).describedAs("kept shape").isEqualTo(redA)
        assertThat(boxes("b").size()).isZero()
        assertThat(boxes("a").size()).isEqualTo(1)
    }

    @Test
    fun mark_boxes_of_a_small_stroke_in_a_big_element_are_the_strokes_own_bounds() {
        val stroke = anchor("FREEHAND", 60 to 340, 75 to 355, 90 to 345)
        val arrow = anchor("ARROW", 150 to 380, 200 to 400)
        showItems("stroke" to stroke, "arrow" to arrow)
        assertThat(stroke.get("anchor").get("selector").asString()).contains("card3")
        val s = boxes("stroke").get(0)
        assertThat(s.get("x").asDouble()).isBetween(60.0 - 8, 60.0)
        assertThat(s.get("w").asDouble()).isBetween(30.0, 45.0)
        assertThat(s.get("h").asDouble()).isBetween(15.0, 30.0)
        val a = boxes("arrow").get(0)
        assertThat(a.get("x").asDouble()).isBetween(150.0 - 8, 150.0)
        assertThat(a.get("w").asDouble()).isBetween(50.0, 65.0)
        assertThat(a.get("h").asDouble()).isBetween(20.0, 35.0)
    }

    @Test
    fun anchoring_answers_the_crossed_marks_in_the_same_message() {
        showItems("12" to anchor("FREEHAND", 30 to 272, 80 to 272, 130 to 272, 180 to 272, 230 to 272))
        val crossing = ask("anchorShape('r2', {type: 'FREEHAND', points: [{x: 130, y: 250}, {x: 130, y: 300}], width: 3})", "shapeAnchored")
        assertThat((0 until crossing.get("hits").size()).map { crossing.get("hits").get(it).asString() }).containsExactly("12")
        val apart = ask("anchorShape('r3', {type: 'FREEHAND', points: [{x: 30, y: 400}, {x: 230, y: 400}], width: 3})", "shapeAnchored")
        assertThat(apart.get("hits").size()).isZero()
    }

    @Test
    fun replies_about_numeric_string_ids_parse_into_the_hosts_messages() {
        val id = "12"
        showItems(id to anchor("RECT", 37 to 37, 245 to 145))
        val req = java.util.UUID.randomUUID()
        val boxes = InspectorMessage.parse(browser.posts("window.__astrolabe.markBoxes('$req', ['$id'])").single(), com.github.krpkbhdn.astrolabe.web.AnnotationLimits(20, 10, 200, 512, 4.0))
        assertThat(boxes).describedAs("markBoxes reply as the host parses it").isInstanceOf(InspectorMessage.MarkBoxes::class.java)
        assertThat((boxes as InspectorMessage.MarkBoxes).boxes.map { it.id }).containsExactly(12L)
        val hit = InspectorMessage.parse(browser.posts("window.__astrolabe.hitMark('$req', 37, 90)").single(), com.github.krpkbhdn.astrolabe.web.AnnotationLimits(20, 10, 200, 512, 4.0))
        assertThat((hit as InspectorMessage.MarkHit).id).isEqualTo(12L)
    }

    private companion object {
        const val WIDTH = 640
        const val HEIGHT = 520
        const val TOLERANCE = 40
        const val LIMITS = "{maxShapes: 20, maxCovers: 10, maxTargets: 200, maxPoints: 512, maxRel: 20}"
    }
}
