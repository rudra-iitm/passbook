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
        val owner = setOf("tarun", "mohan", "varma")
        for (n in listOf("T M VARMA", "TARUNMOHAN VARMA", "Tarun Mohan Varma", "tarun mohan varma", "VARMA TARUN MOHAN", "Mr. T.M. Varma", "TARUN M VARMA", "NEFT CR TARUN MOHAN VARMA", "VARMA",
            // Banks cut a name short to fit their field.
            "Tarun Moh", "TarunMoh", "TARU", "TARUN MOHAN VAR"))
            assertTrue(n, Reconcile.couldBeOwner(n, owner))
        for (n in listOf("AMIT KUMAR", "Tarun Kumar", "T K VARMA", "Ananya Iyer", "Varma Traders", "Mohini Mo", "Ta", ""))
            assertFalse(n, Reconcile.couldBeOwner(n, owner))
    }

    @Test fun aNamedCreditIsSomeoneElseOnlyOnceTheOwnersNamesAreKnown() {
        val known = setOf(setOf("tarun", "mohan", "varma"))
        assertTrue(Reconcile.isSomeoneElse("AMIT KUMAR", known))
        assertFalse(Reconcile.isSomeoneElse("T M VARMA", known))
        assertFalse(Reconcile.isSomeoneElse("AMIT KUMAR", emptySet()))   // nothing learned, nothing to contradict
        assertFalse(Reconcile.isSomeoneElse("CRED", known)); assertFalse(Reconcile.isSomeoneElse("AMAZON PAY INDIA", known)); assertFalse(Reconcile.isSomeoneElse("Self", known))
        assertFalse(Reconcile.isSomeoneElse(null, known))
    }

    @Test fun paymentRailsAreNotShopsOrPeople() {
        for (n in listOf("CRED Club", "CRED", "BillDesk", "Razorpay Payments", "PayU", "Amazon Pay", "AMAZONPAY", "Paytm", "PhonePe", "Google Pay", "Tata Neu", "MobiKwik", "Cheq", "CREDIT CARD PAYMENT", "CC PAYMENT XX7788", "Autopay"))
            assertTrue(n, Reconcile.isPaymentRail(n))
        for (n in listOf("Amazon", "Credit Suisse", "Swiggy", "Amit Kumar")) assertFalse(n, Reconcile.isPaymentRail(n))
    }

    @Test fun fundHousesAndInvestmentPlatformsAreInvestmentRails() {
        for (n in listOf("ICICI Prudential MF", "HDFC MF", "HDFC AMC", "HDFC Mutual Fund", "SBI Funds Management", "SBI MF", "Nippon India Mutual Fund", "Axis MF", "Kotak Mahindra MF",
            "UTI MF", "DSP Mutual Fund", "Mirae Asset Mutual Fund", "PPFAS Mutual Fund", "Parag Parikh Flexi Cap", "Motilal Oswal MF", "Aditya Birla Sun Life MF", "Tata MF", "Edelweiss MF",
            "Quant MF", "Canara Robeco Mutual Fund", "Franklin Templeton", "Bandhan MF", "Invesco Mutual Fund", "HSBC MF", "ICCL", "Indian Clearing Corporation", "BSE StAR MF", "NSE Clearing Ltd",
            "NSCCL", "BillDesk-MF", "Zerodha Broking", "Coin by Zerodha", "Groww", "Kuvera", "INDmoney", "Smallcase", "CAMS", "KFintech"))
            assertTrue(n, Reconcile.isInvestmentRail(n))
        // Insurance and banking from the same groups are not funds.
        for (n in listOf("ICICI Prudential Life", "HDFC Life", "SBI Life Insurance", "Aditya Birla Sun Life Insurance", "Tata AIG", "HDFC Bank", "Kotak Mahindra Bank", "BillDesk", "Amcor Stores", "Smfg India Credit"))
            assertFalse(n, Reconcile.isInvestmentRail(n))
    }

    @Test fun moneyBackFromAFundIsKnownByWhoPaysIt() {
        for (n in listOf("ICCL", "Indian Clearing Corporation Ltd", "Mutual Funds Iccl", "HDFC Mutual Fund", "HDFC MF", "Nippon India MF/Redemption", "Axis MF Redemption",
            "NSE Clearing Ltd", "BSE StAR MF", "CAMS", "KFin Technologies", "KFintech", "Groww", "Zerodha Broking", "Kuvera", "INDmoney"))
            assertTrue(n, Reconcile.isFromInvestments(n))
        // A fund house that is also an employer, a dividend, and banking or insurance from the same groups: not money back.
        for (n in listOf("HDFC Asset Management Co Ltd", "SBI Funds Management", "HDFC MF IDCW", "ICICI Prudential MF Dividend", "Groww salary", "NEFT SAL Zerodha",
            "ICICI Prudential Life", "HDFC Life", "Axis Bank", "Cafe Aroma", "Amcor Stores"))
            assertFalse(n, Reconcile.isFromInvestments(n))
        assertFalse(Reconcile.isFromInvestments(null))
    }

    @Test fun moneyBackFromAFundIsKnownHoweverTheBankCutsOrShortensTheName() {
        // A bank's field is short: "Corporation" is cut, "Mutual Fund" loses its last letters, "Redemption" becomes "Red".
        for (n in listOf("INDIAN CLEARING CORP", "Indian Clearing Corp Ltd", "INDIAN CLEARING CORPORAT", "Nippon India Mutual Fun", "SBI MUTUAL FU", "Mirae Asset MF Red A/c",
            "HDFC MF REDEM POOL", "HDFC MF 12345", "Kotak MF - Growth"))
            assertTrue(n, Reconcile.isFromInvestments(n))
        // A dividend written short, what a fund pays a distributor or an investing app pays its staff, and points or cashback redeemed.
        for (n in listOf("ICICI Prudential Mutual Fund Div", "HDFC Mutual Fund Brokerage", "CAMS Commission", "Cashback Redemption", "Reward Points Redemption",
            "Zerodha Broking Reimbursement", "Zerodha Broking Interest", "Groww Stipend", "Mutual Finance Ltd", "Indian Cleaning Co", "MF Traders"))
            assertFalse(n, Reconcile.isFromInvestments(n))
        // A broker the merchant table files payments to under Investment is told to this test by the caller; what it earns its staff is still earned.
        assertFalse(Reconcile.isFromInvestments("Upstox Securities Pvt Ltd"))
        assertTrue(Reconcile.isFromInvestments("Upstox Securities Pvt Ltd", platform = true))
        assertFalse(Reconcile.isFromInvestments("Upstox Salary", platform = true))
        assertFalse(Reconcile.isFromInvestments(null, platform = true))
    }

    @Test fun aHouseThatOnlyRunsFundsPaysMoneyBackUnderItsOwnName() {
        for (n in listOf("PPFAS", "NIPPON INDIA", "Nippon India Small Cap Fund", "NIPPON INDIA MUTUAL", "Canara Robeco", "FRANKLIN TEMPLETON M", "Mirae Asset", "MIRAE ASSET LARGE CAP FU",
            "Parag Parikh Flexi Cap Fund", "DSP Midcap Fund", "Invesco India Contra Fund"))
            assertTrue(n, Reconcile.isFromInvestments(n))
        // The company behind the fund pays its staff; a person or a small firm can carry two of these names; and a group that also
        // banks or insures still needs a fund word.
        for (n in listOf("PPFAS Asset Management Pvt Ltd", "Franklin Templeton International Services", "FRANKLIN TEMPLETON INTERN", "FRANKLIN TEMPLETON ASSET MA", "Mirae Asset Investment Managers",
            "Mirae Asset Capital Markets", "Canara Robeco Asset Management Co", "Invesco India Pvt Ltd", "Parag Parikh", "DSP Enterprises", "DSP Asset Managers", "Nippon Life India Asset Management",
            "Canara Bank", "Kotak Mahindra", "Tata Sons", "PPFAS Salary", "Nippon India Mutual Fund IDCW"))
            assertFalse(n, Reconcile.isFromInvestments(n))
    }

    @Test fun aNarrationThatSaysTheMoneyWasEarnedIsNotMoneyBack() {
        assertTrue(Reconcile.isFromInvestments("Zerodha Broking Ltd", narration = "NEFT CR-ZERODHA BROKING LTD-ASHA VERMA"))
        assertFalse(Reconcile.isFromInvestments("Zerodha Broking Ltd", narration = "NEFT CR-SALARY-ZERODHA BROKING LTD"))
        assertFalse(Reconcile.isFromInvestments("ACH C- KAVERI MUTUAL FUND DIV", narration = "ACH C- KAVERI MUTUAL FUND DIV"))
    }

    @Test fun aNameThatItselfSaysFundOrClearingIsToldFromACompanysName() {
        for (n in listOf("Kaveri Mutual Fund", "HDFC MF", "INDIAN CLEARING CORP", "Axis MF Redemption", "BSE StAR MF", "Nippon India Small Cap Fund", "DSP Midcap Fund"))
            assertTrue(n, Reconcile.saysFund(n))
        // These pay money back too, but each is a company with staff of its own: the name alone does not say which it is paying.
        for (n in listOf("Zerodha Broking Ltd", "Groww", "CAMS", "KFintech", "PPFAS", "Nippon India", "Upstox Securities Pvt Ltd", "Cafe Aroma")) assertFalse(n, Reconcile.saysFund(n))
        assertFalse(Reconcile.saysFund(null))
    }

    @Test fun creditsThatComeLikePayAreOnceAMonthForAboutTheSameSum() {
        fun c(key: Int, month: Int, day: Int, rupees: Long, payee: String = "ZERODHA BROKING LTD") = Reconcile.Credit(key, payee, rupees * 100, LocalDate.of(2026, month, day))
        // The last working day of three months, a raise in the third, and one sum in between that fits no rhythm.
        assertEquals(setOf(1, 2, 3), Reconcile.regularPay(listOf(c(1, 1, 30, 85_000), c(2, 2, 27, 85_000), c(3, 3, 31, 91_000), c(4, 3, 12, 20_000))))
        // One payer under three spellings is one payer.
        assertEquals(setOf(1, 2, 3), Reconcile.regularPay(listOf(c(1, 1, 30, 85_000), c(2, 2, 27, 85_000, "Zerodha Broking Limited"), c(3, 3, 31, 85_000, "ZERODHA BROKING"))))
        // Two months are not a rhythm yet. Nor are three sums at odd gaps, three a month apart of very different sizes, or one each from three payers.
        assertEquals(emptySet<Int>(), Reconcile.regularPay(listOf(c(1, 2, 27, 85_000), c(2, 3, 31, 85_000))))
        assertEquals(emptySet<Int>(), Reconcile.regularPay(listOf(c(1, 1, 5, 50_000), c(2, 1, 19, 50_000), c(3, 3, 30, 50_000))))
        assertEquals(emptySet<Int>(), Reconcile.regularPay(listOf(c(1, 1, 30, 85_000), c(2, 2, 27, 20_000), c(3, 3, 31, 140_000))))
        assertEquals(emptySet<Int>(), Reconcile.regularPay(listOf(c(1, 1, 30, 85_000, "Groww"), c(2, 2, 27, 85_000, "Kuvera"), c(3, 3, 31, 85_000))))
    }

    @Test fun aPaymentToAFundOrClearingCorporationIsAnInvestmentHoweverTheNameIsCut() {
        for (n in listOf("INDIAN CLEARING CORP", "ACH D- INDIAN CLEARING CORP-000123", "Nippon India Mutual Fun", "HDFC MF 12345"))
            assertTrue(n, Reconcile.isInvestmentRail(n))
        for (n in listOf("Mutual Finance Ltd", "Indian Cleaning Co", "MF Traders")) assertFalse(n, Reconcile.isInvestmentRail(n))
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

    @Test fun theWordsOfACardOrCashAlertSayWhichWayTheMoneyWent() {
        assertTrue(Readers.saysDirection("Thank you for using your Debit Card ending 1234 for ATM withdrawal for Rs 5000.00", outgoing = true))
        assertTrue(Readers.saysDirection("Your Credit Card XX1234 has been used for a transaction of INR 13,017.00", outgoing = true))
        assertFalse(Readers.saysDirection("Your Credit Card XX1234 has been used for a transaction of INR 13,017.00", outgoing = false))
        assertFalse(Readers.saysDirection("Amount: Rs.23.43. Sent to: Bank account", outgoing = false))
    }

    @Test fun aCardBillGoesToTheCardItsPayeeNamesBeforeTheBanksOwnCard() {
        val cards = mapOf(2L to "HDFC Bank Card", 3L to "ICICI Bank Card")
        assertEquals(3L, Reconcile.cardPaid("HDFC Bank", "ICICI Bank Credit Card", cards))
        assertEquals(3L, Reconcile.cardPaid("HDFC Bank", "ICICI CC PAYMENT", cards))
        assertEquals(2L, Reconcile.cardPaid("HDFC Bank", "CRED Club", cards))              // names no bank: the paying bank's own card
        assertEquals(null, Reconcile.cardPaid("Axis Bank", "BillDesk", cards))             // nothing says which card
        // The payee names a bank with two cards: which one is not known, and it is not given to the paying bank's card either.
        assertEquals(null, Reconcile.cardPaid("HDFC Bank", "ICICI Bank Credit Card", cards + (4L to "ICICI Bank Card")))
        assertEquals(2L, Reconcile.cardPaid("Axis Bank", "Credit Card Payment", mapOf(2L to "HDFC Bank Card")))   // the only card there is
    }
}
