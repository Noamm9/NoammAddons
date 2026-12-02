package com.github.noamm9.event.impl

import com.github.noamm9.event.Event

class WebSocketMessageEvent(val message: String): Event(cancelable = false)