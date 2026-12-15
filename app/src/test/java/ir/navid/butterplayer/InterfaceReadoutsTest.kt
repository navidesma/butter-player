package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The player and library readouts are interface text, so they keep ASCII digits and separators on
 * every device locale. A Persian default locale would otherwise hand `String.format` its own
 * digits — the JVM this suite runs on formats `fa` with U+06F0-block digits, so the assertions
 * below really do fail without the pinned interface locale.
 */
class InterfaceReadoutsTest {
    @Test
    fun formatTimeKeepsAsciiDigitsUnderAPersianDefaultLocale() {
        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa"))
            assertEquals("20:34", formatTime(1_234_000L))
            assertEquals("0:00", formatTime(0L))
            assertEquals("1:02:05", formatTime(3_725_000L))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun doubleTapFeedbackKeepsAsciiDigitsAndDecimalSeparatorUnderAPersianDefaultLocale() {
        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa"))
            assertEquals("+5.0 s · 1:05", doubleTapFeedbackLabel(amountMs = 5_000L, targetMs = 65_000L))
            assertEquals("-10.0 s · 0:20", doubleTapFeedbackLabel(amountMs = -10_000L, targetMs = 20_000L))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun formatTimeIsStableAcrossDefaultLocales() {
        val previousDefault = Locale.getDefault()
        try {
            val expected = formatTime(1_234_000L)
            Locale.setDefault(Locale.forLanguageTag("fa"))
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals(expected, formatTime(1_234_000L))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }
}
