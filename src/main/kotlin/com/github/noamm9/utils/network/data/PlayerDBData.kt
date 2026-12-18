package com.github.noamm9.utils.network.data

import kotlinx.serialization.Serializable

@Serializable
data class PlayerDBData(val data: Data) {
    @Serializable
    data class Data(val player: Player)

    @Serializable
    data class Player(val username: String, val id: String)
}