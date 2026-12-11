package app.passbook.ask

import app.passbook.data.Account
import app.passbook.ui.CardView
import app.passbook.ui.cardViews
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * "What do I owe" is a question about cards. Asked of a bank account it has no figure for an answer: a bank balance is money the
 * owner has, and saying it as money owed is wrong whatever the amount. Typed, and through the full-context tool. One bank here has
 * both a savings account and a card, so its name alone fits two accounts. Invented banks and amounts; today is 15 December 2026.
 */
class OwedOnCardsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 15)
    private fun at(d: Int) = LocalDate.of(2026, 12, d).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()

    private val savings = Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, at(14), "alert email", null)
    private val juniperCard = Account(2, "Juniper Bank Card", "card", "7716", -9_120_50, at(13), "alert email", null)
    private val larch = Account(3, "Larch Card", "card", "8043", -41_870_50, at(14), "alert email", null)
    private val accounts = listOf(savings, juniperCard, larch)
    private val l = Ledger(emptyList(), accounts, today, zone)
    private val known = Rules.Known.of(l)

    private fun typed(text: String): Outcome = Executor.ask((Rules.parse(text, today, known) as Rules.Understood).query, l)
    private fun call(args: JSONObject): JSONObject = AgentTools.run("get_balance", args, l, known, AgentTools.State()).json
    private val notACard = "Juniper Bank Savings ··5512 is not a card. What is owed is only said for cards; ask for its balance instead."

    @Test fun aBankAccountsBalanceIsNeverSaidAsMoneyOwed() {
        // "How much do I owe on 5512" answered "Juniper Bank Savings ··5512: ₹84,300", under "what is owed".
        val o = typed("how much do I owe on 5512")
        assertTrue(o.toString(), o is Outcome.CantAnswer)
        assertEquals(notACard, (o as Outcome.CantAnswer).message)
        // By name too, when the name fits no card.
        val byName = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "juniper bank savings")), l)
        assertEquals(notACard, (byName as Outcome.CantAnswer).message)
        // Its balance, asked for as a balance, is still given.
        assertEquals(84_300_00L, typed("balance of 5512").paise)
    }

    @Test fun theToolGivesNoFigureForWhatABankAccountOwes() {
        val j = call(JSONObject().put("cards_owed", true).put("account", "5512"))
        assertFalse(j.toString(), j.optBoolean("ok"))
        assertEquals(notACard, j.getString("not_found"))
        assertFalse(j.toString(), j.has("figure") || j.toString().contains("84300") || j.toString().contains("84,300"))
        // Naming every bank account the same way finds no card either.
        val banks = call(JSONObject().put("cards_owed", true).put("account", "bank"))
        assertFalse(banks.optBoolean("ok"))
        assertEquals("No card matches “bank”. What is owed is only said for cards.", banks.getString("not_found"))
        // With a card named it is that card's debt, as before.
        assertEquals(41_870_50L, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true).put("account", "8043"))))
    }

    @Test fun aNameThatFitsABankAccountAndACardMeansTheCardWhenTheQuestionIsWhatIsOwed() {
        // "Juniper" fits the savings account and the card. What is owed can only be about the card, so nothing is asked back.
        for (text in listOf("how much do I owe on juniper card", "how much do I owe on juniper", "what do I owe on my juniper card")) {
            val o = typed(text)
            assertTrue("$text: $o", o is Outcome.Answered)
            assertEquals(text, 9_120_50L, o.paise)
            assertTrue(o.answered.sentence, o.answered.sentence.startsWith("You owe ₹9,120.50 on Juniper Bank Card ··7716"))
        }
        assertEquals(9_120_50L, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true).put("account", "juniper"))))
        // A balance question about that name is about either account, so it still asks which.
        assertTrue(Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "juniper")), l) is Outcome.Clarify)
    }

    @Test fun whatIsOwedOnMyCardsAndOnOneCardByItsLastDigits() {
        val page = cardViews(accounts, emptyList(), emptyList(), emptyList(), today, zone)
        // ₹9,121 and ₹41,871 as the rows read: the Cards page's total.
        assertEquals(50_992_00L, CardView.outstandingMinor(page))
        for (text in listOf("what do I owe on my cards", "how much do I owe on my cards", "What do I owe on my credit cards?"))
            assertEquals(text, CardView.outstandingMinor(page), typed(text).paise)
        // One card by its last digits is that card's row.
        for (text in listOf("how much do I owe on my card ending 8043", "what do I owe on the card ending in 8043", "how much do I owe on 8043")) {
            val a = typed(text).answered
            assertEquals(text, Figure.Money(41_870_50), a.figure)
            assertEquals(text, listOf("Larch Card ··8043" to 41_870_50L), a.items.map { it.label to it.minor })
        }
    }

    @Test fun moneyOwedToAPersonOrForAThingIsNotUnderstoodAsCardDebt() {
        for (text in listOf("how much do I owe Asha", "what do I owe Asha", "what do I owe on rent", "how much do I owe for rent this month"))
            assertEquals(text, Rules.NotUnderstood, Rules.parse(text, today, known))
    }
}
