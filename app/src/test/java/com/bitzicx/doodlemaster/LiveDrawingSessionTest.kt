package com.bitzicx.doodlemaster

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class LiveDrawingSessionTest {
    private val gson = Gson()
    private fun chunk(id: String, offset: Int, x: Float, sender: String = "drawer") = gson.fromJson(
        """{"type":"draw_stream","sender_id":"$sender","payload":{"strokeId":"$id","phase":"points","offset":$offset,"points":[{"x":$x,"y":0.5}],"color":"#FF000000","strokeWidth":10}}""",
        GameEvent::class.java)
    private fun draw(id: String) = gson.fromJson(
        """{"type":"draw","sender_id":"drawer","payload":{"strokeId":"$id","points":[{"x":0.1,"y":0.5},{"x":0.2,"y":0.5}],"color":"#FF000000","strokeWidth":10}}""",
        GameEvent::class.java)

    @Test fun batchesAppendWithoutConnectingSeparateStrokesOrDuplicatingFinalDraw() {
        val session = GameSession()
        session.handle(chunk("a", 0, 0.1f))
        session.handle(chunk("a", 1, 0.2f))
        assertEquals(2, session.state.value.paths.single().points.size)
        session.handle(draw("a"))
        session.handle(draw("a"))
        session.handle(chunk("b", 0, 0.7f))
        assertEquals(2, session.state.value.paths.size)
        assertEquals(0.7f, session.state.value.paths.last().points.single().x)
    }

    @Test fun duplicateAndMissingBatchesAreReconciledByCompletedSnapshot() {
        val session = GameSession()
        session.handle(chunk("a", 0, 0.1f))
        session.handle(chunk("a", 0, 0.1f))
        session.handle(chunk("a", 3, 0.8f))
        assertEquals(1, session.state.value.paths.single().points.size)
        session.handle(draw("a"))
        session.handle(chunk("a", 2, 0.9f))
        assertEquals(2, session.state.value.paths.single().points.size)
        assertTrue(session.state.value.paths.single().isComplete)
    }

    @Test fun reconnectWithoutInitialBatchStillReceivesFullStrokeAtCompletion() {
        val session = GameSession()
        session.handle(chunk("a", 5, 0.8f))
        assertTrue(session.state.value.paths.isEmpty())
        session.handle(draw("a"))
        assertEquals(2, session.state.value.paths.single().points.size)
    }

    @Test fun turnEndRemovesOnlyUnfinishedStrokes() {
        val session = GameSession()
        session.handle(draw("completed"))
        session.handle(chunk("unfinished", 0, 0.1f))
        session.handle(gson.fromJson("""{"type":"turn_end","payload":{"word":"cat","scores":{},"guessed_by":{}}}""", GameEvent::class.java))
        assertEquals(listOf("completed"), session.state.value.paths.map { it.strokeId })
        session.handle(chunk("late", 0, 0.1f))
        assertEquals(1, session.state.value.paths.size)
    }

    @Test fun sameStrokeIdsFromDifferentSendersRemainSeparate() {
        val session = GameSession()
        session.handle(chunk("same", 0, 0.1f, "a"))
        session.handle(chunk("same", 0, 0.7f, "b"))
        assertEquals(2, session.state.value.paths.size)
    }
}
