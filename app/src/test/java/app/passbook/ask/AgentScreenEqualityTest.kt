package app.passbook.ask

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.passbook.data.CashFlow
import app.passbook.data.FakeData
import app.passbook.data.PassbookDb
import app.passbook.prices.Valuation
import app.passbook.ui.InvestedValue
import app.passbook.ui.NetWorth
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal
import java.time.LocalDate

/**
 * What Gemini is told by a tool, and what the context pack says, are the figures the screens show: the sample ledger in a real
 * (in-memory) database, each tool result checked against the very query Home, the breakdown, the cash-flow page and Net worth run.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AgentScreenEqualityTest {
    private lateinit var db: PassbookDb
    private val today = LocalDate.of(2026, 12, 15)

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), PassbookDb::class.java).allowMainThreadQueries().build() }
    @After fun close() { db.close() }

    private fun paise(v: Any) = BigDecimal(v.toString()).movePointRight(2).toLong()
    private fun tool(l: Ledger, name: String, args: JSONObject): JSONObject = AgentTools.run(name, args, l, Rules.Known.of(l), AgentTools.State()).json.also { assertEquals(it.toString(), true, it.optBoolean("ok")) }
    private fun figure(j: JSONObject) = paise(j.getJSONObject("figure").get("rupees"))

    @Test fun toolsAndThePackEqualTheScreens() = runBlocking {
        FakeData.seedIfEmpty(db.dao(), today)
        val accounts = db.dao().accounts().first()
        val n = NetWorth.of(accounts, InvestedValue.of(Valuation.portfolio(db.dao().fundBuys().first(), db.priceDao().prices().first(), today)), "purchases read from email", emptyList())
        val l = Ledger(db.dao().everyTxn().first(), accounts, today, netWorth = n, titles = emptyMap())
        val pack = ContextPack.build(l)
        val packMonths = pack.getJSONArray("months").let { a -> (0 until a.length()).associate { a.getJSONObject(it).getString("month") to a.getJSONObject(it) } }
        for (m in listOf("2026-12", "2026-11", "2026-10")) {
            val months = listOf(m)
            val period = JSONObject().put("month", m)
            val home = db.homeDao().spend(months).first()
            assertEquals("spending $m", home, figure(tool(l, "query_total", JSONObject().put("period", period))))
            assertEquals("pack spending $m", home, paise(packMonths.getValue(m).get("spending")))
            val flow = CashFlow.of(db.homeDao().flowRows(months).first())
            assertEquals("in $m", flow.inMinor, figure(tool(l, "query_total", JSONObject().put("measure", "income").put("period", period))))
            assertEquals("pack in $m", flow.inMinor, paise(packMonths.getValue(m).get("money_in")))
            assertEquals("net $m", flow.netMinor, figure(tool(l, "query_total", JSONObject().put("measure", "net").put("period", period))))
            assertEquals("out $m", flow.outMinor, figure(tool(l, "query_total", JSONObject().put("measure", "money_out").put("period", period))))
            // The breakdown, category by category, as the ranking tool gives it.
            val breakdown = db.homeDao().breakdown(months).first()
            val ranked = tool(l, "query_breakdown", JSONObject().put("period", period).put("by", "categories").put("n", 50)).getJSONArray("items")
            assertEquals(breakdown.map { (it.name ?: "Uncategorised") to it.totalMinor }, (0 until ranked.length()).map { ranked.getJSONObject(it).let { i -> i.getString("label") to paise(i.get("rupees")) } })
            for (c in breakdown.take(3)) {
                val name = c.name ?: "Uncategorised"
                assertEquals("$name $m", c.totalMinor, figure(tool(l, "query_total", JSONObject().put("period", period).put("filters", JSONObject().put("category", JSONArray().put(name))))))
            }
        }
        // Net worth as Home's hero draws it, and its parts as Home's tiles do.
        assertEquals(n.totalShownMinor, figure(tool(l, "get_net_worth", JSONObject())))
        assertEquals(n.totalShownMinor, paise(pack.getJSONObject("net_worth").get("total")))
        // A tile with no figure on Home (the sample's funds have no price here) is null in the pack, never 0.
        assertEquals(n.tiles().map { it.second }, listOf("bank", "invested", "cards_owed").map { k -> pack.getJSONObject("net_worth").let { if (it.isNull(k)) null else paise(it.get(k)) } })
        assertEquals(n.bankMinor, figure(tool(l, "get_balance", JSONObject())))
        assertEquals(NetWorth.owedMinor(accounts), figure(tool(l, "get_balance", JSONObject().put("cards_owed", true))))
    }
}
