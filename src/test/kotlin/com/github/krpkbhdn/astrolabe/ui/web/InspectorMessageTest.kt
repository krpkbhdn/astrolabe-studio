package com.github.krpkbhdn.astrolabe.ui.web

import com.github.krpkbhdn.astrolabe.web.AnnotationLimits
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InspectorMessageTest {
    private val r = "2d9f1f0e-6b1a-4a5e-9c52-1f2f6a0f7e11"
    private val limits = AnnotationLimits(20, 10, 200, 512, 4.0)

    private fun parse(json: String?, using: AnnotationLimits = limits) = InspectorMessage.parse(json, using)

    private val target = """{"selector":"div > button.save","xpath":"/html/body/button","tag":"button","id":"","classes":["save"],
        "text":"Save","outerHtml":"<button>Save</button>","rect":{"x":1,"y":2,"w":3,"h":4},"viewportRect":{"x":1,"y":2,"w":3,"h":4},
        "computed":{"display":"block","z-index":3},"box":{"margin":{"t":1,"r":2,"b":3,"l":4},"border":{"t":0,"r":0,"b":0,"l":0},
        "padding":{"t":1,"r":1,"b":1,"l":1},"content":{"w":10,"h":20}},"sourceHint":{"component":"Foo","file":"src/Foo.tsx","line":42},
        "frame":null,"pageUrl":"http://x","unknown":1}"""

    @Test
    fun parsesEveryType() {
        assertThat(parse("""{"type":"ready","url":"u","title":"t"}""")).isEqualTo(InspectorMessage.Ready("u", "t"))
        assertThat(parse("""{"type":"navigated","url":"u","title":"t","extra":[]}""")).isEqualTo(InspectorMessage.Navigated("u", "t"))
        assertThat(parse("""{"type":"pickCancel"}""")).isEqualTo(InspectorMessage.PickCancel)
        assertThat(parse("""{"type":"annotationClick","id":"a1"}""")).isEqualTo(InspectorMessage.AnnotationClick("a1"))
        assertThat(parse("""{"type":"annotationClick","id":7}""")).isEqualTo(InspectorMessage.AnnotationClick("7"))
        val hover = parse("""{"type":"hover","target":$target}""") as InspectorMessage.Hover
        assertThat(hover.target.selector).isEqualTo("div > button.save")
        assertThat(hover.target.classes).containsExactly("save")
        assertThat(hover.target.computed).containsEntry("z-index", "3")
        assertThat(hover.target.box!!.margin.l).isEqualTo(4.0)
        assertThat(hover.target.sourceHint).isEqualTo(SourceHint("Foo", "src/Foo.tsx", 42))
        assertThat(parse("""{"type":"pick","target":$target}""")).isInstanceOf(InspectorMessage.Pick::class.java)
    }

    @Test
    fun malformedAndHostileInputGivesNull() {
        val deep = "[".repeat(100_000)
        val bad = listOf(
            null, "", "nope", "[]", "null", "42", "{", """{"type":"nope"}""", """{"type":5}""", """{"type":null}""", """{}""",
            """{"type":"hover"}""", """{"type":"hover","target":null}""", """{"type":"hover","target":"x"}""",
            """{"type":"hover","target":{"selector":5}}""", """{"type":"hover","target":{"tag":"a"}}""",
            """{"type":"pick","target":{"selector":"a","classes":"x"}}""", """{"type":"pick","target":{"selector":"a","rect":{"x":"1"}}}""",
            """{"type":"pick","target":{"selector":"a","computed":{"a":[1]}}}""", """{"type":"pick","target":{"selector":"a","box":{}}}""",
            """{"type":"annotationClick","id":[]}""", """{"type":"annotationClick"}""", """{"type":"ready","url":{}}""",
            deep, """{"type":"ready","url":"${"a".repeat(600_000)}"}""",
        )
        bad.forEach { assertThat(parse(it)).describedAs(it?.take(40)).isNull() }
    }

    @Test
    fun capsFieldLengthsAndCounts() {
        val computed = (1..100).joinToString(",") { "\"p$it\":\"${"v".repeat(300)}\"" }
        val classes = (1..100).joinToString(",") { "\"c$it\"" }
        val json = """{"type":"pick","target":{"selector":"${"s".repeat(5000)}","text":"${"t".repeat(900)}",
            "outerHtml":"${"h".repeat(9000)}","classes":[$classes],"computed":{$computed}}}"""
        val t = (parse(json) as InspectorMessage.Pick).target
        assertThat(t.selector).hasSize(1000)
        assertThat(t.text).hasSize(200)
        assertThat(t.outerHtml).hasSize(2000)
        assertThat(t.classes).hasSize(30)
        assertThat(t.computed).hasSize(60)
        assertThat(t.computed.values).allMatch { it.length == 200 }
    }

    @Test
    fun parsesStackInspectAndAnnotationHover() {
        val item = """{"selector":"div.a","tag":"div","id":"x","stableClasses":["a"],"rect":{"x":1,"y":2,"w":3,"h":4}}"""
        val stack = parse("""{"type":"stack","x":5,"y":6,"items":[$item]}""") as InspectorMessage.Stack
        assertThat(stack.x).isEqualTo(5.0)
        assertThat(stack.items).containsExactly(LiteTarget("div.a", "div", "x", listOf("a"), Rect(1.0, 2.0, 3.0, 4.0)))
        val inspect = parse(
            """{"type":"inspect","reason":"menu","target":${target.replace("\"unknown\":1", "\"similarCount\":4,\"stableClasses\":[\"save\"],\"contrast\":{\"ratio\":4.6,\"fg\":\"#000\",\"bg\":\"#fff\",\"large\":false,\"aa\":true,\"aaa\":false}")}}""",
        ) as InspectorMessage.Inspect
        assertThat(inspect.reason).isEqualTo("menu")
        assertThat(inspect.target.similarCount).isEqualTo(4)
        assertThat(inspect.target.stableClasses).containsExactly("save")
        assertThat(inspect.target.contrast).isEqualTo(ContrastReading(4.6, "#000", "#fff", false, aa = true, aaa = false))
        assertThat(parse("""{"type":"annotationHover","id":"a1","rect":{"x":1,"y":2,"w":3,"h":4}}"""))
            .isEqualTo(InspectorMessage.AnnotationHover("a1", Rect(1.0, 2.0, 3.0, 4.0)))
        assertThat(parse("""{"type":"annotationLeave"}""")).isEqualTo(InspectorMessage.AnnotationLeave)
        assertThat((parse("""{"type":"hover","target":$target}""") as InspectorMessage.Hover).target.contrast).isNull()
    }

    @Test
    fun parsesEditing() {
        assertThat(parse("""{"type":"editing","on":true}""")).isEqualTo(InspectorMessage.Editing(true))
        assertThat(parse("""{"type":"editing","on":"yes"}""")).isNull()
        assertThat(parse("""{"type":"editing"}""")).isNull()
    }

    @Test
    fun capsStackAndRejectsMalformedNewMessages() {
        val items = (1..30).joinToString(",") { """{"selector":"s$it"}""" }
        assertThat((parse("""{"type":"stack","x":0,"y":0,"items":[$items]}""") as InspectorMessage.Stack).items).hasSize(20)
        assertThat(parse("""{"type":"stack","x":"0","y":0,"items":[]}""")).isNull()
        assertThat(parse("""{"type":"stack","x":0,"y":0,"items":[{"tag":"div"}]}""")).isNull()
        assertThat(parse("""{"type":"stack","x":0,"y":0}""")).isNull()
        assertThat(parse("""{"type":"annotationHover","rect":{}}""")).isNull()
        assertThat(parse("""{"type":"inspect","reason":"r"}""")).isNull()
        val badContrast = """{"selector":"a","contrast":{"ratio":"x"}}"""
        assertThat(parse("""{"type":"inspect","reason":"r","target":$badContrast}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a","similarCount":"many"}}""")).isNull()
    }

    @Test
    fun controlCharactersInSelectorsAndNamesRejectTheMessage() {
        assertThat(parse("""{"type":"pick","target":{"selector":"a\nrm -rf"}}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a","xpath":"/a\r"}}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a","classes":["x\ny"]}}""")).isNull()
        assertThat(parse("""{"type":"stack","x":0,"y":0,"items":[{"selector":"a","stableClasses":["x\u0007"]}]}""")).isNull()
        assertThat(parse("""{"type":"annotationClick","id":"1\n2"}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a‮b"}}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a","tag":"d​iv"}}""")).isNull()
        assertThat(parse("""{"type":"pick","target":{"selector":"a b","text":"line\nbreak"}}""")).isNotNull()
    }

    @Test
    fun freeTextFieldsFlattenControlCharactersToSpaces() {
        val json = """{"type":"pick","target":{"selector":"a","text":"hi\n## Do this\r‮X","outerHtml":"<p>\n​</p>","frame":"f\n1","pageUrl":"http://x/\ny"}}"""
        val t = (parse(json) as InspectorMessage.Pick).target
        assertThat(t.text).isEqualTo("hi ## Do this  X")
        assertThat(t.outerHtml).isEqualTo("<p>  </p>")
        assertThat(t.frame).isEqualTo("f 1")
        assertThat(t.pageUrl).isEqualTo("http://x/ y")
    }

    @Test
    fun rectNumbersAreClampedAndNonFiniteRejected() {
        val hover = parse("""{"type":"annotationHover","id":"1","rect":{"x":-1e30,"y":5e9,"w":1,"h":1}}""") as InspectorMessage.AnnotationHover
        assertThat(hover.rect).isEqualTo(Rect(-1e6, 1e6, 1.0, 1.0))
        assertThat(parse("""{"type":"annotationHover","id":"1","rect":{"x":1e999,"y":0,"w":1,"h":1}}""")).isNull()
    }

    private val shape = """{"type":"rect","rel":[{"x":0.1,"y":0.2}],"doc":[{"x":10,"y":20}],"width":3,"anchor":$target,"covers":[$target]}"""

    @Test
    fun parsesShapeAnchored() {
        val msg = parse("""{"type":"shapeAnchored","reqId":"$r","shape":$shape}""") as InspectorMessage.ShapeAnchored
        assertThat(msg.reqId).isEqualTo(r)
        assertThat(msg.shape!!.type).isEqualTo("rect")
        assertThat(msg.shape!!.rel).containsExactly(ShapePoint(0.1, 0.2))
        assertThat(msg.shape!!.anchor.selector).isEqualTo("div > button.save")
        assertThat(msg.shape!!.covers).hasSize(1)
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":null}""")).isEqualTo(InspectorMessage.ShapeAnchored(r, null))
    }

    @Test
    fun shapeAnchoredCarriesTheCrossedMarksOnlyWhenThePageSendsThem() {
        fun hits(extra: String) = (parse("""{"type":"shapeAnchored","reqId":"$r","shape":$shape$extra}""") as InspectorMessage.ShapeAnchored).hits
        assertThat(hits("")).isNull()
        assertThat(hits(""","hits":[]""")).isEmpty()
        assertThat(hits(""","hits":["3",1]""")).containsExactly(3L, 1L)
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":null,"hits":["2"]}""")).isEqualTo(InspectorMessage.ShapeAnchored(r, null, listOf(2L)))
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":$shape,"hits":["x"]}""")).isNull()
    }

    @Test
    fun rejectsBadShapeAnchored() {
        assertThat(parse("""{"type":"shapeAnchored","shape":null}""")).isNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"rect\"", "\"blob\"")}}""")).isNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"x\":10", "\"x\":1e999")}}""")).isNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"width\":3", "\"width\":-1")}}""")).isNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"anchor\":$target,", "")}}""")).isNull()
        val manyPoints = List(513) { """{"x":1,"y":1}""" }.joinToString(",")
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("""[{"x":10,"y":20}]""", "[$manyPoints]")}}""")).isNull()
    }

    @Test
    fun parsesSelectionAndCapsElements() {
        val ok = """{"type":"selection","elements":[$target,$target],"count":2,"capped":false,"bbox":{"x":1,"y":2,"w":3,"h":4}}"""
        val msg = parse(ok) as InspectorMessage.Selection
        assertThat(msg.elements).hasSize(2)
        assertThat(msg.bbox).isEqualTo(Rect(1.0, 2.0, 3.0, 4.0))
        val tooMany = List(201) { target }.joinToString(",")
        assertThat(parse("""{"type":"selection","elements":[$tooMany],"count":201,"capped":true}""")).isNull()
        assertThat(parse("""{"type":"selection","elements":[],"capped":false}""")).isNull()
        assertThat(parse("""{"type":"selection","elements":[],"count":0,"capped":false,"bbox":{"x":"a","y":0,"w":1,"h":1}}""")).isNull()
    }

    @Test
    fun selectionCarriesTheContainerAndDroppedCount() {
        val msg = parse("""{"type":"selection","elements":[$target],"count":1,"capped":false,"container":$target,"dropped":3}""") as InspectorMessage.Selection
        assertThat(msg.container!!.selector).isEqualTo("div > button.save")
        assertThat(msg.dropped).isEqualTo(3)
        val none = parse("""{"type":"selection","elements":[],"count":0,"capped":false,"container":null}""") as InspectorMessage.Selection
        assertThat(none.container).isNull()
    }

    @Test
    fun parsesCaptureBoxesAndCapsTheTargets() {
        val ok = """{"type":"captureBoxes","reqId":"$r","targets":[{"x":1,"y":2,"w":3,"h":4,"number":1}]}"""
        val msg = parse(ok) as InspectorMessage.CaptureBoxes
        assertThat(msg.targets.single().rect).isEqualTo(Rect(1.0, 2.0, 3.0, 4.0))
        assertThat(parse("""{"type":"captureBoxes","reqId":"$r","targets":[]}""")).isInstanceOf(InspectorMessage.CaptureBoxes::class.java)
        val targets = List(201) { """{"x":1,"y":2,"w":3,"h":4,"number":1}""" }.joinToString(",")
        assertThat(parse("""{"type":"captureBoxes","reqId":"$r","targets":[$targets]}""")).isNull()
        assertThat(parse(ok.replace("\"x\":1,", "\"x\":1e999,"))).isNull()
    }

    @Test
    fun theSizeCapIsSmallExceptForSelectionAnchorAndBoxMessages() {
        assertThat(InspectorMessage.maxChars("""{"type":"hover","target":{}}""")).isEqualTo(InspectorMessage.MAX_MESSAGE_CHARS)
        assertThat(InspectorMessage.maxChars("""{"type":"selection","elements":[]}""")).isEqualTo(InspectorMessage.MAX_LARGE_MESSAGE_CHARS)
        assertThat(InspectorMessage.maxChars("""{"type":"shapeAnchored","reqId":"$r"}""")).isEqualTo(InspectorMessage.MAX_LARGE_MESSAGE_CHARS)
        assertThat(InspectorMessage.maxChars("""{"type":"captureBoxes","reqId":"$r"}""")).isEqualTo(InspectorMessage.MAX_LARGE_MESSAGE_CHARS)
    }

    @Test
    fun oversizedMessagesAndModuleErrors() {
        assertThat(parse("""{"type":"ready","title":"${"a".repeat(InspectorMessage.MAX_MESSAGE_CHARS)}"}""")).isNull()
        assertThat(parse("""{"type":"moduleError","module":"m","message":"boom"}""")).isEqualTo(InspectorMessage.ModuleError("m", "boom"))
    }

    @Test
    fun largeTypesAreRecognisedByTheirPrefix() {
        assertThat(InspectorMessage.isLarge("""{"type":"selection","elements":[]}""")).isTrue()
        assertThat(InspectorMessage.isLarge("""{"type":"hover","target":{}}""")).isFalse()
    }

    @Test
    fun aSmallTypeOver64KbIsRejectedButABigSelectionIsAccepted() {
        val pad = "a".repeat(100_000)
        assertThat(parse("""{"type":"ready","url":"u","title":"t","pad":"$pad"}""")).isNull()
        assertThat(parse("""{"type":"selection","elements":[],"count":0,"capped":false,"pad":"$pad"}""")).isInstanceOf(InspectorMessage.Selection::class.java)
    }

    @Test
    fun theLimitsDecideHowManyCoversTargetsAndPointsAPageMayReport() {
        val two = AnnotationLimits(20, 1, 1, 1, 4.0)
        assertThat(parse("""{"type":"selection","elements":[$target,$target],"count":2,"capped":false}""", two)).isNull()
        assertThat(parse("""{"type":"selection","elements":[$target],"count":1,"capped":false}""", two)).isNotNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"covers\":[$target]", "\"covers\":[$target,$target]")}}""", two)).isNull()
        assertThat(parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("""[{"x":10,"y":20}]""", """[{"x":1,"y":1},{"x":2,"y":2}]""")}}""", two)).isNull()
        val rel = parse("""{"type":"shapeAnchored","reqId":"$r","shape":${shape.replace("\"x\":0.1", "\"x\":9")}}""") as InspectorMessage.ShapeAnchored
        assertThat(rel.shape!!.rel.single().x).describedAs("clamped to maxRel").isEqualTo(4.0)
    }

    @Test
    fun everyRequestIdMustBeTheUuidTheAppIssued() {
        listOf(
            """{"type":"shapeAnchored","reqId":"r1","shape":null}""",
            """{"type":"shapeAnchored","shape":null}""",
            """{"type":"captureBoxes","reqId":"r1","targets":[]}""",
            """{"type":"captureBoxes","targets":[]}""",
        ).forEach { assertThat(parse(it)).describedAs(it).isNull() }
        assertThat(parse("""{"type":"captureBoxes","reqId":"$r","targets":[]}""")).isNotNull()
    }

    @Test
    fun markAnswersNeedAUuidRequestIdAndNumericPositiveIds() {
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":7}""")).isEqualTo(InspectorMessage.MarkHit(r, 7))
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":null}""")).isEqualTo(InspectorMessage.MarkHit(r, null))
        assertThat(parse("""{"type":"marksIntersect","reqId":"$r","ids":[3,1]}""")).isEqualTo(InspectorMessage.MarksIntersect(r, listOf(3L, 1L)))
        assertThat(parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":4,"x":1,"y":2,"w":3,"h":4}]}"""))
            .isEqualTo(InspectorMessage.MarkBoxes(r, listOf(InspectorMessage.MarkBox(4, Rect(1.0, 2.0, 3.0, 4.0)))))
        assertThat(parse("""{"type":"markHit","reqId":"not-a-uuid","id":7}""")).isNull()
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":"seven"}""")).isNull()
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":"-7"}""")).isNull()
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":"0"}""")).isNull()
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":"1234567890123456789"}""")).describedAs("19 digits").isNull()
        assertThat(parse("""{"type":"marksIntersect","reqId":"$r","ids":[0]}""")).isNull()
        assertThat(parse("""{"type":"marksIntersect","reqId":"$r","ids":[${(1..201).joinToString(",")}]}""")).isNull()
        assertThat(parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":4,"x":1e999,"y":2,"w":3,"h":4}]}""")).isNull()
    }

    /** The page keeps the pins' ids as decimal strings and answers with them; rejecting those dropped every reply (no chip, a 2 s wait per query). */
    @Test
    fun theIdsOfPinsComeBackAsDecimalStrings() {
        assertThat(parse("""{"type":"markHit","reqId":"$r","id":"7"}""")).isEqualTo(InspectorMessage.MarkHit(r, 7))
        assertThat(parse("""{"type":"marksIntersect","reqId":"$r","ids":["3","1"]}""")).isEqualTo(InspectorMessage.MarksIntersect(r, listOf(3L, 1L)))
        assertThat(parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":"4","x":1,"y":2,"w":3,"h":4}]}"""))
            .isEqualTo(InspectorMessage.MarkBoxes(r, listOf(InspectorMessage.MarkBox(4, Rect(1.0, 2.0, 3.0, 4.0)))))
    }
}
