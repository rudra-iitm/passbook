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
        val f = Grounding.facts(JSONObject().put("a", 250000).put("b", 12500000))
        assertEquals(emptyList<String>(), Grounding.ungrounded("₹2.5 lakh, then ₹1.25 crore and 1.25 Cr.", f))
        assertEquals(listOf("₹4 lakh"), Grounding.ungrounded("₹4 lakh", f))
    }
}
