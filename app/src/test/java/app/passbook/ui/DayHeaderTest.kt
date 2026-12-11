package app.passbook.ui

import app.passbook.data.Account
import app.passbook.data.TxnRow
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** What a day's header on the Transactions list comes to. Invented payees, accounts and amounts. */
class DayHeaderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private var next = 0L
    private fun row(rupees: Long, payee: String, category: String = "Health", kind: String = "expense", account: String = "Juniper Bank Savings", masked: String = "5512",
        source: String? = null, excluded: Boolean = false) =
        TxnRow(++next, LocalDateTime.parse("2026-12-09T10:00").atZone(zone).toInstant().toEpochMilli(), rupees * 100, payee, null, category, kind, account, masked, false, "2026-12", payee, source, "UPI", excluded)

    @Test fun aDaysNetLeavesOutAccountsKeptOutOfSpendingAsCashFlowDoes() {
        // ₹1,400 to a clinic from the bank, and ₹300 for a cab from a wallet the owner keeps out of spending.
        val rows = listOf(row(-1_400, "Paws Clinic"), row(-300, "Lantern Cabs", "Transport", account = "Pebble Wallet", masked = "9920"))
        assertEquals(-1_400_00L, DayHeader.net(rows, setOf("Pebble Wallet" to "9920")))
        // Money into that wallet is left out the same way: cash flow counts neither direction on an account that does not count.
        assertEquals(-1_400_00L, DayHeader.net(rows + row(500, "Kabir N", "Other income", "income", account = "Pebble Wallet", masked = "9920"), setOf("Pebble Wallet" to "9920")))
        // With every account counted, both payments are in it.
        assertEquals(-1_700_00L, DayHeader.net(rows))
        assertEquals(-1_700_00L, DayHeader.net(rows, emptySet()))
    }

    /**
     * The list itself hands over the day's rows and the owner's accounts ([dayNet]), so this calls what the screen calls: an account
     * the owner switched out of spending is left out of the header without the test naming it for the screen.
     */
    @Test fun theListWorksOutADaysNetFromTheAccountsAsTheOwnerSetThem() {
        val juniper = Account(1, "Juniper Bank Savings", "bank", "5512", 40_000_00, 0, "statement", null)
        val pebble = Account(2, "Pebble Wallet", "bank", "9920", 1_200_00, 0, "alert email", null, countInSpend = false)
        val rows = listOf(row(-1_400, "Paws Clinic"), row(-300, "Lantern Cabs", "Transport", account = "Pebble Wallet", masked = "9920"),
            row(500, "Kabir N", "Other income", "income", account = "Pebble Wallet", masked = "9920"))
        assertEquals(-1_400_00L, dayNet(rows, listOf(juniper, pebble)))
        // Switched back into spending, its rows count again; with no account read yet, nothing is left out.
        assertEquals(-1_200_00L, dayNet(rows, listOf(juniper, pebble.copy(countInSpend = true))))
        assertEquals(-1_200_00L, dayNet(rows, emptyList()))
        // Another account with the same last digits at another bank is not the one left out.
        assertEquals(-1_200_00L, dayNet(rows, listOf(juniper, pebble.copy(name = "Pebble Pay"))))
    }

    @Test fun whatWasAlwaysLeftOutStillIs() {
        val rows = listOf(row(-1_400, "Paws Clinic"), row(-845, "Copper Kettle", "Eating out", excluded = true),
            row(-6_000, "Card bill", "Card payment", "transfer"), row(-2_000, "Pebble Wallet", "Own transfer", "transfer", source = "transfer"), row(350, "Greenleaf Mart", "Refund", "income"))
        assertEquals(-1_050_00L, DayHeader.net(rows, setOf("Pebble Wallet" to "9920")))
    }
}
