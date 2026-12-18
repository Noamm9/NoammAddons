package config

import com.github.noamm9.config.types.MultiCheckboxSetting
import com.google.gson.JsonParser
import kotlin.test.*

class MultiCheckboxSettingTest {
    @Test
    fun `reset restores defaults after edits and reads`() {
        val setting = MultiCheckboxSetting("Elements", mutableMapOf("Health" to false, "Mana" to true))
        setting.value["Health"] = true
        setting.reset()
        assertEquals(mapOf("Health" to false, "Mana" to true), setting.value)

        setting.read(JsonParser.parseString("""{"Health":true,"Mana":false}"""))
        assertTrue(setting["Health"])
        setting.reset()
        assertEquals(mapOf("Health" to false, "Mana" to true), setting.value)
    }
}
