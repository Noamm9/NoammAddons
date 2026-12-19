package com.github.noamm9.mixin;

import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.ContainerEvent;
import com.github.noamm9.event.impl.MouseClickEvent;
import com.github.noamm9.features.impl.general.storageoverlay.StorageOverlay;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MixinMouseHandler {
    @Shadow @Final private Minecraft minecraft;

    @Inject(method = "onButton", at = @At("HEAD"), cancellable = true)
    private void onMouseButton(long handle, MouseButtonInfo rawButtonInfo, int action, CallbackInfo ci) {
        if (handle != minecraft.getWindow().handle()) return;
        if (EventBus.post(new MouseClickEvent(rawButtonInfo.button(), action, rawButtonInfo.modifiers()))) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "onButton", order = 2000, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;mouseClicked(Lnet/minecraft/client/input/MouseButtonEvent;Z)Z"))
    private boolean onScreenMouseClicked(Screen screen, MouseButtonEvent event, boolean doubleClick, Operation<Boolean> original) {
        if (screen instanceof AbstractContainerScreen<?> && EventBus.post(new ContainerEvent.MouseClick(screen, event.x(), event.y(), event.button(), event.modifiers()))) return true;
        return original.call(screen, event, doubleClick);
    }

    @WrapOperation(method = "onScroll", order = 2000, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/screens/Screen;mouseScrolled(DDDD)Z"))
    private boolean onScreenMouseScrolled(Screen screen, double x, double y, double scrollX, double scrollY, Operation<Boolean> original) {
        if (screen instanceof AbstractContainerScreen<?> && EventBus.post(new ContainerEvent.MouseScroll(screen, x, y, scrollX, scrollY))) return true;
        return original.call(screen, x, y, scrollX, scrollY);
    }

    @WrapWithCondition(
        method = "grabMouse()V",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/MouseHandler;xpos:D",
            opcode = Opcodes.PUTFIELD
        )
    )
    private boolean shouldSetXpos(MouseHandler instance, double value) {
        return !StorageOverlay.inStorageTransition;
    }

    @WrapWithCondition(
        method = "grabMouse()V",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/client/MouseHandler;ypos:D",
            opcode = Opcodes.PUTFIELD
        )
    )
    private boolean shouldSetYpos(MouseHandler instance, double value) {
        return !StorageOverlay.inStorageTransition;
    }
}