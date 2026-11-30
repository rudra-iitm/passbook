package app.passbook.gmail

import app.passbook.ai.Categories
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long the pure parts of the ledger build take on a ledger several years long. A guard against an accidental quadratic step. */
class LedgerSpeedTest {
    @Test fun twentyThousandPaymentsAreCategorisedQuickly() {
        val names = (1..900).map { "Payee $it Stores" }
        val cats = Categories.outgoing
        val items = (0 until 20_000).map { i -> Categoriser.Item(names[(i * 7919) % names.size].let { if (i % 5 == 0) it.uppercase() else it }, names[(i * 7919) % names.size], true, cats[(i * 31 + i / 40) % cats.size].takeIf { i % 9 != 0 }, "cloud") }
        Categoriser.decide(items.take(2000), emptyMap(), Categories.outgoing, Categories.incoming)   // warm up
        val start = System.nanoTime()
        val out = Categoriser.decide(items, emptyMap(), Categories.outgoing, Categories.incoming)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("SPEED categorise 20000 payments, 900 payees: ${ms} ms")
        assertTrue(out.size == 20_000)
        assertTrue("took $ms ms", ms < 4_000)
    }

    @Test fun refundPairingStaysQuickOnALongLedger() {
        val moves = (0 until 8_000).map { i -> Reconcile.Move(i, "payee ${i % 400}", if (i % 25 == 0) 50_000L + i % 7 else -(50_000L + i % 7), java.time.LocalDate.of(2024, 1, 1).plusDays((i / 12).toLong()), true) }
        val start = System.nanoTime()
        val exact = Reconcile.refunds(moves); Reconcile.partRefunds(moves, exact)
        val ms = (System.nanoTime() - start) / 1_000_000
        println("SPEED refunds over 8000 movements: ${ms} ms")
        assertTrue("took $ms ms", ms < 6_000)
    }
}
