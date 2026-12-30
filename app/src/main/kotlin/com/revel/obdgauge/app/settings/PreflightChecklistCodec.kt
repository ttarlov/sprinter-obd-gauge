package com.revel.obdgauge.app.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

// OBD-91: [AppSettings.preflightChecklistItems] encoding, split out of SettingsCodec.kt — same
// "the format lives next to what it encodes" precedent `GaugeRenderCodec.kt` already set (see that
// file's own KDoc), and for the same per-file function-count reason.
//
// Unlike every other id:field entry this codebase encodes (gauge order, render styles — both
// fixed catalog ids), a preflight item's `text` is free-typed by the user and could itself contain
// this codec's own delimiters. Rather than a full escaping scheme for a handful of short labels,
// [sanitizePreflightItemText] strips them at the point of entry (`SettingsViewModel.addPreflight
// ChecklistItem`) — the same "worst case is a silent, harmless degrade, never a crash" discipline
// the rest of this file's siblings follow, just applied at write time instead of decode time here.

private const val ENTRY_SEPARATOR = ";"
private const val FIELD_SEPARATOR = ":"

// internal (not private): SettingsCodec.kt's encodeAppSettings writes these two keys directly —
// see this file's own KDoc on why the keys/decode step live here but the write step doesn't (the
// small "write a preference" line isn't what's pushing either file over a detekt threshold).
//
// OBD-91: default-true-on-missing, same shape as SettingsCodec.kt's KEY_SHOW_CONNECTION_STATUS
// (not KEY_IMMERSIVE_MODE's default-false) — see AppSettings.preflightChecklistEnabled's own KDoc
// for why this feature defaults ON.
internal val KEY_PREFLIGHT_ENABLED = booleanPreferencesKey("preflight_checklist_enabled")
internal val KEY_PREFLIGHT_ITEMS = stringPreferencesKey("preflight_checklist_items")

/** "id:text;id:text" — id first, then everything else on the line is the label (see the colon note above). */
internal fun encodePreflightItems(items: List<PreflightItem>): String =
    items.joinToString(ENTRY_SEPARATOR) { (id, text) -> "$id$FIELD_SEPARATOR$text" }

internal fun decodePreflightItems(raw: String): List<PreflightItem> =
    raw
        .split(ENTRY_SEPARATOR)
        .filter { it.isNotBlank() }
        .mapNotNull { entry ->
            val separatorIndex = entry.indexOf(FIELD_SEPARATOR)
            if (separatorIndex < 0) return@mapNotNull null
            val id = entry.substring(0, separatorIndex)
            val text = entry.substring(separatorIndex + 1)
            if (id.isBlank() || text.isBlank()) return@mapNotNull null
            PreflightItem(id, text)
        }

/**
 * Strips this codec's own delimiters (and trims) out of a user-typed item label before it's ever
 * added to [AppSettings.preflightChecklistItems] — see this file's own header comment. A label
 * that goes fully blank after stripping/trimming is the caller's problem (`SettingsViewModel`
 * treats it as "nothing to add"), not this function's.
 */
internal fun sanitizePreflightItemText(text: String): String =
    text.replace(ENTRY_SEPARATOR, " ").replace(FIELD_SEPARATOR, " ").trim()

/**
 * [AppSettings.preflightChecklistEnabled]/[AppSettings.preflightChecklistItems], decoded in their
 * own step and called from [decodeAppSettings]'s own `.let` chain — split out for the same
 * `decodeAppSettings`-stays-under-`CyclomaticComplexMethod` reason `applyOdometerAnchor` is split
 * out in `SettingsCodec.kt`, and living in THIS file (not that one) so it doesn't also push that
 * file over detekt's per-file `TooManyFunctions` bar. A PRESENT-but-empty items string is NOT
 * re-defaulted: the user deliberately removing every item is a valid, persisted state (the
 * overlay just renders nothing to check off — see `PreflightChecklistOverlay`), unlike
 * `decodeGaugeOrder`'s own `ifEmpty` fallback (that one exists for catalog-drift self-healing, not
 * a legitimate all-removed user state).
 */
internal fun applyPreflightChecklist(
    settings: AppSettings,
    preferences: Preferences,
    defaults: AppSettings,
): AppSettings =
    settings.copy(
        preflightChecklistEnabled = preferences[KEY_PREFLIGHT_ENABLED] ?: defaults.preflightChecklistEnabled,
        preflightChecklistItems =
            preferences[KEY_PREFLIGHT_ITEMS]?.let(::decodePreflightItems) ?: defaults.preflightChecklistItems,
    )
