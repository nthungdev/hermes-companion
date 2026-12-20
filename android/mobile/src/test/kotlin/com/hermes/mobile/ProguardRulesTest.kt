package com.hermes.mobile

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class ProguardRulesTest {
    private fun rules(): List<String> {
        val file = listOf(File("proguard-rules.pro"), File("mobile/proguard-rules.pro")).firstOrNull { it.exists() }
            ?: error("Cannot locate proguard-rules.pro from ${File(".").absolutePath}")
        return file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    }

    @Test
    fun keepRulesAreNotPackageWideOrMultiClass() {
        val broadPackage = Regex("""com\.hermes\.[\w.]*\*\*""")
        rules().filter { it.startsWith("-keep") && !it.startsWith("-keepattributes") }.forEach { rule ->
            assertFalse("Keep rule is package-wide: $rule", broadPackage.containsMatchIn(rule))
            assertFalse("Keep rule lists several classes: $rule", rule.contains(", com."))
        }
    }

    @Test
    fun serializationKeepsComeFromLibraryConsumerRules() {
        // Only the removed blanket patterns are banned. Class-specific keep rules may still mention serializers.
        val removedPatterns = listOf(
            Regex("""[$]{2}serializer"""),
            Regex("""KSerializer\s+serializer\(\.\.\.\)"""),
            Regex("""-dontnote\s+kotlinx\.serialization"""),
        )
        val broadClass = Regex("""-keep\w*(,\w+)*\s+class\s+[\w.]*\*""")
        rules().forEach { rule ->
            removedPatterns.forEach { assertFalse("Removed serialization rule is back: $rule", it.containsMatchIn(rule)) }
            assertFalse("Wildcard class keep rule: $rule", broadClass.containsMatchIn(rule))
        }
    }
}
