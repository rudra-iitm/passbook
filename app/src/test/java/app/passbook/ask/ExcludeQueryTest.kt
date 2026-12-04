package app.passbook.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The schema's `exclude`: it round-trips, reads a model's forms, and anything wrong with it is refused with a plain reason. */
class ExcludeQueryTest {
    private fun ok(json: String): AskQuery = (QueryJson.decode(json) as? QueryJson.Ok)?.query ?: error("expected Ok for $json, got ${QueryJson.decode(json)}")
    private fun errors(json: String): List<String> = (QueryJson.decode(json) as? QueryJson.Invalid)?.errors ?: error("expected Invalid for $json, got ${QueryJson.decode(json)}")
    private fun roundTrip(q: AskQuery) = assertEquals(q, (QueryJson.decode(QueryJson.encode(q).toString()) as QueryJson.Ok).query)
    private val TM = Period.Named(NamedPeriod.ThisMonth)

    @Test fun everyPartRoundTrips() {
        roundTrip(AskQuery(Intent.Total, Measure.Spending, TM, exclude = Exclude(payees = listOf("mammy"), minMinor = 30_000_00, maxMinor = 30_000_00)))
        roundTrip(AskQuery(Intent.List, Measure.Spending, TM, exclude = Exclude(payees = listOf("k1", "k2"), payeeExact = true, minMinor = 100_00, maxMinor = 250_50)))
        roundTrip(AskQuery(Intent.Top, Measure.Spending, TM, by = GroupBy.Category, exclude = Exclude(categories = listOf("Rent", "Transport"))))
        roundTrip(AskQuery(Intent.Trend, Measure.Spending, Period.LastMonths(6), exclude = Exclude(tags = listOf("Hill trip"), tagExact = true, titles = listOf("hair oil"))))
        roundTrip(AskQuery(Intent.Compare, Measure.Spending, TM, Period.Named(NamedPeriod.LastMonth), exclude = Exclude(ids = listOf(101L, 205L))))
        roundTrip(AskQuery(Intent.Average, Measure.Spending, TM, per = Per.Day, exclude = Exclude(payees = listOf("swiggy", "zomato"))))
        // No exclude written means none: a query from before the field means what it did.
        assertTrue(ok("""{"v":1,"intent":"total","measure":"spending"}""").exclude.empty)
        assertTrue(!QueryJson.encode(AskQuery(Intent.Total, Measure.Spending)).has("exclude"))
    }

    @Test fun aModelsFormsAreRead() {
        val q = ok("""{"v":1,"intent":"total","measure":"spending","period":{"named":"this_month"},"exclude":{"payee":"Mammy","amount":30000}}""")
        assertEquals(Exclude(payees = listOf("Mammy"), minMinor = 30_000_00, maxMinor = 30_000_00), q.exclude)
        val r = ok("""{"v":1,"intent":"total","exclude":{"payee":["Swiggy","Zomato"],"category":"rent","tag":"Hill trip","title":"hair oil","id":[7,"8"],"min":"1,000","max":2500}}""")
        assertEquals(listOf("Swiggy", "Zomato"), r.exclude.payees)
        assertEquals(listOf("Rent"), r.exclude.categories)   // in its own spelling
        assertEquals(listOf("Hill trip"), r.exclude.tags); assertEquals(listOf("hair oil"), r.exclude.titles)
        assertEquals(listOf(7L, 8L), r.exclude.ids)
        assertEquals(1_000_00L, r.exclude.minMinor); assertEquals(2_500_00L, r.exclude.maxMinor)
        // The owner's own category, when the caller allows it.
        assertEquals(listOf("Office travel"), (QueryJson.decode("""{"v":1,"intent":"total","exclude":{"category":["office travel"]}}""", listOf("Office travel")) as QueryJson.Ok).query.exclude.categories)
    }

    @Test fun anythingWrongIsRefusedPlainly() {
        assertTrue(errors("""{"v":1,"intent":"total","exclude":"Mammy"}""").single().startsWith("exclude: must be an object"))
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{}}""").single().contains("name at least one"))
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"person":"x"}}""").any { it.contains("unknown field \"person\"") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"amount":30000}}""").single().contains("needs exclude.payee"))
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"payee":"x","amount":5,"min":1}}""").any { it.contains("amount or min and max") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"payee":"x","min":500,"max":100}}""").any { it.contains("max is below min") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"payee":"x","amount":-3}}""").any { it.startsWith("exclude.amount") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"category":"Snacks"}}""").any { it.contains("Snacks") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"id":[0]}}""").any { it.startsWith("exclude.id") })
        assertTrue(errors("""{"v":1,"intent":"total","exclude":{"id":"seven"}}""").any { it.startsWith("exclude.id") })
        assertTrue(errors("""{"v":1,"intent":"balance","exclude":{"payee":"x"}}""").any { it == "exclude: not used with intent balance" })
        assertTrue(errors("""{"v":1,"intent":"holdings","exclude":{"category":"Rent"}}""").any { it == "exclude: not used with intent holdings" })
    }
}
