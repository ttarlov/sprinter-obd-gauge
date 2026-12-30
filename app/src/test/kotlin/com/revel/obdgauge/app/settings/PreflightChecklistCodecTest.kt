package com.revel.obdgauge.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure round-trip tests for [encodePreflightItems]/[decodePreflightItems]/
 * [sanitizePreflightItemText] — no DataStore/Preferences involved (that layer is
 * `SettingsCodecTest`'s job; see its own OBD-91 cases for default-seed/default-on-missing/
 * deliberately-emptied coverage).
 */
class PreflightChecklistCodecTest {
    @Test
    fun `empty list round-trips to empty list`() {
        assertEquals(emptyList<PreflightItem>(), decodePreflightItems(encodePreflightItems(emptyList())))
    }

    @Test
    fun `the three seed defaults round-trip in order`() {
        assertEquals(DEFAULT_PREFLIGHT_ITEMS, decodePreflightItems(encodePreflightItems(DEFAULT_PREFLIGHT_ITEMS)))
    }

    @Test
    fun `a user-added item round-trips`() {
        val items = DEFAULT_PREFLIGHT_ITEMS + PreflightItem("abc-123", "Check tie-downs")

        assertEquals(items, decodePreflightItems(encodePreflightItems(items)))
    }

    @Test
    fun `decode drops a malformed entry (no colon) without throwing`() {
        val decoded = decodePreflightItems("check-cabinets:Check Cabinets;garbage-no-separator;custom-1:Check fan")

        assertEquals(
            listOf(PreflightItem("check-cabinets", "Check Cabinets"), PreflightItem("custom-1", "Check fan")),
            decoded,
        )
    }

    @Test
    fun `decode drops an entry with a blank id or blank text`() {
        val decoded = decodePreflightItems(":Check Cabinets;custom-1:;custom-2:Check fan")

        assertEquals(listOf(PreflightItem("custom-2", "Check fan")), decoded)
    }

    @Test
    fun `sanitize strips this codec's own delimiters and trims`() {
        assertEquals("Check fan  spare tank", sanitizePreflightItemText("  Check fan; spare:tank  "))
    }

    @Test
    fun `sanitize on an all-delimiter string leaves nothing to add`() {
        assertEquals("", sanitizePreflightItemText(" ;: ; : "))
    }

    @Test
    fun `a sanitized item with a colon-bearing original label still round-trips through the codec`() {
        // Guards against the id:text codec breaking on a label that itself contained ":" before
        // sanitization — sanitization always runs before an item is ever added (SettingsViewModel.
        // addPreflightChecklistItem), so a persisted item's text is guaranteed delimiter-free.
        val sanitized = sanitizePreflightItemText("Check tank: levels")
        val items = listOf(PreflightItem("custom-1", sanitized))

        assertEquals(items, decodePreflightItems(encodePreflightItems(items)))
    }
}
