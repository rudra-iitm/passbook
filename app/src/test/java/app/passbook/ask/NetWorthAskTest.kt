package app.passbook.ask

import app.passbook.data.Account
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import app.passbook.ui.NetWorthShown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Asked for net worth, Ask says the figure Home and the net worth page draw, made of the parts they draw, so the answer can be set
 * beside either screen and read the same to the rupee. Where a screen shows no figure (funds held and none valued, no balance
 * known), Ask gives none either: never ₹0. Invented accounts and amounts.
 */
class NetWorthAskTest {
    private val today = LocalDate.of(2026, 12, 10)
    private val bank = Account(1, "Kaveri Bank Savings", "bank", "4410", 100_50, 0, "statement", null)
    private val card = Account(2, "Malabar Card", "card", "7716", -50_49, 0, "statement", null)
    private val worth = AskQuery(Intent.Balance, balance = BalanceOf.NetWorth)

    private fun ledger(accounts: List<Account>, n: NetWorth) = Ledger(emptyList(), accounts, today, netWorth = n, titles = emptyMap())
    private fun of(accounts: List<Account>, invested: InvestedValue) = NetWorth.of(accounts, invested, "purchases read from email", emptyList())
    private fun Ledger.asked() = (Executor.run(worth, this) as Outcome.Answered).answer

    @Test fun theFigureIsHomesHeadlineAndItsPartsAddUpToIt() {
        // ₹100.50 in bank, ₹200.50 invested, ₹50.49 on a card. Home draws 101, 201 and 50, so its headline is 252. The exact ₹250.51
        // reads 251 as a whole figure: a rupee away from the screen it is meant to repeat.
        val accounts = listOf(bank, card)
        val n = of(accounts, InvestedValue(200_50, 0, 0))
        assertEquals(252_00L, n.totalShownMinor)
        val l = ledger(accounts, n); val a = l.asked()
        assertEquals("the net worth page's headline", n.totalShownMinor, (a.figure as Figure.Money).minor)
        assertEquals("the lines under it", n.shown.lines(), a.items.map { it.label to it.minor })
        assertEquals("they add up to it", n.totalShownMinor, a.items.sumOf { it.minor!! })
        assertEquals("Your net worth is ₹252: ₹101 in bank, plus ₹201 invested, less ₹50 on cards.", a.sentence)
        // The tiles under the answer are Home's three tiles.
        val split = Present.chart(a, l) as AskChart.Split
        assertEquals(n.tiles(), split.parts.map { it.label to kotlin.math.abs(it.minor) })
        // Full context is handed the same figures.
        val pack = ContextPack.build(l).getJSONObject("net_worth")
        assertEquals(listOf(101L, 201L, 50L, 252L), listOf("bank", "invested", "cards_owed", "total").map { pack.getLong(it) })
    }

    @Test fun withSeveralAccountsAndFundsEveryPartIsTheTileHomeDraws() {
        // Two bank accounts (₹100.50, ₹300.50), three funds (₹200.50, ₹400.50, ₹150.50) and ₹50.49 on a card. To the paisa that is
        // ₹1,102.01. Home's tiles read ₹402, ₹753 and ₹50, and its headline is those added up: ₹1,105.
        val accounts = listOf(bank, Account(3, "Kaveri Bank Salary", "bank", "9027", 300_50, 0, "statement", null), card)
        val n = of(accounts, InvestedValue(751_50, 0, 0, listOf(200_50, 400_50, 150_50)))
        assertEquals(1_102_01L, n.totalMinor); assertEquals(1_105_00L, n.totalShownMinor)
        assertEquals(listOf(402_00L, 753_00L, 50_00L), n.tiles().map { it.second })
        val l = ledger(accounts, n); val a = l.asked()
        assertEquals(n.totalShownMinor, (a.figure as Figure.Money).minor)
        assertEquals("Your net worth is ₹1,105: ₹402 in bank, plus ₹753 invested, less ₹50 on cards.", a.sentence)
        assertEquals(n.shown.lines(), a.items.map { it.label to it.minor })
        assertEquals(n.tiles(), (Present.chart(a, l) as AskChart.Split).parts.map { it.label to kotlin.math.abs(it.minor) })
        // Full context's tool is the same answer, and its pack the same parts.
        assertEquals(1105L, AgentTools.run("get_net_worth", org.json.JSONObject(), l, Rules.Known.of(l), AgentTools.State()).json.getJSONObject("figure").getLong("rupees"))
        val pack = ContextPack.build(l).getJSONObject("net_worth")
        assertEquals(listOf(402L, 753L, 50L, 1105L), listOf("bank", "invested", "cards_owed", "total").map { pack.getLong(it) })
    }

    @Test fun aCardInCreditWithNothingElseOwedIsStillNamed() {
        // ₹1,000 in bank and a card holding ₹250 after a refund. The net worth page lists "Held for you on cards"; so does the answer.
        // Nothing is invested and nothing is owed, so the sentence names neither: "plus ₹0 invested" and "less ₹0 on cards" name
        // parts that are not there.
        val accounts = listOf(bank.copy(balanceMinor = 1_000_00), card.copy(balanceMinor = 250_00))
        val n = of(accounts, InvestedValue(0, 0, 0))
        val a = ledger(accounts, n).asked()
        assertEquals(1_250_00L, (a.figure as Figure.Money).minor)
        assertEquals("Your net worth is ₹1,250: ₹1,000 in bank, plus ₹250 held for you on cards.", a.sentence)
        assertFalse(a.sentence, a.sentence.contains("₹0"))
        // The lines under it are still the net worth page's lines, every one of them.
        assertEquals(n.shown.lines(), a.items.map { it.label to it.minor })
    }

    /** A part that comes to nothing is left out of the sentence, whichever part it is; with nothing at all, only the figure is said. */
    @Test fun aPartThatComesToNothingIsNotNamedInTheSentence() {
        fun said(bankMinor: Long, cardMinor: Long, investedMinor: Long): String {
            val accounts = listOf(bank.copy(balanceMinor = bankMinor), card.copy(balanceMinor = cardMinor))
            return ledger(accounts, of(accounts, InvestedValue(investedMinor, 0, 0))).asked().sentence
        }
        assertEquals("Your net worth is ₹84,300: ₹84,300 in bank.", said(84_300_00, 0, 0))
        assertEquals("Your net worth is ₹90,300: ₹84,300 in bank, plus ₹6,000 invested.", said(84_300_00, 0, 6_000_00))
        assertEquals("Your net worth is ₹6,000: ₹6,000 invested.", said(0, 0, 6_000_00))
        assertEquals("Your net worth is ₹5,950: ₹6,000 invested, less ₹50 on cards.", said(0, -50_00, 6_000_00))
        assertEquals("Your net worth is −₹50: ₹50 owed on cards.", said(0, -50_00, 0))
        assertEquals("Your net worth is ₹0.", said(0, 0, 0))
        // A part is nothing when the figure the pages draw for it is ₹0: 40 paise in bank reads ₹0 on Home, and is not named.
        assertEquals("Your net worth is ₹6,000: ₹6,000 invested.", said(40, 0, 6_000_00))
    }

    @Test fun fundsHeldAndNoneValuedAreNotValuedYetNeverNothingInvested() {
        val accounts = listOf(bank, card)
        // Two funds bought, and no price for either: the Investments page shows no figure and Home's tile is a dash.
        val n = of(accounts, InvestedValue(0, 0, 2, emptyList()))
        assertNull(n.investedFigureMinor)
        val l = ledger(accounts, n); val a = l.asked()
        assertEquals(n.totalShownMinor, (a.figure as Figure.Money).minor)
        assertEquals("Your net worth is ₹51: ₹101 in bank, less ₹50 on cards. Your investments are not valued yet, so they are not in it.", a.sentence)
        assertFalse(a.sentence, a.sentence.contains("₹0"))
        val invested = a.items.single { it.label == NetWorthShown.INVESTED }
        assertNull("no figure, as on Home", invested.minor)
        assertEquals("Not valued yet, so not counted", invested.detail)
        // No tile says ₹0 for it either.
        val split = Present.chart(a, l) as AskChart.Split
        assertEquals(listOf(NetWorthShown.IN_BANK, NetWorthShown.ON_CARDS), split.parts.map { it.label })
        val pack = ContextPack.build(l).getJSONObject("net_worth")
        assertTrue(pack.isNull("invested")); assertEquals(2, pack.getInt("investments_not_valued")); assertEquals(51L, pack.getLong("total"))
        // Nothing held at all is a true ₹0: the line under the answer says it, and the sentence does not name a part that is not there.
        val none = of(accounts, InvestedValue(0, 0, 0))
        val nothing = ledger(accounts, none).asked()
        assertEquals("Your net worth is ₹51: ₹101 in bank, less ₹50 on cards.", nothing.sentence)
        assertEquals(0L, nothing.items.single { it.label == NetWorthShown.INVESTED }.minor)
    }

    @Test fun whatACardHoldsForTheOwnerIsSaidSoThePartsStillAddUp() {
        // A second card is ₹300 in credit after a refund: it is in the headline, so it is a line of the answer.
        val accounts = listOf(bank, card, Account(3, "Nilgiri Card", "card", "2209", 300_00, 0, "statement", null))
        val n = of(accounts, InvestedValue(200_50, 0, 0))
        val l = ledger(accounts, n); val a = l.asked()
        assertEquals(552_00L, (a.figure as Figure.Money).minor)
        assertEquals(n.totalShownMinor, (a.figure as Figure.Money).minor)
        assertEquals(n.shown.lines(), a.items.map { it.label to it.minor })
        assertEquals("Your net worth is ₹552: ₹101 in bank, plus ₹201 invested, plus ₹300 held for you on cards, less ₹50 on cards.", a.sentence)
        val split = Present.chart(a, l) as AskChart.Split
        assertEquals(n.totalShownMinor, split.parts.sumOf { it.minor })
        assertEquals(300L, ContextPack.build(l).getJSONObject("net_worth").getLong("held_on_cards"))
    }

    @Test fun withNoBalanceKnownThereIsNoFigureAsOnHome() {
        val accounts = listOf(bank.copy(balanceMinor = null), card.copy(balanceMinor = null))
        val n = of(accounts, InvestedValue(0, 0, 0))
        assertTrue(n.balanceUnknown)
        val l = ledger(accounts, n); val a = l.asked()
        assertEquals(Figure.Words(NetWorth.UNKNOWN_TITLE), a.figure)
        assertEquals("Your net worth is not known yet: no account has a known balance.", a.sentence)
        assertNull(Present.chart(a, l))
        assertTrue(ContextPack.build(l).getJSONObject("net_worth").isNull("total"))
    }

    @Test fun aBankWithNoKnownBalanceIsLeftOutAndSaid() {
        // The card's debt is known and the bank's balance is not: the figure is the debt alone, and the answer says what is missing.
        val accounts = listOf(bank.copy(balanceMinor = null), card)
        val n = of(accounts, InvestedValue(0, 0, 0))
        val a = ledger(accounts, n).asked()
        assertEquals(n.totalShownMinor, (a.figure as Figure.Money).minor)
        assertEquals("Your net worth is −₹50: ₹50 owed on cards.", a.sentence)
        assertNull(a.items.single { it.label == NetWorthShown.IN_BANK }.minor)
        assertTrue(a.note!!.contains("1 account has no known balance"))
    }
}
