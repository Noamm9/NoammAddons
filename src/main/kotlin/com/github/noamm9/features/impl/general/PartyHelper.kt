package com.github.noamm9.features.impl.general

import com.github.noamm9.commands.CommandBuilder
import com.github.noamm9.config.PogObject
import com.github.noamm9.config.types.MultiCheckboxSetting
import com.github.noamm9.config.types.ToggleSetting
import com.github.noamm9.event.impl.*
import com.github.noamm9.features.Feature
import com.github.noamm9.init.types.ICommandProvider
import com.github.noamm9.utils.*
import com.github.noamm9.utils.ChatUtils.addColor
import com.github.noamm9.utils.NumbersUtils.toFixed
import com.github.noamm9.utils.PartyUtils.isLeader
import com.github.noamm9.utils.dungeons.DungeonUtils
import com.github.noamm9.utils.location.LocationUtils
import com.mojang.brigadier.arguments.StringArgumentType
import net.minecraft.network.chat.*
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket
import net.minecraft.sounds.SoundEvents
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

object PartyHelper: Feature("Party commands and reformatting."), ICommandProvider {
    private val partyCommands by ToggleSetting("Party Commands", true).section("Party Commands")
    private val partyLeaderCheck by ToggleSetting("Leader Only", false).showIf { partyCommands.value }
    private val commands by MultiCheckboxSetting(
        "Enabled Commands", mutableMapOf(
            "!w" to true,
            "!f" to true,
            "!m" to true,
            "!t" to true,
            "!inv" to true,
            "!kick" to true,
            "!dt" to true,
            "!ping" to true,
            "!tps" to true,
            "!fps" to true,
            "!time" to true,
            "!pt" to true,
            "!ai" to true,
            "!reinv" to true,
            "!coords" to true,
            "!gay" to true
        )
    ).showIf { partyCommands.value }

    private val partyAddons by ToggleSetting("Reformat Party List", true).section("Party Addons")

    private val playerBlacklist = PogObject("party_command_blacklist", mutableSetOf<String>())
    val downtimeList = mutableMapOf<String, String>()
    private val pendingReinvites = mutableMapOf<String, String>()
    private val formerMembers = mutableSetOf<String>()
    private var awaitingDelimiter = 0

    private val partyStartPattern = Regex("^Party Members \\((\\d+)\\)$")
    private val partyCommandRegex = Regex("^Party > (?:\\[[^]]+] )?([^:]+): ([!?.\\-@#`/])(.+)$")
    private val reinviteDmRegex = Regex("^From (?:\\[[^]]+] )?(\\w{1,16}): [!?.\\-@#`/]reinv(?:ite)?$", RegexOption.IGNORE_CASE)
    private val inviteDmRegex = Regex("^From:? (?:\\[[^]]+] )?(\\w{1,16}): !inv$", RegexOption.IGNORE_CASE)
    private val kuudraTiers = listOf("NORMAL", "HOT", "BURNING", "FIERY", "INFERNAL")

    override fun CommandBuilder.command() {
        setName("partycommandsblacklist", "pcbl")
        description("Manages the party command blacklist")
        runs { showBlacklist() }

        literal("add") {
            argument("player", StringArgumentType.word()) {
                suggests { PartyUtils.members.filterNot(::isBlacklisted) }
                runs {
                    val name = StringArgumentType.getString(it, "player")
                    val added = playerBlacklist.get().add(name.lowercase())
                    if (added) playerBlacklist.save()
                    ChatUtils.modMessage(if (added) "&aAdded &b$name &ato the party command blacklist." else "&e$name is already blacklisted.")
                }
            }
        }

        literal("remove") {
            argument("player", StringArgumentType.word()) {
                suggests { playerBlacklist.get().sorted() }
                runs {
                    val name = StringArgumentType.getString(it, "player")
                    val removed = playerBlacklist.get().remove(name.lowercase())
                    if (removed) playerBlacklist.save()
                    ChatUtils.modMessage(if (removed) "&aRemoved &b$name &afrom the party command blacklist." else "&e$name is not blacklisted.")
                }
            }
        }

        literal("list") {
            runs { showBlacklist() }
        }

        literal("clear") {
            runs {
                playerBlacklist.get().clear()
                playerBlacklist.save()
                ChatUtils.modMessage("&aCleared the party command blacklist.")
            }
        }
    }

    override fun init() {
        register<PacketEvent.Sent> {
            if (!LocationUtils.onHypixel || !partyAddons.value) return@register
            if (event.packet !is ServerboundChatCommandPacket) return@register
            if (event.packet.command.lowercase().equalsOneOf("pl", "party list", "p list")) {
                awaitingDelimiter = 2
            }
        }

        register<ChatMessageEvent> {
            if (!LocationUtils.onHypixel) return@register

            if (partyCommands.value) {
                partyCommandRegex.find(event.unformattedText)?.let { match ->
                    val (name, _, cmdAll) = match.destructured
                    val args = cmdAll.split(" ").toMutableList()
                    val cmd = args.removeAt(0).lowercase()
                    handlePartyCommand(name, cmd, args)
                    return@register
                }

                if (commands["!inv"]) {
                    inviteDmRegex.find(event.unformattedText)?.let {
                        val sender = it.groupValues[1]

                        if (sender.equals(mc.user.name, true)) return@let
                        if (isBlacklisted(sender)) return@let
                        if (PartyUtils.isMember(sender)) return@let
                        if (PartyUtils.isInParty && !PartyUtils.canInvite()) return@let
                        if (partyLeaderCheck.value && !isLeader()) return@let
                        ChatUtils.sendCommand("p invite $sender")
                    }
                }

                if (commands["!reinv"]) {
                    reinviteDmRegex.find(event.unformattedText)?.let {
                        val sender = it.groupValues[1]
                        if (isBlacklisted(sender)) return@let
                        if (sender.lowercase() !in formerMembers) return@let
                        if (PartyUtils.isMember(sender)) return@let
                        if (PartyUtils.isInParty && !PartyUtils.canInvite()) return@let
                        if (partyLeaderCheck.value && !isLeader()) return@let

                        ChatUtils.sendCommand("p invite $sender")
                    }
                }
            }
        }

        register<PrintMessageEvent> {
            if (partyAddons.value && awaitingDelimiter > 0) {
                handlePartyListParsing(event)
            }
        }

        register<PartyEvent.MemberLeft> {
            if (event.cause != PartyEvent.LeaveCause.LEFT) return@register
            formerMembers.add(event.name.lowercase())
            pendingReinvites.remove(event.name.lowercase())?.let { ChatUtils.sendCommand("p invite $it") }
        }

        register<PartyEvent.Left> {
            formerMembers.addAll(event.members.map { it.lowercase() })
            pendingReinvites.values.forEach { ChatUtils.sendCommand("p invite $it") }
            pendingReinvites.clear()
        }

        register<DungeonEvent.RunEndedEvent> {
            if (downtimeList.isEmpty()) return@register
            val names = downtimeList.keys.joinToString(", ")
            ChatUtils.showTitle("&cDowntime!", "Players needing DT: $names")
            SoundUtils.playSound(SoundEvents.NOTE_BLOCK_PLING, 0.25f, 1f)
            ChatUtils.sendPartyMessage("Players needing DT: $names")
            downtimeList.clear()
        }
    }

    private fun handlePartyCommand(sender: String, cmd: String, args: List<String>) {
        if (isBlacklisted(sender)) return

        when {
            commands["!fps"] && cmd == "fps" -> ChatUtils.sendPartyMessage("FPS: ${mc.fps}")
            commands["!tps"] && cmd == "tps" -> ChatUtils.sendPartyMessage("TPS: ${ServerUtils.tps.toFixed(1)}")
            commands["!ping"] && cmd == "ping" -> ChatUtils.sendPartyMessage("Ping: ${ServerUtils.currentPing}ms")
            commands["!time"] && cmd == "time" -> ChatUtils.sendPartyMessage("Time: ${LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))}")

            commands["!f"] && cmd.startsWith("f") -> {
                val floor = cmd.removePrefix("f").toIntOrNull() ?: args.getOrNull(0)?.toIntOrNull() ?: return
                if (floor in 0..7) runCommand("joininstance CATACOMBS_${if (floor > 0) "FLOOR_" else ""}${DungeonUtils.FLOOR_NAMES[floor]}", true)
            }

            commands["!m"] && cmd.startsWith("m") -> {
                val floor = cmd.removePrefix("m").toIntOrNull() ?: args.getOrNull(0)?.toIntOrNull() ?: return
                if (floor in 1..7) runCommand("joininstance MASTER_CATACOMBS_FLOOR_${DungeonUtils.FLOOR_NAMES[floor]}", true)
            }

            commands["!t"] && cmd.startsWith("t") -> {
                val tier = cmd.removePrefix("t").toIntOrNull() ?: args.getOrNull(0)?.toIntOrNull() ?: return
                kuudraTiers.getOrNull(tier - 1)?.let { runCommand("joininstance KUUDRA_$it", true) }
            }

            commands["!pt"] && cmd.equalsOneOf("pt", "ptme") -> {
                if (args.isEmpty()) {
                    if (sender != mc.user.name) runCommand("p transfer $sender", true)
                    return
                }

                PartyUtils.members.find { it.contains(args[0], true) }?.let {
                    runCommand("p transfer $it", true)
                }
            }

            commands["!coords"] && cmd.equalsOneOf("coords", "cords") -> {
                runCommand("pc x: ${player.blockX}, y: ${player.blockY}, z: ${player.blockZ}")
            }

            commands["!dt"] && cmd.equalsOneOf("dt", "downtime") -> {
                downtimeList[sender] = args.joinToString(" ").ifBlank { "No reason" }
            }

            commands["!dt"] && cmd.equalsOneOf("undt", "undowntime") -> {
                downtimeList.remove(sender)
            }

            commands["!w"] && cmd.equalsOneOf("warp", "w") -> runCommand("p warp", true)

            commands["!ai"] && cmd.equalsOneOf("ai", "allinvite", "allinv") -> runCommand("p settings allinvite", true)

            commands["!kick"] && cmd.equalsOneOf("kick", "k") -> {
                if (args.isEmpty()) return
                PartyUtils.members.find { it.contains(args[0], true) }?.let {
                    runCommand("p kick $it", true)
                }
            }

            commands["!inv"] && cmd.equalsOneOf("inv", "kidnap", "invite") -> {
                args.firstOrNull()?.let { runCommand("p invite $it", true) }
            }

            commands["!reinv"] && cmd.equalsOneOf("reinv", "reinvite") -> {
                if (sender.equals(mc.user.name, true) || !PartyUtils.canInvite()) return
                if (partyLeaderCheck.value && !isLeader()) return
                pendingReinvites[sender.lowercase()] = sender
            }

            commands["!gay"] && cmd == "gay" -> {
                val target = args.firstOrNull() ?: sender
                val gayPercentage = (Math.random() * 100).roundToInt().coerceIn(0, 100)
                runCommand("pc $target is $gayPercentage% gay.")
            }
        }
    }

    private fun isBlacklisted(name: String) = name.lowercase() in playerBlacklist.get()

    private fun showBlacklist() {
        val names = playerBlacklist.get().sorted()
        ChatUtils.modMessage(if (names.isEmpty()) "&eThe party command blacklist is empty." else "&aParty command blacklist: &f${names.joinToString(", ")}")
    }

    private fun handlePartyListParsing(event: PrintMessageEvent) {
        val unformatted = event.unformattedText

        when {
            unformatted.isBlank() -> event.isCanceled = true

            partyStartPattern.matches(unformatted) -> event.isCanceled = true

            unformatted.startsWithOneOf("Party Leader: ", "Party Moderators: ", "Party Members: ") -> event.isCanceled = true

            unformatted.startsWith("You are not currently in a party") -> awaitingDelimiter = 0

            unformatted.startsWith("-----") -> {
                event.isCanceled = true
                awaitingDelimiter--
                if (awaitingDelimiter == 0 && PartyUtils.partyMembers.isNotEmpty()) formatPartyList()
            }
        }
    }

    private fun formatPartyList() {
        val main = Component.literal("§9§m§l----------------------------------\n").append("  §aParty Members (${PartyUtils.partySize})\n")

        val isLeader = isLeader()

        if (isLeader) main.apply {
            append(createButton("  §9[Warp] ", "/p warp", "§7Warp Party"))
            append(createButton("§e[Invite] ", "/p settings allinvite", "§7Toggle AllInvite"))
            append(createButton("§4[Disband]\n", "/p disband", "§c§lBE CAREFUL"))
        }

        PartyUtils.partyMembers.sortedBy { it.role }.forEach { m ->
            val color = if (m.isOnline) "§a" else "§c"
            val line = Component.literal("\n  $color● §r§7${m.displayName}")
            if (m.role == PartyUtils.PartyRole.LEADER) line.append(" §e(Leader)")
            if (m.role == PartyUtils.PartyRole.MOD) line.append(" §e(Moderator)")

            if (isLeader && !m.name.equals(mc.user.name, ignoreCase = true)) {
                line.append(createButton(" §c[Kick]", "/p kick ${m.name}", "§cKicks ${m.name}"))
                line.append(createButton(" §a[Transfer]", "/p Transfer ${m.name}", "§aTransfers the party to &f${m.name}"))
            }
            main.append(line)
        }

        main.append("\n§9§m§l----------------------------------")
        ChatUtils.chat(main)
    }

    private fun runCommand(cmd: String, leaderReq: Boolean = false) {
        if (leaderReq && partyLeaderCheck.value && !isLeader()) return
        ChatUtils.sendCommand(cmd)
    }

    private fun createButton(text: String, command: String, hover: String): MutableComponent {
        return Component.literal(text.addColor()).withStyle {
            it.withClickEvent(ClickEvent.RunCommand(command))
                .withHoverEvent(HoverEvent.ShowText(Component.literal(hover.addColor())))
        }
    }
}
