package io.github.adyan5786.phantompad.ui

import io.github.adyan5786.phantompad.core.layout.BuiltinLayouts
import io.github.adyan5786.phantompad.core.layout.LayoutDocument
import io.github.adyan5786.phantompad.core.layout.LayoutValidator
import io.github.adyan5786.phantompad.core.trust.LinkKind
import io.github.adyan5786.phantompad.core.trust.PairedHostRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutManagementUiTests {

    private fun host(
        seed: Byte,
        name: String,
        revoked: Boolean = false,
        ip: String = "192.168.1.42:45821",
    ): PairedHostRecord = PairedHostRecord.create(
        name = name,
        publicKey = ByteArray(32) { seed },
        lastAddresses = mapOf(LinkKind.WIFI to ip),
        revoked = revoked,
    )

    private fun userDoc(id: String, name: String): LayoutDocument = LayoutDocument(
        schemaVersion = LayoutDocument.CURRENT_SCHEMA_VERSION,
        id = id,
        name = name,
        widgets = emptyList(),
    )

    @Test
    fun validateRenameInputHandlesHappyPathTrimInvalidAndDuplicate() {
        val target = userDoc("custom_a", "Alpha")
        val other = userDoc("custom_b", "Beta")
        val presets = BuiltinLayouts.ALL
        val users = listOf(target, other)

        // Happy path + whitespace trimming
        assertNull(validateRenameInput(target, "  Gamma  ", presets, users))
        // Renaming to same name (different case) allowed
        assertNull(validateRenameInput(target, "alpha", presets, users))
        // Blank rejected
        assertNotNull(validateRenameInput(target, "", presets, users))
        assertNotNull(validateRenameInput(target, "   ", presets, users))
        // > 64 chars rejected
        assertNotNull(validateRenameInput(target, "Z".repeat(LayoutValidator.MAX_NAME_LENGTH + 1), presets, users))
        // Control and invisible format chars rejected
        assertNotNull(validateRenameInput(target, "Alpha\u0007", presets, users))
        assertNotNull(validateRenameInput(target, "Alpha\u200B", presets, users))
        // Duplicates rejected (case-insensitive) against user layouts and presets
        assertNotNull(validateRenameInput(target, "BETA", presets, users))
        assertNotNull(validateRenameInput(target, BuiltinLayouts.SWITCH.name.lowercase(), presets, users))
    }

    @Test
    fun lastUsedHostsMappingAndFormattingHandlesZeroOneMultipleAndDeleted() {
        val knownIds = setOf(BuiltinLayouts.SWITCH_ID, BuiltinLayouts.XBOX_ID, "custom_1")

        // 0 paired hosts
        assertTrue(buildLastUsedHostsByLayoutId(emptyList(), emptyMap<String, Any>(), knownIds).isEmpty())
        assertNull(formatLastUsedOnHosts(emptyList()))

        // 1 host, multiple hosts sharing one layout, revoked host, deleted layout
        val h1 = host(1, "Living Room PC", ip = "10.0.0.5:45821")
        val h2 = host(2, "Gaming Laptop", ip = "10.0.0.6:45821")
        val h3 = host(3, "Old PC", revoked = true)
        val h4 = host(4, "   ", ip = "10.0.0.9:45821")
        val hosts = listOf(h1, h2, h3, h4)
        val prefs = mapOf(
            "last_layout_host_${h1.hostId}" to BuiltinLayouts.SWITCH_ID,
            "last_layout_host_${h2.hostId}" to BuiltinLayouts.SWITCH_ID,
            "last_layout_host_${h3.hostId}" to BuiltinLayouts.XBOX_ID,
            "last_layout_host_${h4.hostId}" to "deleted_layout",
            "unrelated_pref" to "custom_1",
        )

        val mapped = buildLastUsedHostsByLayoutId(hosts, prefs, knownIds)
        assertEquals(listOf("Living Room PC", "Gaming Laptop"), mapped[BuiltinLayouts.SWITCH_ID])
        assertNull(mapped[BuiltinLayouts.XBOX_ID])
        assertNull(mapped["deleted_layout"])
        assertNull(mapped["custom_1"])

        val formattedMulti = formatLastUsedOnHosts(mapped[BuiltinLayouts.SWITCH_ID].orEmpty())
        assertEquals("Last used on Living Room PC, Gaming Laptop", formattedMulti)
        assertTrue(formattedMulti != null && !formattedMulti.contains("10.0.0."))

        val formattedSingle = formatLastUsedOnHosts(listOf("Desk PC"))
        assertEquals("Last used on Desk PC", formattedSingle)
    }

    @Test
    fun lastUsedHostsUsesFallbackNameWhenHostNameIsBlankNeverRawIp() {
        val h1 = host(5, "   ", ip = "192.168.1.99:45821")
        val hosts = listOf(h1)
        val prefs = mapOf("last_layout_host_${h1.hostId}" to BuiltinLayouts.MINIMAL_ID)
        val mapped = buildLastUsedHostsByLayoutId(hosts, prefs, setOf(BuiltinLayouts.MINIMAL_ID))
        val line = formatLastUsedOnHosts(mapped[BuiltinLayouts.MINIMAL_ID].orEmpty())
        assertEquals("Last used on PC", line)
    }

    @Test
    fun starterTemplatesForNewLayoutReturnsAllPresetsInCanonicalOrder() {
        val templates = starterTemplatesForNewLayout(BuiltinLayouts.ALL)
        assertEquals(8, templates.size)
        assertEquals(
            listOf("xbox", "dualsense", "switch", "gamecube", "media_mouse", "fps", "racing", "minimal"),
            templates.map { it.id },
        )
    }

    @Test
    fun selectedLayoutScrollIndexFindsActiveLayoutOrReturnsMinusOne() {
        val layouts = BuiltinLayouts.ALL
        assertEquals(0, selectedLayoutScrollIndex(layouts, "xbox"))
        assertEquals(4, selectedLayoutScrollIndex(layouts, "media_mouse"))
        assertEquals(7, selectedLayoutScrollIndex(layouts, "minimal"))
        assertEquals(-1, selectedLayoutScrollIndex(layouts, "missing_id"))
        assertEquals(-1, selectedLayoutScrollIndex(emptyList(), "xbox"))
    }
}
