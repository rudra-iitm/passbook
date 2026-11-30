package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReconcileTest {
    private val owners = Reconcile.ownerNames((List(6) { "INR 40.00 was debited. Dear Asha Meera Rao, Here is the summary" } + List(9) { "Dear Customer, your statement" } + listOf("Dear Vikram Nair, hello")).asSequence())

    @Test fun ownerIsWhoTheBanksGreetOften() {
        assertEquals(setOf(setOf("asha", "meera", "rao")), owners)
    }

    @Test fun recognisesTheOwnersNameButNotANearMiss() {
        assertTrue(Reconcile.isOwner("ASHA MEERA RAO", owners))
        assertTrue(Reconcile.isOwner("Mr Asha Meera Rao", owners))
        assertTrue(Reconcile.isOwner("Asha Rao", owners))
        assertFalse(Reconcile.isOwner("Asha", owners))
        assertFalse(Reconcile.isOwner("Asha Meera Nair", owners))
        assertFalse(Reconcile.isOwner("Cafe Aroma", owners))
        assertFalse(Reconcile.isOwner(null, owners))
    }

    @Test fun theOwnerIsRecognisedHoweverABankSpellsTheName() {
        val owner = setOf("rudra", "pratap", "singh")
        for (n in listOf("R P SINGH", "RUDRAPRATAP SINGH", "Rudra Pratap Singh", "rudra pratap singh", "SINGH RUDRA PRATAP", "Mr. R.P. Singh", "RUDRA P SINGH", "NEFT CR RUDRA PRATAP SINGH", "SINGH"))
            assertTrue(n, Reconcile.couldBeOwner(n, owner))
        for (n in listOf("AMIT KUMAR", "Rudra Kumar", "R K SINGH", "Ananya Iyer", "Singh Traders", ""))
            assertFalse(n, Reconcile.couldBeOwner(n, owner))
    }

    @Test fun aNamedCreditIsSomeoneElseOnlyOnceTheOwnersNamesAreKnown() {
        val known = setOf(setOf("rudra", "pratap", "singh"))
        assertTrue(Reconcile.isSomeoneElse("AMIT KUMAR", known))
        assertFalse(Reconcile.isSomeoneElse("R P SINGH", known))
        assertFalse(Reconcile.isSomeoneElse("AMIT KUMAR", emptySet()))   // nothing learned, nothing to contradict
        assertFalse(Reconcile.isSomeoneElse("CRED", known)); assertFalse(Reconcile.isSomeoneElse("AMAZON PAY INDIA", known)); assertFalse(Reconcile.isSomeoneElse("Self", known))
        assertFalse(Reconcile.isSomeoneElse(null, known))
    }

    @Test fun paymentRailsAreNotShopsOrPeople() {
        for (n in listOf("CRED Club", "CRED", "BillDesk", "Razorpay Payments", "PayU", "Amazon Pay", "AMAZONPAY", "Paytm", "PhonePe", "Google Pay", "Tata Neu", "MobiKwik", "Cheq", "CREDIT CARD PAYMENT", "CC PAYMENT XX7788", "Autopay"))
            assertTrue(n, Reconcile.isPaymentRail(n))
        for (n in listOf("Amazon", "Credit Suisse", "Swiggy", "Amit Kumar")) assertFalse(n, Reconcile.isPaymentRail(n))
    }

    @Test fun investmentRails() {
        assertTrue(Reconcile.isInvestmentRail("Indian Clearing Corporation Ltd"))
        assertTrue(Reconcile.isInvestmentRail("Mutual Funds Iccl"))
        assertTrue(Reconcile.isInvestmentRail("Mutual Funds Ncl"))
        assertFalse(Reconcile.isInvestmentRail("Cafe Aroma"))
        assertFalse(Reconcile.isInvestmentRail("Amcor Stores"))
    }

    @Test fun debitsFindTheirPurchases() {
        val d = LocalDate.of(2026, 10, 1)
        val buys = listOf(
            Reconcile.Buy("a", "Index Fund", 1624900, d.plusDays(7)), Reconcile.Buy("b", "Flexi Cap", 874900, d.plusDays(7)), Reconcile.Buy("c", "Arbitrage", 2999800, d.plusDays(7)),
            Reconcile.Buy("x", "Index Fund", 1625000, d.minusDays(15)), Reconcile.Buy("y", "Flexi Cap", 875000, d.minusDays(15)),
        )
        val debits = listOf(
            Reconcile.Debit(1, 1625000, d), Reconcile.Debit(2, 875000, d), Reconcile.Debit(3, 3000000, d),   // one each, with stamp duty
            Reconcile.Debit(4, 2500000, d.minusDays(18)),                                                   // one debit for two purchases
            Reconcile.Debit(5, 99900, d),                                                                   // nothing to do with funds
        )
        val m = Reconcile.matchBuys(debits, buys)
        assertEquals(listOf("a"), m[1]!!.map { it.id }); assertEquals(listOf("b"), m[2]!!.map { it.id }); assertEquals(listOf("c"), m[3]!!.map { it.id })
        assertEquals(setOf("x", "y"), m[4]!!.map { it.id }.toSet())
        assertFalse(m.containsKey(5))
    }
}
