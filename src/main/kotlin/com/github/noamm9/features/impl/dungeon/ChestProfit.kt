package com.github.noamm9.features.impl.dungeon

import com.github.noamm9.NoammAddons
import com.github.noamm9.config.types.SliderSetting
import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.init.DataDownloader
import com.github.noamm9.init.NetworkLoop
import com.github.noamm9.ui.notification.NotificationManager
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.formattedText
import com.github.noamm9.utils.ChatUtils.removeFormatting
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.ColorUtils.code
import com.github.noamm9.utils.ColorUtils.withAlpha
import com.github.noamm9.utils.MathUtils.vec
import com.github.noamm9.utils.NumbersUtils.romanToDecimal
import com.github.noamm9.utils.items.ItemRarity
import com.github.noamm9.utils.items.ItemUtils
import com.github.noamm9.utils.items.ItemUtils.lore
import com.github.noamm9.utils.items.ItemUtils.skyblockId
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.location.WorldType
import com.github.noamm9.utils.render.Render2D.drawString
import com.github.noamm9.utils.render.Render2D.highlight
import com.github.noamm9.utils.render.RenderHelper.width
import net.minecraft.client.gui.screens.inventory.ContainerScreen
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import java.awt.Color

object ChestProfit: Feature("Dungeon Chest Profit Calculator") {
    private val hud by ToggleSetting("HUD Display", true).section("General")
    private val rerollValue by SliderSetting("Reroll Value", 5, 0, 100, 1, "M").withDescription("Prevents you from rerolling a chest if its profit is &b&lbigger&r then the &avalue in millions&r.\n\n&eoverride by pressing CTRL&r.\nset to 0 to disable")
    private val includeEssence by ToggleSetting("Includes Essence", true)
    private val croesusChestsProfit by ToggleSetting("Croesus Chests Profit", true).section("Croesus")
    private val croesusChestHighlight by ToggleSetting("Highlight Croesus Chests", true)
    private val hideRedChests by ToggleSetting("Hide Opened Chests", true).showIf { croesusChestHighlight.value }
    private val croesusKismetDisplay by ToggleSetting("Mark Rerolled Chests", true).jsonName("Highlight Rerolled Chests")

    private val blackList by lazy { DataDownloader.loadJson<List<String>>("blacklistDrops.json") }

    private val essenceRegex = Regex("§d(?<type>\\w+) Essence §8x(?<count>\\d+)")
    private val croesusChestRegex = Regex("^(Master )?Catacombs - Flo(or (IV|V?I{0,3}))?$")
    private val croesusMenuRegex = Regex("""^(?:\(\d/\d\) )?Croesus$""")

    private val chestsToHighlight = mutableListOf<DungeonChest>()
    private var sortedChestsCache = emptyList<DungeonChest>()
    private var openedChest: DungeonChest? = null
    private var inCroesusChest = false
    private var inCroesusMenu = false

    private val feather by lazy { ItemStack(Items.FEATHER) }
    private val npcLoc = vec(- 28, 119, 35)

    private val isDebugEnabled get() = NoammAddons.debugFlags.contains("chest")

    override fun init() {
        register<WorldChangeEvent> {
            DungeonChest.entries.forEach { it.reset() }
            chestsToHighlight.clear()
            sortedChestsCache = emptyList()
            openedChest = null
        }

        hudElement(
            name = "Chest Profit",
            enabled = { hud.value },
            shouldDraw = {
                val world = LocationUtils.world
                val distance = player.distanceToSqr(npcLoc) <= 150
                world == WorldType.Catacombs || (world == WorldType.DungeonHub && distance)
            }
        ) { ctx, example ->
            val text = if (example) DungeonChest.example
            else {
                val chests = sortedChestsCache.takeIf { it.isNotEmpty() } ?: DungeonChest.entries.filter { it.openedInSequence }.sortedByDescending { it.profit }
                if (chests.isEmpty()) return@hudElement 0f to 0f

                chests.map { chest ->
                    val colorCode = if (chest.profit < 0) "§4" else "§a"
                    val profit = NumbersUtils.format(chest.profit)
                    chest to "${chest.displayText}: $colorCode$profit"
                }
            }

            var maxWidth = 0
            text.forEachIndexed { i, (chest, str) ->
                ctx.drawString(str, 0f, i * 9f, chest.color)
                maxWidth = maxOf(maxWidth, str.width())
            }

            maxWidth to text.size * 9f
        }

        register<ContainerFullyOpenedEvent> {
            if (! LocationUtils.world.equalsOneOf(WorldType.DungeonHub, WorldType.Catacombs)) return@register
            val chestName = event.title.unformattedText
            val currentChest = DungeonChest.getFromName(chestName)

            chestsToHighlight.clear()
            sortedChestsCache = emptyList()

            when {
                currentChest != null -> {
                    val rewardItem = event.items[31] ?: return@register

                    val lore = rewardItem.lore.map { it.removeFormatting() }
                    if ("Cost" !in lore) return@register

                    val chestCost = getChestCost(lore)
                    var profit = - chestCost
                    val debugEntry = mutableListOf<Triple<String, String, Long>>()

                    event.items.forEach { (_, stack) ->
                        if (stack.item == Items.STAINED_GLASS_PANE.black()) return@forEach
                        val value = getItemValue(stack)
                        profit += value
                        if (isDebugEnabled) {
                            val name = stack.hoverName.unformattedText
                            val id = stack.skyblockId.removePrefix("STARRED_")
                            debugEntry += Triple(name, id, value)
                        }
                    }

                    currentChest.profit = profit
                    currentChest.openedInSequence = true

                    if (isDebugEnabled) {
                        ChatUtils.chat("")
                        ChatUtils.debug("chest", "§6§l${currentChest.displayText} §7opened")
                        ChatUtils.debug("chest", "§7Cost: §c-${NumbersUtils.format(chestCost)}")
                        ChatUtils.debug("chest", "§7--- Items ---")
                        debugEntry.forEach { (name, id, price) ->
                            val priceColor = if (price > 0) "§a" else "§7"
                            ChatUtils.debug("chest", "§f$name §7→ §e$id §7= $priceColor${NumbersUtils.format(price)}")
                        }
                        val profitColor = if (profit < 0) "§4" else "§a"
                        ChatUtils.debug("chest", "§7--- Total ---")
                        ChatUtils.debug("chest", "§7Profit: $profitColor${NumbersUtils.format(profit)}")
                        ChatUtils.chat("")
                    }
                }

                croesusChestsProfit.value && chestName.matches(croesusChestRegex) -> {
                    for (i in 10 .. 16) {
                        val stack = event.items[i] ?: continue
                        if (stack.item == Items.STAINED_GLASS_PANE.gray()) continue
                        val chestType = DungeonChest.getFromName(stack.hoverName.unformattedText) ?: continue
                        val lore = stack.lore
                        if (lore.last() == "§aAlready opened!") continue

                        val contentIndex = lore.indexOfFirst { it.contains("Contents") }.takeUnless { it == - 1 } ?: continue

                        chestType.slot = i
                        val chestCost = getChestCost(lore.map { it.removeFormatting() })
                        var profit = - chestCost
                        val debugEntry = mutableListOf<Triple<String, String, Long>>()

                        lore.drop(contentIndex + 1).takeWhile { it.isNotBlank() }.forEach { line ->
                            val value = if (line.contains("Essence")) getEssenceValue(line)
                            else getIdFromName(line)?.let { getPrice(it) } ?: 0

                            profit += value
                            if (isDebugEnabled) {
                                val cleanLine = line.removeFormatting()
                                val id = getIdFromName(line) ?: "???"
                                debugEntry += Triple(cleanLine, id, value)
                            }
                        }

                        chestType.profit = profit
                        chestType.openedInSequence = true

                        if (chestsToHighlight.none { it == chestType }) {
                            chestsToHighlight.add(chestType)
                        }
                        else chestsToHighlight.find { it == chestType }?.profit = profit

                        if (isDebugEnabled) {
                            ChatUtils.chat("")
                            ChatUtils.debug("chest", "§6§l${chestType.displayText} §7(Croesus)")
                            ChatUtils.debug("chest", "§7Cost: §c-${NumbersUtils.format(chestCost)}")
                            ChatUtils.debug("chest", "§7--- Items ---")
                            debugEntry.forEach { (name, id, price) ->
                                val priceColor = if (price > 0) "§a" else "§7"
                                ChatUtils.debug("chest", "§f$name §7→ §e$id §7= $priceColor${NumbersUtils.format(price)}")
                            }
                            val profitColor = if (profit < 0) "§4" else "§a"
                            ChatUtils.debug("chest", "§7--- Total ---")
                            ChatUtils.debug("chest", "§7Profit: $profitColor${NumbersUtils.format(profit)}")
                            ChatUtils.chat("")
                        }
                    }

                    sortedChestsCache = chestsToHighlight.sortedByDescending { it.profit }
                }
            }
        }

        register<ContainerEvent.Open> {
            if (! LocationUtils.world.equalsOneOf(WorldType.DungeonHub, WorldType.Catacombs)) return@register
            val title = event.screen.title.unformattedText
            openedChest = DungeonChest.getFromName(title)
            inCroesusChest = title.matches(croesusChestRegex)
            inCroesusMenu = title.matches(croesusMenuRegex)
        }

        register<ContainerEvent.Close> {
            openedChest = null
            inCroesusChest = false
            inCroesusMenu = false
        }

        register<ContainerEvent.Render.Slot.Pre> {
            if (openedChest == null && ! inCroesusChest && ! inCroesusMenu) return@register
            if (event.screen !is ContainerScreen) return@register

            if (event.slot.index == 0) {
                val width = 176f
                val height = 166f

                openedChest?.let {
                    val color = if (it.profit < 0) "§4" else "§a"
                    val text = "Profit: $color${NumbersUtils.format(it.profit)}  "
                    event.context.drawString(text, width - text.width(), 6f)
                } ?: run {
                    if (croesusChestsProfit.value && inCroesusChest) {
                        sortedChestsCache.forEachIndexed { index, chest ->
                            val color = if (chest.profit < 0) "§4" else "§a"
                            val text = "${chest.displayText}: $color${NumbersUtils.format(chest.profit)}§r"

                            event.context.drawString(
                                text,
                                width * 1.15f,
                                index * 9f + height / 6f,
                                chest.color
                            )
                        }
                    }
                }
            }

            if (croesusChestsProfit.value && inCroesusChest) {
                sortedChestsCache.take(2).forEachIndexed { index, chest ->
                    if (chest.profit < 0) return@forEachIndexed
                    if (chest.slot != event.slot.index) return@forEachIndexed
                    val color = if (index == 0) Color.GREEN else Color.GREEN.darker().darker().darker()
                    event.slot.highlight(event.context, color)
                }
            }
            else if (inCroesusMenu) {
                val stack = event.slot.item
                if (stack.item != Items.PLAYER_HEAD) return@register

                val name = stack.hoverName.unformattedText
                if (! name.equalsOneOf("The Catacombs", "Master Mode The Catacombs")) return@register
                val lore = stack.lore

                if (croesusChestHighlight.value) {
                    var highlightColor: Color? = null

                    for (line in lore) when {
                        line == "§aNo more chests to open!" -> {
                            if (hideRedChests.value) {
                                event.isCanceled = true
                                return@register
                            }
                            highlightColor = Color.RED
                            break
                        }

                        line == "§cNo chests opened yet!" -> {
                            highlightColor = Color.GREEN
                            break
                        }

                        line.startsWith("§7Opened Chest: ") -> {
                            highlightColor = Color.YELLOW
                            break
                        }
                    }

                    highlightColor?.let { event.slot.highlight(event.context, it.withAlpha(100)) }
                }

                if (croesusKismetDisplay.value && lore[lore.lastIndex - 3] != "§5 §9Kismet Feather") {
                    val pose = event.context.pose()
                    pose.pushMatrix()
                    pose.scale(0.7f)
                    pose.translate((event.slot.x + 7) / 0.7f, (event.slot.y + 7) / 0.7f)
                    event.context.item(feather, 0, 0)
                    pose.popMatrix()
                }
            }
        }

        register<ContainerEvent.SlotClick> {
            if (rerollValue.value == 0) return@register
            if (event.slotId != 50) return@register
            if (event.screen !is ContainerScreen) return@register
            if (mc.hasControlDown()) return@register
            if (! LocationUtils.world.equalsOneOf(WorldType.DungeonHub, WorldType.Catacombs)) return@register
            val chest = DungeonChest.getFromName(event.screen.title.unformattedText) ?: return@register
            if (chest.profit <= rerollValue.value * 1_000_000L) return@register
            val lastLine = player.containerMenu.getSlot(50).item.lore.lastOrNull()?.removeFormatting()
            if (lastLine == "You already rerolled a chest!") return@register
            if (lastLine != "Click to reroll this chest!") return@register
            event.isCanceled = true
            NotificationManager.push("Blocked Rerolling Chest", "Its profit dumbass.\nPress CTRL to override")
        }
    }

    private fun getItemValue(stack: ItemStack): Long {
        val itemName = stack.hoverName.formattedText
        val itemId = stack.skyblockId.removePrefix("STARRED_")
        var value = 0L

        value += getEssenceValue(itemName)
        value += getPrice(itemId)

        return value
    }

    private fun getChestCost(cleanLore: List<String>): Long {
        return cleanLore.dropWhile { it != "Cost" }.sumOf { line ->
            if (line == "Dungeon Chest Key") getPrice("DUNGEON_CHEST_KEY")
            else if (line.contains(" Coins")) line.substringBefore(" ").replace(",", "").toLongOrNull() ?: 0L
            else 0L
        }
    }

    private fun getEssenceValue(text: String): Long {
        if (! includeEssence.value) return 0L
        val match = essenceRegex.find(text) ?: return 0L
        val type = match.groups["type"]?.value?.uppercase() ?: return 0L
        val count = match.groups["count"]?.value?.toLongOrNull() ?: 0L
        return (NetworkLoop.getPrice("ESSENCE_$type") ?: 0L) * count
    }

    private fun getIdFromName(name: String): String? {
        val cleanName = name.removeFormatting()
        if (cleanName.startsWith("Enchanted Book (")) return enchantNameToID(name.substringAfter("(").substringBefore(")"))
        if (cleanName.startsWith("[Lvl 1] ")) {
            val nameSection = name.substringAfter("] ")
            val rarity = ItemRarity.entries.find { it.baseColor.code == nameSection.getOrNull(1) }
            val petName = nameSection.removeFormatting().uppercase()
            return "PET-$petName-$rarity"
        }

        NetworkLoop.nameToIdMap[cleanName.remove("Shiny ")]?.let { return it.removePrefix("STARRED_") }
        if (cleanName.endsWith(" Dye")) return "DYE_" + cleanName.substringBeforeLast(" Dye").replace(" ", "_").uppercase()
        return ItemUtils.getShardIdFromName(cleanName).takeIf { NetworkLoop.getBazaarPrice(it) != null }
    }

    private fun enchantNameToID(enchant: String): String {
        val enchantName = enchant.substringBeforeLast(" ")
        val name = enchantName.removeFormatting().uppercase().replace(" ", "_")

        val isUltimate = enchantName.startsWithOneOf("§9§d§l", "§d§l", "§7§l")
        val enchantId = if (isUltimate && ! name.contains("ULTIMATE_")) "ULTIMATE_$name" else name

        val levelStr = enchant.substringAfterLast(" ").removeFormatting()
        val level = levelStr.toIntOrNull() ?: levelStr.romanToDecimal()
        return "ENCHANTMENT_${enchantId}_$level"
    }

    private fun getPrice(id: String) = if (id in blackList) 0L else NetworkLoop.getPrice(id) ?: 0L

    enum class DungeonChest(val displayText: String, val color: Color) {
        WOOD("Wood Chest", Color(100, 64, 1)),
        GOLD("Gold Chest", Color.YELLOW),
        DIAMOND("Diamond Chest", Color.CYAN),
        EMERALD("Emerald Chest", Color(0, 128, 0)),
        OBSIDIAN("Obsidian Chest", Color(128, 0, 128)),
        BEDROCK("Bedrock Chest", Color.DARK_GRAY);

        var slot = 0
        var profit = 0L
        var openedInSequence: Boolean = false

        fun reset() {
            openedInSequence = false
            profit = 0
            slot = 0
        }

        companion object {
            fun getFromName(name: String?): DungeonChest? {
                if (name.isNullOrBlank()) return null
                return entries.find {
                    it.displayText.remove(" Chest") == name.remove(" Chest")
                }
            }

            val example = listOf(
                WOOD to "Wood Chest: §a75k",
                GOLD to "Gold Chest: §4-62k",
                DIAMOND to "Diamond Chest: §a24k",
                EMERALD to "Emerald Chest: §4-442k",
                OBSIDIAN to "Obsidian Chest: §4-624k",
                BEDROCK to "Bedrock Chest: §a5m"
            )
        }
    }
}