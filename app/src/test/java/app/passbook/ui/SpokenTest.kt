package app.passbook.ui

import app.passbook.data.MoneyTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.LocalDate

/**
 * How what is drawn is said aloud: a figure as an amount, a masked number as "ending" and its digits, a negative as "minus", and a
 * chart as a sentence built from its own figures. Every name and number here is made up.
 */
class SpokenTest {
    @Test fun `an amount is said in rupees, with minus for money out`() {
        assertEquals("4,29,809 rupees", Spoken.amount(42_980_900))
        assertEquals("minus 250 rupees", Spoken.amount(-25_000))
        assertEquals("4,800 rupees and 50 paise", Spoken.amount(480_050, paise = true))
        assertEquals("0 rupees", Spoken.amount(0))
    }

    @Test fun `plus is said only for money in on a figure drawn with its sign`() {
        assertEquals("plus 4,801 rupees", Spoken.amount(480_050, sign = true))
        assertEquals("plus 4,800 rupees and 50 paise", Spoken.amount(480_050, paise = true, sign = true))
        assertEquals("minus 250 rupees", Spoken.amount(-25_000, sign = true))
        assertEquals("0 rupees", Spoken.amount(0, sign = true))
    }

    @Test fun `a figure hidden on screen is never said`() {
        assertEquals("Hidden", Spoken.amount(42_980_900, hidden = true))
        assertEquals("Hidden", Spoken.amount(-25_000, paise = true, sign = true, hidden = true))
    }

    @Test fun `a line with a figure, a masked number and a dot between facts is said in words`() {
        assertEquals("minus 250 rupees, Kaveri ending 4821", Spoken.text("−₹250 · Kaveri ··4821"))
        assertEquals("3 payments, 1,240 rupees", Spoken.text("3 payments · ₹1,240"))
        assertEquals("Rent, 25,000 rupees a month", Spoken.text("Rent · ₹25,000 a month"))
        assertEquals("plus 500 rupees", Spoken.text("+₹500"))
        assertEquals("4,29,809 rupees", Spoken.text("₹4,29,809"))
    }

    @Test fun `paise are said only when there are some, and a price with more decimals is read as written`() {
        assertEquals("1,234 rupees and 50 paise", Spoken.text("₹1,234.50"))
        assertEquals("1,234 rupees", Spoken.text("₹1,234.00"))
        assertEquals("12.5 units, NAV 81.2345 rupees, 4 Dec", Spoken.text("12.5 units · NAV ₹81.2345 · 4 Dec"))
    }

    @Test fun `a shortened figure says thousand, lakh or crore`() {
        assertEquals("59 thousand rupees", Spoken.text("₹59K"))
        assertEquals("1.4 lakh rupees", Spoken.text("₹1.4L"))
        assertEquals("2.3 crore rupees", Spoken.text("₹2.3Cr"))
    }

    @Test fun `a masked number is said as ending and its last four, never as dots`() {
        assertEquals("ending 4821", Spoken.text("··4821"))
        assertEquals("ending 4821", Spoken.text("•••• 4821"))
        assertEquals("Card ending 7716", Spoken.text("Card ··7716"))
        assertEquals("ending 4821", Masked.spoken("XX4821"))
        assertEquals("ending 7716", Masked.spoken("**** **** 7716"))
        assertEquals("", Masked.spoken(""))
    }

    @Test fun `an arrow becomes up or down, and a minus sign becomes the word`() {
        assertEquals("up 1,234 rupees (5.2%)", Spoken.text("▲ +₹1,234 (5.2%)"))
        assertEquals("down 980 rupees (2.1%)", Spoken.text("▼ −₹980 (2.1%)"))
        assertEquals("minus 5.2%", Spoken.text("−5.2%"))
    }

    @Test fun `a dash standing where a figure would be is said as not known`() {
        assertEquals("Not known", Spoken.text("—"))
        assertEquals("Not known", Spoken.text(" — "))
    }

    @Test fun `a line with nothing to say differently comes back as it was`() {
        val plain = "Corner Depot, paid on 4 Dec"
        assertSame(plain, Spoken.text(plain))
        assertEquals("12.3%", Spoken.text("12.3%  ·  "))
    }

    @Test fun `a ring of shares is told in one sentence from the figures it is drawn from`() {
        val slices = listOf("Groceries" to 600_000L, "Travel" to 300_000L)
        assertEquals("Chart of shares. In all, 9,000 rupees. Groceries, 6,000 rupees, 67 percent; Travel, 3,000 rupees, 33 percent.", DonutMath.spoken(slices, null, "In all"))
        assertEquals("Chart of shares. Travel chosen, 3,000 rupees, 33 percent of 9,000 rupees. Groceries, 6,000 rupees, 67 percent; Travel, 3,000 rupees, 33 percent.", DonutMath.spoken(slices, 1, "In all"))
        assertEquals("Chart of shares. In all, 0 rupees.", DonutMath.spoken(emptyList(), null, "In all"))
    }

    @Test fun `a line chart is told by where it starts and ends, and its lowest and highest in between`() {
        fun at(day: String) = TrendPoint(LocalDate.parse(day.substringBefore(' ')).atTime(12, 0).atZone(MoneyTime.zone).toInstant().toEpochMilli(), day.substringAfter(' ').toLong() * 100)
        val today = LocalDate.of(2026, 12, 10)
        assertEquals("Balance from 12 Sep to 10 Dec: 1,10,000 rupees at the start, 1,24,000 rupees at the end; lowest 98,000 rupees on 3 Oct, highest 1,31,000 rupees on 20 Nov.",
            Spoken.trend("Balance", listOf(at("2026-09-12 110000"), at("2026-10-03 98000"), at("2026-11-20 131000"), at("2026-12-10 124000")), today))
        // A line that only climbs has nothing between its ends worth saying.
        assertEquals("Amount invested from 12 Sep to 3 Oct: 0 rupees at the start, 50,000 rupees at the end.", Spoken.trend("Amount invested", listOf(at("2026-09-12 0"), at("2026-10-03 50000")), today))
        // A day in another year is said with its year.
        assertEquals("Amount owed from 28 Dec 2025 to 4 Jan: 12,000 rupees at the start, 9,500 rupees at the end; highest 15,000 rupees on 31 Dec 2025.",
            Spoken.trend("Amount owed", listOf(at("2025-12-28 12000"), at("2025-12-31 15000"), at("2026-01-04 9500")), today))
        assertEquals("Balance on 10 Dec: 1,24,000 rupees.", Spoken.trend("Balance", listOf(at("2026-12-10 124000")), today))
        assertEquals("Balance: nothing to show yet.", Spoken.trend("Balance", emptyList(), today))
    }

    @Test fun `the bars of past statements are told oldest first`() {
        assertEquals("Totals of the last 3 statements, oldest first: 9,800 rupees, 12,400 rupees, 14,000 rupees.", statementBarsSpoken(listOf(980_000, 1_240_000, 1_400_000)))
        assertEquals("The last statement's total: 9,800 rupees.", statementBarsSpoken(listOf(980_000)))
        assertEquals("No statement totals yet", statementBarsSpoken(emptyList()))
    }
}
