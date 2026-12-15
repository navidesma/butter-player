package ir.navid.butterplayer

import java.util.Locale

/**
 * The app ships one English, left-to-right interface and keeps it on every device locale: a
 * Persian or Arabic device locale must not mirror the layout or rewrite the player and library
 * readouts in its digits.
 *
 * Use this for interface text and formatting only. User content — filenames, subtitle cues,
 * embedded track labels, system display names — keeps its own script and bidirectional shaping,
 * so Persian text still renders Persian. Passing this locale to [String.format] pins the digits
 * and separators regardless of [Locale.getDefault]; the activity wraps its base context with it
 * to pin layout direction for the whole view hierarchy.
 */
internal val InterfaceLocale: Locale = Locale.US
