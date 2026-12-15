package ir.navid.butterplayer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * The updater's readouts are interface text, so their digits and separators stay ASCII on every
 * device locale — the same reason the player's time readouts pin the interface locale.
 */
class UpdateReadoutsTest {

    @Test
    fun downloadSizeKeepsAsciiDigitsAndSeparatorsUnderAPersianDefaultLocale() {
        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa"))
            assertEquals("12.3 MB", formatDownloadSize(12_912_448))
            assertEquals("1.0 MB", formatDownloadSize(1_048_576))
            assertEquals("512 kB", formatDownloadSize(512 * 1024))
            assertEquals("0 kB", formatDownloadSize(0))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }

    @Test
    fun downloadSizeIsStableAcrossDefaultLocales() {
        val expected = formatDownloadSize(12_912_448)
        val previousDefault = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("fa"))
            Locale.setDefault(Locale.forLanguageTag("ar"))
            assertEquals(expected, formatDownloadSize(12_912_448))
        } finally {
            Locale.setDefault(previousDefault)
        }
    }
}
