package com.github.noamm9.utils.dungeons.map.handlers

import com.github.noamm9.event.EventBus
import com.github.noamm9.event.impl.WorldChangeEvent
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.dungeons.map.core.*
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.equalsOneOf

object DungeonTree: ISelfInit {
    private var splitsCache: Map<UniqueRoom, Set<UniqueRoom>>? = null
    private var bloodRushCache: List<UniqueRoom>? = null
    private var fairyRoom: UniqueRoom? = null
    private var nextRoomAfterFairy: UniqueRoom? = null
    private var roomBeforeFairy: UniqueRoom? = null

    override fun init() {
        EventBus.register<WorldChangeEvent> { clearCache() }
    }

    fun clearCache() {
        splitsCache = null
        bloodRushCache = null
        fairyRoom = null
        nextRoomAfterFairy = null
        roomBeforeFairy = null
    }

    fun isFairy(door: DoorTile): Boolean {
        val currentRoom = ScanUtils.currentRoom ?: return false
        val lastRoom = ScanUtils.lastKnownRoom ?: return false
        if (! isFairyExit(door)) return false

        return roomBeforeFairy?.equalsOneOf(currentRoom, lastRoom) == true
    }

    fun isFairyEntrance(door: DoorTile): Boolean {
        getBloodRush()
        return door.connects(fairyRoom, roomBeforeFairy)
    }

    fun isFairyExit(door: DoorTile): Boolean {
        getBloodRush()
        return door.connects(fairyRoom, nextRoomAfterFairy)
    }

    private fun DoorTile.connects(room1: UniqueRoom?, room2: UniqueRoom?): Boolean {
        if (room1 == null || room2 == null) return false
        val rooms = roomTiles.mapNotNull { it.uniqueRoom }
        return rooms.size == 2 && room1 in rooms && room2 in rooms
    }

    fun getBloodRush(): List<UniqueRoom> = bloodRushCache ?: run {
        val graph = getSplits()
        val start = graph.keys.find { it.data.type == RoomType.ENTRANCE } ?: return emptyList()

        val queue = ArrayDeque<UniqueRoom>()
        val previous = mutableMapOf<UniqueRoom, UniqueRoom?>()

        queue.add(start)
        previous[start] = null

        while (queue.isNotEmpty()) {
            val room = queue.removeFirst()

            graph[room]?.forEach { neighbor ->
                if (neighbor !in previous) {
                    previous[neighbor] = room
                    queue.add(neighbor)
                }
            }
        }

        fairyRoom = previous.keys.find { it.data.type == RoomType.FAIRY }
        roomBeforeFairy = fairyRoom?.let(previous::get)

        val target = previous.keys.find { it.data.type == RoomType.BLOOD } ?: return emptyList()
        val path = generateSequence(target) { previous[it] }.toList().asReversed()

        val fairyIndex = path.indexOf(fairyRoom)
        if (fairyIndex > 0) nextRoomAfterFairy = path.getOrNull(fairyIndex + 1)

        return path.also(::bloodRushCache::set)
    }

    private fun getSplits(): Map<UniqueRoom, Set<UniqueRoom>> = splitsCache ?: run {
        val graph = mutableMapOf<UniqueRoom, MutableSet<UniqueRoom>>()

        for (tile in DungeonScanner.dungeonList) {
            val door = tile as? DoorTile ?: continue
            val rooms = door.roomTiles.mapNotNull { it.uniqueRoom }
            if (rooms.size != 2 || rooms[0] == rooms[1]) continue

            graph.getOrPut(rooms[0], ::mutableSetOf).add(rooms[1])
            graph.getOrPut(rooms[1], ::mutableSetOf).add(rooms[0])
        }

        return graph.also(::splitsCache::set)
    }
}