package com.github.noamm9.mixin;

import net.minecraft.world.entity.decoration.ArmorStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ArmorStand.class)
public interface IArmorStand {
    @Invoker("setMarker")
    void invokeSetMarker(boolean marker);
}