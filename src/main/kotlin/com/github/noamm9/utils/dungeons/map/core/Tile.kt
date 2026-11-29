package com.github.noamm9.utils.dungeons.map.core

import com.github.noamm9.utils.dungeons.map.handlers.DungeonScanner
import java.awt.Color

interface Tile {
    val x: Int
    val z: Int
    var state: RoomState
    fun getColor(): Color

    fun getGridPos(): Pair<Int, Int> {
        val halfRoom = DungeonScanner.roomSize shr 1
        val row = (z - DungeonScanner.startZ) / halfRoom
        val column = (x - DungeonScanner.startX) / halfRoom
        return row to column
    }

    companion object {
        fun <T: Tile> T.inherit(previous: Tile?) = apply {
            if (previous == null || previous::class != this::class) return@apply
            if (this is RoomTile && (previous as RoomTile).data.name != data.name) return@apply
            if (this is DoorTile && previous is DoorTile) opened = previous.opened
            state = previous.state
        }
    }
}