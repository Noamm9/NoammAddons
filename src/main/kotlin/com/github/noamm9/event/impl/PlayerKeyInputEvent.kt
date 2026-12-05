package com.github.noamm9.event.impl

import com.github.noamm9.event.Event
import net.minecraft.world.entity.player.Input

class PlayerKeyInputEvent(var input: Input): Event()