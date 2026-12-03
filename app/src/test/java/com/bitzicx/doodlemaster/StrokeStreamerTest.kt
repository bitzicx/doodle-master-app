package com.bitzicx.doodlemaster

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StrokeStreamerTest {
    @Test fun pointsArriveDuringDragInBoundedBatches() = runTest {
        val events = mutableListOf<GameEvent>()
        val receiver = GameSession()
        val streamer = StrokeStreamer(this, send = { events.add(it); receiver.handle(it); true }, newId = { "stroke-1" })
        streamer.begin(Offset.Zero, Color.Black, 10f, stream = true)
        assertEquals(1, receiver.state.value.paths.single().points.size)
        runCurrent() // Start the frame timer before advancing virtual time.
        repeat(120) { streamer.add(Offset(it / 120f, 0.5f)) }
        advanceTimeBy(32)
        runCurrent()
        assertEquals(1, events.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, events.size)
        assertEquals(121, receiver.state.value.paths.single().points.size)
        assertFalse(receiver.state.value.paths.single().isComplete)
        // No completed draw was sent while the simulated finger was down.
        assertTrue(events.all { it.type == EventType.DRAW_STREAM })
        streamer.finish()
        assertEquals(EventType.DRAW, events.last().type)
        assertEquals(1, receiver.state.value.paths.size)
        assertTrue(receiver.state.value.paths.single().isComplete)
        assertEquals(121, receiver.state.value.paths.single().points.size)
    }

    @Test fun finishIncludesPointsNotYetFlushedAndStopsTimer() = runTest {
        val events = mutableListOf<GameEvent>()
        val receiver = GameSession()
        val streamer = StrokeStreamer(this, send = { events.add(it); receiver.handle(it); true })
        streamer.begin(Offset.Zero, Color.Red, 7f, true)
        streamer.add(Offset(0.3f, 0.4f))
        streamer.finish()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(listOf(EventType.DRAW_STREAM, EventType.DRAW), events.map { it.type })
        assertEquals(2, receiver.state.value.paths.single().points.size)
        assertEquals(Color.Red, receiver.state.value.paths.single().color)
        assertEquals(7f, receiver.state.value.paths.single().strokeWidth)
    }

    @Test fun cancellationRemovesPreviewWithoutCompletingStroke() = runTest {
        val events = mutableListOf<GameEvent>()
        val receiver = GameSession()
        val streamer = StrokeStreamer(this, send = { events.add(it); receiver.handle(it); true })
        streamer.begin(Offset.Zero, Color.Black, 10f, true)
        streamer.cancel()
        advanceTimeBy(100)
        runCurrent()
        assertTrue(receiver.state.value.paths.isEmpty())
        assertEquals("cancel", events.last().payload["phase"].asString)
        assertTrue(events.none { it.type == EventType.DRAW })
    }

    @Test fun oldBackendReceivesOnlyCompletedStroke() = runTest {
        val events = mutableListOf<GameEvent>()
        val streamer = StrokeStreamer(this, send = { events.add(it); true })
        streamer.begin(Offset.Zero, Color.Black, 10f, stream = false)
        streamer.add(Offset(0.5f, 0.5f))
        advanceTimeBy(100)
        runCurrent()
        assertTrue(events.isEmpty())
        streamer.finish()
        assertEquals(EventType.DRAW, events.single().type)
        assertEquals(2, events.single().payload.getAsJsonArray("points").size())
    }

    @Test fun consecutiveGesturesHaveDistinctIdsAndUndoRemovesOneWholeStroke() = runTest {
        val receiver = GameSession()
        val streamer = StrokeStreamer(this, send = { receiver.handle(it); true })
        repeat(2) {
            streamer.begin(Offset.Zero, Color.Black, 10f, true)
            streamer.add(Offset(0.5f, 0.5f))
            streamer.finish()
        }
        val paths = receiver.state.value.paths
        assertEquals(2, paths.size)
        assertNotEquals(paths[0].strokeId, paths[1].strokeId)
        receiver.handle(GameEvent(EventType.UNDO, payload = com.google.gson.JsonObject()))
        assertEquals(1, receiver.state.value.paths.size)
        assertEquals(2, receiver.state.value.paths.single().points.size)
    }
}
