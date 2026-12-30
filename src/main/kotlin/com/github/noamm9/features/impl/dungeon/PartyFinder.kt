package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.commands.CommandBuilder
import com.github.noamm9.config.ConfigManager
import com.github.noamm9.config.types.*
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.init.types.ICommandProvider
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.addColor
import com.github.noamm9.utils.ChatUtils.formattedText
import com.github.noamm9.utils.ChatUtils.removeFormatting
import com.github.noamm9.utils.ChatUtils.toComponent
import com.github.noamm9.utils.NumbersUtils.romanToDecimal
import com.github.noamm9.utils.NumbersUtils.toFixed
import com.github.noamm9.utils.dungeons.enums.DungeonClass
import com.github.noamm9.utils.items.ItemRarity
import com.github.noamm9.utils.items.ItemUtils.lore
import com.github.noamm9.utils.items.ItemUtils.unformattedLore
import com.github.noamm9.utils.network.ProfileUtils
import com.github.noamm9.utils.network.cache.ProfileCache
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.RenderHelper.width
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.minecraft.network.chat.*
import net.minecraft.sounds.SoundEvents
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.util.*

object PartyFinder: Feature(), ICommandProvider {
    private val showJoinStats by ToggleSetting("Join Stats", true).withDescription("Prints the dungeon stats of a player that joins your party.").section("Join Stats")

    private val showLevelReq by ToggleSetting("Show Level Req", true).withDescription("Shows the red level requirement number.").section("Menu")
    private val showMissingOverlay by ToggleSetting("Show Missing Classes", true).withDescription("Shows missing classes on the head.")

    private val showMissingTooltip by ToggleSetting("Show Missing List", true).withDescription("Shows the list of missing classes at the bottom of the tooltip.").section("Tooltip")
    private val showTooltipStats by MultiCheckboxSetting(
        "Show Player Stats", mutableMapOf(
            "Catacombs Level" to false,
            "Total Secrets & Avg" to false,
            "Magical Power" to false,
            "PB Time" to false
        )
    ).withDescription("Shows player stats (Cata/Secrets/PB) in tooltip.")

    private val autoKick by ToggleSetting("Auto Kick", false).withDescription("Automatically kick players that don't meet requirements.").section("Auto Kick")
    private val autoKickFloor by DropdownSetting("Floor", 6, listOf("F1", "F2", "F3", "F4", "F5", "F6", "F7")).showIf { autoKick.value }
    private val masterMode by ToggleSetting("Master Mode", true).showIf { autoKick.value }
    private val informKicked by ToggleSetting("Inform Kicked", false).withDescription("Send a party chat message before kicking.").showIf { autoKick.value }
    private val maximumSeconds by SliderSetting("Maximum Seconds", 400, 60, 480, 1, suffix = "s").withDescription("Maximum S+ PB time in seconds.").showIf { autoKick.value }
    private val minimumSecrets by SliderSetting("Minimum Secrets", 0, 0, 200, 1, suffix = "k").withDescription("Minimum secrets in thousands.").showIf { autoKick.value }
    private val minimumMagicalPower by SliderSetting("Minimum MP", 0, 0, 3000, 10).withDescription("Minimum MP Set to 0 to disable. Skipped when Inventory API is off.").showIf { autoKick.value }
    private val minimumShards by ToggleSetting("Missing Shards").withDescription("Kicks players if they are missing essential dungeon shards like mimic/prince/bat shards.").showIf { autoKick.value }

    private val delistAlert by ToggleSetting("Delist Alert").withDescription("Shows a title and a chat message and plays a soft sound when your group drops out of the Party Finder because a player left or got kicked.").section("Alerts")

    private val dungeonGroupJoinRegex = Regex("^Party Finder > (\\w{1,16}) joined the dungeon group! \\((\\w+) Level (\\d+)\\)$")
    private val kickedPlayers = Collections.synchronizedSet(HashSet<String>())

    private val partyMembersRegex = Regex("^\\s*(\\w{1,16}):?\\s+(Archer|Tank|Berserk|Healer|Mage)\\s*\\((\\d+)\\)\\s*$")
    private val pfTimeRegex = Regex("(?<![\\w:.])(?:(?:sub\\s*)?(\\d{1,2})[:.]?([0-5])([\\dx])|sub\\s*(\\d{1,2}))(?![\\w:+]|\\.\\d|\\s*(?:mp|secret))", RegexOption.IGNORE_CASE) // https://regex101.com/r/9FIzMD/1
    private val levelRequiredRegex = Regex("Dungeon Level Required:\\s*(\\d+)")
    private val floorRegex = Regex("Floor:\\s*Floor\\s+(\\w+)")
    private val selectedClassRegex = Regex("Currently Selected: (.+)")
    private val selectDungeonClassRegex = Regex("§7View and select a dungeon class\\.")
    private val classOrder = listOf(DungeonClass.Archer, DungeonClass.Tank, DungeonClass.Berserk, DungeonClass.Healer, DungeonClass.Mage)
    private var selectedClass = DungeonClass.Empty
    private var inPartyFinder = false

    private enum class GroupState { NONE, LISTED, FULL }
    private var groupState = GroupState.NONE
    private var lastLeave = 0L

    private val fetchSemaphore = Semaphore(5)
    private val pendingFetches = Collections.synchronizedSet(HashSet<String>())

    private val headSlots = setOf(
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        44
    )

    override fun init() {
        register<ContainerEvent.Render.Slot.Post> {
            if (! inPartyFinder) return@register
            if (event.screen.title.string != "Party Finder") return@register
            if (! showLevelReq.value && ! showMissingOverlay.value) return@register
            if (event.slot.index !in headSlots) return@register
            val item = event.slot.item.takeUnless { it.isEmpty || ! it.`is`(Blocks.PLAYER_HEAD.asItem()) } ?: return@register

            val classes = mutableListOf<String>()
            var levelRequired = 0

            for (line in item.unformattedLore) {
                if (showLevelReq.value) levelRequiredRegex.find(line)?.groupValues?.get(1)?.toInt()?.let { levelRequired = it }
                if (showMissingOverlay.value) partyMembersRegex.matchEntire(line)?.destructured?.let { classes.add(it.component2()) }
            }

            event.context.pose().translate(event.slot.x.toFloat(), event.slot.y.toFloat())

            if (levelRequired != 0) {
                val str = "&c$levelRequired"
                event.context.drawString(str, 16f - str.width() * 0.6f, 0f, scale = 0.6f)
            }

            if (showMissingOverlay.value) {
                val missingClasses = classOrder.filter { it.name !in classes }.map {
                    "${it.code}&l${it.name.take(1)}"
                }
                val missing = listOf(
                    missingClasses.take(2).joinToString(""),
                    missingClasses.drop(2).take(2).joinToString("")
                ).filter { it.isNotBlank() }

                for ((i, line) in missing.withIndex()) {
                    event.context.drawString(
                        line,
                        0,
                        10f - if (i == 1) 6f else 0f,
                        scale = 0.65
                    )
                }
            }

            event.context.pose().translate(- event.slot.x.toFloat(), - event.slot.y.toFloat())
        }

        register<ContainerEvent.Render.Tooltip> {
            if (! inPartyFinder) return@register
            if (event.screen.title.string != "Party Finder") return@register
            if (! event.stack.`is`(Items.PLAYER_HEAD)) return@register
            if (event.screen.menu.slots.find { it.item == event.stack }?.index !in headSlots) return@register

            var floor = 0
            var type = 'F'

            val remainingClasses = classOrder.toMutableList()

            event.lore.toList().forEachIndexed { index, comp ->
                val line = comp.formattedText

                val cleanLine = line.removeFormatting()
                if (cleanLine.contains("Dungeon: Master Mode")) type = 'M'
                floorRegex.find(cleanLine)?.groupValues?.get(1)?.let {
                    floor = it.toIntOrNull() ?: it.romanToDecimal()
                }

                partyMembersRegex.matchEntire(cleanLine)?.destructured?.let { (playerName, className, cLvl) ->
                    val clazz = DungeonClass.fromName(className)
                    val level = cLvl.toInt()
                    val color = getColor(level)

                    val stats = if (showTooltipStats.value.values.any { it }) getLoreStats(playerName, floor, type) else ""

                    event.lore[index] = " §b$playerName: §e$className $color$level $stats".toComponent()
                    remainingClasses.remove(clazz)
                }
            }

            if (showMissingTooltip.value) {
                val comp = Component.literal("§cMissing: §7").apply {
                    remainingClasses.forEachIndexed { index, clazz ->
                        if (clazz == selectedClass) append("${clazz.code}§l${clazz.name}".toComponent()) else append("§7" + clazz.name)
                        if (index != remainingClasses.lastIndex) append("§7, ")
                    }
                }

                event.lore.add(comp)
            }
        }

        register<ContainerFullyOpenedEvent> {
            if (event.title.string == "Catacombs Gate") {
                event.items[45]?.lore?.takeIf { it.size > 3 && it[0].matches(selectDungeonClassRegex) }?.run {
                    selectedClassRegex.matchEntire(get(2).removeFormatting())?.destructured?.run {
                        selectedClass = DungeonClass.fromName(component1())
                    }
                }
            }
            else if (event.title.string == "Party Finder") {
                event.items[50]?.takeIf { it.`is`(Items.NETHER_STAR) }?.lore[5]?.let {
                    if (! it.contains("§aCombat Level: ")) {
                        inPartyFinder = true
                    }
                }
            }
        }

        register<ChatMessageEvent> {
            when (event.unformattedText) {
                "Party Finder > Your party has been queued in the dungeon finder!" -> groupState = GroupState.LISTED

                "Party Finder > Your dungeon group is full! Click here to warp to the dungeon!" -> {
                    groupState = GroupState.FULL
                    // this message can arrive just after the last player was already kicked
                    if (System.currentTimeMillis() - lastLeave < 2000) checkFullGroup()
                }

                // the whole party was disbanded because the only other player is gone
                "Party Finder > Your group has been removed from the party finder!" -> if (groupState == GroupState.LISTED) alertDelisted()

                // we took the group down ourselves, no need to tell us
                "Party Finder > Your group has been de-listed!", "You left the party." -> groupState = GroupState.NONE
            }
        }

        register<PartyEvent.MemberLeft> {
            lastLeave = System.currentTimeMillis()
            checkFullGroup()
        }

        register<DungeonEvent.RunStartedEvent> { groupState = GroupState.NONE }

        register<ContainerEvent.Close> { inPartyFinder = false }

        register<WorldChangeEvent> { kickedPlayers.clear() }

        register<PartyEvent.FinderGroupSettings> {
            if (event.floor !in 1 .. autoKickFloor.options.size) return@register
            val previousSettings = Triple(autoKickFloor.value, masterMode.value, maximumSeconds.value)
            autoKickFloor.value = event.floor - 1
            masterMode.value = event.masterMode

            run {
                val (minutes, tens, ones, minutesOnly) = pfTimeRegex.find(event.note.trim())?.destructured ?: return@run null
                if (minutesOnly.isNotEmpty()) return@run minutesOnly.toInt() * 60
                return@run minutes.toInt() * 60 + tens.toInt() * 10 + (ones.toIntOrNull() ?: 0)
            }?.let { maximumSeconds.value = maximumSeconds.snapToStep(it.toDouble()) }
            if (previousSettings != Triple(autoKickFloor.value, masterMode.value, maximumSeconds.value)) ConfigManager.save()

            if (autoKick.value) ChatUtils.modMessage(
                "&eUpdated Auto Kick settings. (${
                    (if (event.masterMode) "M" else "F") + event.floor + " " + formatTime(maximumSeconds.value * 1000)
                })"
            )
        }

        register<ChatMessageEvent> {
            if (! autoKick.value && ! showJoinStats.value) return@register
            val name = dungeonGroupJoinRegex.find(event.unformattedText)?.groupValues?.getOrNull(1) ?: return@register
            if (name == mc.user.name) return@register

            scope.launch {
                if (showJoinStats.value) printPlayerStats(name)
                if (autoKick.value && PartyUtils.isLeader()) autoKickPlayer(name)
            }
        }
    }

    override fun CommandBuilder.command() {
        setName("pfs")
        runs { scope.launch { printPlayerStats(mc.user.name) } }

        argument("name", StringArgumentType.word()) {
            suggests { TabListUtils.getTabList().mapNotNull { it.second.profile.name }.filterNot { it.matches("^![A-Z]-[a-z]$".toRegex()) } }
            runs {
                val ign = StringArgumentType.getString(it, "name")
                scope.launch { printPlayerStats(ign) }
            }

            // no you are not getting entrance floor support
            argument("floor", IntegerArgumentType.integer(1, 7)) {
                suggests { (1 .. 7).map(Int::toString) }
                runs {
                    val ign = StringArgumentType.getString(it, "name")
                    val floor = IntegerArgumentType.getInteger(it, "floor")
                    scope.launch { printPlayerStats(ign, floor) }
                }
            }
        }
    }

    private suspend fun printPlayerStats(name: String, selectedFloor: Int? = null) {
        val cleanName = name.removeFormatting()

        val data = ProfileUtils.getProfile(cleanName).onFailure {
            ChatUtils.modMessage("&cFailed to get stats for $name. ${it.message?.take(100)}")
        }.getOrNull() ?: return
        val dungeons = data.dungeons

        val catacombs = dungeons.catacombs
        val masterCatacombs = dungeons.masterCatacombs

        val selectedArrow = data.favoriteArrow.lowercase().split("_").joinToString(" ") { it.uppercaseFirst() }
        val powerStone = data.selectedPower.lowercase().split("_").joinToString(" ") { it.uppercaseFirst() }

        val pets = data.pets.map { pet ->
            val formattedType = when {
                pet.type.endsWith("_DRAGON") -> if (pet.type.startsWith("GOLDEN")) "Gdrag" else "Edrag"
                else -> pet.type.lowercase().split("_").joinToString(" ") { it.uppercaseFirst() }
            }
            ItemRarity.valueOf(pet.tier).baseColor.toString() to formattedType
        }.toSet()

        val inventoryApiEnabled = data.talismanBagData.isNotBlank()

        val armorComponents = data.armorInv.reversed().map { item ->
            val displayName = item.hoverName.formattedText
            val hoverText = buildList {
                add(displayName)
                addAll(item.lore)
            }.joinToString("\n")

            Component.literal("  $displayName".addColor()).withStyle {
                it.withHoverEvent(HoverEvent.ShowText(Component.literal(hoverText.addColor())))
            }
        }

        val completionComponents = listOfNotNull(
            catacombs.tierCompletions.let { completionObj ->
                val highestFloor = completionObj.keys.mapNotNull(String::toIntOrNull).maxOrNull() ?: return@let null
                val shownFloor = selectedFloor ?: highestFloor
                val header = "  &aFloor Completions &7(F$shownFloor): ${catacombs.fastestTimeSPlus["$shownFloor"]?.let(::formatTime) ?: "N/A"}"
                val hover = (0 .. highestFloor).joinToString("\n") { floor ->
                    val pb = catacombs.fastestTimeSPlus["$floor"]?.let(::formatTime) ?: "&cNo Comp"
                    val floorName = if (floor == 0) "Entrance" else floor.toString()
                    "&2&l*&a Floor $floorName: ${completionObj["$floor"]?.let { "&e$it &7(&6S+ &e$pb&7)" } ?: "&cDNF"}"
                }

                Component.literal(header.addColor()).withStyle {
                    it.withHoverEvent(HoverEvent.ShowText(Component.literal(hover.addColor())))
                }
            },
            masterCatacombs.tierCompletions.let { completionObj ->
                val highestFloor = completionObj.keys.mapNotNull(String::toIntOrNull).maxOrNull() ?: return@let null
                val shownFloor = selectedFloor ?: highestFloor
                val header = "  &l&4Master Completions &7(M$shownFloor): ${masterCatacombs.fastestTimeSPlus["$shownFloor"]?.let(::formatTime) ?: "N/A"}"
                val hover = (1 .. highestFloor).joinToString("\n") { floor ->
                    val pb = masterCatacombs.fastestTimeSPlus["$floor"]?.let(::formatTime) ?: "&cNo Comp"
                    "&c&l*&4 Floor $floor: ${completionObj["$floor"]?.let { "&e$it &7(&6S+ &e$pb&7)" } ?: "&cDNF"}"
                }

                Component.literal(header.addColor()).withStyle {
                    it.withHoverEvent(HoverEvent.ShowText(Component.literal(hover.addColor())))
                }
            }
        )

        ChatUtils.chat("&a&l--- &r&b$cleanName&b's Dungeon Stats &a&l---&r")
        ChatUtils.chat(
            "  &4Cata Level: &b${data.cataLevel.toFixed(2)} &f| &dClass Avg: &b${data.classAverage.toFixed(1)} &f| &dMP: ${
                if (! inventoryApiEnabled) "&cAPI off" else "&e${data.magicalPower}"
            }"
        )
        ChatUtils.chat("  &bSecrets: &d${dungeons.secrets} &b(&d${data.secretAverage.toFixed(2)}&b) &f| &cBlood Mobs: &f${data.bloodMobsKilled}")
        ChatUtils.chat("  Pets: ${if (pets.isEmpty()) "&cNone" else pets.joinToString("&7,&r ") { it.first + it.second }}")
        if (data.shards.isNotEmpty()) ChatUtils.chat("  ${data.shards.entries.joinToString("  ") { "${it.key} &f${it.value}" }}")
        ChatUtils.chat("  &9Power Stone: &e$powerStone &f| &6Arrows: &e$selectedArrow")
        ChatUtils.chat(" ")

        when {
            ! inventoryApiEnabled -> ChatUtils.chat("  &cInventory API is Off")
            armorComponents.isEmpty() -> ChatUtils.chat("  &cArmor data unavailable")
            else -> armorComponents.forEach(ChatUtils::chat)
        }

        if (completionComponents.isNotEmpty()) {
            ChatUtils.chat(" ")
            completionComponents.forEach(ChatUtils::chat)
        }

        ChatUtils.chat(" ")
        ChatUtils.chat(Component.literal("  §cPress to kick $cleanName").withStyle {
            it.withClickEvent(ClickEvent.RunCommand("/party kick $cleanName"))
        })
        ChatUtils.chat("&a&l------------------------------------&r")
    }

    private suspend fun autoKickPlayer(name: String) {
        if (name.equalsOneOf("Noamm", mc.user.name)) return

        if (name in kickedPlayers) {
            ChatUtils.modMessage("&9AutoKick &f> &cAuto-kicking &e$name &c(previously kicked)")
            ThreadUtils.scheduledTask(6) { ChatUtils.sendCommand("party kick $name") }
            return
        }

        val profile = ProfileUtils.getProfile(name).getOrElse {
            ChatUtils.modMessage("&9AutoKick &f> &cCouldn't check &e$name &c(${it.message?.take(60) ?: "lookup failed"}), not kicking")
            return
        }

        val reasons = mutableListOf<String>().apply {
            val dungeons = profile.dungeons
            val floor = autoKickFloor.value + 1
            val dungeonType = if (masterMode.value) dungeons.masterCatacombs else dungeons.catacombs

            val floorPrefix = if (masterMode.value) "M" else "F"
            val pbReq = formatTime(maximumSeconds.value * 1000)
            val pb = dungeonType.fastestTimeSPlus["$floor"]
            if (pb == null) add("PB(No S+/$pbReq)")
            else if (pb / 1000 > maximumSeconds.value) {
                add("$floorPrefix$floor: PB(${formatTime(pb)}/$pbReq)")
            }

            if (minimumSecrets.value > 0 && dungeons.secrets < minimumSecrets.value * 1000) {
                add("Secrets(${dungeons.secrets / 1000}k/${minimumSecrets.value}k)")
            }

            if (minimumMagicalPower.value > 0 && profile.talismanBagData.isNotBlank()) {
                if (profile.magicalPower < minimumMagicalPower.value) {
                    add("MP(${profile.magicalPower}/${minimumMagicalPower.value})")
                }
            }

            if (minimumShards.value) profile.shards.forEach { (shard, level) ->
                if (level != 10) add("${shard.removeFormatting()}($level/10)")
            }
        }.ifEmpty { return }

        ThreadUtils.setTimeout(60 * 1000) { kickedPlayers.remove(name) }
        kickedPlayers.add(name)

        if (informKicked.value) {
            ChatUtils.sendCommand("pc Kicking $name: ${reasons.joinToString(", ")}")
            ThreadUtils.scheduledTask(6) { ChatUtils.sendCommand("party kick $name") }
        }
        else {
            ChatUtils.modMessage("&cKicking &e$name:&r ${reasons.joinToString(", ")}")
            ChatUtils.sendCommand("party kick $name")
        }
    }

    private fun getLoreStats(name: String, floor: Int, type: Char): String {
        val key = name.removeFormatting().uppercase()
        val cached = ProfileCache.check(key)

        when {
            cached?.isFailure == true -> return "§c(Failed)"

            cached?.isSuccess == true -> {
                val data = cached.getOrThrow()
                return buildString {
                    if (showTooltipStats["Catacombs Level"]) append("§b(§6${data.cataLevel.toInt()}§b)§r ")
                    if (showTooltipStats["Total Secrets & Avg"]) append("§8[§a${data.dungeons.secrets}§8/§b${data.secretAverage.toFixed(2)}§8]§r ")
                    if (showTooltipStats["Magical Power"]) append("§8[${if (data.talismanBagData.isBlank()) "§cAPI off" else "§d${data.magicalPower}"}§8]§r ")
                    if (showTooltipStats["PB Time"]) {
                        val pbObj = if (type == 'F') data.dungeons.catacombs else data.dungeons.masterCatacombs
                        val pb = pbObj.fastestTimeSPlus["$floor"]?.let(::formatTime) ?: "N/A"
                        append("§8[§9$pb§8]§r ")
                    }
                }
            }

            cached == null -> {
                if (key !in pendingFetches) {
                    pendingFetches.add(key)
                    scope.launch {
                        fetchSemaphore.withPermit {
                            ProfileUtils.getProfile(key)
                            pendingFetches.remove(key)
                        }
                    }
                }
                return "§7(Loading...)"
            }
        }

        return ""
    }

    // hypixel takes a full group out of the party finder and doesn't list it again when someone leaves
    private fun checkFullGroup() {
        if (groupState != GroupState.FULL) return

        // for about 5 seconds hypixel only answers "You are already queued with a party!", so an earlier alert would be useless
        ThreadUtils.scheduledTask(100) {
            if (groupState == GroupState.FULL && PartyUtils.isLeader() && PartyUtils.partySize < 5) alertDelisted()
        }
    }

    private fun alertDelisted() {
        groupState = GroupState.NONE
        if (! delistAlert.value) return
        // the party is already empty after a disband, but we are still there
        val players = "${PartyUtils.partySize.coerceAtLeast(1)}/5 players"
        ChatUtils.showTitle("&cNot in Party Finder", "&e$players", 100, 1.6f)
        // the title is easy to miss while a menu is open
        ChatUtils.modMessage("&cYour group is not in the Party Finder anymore. &e($players)")
        SoundUtils.playSound(SoundEvents.NOTE_BLOCK_CHIME, 0.5f)
    }

    private fun getColor(level: Int) = when {
        level >= 50 -> "§c§l"
        level >= 45 -> "§c"
        level >= 40 -> "§6"
        level >= 35 -> "§d"
        level >= 30 -> "§9"
        level >= 25 -> "§b"
        level >= 20 -> "§2"
        level >= 15 -> "§a"
        level >= 10 -> "§e"
        level >= 5 -> "§f"
        else -> "§7"
    }

    private fun formatTime(milliseconds: Number): String {
        val totalSecs = milliseconds.toLong() / 1000
        val m = (totalSecs % 3600) / 60
        val s = (totalSecs % 60).toString().padStart(2, '0')
        return "$m:$s"
    }
}