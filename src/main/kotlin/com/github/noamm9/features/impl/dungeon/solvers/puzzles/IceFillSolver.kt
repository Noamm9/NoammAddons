package com.github.noamm9.features.impl.dungeon.solvers.puzzles

import com.github.noamm9.NoammAddons
import com.github.noamm9.event.impl.DungeonEvent
import com.github.noamm9.event.impl.PlayerKeyInputEvent
import com.github.noamm9.features.impl.dungeon.solvers.PuzzleSolvers
import com.github.noamm9.features.impl.dungeon.solvers.PuzzleSolvers.icefillColor
import com.github.noamm9.mixin.*
import com.github.noamm9.utils.*
import com.github.noamm9.utils.dungeons.map.utils.ScanUtils
import com.github.noamm9.utils.render.world.Render3D.renderLine
import com.github.noamm9.utils.render.world.RenderContext
import kotlinx.coroutines.*
import net.minecraft.client.player.LocalPlayer
import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.entity.player.Input
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.phys.Vec2
import net.minecraft.world.phys.Vec3
import java.util.*
import java.util.concurrent.*
import kotlin.math.*
import kotlin.system.measureTimeMillis

object IceFillSolver: PuzzleSolver {
    override val enabled get() = PuzzleSolvers.icefill.value
    private var puzzles = CopyOnWriteArraySet<IceFillPuzzle>()

    override fun onRoomEnter(event: DungeonEvent.RoomEvent.onEnter) {
        if (event.room.name != "Ice Fill") return
        NoammAddons.scope.launch {
            val time = measureTimeMillis { solve(event.room.centerPos, 360 - event.room.rotation !!) }
            ChatUtils.debug("icefill", "&bIce Fill took ${time}ms to solve")
        }
    }

    override fun onRenderWorld(ctx: RenderContext) = puzzles.forEach { it.draw(ctx) }

    //#if CHEAT
    fun onKeyInput(event: PlayerKeyInputEvent) {
        if (! PuzzleSolvers.icefillAutoWalk.value) return
        event.input = FlatPathWalker.resolveInput(event.input)
    }
    //#endif

    override fun reset() {
        puzzles.clear()
        //#if CHEAT
        FlatPathWalker.reset()
        //#endif
    }

    private suspend fun solve(center: BlockPos, rotation: Int) = withContext(Dispatchers.Default) {
        val checkpoints = listOf(
            ScanUtils.getRealCoord(BlockPos(0, 69, - 8), center, rotation),
            ScanUtils.getRealCoord(BlockPos(0, 70, - 3), center, rotation),
            ScanUtils.getRealCoord(BlockPos(0, 71, 4), center, rotation),
            ScanUtils.getRealCoord(BlockPos(0, 71, 11), center, rotation)
        )

        reset()

        val allIceBlocks = mutableSetOf<BlockPos>()

        for (dx in - 22 .. 22) for (dz in - 22 .. 22) for (dy in 68 .. 73) {
            val pos = center.offset(dx, dy - center.y, dz)
            val state = WorldUtils.getStateAt(pos)

            if (! state.`is`(Blocks.ICE) && ! state.`is`(Blocks.PACKED_ICE)) continue
            if (! WorldUtils.getStateAt(pos.above()).isAir) continue

            allIceBlocks.add(pos.above())
        }

        if (allIceBlocks.isEmpty()) return@withContext

        val clusters = mutableListOf<MutableSet<BlockPos>>()
        val visited = mutableSetOf<BlockPos>()

        for (pos in allIceBlocks) {
            if (pos in visited) continue

            val cluster = mutableSetOf<BlockPos>()
            val queue = ArrayDeque<BlockPos>()
            queue.add(pos)
            visited.add(pos)

            while (! queue.isEmpty()) {
                val current = queue.removeFirst()
                cluster.add(current)
                for (dir in Direction.Plane.HORIZONTAL) {
                    val next = current.relative(dir)
                    if (next in allIceBlocks && next !in visited) {
                        visited.add(next)
                        queue.add(next)
                    }
                }
            }

            clusters.add(cluster)
        }

        clusters.sortBy { cluster -> cluster.minOf { it.distSqr(checkpoints[0]) } }

        for ((i, cluster) in clusters.withIndex()) {
            if (i >= 3) break

            val spaces = cluster.toHashSet()
            val start = spaces.minBy { it.distSqr(checkpoints[i]) }
            val end = spaces.minBy { it.distSqr(checkpoints[i + 1]) }

            val puzzle = IceFillPuzzle(spaces, start, end).solve()

            if (puzzle.path.isNotEmpty()) puzzles.add(puzzle)
            else ChatUtils.modMessage("§cIceFill: Failed to find path for Puzzle $i.")
        }

        //#if CHEAT
        FlatPathWalker.setRoute(puzzles.map { it.path })
        //#endif
    }

    private class IceFillPuzzle(val spaces: HashSet<BlockPos>, val start: BlockPos, val end: BlockPos) {
        var path = mutableListOf<BlockPos>()
            private set

        private val graph = spaces.associateWith { pos ->
            Direction.Plane.HORIZONTAL.mapNotNull { dir ->
                val next = pos.relative(dir)
                if (next in spaces) dir to next else null
            }
        }
        private val seen = HashSet<BlockPos>(spaces.size)
        private val stack = ArrayDeque<BlockPos>()

        private val NO_WALL_PENALTY = 5
        private val DOUBLE_TURN_PENALTY = 2
        private val TURN_PENALTY = 1

        private fun dirBetween(a: BlockPos, b: BlockPos) = when {
            b.x > a.x -> Direction.EAST
            b.x < a.x -> Direction.WEST
            b.z > a.z -> Direction.SOUTH
            else -> Direction.NORTH
        }

        private fun isBackedByWall(pos: BlockPos, dir: Direction) = pos.relative(dir) !in spaces

        private fun remainingConnected(current: BlockPos, visited: Set<BlockPos>): Boolean {
            val remaining = spaces.size - visited.size + 1
            if (remaining <= 1) return true

            seen.clear()
            stack.clear()
            stack.add(current)
            seen.add(current)

            while (stack.isNotEmpty()) {
                val cur = stack.removeLast()
                var degree = 0
                for ((_, next) in graph.getValue(cur)) {
                    if (next == current || next !in visited) {
                        degree ++
                        if (seen.add(next)) stack.add(next)
                    }
                }
                if (cur != current && cur != end && degree < 2) return false
            }
            return seen.size == remaining
        }

        private fun pathCost(fullPath: List<BlockPos>): Int {
            if (fullPath.size < 3) return 0
            var total = 0
            var prevDir: Direction? = null
            var prevWasTurn = false
            for (i in 1 until fullPath.size) {
                val dir = dirBetween(fullPath[i - 1], fullPath[i])
                if (prevDir != null && dir != prevDir) {
                    total += TURN_PENALTY
                    if (! isBackedByWall(fullPath[i - 1], prevDir)) total += NO_WALL_PENALTY
                    if (prevWasTurn) total += DOUBLE_TURN_PENALTY
                    prevWasTurn = true
                }
                else prevWasTurn = false
                prevDir = dir
            }
            return total
        }

        private fun search(stopAtFirst: Boolean, costBound: Int): List<BlockPos>? {
            var bestCost = costBound
            var bestPath: List<BlockPos>? = null

            val visited = mutableSetOf(start)
            val tempPath = ArrayList<BlockPos>(spaces.size).apply { add(start) }

            fun dfs(current: BlockPos, lastDir: Direction?, lastWasTurn: Boolean, cost: Int): Boolean {
                if (cost >= bestCost) return false

                if (visited.size == spaces.size) {
                    if (current == end) {
                        bestCost = cost
                        bestPath = tempPath.toList()
                        return stopAtFirst
                    }
                    return false
                }
                if (current == end) return false

                val candidates = graph.getValue(current)
                    .filter { (_, pos) -> pos !in visited }
                    .sortedWith(
                        compareBy(
                            { (_, pos) -> graph.getValue(pos).count { (_, next) -> next !in visited } },
                            { (dir, _) -> if (dir == lastDir) 0 else 1 }
                        )
                    )

                for ((dir, nextPos) in candidates) {
                    var stepCost = cost
                    var turned = false
                    if (lastDir != null && dir != lastDir) {
                        turned = true
                        stepCost += TURN_PENALTY
                        if (! isBackedByWall(current, lastDir)) stepCost += NO_WALL_PENALTY
                        if (lastWasTurn) stepCost += DOUBLE_TURN_PENALTY
                    }
                    if (stepCost >= bestCost) continue

                    visited.add(nextPos)
                    tempPath.add(nextPos)

                    val stop = remainingConnected(nextPos, visited) && dfs(nextPos, dir, turned, stepCost)

                    tempPath.removeAt(tempPath.size - 1)
                    visited.remove(nextPos)

                    if (stop) return true
                }
                return false
            }

            dfs(start, null, false, 0)
            return bestPath
        }

        fun solve(): IceFillPuzzle {
            if (start !in spaces || end !in spaces) return this
            if ("ice" in NoammAddons.debugFlags) {
                fun BlockPos.string() = "(x:$x, z:$z)"
                ChatUtils.debug("ice", "spaces=${spaces.joinToString(",") { it.string() }} start=${start.string()} end=${end.string()}")
            }

            val fallback = search(stopAtFirst = true, costBound = Int.MAX_VALUE) ?: return this

            val optimized = search(
                stopAtFirst = false,
                costBound = pathCost(fallback),
            )

            path = (optimized ?: fallback).toMutableList()
            return this
        }

        fun draw(ctx: RenderContext) = path.forEachIndexed { index, pos ->
            if (index == 0) return@forEachIndexed
            val prev = path[index - 1]
            ctx.renderLine(
                Vec3(prev.x + 0.5, prev.y + 0.01, prev.z + 0.5),
                Vec3(pos.x + 0.5, pos.y + 0.01, pos.z + 0.5),
                icefillColor.value,
                thickness = 5f
            )
        }
    }

    //#if CHEAT
    // i wish no one to debug it, not even my greatest enemies
    private object FlatPathWalker {
        private val impulses = listOf(- 1f, 0f, 1f).flatMap { left -> listOf(- 1f, 0f, 1f).map { forward -> Vec2(left, forward) } }

        @Volatile private var route = emptyList<BlockPos>()
        @Volatile private var platformStarts = emptySet<BlockPos>()
        @Volatile private var segment: IntRange? = null

        fun setRoute(paths: List<List<BlockPos>>) {
            route = buildList {
                for (path in paths) {
                    lastOrNull()?.let { from ->
                        val to = path.first()
                        val step = BlockPos((to.x - from.x).sign, 0, (to.z - from.z).sign)
                        var pos = from.offset(step)
                        while (! pos.sameColumn(to)) {
                            add(pos)
                            pos = pos.offset(step)
                        }
                    }
                    addAll(path)
                }
            }
            platformStarts = paths.mapTo(HashSet()) { it.first() }
            segment = null
        }

        fun reset() {
            route = emptyList()
            platformStarts = emptySet()
            segment = null
        }

        fun resolveInput(input: Input): Input {
            val player = NoammAddons.mc.player ?: return input
            val route = route.takeIf { it.isNotEmpty() } ?: return input
            val style = if (PuzzleSolvers.icefillWalkStyle.value == 0) Human else PsychoFast
            val tile = player.blockPosition()

            var segment = segment ?: run {
                val start = route.indexOfFirst { it in platformStarts && it.sameColumn(tile) }.takeIf { it >= 0 } ?: return input
                if (! WorldUtils.getStateAt(tile.below()).`is`(Blocks.ICE)) return input
                start .. nextCorner(route, start)
            }

            if (player.y < route[segment.first].y || segment.none { route[it].sameColumn(tile) }) {
                this.segment = null
                return input
            }

            val arrived = style.arrived(player, route, segment.last) ?: return input
            if (tile.sameColumn(route[segment.last]) && arrived) {
                if (segment.last == route.lastIndex) {
                    this.segment = null
                    return input
                }
                segment = segment.last .. nextCorner(route, segment.last)
            }
            this.segment = segment

            return style.steer(player, route, segment, input) ?: input
        }

        private sealed interface WalkStyle {
            fun arrived(player: LocalPlayer, route: List<BlockPos>, corner: Int): Boolean?
            fun steer(player: LocalPlayer, route: List<BlockPos>, segment: IntRange, input: Input): Input?
        }

        private data object Human: WalkStyle {
            override fun arrived(player: LocalPlayer, route: List<BlockPos>, corner: Int): Boolean? {
                val reached = route[corner]
                val motion = player.deltaMovement
                val sneak = corner != route.lastIndex && ! isWallBacked(route, nextCorner(route, corner))
                val physics = Physics(player, sneak).takeIf { it.brake > 0 } ?: return null
                return physics.canStop(player.x, reached.x, motion.x) && physics.canStop(player.z, reached.z, motion.z)
            }

            override fun steer(player: LocalPlayer, route: List<BlockPos>, segment: IntRange, input: Input): Input? {
                val corner = route[segment.last]
                val dir = direction(route[segment.last - 1], corner)
                val wallBacked = isWallBacked(route, segment.last)
                val physics = Physics(player, ! wallBacked).takeIf { it.brake > 0 } ?: return null
                val bounds = Bounds(route[segment.first], corner)

                val impulse = impulses.associateWith { physics.plan(it, bounds, corner, dir, wallBacked) }
                    .minWith(compareBy({ it.value.overspeed }, { it.value.cost })).key

                return impulse.toInput(shift = ! wallBacked, sprint = input.sprint())
            }

            private fun Physics.plan(impulse: Vec2, bounds: Bounds, corner: BlockPos, dir: Direction, wallBacked: Boolean): Plan {
                val acceleration = acceleration(impulse)
                val moveX = player.deltaMovement.x + acceleration.x
                val moveZ = player.deltaMovement.z + acceleration.z
                val nextX = player.x + moveX
                val nextZ = player.z + moveZ
                val velocityX = moveX * friction
                val velocityZ = moveZ * friction

                val overspeed = max(
                    overspeed(nextX, bounds.minX, bounds.maxX, velocityX, if (wallBacked) dir.stepX else 0),
                    overspeed(nextZ, bounds.minZ, bounds.maxZ, velocityZ, if (wallBacked) dir.stepZ else 0)
                )

                val progress = velocityX * dir.stepX + velocityZ * dir.stepZ
                val sideways = if (dir.axis == Direction.Axis.X) velocityZ else velocityX
                val desired = if (wallBacked) topSpeed
                else approachSpeed((corner.x + 0.5 - nextX) * dir.stepX + (corner.z + 0.5 - nextZ) * dir.stepZ)
                val error = progress - desired
                return Plan(overspeed, error * error + sideways * sideways)
            }

            private fun Physics.canStop(position: Double, tile: Int, velocity: Double): Boolean {
                if (position < tile + halfWidth || position > tile + 1 - halfWidth) return false
                return overspeed(position, tile, tile + 1, velocity, 0) == 0.0
            }

            private fun Physics.overspeed(position: Double, min: Int, max: Int, velocity: Double, wallSide: Int): Double {
                if (wallSide != 0 && velocity.sign.toInt() == wallSide) return 0.0
                val edge = if (velocity > 0) max - halfWidth - position else position - min - halfWidth
                return max(abs(velocity) - approachSpeed(edge.coerceAtLeast(0.0)), 0.0)
            }

            private data class Plan(val overspeed: Double, val cost: Double)

            private fun isWallBacked(route: List<BlockPos>, corner: Int): Boolean {
                if (corner == 0) return false
                val pos = route[corner]
                val wall = pos.relative(direction(route[corner - 1], pos))
                return WorldUtils.getStateAt(wall).`is`(Blocks.POLISHED_ANDESITE) || WorldUtils.getStateAt(wall.above()).`is`(Blocks.BARRIER)
            }
        }

        private data object PsychoFast: WalkStyle {
            override fun arrived(player: LocalPlayer, route: List<BlockPos>, corner: Int): Boolean? {
                val reached = route[corner]
                val motion = player.deltaMovement
                val physics = Physics(player, false).takeIf { it.brake > 0 } ?: return null
                return physics.canStop(player.x, reached.x, reached.x + 1, motion.x) && physics.canStop(player.z, reached.z, reached.z + 1, motion.z)
            }

            override fun steer(player: LocalPlayer, route: List<BlockPos>, segment: IntRange, input: Input): Input? {
                val physics = Physics(player, false).takeIf { it.brake > 0 } ?: return null
                val motion = player.deltaMovement
                val corner = route[segment.last]
                val dir = direction(route[segment.last - 1], corner)
                val overshoot = if (! WorldUtils.getStateAt(corner.relative(dir)).isAir) 0.5 else 0.0
                val targetX = corner.x + 0.5 + dir.stepX * overshoot
                val targetZ = corner.z + 0.5 + dir.stepZ * overshoot
                val bounds = Bounds(route[segment.first], corner)

                val impulse = impulses.map { impulse ->
                    val acceleration = physics.acceleration(impulse)
                    val moveX = motion.x + acceleration.x
                    val moveZ = motion.z + acceleration.z
                    val nextX = player.x + moveX
                    val nextZ = player.z + moveZ
                    val velocityX = moveX * physics.friction
                    val velocityZ = moveZ * physics.friction
                    val safe = physics.canStop(nextX, bounds.minX, bounds.maxX, velocityX) && physics.canStop(nextZ, bounds.minZ, bounds.maxZ, velocityZ)
                    val errorX = velocityX - physics.approachSpeed(targetX - nextX, interpolate = true)
                    val errorZ = velocityZ - physics.approachSpeed(targetZ - nextZ, interpolate = true)
                    Triple(impulse, safe, errorX * errorX + errorZ * errorZ)
                }.minWith(compareBy({ ! it.second }, { it.third })).first

                return impulse.toInput(shift = false, sprint = input.sprint())
            }

            private fun Physics.canStop(position: Double, min: Int, max: Int, velocity: Double): Boolean {
                if (position < min || position >= max) return false
                return abs(velocity) <= approachSpeed(if (velocity > 0) max - position else position - min, interpolate = true)
            }
        }

        private class Physics(val player: LocalPlayer, sneak: Boolean) {
            private val localPlayer = player as ILocalPlayer

            private val blockFriction = if (player.onGround()) ILivingEntity.invokeComputeModifiedFriction(
                player.level().getBlockState(player.blockPosBelowThatAffectsMyMovement).block.friction,
                player.getAttributeValue(Attributes.FRICTION_MODIFIER).toFloat()
            )
            else 1f

            private val speed = (player as ILivingEntity).invokeGetFrictionInfluencedSpeed(blockFriction)
            val halfWidth = player.bbWidth / 2.0

            val friction = blockFriction * ILivingEntity.invokeComputeModifiedFriction(
                LivingEntity.BASE_HORIZONTAL_AIR_DRAG,
                player.getAttributeValue(Attributes.AIR_DRAG_MODIFIER).toFloat()
            ).toDouble()

            val brake = localPlayer.invokeModifyInput(Vec2(1f, 1f).normalized()).x * speed.toDouble() *
                if (sneak && ! player.isMovingSlowly) player.getAttributeValue(Attributes.SNEAKING_SPEED) else 1.0

            val topSpeed = localPlayer.invokeModifyInput(Vec2(0f, 1f)).y * speed * friction / (1 - friction)

            fun acceleration(impulse: Vec2): Vec3 {
                val input = localPlayer.invokeModifyInput(impulse.normalized())
                return IEntity.invokeGetInputVector(Vec3(input.x.toDouble(), 0.0, input.y.toDouble()), speed, player.yRot)
            }

            fun approachSpeed(distance: Double, interpolate: Boolean = false): Double {
                val remaining = abs(distance)
                var speed = 0.0
                var covered = 0.0
                while (true) {
                    val step = speed / friction
                    val previous = step + brake
                    if (step > 0 && covered + step > remaining) {
                        if (! interpolate) return distance.sign * speed
                        return distance.sign * (speed + (previous - speed) * (remaining - covered) / step)
                    }
                    covered += step
                    speed = previous
                }
            }
        }

        private data class Bounds(val minX: Int, val maxX: Int, val minZ: Int, val maxZ: Int) {
            constructor(from: BlockPos, to: BlockPos): this(min(from.x, to.x), max(from.x, to.x) + 1, min(from.z, to.z), max(from.z, to.z) + 1)
        }

        private fun Vec2.toInput(shift: Boolean, sprint: Boolean) = Input(y > 0, y < 0, x > 0, x < 0, false, shift, sprint)

        private fun nextCorner(route: List<BlockPos>, from: Int) = (from + 1 until route.lastIndex).firstOrNull {
            direction(route[it - 1], route[it]) != direction(route[it], route[it + 1])
        } ?: route.lastIndex

        private fun direction(from: BlockPos, to: BlockPos) = Direction.getApproximateNearest(
            (to.x - from.x).toDouble(), .0, (to.z - from.z).toDouble()
        )

        private fun BlockPos.sameColumn(other: BlockPos) = x == other.x && z == other.z
    }
    //#endif
}