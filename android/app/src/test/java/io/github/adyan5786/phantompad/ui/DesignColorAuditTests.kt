package io.github.adyan5786.phantompad.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DesignColorAuditTests {
    private val allowedTokenFiles = setOf(
        "ControllerCanvasRenderer.kt",
    )

    private val colorLiteralRegex = Regex("""Color\s*\(\s*0x[0-9A-Fa-f]{6,8}|0x[0-9A-Fa-f]{8}\b""")
    private val blockCommentRegex = Regex("""/\*[\s\S]*?\*/""")
    private val lineCommentRegex = Regex("""//.*""")

    @Test
    fun productionUiFilesUseCentralDesignTokens() {
        val repoRoot = findRepoRoot()
        val uiDir = File(repoRoot, "android/app/src/main/java")
        assertTrue("Expected directory $uiDir", uiDir.isDirectory)

        val violations = mutableListOf<String>()
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name !in allowedTokenFiles }
            .forEach { file ->
                val stripped = file.readText()
                    .replace(blockCommentRegex, "")
                stripped.lines().forEachIndexed { idx, line ->
                    val code = line.replace(lineCommentRegex, "")
                    val match = colorLiteralRegex.find(code)
                    if (match != null) {
                        val rel = file.relativeTo(repoRoot).path.replace('\\', '/')
                        violations += "$rel:${idx + 1}: ${match.value}"
                    }
                }
            }

        assertTrue(
            "Hard-coded color literals found outside DesignColors:\n" + violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    private fun findRepoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "CODEMAP.md").isFile) return dir
            dir = dir.parentFile
        }
        error("Could not locate repo root (CODEMAP.md) from ${File("").absolutePath}")
    }
}
