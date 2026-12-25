package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.features.impl.dungeon.map.DungeonMap
import com.github.noamm9.features.impl.dungeon.map.MapConfig
import com.github.noamm9.utils.ColorUtils
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.dungeons.map.core.*
import com.github.noamm9.utils.dungeons.map.handlers.DungeonScanner
import com.github.noamm9.utils.dungeons.map.handlers.DungeonTree
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.equalsOneOf
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.render.RenderHelper.width
import com.github.noamm9.utils.render.world.Render3D.renderBoxBounds
import com.github.noamm9.utils.render.world.Render3D.renderString
import net.minecraft.ChatFormatting
import java.awt.Color

object DoorESP: Feature(
    //#if LEGIT
    //!name = "Door Highlight",
    //#endif
    jsonName = "Door ESP",
    description = "Highlights every door in the dungeon run during clear."
) {
    private val brDoors by ToggleSetting("Blood rush doors")
    private val highlightAllDoors by ToggleSetting("Highlight All Doors")
        .withDescription("Highlights every unopened door instead of only the next door after the run starts.")
        .showIf { brDoors.value && NoammAddons.isCheat }
    private val normalDoors by ToggleSetting("Normal doors")

    private val normalDoorColor by ColorSetting("Normal Door", Color.WHITE.withAlpha(50)).showIf { normalDoors.value }.section("Colors")
    private val doorNoKeyColor by ColorSetting("No Key Color ", Color.RED.withAlpha(50)).showIf { brDoors.value }
    private val doorKeyColor by ColorSetting("Has Key Color ", Color.GREEN.withAlpha(50)).showIf { brDoors.value }
    private val fairyDoorColor by ColorSetting("Fairy Door Color ", Color.MAGENTA.withAlpha(50)).showIf { brDoors.value && NoammAddons.isCheat }
    private val roomName by ToggleSetting("Room Name").withDescription("shows the name of the room the door leads to").showIf { normalDoors.value }.section("Extra")
    private val roomSecrets by ToggleSetting("Room Secrets").withDescription("shows the secrets of room the doors leads to").showIf { normalDoors.value }

    private val mode by DropdownSetting("Mode", 0, listOf("Outline", "Fill", "Filled Outline")).section("Options")
    private val lineWidth by SliderSetting("Line Width", 2.5, 1, 10, 0.1).hideIf { mode.value == 1 }
    private val phase by ToggleSetting("Phase", true).withDescription("Toggles phase for ${roomName.name}, ${roomSecrets.name} as well")

    private const val MAX_TEXT_WIDTH = 2.8f // width in blocks
    private const val TEXT_REF = 0.025f

    private val passedDoors = mutableSetOf<DoorTile>()

    override fun init() {
        register<WorldChangeEvent> { passedDoors.clear() }

        register<DungeonEvent.RoomEvent.onEnter> {
            val lastRoom = ScanUtils.lastKnownRoom ?: return@register

            DungeonScanner.doorTiles.find { door ->
                val rooms = door.roomTiles.mapNotNull(RoomTile::uniqueRoom)
                rooms.size == 2 && lastRoom in rooms && event.room in rooms
            }?.let(passedDoors::add)
        }

        register<RenderWorldEvent> {
            if (! brDoors.value && ! normalDoors.value) return@register
            if (! LocationUtils.inDungeon || LocationUtils.inBoss) return@register
            val currentRoom = ScanUtils.currentRoom
            if (! brDoors.value && currentRoom == null) return@register

            val hideUndiscovered = DungeonMap.enabled && ! MapConfig.dungeonMapCheater.value
            val hideBrDoors = ! MapConfig.dungeonMapCheater.value || (DungeonListener.dungeonStarted && ! highlightAllDoors.value)
            val showText = roomName.value || roomSecrets.value
            val outline = mode.value != 1
            val fill = mode.value != 0

            val fairyEntrance = if (NoammAddons.isCheat) DungeonScanner.doorTiles.find(DungeonTree::isFairyEntrance) else null
            val fairyEntered = fairyEntrance?.roomTiles?.find { it.data.type == RoomType.FAIRY }
                ?.state?.equalsOneOf(RoomState.UNDISCOVERED, RoomState.UNOPENED) == false

            for (tile in DungeonScanner.doorTiles) {
                if (tile.type == DoorType.ENTRANCE) continue
                val isFairyEntrance = tile == fairyEntrance
                val isFairyExit = NoammAddons.isCheat && DungeonTree.isFairyExit(tile)
                val isFairy = (isFairyExit || ! NoammAddons.isCheat && currentRoom?.name == "Fairy") && DungeonTree.isFairy(tile)
                val isFairyDoor = isFairyEntrance || isFairyExit
                val opened = if (isFairyEntrance) fairyEntered else tile.opened
                val state = if (isFairyExit) fairyEntrance?.state ?: tile.state else tile.state

                if (! opened && (tile.type.equalsOneOf(DoorType.BLOOD, DoorType.WITHER) || isFairyDoor)) {
                    if (! brDoors.value) continue
                    if (hideBrDoors && state == RoomState.UNDISCOVERED && ! isFairy && ! (isFairyDoor && highlightAllDoors.value)) continue

                    val color = when {
                        isFairyEntrance -> fairyDoorColor
                        tile.type.keys > 0 -> doorKeyColor
                        else -> doorNoKeyColor
                    }

                    event.ctx.renderBoxBounds(
                        tile.aabb,
                        color.value,
                        outline = outline,
                        fill = fill,
                        phase = phase.value,
                        lineWidth = lineWidth.value
                    )

                    continue
                }

                if (! normalDoors.value || currentRoom == null) continue
                if (hideUndiscovered && tile.state == RoomState.UNDISCOVERED && ! isFairy) continue

                if (! tile.borders(currentRoom)) continue
                if (tile.type.equalsOneOf(DoorType.BLOOD, DoorType.WITHER) && tile !in passedDoors) continue

                event.ctx.renderBoxBounds(
                    tile.aabb,
                    normalDoorColor.value,
                    outline = outline,
                    fill = fill,
                    phase = phase.value,
                    lineWidth = lineWidth.value
                )

                if (! showText) continue
                val nextRoom = tile.roomTiles.mapNotNull(RoomTile::uniqueRoom).find { it != currentRoom } ?: continue

                var width = 0
                val text = buildString {
                    if (roomName.value) {
                        val color = when (nextRoom.mainRoom.state) {
                            RoomState.GREEN -> ChatFormatting.GREEN
                            RoomState.FAILED -> ChatFormatting.RED
                            else -> ChatFormatting.WHITE
                        }.toString()

                        val str = color + nextRoom.name
                        width = maxOf(width, str.width())
                        append(str)
                    }

                    if (roomSecrets.value && nextRoom.data.secrets > 0) {
                        val color = ColorUtils.colorCodeByPercent(nextRoom.foundSecrets, nextRoom.data.secrets)
                        val str = "$color${nextRoom.foundSecrets}&f/&a${nextRoom.data.secrets}"
                        width = maxOf(width, str.width())
                        append("\n$str")
                    }
                }.ifEmpty { continue }

                val scale = minOf(2f, MAX_TEXT_WIDTH / (width * TEXT_REF))
                val textPhase = phase.value && run {
                    if (! hideUndiscovered) return@run true
                    if (! nextRoom.mainRoom.state.equalsOneOf(RoomState.UNDISCOVERED, RoomState.UNOPENED)) return@run true
                    DungeonTree.isFairy(tile)
                }

                event.ctx.renderString(text, tile.aabb.center, scale = scale, phase = textPhase)
            }
        }
    }
}