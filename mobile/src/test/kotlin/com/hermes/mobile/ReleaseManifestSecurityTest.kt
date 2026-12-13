package com.hermes.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.util.Properties
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

class ReleaseManifestSecurityTest {
    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun moduleFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        val fromRoot = File("mobile", relativePath)
        if (fromRoot.exists()) return fromRoot
        error("Cannot locate $relativePath from ${File(".").absolutePath}")
    }

    private fun rootGradleProperties(): Properties {
        val propsFile = listOf(File("../gradle.properties"), File("gradle.properties")).firstOrNull { it.exists() }
            ?: error("Cannot locate gradle.properties from ${File(".").absolutePath}")
        return Properties().apply { propsFile.inputStream().use(::load) }
    }

    private fun parseXml(file: File): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        return factory.newDocumentBuilder().parse(file)
    }

    @Test
    fun releaseManifestDisablesCleartextAndBackupAndReferencesNetworkSecurityConfig() {
        val doc = parseXml(moduleFile("src/main/AndroidManifest.xml"))
        val applications = doc.getElementsByTagName("application")
        assertEquals(1, applications.length)
        val app = applications.item(0) as Element

        val usesCleartext = app.getAttributeNS(androidNs, "usesCleartextTraffic")
        assertNotEquals("true", usesCleartext)
        assertEquals("false", app.getAttributeNS(androidNs, "allowBackup"))
        assertEquals("@xml/network_security_config", app.getAttributeNS(androidNs, "networkSecurityConfig"))
    }

    @Test
    fun releaseNetworkSecurityConfigForbidsCleartextTraffic() {
        val doc = parseXml(moduleFile("src/main/res/xml/network_security_config.xml"))
        assertEquals("network-security-config", doc.documentElement.tagName)

        val baseConfigs = doc.getElementsByTagName("base-config")
        assertEquals(1, baseConfigs.length)
        val baseConfig = baseConfigs.item(0) as Element
        assertEquals("false", baseConfig.getAttribute("cleartextTrafficPermitted"))

        val domainConfigs = doc.getElementsByTagName("domain-config")
        for (i in 0 until domainConfigs.length) {
            val domainConfig = domainConfigs.item(i) as Element
            assertNotEquals("true", domainConfig.getAttribute("cleartextTrafficPermitted"))
        }
        assertEquals(0, doc.getElementsByTagName("trust-anchors").length)
    }

    @Test
    fun debugNetworkSecurityConfigPermitsCleartextOnlyInDebug() {
        val doc = parseXml(moduleFile("src/debug/res/xml/network_security_config.xml"))
        val baseConfigs = doc.getElementsByTagName("base-config")
        assertEquals(1, baseConfigs.length)
        val baseConfig = baseConfigs.item(0) as Element
        assertEquals("true", baseConfig.getAttribute("cleartextTrafficPermitted"))
    }

    @Test
    fun buildConfigMatchesSharedApplicationIdAndGradleVersioning() {
        val props = rootGradleProperties()
        assertEquals("app.hungnguyen.hermes", BuildConfig.APPLICATION_ID)
        assertTrue(BuildConfig.VERSION_CODE > 0)
        assertEquals(props.getProperty("VERSION_CODE").toInt(), BuildConfig.VERSION_CODE)
        assertEquals(props.getProperty("VERSION_NAME"), BuildConfig.VERSION_NAME)
    }
}
