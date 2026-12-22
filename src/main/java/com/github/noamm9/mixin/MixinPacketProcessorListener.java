package com.github.noamm9.mixin;

import com.github.noamm9.event.EventBus;
import com.github.noamm9.event.impl.MainThreadPacketReceivedEvent;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket")
public class MixinPacketProcessorListener<T extends PacketListener> {
    @Shadow @Final private Packet<T> packet;

    @Inject(method = "handle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V"), cancellable = true)
    private void onHandlePre(CallbackInfo ci) {
        if (EventBus.post(new MainThreadPacketReceivedEvent.Pre(packet))) ci.cancel();
    }

    @Inject(method = "handle", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/Packet;handle(Lnet/minecraft/network/PacketListener;)V", shift = At.Shift.AFTER))
    private void onHandlePost(CallbackInfo ci) {
        EventBus.post(new MainThreadPacketReceivedEvent.Post(packet));
    }
}