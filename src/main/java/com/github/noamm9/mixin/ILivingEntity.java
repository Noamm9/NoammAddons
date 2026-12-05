package com.github.noamm9.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LivingEntity.class)
public interface ILivingEntity {
    @Invoker("computeModifiedFriction")
    static float invokeComputeModifiedFriction(float friction, float modifier) {
        throw new AssertionError();
    }

    @Invoker("getFrictionInfluencedSpeed")
    float invokeGetFrictionInfluencedSpeed(float blockFriction);
}