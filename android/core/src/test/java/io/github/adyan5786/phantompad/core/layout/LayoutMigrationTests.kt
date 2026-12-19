package io.github.adyan5786.phantompad.core.layout

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutMigrationTests {
    @Test
    fun v1MigratorPassesCurrentVersionAndRejectsOutOfRange() {
        val migrator = LayoutMigrator()
        val v1 = buildJsonObject { put("schemaVersion", 1) }

        val ok = migrator.migrate(v1, fromVersion = 1) as MigrationResult.Success
        assertEquals(0, ok.stepsApplied)
        assertEquals(v1, ok.json)

        val tooOld = migrator.migrate(v1, fromVersion = 0)
        assertTrue(tooOld is MigrationResult.Failure)

        val tooNew = migrator.migrate(v1, fromVersion = 2) as MigrationResult.Failure
        assertTrue(tooNew.message.contains("newer", ignoreCase = true))
    }

    @Test
    fun chainsMultiStepMigrationsInOrder() {
        val step1To2 = object : LayoutMigration {
            override val fromVersion = 1
            override val toVersion = 2
            override fun migrate(input: JsonObject): JsonObject = buildJsonObject {
                input.forEach { (k, v) -> put(k, v) }
                put("schemaVersion", 2)
                put("migrated1to2", true)
            }
        }
        val step2To3 = object : LayoutMigration {
            override val fromVersion = 2
            override val toVersion = 3
            override fun migrate(input: JsonObject): JsonObject = buildJsonObject {
                input.forEach { (k, v) -> put(k, v) }
                put("schemaVersion", 3)
                put("migrated2to3", true)
            }
        }

        val migrator = LayoutMigrator(migrations = listOf(step2To3, step1To2), targetVersion = 3)
        val input = buildJsonObject {
            put("schemaVersion", 1)
            put("name", "Legacy")
        }

        val res = migrator.migrate(input, fromVersion = 1) as MigrationResult.Success
        assertEquals(2, res.stepsApplied)
        assertEquals(3, res.json["schemaVersion"]!!.jsonPrimitive.int)
        assertEquals(JsonPrimitive(true), res.json["migrated1to2"])
        assertEquals(JsonPrimitive(true), res.json["migrated2to3"])
    }

    @Test
    fun brokenMigrationChainReturnsFailure() {
        val step1To2 = object : LayoutMigration {
            override val fromVersion = 1
            override val toVersion = 2
            override fun migrate(input: JsonObject): JsonObject = input
        }
        val migrator = LayoutMigrator(migrations = listOf(step1To2), targetVersion = 3)
        val res = migrator.migrate(buildJsonObject { put("schemaVersion", 1) }, fromVersion = 1)
        assertTrue(res is MigrationResult.Failure)
    }
}
