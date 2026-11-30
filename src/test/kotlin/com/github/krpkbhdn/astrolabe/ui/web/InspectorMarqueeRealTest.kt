package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.Availability
import com.github.krpkbhdn.astrolabe.ui.web.browser.JcefPageHost
import com.github.krpkbhdn.astrolabe.ui.web.browser.JcefRuntime
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageEvent
import com.github.krpkbhdn.astrolabe.ui.web.browser.WebPageHost
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** Marquee and click selection in the real Chromium: `ASTROLABE_REAL_JCEF=1 ./gradlew test --tests '*InspectorMarqueeRealTest'`. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InspectorMarqueeRealTest {
    private val timeoutMillis = 10_000L
    private val json = JsonMapper.builder().build()
    private lateinit var host: WebPageHost
    private lateinit var scope: CoroutineScope
    private val events = LinkedBlockingQueue<PageEvent>()

    @BeforeAll
    fun startBrowser() {
        assumeTrue(System.getenv("ASTROLABE_REAL_JCEF") == "1", "set ASTROLABE_REAL_JCEF=1 to run the real browser")
        assertThat(JcefRuntime.availability()).isEqualTo(Availability.Ready)
        val dir = Files.createDirectories(Path.of("build/inspector-marquee-test"))
        dir.toFile().deleteRecursively()
        Files.createDirectories(dir)
        val page = Files.copy(Path.of("src/test/resources/web-review/fixtures/marquee.html"), dir.resolve("marquee.html")).toUri().toString()
        host = JcefPageHost.open(dir)
        scope = CoroutineScope(Dispatchers.Default)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { host.events.collect { events.add(it) } }
        host.resize(640, 520, 1f)
        host.load(page)
        val end = System.currentTimeMillis() + timeoutMillis
        while ((host.page.value.url != page || host.page.value.loading) && System.currentTimeMillis() < end) Thread.sleep(20)
        Thread.sleep(500)
    }

    @AfterAll
    fun stopBrowser() {
        if (!::host.isInitialized) return
        scope.cancel()
        host.close()
        JcefRuntime.shutdown()
    }

    @BeforeEach
    fun reset() {
        evaluate("(window.__astrolabe.clearSelection(), 1)")
        Thread.sleep(250)   // the page posts the cleared selection asynchronously
    }

    private fun evaluate(expression: String): JsonNode {
        events.clear()
        host.runScript("cefQuery({request: 'ev=' + JSON.stringify($expression)})")
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            val event = events.poll(100, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.startsWith("ev=")) return json.readTree(event.json.removePrefix("ev="))
        }
        error("no answer for $expression")
    }

    /** Runs [call] and returns the `selection` message the page posts for it. */
    private fun selection(call: String): JsonNode {
        events.clear()
        host.runScript(call)
        val end = System.currentTimeMillis() + timeoutMillis
        var last: JsonNode? = null
        var quietUntil = Long.MAX_VALUE
        while (System.currentTimeMillis() < minOf(end, quietUntil)) {
            val event = events.poll(50, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.contains("\"type\":\"selection\"")) {
                last = json.readTree(event.json)
                quietUntil = System.currentTimeMillis() + 250   // the last message of a burst wins
            }
        }
        if (last != null) return last
        error("no selection message for $call")
    }

    private fun ids(message: JsonNode): List<String> {
        val selectors = (0 until message.get("elements").size()).map { message.get("elements").get(it).get("selector").asString() }
        if (selectors.isEmpty()) return emptyList()
        val list = selectors.joinToString(",", "[", "]") { json.writeValueAsString(it) }
        val answer = evaluate("$list.map(function (s) { var e = window.__astrolabe.resolveSelector(s); return e ? (e.id || '?') : null; })")
        return (0 until answer.size()).map { answer.get(it).asString() }
    }

    private fun marquee(x: Int, y: Int, w: Int, h: Int, mode: String = "replace") =
        ids(selection("window.__astrolabe.marquee('commit', {x: $x, y: $y, w: $w, h: $h}, '$mode')"))

    private fun click(x: Int, y: Int, mode: String = "replace") = ids(selection("window.__astrolabe.selectAt($x, $y, '$mode')"))

    private fun captureBoxes(): JsonNode {
        events.clear()
        host.runScript("window.__astrolabe.captureBoxes('cb1')")
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < end) {
            val event = events.poll(100, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.contains("\"type\":\"captureBoxes\"")) return json.readTree(event.json)
        }
        error("no captureBoxes message")
    }

    private fun idOf(anchor: JsonNode): String {
        assertThat(anchor.isNull).describedAs("anchor").isFalse()
        return evaluate("(function (e) { return e ? (e.id || e.className) : null; })(window.__astrolabe.resolveSelector(${json.writeValueAsString(anchor.get("selector").asString())}))").asString()
    }

    @Test
    fun selection_container_is_the_parent_of_two_cards_and_of_a_single_element() {
        val two = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        assertThat(idOf(two.get("container"))).isEqualTo("cards")
        assertThat(two.get("dropped").asInt()).isZero()

        val one = selection("window.__astrolabe.selectAt(30, 25, 'replace')")
        assertThat(idOf(one.get("container"))).isEqualTo("cardA")

        val none = selection("window.__astrolabe.clearSelection()")
        assertThat(none.get("container").isNull).isTrue()
    }

    @Test
    fun selection_box_is_the_union_of_the_selected_elements_and_null_without_a_selection() {
        selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        events.clear()
        host.runScript("window.__astrolabe.selectionBox('00000000-0000-0000-0000-000000000001')")
        val end = System.currentTimeMillis() + timeoutMillis
        var box: JsonNode? = null
        while (box == null && System.currentTimeMillis() < end) {
            val event = events.poll(100, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.contains("\"type\":\"selectionBox\"")) box = json.readTree(event.json).get("box")
        }
        assertThat(box).isNotNull()
        assertThat(box!!.isNull).isFalse()
        assertThat(box.get("w").asDouble()).isGreaterThan(0.0)
        assertThat(box.get("h").asDouble()).isGreaterThan(0.0)
        selection("window.__astrolabe.clearSelection()")
        events.clear()
        host.runScript("window.__astrolabe.selectionBox('00000000-0000-0000-0000-000000000002')")
        var none: JsonNode? = null
        val end2 = System.currentTimeMillis() + timeoutMillis
        while (none == null && System.currentTimeMillis() < end2) {
            val event = events.poll(100, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.contains("\"type\":\"selectionBox\"")) none = json.readTree(event.json)
        }
        assertThat(none!!.get("box").isNull).isTrue()
    }

    @Test
    fun capture_boxes_lists_numbered_targets_of_the_selection() {
        selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')")
        val boxes = captureBoxes()
        assertThat(boxes.get("reqId").asString()).isEqualTo("cb1")
        assertThat(boxes.get("shapes").size()).isZero()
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
    fun a_leaf_inside_a_shadow_root_is_reachable() {
        val message = selection("window.__astrolabe.marquee('commit', {x: 405, y: 155, w: 40, h: 20}, 'replace')")

        assertThat(message.get("elements").get(0).get("selector").asString()).contains(">>>")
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

    private fun selectionMessages(quietMillis: Long): List<JsonNode> {
        val found = mutableListOf<JsonNode>()
        var quietUntil = System.currentTimeMillis() + quietMillis
        val end = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < minOf(end, quietUntil)) {
            val event = events.poll(50, TimeUnit.MILLISECONDS)
            if (event is PageEvent.Inspector && event.json.contains("\"type\":\"selection\"")) {
                found.add(json.readTree(event.json))
                quietUntil = System.currentTimeMillis() + quietMillis
            }
        }
        return found
    }

    @Test
    fun a_long_marquee_preview_posts_far_fewer_selection_messages_than_calls_and_commit_posts_the_final_state() {
        val expected = selection("window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace')").get("count").asInt()
        reset()
        events.clear()
        host.runScript(
            "(function () { var n = 0, t = setInterval(function () { n++;" +
                "window.__astrolabe.marquee('preview', {x: 0, y: 0, w: 20 + (n % 245), h: 150}, 'replace');" +
                "if (n >= 100) { clearInterval(t); window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace'); } }, 10); })()",
        )

        val messages = selectionMessages(1_000)

        assertThat(messages.size).describedAs("selection messages for 100 preview calls").isLessThan(40)
        assertThat(messages).isNotEmpty()
        assertThat(messages.last().get("count").asInt()).isEqualTo(expected)
    }

    @Test
    fun commit_right_after_previews_posts_the_final_state_once_and_at_once() {
        reset()
        events.clear()
        host.runScript(
            "(function () { for (var i = 0; i < 50; i++) window.__astrolabe.marquee('preview', {x: 0, y: 0, w: 30 + i, h: 150}, 'replace');" +
                "window.__astrolabe.marquee('commit', {x: 0, y: 0, w: 265, h: 150}, 'replace'); })()",
        )

        val messages = selectionMessages(600)

        assertThat(messages).hasSize(1)
        assertThat(messages.single().get("count").asInt()).isGreaterThan(0)
    }

    @Test
    fun more_than_200_elements_are_capped_and_flagged() {
        evaluate(
            "(function () { var c = document.createElement('div'); c.id = 'many'; c.style.cssText = 'position:absolute;left:400px;top:0;width:240px;height:100px';" +
                "for (var i = 0; i < 250; i++) { var d = document.createElement('span'); d.className = 'dot'; d.style.cssText = 'float:left;width:4px;height:4px;background:#999'; c.appendChild(d); }" +
                "document.body.appendChild(c); return 1; })()",
        )
        try {
            val message = selection("window.__astrolabe.marquee('commit', {x: 395, y: 0, w: 245, h: 30}, 'replace')")

            assertThat(message.get("capped").asBoolean()).isTrue()
            assertThat(message.get("count").asInt()).isEqualTo(200)
            assertThat(message.get("elements").size()).isEqualTo(200)
        } finally {
            evaluate("(document.getElementById('many').remove(), 1)")
        }
    }
}
