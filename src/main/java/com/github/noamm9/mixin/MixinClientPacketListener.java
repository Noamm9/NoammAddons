package com.github.noamm9.mixin;

import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.MainThreadPacketReceivedEvent;
import com.github.noamm9.event.impl.MessageSentEvent;
import com.github.noamm9.features.impl.general.CommandShortcuts;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public class MixinClientPacketListener {
    @WrapWithCondition(
        method = "handleBundlePacket",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"
        )
    )
    private boolean onBundledPacketPre(
        Packet packet, PacketListener listener,
        @Share("cancelled") LocalBooleanRef cancelled
    ) {
        cancelled.set(EventBus.post(new MainThreadPacketReceivedEvent.Pre(packet)));
        return ! cancelled.get();
    }

    @Inject(
        method = "handleBundlePacket",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V",
            shift = At.Shift.AFTER
        )
    )
    private void onBundledPacketPost(
        ClientboundBundlePacket bundle, CallbackInfo ci,
        @Local Packet<?> packet,
        @Share("cancelled") LocalBooleanRef cancelled
    ) {
        if (cancelled.get()) return;
        EventBus.post(new MainThreadPacketReceivedEvent.Post(packet));
    }

    @WrapMethod(method = "handleCommands")
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void onHandleCommands(ClientboundCommandsPacket packet, Operation<Void> original) {
        original.call(packet);
        CommandShortcuts.INSTANCE.build((CommandDispatcher) ((ClientPacketListener) (Object) this).getCommands());
    }

    @WrapMethod(method = "handleCommandSuggestions")
    private void onHandleCommandSuggestions(ClientboundCommandSuggestionsPacket packet, Operation<Void> original) {
        original.call(CommandShortcuts.INSTANCE.restoreSuggestionPacket(packet));
    }

    @WrapMethod(method = "sendChat")
    private void onSendChat(String content, Operation<Void> original) {
        var event = new MessageSentEvent(content, false);
        if (EventBus.post(event)) return;
        original.call(event.getMessage());
    }

    @WrapMethod(method = "sendCommand")
    private void onSendCommand(String command, Operation<Void> original) {
        var event = new MessageSentEvent(command, true);
        if (EventBus.post(event)) return;
        original.call(CommandShortcuts.INSTANCE.rewriteCommand(event.getMessage()));
    }
}