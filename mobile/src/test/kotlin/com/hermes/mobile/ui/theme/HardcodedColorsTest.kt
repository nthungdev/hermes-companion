package com.hermes.mobile.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Color literals belong in `ui/theme` only. Everything else in `ui` reads `MaterialTheme.colorScheme` or
 * `HermesTheme`, so modes and presets reach every screen.
 */
class HardcodedColorsTest {
    private val forbidden = listOf(
        Regex("""\bColor\(\s*0x""", RegexOption.IGNORE_CASE),
        Regex("""\bColor\(\s*(red|green|blue|alpha)\s*="""),
        Regex("""\bColor\(\s*\d"""),
        Regex("""\bColor\.(Black|White|Red|Green|Blue|Gray|DarkGray|LightGray|Yellow|Cyan|Magenta)\b"""),
        Regex("""android\.graphics\.Color\b"""),
        Regex("""\bColor\.parseColor\b"""),
        Regex("""\bdarkColorScheme\(|\blightColorScheme\("""),
        Regex(""""#[0-9A-Fa-f]{6,8}""""),
    )

    private fun uiRoot(): File {
        val relative = "src/main/kotlin/com/hermes/mobile/ui"
        return listOf(File(relative), File("mobile", relative)).firstOrNull { it.isDirectory }
            ?: error("Cannot locate mobile ui sources from ${File(".").absolutePath}")
    }

    @Test
    fun noColorLiteralsOutsideTheTheme() {
        val root = uiRoot()
        val themeDir = File(root, "theme").canonicalFile
        val files = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filterNot { it.canonicalPath.startsWith(themeDir.path + File.separator) }
            .toList()
        assertTrue("expected ui sources under $root", files.size > 10)
        val hits = files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (forbidden.any { it.containsMatchIn(line) }) "${file.relativeTo(root)}:${index + 1}: ${line.trim()}" else null
            }
        }
        assertTrue("Hardcoded colors outside ui/theme:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
