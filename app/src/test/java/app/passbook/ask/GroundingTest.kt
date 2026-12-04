package app.passbook.ask

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every figure Gemini writes must be one the app worked out; formatting and honest rounding are free. Invented figures only. */
class GroundingTest {
    private val result = JSONObject().put("ok", true).put("said", "You spent ₹1,05,000 on Rent, November 2026.").put("figure", JSONObject().put("rupees", 105000))
        .put("count", 3).put("period", JSONObject().put("label", "November 2026").put("from", "2026-11-01").put("to", "2026-11-30"))
        .put("rows", JSONArray().put(JSONObject().put("id", 4123).put("when", "2026-11-08 21:00").put("rupees", -820.25)))
    private val facts = Grounding.facts(result)

    private fun ok(text: String) = assertEquals(text, emptyList<String>(), Grounding.ungrounded(text, facts))
    private fun bad(text: String, vararg said: String) = assertEquals(text, said.toList(), Grounding.ungrounded(text, facts))

    @Test fun theSameFigureInEveryUsualFormIsAccepted() {
        ok("You spent ₹1,05,000 on rent.")
        ok("You spent 105000 rupees on rent.")
        ok("Rent came to Rs. 105000.")
        ok("Rent was ₹1.05 lakh this month.")
        ok("Rent: 1.05L.")
        ok("Rent was 105k.")
        ok("Rent was INR 1,05,000.00 in 3 payments.")
        ok("Kiraya ₹1.05 lakh tha, 3 payments mein.")
        ok("The dinner was ₹820.25, or about ₹820.")
    }

    @Test fun aFigureNoToolGaveIsCaught() {
        bad("You spent ₹1,20,000 on rent.", "₹1,20,000")
        bad("Rent was ₹1.2 lakh.", "₹1.2 lakh")
        bad("That is 7 payments.", "7 payments")
        bad("Rent went up 14% from October.", "14%")
        bad("You paid ₹4,999 to them.", "₹4,999")
        // A figure followed by a comma is read like any other.
        bad("You spent ₹1,20,000, mostly on rent.", "₹1,20,000")
    }

    @Test fun roundingIsAllowedOnlyToThePrecisionWritten() {
        // 1.1 lakh is written to the nearest 0.1 lakh: ±5,000 holds 1,05,000.
        ok("Rent was about ₹1.1 lakh.")
        // Written to the rupee, it must be right to the rupee.
        bad("Rent was ₹1,04,000.", "₹1,04,000")
    }

    @Test fun datesMustBeWithinWhatWasWorkedOut() {
        ok("Your last dinner was on 8 November.")
        ok("Between 2026-11-01 and 2026-11-30 you paid rent.")
        ok("On Nov 8, 2026 you ate out.")
        bad("You paid on 3 December 2026.", "3 December 2026")
    }

    @Test fun timesYearsMonthNamesAndSmallWordsAreNotFigures() {
        ok("In November 2026, around 9:30 pm, your top 5 shops were the same as in FY 2025-26.")
        ok("Over the last 3 months nothing changed.")
        assertTrue(Grounding.claims("Hello! I can help with your money.").isEmpty())
    }

    @Test fun moneyAsAWholeLakhOrCroreReads() {
        val f = Grounding.facts(JSONObject().put("total", 250000).put("value", 12500000))
        assertEquals(emptyList<String>(), Grounding.ungrounded("₹2.5 lakh, then ₹1.25 crore and 1.25 Cr.", f))
        assertEquals(listOf("₹4 lakh"), Grounding.ungrounded("₹4 lakh", f))
    }

    // ---- only figures the app worked out, never digits that happen to be in a name, an id, an account number or a time ----

    /** A pack and two results as the app sends them: an account ending 4821, a payee whose name holds 499999, ids and times. */
    private val pack = JSONObject().put("today", "2026-11-20")
        .put("accounts", JSONArray().put(JSONObject().put("name", "Kaveri Savings").put("kind", "bank").put("last4", "4821").put("balance", 10000).put("as_of", "2026-11-19")))
        .put("top_payees_last_6_months", JSONArray().put(JSONObject().put("name", "Shop 499999").put("payments", 2).put("spent", 750)))
    private val balance = JSONObject().put("ok", true).put("said", "Kaveri Savings ••4821: ₹10,000, as of 19 Nov, 9:30 pm.").put("figure", JSONObject().put("rupees", 10000))
        .put("items", JSONArray().put(JSONObject().put("label", "Kaveri Savings ••4821").put("rupees", 10000).put("detail", "as of 19 Nov, 9:30 pm")))
    private val shop = JSONObject().put("ok", true).put("id", "r7").put("said", "You spent ₹750 at Shop 499999, all time.").put("figure", JSONObject().put("rupees", 750)).put("count", 2)
        .put("rows", JSONArray().put(JSONObject().put("id", 7123).put("when", "2026-11-08 21:45").put("payee", "Shop 499999").put("rupees", -500).put("account", "Kaveri Savings ••4821").put("title", "order 66120"))
            .put(JSONObject().put("id", 7124).put("when", "2026-11-09 10:15").put("payee", "Shop 499999").put("rupees", -250).put("account", "Kaveri Savings ••4821")))
    private val many = Grounding.facts(shop, Grounding.facts(balance, Grounding.facts(pack)))

    @Test fun anAccountsLastFourDigitsAreNotASumOfMoney() {
        assertEquals(listOf("₹4,821"), Grounding.ungrounded("You spent ₹4,821 from Kaveri Savings.", many))
        assertEquals(listOf("4821 rupees"), Grounding.ungrounded("That is 4821 rupees.", many))
        assertEquals(listOf("4821"), Grounding.ungrounded("You spent 4821 on rent.", many))
        // Written as the account's digits, they are the account's.
        assertEquals(emptyList<String>(), Grounding.ungrounded("Kaveri Savings (ending 4821) has ₹10,000; Kaveri Savings ••4821 is the only bank account.", many))
    }

    @Test fun digitsInsideAPayeesNameOrATitleAreNotASumOfMoney() {
        assertEquals(listOf("₹4,99,999"), Grounding.ungrounded("You spent ₹4,99,999 at that shop.", many))
        assertEquals(listOf("₹5 lakh"), Grounding.ungrounded("You spent about ₹5 lakh at that shop.", many))
        assertEquals(listOf("₹66,120"), Grounding.ungrounded("The order was ₹66,120.", many))
    }

    @Test fun idsTimesAndCountsAreNotSumsOfMoney() {
        // A row's id, the year and the hour in its time, and a count of payments are not money.
        assertEquals(listOf("₹7,123", "₹2,026", "₹2"), Grounding.ungrounded("₹7,123, then ₹2,026, then ₹2.", many))
        // Nor is a sum of money a count.
        assertEquals(listOf("750 payments"), Grounding.ungrounded("That is 750 payments.", many))
    }

    @Test fun theFiguresTheAppWorkedOutStillPass() {
        assertEquals(emptyList<String>(), Grounding.ungrounded("Kaveri Savings has ₹10,000 as of 19 November. You spent ₹750 at Shop 499999 in 2 payments: ₹500 on 8 Nov and ₹250 on 9 Nov.", many))
        assertEquals(emptyList<String>(), Grounding.ungrounded("About ₹10k is in Kaveri Savings.", many))
    }
}
