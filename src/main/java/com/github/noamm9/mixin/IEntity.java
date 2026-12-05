package com.github.noamm9.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Entity.class)
public interface IEntity {
    @Invoker("getInputVector")
    static Vec3 invokeGetInputVector(Vec3 input, float speed, float yRot) {
        throw new AssertionError();
    }
}