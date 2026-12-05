package com.github.noamm9.mixin;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LocalPlayer.class)
public interface ILocalPlayer {
    @Accessor("xLast")
    double getServerX();

    @Accessor("yLast")
    double getServerY();

    @Accessor("zLast")
    double getServerZ();

    @Accessor("yRotLast")
    float getServerYaw();

    @Accessor("xRotLast")
    float getServerPitch();

    @Accessor("crouching")
    boolean isSneakingServer();

    @Accessor("lastOnGround")
    boolean onGroundServer();

    @Invoker("modifyInput")
    Vec2 invokeModifyInput(Vec2 input);
}