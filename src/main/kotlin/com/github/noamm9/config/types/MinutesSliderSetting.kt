package com.github.noamm9.config.types

import com.google.gson.JsonElement

class MinutesSliderSetting(name: String, private val seconds: SliderSetting<Int>): SliderSetting<Int>(name, seconds.defaultValue, seconds.min, seconds.max, seconds.step) {
    // no value of its own, two copies of the same limit could end up different
    override var value: Int
        get() = seconds.value
        set(value) {
            seconds.value = value
        }

    // the seconds slider loads the limit, reading it here too could overwrite it with an outdated one
    override fun read(element: JsonElement) {}

    override fun stringify(v: Int) = "${v / 60}:${(v % 60).toString().padStart(2, '0')}"

    override fun parse(text: String): Double? {
        val minutes = text.substringBefore(':').toDoubleOrNull() ?: return null
        val seconds = if (':' in text) text.substringAfter(':').toDoubleOrNull() ?: return null else 0.0
        return minutes * 60 + seconds
    }
}
