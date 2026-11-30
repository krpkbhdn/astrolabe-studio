package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class InspectorBridgeTest {
    private val nasty = "a\"b\\c</script>\n  '"

    @Test
    fun hostileStringsStayInsideTheLiteral() {
        val scripts = listOf(
            InspectorBridge.focusAnnotation(nasty),
            InspectorBridge.previewStyle(nasty, mapOf("color" to nasty)),
            InspectorBridge.setAnnotations(listOf(AnnotationPin(nasty, 1, AnnotationAnchor(nasty, nasty, nasty, nasty, null), nasty))),
        )
        scripts.forEach {
            assertThat(it).doesNotContain("</", "\n", " ", " ").contains("\\\"b\\\\c")
        }
    }

    @Test
    fun annotationCallsAreShapedAndEscaped() {
        assertThat(InspectorBridge.anchorShape(nasty, "rect", listOf(PointDto(1.0, 2.0)), 3.0))
            .startsWith("try{window.__astrolabe&&window.__astrolabe.anchorShape(\"a\\\"b")
            .contains("""{"type":"rect","points":[{"x":1.0,"y":2.0}],"width":3.0}""")
            .doesNotContain("</", "\n")
        assertThat(InspectorBridge.marquee("commit", Rect(1.0, 2.0, 3.0, 4.0), "toggle"))
            .contains("""("commit",{"x":1.0,"y":2.0,"w":3.0,"h":4.0},"toggle")""")
        assertThat(InspectorBridge.selectAt(5.0, 6.0, "replace")).contains("""selectAt(5.0,6.0,"replace")""")
        assertThat(InspectorBridge.clearSelection()).isEqualTo("try{window.__astrolabe&&window.__astrolabe.clearSelection()}catch(e){}")
        assertThatThrownBy { InspectorBridge.marquee("x", Rect(0.0, 0.0, 1.0, 1.0), "replace") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { InspectorBridge.selectAt(0.0, 0.0, "add") }.isInstanceOf(IllegalArgumentException::class.java)
        val anchor = AnnotationAnchor(nasty, nasty, nasty, nasty, null)
        val shape = AnnotationShapeDto("arrow", listOf(PointDto(0.0, 1.0)), listOf(PointDto(2.0, 3.0)), 4.0, anchor, listOf(anchor))
        assertThat(InspectorBridge.setAnnotations(listOf(AnnotationPin("1", 1, anchor, "open", "drawing", listOf(shape), listOf(anchor)))))
            .contains(""""kind":"drawing"""", """"shapes":[{""", """"targets":[{""", """"type":"arrow"""", """"covers":[{""").doesNotContain("</", "\n")
    }

    @Test
    fun callsAreGuardedAndShaped() {
        assertThat(InspectorBridge.clearPreview()).isEqualTo("try{window.__astrolabe&&window.__astrolabe.clearPreview()}catch(e){}")
        assertThat(InspectorBridge.setOptions(InspectorToggles(pick = true)))
            .contains("""{"pick":true,"showAll":false,"showBox":true,"showLabels":true,"similar":false,"spacing":[],"contrast":true}""")
        assertThat(InspectorBridge.previewStyle("a", mapOf("color" to "red"))).contains("""{"selector":"a","props":{"color":"red"}}""")
    }

    @Test
    fun pointerAndScrollCallsAreShapedAndKindIsWhitelisted() {
        assertThat(InspectorBridge.pointer("move", 1.5, 2.0)).isEqualTo("""try{window.__astrolabe&&window.__astrolabe.pointer("move",1.5,2.0)}catch(e){}""")
        assertThat(InspectorBridge.scrollBy(0.0, -40.0, 5.0, 6.0)).isEqualTo("try{window.__astrolabe&&window.__astrolabe.scrollBy(0.0,-40.0,5.0,6.0)}catch(e){}")
        assertThatThrownBy { InspectorBridge.pointer(nasty, 0.0, 0.0) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(InspectorBridge.setOptions(InspectorToggles(contrast = false))).contains("\"contrast\":false")
    }

    @Test
    fun bootstrapDefinesHostShimBeforeInspector() {
        val script = InspectorBridge.bootstrapScript(listOf("/*one*/", "/*two*/"))
        assertThat(script).contains("cefQuery").endsWith("})();")
        assertThat(script.indexOf("__astrolabeHost")).isLessThan(script.indexOf("/*one*/"))
        assertThat(script.indexOf("/*one*/")).isLessThan(script.indexOf("/*two*/"))
        assertThat(script.indexOf("__astrolabe.version")).isLessThan(script.indexOf("/*one*/"))
        assertThat(script.split("try {").size - 1).isEqualTo(2)
    }

    @Test
    fun newCallsCarryTheirArguments() {
        assertThat(InspectorBridge.stackAt(1.5, 2.0)).isEqualTo("try{window.__astrolabe&&window.__astrolabe.stackAt(1.5,2.0)}catch(e){}")
        assertThat(InspectorBridge.highlight("a > b")).contains("""highlight("a > b")""")
        assertThat(InspectorBridge.describeSelector("a", "menu")).contains("""describeSelector("a","menu")""")
        assertThat(InspectorBridge.selectAnnotation("7")).contains("""selectAnnotation("7")""")
        assertThat(InspectorBridge.setOptions(InspectorToggles(similar = true, spacing = setOf(SpacingLayer.GAP, SpacingLayer.VALUES))))
            .contains("\"similar\":true,\"spacing\":[\"GAP\",\"VALUES\"]")
        assertThat(InspectorBridge.describeSelector(nasty, nasty)).doesNotContain("</", "\n")
    }

    @Test
    fun captureBoxesCarriesItsRequestId() {
        assertThat(InspectorBridge.captureBoxes("r-1")).isEqualTo("try{window.__astrolabe&&window.__astrolabe.captureBoxes(\"r-1\")}catch(e){}")
    }

    @Test
    fun markQueriesCallThePageApi() {
        assertThat(InspectorBridge.hitMark("r", 1.0, 2.0)).contains("""hitMark("r",1.0,2.0)""")
        assertThat(InspectorBridge.setSelectedMarks(listOf(3L, 4L))).contains("setSelectedMarks([3,4])")
        assertThat(InspectorBridge.markBoxes("r", listOf(3L))).contains("""markBoxes("r",[3])""")
        assertThat(InspectorBridge.markBoxesRenderedScript("r", listOf(3L, 4L))).contains("""markBoxesRendered("r",[3,4])""")
        assertThat(InspectorBridge.markBoxesRenderedScript("a\"</script>", listOf(1L))).doesNotContain("</", "\n")
        assertThat(InspectorBridge.intersectingMarks("r", "RECT", listOf(PointDto(1.0, 2.0)), 3.0))
            .contains("""intersectingMarks("r",{"type":"RECT","points":[{"x":1.0,"y":2.0}],"width":3.0})""")
    }

    @Test
    fun theServiceLimitsAreHandedToThePage() {
        assertThat(InspectorBridge.setLimits(AnnotationLimits(20, 10, 200, 512, 4.0)))
            .contains("""setLimits({"maxShapes":20,"maxCovers":10,"maxTargets":200,"maxPoints":512,"maxRel":4.0})""")
    }
}
