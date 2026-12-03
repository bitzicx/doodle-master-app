package com.bitzicx.doodlemaster

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// Immutable room data keeps socket ordering independent of Compose collectors.
data class GameSessionState(
    val room: BaseRoom? = null,
    val turnStart: TurnStartPayload? = null,
    val turnEnd: TurnEndPayload? = null,
    val timer: Int = 40,
    val turnSequence: Long = 0,
    val paths: List<DrawnPath> = emptyList(),
    val messages: List<Chat> = emptyList(),
    val finalScores: Map<String, Int>? = null,
    val playerNames: Map<String, String> = emptyMap()
)

class GameSession {
    private val gson = Gson()
    private val _state = MutableStateFlow(GameSessionState())
    val state = _state.asStateFlow()

    fun reset() { _state.value = GameSessionState() }

    fun handle(event: GameEvent) {
        _state.update { state ->
            when (event.type) {
                EventType.UPDATE -> {
                    val room = gson.fromJson(event.payload, BaseRoom::class.java)
                    state.copy(room = room, playerNames = state.playerNames + room.players.mapValues { it.value.username })
                }
                EventType.DRAW -> {
                    val path = decodePath(event, complete = true)
                    val index = state.paths.indexOfLast { sameStroke(it, path) }
                    state.copy(paths = if (index < 0) state.paths + path
                        else state.paths.toMutableList().apply { set(index, path) })
                }
                EventType.DRAW_STREAM -> applyStream(state, event)
                EventType.CHAT -> state.copy(messages = state.messages + Chat(event.senderId, event.payload["message"].asString))
                EventType.TURN_START -> {
                    val turn = gson.fromJson(event.payload, TurnStartPayload::class.java)
                    state.copy(turnStart = turn, turnEnd = null, timer = turn.duration.coerceAtLeast(0),
                        paths = emptyList(), turnSequence = state.turnSequence + 1)
                }
                EventType.TURN_END -> state.copy(turnEnd = gson.fromJson(event.payload, TurnEndPayload::class.java),
                    paths = state.paths.filter { it.isComplete })
                EventType.GAME_OVER -> state.copy(
                    finalScores = gson.fromJson(event.payload, object : TypeToken<Map<String, Int>>() {}.type),
                    room = state.room?.copy(status = RoomStatus.FINISHED)
                )
                EventType.TIMER -> state.copy(timer = event.payload["remaining"].asInt.coerceAtLeast(0))
                EventType.UNDO -> state.copy(paths = state.paths.dropLast(1))
                EventType.CLEAR -> state.copy(paths = emptyList())
                else -> state
            }
        }
    }
    private fun sameStroke(left: DrawnPath, right: DrawnPath) =
        right.strokeId != null && left.strokeId == right.strokeId && left.senderId == right.senderId

    private fun decodePath(event: GameEvent, complete: Boolean): DrawnPath {
        val payload = event.payload
        val points = payload.getAsJsonArray("points").map {
            Offset(it.asJsonObject["x"].asFloat, it.asJsonObject["y"].asFloat)
        }
        require(points.all { it.x.isFinite() && it.y.isFinite() })
        val hex = payload["color"].asString.removePrefix("#")
        require(hex.length == 6 || hex.length == 8)
        val argb = if (hex.length == 6) hex.toLong(16) or 0xFF000000 else hex.toLong(16)
        val width = payload["strokeWidth"].asFloat
        require(width.isFinite() && width > 0)
        val id = payload["strokeId"]?.asString
        require(id == null || (id.isNotBlank() && id.length <= 64))
        return DrawnPath(points, Color(argb.toInt()), width, id, event.senderId, complete)
    }

    private fun applyStream(state: GameSessionState, event: GameEvent): GameSessionState {
        if (state.turnEnd != null || state.room?.status == RoomStatus.FINISHED) return state
        val payload = event.payload
        val id = payload["strokeId"].asString
        require(id.isNotBlank() && id.length <= 64)
        val index = state.paths.indexOfLast { it.strokeId == id && it.senderId == event.senderId }
        if (payload["phase"].asString == "cancel") {
            return if (index < 0 || state.paths[index].isComplete) state
                else state.copy(paths = state.paths.filterIndexed { i, _ -> i != index })
        }
        require(payload["phase"].asString == "points")
        val chunk = decodePath(event, complete = false)
        val offset = payload["offset"].asInt
        require(offset >= 0)
        if (index < 0) {
            // Reconnects can miss earlier batches. The final full draw repairs
            // that gap; never connect unrelated points while waiting for it.
            return if (offset == 0) state.copy(paths = state.paths + chunk) else state
        }
        val existing = state.paths[index]
        if (existing.isComplete || offset != existing.points.size) return state
        return state.copy(paths = state.paths.toMutableList().apply {
            set(index, existing.copy(points = existing.points + chunk.points))
        })
    }

}
