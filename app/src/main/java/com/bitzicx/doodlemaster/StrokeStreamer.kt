package com.bitzicx.doodlemaster

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

/** Sends ordered point batches while retaining a final draw for older clients. */
class StrokeStreamer(
    private val scope: CoroutineScope,
    private val send: (GameEvent) -> Boolean,
    private val frameMillis: Long = 33,
    private val newId: () -> String = { UUID.randomUUID().toString() }
) {
    init { require(frameMillis > 0) }

    private var points = mutableListOf<Offset>()
    private var sentCount = 0
    private var pump: Job? = null
    private var streaming = false
    var activeStrokeId: String? = null
        private set
    var color: Color = Color.Black
        private set
    var width: Float = 10f
        private set

    fun begin(point: Offset, color: Color, width: Float, stream: Boolean) {
        cancel()
        require(point.x.isFinite() && point.y.isFinite() && width.isFinite() && width > 0)
        activeStrokeId = newId()
        this.color = color
        this.width = width
        points = mutableListOf(point)
        sentCount = 0
        streaming = stream
        if (streaming) {
            flush()
            pump = scope.launch {
                while (true) { delay(frameMillis); flush() }
            }
        }
    }

    fun add(point: Offset) {
        if (activeStrokeId == null) return
        require(point.x.isFinite() && point.y.isFinite())
        points.add(point)
    }

    private fun flush() {
        val id = activeStrokeId ?: return
        if (!streaming || sentCount == points.size) return
        val snapshot = DrawnPath(points.drop(sentCount), color, width, id).toJsonObject().apply {
            addProperty("phase", "points")
            addProperty("offset", sentCount)
        }
        if (send(GameEvent(EventType.DRAW_STREAM, payload = snapshot))) sentCount = points.size
    }

    fun finish() {
        val id = activeStrokeId ?: return
        pump?.cancel()
        pump = null
        // Full snapshot also reconciles missed batches after reconnect.
        if (!send(GameEvent(EventType.DRAW, payload = DrawnPath(points.toList(), color, width, id).toJsonObject()))) {
            cancel()
            return
        }
        activeStrokeId = null
        points.clear()
    }

    fun cancel() {
        pump?.cancel()
        pump = null
        val id = activeStrokeId
        if (id != null && streaming) {
            val payload = com.google.gson.JsonObject().apply {
                addProperty("strokeId", id)
                addProperty("phase", "cancel")
            }
            send(GameEvent(EventType.DRAW_STREAM, payload = payload))
        }
        activeStrokeId = null
        points.clear()
    }
}
