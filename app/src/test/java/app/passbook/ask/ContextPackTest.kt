package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.TxnRow
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** What Gemini is told once per conversation: the owner's own names and the shape of their records, compact, and nothing it must not see. */
class ContextPackTest {
    private val ledger = AgentFixture.ledger()
    private val pack = ContextPack.build(ledger, "Asha")
    private fun list(key: String) = pack.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    @Test fun holdsWhatTheModelNeedsToKnowWhoAndWhatIsMeant() {
        assertEquals("2026-11-20", pack.getString("today"))
        assertEquals("Asha", pack.getString("owner"))
        val accounts = list("accounts")
        assertEquals(listOf("3141", "2718", "1618", "9999"), accounts.map { it.getString("last4") })
        assertFalse(accounts.first { it.getString("name") == "Side Wallet" }.getBoolean("counts_in_spending"))
        assertEquals(3, list("tags").first { it.getString("name") == "Office travel" }.getInt("payments"))
        val payees = list("top_payees_last_6_months")
        assertEquals("Lakeview Homes", payees.first().getString("name"))
        assertTrue(payees.any { it.getString("name") == "Arjun Sharma" })
        assertTrue(pack.getJSONObject("records").getString("first_day") <= "2026-03-28")
        assertTrue(pack.getJSONObject("categories").getJSONArray("built_in").toString().contains("Eating out"))
    }

    @Test fun theMonthsAreTheScreensOwnFigures() {
        val months = list("months")
        assertEquals(listOf("2026-11", "2026-10", "2026-09"), months.map { it.getString("month") })
        val nov = ((Executor.run(AskQuery(Intent.Total, Measure.Spending, Period.Month(java.time.YearMonth.of(2026, 11))), ledger) as Outcome.Answered).answer.figure as Figure.Money).minor
        assertEquals(BigDecimal(nov).movePointLeft(2).stripTrailingZeros(), BigDecimal(months[0].get("spending").toString()).stripTrailingZeros())
        assertEquals(BigDecimal(25000), BigDecimal(months[0].getJSONObject("spending_by_category").get("Rent").toString()))
    }

    @Test fun sameSpellingsTheOwnerJoinedAreSaidTogether() {
        val l = AgentFixture.ledger(aliases = listOf(setOf(Resolver.payeeKey(AgentFixture.arjunS)!!, Resolver.payeeKey(AgentFixture.arjunSharma)!!)))
        val p = ContextPack.build(l)
        val arjun = p.getJSONArray("top_payees_last_6_months").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.first { it.getString("name") == "Arjun Sharma" }
        assertEquals(JSONArray().put("Arjun S").toString(), arjun.getJSONArray("also_written_as").toString())
        assertTrue(p.getJSONArray("same_person").toString().contains("Arjun S"))
    }

    @Test fun fullAccountNumbersNeverLeaveEvenWhereTheBankWroteThem() {
        val full = Account(7, "Kaveri Savings 918020034563141", "bank", "918020034563141", 10_000_00, 0, "statement", null)
        val l = Ledger(AgentFixture.rows, AskFixture.accounts + full, AskFixture.today, AskFixture.zone, AgentFixture.tags, titles = emptyMap())
        val sent = AskPrivacy.redact(ContextPack.build(l)).toString()
        assertFalse(sent.contains("918020034563141"))
        assertFalse(sent.contains("20034563"))
        assertTrue(sent.contains("3141"))
    }

    @Test fun staysWithinItsSizeHoweverLargeTheRecords() {
        val many = (1..3000).map { i ->
            TxnRow(50_000L + i, AskFixture.at("2026-%02d-%02d".format(6 + i % 5, 1 + i % 27)), -(1000L + i * 37), "Payee number ${i % 900} with a fairly long shop name", app.passbook.data.Seed.categories.first { it.name == "Shopping" }.id, "Shopping", "expense",
                "Teal Bank Savings", "3141", true, "2026-%02d".format(6 + i % 5), "Payee number ${i % 900}", "cloud", "UPI", false)
        }
        val tags = many.associate { it.id to listOf("A rather long tag name number ${it.id % 400}") }
        val titles = many.associate { it.id to "What this payment was for, number ${it.id % 500}" }
        val l = Ledger(many, AskFixture.accounts, AskFixture.today, AskFixture.zone, tags, titles = titles, routines = (1..80).associate { "Routine called number $it" to setOf(50_001L) })
        val p = ContextPack.build(l)
        assertTrue("${p.toString().length} chars", p.toString().length <= ContextPack.MAX_CHARS)
        // Trimmed, not emptied: the biggest payees and the months are still there.
        assertTrue(p.getJSONArray("top_payees_last_6_months").length() >= 3)
        assertEquals(3, p.getJSONArray("months").length())
    }

    @Test fun anEmptyLedgerStillMakesAPack() {
        val p = ContextPack.build(Ledger(emptyList(), emptyList(), AskFixture.today, AskFixture.zone, titles = emptyMap()))
        assertEquals(JSONObject.NULL, p.getJSONObject("records").get("first_day"))
        assertEquals(0, p.getJSONArray("accounts").length())
    }
}
