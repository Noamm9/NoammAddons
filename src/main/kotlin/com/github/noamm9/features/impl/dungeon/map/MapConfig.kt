package com.github.noamm9.features.impl.dungeon.map

import com.github.noamm9.config.ConfigHolder
import com.github.noamm9.config.SettingProvider
import com.github.noamm9.config.types.*
import java.awt.Color

//#if LEGIT
//!import java.util.*
//#endif

object MapConfig: SettingProvider {
    override val configSettings = mutableSetOf<ConfigHolder<*>>()

    val mapEnabled by ToggleSetting("Map Enabled", true).section("General")

    //#if CHEAT
    val dungeonMapCheater by ToggleSetting("Cheater Map", false)
    //#else
    //!val dungeonMapCheater by ToggleSetting("Legit", false).hidden().jsonName(UUID.randomUUID().toString())
    //#endif

    val mapHideInBoss by ToggleSetting("Hide In Boss", false)
    val mapExtraInfo by ToggleSetting("Show Extra Info Under Map", false)
    val secretsUntil300Assume by MultiCheckboxSetting(
        "S+ Helper Assumptions", mutableMapOf(
            "Full Clear" to true,
            "Crypts" to true,
            "Mimic" to false,
            "Prince" to false,
            "Bats" to false
        )
    ).withDescription("Calculates the secrets needed for 300 score as if the selected score sources were already done.").showIf { mapExtraInfo.value }
    val printPlayersClearInfo by ToggleSetting("Player Clear Info", false)

    val textScale by SliderSetting("Map Text Scale", 1f, 0.4f, 1.5f, 0.1).section("Size & Border")
    val checkmarkSize by SliderSetting("Map Checkmark Scale", 1f, 0.3f, 1.5f, 0.1f)
    val doorHeightSize by SliderSetting("Door Width", 6, 6, 10, 1)
    val mapBackground by ColorSetting("Map Background Color", Color(255, 255, 255, 50), true)
    val mapBorderColor by ColorSetting("Map Border Color", Color(255, 255, 255), true)
    val mapBorderWidth by SliderSetting("Border Thickness", 1, 1, 5, 1)

    val dungeonMapCheckmarkStyle by DropdownSetting("Checkmark Style", 0, listOf("Checkmarks", "Secrets", "Room Name", "Room Name + Secrets", "Secrets + Puzzle Name")).section("Rooms")
    val centerStyle by ToggleSetting("Center Checkmark/Text", true).jsonName("Center Checkmark")
    val hideBloodroomOverlay by ToggleSetting("Hide text/checkmark of Blood room", false)
    val hideQuestionCheckmarks by ToggleSetting("Hide Unknown Room Checkmark", false)
    val limitRoomNameSize by ToggleSetting("Limit Room Name Size", true).showIf { dungeonMapCheckmarkStyle.value in 2 .. 4 }
    val predictRooms by ToggleSetting("Predict Unopened 1x1s", true).showIf { ! dungeonMapCheater.value }
    val undiscoveredTint by SliderSetting("Undiscovered Room Tint", 50f, 0f, 100f, 1f, "%").showIf { dungeonMapCheater.value }
    val colorUndiscovered by ColorSetting("Undiscovered Room", Color(0, 0, 0), false).showIf { dungeonMapCheater.value }

    //#if CHEAT
    val mimicEsp by ToggleSetting("Mimic ESP")
    val mimicEspColor by ColorSetting("Mimic ESP Color", Color(255, 0, 0, 50), true).showIf { mimicEsp.value }
    val highlightMimicRoom by ToggleSetting("Highlight Mimic Room", true)
    //#endif

    val playerNames by DropdownSetting("Show Player Names", 0, listOf("Off", "Holding Leap", "Always")).section("Players")
    val playerHeadScale by SliderSetting("Player Heads Scale", 1f, 0.3f, 1.5f, 0.1f)
    val animatePlayerHeads by ToggleSetting("Animate Player Heads", true)
    val playerNameScale by SliderSetting("Player Name Scale", 0.5f, 0.3f, 1.5f, 0.1f)
    val mapPlayerHeadColor by ColorSetting("Head Border", Color(0, 0, 0), true)
    val mapPlayerHeadColorClassBased by ToggleSetting("Head Border Class Base", false)
    val mapPlayerNameClassColorBased by ToggleSetting("Player Names Class Base", false)
    val mapVanillaMarker by ToggleSetting("Vanilla Head Marker", false)
    val mapVanillaMarkerColor by ColorSetting("Vanilla Head Marker", Color(0, 255, 0), true).jsonName("Vanilla Head Marker Color")

    val colorUnopened by ColorSetting("Unopened Room", Color(65, 65, 65), true).section("Room Colors")

    //#if CHEAT
    val colorMimic by ColorSetting("Mimic Room", Color(255, 0, 0), true).showIf { highlightMimicRoom.value }
    //#endif

    val colorBlood by ColorSetting("Blood Room", Color(255, 0, 0), true)
    val colorFairy by ColorSetting("Fairy Room", Color(242, 127, 165), true)
    val colorRare by ColorSetting("Rare Room", Color(178, 178, 178), true)
    val colorMiniboss by ColorSetting("Miniboss Room", Color(229, 229, 51), true)
    val colorPuzzle by ColorSetting("Puzzle Room", Color(178, 76, 216), true)
    val colorTrap by ColorSetting("Trap Room", Color(216, 127, 51), true)
    val colorRoom by ColorSetting("Normal Room", Color(114, 67, 27), true)
    val colorEntrance by ColorSetting("Entrance Room", Color(0, 124, 0), true)

    val colorUnopenedDoor by ColorSetting("Unopened Door", colorUnopened.value, true).section("Door Colors")
    val colorBloodDoor by ColorSetting("Blood Door", colorBlood.value, true)
    val colorWitherDoor by ColorSetting("Wither Door", Color(16, 16, 16), true)
    val colorRoomDoor by ColorSetting("Normal Door", colorRoom.value, true)
    val colorOpenWitherDoor by ColorSetting("Opened Wither Door", colorRoom.value, true)
    val colorEntranceDoor by ColorSetting("Entrance Door", colorEntrance.value, true)
}