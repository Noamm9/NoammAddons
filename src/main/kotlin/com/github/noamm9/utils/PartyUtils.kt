package com.github.noamm9.utils

import com.github.noamm9.NoammAddons.mc
import com.github.noamm9.event.EventBus
import com.github.noamm9.event.EventBus.register
import com.github.noamm9.event.impl.*
import com.github.noamm9.event.priority.EventPriority
import com.github.noamm9.init.types.ISelfInit
import com.github.noamm9.utils.ChatUtils.removeFormatting
import com.github.noamm9.utils.ChatUtils.unformattedText
import com.github.noamm9.utils.NumbersUtils.romanToDecimal
import com.github.noamm9.utils.dungeons.DungeonListener
import com.github.noamm9.utils.items.ItemUtils.lore
import com.github.noamm9.utils.location.LocationUtils
import com.github.noamm9.utils.location.WorldType
import net.minecraft.world.item.Items
import java.util.*

// todo: party mute state.
// todo: cache player ranks
object PartyUtils: ISelfInit {
    enum class PartyRole { LEADER, MOD, MEMBER }
    enum class OnlineState { ONLINE, OFFLINE }

    data class PartyMember(
        val name: String,
        val role: PartyRole,
        val state: OnlineState,
        val rank: String? = null,
        val rankPrefix: String? = null,
    ) {
        val isOnline get() = state == OnlineState.ONLINE
        val displayName get() = rankPrefix?.let { "$it $name" } ?: name
    }

    private const val RANK = "(?:\\[[^]]+] )?"
    private const val NAME = "(\\w{1,16})"
    private fun line(pattern: String) = Regex("^$pattern$")

    private val joinedSelf = line("You have joined $RANK$NAME'?s? party!")
    private val partyingWith = line("You'll be partying with: (.+)")
    private val kickedSelf = line("You have been kicked from the party by $RANK$NAME")
    private val disbanded = line("$RANK$NAME has disbanded the party!")
    private val selfLeft = setOf(
        "You left the party.",
        "You are not in a party right now.",
        "You are not currently in a party.",
        "You are not in a party.",
    )
    private const val DISBANDED_PREFIX = "The party was disbanded because "
    private const val QUEUING_PARTY = "Queueing your party..."

    private val joined = line("$RANK$NAME joined the party\\.")
    private val finderJoined = line("Party Finder > $RANK$NAME joined the (?:dungeon )?group! \\(.+\\)")
    private val removed = line("$RANK$NAME (has left the party|has been removed from the party|was removed from (?:the|your) party because they disconnected)\\.")
    private val kickedOffline = line("Kicked (.+) because they were offline\\.")

    private val transferred = line("The party was transferred to $RANK$NAME (by|because) $RANK$NAME(?: left)?")
    private val roleChanged = line("$RANK$NAME has (?:promoted|demoted) $RANK$NAME to Party (Leader|Moderator|Member)")
    private val warped = line("Party Leader, $RANK$NAME, summoned you to their server.")

    private val invited = line("$RANK$NAME invited $RANK$NAME to the party! They have (\\d+) seconds to accept\\.")
    private val inviteExpired = line("The party invite to $RANK$NAME has expired\\.?")

    private val memberDisconnected = line("$RANK$NAME has disconnected, they have \\d+ minutes? to rejoin before they are removed from the party\\.")
    private val leaderDisconnected = line("The party leader,? $RANK$NAME has disconnected, they have \\d+ minutes? to rejoin before the party is disbanded\\.")
    private val rejoined = line("(?:The party leader,? )?$RANK$NAME has rejoined\\.")

    private val listHeader = line("Party Members \\((\\d+)\\)")
    private val listEntry = line("Party (Leader|Moderators|Members): (.+)")

    private val partyChat = line("Party > $RANK$NAME: .*")

    private val floorEntered = line("[^\\w\\s]*\\s*$RANK$NAME entered (?:MM )?The Catacombs, Floor [IVX]+!")

    private val named = line("$RANK$NAME")
    private val rankedName = Regex("\\[([^]]+)] (\\w{1,16})(?!\\w)")
    private val rankedNameFormatted = Regex("((?:§.)*\\[(?:[^]§]|§.)+](?:§.)*) (?:§.)*(\\w{1,16})(?!\\w)")

    private var lineRanks = emptyMap<String, Pair<String, String?>>()
    private val separator = Regex("^[-▬=\\s]+$")
    private var membersKnown = false
    private var listSize: Int? = null
    private var createdGroup = false
    private val inviteTokens = HashMap<String, UUID>()

    // someone who leaves while the dungeon is loading still plays the run with us,
    // so being in the same dungeon doesn't mean they are in the party
    @Volatile private var formerMembers = emptySet<String>()

    @Volatile var partyMembers: List<PartyMember> = emptyList()
        private set(value) {
            if (field == value) return
            field = value
            EventBus.post(PartyEvent.Update)
        }

    @Volatile var pendingInvites: Set<String> = emptySet()
        private set(value) {
            if (field == value) return
            field = value
            EventBus.post(PartyEvent.Update)
        }

    @Volatile var previousLeader: String? = null
        private set

    @Volatile var isInParty = false
        private set(value) {
            if (field == value) return
            field = value
            EventBus.post(PartyEvent.Update)
        }

    val members get() = partyMembers.map(PartyMember::name)
    val partyLeader get() = partyMembers.firstOrNull { it.role == PartyRole.LEADER }?.name
    val partySize get() = partyMembers.size

    private val self get() = mc.user.name

    override fun init() {
        register<ChatMessageEvent>(EventPriority.HIGHEST, receiveCancelled = true) {
            if (! LocationUtils.onHypixel) return@register

            val lines = event.unformattedText.split('\n')
            val formattedLines = event.formattedText.split('\n').takeIf { it.size == lines.size }

            lines.forEachIndexed { i, raw ->
                val text = raw.trim()
                if (text.isEmpty() || separator.matches(text)) return@forEachIndexed
                handleLine(text, formattedLines?.get(i) ?: raw)
                lineRanks = emptyMap()
            }
        }

        register<DungeonEvent.RunStartedEvent> {
            if (! isInParty) return@register
            for (t in DungeonListener.dungeonTeammates) {
                if (t.isDead || isFormerMember(t.name)) continue
                upsert(t.name, state = OnlineState.ONLINE)
            }
        }

        register<ContainerFullyOpenedEvent> {
            if (LocationUtils.world != WorldType.DungeonHub) return@register
            if (event.title.string != "Group Builder") return@register
            if (event.items[32]?.hoverName?.unformattedText != "Confirm Group") return@register

            val typeSlot = event.items[11]?.takeIf { it.`is`(Items.PLAYER_HEAD) } ?: return@register
            val floorSlot = event.items[12]?.takeIf { it.`is`(Items.PLAYER_HEAD) } ?: return@register
            val noteSlot = event.items[13]?.takeIf { it.`is`(Items.PAPER) } ?: return@register

            if (typeSlot.hoverName.string != "Select Dungeon Type") return@register
            if (floorSlot.hoverName.string != "Select Floor") return@register
            if (noteSlot.hoverName.string != "Set Group Note") return@register

            val isMaster = typeSlot.lore[3].removeFormatting().substringAfter("Currently Selected: ").startsWith("Master Mode")
            val floor = floorSlot.lore[3].removeFormatting().substringAfter("Currently Selected: ").let { if (it[0] == 'E') 0 else it.substringAfter("Floor ").romanToDecimal() }
            val note = noteSlot.lore[4].removeFormatting().substringBeforeLast(".")

            EventBus.post(PartyEvent.FinderGroupSettings(floor, isMaster, note))
        }

        register<ContainerEvent.SlotClick> {
            if (! LocationUtils.world.equalsOneOf(WorldType.DungeonHub, WorldType.CrimsonIsle)) return@register
            if (event.screen.title.string != "Group Builder") return@register
            if (event.slotId != 32) return@register
            createdGroup = true
            ThreadUtils.scheduledTaskServer(20) { createdGroup = false }
        }
    }

    fun getMember(name: String = self) = partyMembers.firstOrNull { it.name.same(name) }
    fun getRole(name: String = self) = getMember(name)?.role

    fun isLeader() = getRole() == PartyRole.LEADER
    fun isMember(name: String) = getMember(name) != null
    fun isFormerMember(name: String) = formerMembers.has(name)
    fun canInvite() = getRole() in setOf(PartyRole.LEADER, PartyRole.MOD)

    private fun handleLine(text: String, formatted: String) {
        val prefixes = rankedNameFormatted.findAll(formatted).associate { it.groupValues[2].lowercase() to it.groupValues[1] }
        lineRanks = rankedName.findAll(text).associate { it.groupValues[2].lowercase() to (it.groupValues[1] to prefixes[it.groupValues[2].lowercase()]) }

        if (text in selfLeft || text.startsWith(DISBANDED_PREFIX)) return reset()

        if (isInParty) floorEntered.matchEntire(text)?.let { return setLeader(it.groupValues[1]) }
        if (disbanded.matches(text) || kickedSelf.matches(text)) return reset()

        joinedSelf.matchEntire(text)?.let {
            reset()
            setLeader(it.groupValues[1])
            membersKnown = true
            return
        }

        partyingWith.matchEntire(text)?.let { match ->
            return match.groupValues[1].split(", ").mapNotNull(::nameOf).forEach { upsert(it) }
        }

        joined.matchEntire(text)?.let {
            val name = it.groupValues[1]
            upsert(name, state = OnlineState.ONLINE)
            EventBus.post(PartyEvent.MemberJoined(name))
            return
        }

        finderJoined.matchEntire(text)?.let {
            val name = it.groupValues[1]
            if (name.same(self)) {
                reset()
                return upsert(name, state = OnlineState.ONLINE)
            }

            upsert(name, state = OnlineState.ONLINE)
            EventBus.post(PartyEvent.MemberJoined(name))
            return
        }

        // don't check isInParty here: someone can join right after a disband, before the group is queued again,
        // and then we would be in a party without a leader until the run starts
        if (text == QUEUING_PARTY && createdGroup && partyLeader == null) {
            createdGroup = false
            setLeader(self)
        }

        removed.matchEntire(text)?.let {
            val (name, action) = it.destructured
            val cause = when {
                action.startsWith("has left") -> PartyEvent.LeaveCause.LEFT
                action.startsWith("has been removed") -> PartyEvent.LeaveCause.KICKED
                else -> PartyEvent.LeaveCause.DISCONNECTED
            }
            return removeMember(name, cause)
        }

        kickedOffline.matchEntire(text)?.let { match ->
            return match.groupValues[1].split(", ").mapNotNull(::nameOf).forEach { removeMember(it, PartyEvent.LeaveCause.KICKED) }
        }

        transferred.matchEntire(text)?.let {
            val (newLeader, reason, oldLeader) = it.destructured
            setLeader(newLeader)
            EventBus.post(PartyEvent.RoleChange(newLeader, PartyRole.LEADER))
            if (reason == "because") return removeMember(oldLeader, PartyEvent.LeaveCause.LEFT)

            upsert(oldLeader, PartyRole.MOD)
            EventBus.post(PartyEvent.RoleChange(oldLeader, PartyRole.MOD))
            return
        }

        warped.matchEntire(text)?.let {
            val (leader) = it.destructured
            setLeader(leader)
            EventBus.post(PartyEvent.Warp)
        }

        roleChanged.matchEntire(text)?.let {
            val (actor, target, role) = it.destructured
            if (! isMember(actor) || ! isMember(target)) membersKnown = false
            upsert(actor, state = OnlineState.ONLINE)
            setLeader(actor)
            when (role) {
                "Leader" -> {
                    setLeader(target)
                    upsert(actor, PartyRole.MOD)
                    EventBus.post(PartyEvent.RoleChange(target, PartyRole.LEADER))
                    EventBus.post(PartyEvent.RoleChange(actor, PartyRole.MOD))
                }

                "Moderator" -> {
                    upsert(target, PartyRole.MOD)
                    EventBus.post(PartyEvent.RoleChange(target, PartyRole.MOD))
                }

                else -> {
                    upsert(target, PartyRole.MEMBER)
                    EventBus.post(PartyEvent.RoleChange(target, PartyRole.MEMBER))
                }
            }
            return
        }

        invited.matchEntire(text)?.let {
            val (inviter, invitee, seconds) = it.destructured
            if (! isMember(inviter)) membersKnown = false
            if (partyLeader == null) setLeader(inviter) else upsert(inviter, state = OnlineState.ONLINE)
            scheduleInviteExpiry(invitee, seconds.toInt())
            if (pendingInvites.has(invitee)) return@let
            pendingInvites = pendingInvites + invitee
            EventBus.post(PartyEvent.Invite(inviter, invitee))
            return
        }

        inviteExpired.matchEntire(text)?.let { return expireInvite(it.groupValues[1]) }

        leaderDisconnected.matchEntire(text)?.let {
            val name = it.groupValues[1]
            setLeader(name)
            upsert(name, state = OnlineState.OFFLINE)
            EventBus.post(PartyEvent.MemberStateChange(name, OnlineState.OFFLINE))
            return
        }

        memberDisconnected.matchEntire(text)?.let {
            val name = it.groupValues[1]
            if (! isMember(name)) membersKnown = false
            upsert(name, state = OnlineState.OFFLINE)
            EventBus.post(PartyEvent.MemberStateChange(name, OnlineState.OFFLINE))
            return
        }

        rejoined.matchEntire(text)?.let {
            val name = it.groupValues[1]
            if (! isMember(name)) membersKnown = false
            if (text.startsWith("The party leader")) setLeader(name)
            upsert(name, state = OnlineState.ONLINE)
            EventBus.post(PartyEvent.MemberStateChange(name, OnlineState.ONLINE))
            return
        }

        listHeader.matchEntire(text)?.let {
            val wasInParty = isInParty
            partyMembers = emptyList()
            isInParty = true
            membersKnown = false
            listSize = it.groupValues[1].toInt()
            if (! wasInParty) EventBus.post(PartyEvent.Joined)
            return
        }

        listEntry.matchEntire(text)?.let { return parseListEntry(it.groupValues[1], formatted) }

        partyChat.matchEntire(text)?.let {
            val name = it.groupValues[1]
            if (! isMember(name)) membersKnown = false
            return upsert(name, state = OnlineState.ONLINE)
        }
    }

    private fun parseListEntry(kind: String, formatted: String) {
        formatted.substringAfter(": ").split('●').dropLast(1).forEach { segment ->
            val name = nameOf(segment.removeFormatting()) ?: return@forEach
            val dotColour = segment.lastIndexOf('§').takeIf { it in 0 until segment.lastIndex }?.let { segment[it + 1] }
            val state = if (dotColour == 'c') OnlineState.OFFLINE else OnlineState.ONLINE

            when (kind) {
                "Leader" -> setLeader(name)
                "Moderators" -> upsert(name, PartyRole.MOD)
                else -> upsert(name, PartyRole.MEMBER)
            }
            upsert(name, state = state)
        }

        if (listSize == partySize) {
            membersKnown = true
            listSize = null
        }
    }

    private fun upsert(name: String, role: PartyRole? = null, state: OnlineState? = null) {
        val wasInParty = isInParty
        if (! wasInParty) membersKnown = false
        isInParty = true
        val current = partyMembers.let { list ->
            if (list.any { it.name.same(self) }) list
            else list + PartyMember(self, PartyRole.MEMBER, OnlineState.ONLINE)
        }

        val existing = current.firstOrNull { it.name.same(name) }
        val seenRank = lineRanks[name.lowercase()]
        val updated = PartyMember(
            existing?.name ?: name,
            role ?: existing?.role ?: PartyRole.MEMBER,
            state ?: existing?.state ?: OnlineState.ONLINE,
            seenRank?.first ?: existing?.rank,
            seenRank?.second ?: existing?.rankPrefix,
        )

        partyMembers = if (existing == null) current + updated else current.map { if (it === existing) updated else it }
        if (pendingInvites.has(name)) pendingInvites = pendingInvites.without(name)
        if (formerMembers.has(name)) formerMembers = formerMembers.without(name)
        if (! wasInParty) EventBus.post(PartyEvent.Joined)
    }

    private fun removeMember(name: String, cause: PartyEvent.LeaveCause) {
        if (name.same(self)) return reset()
        if (! isMember(name)) membersKnown = false
        partyMembers = partyMembers.filterNot { it.name.same(name) }
        formerMembers += name
        EventBus.post(PartyEvent.MemberLeft(name, cause))
        if (membersKnown && partyMembers.all { it.name.same(self) } && pendingInvites.isEmpty()) reset()
    }

    // Hypixel only tells the inviter that his invite expired. thx hypixel
    private fun scheduleInviteExpiry(invitee: String, seconds: Int) {
        val key = invitee.lowercase()
        val token = UUID.randomUUID()
        inviteTokens[key] = token
        ThreadUtils.setTimeout(seconds * 1000) {
            mc.execute {
                if (inviteTokens[key] != token) return@execute
                expireInvite(invitee)
            }
        }
    }

    private fun expireInvite(invitee: String) {
        inviteTokens.remove(invitee.lowercase())
        if (! pendingInvites.has(invitee)) return
        pendingInvites = pendingInvites.without(invitee)
        EventBus.post(PartyEvent.InviteExpired(invitee))
    }

    private fun setLeader(name: String) {
        val current = partyLeader
        if (current != null && ! current.same(name)) {
            previousLeader = current
            upsert(current, PartyRole.MEMBER, OnlineState.ONLINE)
        }
        upsert(name, PartyRole.LEADER, OnlineState.ONLINE)
    }

    private fun reset() {
        val wasInParty = isInParty
        val oldMembers = members.filterNot { it.same(self) }
        formerMembers += oldMembers
        partyMembers = emptyList()
        pendingInvites = emptySet()
        previousLeader = null
        isInParty = false
        membersKnown = false
        listSize = null
        if (wasInParty) EventBus.post(PartyEvent.Left(oldMembers))
    }

    private fun nameOf(entry: String) = named.matchEntire(entry.trim())?.groupValues?.get(1)
    private fun String?.same(other: String?) = this != null && equals(other, ignoreCase = true)
    private fun Set<String>.has(name: String) = any { it.equals(name, ignoreCase = true) }
    private fun Set<String>.without(name: String) = filterNot { it.equals(name, ignoreCase = true) }.toSet()
}