package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.prices.Valuation
import app.passbook.ui.CardView
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import app.passbook.ui.Rounded
import app.passbook.ui.cardViews
import app.passbook.ui.cardsOwedMinor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * What is owed on cards is one figure wherever it is said: the Cards page's "Total outstanding" and each card's row, Home's "On
 * cards" tile, Home's cards widget, net worth, and Ask, however the question is put ("what do I owe on my cards", "the balance on my
 * cards", one card by name or last digits). The ledger has two cards that owe (each with paise), one in credit after a refund, one
 * whose balance no alert or statement has given yet, and a bank account. Invented names and amounts; today is 15 December 2026.
 *
 * The pages draw rupees and Ask says paise. A page's total beside its rows is those rows added up as they are drawn
 * ([Rounded.total]); Ask's is the same rows to the paisa. So each card's figure is checked exactly, and the page's total is checked
 * to be Ask's cards, each rounded as its row shows it: here ₹41,871 + ₹12,310 = ₹54,181 on the pages, ₹54,180 in all to the paisa.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CardScreenEqualityTest {
    private lateinit var b: ScreenBook
    private val today = LocalDate.of(2026, 12, 15)
    private val shopping = 5L; private val cardBill = 10L

    @Before fun open() { b = ScreenBook() }
    @After fun close() { b.close() }

    private fun dec(d: Int) = LocalDate.of(2026, 12, d)

    private suspend fun seed(vararg cards: Account) {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(dec(14)), "alert email", null), *cards)
        b.add(cards.first().id, dec(3), -2_499_00, "Brindle Books", shopping, mode = "CARD")
        b.add(1, dec(10), -5_000_00, "Card bill", cardBill, mode = "NEFT")
    }

    private val larch get() = Account(2, "Larch Card", "card", "8043", -41_870_50, b.at(dec(14)), "alert email", null)
    private val osprey get() = Account(3, "Osprey Card", "card", "2296", -12_309_50, b.at(dec(12)), "statement", null)
    private val finch get() = Account(4, "Finch Card", "card", "6610", 1_500_00, b.at(dec(9)), "alert email", null)
    private val wren get() = Account(5, "Wren Card", "card", "4417", null, null, null, null)

    /** The Cards page's cards, built as the page builds them. */
    private suspend fun page(): List<CardView> = cardViews(b.accounts(), b.dao.allTxns().first(), emptyList(), b.dao.paidInto().first(), today, MoneyTime.zone)
    private suspend fun netWorth(): NetWorth = NetWorth.of(b.accounts(), InvestedValue.of(Valuation.portfolio(b.dao.fundBuys().first(), b.db.priceDao().prices().first(), today)), "purchases read from email", emptyList())
    private suspend fun ledger() = Ledger(b.rows(), b.accounts(), today, netWorth = netWorth(), titles = emptyMap())
    private fun balanceOf(l: Ledger, account: String, of: BalanceOf = BalanceOf.Account) = Executor.ask(AskQuery(Intent.Balance, balance = of, filters = Filters(account = account)), l)

    @Test fun owedOnCardsIsTheCardsPagesAndHomesFigure() = runBlocking {
        seed(larch, osprey, finch, wren)
        val l = ledger(); val cards = page(); val n = netWorth()
        // The screens agree with each other: the Cards page, Home's tile and Home's widget draw one figure.
        val shown = CardView.outstandingMinor(cards)
        assertEquals(54_181_00L, shown)
        assertEquals(shown, n.tiles().single { it.first == "On cards" }.second)
        assertEquals(shown, cardsOwedMinor(b.accounts().filter { it.kind == "card" }))

        val asked = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l).answered
        // To the paisa it is net worth's own figure, the sum of what each card owes: a card in credit takes nothing off.
        assertEquals(54_180_00L, (asked.figure as Figure.Money).minor)
        assertEquals(n.owedMinor, (asked.figure as Figure.Money).minor)
        assertEquals(cards.sumOf { it.owedMinor ?: 0L }, (asked.figure as Figure.Money).minor)
        // Card by card it is the Cards page's rows, and those rows as they are drawn add up to the page's total.
        assertEquals(cards.map { Resolver.label(it.account) to it.owedMinor }, asked.items.map { it.label to it.minor })
        assertEquals(shown, Rounded.total(asked.items.mapNotNull { it.minor }))
        // The card in credit is said to hold money for the owner, as its row does; the one with no balance is said to be not known.
        val held = cards.single { it.heldMinor != null }
        assertEquals("${Executor.rs(held.heldMinor!!)} held for you", asked.items.single { it.label == Resolver.label(held.account) }.detail)
        assertEquals("Not known", asked.items.single { it.minor == null }.detail)
        assertEquals("1 card has no known balance and is left out.", asked.note)
        // Net worth takes the same figure off, and counts what the card in credit holds with what the owner has.
        val worth = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), l).answered
        assertEquals(n.totalMinor, (worth.figure as Figure.Money).minor)
        assertEquals(-n.owedMinor, worth.items.single { it.label == "On cards" }.minor)
        assertEquals(held.heldMinor, worth.items.single { it.label == "Held for you on cards" }.minor)
        // Full context: the tool and the context pack carry the same figure.
        assertEquals(n.owedMinor, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true))))
        assertEquals(n.owedMinor, paiseOf(ContextPack.build(l).getJSONObject("net_worth").get("cards_owed")))
    }

    /** "The balance on my cards" is a question about what is owed: a card in credit must not cancel another card's debt. */
    @Test fun theBalanceOnMyCardsIsWhatIsOwedOnThem() = runBlocking {
        seed(larch, osprey, finch, wren)
        val l = ledger(); val cards = page()
        val owed = cards.sumOf { it.owedMinor ?: 0L }
        val typed = (Rules.parse("what is the balance on my cards", today, Rules.Known.of(l)) as Rules.Understood).query
        assertEquals(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "card")), typed)
        for (words in listOf("card", "cards", "credit cards")) {
            val a = balanceOf(l, words).answered
            assertEquals(words, Figure.Money(owed), a.figure)
            assertEquals(words, cards.map { Resolver.label(it.account) to it.owedMinor }, a.items.map { it.label to it.minor })
            assertEquals(words, CardView.outstandingMinor(cards), Rounded.total(a.items.mapNotNull { it.minor }))
        }
        assertEquals(owed, figureOf(tool(l, "get_balance", JSONObject().put("account", "cards"))))
        // "How much do I owe on my cards", typed, is the same figure.
        val owe = (Rules.parse("how much do I owe on my cards", today, Rules.Known.of(l)) as Rules.Understood).query
        assertEquals(owed, Executor.ask(owe, l).paise)
    }

    /** One card asked about is that card's row on the Cards page: what it owes, or what it holds when it is in credit. */
    @Test fun oneCardAskedAboutIsItsRowOnTheCardsPage() = runBlocking {
        seed(larch, osprey, finch, wren)
        val l = ledger(); val cards = page()
        for (v in cards) {
            val label = Resolver.label(v.account); val digits = v.account.masked
            for (of in listOf(BalanceOf.Account, BalanceOf.CardOwed)) {
                val a = balanceOf(l, digits, of).answered
                val what = "$label, asked as ${of.key}"
                when {
                    // No balance known: said so, never ₹0.
                    v.owedMinor == null -> assertEquals(what, Figure.Words("Not known yet"), a.figure)
                    // In credit: its row shows what it holds in place of an amount owed. Asked what is owed, the answer is nothing.
                    v.heldMinor != null -> {
                        assertEquals(what, Figure.Money(if (of == BalanceOf.CardOwed) 0L else v.heldMinor!!), a.figure)
                        assertTrue(a.sentence, a.sentence.contains("${Executor.rs(v.heldMinor!!)} for you") && a.sentence.contains("othing is owed"))
                    }
                    else -> {
                        assertEquals(what, Figure.Money(v.owedMinor!!), a.figure)
                        assertTrue(a.sentence, a.sentence.startsWith("You owe ${Executor.rs(v.owedMinor!!)} on $label"))
                    }
                }
                assertEquals(what, listOf(label to v.owedMinor), a.items.map { it.label to it.minor })
            }
        }
        // By name, typed and through the tool.
        val larchRow = cards.single { it.account.id == 2L }
        val typed = (Rules.parse("how much do I owe on my larch card", today, Rules.Known.of(l)) as Rules.Understood).query
        assertEquals(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "larch")), typed)
        assertEquals(larchRow.owedMinor, Executor.ask(typed, l).paise)
        assertEquals(larchRow.owedMinor, figureOf(tool(l, "get_balance", JSONObject().put("account", "Larch"))))
        // A tool call that asks what cards owe and names one card is about that card, not all of them.
        assertEquals(larchRow.owedMinor, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true).put("account", "8043"))))
        // A bank account asked about is still its balance, as the Accounts page has it.
        val bank = b.accounts().single { it.kind == "bank" }
        assertEquals(Figure.Money(bank.balanceMinor!!), balanceOf(l, "5512").answered.figure)
    }

    /** With no card's balance known, Home shows a dash for "On cards" and no figure on its cards widget: Ask says it is not known, never ₹0. */
    @Test fun whenNoCardsBalanceIsKnownAskSaysSoAsHomeDoes() = runBlocking {
        seed(wren)
        val l = ledger(); val n = netWorth()
        assertNull(n.tiles().single { it.first == "On cards" }.second)
        assertNull(cardsOwedMinor(b.accounts().filter { it.kind == "card" }))
        for (q in listOf(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "cards")))) {
            val a = Executor.ask(q, l).answered
            assertEquals(Figure.Words("Not known yet"), a.figure)
            assertEquals(listOf(Resolver.label(wren) to null), a.items.map { it.label to it.minor })
        }
    }

    /** With no card at all, Home's "On cards" is ₹0 and so is Ask's answer. */
    @Test fun withNoCardNothingIsOwedAnywhere() = runBlocking {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(dec(14)), "alert email", null))
        val l = ledger(); val n = netWorth()
        assertEquals(0L, n.tiles().single { it.first == "On cards" }.second)
        assertEquals(0L, Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l).paise)
    }
}
