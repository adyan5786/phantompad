package io.github.adyan5786.phantompad.core.layout

import kotlinx.serialization.json.JsonObject

/**
 * Pure JSON-object migration step from [fromVersion] to [toVersion].
 */
interface LayoutMigration {
    val fromVersion: Int
    val toVersion: Int
    fun migrate(input: JsonObject): JsonObject
}

sealed class MigrationResult {
    data class Success(val json: JsonObject, val stepsApplied: Int) : MigrationResult()
    data class Failure(val message: String) : MigrationResult()
}

/**
 * Chains registered [LayoutMigration] steps from a document's schemaVersion up to [targetVersion].
 * Empty for v1; ready for future schema bumps.
 */
class LayoutMigrator(
    private val migrations: List<LayoutMigration> = emptyList(),
    private val targetVersion: Int = LayoutDocument.CURRENT_SCHEMA_VERSION,
) {
    fun migrate(root: JsonObject, fromVersion: Int): MigrationResult {
        if (fromVersion < 1) {
            return MigrationResult.Failure("Unsupported schemaVersion $fromVersion: must be >= 1.")
        }
        if (fromVersion > targetVersion) {
            return MigrationResult.Failure(
                "Layout schemaVersion $fromVersion is newer than supported version $targetVersion; update PhantomPad to open this layout.",
            )
        }
        if (fromVersion == targetVersion) {
            return MigrationResult.Success(root, stepsApplied = 0)
        }

        var currentVersion = fromVersion
        var currentObject = root
        var steps = 0

        while (currentVersion < targetVersion) {
            val step = migrations.firstOrNull { it.fromVersion == currentVersion && it.toVersion > currentVersion && it.toVersion <= targetVersion }
                ?: return MigrationResult.Failure(
                    "No layout migration path from schemaVersion $currentVersion to $targetVersion.",
                )
            currentObject = step.migrate(currentObject)
            currentVersion = step.toVersion
            steps++
        }

        return MigrationResult.Success(currentObject, stepsApplied = steps)
    }
}
