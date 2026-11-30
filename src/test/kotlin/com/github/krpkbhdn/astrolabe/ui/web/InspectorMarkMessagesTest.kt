package com.github.krpkbhdn.astrolabe.ui.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class InspectorMarkMessagesTest {
    private val r = "2d9f1f0e-6b1a-4a5e-9c52-1f2f6a0f7e11"

    @Test
    fun markAnswersNeedAUuidRequestIdAndNumericPositiveIds() {
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":7}""")).isEqualTo(InspectorMessage.MarkHit(r, 7))
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":null}""")).isEqualTo(InspectorMessage.MarkHit(r, null))
        assertThat(InspectorMessage.parse("""{"type":"marksIntersect","reqId":"$r","ids":[3,1]}""")).isEqualTo(InspectorMessage.MarksIntersect(r, listOf(3L, 1L)))
        assertThat(InspectorMessage.parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":4,"x":1,"y":2,"w":3,"h":4}]}"""))
            .isEqualTo(InspectorMessage.MarkBoxes(r, listOf(InspectorMessage.MarkBox(4, Rect(1.0, 2.0, 3.0, 4.0)))))
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"not-a-uuid","id":7}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":"seven"}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":"-7"}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":"0"}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"marksIntersect","reqId":"$r","ids":[0]}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"marksIntersect","reqId":"$r","ids":[${(1..201).joinToString(",")}]}""")).isNull()
        assertThat(InspectorMessage.parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":4,"x":1e999,"y":2,"w":3,"h":4}]}""")).isNull()
    }

    /** The page keeps the pins' ids as decimal strings and answers with them; rejecting those dropped every reply (no chip, a 2 s wait per query). */
    @Test
    fun theIdsOfPinsComeBackAsDecimalStrings() {
        assertThat(InspectorMessage.parse("""{"type":"markHit","reqId":"$r","id":"7"}""")).isEqualTo(InspectorMessage.MarkHit(r, 7))
        assertThat(InspectorMessage.parse("""{"type":"marksIntersect","reqId":"$r","ids":["3","1"]}""")).isEqualTo(InspectorMessage.MarksIntersect(r, listOf(3L, 1L)))
        assertThat(InspectorMessage.parse("""{"type":"markBoxes","reqId":"$r","boxes":[{"id":"4","x":1,"y":2,"w":3,"h":4}]}"""))
            .isEqualTo(InspectorMessage.MarkBoxes(r, listOf(InspectorMessage.MarkBox(4, Rect(1.0, 2.0, 3.0, 4.0)))))
    }

    @Test
    fun markQueriesCallThePageApi() {
        assertThat(InspectorBridge.hitMark("r", 1.0, 2.0)).contains("""hitMark("r",1.0,2.0)""")
        assertThat(InspectorBridge.setSelectedMarks(listOf(3L, 4L))).contains("setSelectedMarks([3,4])")
        assertThat(InspectorBridge.markBoxes("r", listOf(3L))).contains("""markBoxes("r",[3])""")
        assertThat(InspectorBridge.intersectingMarks("r", "RECT", listOf(PointDto(1.0, 2.0)), 3.0))
            .contains("""intersectingMarks("r",{"type":"RECT","points":[{"x":1.0,"y":2.0}],"width":3.0})""")
    }
}
