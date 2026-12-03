package io.github.adyan5786.phantompad.core.protocol

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ScenarioRunnerTests {

    @Test
    fun requiredScenariosExist() {
        val dir = ScenarioRunner.scenariosDir()
        val required = listOf(
            "in-order.json",
            "loss-20pct.json",
            "heavy-reorder.json",
            "duplicates.json",
            "stall-then-burst.json",
            "tap-single-loss.json",
            "watchdog.json",
        )
        for (name in required) {
            assertTrue("Missing required scenario: $name", File(dir, name).isFile)
        }
    }

    @Test
    fun allSharedScenariosPassAgainstStateSender() {
        val dir = ScenarioRunner.scenariosDir()
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
        assertTrue("No scenario files found in ${dir.absolutePath}", files.isNotEmpty())
        for (file in files) {
            ScenarioRunner.runFile(file)
        }
    }
}
