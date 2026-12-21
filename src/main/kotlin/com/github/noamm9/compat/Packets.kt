package com.github.noamm9.compat

import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.game.*
import net.minecraft.world.entity.Entity
import net.minecraft.world.level.block.entity.SignBlockEntity
import net.minecraft.world.phys.Vec3

//~ if <26.3 'positionDelta.hasDeltaX() || positionDelta.hasDeltaZ()' -> 'xa != 0.toShort() || za != 0.toShort()'
fun ClientboundMoveEntityPacket.hasHorizontalMove() = positionDelta.hasDeltaX() || positionDelta.hasDeltaZ()

//~ if <26.3 'positionDelta.decode(entity.positionCodec).endPosition()' -> 'entity.positionCodec.decode(xa.toLong(), ya.toLong(), za.toLong())'
fun ClientboundMoveEntityPacket.decodePosition(entity: Entity): Vec3 = positionDelta.decode(entity.positionCodec).endPosition()

// A zero delta decodes to the codec's base, the last position the server sent for this entity.
val Entity.serverPosition: Vec3 get() = positionCodec.decode(0L, 0L, 0L)

//~ if <26.3 'position.endPosition()' -> 'values.position()'
val ClientboundEntityPositionSyncPacket.syncedPosition: Vec3 get() = position.endPosition()

//~ if <26.3 'xMaxSpeed == 0f && yMaxSpeed == 0f && zMaxSpeed == 0f' -> 'maxSpeed == 0f'
val ClientboundLevelParticlesPacket.hasNoSpeed get() = xMaxSpeed == 0f && yMaxSpeed == 0f && zMaxSpeed == 0f

//~ if <26.3 'get() = overrideLimiter' -> 'get() = isOverrideLimiter'
val ClientboundLevelParticlesPacket.overridesLimiter get() = overrideLimiter

//~ if <26.3 'getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT).getMessages(false)[index]' -> 'frontText.getMessage(index, false)'
fun SignBlockEntity.frontLine(index: Int): String = getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT).getMessages(false)[index].string

//~ if <26.3 '(pos, lines, net.minecraft.world.level.block.entity.SignTextSlot.FRONT)' -> '(pos, true, lines[0], lines[1], lines[2], lines[3])'
fun signUpdatePacket(pos: BlockPos, lines: List<String>) = ServerboundSignUpdatePacket(pos, lines, net.minecraft.world.level.block.entity.SignTextSlot.FRONT)