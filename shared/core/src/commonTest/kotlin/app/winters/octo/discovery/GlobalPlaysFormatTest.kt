package app.winters.octo.discovery

import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalPlaysFormatTest {
    @Test
    fun emptyForNullAndNonPositive() {
        assertEquals("", formatGlobalPlays(null))
        assertEquals("", formatGlobalPlays(0L))
        assertEquals("", formatGlobalPlays(-100L))
    }

    @Test
    fun exactBelowOneThousand() {
        assertEquals("1", formatGlobalPlays(1L))
        assertEquals("842", formatGlobalPlays(842L))
        assertEquals("999", formatGlobalPlays(999L))
    }

    @Test
    fun thousandsFormattingAndBoundaries() {
        assertEquals("1K", formatGlobalPlays(1_000L))
        assertEquals("1.2K", formatGlobalPlays(1_200L))
        assertEquals("2K", formatGlobalPlays(2_000L))
        assertEquals("9.9K", formatGlobalPlays(9_949L))
        assertEquals("10K", formatGlobalPlays(9_950L))
        assertEquals("10K", formatGlobalPlays(10_000L))
        assertEquals("363K", formatGlobalPlays(363_000L))
        assertEquals("999K", formatGlobalPlays(999_499L))
        assertEquals("1M", formatGlobalPlays(999_500L))
    }

    @Test
    fun millionsAndBillionsFormattingAndBoundaries() {
        assertEquals("1M", formatGlobalPlays(1_000_000L))
        assertEquals("2M", formatGlobalPlays(2_000_000L))
        assertEquals("8.1M", formatGlobalPlays(8_100_000L))
        assertEquals("10M", formatGlobalPlays(9_950_000L))
        assertEquals("151M", formatGlobalPlays(151_000_000L))
        assertEquals("999M", formatGlobalPlays(999_499_999L))
        assertEquals("1B", formatGlobalPlays(999_500_000L))
        assertEquals("1B", formatGlobalPlays(1_000_000_000L))
        assertEquals("2B", formatGlobalPlays(2_000_000_000L))
        assertEquals("2.4B", formatGlobalPlays(2_400_000_000L))
        assertEquals("12.4B", formatGlobalPlays(12_400_000_000L))
    }
}
