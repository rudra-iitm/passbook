package app.passbook.gmail

import app.passbook.ai.Categories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CategoriserTest {
    private fun item(raw: String?, category: String?, outgoing: Boolean = true, by: String = "cloud", locked: Boolean = false) = Categoriser.Item(raw, raw, outgoing, category, by, locked)
    private fun decide(vararg items: Categoriser.Item, guesses: Map<String, String?> = emptyMap()) = Categoriser.decide(items.toList(), guesses, Categories.outgoing, Categories.incoming)

    @Test fun oneKeyForTheSamePayeeHoweverItIsWritten() {
        assertEquals("cafe aroma", PayeeKey.of("Cafe Aroma"))
        assertEquals("cafe aroma", PayeeKey.of("CAFE AROMA PVT LTD"))
        assertEquals("cafe aroma", PayeeKey.of("PAYU*CAFE AROMA 44710092"))
        assertEquals("cafe aroma", PayeeKey.of("cafe.aroma@okbank"))
        assertEquals("asha rao", PayeeKey.of("Mrs ASHA  RAO"))
        assertNull(PayeeKey.of(null))
        assertNull(PayeeKey.of("-"))
    }

    @Test fun aNameMadeOnlyOfBoilerplateIsKeptWhole() {
        assertEquals("pos 123456", PayeeKey.of("POS 123456"))
    }

    @Test fun aCutOffBankStringJoinsItsOneLongerForm() {
        val m = PayeeKey.merge(setOf("northwind technolog", "northwind technologies", "northwind", "asha", "asha rao"))
        assertEquals("northwind technologies", m["northwind technolog"])
        assertEquals("northwind", m["northwind"])            // a whole word shorter is another name, not a cut
        assertEquals("asha", m["asha"])                      // too short to be sure
    }

    @Test fun aCutOffStringWithTwoPossibleEndingsIsLeftAlone() {
        val m = PayeeKey.merge(setOf("northwind techno", "northwind technologies", "northwind technopark"))
        assertEquals("northwind techno", m["northwind techno"])
    }

    @Test fun aPayeeGetsOneCategoryWhenItsReadingsMostlyAgree() {
        val d = decide(item("Corner Depot", "Groceries"), item("CORNER DEPOT", "Groceries"), item("Corner Depot", "Shopping"), item("Corner Depot", null))
        assertEquals(listOf("Groceries", "Groceries", "Groceries", "Groceries"), d.map { it.category })
        assertEquals(listOf("cloud", "cloud", "payee", "payee"), d.map { it.source })
        assertTrue(d.none { it.unsettled })
        assertEquals(setOf("Corner Depot"), d.map { it.payee }.toSet())
    }

    @Test fun anEvenSplitIsKeptTogetherButMarkedUnsettled() {
        val d = decide(item("Corner Depot", "Groceries"), item("Corner Depot", "Shopping"))
        assertEquals(1, d.map { it.category }.toSet().size)
        assertTrue(d.all { it.unsettled })
    }

    @Test fun theJudgeSettlesWhatTheReadersCouldNot() {
        val d = decide(item("Corner Depot", "Groceries"), item("Corner Depot", "Shopping"), guesses = mapOf("out|corner depot" to "Shopping"))
        assertEquals(listOf("Shopping", "Shopping"), d.map { it.category })
        assertEquals(listOf("judge", "judge"), d.map { it.source })
        assertFalse(d.any { it.unsettled })
    }

    @Test fun aJudgeThatCouldNotSayChangesNothing() {
        val d = decide(item("Vikram Nair", null), guesses = mapOf("out|vikram nair" to null))
        assertNull(d.single().category)
    }

    @Test fun aKnownMerchantOutranksWhatAReaderSaid() {
        val d = decide(item("Swiggy", "Groceries"), item("SWIGGY", "Groceries"), item("Swiggy", "Shopping"))
        assertEquals(setOf("Eating out"), d.map { it.category }.toSet())
        assertEquals(setOf("merchant"), d.map { it.source }.toSet())
    }

    @Test fun moneyBackFromAKnownShopIsARefund() {
        assertEquals("Refund", decide(item("Myntra", null, outgoing = false)).single().category)
        assertNull(decide(item("Zerodha", null, outgoing = false)).single().category)   // proceeds, not a refund
    }

    @Test fun aTellingWordPlacesAPayeeNoReaderPlaced() {
        assertEquals("Health", decide(item("Sunrise Medicals", null)).single().category)
        assertEquals("name", decide(item("Sunrise Medicals", null)).single().source)
        assertEquals("Eating out", decide(item("GREEN LEAF RESTAURANT", null)).single().category)
        assertEquals("Salary", decide(item("Northwind Payroll", null, outgoing = false)).single().category)
    }

    @Test fun aTellingWordOverridesAPersonReadingButNotAFirmOne() {
        // "Family and friends" is what a reader says of any unknown name; a pharmacy is not a friend.
        assertEquals("Health", decide(item("Sunrise Medicals", Categoriser.PEOPLE), item("Sunrise Medicals", Categoriser.PEOPLE)).first().category)
        // A reader that saw the email and said something specific is believed over one word of the name.
        assertEquals("Transport", decide(item("City Cabs Store", "Transport")).single().category)
    }

    @Test fun noReaderMayCallSomeoneFamily() {
        // Only the owner knows who is family; a reading that says so means only "a person".
        val d = decide(item("Vikram Nair", Categoriser.FRIENDS), item("Vikram Nair", Categoriser.FRIENDS), item("Leela Bose", Categoriser.FRIENDS), item(null, Categoriser.FRIENDS))
        assertEquals(setOf(Categoriser.PEOPLE), d.map { it.category }.toSet())
        assertEquals(setOf("cloud"), d.map { it.source }.toSet())
    }

    @Test fun theOwnersOwnChoiceOfFamilyIsKept() {
        assertEquals(Categoriser.FRIENDS, decide(item("Vikram Nair", Categoriser.FRIENDS, by = "you", locked = true)).single().category)
    }

    @Test fun wordsMatchWholeWordsOnly() {
        assertNull(decide(item("Barbara Martin", null)).single().category)      // not "bar", not "mart"
        assertNull(decide(item("Gastón Teague", null)).single().category)       // not "gas", not "tea"
    }

    @Test fun whatTheMoneySettledIsNeverChanged() {
        val d = decide(item("Corner Depot", "Own transfer", by = "transfer", locked = true), item("Corner Depot", "Groceries"), item("Corner Depot", "Groceries"))
        assertEquals("Own transfer", d[0].category); assertEquals("transfer", d[0].source)
        assertEquals("Groceries", d[1].category)
    }

    @Test fun directionsAreDecidedApart() {
        val d = decide(item("Corner Depot", "Groceries"), item("Corner Depot", "Groceries"), item("Corner Depot", "Refund", outgoing = false))
        assertEquals(listOf("Groceries", "Groceries", "Refund"), d.map { it.category })
    }

    @Test fun aPaymentWithNoPayeeKeepsItsOwnReading() {
        val d = decide(item(null, "Bills"), item(null, null))
        assertEquals("Bills", d[0].category); assertFalse(d[0].unsettled)
        assertNull(d[1].category); assertTrue(d[1].unsettled)
    }

    @Test fun aCategoryFromTheWrongDirectionIsNotAVote() {
        assertNull(decide(item("Corner Depot", "Salary")).single().category)
    }

    private fun move(key: Int, payee: String?, rupees: Long, day: Int, free: Boolean = true) = Reconcile.Move(key, payee, rupees * 100, LocalDate.of(2026, 3, day), free)

    @Test fun moneyBackPairsWithTheLatestEarlierPaymentOfTheSameAmount() {
        val r = Reconcile.refunds(listOf(move(1, "corner depot", -500, 2), move(2, "corner depot", -500, 9), move(3, "corner depot", 500, 12), move(4, "other shop", 500, 12)))
        assertEquals(mapOf(3 to 2), r)
    }

    @Test fun eachPaymentIsRefundedOnce() {
        val r = Reconcile.refunds(listOf(move(1, "corner depot", -500, 2), move(2, "corner depot", 500, 5), move(3, "corner depot", 500, 6)))
        assertEquals(mapOf(2 to 1), r)
    }

    @Test fun noRefundBeforeThePaymentOrForSettledMoney() {
        assertTrue(Reconcile.refunds(listOf(move(1, "corner depot", 500, 2), move(2, "corner depot", -500, 9))).isEmpty())
        assertTrue(Reconcile.refunds(listOf(move(1, "asha rao", -500, 2, free = false), move(2, "asha rao", 500, 9))).isEmpty())
        assertTrue(Reconcile.refunds(listOf(move(1, null, -500, 2), move(2, null, 500, 9))).isEmpty())
    }

    @Test fun lessComingBackThanWasPaidIsAPartRefund() {
        val moves = listOf(move(1, "corner depot", -900, 2), move(2, "corner depot", 300, 6), move(3, "corner depot", 400, 8), move(4, "corner depot", 400, 9))
        // 300 and 400 fit inside the 900 paid; a further 400 would come to more than was paid.
        assertEquals(mapOf(2 to 1, 3 to 1), Reconcile.partRefunds(moves, emptyMap()))
    }

    @Test fun aPaymentAlreadyRefundedInFullIsNotPartRefundedToo() {
        val moves = listOf(move(1, "corner depot", -500, 2), move(2, "corner depot", 500, 4), move(3, "corner depot", 100, 5))
        val exact = Reconcile.refunds(moves)
        assertEquals(mapOf(2 to 1), exact)
        assertTrue(Reconcile.partRefunds(moves, exact).isEmpty())
    }

    private fun raw(key: Int, rupees: Long, day: Int, text: String, named: Boolean = false, account: Long = 1) = Reconcile.Raw(key, account, rupees * 100, LocalDate.of(2026, 3, day), named, text, true)

    @Test fun aNamelessCreditThatSaysReversalUndoesTheSamePayment() {
        val r = Reconcile.reversals(listOf(raw(1, -250, 3, "UPI payment", named = true), raw(2, 250, 4, "UPI reversal credited back")))
        assertEquals(mapOf(2 to 1), r)
    }

    @Test fun aCreditIsNotAReversalWithoutSayingSoOrOnAnotherAccountOrTooLate() {
        assertTrue(Reconcile.reversals(listOf(raw(1, -250, 3, "UPI payment", named = true), raw(2, 250, 4, "Credit received"))).isEmpty())
        assertTrue(Reconcile.reversals(listOf(raw(1, -250, 3, "UPI payment", named = true), raw(2, 250, 4, "Reversal", account = 2))).isEmpty())
        assertTrue(Reconcile.reversals(listOf(raw(1, -250, 3, "UPI payment", named = true), raw(2, 250, 12, "Reversal"))).isEmpty())
        assertTrue(Reconcile.reversals(listOf(raw(1, -250, 3, "UPI payment", named = true), raw(2, 250, 4, "Refund from shop", named = true))).isEmpty())
    }

    @Test fun aChainKnownByNameIsPlaced() {
        assertEquals("Bills", decide(item("BESCOM", null)).single().category)
        assertEquals("Groceries", decide(item("Reliance Fresh Indiranagar", "Shopping")).single().category)
        assertEquals("Travel", decide(item("IRCTC WEB", null)).single().category)
    }

    @Test fun aShortChainNameIsNotAPersonsFirstName() {
        assertNull(decide(item("Ola Fernandes", null)).single().category)
        assertEquals("Transport", decide(item("OLA", null)).single().category)
        assertEquals("Transport", decide(item("Ola Cabs", null)).single().category)
    }

    @Test fun aShortChainNameOnItsOwnCanBeAskedNotToCount() {
        // Money paid to "Dhan" is most likely the broker. Money from "Dhan" may as well be a person, so the caller can ask for more than the bare word.
        assertEquals("Investment", Categoriser.fromChains("dhan", true))
        assertNull(Categoriser.fromChains("dhan", true, alone = false))
        assertEquals("Investment", Categoriser.fromChains("dhan money", true, alone = false))
        // A longer name, or one of several words, is nobody's first name.
        assertEquals("Investment", Categoriser.fromChains("kuvera", true, alone = false))
        assertEquals("Investment", Categoriser.fromChains("hdfc securities", true, alone = false))
    }

    @Test fun whatTheOwnerSaidCoversEverySpellingAndBeatsEverything() {
        val d = Categoriser.decide(listOf(item("Swiggy", "Eating out"), item("SWIGGY PVT LTD", null)), emptyMap(), Categories.outgoing, Categories.incoming, owner = mapOf("out|swiggy" to "Family and friends"))
        assertEquals(setOf("Family and friends"), d.map { it.category }.toSet())
        assertEquals(setOf("you"), d.map { it.source }.toSet())
    }

    private fun day(n: Int) = LocalDate.of(2026, 3, n)

    @Test fun aPaymentForExactlyAStatementsTotalIsThatBillBeingPaid() {
        val bills = listOf(Reconcile.Bill("march", 416_600, day(13)))
        val paid = listOf(Reconcile.Paid(1, 416_600, day(10)), Reconcile.Paid(2, 416_600, day(17)), Reconcile.Paid(3, 416_600, day(20)), Reconcile.Paid(4, 416_500, day(18)))
        assertEquals(mapOf(2 to "march"), Reconcile.billPayments(bills, paid))   // not the one before it closed, not a near miss, and only once
    }

    @Test fun aSmallTotalOrALatePaymentIsNotMatched() {
        assertTrue(Reconcile.billPayments(listOf(Reconcile.Bill("tiny", 5_000, day(1))), listOf(Reconcile.Paid(1, 5_000, day(3)))).isEmpty())
        assertTrue(Reconcile.billPayments(listOf(Reconcile.Bill("old", 416_600, LocalDate.of(2026, 1, 1))), listOf(Reconcile.Paid(1, 416_600, day(20)))).isEmpty())
    }

    @Test fun twoBillsOfTheSameTotalTakeTwoPayments() {
        val bills = listOf(Reconcile.Bill("a", 250_000, day(1)), Reconcile.Bill("b", 250_000, day(2)))
        val paid = listOf(Reconcile.Paid(1, 250_000, day(5)), Reconcile.Paid(2, 250_000, day(9)))
        assertEquals(mapOf(1 to "a", 2 to "b"), Reconcile.billPayments(bills, paid))
    }

    @Test fun theBanksWordingSaysWhenAPaymentIsAStandingOne() {
        assertTrue(Reconcile.isStanding("UPI/P2M/816540332596/Stream Co/BANK/MandateE//P2V/"))
        assertTrue(Reconcile.isStanding("AutoPay debit for your subscription")); assertTrue(Reconcile.isStanding("NACH debit ICCL"))
        assertFalse(Reconcile.isStanding("UPI/P2M/627242721996/Corner Depot/UPI/BANK")); assertFalse(Reconcile.isStanding(null))
    }

    @Test fun aNameCutOffAtEightLettersJoinsItsLongerForm() {
        assertEquals("stream play", PayeeKey.merge(setOf("stream pl", "stream play"))["stream pl"])
    }

    @Test fun theJudgeIsNotBelievedAboutLargePaymentsOrStructuralCategories() {
        val big = Categoriser.Item("Harbour Homes", "Harbour Homes", true, null, "cloud", amountMinor = -7_500_000)
        assertNull(Categoriser.decide(listOf(big), mapOf("out|harbour homes" to "Shopping"), Categories.outgoing, Categories.incoming).single().category)
        val small = Categoriser.Item("Harbour Homes", "Harbour Homes", true, null, "cloud", amountMinor = -45_000)
        assertEquals("Shopping", Categoriser.decide(listOf(small), mapOf("out|harbour homes" to "Shopping"), Categories.outgoing, Categories.incoming).single().category)
        assertNull(Categoriser.decide(listOf(small), mapOf("out|harbour homes" to "Fees and charges"), Categories.outgoing, Categories.incoming).single().category)
    }

    @Test fun aShortNameTakesTheCategoryOfItsOneFullerForm() {
        val d = decide(item("Harbour", null), item("Harbour Renting Private Limited", "Rent"), item("Harbour Renting Private Limited", "Rent"))
        assertEquals(listOf("Rent", "Rent", "Rent"), d.map { it.category }); assertEquals("payee", d[0].source)
    }

    @Test fun aShortNameWithTwoFullerFormsOrItsOwnCategoryIsLeftAlone() {
        assertNull(decide(item("Harbour", null), item("Harbour Renting", "Rent"), item("Harbour Cafe", "Eating out"))[0].category)
        assertEquals("Shopping", decide(item("Harbour", "Shopping"), item("Harbour Renting", "Rent"))[0].category)
    }
}
