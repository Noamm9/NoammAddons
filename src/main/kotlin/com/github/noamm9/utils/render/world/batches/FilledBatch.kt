package com.github.noamm9.utils.render.world.batches

import com.github.noamm9.utils.render.world.RenderBatcher.tmpVec
import com.mojang.blaze3d.vertex.PoseStack
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.core.Direction

data class FilledBatch(val type: RenderType) {
    @JvmRecord
    data class FilledRenderState(
        val x: Float, val y: Float, val z: Float,
        val r: Float, val g: Float, val b: Float, val a: Float,
    )

    val data = ArrayList<FilledRenderState>()

    fun addFilledBoxVertices(pose: PoseStack.Pose, x1: Double, y1: Double, z1: Double, x2: Double, y2: Double, z2: Double, r: Float, g: Float, b: Float, a: Float) {
        val minX = x1.toFloat() - 0.002f
        val minY = y1.toFloat() - 0.002f
        val minZ = z1.toFloat() - 0.002f
        val maxX = x2.toFloat() + 0.002f
        val maxY = y2.toFloat() + 0.002f
        val maxZ = z2.toFloat() + 0.002f

        for (direction in Direction.entries) addFaceVertices(pose, direction, minX, minY, minZ, maxX, maxY, maxZ, r, g, b, a)
    }

    fun addFaceVertices(pose: PoseStack.Pose, direction: Direction, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, r: Float, g: Float, b: Float, a: Float) = when (direction) {
        Direction.DOWN -> addQuad(pose, x1, y1, z1, x2, y1, z1, x2, y1, z2, x1, y1, z2, r, g, b, a)
        Direction.UP -> addQuad(pose, x1, y2, z1, x1, y2, z2, x2, y2, z2, x2, y2, z1, r, g, b, a)
        Direction.NORTH -> addQuad(pose, x1, y1, z1, x1, y2, z1, x2, y2, z1, x2, y1, z1, r, g, b, a)
        Direction.SOUTH -> addQuad(pose, x1, y1, z2, x2, y1, z2, x2, y2, z2, x1, y2, z2, r, g, b, a)
        Direction.WEST -> addQuad(pose, x1, y1, z1, x1, y1, z2, x1, y2, z2, x1, y2, z1, r, g, b, a)
        Direction.EAST -> addQuad(pose, x2, y1, z1, x2, y2, z1, x2, y2, z2, x2, y1, z2, r, g, b, a)
    }

    fun vertex(pose: PoseStack.Pose, x: Float, y: Float, z: Float, r: Float, g: Float, b: Float, a: Float) {
        pose.pose().transformPosition(x, y, z, tmpVec)
        data.add(FilledRenderState(
            tmpVec.x, tmpVec.y, tmpVec.z,
            r, g, b, a
        ))
    }

    fun addQuad(pose: PoseStack.Pose, x1: Float, y1: Float, z1: Float, x2: Float, y2: Float, z2: Float, x3: Float, y3: Float, z3: Float, x4: Float, y4: Float, z4: Float, r: Float, g: Float, b: Float, a: Float) {
        vertex(pose, x1, y1, z1, r, g, b, a)
        vertex(pose, x2, y2, z2, r, g, b, a)
        vertex(pose, x3, y3, z3, r, g, b, a)
        vertex(pose, x4, y4, z4, r, g, b, a)
    }
}