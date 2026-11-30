package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import tools.jackson.databind.JsonNode

/** Marquee and click selection in the real Chromium: `ASTROLABE_REAL_JCEF=1 ./gradlew test --tests '*InspectorMarqueeRealTest'`. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InspectorMarqueeRealTest {
    private val browser = RealBrowserHarness("marquee", "marquee.html")
    private val json = browser.json

    @BeforeAll
    fun startBrowser() {
        browser.start()
        // the selection message of up to 200 elements is too big for an evaluate reply: it is summarised in the page
        evaluate(
            "(window.__brief = function (s) { if (!s) return null; var m = JSON.parse(s);" +
                "var id = function (sel) { var e = window.__astrolabe.resolveSelector(sel); return e ? (e.id || e.className || '?') : null; };" +
                "return { count: m.count, dropped: m.dropped, capped: m.capped, size: m.elements.length, bbox: m.bbox," +
                "numbers: m.elements.map(function (e) { return e.number; }), ids: m.elements.map(function (e) { return id(e.selector); })," +
                "container: m.container ? id(m.container.selector) : null }; }, 1)",
        )
    }

    @AfterAll
    fun stopBrowser() = browser.stop()

    @BeforeEach
    fun reset() {
        evaluate(
            "(window.__astrolabe.setLimits($LIMITS), window.__astrolabe.clearSelection()," +
                "['tmp', 'many', 'only', 'dw'].forEach(function (i) { var e = document.getElementById(i); if (e) e.remove(); }), 1)",
        )
    }

    private fun evaluate(expression: String): JsonNode = browser.evaluate(expression)

    /** Runs [call] and summarises the last `selection` message the page posted meanwhile. */
    private fun selection(call: String): JsonNode {
        val brief = evaluate("(window.__log.length = 0, $call, window.__brief(window.__last('selection')))")
        check(!brief.isNull) { "no selection message for $call" }
        return brief
    }

    private fun ids(brief: JsonNode): List<String> = (0 until brief.get("ids").size()).map { brief.get("ids").get(it).asString() }

    private fun marquee(x: Int, y: Int, w: Int, h: Int, mode: String = "replace") =
        ids(selection("window.__astrolabe.marquee('commit', {x: $x, y: $y, w: $w, h: $h}, '$mode')"))

    private fun click(x: Int, y: Int, mode: String = "replace") = ids(selection("window.__astrolabe.selectAt($x, $y, '$mode')"))

    private fun captureBoxes(): JsonNode = browser.ask("window.__astrolabe.captureBoxes('cb1')", "captureBoxes")

    private fun addTmp(html: String) = evaluate(
        "(function () { var d = document.createElement('div'); d.id = 'tmp'; d.innerHTML = ${json.writeValueAsString(html)}; document.body.appendChild(d); return 1; })()",
    )

    private fun addDots(count: Int) = evaluate(
        "(function () { var c = document.createElement('div'); c.id = 'many'; c.style.cssText = 'position:absolute;left:400px;top:0;width:240px;height:100px';" +
            "for (var i = 0; i < $count; i++) { var d = document.createElement('span'); d.className = 'dot'; d.style.cssText = 'float:left;width:4px;height:4px;background:#999'; c.appendChild(d); }" +
            "document.body.appendChild(c); return 1; })()",
    )

    @Test
    fun selection_container_is_the_parent_of_two_cards_and_of_a_single_element() {
        val two = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        assertThat(two.get("container").asString()).isEqualTo("cards")
        assertThat(two.get("dropped").asInt()).isZero()
        assertThat(two.get("capped").asBoolean()).isFalse()

        val one = selection("window.__astrolabe.selectAt(30, 25, 'replace')")
        assertThat(one.get("container").asString()).isEqualTo("cardA")

        val none = selection("window.__astrolabe.clearSelection()")
        assertThat(none.get("container").isNull).isTrue()
    }

    @Test
    fun selection_box_is_the_union_of_the_selected_elements_and_null_without_a_selection() {
        selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        val box = browser.ask("window.__astrolabe.selectionBox('00000000-0000-0000-0000-000000000001')", "selectionBox").get("box")
        assertThat(box.isNull).isFalse()
        assertThat(box.get("w").asDouble()).isGreaterThan(0.0)
        assertThat(box.get("h").asDouble()).isGreaterThan(0.0)

        selection("window.__astrolabe.clearSelection()")
        val none = browser.ask("window.__astrolabe.selectionBox('00000000-0000-0000-0000-000000000002')", "selectionBox")
        assertThat(none.get("box").isNull).isTrue()
    }

    @Test
    fun capture_boxes_lists_numbered_targets_of_the_selection() {
        selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        val boxes = captureBoxes()
        assertThat(boxes.get("reqId").asString()).isEqualTo("cb1")
        assertThat(boxes.has("shapes")).describedAs("the reply carries no shapes").isFalse()
        assertThat(boxes.get("targets").size()).isEqualTo(2)
        val first = boxes.get("targets").get(0)
        assertThat(first.get("number").asInt()).isEqualTo(1)
        assertThat(first.get("x").asDouble()).isBetween(5.0, 15.0)
        assertThat(first.get("w").asDouble()).isBetween(110.0, 130.0)
        assertThat(boxes.get("targets").get(1).get("number").asInt()).isEqualTo(2)
    }

    @Test
    fun two_cards_fully_inside_beat_their_inner_heading_and_button() {
        assertThat(marquee(0, 0, 265, 150)).containsExactly("cardA", "cardB")
    }

    @Test
    fun partially_hit_siblings_at_one_level_are_all_selected() {
        assertThat(marquee(15, 205, 55, 80)).containsExactly("mh", "mp", "mb")
    }

    @Test
    fun buttons_of_two_menus_are_selected_as_buttons_not_as_menus() {
        assertThat(marquee(15, 325, 310, 99)).containsExactly("i1", "i2", "i3", "i4", "i5", "j1")
    }

    @Test
    fun offscreen_carousel_slides_are_never_selected() {
        assertThat(marquee(295, 445, 105, 30)).containsExactly("s1")
        assertThat(marquee(290, 435, 230, 70)).containsExactly("carousel")
    }

    @Test
    fun clipped_cells_of_a_row_are_not_pulled_in_when_a_peer_row_is_hit() {
        // rowA is a clipped strip of three classed cells (only ca1 shows), rowB a row of two cells partly hit by the marquee
        addTmp(
            "<div id='rowA' class='row' style='position:absolute;left:510px;top:200px;width:100px;height:30px;overflow:hidden;display:flex'>" +
                "<b id='ca1' class='cell' style='display:block;flex:none;width:100px;height:40px'>A1</b>" +
                "<b id='ca2' class='cell' style='display:block;flex:none;width:100px;height:40px'>A2</b>" +
                "<b id='ca3' class='cell' style='display:block;flex:none;width:100px;height:40px'>A3</b></div>" +
                "<div id='rowB' class='row' style='position:absolute;left:510px;top:240px;width:200px;display:flex'>" +
                "<b id='cb1' class='cell' style='display:block;flex:none;width:100px;height:40px'>B1</b>" +
                "<b id='cb2' class='cell' style='display:block;flex:none;width:100px;height:40px'>B2</b></div>",
        )

        assertThat(marquee(505, 195, 110, 60)).containsExactly("rowA", "rowB")
    }

    @Test
    fun a_leaf_inside_a_shadow_root_is_reachable() {
        val message = selection("window.__astrolabe.marquee('commit', {x: 405, y: 155, w: 40, h: 20}, 'replace')")

        assertThat(ids(message)).containsExactly("sb")
    }

    @Test
    fun click_selects_one_lifted_element() {
        assertThat(click(30, 25)).containsExactly("hA")
        assertThat(click(30, 55)).containsExactly("bA")
        assertThat(click(630, 300)).isEmpty()
    }

    @Test
    fun ctrl_toggle_is_xor_for_marquee_and_click() {
        assertThat(click(30, 25)).containsExactly("hA")
        assertThat(marquee(135, 0, 130, 150, "toggle")).containsExactly("hA", "cardB")
        assertThat(marquee(135, 0, 130, 150, "toggle")).containsExactly("hA")
        assertThat(click(150, 25, "toggle")).containsExactly("hA", "hB")
        assertThat(click(30, 25, "toggle")).containsExactly("hB")
    }

    @Test
    fun ctrl_click_aligns_only_the_new_element_and_leaves_earlier_clicks_alone() {
        assertThat(click(30, 25)).containsExactly("hA")

        assertThat(click(145, 5, "toggle")).describedAs("the heading stays a heading, only the new card is added").containsExactly("hA", "cardB")
    }

    @Test
    fun a_toggle_marquee_replaces_a_selected_shadow_host_by_the_element_inside_it() {
        assertThat(click(550, 160)).containsExactly("shost")

        assertThat(marquee(405, 155, 40, 20, "toggle")).describedAs("contains() would not see the host as an ancestor").containsExactly("sb")
    }

    @Test
    fun dragging_the_whole_of_a_short_page_selects_its_content() {
        evaluate(
            "(function () { window.__hidden = [].slice.call(document.body.children).map(function (c) { return [c, c.style.display]; });" +
                "window.__hidden.forEach(function (h) { h[0].style.display = 'none'; }); document.body.style.height = '200px';" +
                "var d = document.createElement('div'); d.id = 'only'; d.textContent = 'Only'; d.style.cssText = 'width:200px;height:50px'; document.body.appendChild(d); return 1; })()",
        )
        try {
            assertThat(marquee(0, 0, 640, 200)).containsExactly("only")
        } finally {
            evaluate(
                "(function () { document.getElementById('only').remove(); document.body.style.height = '';" +
                    "window.__hidden.forEach(function (h) { h[0].style.display = h[1]; }); return 1; })()",
            )
        }
    }

    @Test
    fun a_fixed_child_that_escapes_an_overflow_wrapper_is_found() {
        addTmp(
            "<div style='position:absolute;left:300px;top:300px;width:100px;height:40px;overflow:hidden'>" +
                "<div id='fx' style='position:fixed;left:520px;top:220px;width:80px;height:30px'>FIXED</div></div>",
        )

        assertThat(marquee(510, 210, 100, 50)).containsExactly("fx")
    }

    @Test
    fun an_element_whose_selector_is_too_long_is_dropped_without_shifting_the_numbers_of_the_others() {
        evaluate(
            "(function () { var w = window.__deep('dw', 'position:absolute;left:10px;top:152px;width:100px', 'height:2000px', 'height:30px;background:#ddd');" +
                "document.body.insertBefore(w, document.body.firstChild); return 1; })()",
        )

        val message = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 185}, 'replace')")

        assertThat(message.get("count").asInt()).isEqualTo(3)
        assertThat(message.get("dropped").asInt()).isEqualTo(1)
        assertThat(ids(message)).containsExactly("cardA", "cardB")
        assertThat((0 until message.get("numbers").size()).map { message.get("numbers").get(it).asInt() }).describedAs("the leaf is number 1").containsExactly(2, 3)
        val targets = captureBoxes().get("targets")
        assertThat((0 until targets.size()).map { targets.get(it).get("number").asInt() }).describedAs("badges and capture keep the page numbering").containsExactly(1, 2, 3)
    }

    @Test
    fun a_selection_survives_a_state_change_to_the_same_url_and_ends_with_a_real_navigation() {
        marquee(0, 0, 265, 150)
        try {
            browser.postsAfterTimers("history.replaceState({}, '', location.href)")
            assertThat(captureBoxes().get("targets").size()).describedAs("same URL").isEqualTo(2)

            browser.postsAfterTimers("history.replaceState({}, '', '#moved')")
            assertThat(captureBoxes().get("targets").size()).describedAs("another URL").isZero()
        } finally {
            browser.postsAfterTimers("history.replaceState({}, '', location.href.split('#')[0])")
        }
    }

    @Test
    fun previews_in_one_burst_post_one_selection_for_the_last_rect() {
        val expected = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')").get("count").asInt()
        reset()

        val burst = "for (var i = 0; i < 100; i++) window.__astrolabe.marquee('preview', {x: 0, y: 0, w: 20 + (i % 245), h: 150}, 'replace');" +
            "window.__astrolabe.marquee('preview', {x: 0, y: 0, w: 265, h: 150}, 'replace');"
        val posted = browser.awaitPost("selection", burst, "window.__brief")   // the page decides when: at once or from its throttle timer
        browser.settle()

        assertThat(posted.get("count").asInt()).isEqualTo(expected)
        assertThat(browser.postCount("selection")).describedAs("one compute and one post for the whole burst").isEqualTo(1)
    }

    @Test
    fun commit_right_after_previews_posts_the_final_state_once_and_at_once() {
        val messages = browser.posts(
            "(function () { for (var i = 0; i < 50; i++) window.__astrolabe.marquee('preview', {x: 0, y: 0, w: 30 + i, h: 150}, 'replace');" +
                "window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace'); })()",
        ).map { json.readTree(it) }.filter { it.get("type").asString() == "selection" }

        assertThat(messages).hasSize(1)
        assertThat(messages.single().get("count").asInt()).isEqualTo(2)
        browser.settle()
        assertThat(browser.postCount("selection")).describedAs("the cancelled preview frame posts nothing more").isEqualTo(1)
    }

    @Test
    fun more_than_200_elements_are_capped_and_flagged() {
        addDots(250)

        val message = selection("window.__astrolabe.marquee('commit', {x: 395, y: 0, w: 245, h: 30}, 'replace')")

        assertThat(message.get("capped").asBoolean()).isTrue()
        assertThat(message.get("count").asInt()).isEqualTo(200)
        assertThat(message.get("size").asInt()).isEqualTo(200)
    }

    @Test
    fun the_host_limit_for_targets_replaces_the_default_cap() {
        addDots(20)
        evaluate("(window.__astrolabe.setLimits({maxTargets: 7}), 1)")

        val message = selection("window.__astrolabe.marquee('commit', {x: 395, y: 0, w: 245, h: 30}, 'replace')")

        assertThat(message.get("capped").asBoolean()).isTrue()
        assertThat(message.get("count").asInt()).isEqualTo(7)
    }

    @Test
    fun a_walk_cut_short_by_its_visit_limit_flags_the_selection_as_capped() {
        evaluate(
            "(function () { var d = document.createElement('div'); d.id = 'many'; d.style.cssText = 'position:absolute;left:600px;top:300px;width:1px;height:1px';" +
                "d.innerHTML = new Array(13001).join('<i></i>'); document.body.insertBefore(d, document.body.firstChild); return 1; })()",
        )

        val message = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")

        assertThat(message.get("capped").asBoolean()).isTrue()
    }

    private companion object {
        const val LIMITS = "{maxShapes: 20, maxCovers: 10, maxTargets: 200, maxPoints: 512, maxRel: 20}"
    }
}
