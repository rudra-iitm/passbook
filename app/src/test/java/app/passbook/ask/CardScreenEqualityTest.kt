package app.passbook.ask

import app.passbook.data.Account
import app.passbook.data.MoneyTime
import app.passbook.data.RawRecord
import app.passbook.gmail.Ingest
import app.passbook.prices.Valuation
import app.passbook.statements.CardFacts
import app.passbook.statements.StatementDoc
import app.passbook.ui.CardView
import app.passbook.ui.Dates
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
import java.time.LocalTime

/**
 * What is owed on cards is one figure wherever it is said: the Cards page's "Total outstanding" and each card's row, Home's "On
 * cards" tile, Home's cards widget, net worth, and Ask, however the question is put ("what do I owe on my cards", "the balance on my
 * cards", one card by name or last digits). The ledger has two cards that owe (each with paise), one in credit after a refund, one
 * whose balance no alert or statement has given yet, and a bank account. Invented names and amounts; today is 15 December 2026.
 *
 * The pages draw rupees. A page's total beside its rows is those rows added up as they are drawn ([Rounded.total]), and Ask's
 * total is that same figure, never the rows added to the paisa: here ₹41,871 + ₹12,310 = ₹54,181 on the Cards page and in Ask,
 * where the paise added up come to ₹54,180, a figure no screen shows. One card asked about on its own is its figure exactly.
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
        assertEquals("the pager's first figure", shown, CardView.summary(cards).first().second)
        assertEquals(shown, n.tiles().single { it.first == "On cards" }.second)
        assertEquals(shown, cardsOwedMinor(b.accounts().filter { it.kind == "card" }))

        val asked = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l).answered
        // Ask's figure is the Cards page's total. The paise added up come to ₹54,180; said by Ask, that was a rupee from the page
        // the answer sits beside. A card in credit takes nothing off.
        assertEquals(shown, (asked.figure as Figure.Money).minor)
        assertEquals(54_180_00L, n.owedMinor)
        assertEquals("You owe ₹54,181 on your cards.", asked.sentence)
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
        // The figure is Home's headline, and the line for cards is Home's "On cards" tile: the Cards page's total, taken off.
        assertEquals(n.totalShownMinor, (worth.figure as Figure.Money).minor)
        assertEquals(-shown, worth.items.single { it.label == "On cards" }.minor)
        assertEquals(held.heldMinor, worth.items.single { it.label == "Held for you on cards" }.minor)
        assertEquals(n.shown.heldOnCardsMinor, worth.items.single { it.label == "Held for you on cards" }.minor)
        assertEquals("the lines add up to the figure", n.totalShownMinor, worth.items.sumOf { it.minor ?: 0L })
        assertTrue(worth.sentence, worth.sentence.contains("plus ${Executor.rs(held.heldMinor!!)} held for you on cards, less ${Executor.rs(shown)} on cards."))
        // Full context: the tool and the context pack carry the same figure.
        assertEquals(shown, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true))))
        assertEquals(shown, paiseOf(ContextPack.build(l).getJSONObject("net_worth").get("cards_owed")))
        assertEquals(held.heldMinor, paiseOf(ContextPack.build(l).getJSONObject("net_worth").get("held_on_cards")))
    }

    /** "The balance on my cards" is a question about what is owed: a card in credit must not cancel another card's debt. */
    @Test fun theBalanceOnMyCardsIsWhatIsOwedOnThem() = runBlocking {
        seed(larch, osprey, finch, wren)
        val l = ledger(); val cards = page()
        val owed = CardView.outstandingMinor(cards)
        val typed = (Rules.parse("what is the balance on my cards", today, Rules.Known.of(l)) as Rules.Understood).query
        assertEquals(AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "card")), typed)
        for (words in listOf("card", "cards", "credit cards")) {
            val a = balanceOf(l, words).answered
            assertEquals(words, Figure.Money(owed), a.figure)
            assertEquals(words, cards.map { Resolver.label(it.account) to it.owedMinor }, a.items.map { it.label to it.minor })
            assertEquals(words, CardView.outstandingMinor(cards), Rounded.total(a.items.mapNotNull { it.minor }))
        }
        assertEquals(owed, figureOf(tool(l, "get_balance", JSONObject().put("account", "cards"))))
        // So is "what do I owe on my cards", typed, which the rules did not read at all.
        val what = Rules.parse("what do I owe on my cards", today, Rules.Known.of(l))
        assertEquals(Rules.Understood(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed)), what)
        assertEquals(owed, Executor.ask((what as Rules.Understood).query, l).paise)
        // "How much do I owe on my cards", typed, is the same figure.
        val owe = (Rules.parse("how much do I owe on my cards", today, Rules.Known.of(l)) as Rules.Understood).query
        assertEquals(owed, Executor.ask(owe, l).paise)
    }

    /**
     * Three cards whose balances each end in half a rupee: ₹41,870.50, ₹12,309.50 and ₹3,000.50. Their rows read ₹41,871, ₹12,310 and
     * ₹3,001, so the Cards page's total is ₹57,182. The paise added up are ₹57,180.50, which read on its own is ₹57,181: three
     * figures for one debt. Ask says the page's.
     */
    @Test fun threeCardsEndingInHalfARupeeAreOneTotalOnTheCardsPageAndInAsk() = runBlocking {
        seed(larch, osprey, Account(6, "Pipit Card", "card", "3305", -3_000_50, b.at(dec(11)), "alert email", null))
        val l = ledger(); val cards = page(); val n = netWorth()
        val shown = CardView.outstandingMinor(cards)
        assertEquals(57_182_00L, shown)
        assertEquals(57_180_50L, n.owedMinor)
        val asked = Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l).answered
        assertEquals(shown, (asked.figure as Figure.Money).minor)
        assertEquals("You owe ₹57,182 on your cards.", asked.sentence)
        // The same figure however it is asked, in net worth's line for cards, through the tool and in the context pack.
        assertEquals(shown, balanceOf(l, "cards").paise)
        assertEquals(shown, Executor.ask((Rules.parse("how much do I owe on my cards", today, Rules.Known.of(l)) as Rules.Understood).query, l).paise)
        assertEquals(-shown, Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.NetWorth), l).answered.items.single { it.label == "On cards" }.minor)
        assertEquals(shown, figureOf(tool(l, "get_balance", JSONObject().put("cards_owed", true))))
        assertEquals(shown, paiseOf(ContextPack.build(l).getJSONObject("net_worth").get("cards_owed")))
        // Card by card the rows are the page's rows, and as drawn they add up to the figure.
        assertEquals(cards.map { Resolver.label(it.account) to it.owedMinor }, asked.items.map { it.label to it.minor })
        assertEquals(shown, Rounded.total(asked.items.mapNotNull { it.minor }))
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
        // "My card ending 8043", which the rules did not read: that card's row.
        val ending = Rules.parse("how much do I owe on my card ending 8043", today, Rules.Known.of(l))
        assertEquals(Rules.Understood(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed, filters = Filters(account = "8043"))), ending)
        assertEquals(larchRow.owedMinor, Executor.ask((ending as Rules.Understood).query, l).paise)
        // A bank account asked about is still its balance, as the Accounts page has it.
        val bank = b.accounts().single { it.kind == "bank" }
        assertEquals(Figure.Money(bank.balanceMinor!!), balanceOf(l, "5512").answered.figure)
        // Asked what is owed on it, there is no answer with a figure: its balance is money the owner has, never money owed.
        val notACard = balanceOf(l, "5512", BalanceOf.CardOwed)
        assertEquals(Outcome.CantAnswer::class, notACard::class)
        assertEquals("Juniper Bank Savings ··5512 is not a card. What is owed is only said for cards; ask for its balance instead.", (notACard as Outcome.CantAnswer).message)
    }

    /** With no card's balance known, Home shows a dash for "On cards" and no figure on its cards widget: Ask says it is not known, never ₹0. */
    @Test fun whenNoCardsBalanceIsKnownAskSaysSoAsHomeDoes() = runBlocking {
        seed(wren)
        val l = ledger(); val n = netWorth()
        assertNull(n.tiles().single { it.first == "On cards" }.second)
        assertNull(cardsOwedMinor(b.accounts().filter { it.kind == "card" }))
        // The Cards page's "Total outstanding" is not known either: its pager draws "Not known yet" for a figure that is null, never ₹0.
        assertNull(CardView.outstandingShownMinor(page()))
        assertEquals("Total outstanding" to null, CardView.summary(page()).first())
        for (q in listOf(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), AskQuery(Intent.Balance, balance = BalanceOf.Account, filters = Filters(account = "cards")))) {
            val a = Executor.ask(q, l).answered
            assertEquals(Figure.Words("Not known yet"), a.figure)
            assertEquals(listOf(Resolver.label(wren) to null), a.items.map { it.label to it.minor })
        }
    }

    /**
     * The figure on a card's own page and Ask's answer about that card are one figure, dated to one day: the account's own date,
     * which the ledger sets to the newest payment the figure counts (app.passbook.ui.CardFigureLedgerDateTest runs the build itself).
     * The statement to 30 November says ₹23,110 is due; ₹531 was spent on 1 December and the balance counts it, so the build dates
     * the account to that payment. Neither place adds a day of its own: a row the balance does not hold moves nothing.
     */
    @Test fun oneCardsFigureIsDatedToOneDayOnItsPageAndInAsk() = runBlocking {
        val nov30 = LocalDate.of(2026, 11, 30)
        val malabar = Account(2, "Malabar Card", "card", "7716", -23_641_00, b.at(dec(1), LocalTime.of(14, 5)), "statement plus 1 alert since", null)
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(dec(14)), "alert email", null), malabar)
        b.add(2, LocalDate.of(2026, 11, 12), -900_00, "Brindle Books", shopping, mode = "CARD")
        b.add(2, dec(1), -531_00, "Corner Depot", shopping, LocalTime.of(14, 5), mode = "CARD")
        val doc = StatementDoc("d1", "e1", "cards@malabar.example", "Statement", "", 0L, null, StatementDoc.READ, accountKind = "card", last4 = "7716")
        val facts = CardFacts("Malabar Card", 23_110_00, 1_200_00, LocalDate.of(2026, 11, 1), nov30, dec(20), nov30, 150_000_00, null)
        suspend fun card() = cardViews(b.accounts(), b.dao.allTxns().first(), listOf(doc), b.dao.paidInto().first(), today, MoneyTime.zone) { facts }.single()

        val v = card()
        // Due and unbilled add up to what is outstanding: the figure the pager, Home's tile and net worth use.
        assertEquals(23_641_00L, v.owedMinor)
        assertEquals(v.owedMinor, v.remainingDueMinor + v.unbilledMinor)
        assertEquals(v.owedMinor, CardView.summary(listOf(v)).first().second)
        assertEquals(v.owedMinor, netWorth().tiles().single { it.first == "On cards" }.second)
        assertEquals("Outstanding · as of 1 Dec", v.heroLabel)
        val a = balanceOf(ledger(), "7716", BalanceOf.CardOwed).answered
        assertEquals(Figure.Money(v.owedMinor!!), a.figure)
        assertEquals("You owe ₹23,641 on ${Resolver.label(malabar)}, as of ${Dates.shortDateTime(v.owedAsOf!!)}.", a.sentence)
        assertTrue(a.sentence, a.sentence.contains("as of 1 Dec, 2:05 pm"))

        // A bill paid from the bank on 5 December, which the ledger gave to this card: the balance takes it off and is dated to it. The
        // ledger build does both, so the account is rewritten here as the build would leave it.
        val paid = b.add(1, dec(5), -10_000_00, "Malabar Card ··7716", cardBill, LocalTime.of(8, 40), mode = "NEFT")
        b.dao.insertRecords(listOf(RawRecord(txnId = paid, kind = Ingest.PAID_INTO, origin = "Malabar Card|7716", receivedAt = b.at(dec(5)), locator = null, rawText = "Paid into Malabar Card 7716")))
        b.db.openHelper.writableDatabase.execSQL("UPDATE Account SET balanceMinor = -1364100, balanceAsOf = ${b.at(dec(5), LocalTime.of(8, 40))} WHERE id = 2")
        val after = card()
        assertEquals(13_641_00L, after.owedMinor)
        assertEquals(after.owedMinor, after.remainingDueMinor + after.unbilledMinor)
        assertEquals("Outstanding · as of 5 Dec", after.heroLabel)
        val then = balanceOf(ledger(), "7716", BalanceOf.CardOwed).answered
        assertEquals("You owe ₹13,641 on ${Resolver.label(malabar)}, as of ${Dates.shortDateTime(after.owedAsOf!!)}.", then.sentence)
        assertTrue(then.sentence, then.sentence.contains("as of 5 Dec, 8:40 am"))

        // A ₹2,000 purchase the owner typed in on 8 December changes no balance (the build lays such a row over the ledger after the
        // balances are worked out): the figure is the same, and so is its day, in both places.
        b.add(2, dec(8), -2_000_00, "Tamarind Stores", shopping, mode = "CARD")
        val same = card()
        assertEquals(13_641_00L, same.owedMinor); assertEquals("Outstanding · as of 5 Dec", same.heroLabel)
        assertEquals(then.sentence, balanceOf(ledger(), "7716", BalanceOf.CardOwed).answered.sentence)
    }

    /** With no card at all, Home's "On cards" is ₹0 and so is Ask's answer. */
    @Test fun withNoCardNothingIsOwedAnywhere() = runBlocking {
        b.open(Account(1, "Juniper Bank Savings", "bank", "5512", 84_300_00, b.at(dec(14)), "alert email", null))
        val l = ledger(); val n = netWorth()
        assertEquals(0L, n.tiles().single { it.first == "On cards" }.second)
        assertEquals(0L, Executor.ask(AskQuery(Intent.Balance, balance = BalanceOf.CardOwed), l).paise)
    }
}
