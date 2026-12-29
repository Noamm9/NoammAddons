package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.commands.CommandBuilder
import com.github.noamm9.config.ConfigManager
import com.github.noamm9.config.PogObject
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
import com.github.noamm9.utils.dungeons.*
import com.github.noamm9.utils.dungeons.enums.DungeonClass
import com.github.noamm9.utils.items.ItemRarity
import com.github.noamm9.utils.items.ItemUtils.lore
import com.github.noamm9.utils.items.ItemUtils.unformattedLore
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.network.ProfileUtils
import com.github.noamm9.utils.network.cache.ProfileCache
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.RenderHelper.width
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*
import net.minecraft.network.chat.*
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.util.*
import java.util.concurrent.ConcurrentHashMap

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

    private val enterWhenFull by ToggleSetting("Enter When Full", false).withDescription("Enters the dungeon when your group is full and nobody has to be kicked. Only works if you are the party leader.").section("Auto Enter")

    private val autoKick by ToggleSetting("Auto Kick", false).withDescription("Automatically kick players that don't meet requirements.").section("Auto Kick")
    private val kickDuplicates by ToggleSetting("Kick Duplicate Classes", false).withDescription("Kicks players whose class is already taken. Works without Auto Kick.")
    private val keepDuplicate by DropdownSetting(
        "Duplicate To Keep", 0, listOf("First", "Higher Class Level", "Higher MP"), listOf(
            "The player who joined first will stay in the party.",
            "The player with the higher class level will stay in the party.",
            "The player with more Magical Power will stay in the party. Compares class levels if the MP is unknown."
        )
    ).withDescription("Which player will stay in the party. You and players you already did a run with always stay.").showIf { kickDuplicates.value }
    private val onlyMyClass by ToggleSetting("Only My Class", false).withDescription("Only kicks duplicates of your own class.").showIf { kickDuplicates.value }
    private val allowedDuplicates by MultiCheckboxSetting(
        "Allowed Duplicates", mutableMapOf(
            "Archer" to false,
            "Berserk" to false,
            "Healer" to false,
            "Mage" to false,
            "Tank" to false
        )
    ).withDescription("Players with these classes are never kicked as duplicates, even if it's your own class.").showIf { kickDuplicates.value && ! onlyMyClass.value }
    private val autoKickFloor by DropdownSetting("Floor", 6, listOf("F1", "F2", "F3", "F4", "F5", "F6", "F7")).showIf { autoKick.value }
    private val masterMode by ToggleSetting("Master Mode", true).withDescription("Checks the selected floor in Master Mode (M1-M7) instead of the normal one (F1-F7). Set automatically when you create a group.").showIf { autoKick.value }
    private val informKicked by ToggleSetting("Inform Kicked", false).withDescription("Send a party chat message before kicking.").showIf { autoKick.value || kickDuplicates.value }
    private val maximumSeconds by SliderSetting("Maximum Seconds", 400, 60, 900, 1, suffix = "s").withDescription("Maximum S+ PB time in seconds.").showIf { autoKick.value }
    private val maximumMinutes by MinutesSliderSetting("Maximum Minutes", maximumSeconds).withDescription("Same as Maximum Seconds, in minutes and seconds.").showIf { autoKick.value }
    private val minimumSecrets by SliderSetting("Minimum Secrets", 0, 0, 200, 1, suffix = "k").withDescription("Minimum secrets in thousands.").showIf { autoKick.value }
    private val minimumMagicalPower by SliderSetting("Minimum MP", 0, 0, 3000, 10).withDescription("Minimum MP Set to 0 to disable. Skipped when Inventory API is off.").showIf { autoKick.value }
    private val minimumCompletion by DropdownSetting(
        "Minimum Completion", 2, listOf("None", "Completed", "S+"), listOf(
            "Nobody is kicked for their completions or time.",
            "Kicks players who never completed the floor. Their time doesn't matter.",
            "Kicks players without an S+ or with an S+ slower than the time limit."
        )
    ).withDescription("What players need on the selected floor.").showIf { autoKick.value }
    private val minimumShards by ToggleSetting("Missing Shards").withDescription("Kicks players if they are missing essential dungeon shards like mimic/prince/bat shards.").showIf { autoKick.value }

    private val dungeonGroupJoinRegex = Regex("^Party Finder > (\\w{1,16}) joined the dungeon group! \\((\\w+) Level (\\d+)\\)$")
    private val classChangedRegex = Regex("^Party Finder > (\\w{1,16}) set their class to (\\w+) Level (\\d+)!$")
    private data class PartyClass(val clazz: DungeonClass, val level: Int, val playedRun: Boolean = false)
    private val partyClasses = ConcurrentHashMap<String, PartyClass>()

    private val partyMembersRegex = Regex("^\\s*(\\w{1,16}):?\\s+(Archer|Tank|Berserk|Healer|Mage)\\s*\\((\\d+)\\)\\s*$")
    private val pfTimeRegex = Regex("(?<![\\w:.])(?:(?:sub\\s*)?(\\d{1,2})[:.]?([0-5])([\\dx])|sub\\s*(\\d{1,2}))(?![\\w:+]|\\.\\d|\\s*(?:mp|secret))", RegexOption.IGNORE_CASE) // https://regex101.com/r/9FIzMD/1
    private val levelRequiredRegex = Regex("Dungeon Level Required:\\s*(\\d+)")
    private val floorRegex = Regex("Floor:\\s*Floor\\s+(\\w+)")
    private val selectedClassRegex = Regex("Currently Selected: (.+)")
    private val tabClassRegex = Regex("^\\s*(Archer|Berserk|Healer|Mage|Tank) \\d+(?:: .+)?$")
    private val selectDungeonClassRegex = Regex("§7View and select a dungeon class\\.")
    private val classOrder = listOf(DungeonClass.Archer, DungeonClass.Tank, DungeonClass.Berserk, DungeonClass.Healer, DungeonClass.Mage)
    private val classSelectedRegex = Regex("^You have selected the (\\w+) Dungeon Class!$")
    // saved because hypixel only tells us our class when we change it or open certain menus,
    // so after a restart we would not know which class is a duplicate of ours
    private val savedClass = PogObject("selectedClass", DungeonClass.Empty)
    private var selectedClass
        get() = savedClass.get()
        set(value) {
            // Empty means we failed to read it, the last known class is still a better guess
            if (value != DungeonClass.Empty && value != savedClass.get()) savedClass.set(value)
        }
    private var inPartyFinder = false

    private val joinChecks = ConcurrentHashMap.newKeySet<Job>()
    private var groupInstance: String? = null
    private var enterJob: Job? = null

    private val fetchSemaphore = Semaphore(5)
    private val joinLock = Mutex()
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
                for (line in event.items.values.flatMap { it.unformattedLore }) {
                    val (name, className) = partyMembersRegex.matchEntire(line)?.destructured ?: continue
                    if (name == mc.user.name) selectedClass = DungeonClass.fromName(className)
                }

                event.items[50]?.takeIf { it.`is`(Items.NETHER_STAR) }?.lore[5]?.let {
                    if (! it.contains("§aCombat Level: ")) {
                        inPartyFinder = true
                    }
                }
            }
        }

        register<ContainerEvent.Close> { inPartyFinder = false }

        register<PartyEvent.FinderGroupSettings> {
            groupInstance = (if (event.masterMode) "MASTER_" else "") + "CATACOMBS_" + (if (event.floor > 0) "FLOOR_" else "") + DungeonUtils.FLOOR_NAMES[event.floor]
        }

        register<ChatMessageEvent> {
            if (enterWhenFull.value && event.unformattedText == "Party Finder > Your dungeon group is full! Click here to warp to the dungeon!") enterDungeon()
        }

        register<PartyEvent.FinderGroupSettings> {
            val classes = TabListUtils.getTabList().mapNotNull { (line) -> tabClassRegex.matchEntire(line.string.removeFormatting())?.groupValues?.get(1) }
            // more than one would mean that the widget doesn't show which one is selected
            classes.singleOrNull()?.let { selectedClass = DungeonClass.fromName(it) }
        }

        register<ChatMessageEvent> {
            val (className) = classSelectedRegex.find(event.unformattedText)?.destructured ?: return@register
            selectedClass = DungeonClass.fromName(className)
        }

        register<PartyEvent.Left> { partyClasses.clear() }

        register<PartyEvent.MemberLeft> { partyClasses.remove(event.name) }

        // players can still switch class after joining the group
        register<DungeonEvent.RunStartedEvent> {
            for (teammate in DungeonListener.dungeonTeammates) {
                if (teammate.clazz == DungeonClass.Empty) continue
                if (teammate.name == mc.user.name) selectedClass = teammate.clazz
                else if (! PartyUtils.isFormerMember(teammate.name)) partyClasses[teammate.name] = PartyClass(teammate.clazz, teammate.clazzLvl, true)
            }
        }

        register<ChatMessageEvent> {
            val (name, className, level) = classChangedRegex.find(event.unformattedText)?.destructured ?: return@register
            val clazz = DungeonClass.fromName(className)

            if (name == mc.user.name) selectedClass = clazz
            // no entry means they didn't join through the party finder, so they were invited and should stay
            else partyClasses[name] = PartyClass(clazz, level.toInt(), partyClasses[name]?.playedRun ?: true)
        }

        register<PartyEvent.FinderGroupSettings> {
            if (kickDuplicates.value && selectedClass == DungeonClass.Empty) {
                ChatUtils.modMessage("&9AutoKick &f> &cYour class is unknown. &fEnable the Catacombs widget in &e/widgets &for select your class again to kick its duplicates.")
            }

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
            val (name, className, level) = dungeonGroupJoinRegex.find(event.unformattedText)?.destructured ?: return@register
            val clazz = DungeonClass.fromName(className)

            if (name == mc.user.name) {
                selectedClass = clazz
                return@register
            }

            val rivals = mutableSetOf<String>()
            if (clazz != DungeonClass.Empty) {
                if (kickDuplicates.value && PartyUtils.isLeader() && ! canBeDuplicate(clazz)) {
                    partyClasses.forEach { (member, info) -> if (member != name && info.clazz == clazz) rivals.add(member) }
                    if (clazz == selectedClass || (rivals.isNotEmpty() && keepDuplicate.value == 0)) return@register kickPlayer(name, "Duplicate ${clazz.name}")
                }
                partyClasses[name] = PartyClass(clazz, level.toInt())
            }

            if (! autoKick.value && ! showJoinStats.value && rivals.isEmpty()) return@register

            // the party finder tooltip may have cached them long before they got their S+
            ProfileCache.removeOutdated(name)

            val check = scope.launch {
                // load the stats before waiting, so a slow request doesn't hold up the other players
                if (autoKick.value || showJoinStats.value) ProfileUtils.getProfile(name)

                joinLock.withLock {
                    handleJoin(name, clazz, rivals)

                    // wait until the kick went through, or its messages end up in the stats of the next player
                    val kicked = (rivals + name).filter { ! partyClasses.containsKey(it) }
                    withTimeoutOrNull(1500) { while (kicked.any(PartyUtils::isMember)) delay(50) }
                }
            }
            joinChecks.add(check)
            check.invokeOnCompletion { joinChecks.remove(check) }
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
                val header = "  &aFloor Completions &7(F$shownFloor): ${catacombs.fastestTimeSPlus["$shownFloor"]?.let(::formatTime) ?: "No S+"}"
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
                val header = "  &l&4Master Completions &7(M$shownFloor): ${masterCatacombs.fastestTimeSPlus["$shownFloor"]?.let(::formatTime) ?: "No S+"}"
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

    private suspend fun handleJoin(name: String, clazz: DungeonClass, rivals: Set<String>) {
        val beaten = beatenDuplicates(name, clazz, rivals) ?: return
        if (showJoinStats.value) printPlayerStats(name)
        if (! autoKick.value || ! PartyUtils.isLeader() || autoKickPlayer(name)) replaceDuplicates(name, beaten)
        // someone who couldn't be checked must not replace a player who already passed
        else if (beaten.isNotEmpty() && partyClasses.containsKey(name)) kickPlayer(name, "Duplicate ${clazz.name}")
    }

    private suspend fun autoKickPlayer(name: String): Boolean {
        if (name.equalsOneOf("Noamm", mc.user.name)) return true

        // check players again every time they join, even right after a kick:
        // they may meet the requirements by now, and the message always shows the real reason
        val profile = ProfileUtils.getProfile(name).getOrElse {
            ChatUtils.modMessage("&9AutoKick &f> &cCouldn't check &e$name &c(${it.message?.take(60) ?: "lookup failed"}), not kicking")
            return false
        }

        val reasons = mutableListOf<String>().apply {
            val dungeons = profile.dungeons
            val floor = autoKickFloor.value + 1
            val dungeonType = if (masterMode.value) dungeons.masterCatacombs else dungeons.catacombs

            val floorPrefix = if (masterMode.value) "M" else "F"
            val pbReq = formatTime(maximumSeconds.value * 1000)
            val pb = dungeonType.fastestTimeSPlus["$floor"]
            when (minimumCompletion.value) {
                1 -> if ((dungeonType.tierCompletions["$floor"] ?: 0) == 0) add("$floorPrefix$floor: No Completion")
                2 -> if (pb == null) add("$floorPrefix$floor: No S+")
                else if (pb / 1000 > maximumSeconds.value) add("$floorPrefix$floor: PB(${formatTime(pb)}/$pbReq)")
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
        }.ifEmpty { return true }

        kickPlayer(name, reasons.joinToString(", "))
        return false
    }

    private fun canBeDuplicate(clazz: DungeonClass) = if (onlyMyClass.value) clazz != selectedClass else allowedDuplicates[clazz.name]

    // null means the new player lost and is already being kicked
    private suspend fun beatenDuplicates(name: String, clazz: DungeonClass, rivals: Set<String>): Map<String, String>? {
        val beaten = mutableMapOf<String, String>()

        for (rival in rivals) {
            val (stat, joined, current) = compareDuplicates(name, rival) ?: continue
            if (joined > current && partyClasses[rival]?.playedRun != true) {
                beaten[rival] = "Duplicate ${clazz.name}($stat $current/$joined), sorry!"
                continue
            }

            kickPlayer(name, "Duplicate ${clazz.name}" + when {
                joined < current -> "($stat $joined/$current), sorry!"
                joined == current -> "($stat $joined/$current)"
                else -> ""
            })
            return null
        }

        return beaten
    }

    private suspend fun compareDuplicates(name: String, rival: String): Triple<String, Int, Int>? {
        if (keepDuplicate.value == 2) {
            val joinedMp = getMagicalPower(name)
            val currentMp = getMagicalPower(rival)
            // one of them may have left while the profiles were loading
            if (joinedMp != null && currentMp != null && partyClasses.containsKey(name) && partyClasses.containsKey(rival)) {
                return Triple("MP", joinedMp, currentMp)
            }
        }

        return Triple("Level", partyClasses[name]?.level ?: return null, partyClasses[rival]?.level ?: return null)
    }

    private suspend fun getMagicalPower(name: String) = ProfileUtils.getProfile(name).getOrNull()?.takeIf { it.talismanBagData.isNotBlank() }?.magicalPower

    private fun replaceDuplicates(name: String, beaten: Map<String, String>) {
        for ((rival, reason) in beaten) {
            if (! partyClasses.containsKey(name) || ! PartyUtils.isLeader() || LocationUtils.inDungeon) return
            if (partyClasses[rival]?.playedRun == false) kickPlayer(rival, reason)
        }
    }

    private fun kickPlayer(name: String, reason: String) {
        partyClasses.remove(name)

        if (informKicked.value) {
            ChatUtils.sendCommand("pc Kicking $name: $reason")
            ThreadUtils.scheduledTask(6) { ChatUtils.sendCommand("party kick $name") }
        }
        else {
            ChatUtils.modMessage("&cKicking &e$name:&r $reason")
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
                        val pb = pbObj.fastestTimeSPlus["$floor"]?.let(::formatTime) ?: "No S+"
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

    private fun enterDungeon() {
        enterJob?.cancel()
        enterJob = scope.launch {
            // the group counts as full before the last player was checked, and even just after they were kicked
            joinChecks.toList().joinAll()
            delay(3000)

            if (! PartyUtils.isLeader() || PartyUtils.partySize < 5 || LocationUtils.inDungeon) return@launch
            val instance = groupInstance ?: return@launch ChatUtils.modMessage("&cCouldn't enter the dungeon, the floor of your group is unknown.")
            ChatUtils.modMessage("&aThe party is full, entering the dungeon.")
            ChatUtils.sendCommand("joininstance $instance")
        }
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