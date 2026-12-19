package com.github.noamm9.features.impl.dungeon.solvers.puzzles

import com.github.noamm9.config.PersonalBest
import com.github.noamm9.event.impl.DungeonEvent
import com.github.noamm9.features.impl.dungeon.solvers.PuzzleSolvers
import com.github.noamm9.utils.ChatUtils
import com.github.noamm9.utils.NumbersUtils.toFixed
import com.github.noamm9.utils.dungeons.DungeonListener.DualTime
import com.github.noamm9.utils.dungeons.DungeonListener.DualTime.Companion.minus
import com.github.noamm9.utils.dungeons.map.core.RoomState
import com.github.noamm9.utils.dungeons.map.core.RoomType
import com.github.noamm9.utils.dungeons.map.core.UniqueRoom
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.equalsOneOf

object PuzzleTimer: PuzzleSolver {
    override val enabled get() = PuzzleSolvers.puzzleCompletionTime.value

    private val startTimes = mutableMapOf<UniqueRoom, DualTime>()

    override fun onRoomEnter(event: DungeonEvent.RoomEvent.onEnter) {
        val room = event.room
        if (room.data.type != RoomType.PUZZLE) return
        if (room.mainRoom.state.equalsOneOf(RoomState.CLEARED, RoomState.GREEN, RoomState.FAILED)) return
        startTimes.getOrPut(room) { DualTime() }
    }

    // Re-entering a partially solved puzzle must not shorten a personal best.
    override fun onRoomExit() {}

    override fun onStateChange(event: DungeonEvent.RoomEvent.onStateChange) {
        val room = event.room
        if (room.data.type != RoomType.PUZZLE) return
        if (event.newState == RoomState.DISCOVERED && event.oldState == RoomState.FAILED && room == ScanUtils.currentRoom) {
            startTimes[room] = DualTime()
            return
        }

        if (! event.newState.equalsOneOf(RoomState.CLEARED, RoomState.GREEN, RoomState.FAILED)) return
        val start = startTimes.remove(room) ?: return
        if (event.newState == RoomState.FAILED || room != ScanUtils.currentRoom) return

        val time = DualTime() - start
        if (time.real <= 0 || time.ticks <= 0) return
        val seconds = time.real / 1000.0
        var msg = "&a${room.name} &7completed in &f${seconds.toFixed(2)}s"
        if (PuzzleSolvers.showTicks.value) msg += " &7(&b${time.ticks} ticks&7)"
        if (PuzzleSolvers.personalBest.value) {
            val key = "puzzle_${room.name}"
            val isPB = PersonalBest.checkAndSetPB(key, seconds)
            msg += if (isPB) " &d&l(PB)" else " &7(PB: &d${PersonalBest.getPB(key) !!.toDouble().toFixed(2)}s&7)"
        }
        ChatUtils.modMessage(msg)
    }

    override fun reset() = startTimes.clear()
}
