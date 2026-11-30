package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.ui.web.browser.Availability
import com.github.krpkbhdn.astrolabe.ui.web.browser.InspectorBudget
import com.github.krpkbhdn.astrolabe.ui.web.browser.JcefPageHost
import com.github.krpkbhdn.astrolabe.ui.web.browser.JcefRuntime
import com.github.krpkbhdn.astrolabe.ui.web.browser.PageEvent
import com.github.krpkbhdn.astrolabe.ui.web.browser.WebPageHost
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * One real Chromium page for the inspector real tests (`ASTROLABE_REAL_JCEF=1`). Nothing here waits on the clock: every wait ends on an event
 * (the page's `ready` message, a promise resolved in the page, a published frame) and [HANG_GUARD_MILLIS] only bounds a hang.
 * The page's own messages to the host are recorded in the page (`window.__log`), so the host's message budget plays no part;
 * only the replies of [evaluate] travel through it (a reply above 64 KB would be dropped, so summarise big results in the page).
 */
class RealBrowserHarness(private val name: String, private val fixture: String, width: Int = 640, private val height: Int = 520) {
    val json: JsonMapper = JsonMapper.builder().build()
    var viewWidth = width
        private set
    private lateinit var host: WebPageHost
    private lateinit var scope: CoroutineScope
    private val replies = LinkedBlockingQueue<String>()
    private val dir: Path = Path.of("build/inspector-$name-test")
    private var token = 0L

    fun start() {
        assumeTrue(System.getenv("ASTROLABE_REAL_JCEF") == "1", "set ASTROLABE_REAL_JCEF=1 to run the real browser")
        assertThat(JcefRuntime.availability()).isEqualTo(Availability.Ready)
        dir.toFile().deleteRecursively()
        Files.createDirectories(dir)
        // the evaluate replies travel through the host budget, which counts per second of the clock: every call opens a new window, so no reply is ever dropped
        val clock = java.util.concurrent.atomic.AtomicLong()
        host = JcefPageHost.open(dir, inspectorBudget = InspectorBudget { clock.addAndGet(TimeUnit.SECONDS.toNanos(2)) })
        scope = CoroutineScope(Dispatchers.Default)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { host.events.collect { if (it is PageEvent.Inspector) replies.add(it.json) } }
        host.resize(viewWidth, height, 1f)
        load(fixture)
    }

    fun stop() {
        if (!::host.isInitialized) return
        scope.cancel()
        host.close()
        JcefRuntime.shutdown()
    }

    /** Loads a fixture and returns once the inspector of that very document said `ready`; the page recorder is installed before it returns. */
    fun load(file: String) {
        val url = Files.copy(Path.of(FIXTURES, file), dir.resolve(file), StandardCopyOption.REPLACE_EXISTING).toUri().toString()
        replies.clear()
        host.load(url)
        awaitReply { it.startsWith(READY_PREFIX) && json.readTree(it).get("url").asString() == url }   // an earlier document may still announce itself
        evaluate(RECORDER)
    }

    /** The real host, for tests that drive it directly (a screenshot, a frame freeze); the page is the one [load] returned for. */
    fun <T> onHost(block: (WebPageHost) -> T): T = block(host)

    /** Evaluates [expression] in the page (a promise is awaited) and returns its JSON value; a throw fails the test. */
    fun evaluate(expression: String): JsonNode {
        val prefix = "ev${++token}="
        host.runScript(
            "(async function () { return ($expression); })().then(" +
                "function (v) { cefQuery({request: '$prefix' + JSON.stringify(v === undefined ? null : v)}); }, " +
                "function (e) { cefQuery({request: '$prefix' + JSON.stringify({evaluateError: String(e)})}); })",
        )
        val value = json.readTree(awaitReply { it.startsWith(prefix) }.removePrefix(prefix))
        check(!(value.isObject && value.has("evaluateError"))) { "evaluate failed for $expression: ${value.get("evaluateError")}" }
        return value
    }

    /** Returns after the page ran two animation frames, so every layer scheduled before has painted. */
    fun settle() {
        evaluate("new Promise(function (r) { requestAnimationFrame(function () { requestAnimationFrame(function () { r(1); }); }); })")
    }

    /** Runs [js] and returns, as raw JSON in order, the messages the page posted to the host while it ran. */
    fun posts(js: String): List<String> {
        val list = evaluate("(window.__log.length = 0, $js, window.__log.slice())")
        return (0 until list.size()).map { list.get(it).asString() }
    }

    /** Like [posts], but also covers what the page's already queued zero-delay timers post (they run before the timer created here). */
    fun postsAfterTimers(js: String): List<String> {
        val list = evaluate("(window.__log.length = 0, $js, new Promise(function (r) { setTimeout(r, 0); }).then(function () { return window.__log.slice(); }))")
        return (0 until list.size()).map { list.get(it).asString() }
    }

    /** The first [type] message the page posts while [js] runs. */
    fun ask(js: String, type: String): JsonNode =
        posts(js).map { json.readTree(it) }.firstOrNull { it.get("type").asString() == type } ?: error("no $type message for $js")

    /** Runs [trigger] and waits, in the page, for the next [type] message (it may come later, from a timer); [then] is a JS function applied to its raw JSON in the page. */
    fun awaitPost(type: String, trigger: String, then: String = "JSON.parse"): JsonNode =
        evaluate("window.__nextPost('$type', function () { $trigger }).then($then)")

    /** How many [type] messages the page has posted since the last [posts] or [awaitPost]. */
    fun postCount(type: String): Int = evaluate("window.__log.filter(function (s) { return s.indexOf('{\"type\":\"$type\"') === 0; }).length").asInt()

    fun resize(width: Int) {
        host.resize(width, height, 1f)
        viewWidth = width
        evaluate(
            "new Promise(function (r) { if (window.innerWidth === $width) r(1); else window.addEventListener('resize', function f() { " +
                "if (window.innerWidth === $width) { window.removeEventListener('resize', f); r(1); } }); })",
        )
        settle()
    }

    /** The viewport as painted after the page drew what it was asked to: two frames, a forced repaint, then the next published frame. */
    fun shot(): BufferedImage {
        settle()
        val seen = host.frame.value?.version ?: -1L
        host.setHidden(false)   // invalidates the view, CEF repaints it
        runBlocking { withTimeout(HANG_GUARD_MILLIS) { host.frame.first { it != null && it.version > seen } } }
        return ImageIO.read(ByteArrayInputStream(checkNotNull(host.capture(0, 0, viewWidth, height)) { "no frame captured" }))
    }

    private fun awaitReply(accept: (String) -> Boolean): String {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(HANG_GUARD_MILLIS)
        while (true) {
            val left = deadline - System.nanoTime()
            val raw = checkNotNull(if (left > 0) replies.poll(left, TimeUnit.NANOSECONDS) else null) { "the page did not answer within the hang guard" }
            if (accept(raw)) return raw
        }
    }

    companion object {
        const val FIXTURES = "src/test/resources/web-review/fixtures"
        const val HANG_GUARD_MILLIS = 60_000L
        private const val READY_PREFIX = "{\"type\":\"ready\""

        /** Replaces the host callback by a page-side recorder and adds `__nextPost`, `__last` and `__deep` (a chain of nested divs whose selector exceeds the host's 1000 chars). */
        private val RECORDER = """
            (function () {
              window.__log = [];
              window.__waiters = [];
              window.__astrolabeHost = function (s) {
                window.__log.push(s);
                window.__waiters = window.__waiters.filter(function (w) { if (s.indexOf(w.prefix) !== 0) return true; w.resolve(s); return false; });
              };
              window.__nextPost = function (type, trigger) {
                return new Promise(function (resolve) {
                  window.__log.length = 0;
                  window.__waiters.push({ prefix: '{"type":"' + type + '"', resolve: resolve });
                  trigger();
                });
              };
              window.__last = function (type) {
                for (var i = window.__log.length - 1; i >= 0; i--) if (window.__log[i].indexOf('{"type":"' + type + '"') === 0) return window.__log[i];
                return null;
              };
              window.__deep = function (id, css, levelCss, leafCss) {
                var top = document.createElement('div'), inner = top;
                top.id = id;
                top.style.cssText = css;
                for (var i = 0; i < 40; i++) {   // the selector is cut at 25 parts of ~80 chars, so 40 levels exceed the limit; 400 froze the page
                  var d = document.createElement('div');
                  d.setAttribute('data-testid', new Array(61).join('x'));
                  d.style.cssText = levelCss;
                  inner.appendChild(d);
                  inner = d;
                }
                inner.style.cssText = leafCss;
                inner.textContent = 'Leaf';
                document.body.appendChild(top);
                return top;
              };
              return 1;
            })()
        """.trimIndent()
    }
}
