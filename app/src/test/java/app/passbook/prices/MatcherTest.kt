package app.passbook.prices

import app.passbook.prices.Matcher.Candidate
import app.passbook.prices.Matcher.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fund houses and funds here are invented; the wording patterns are the ones AMFI and brokers use. */
class MatcherTest {
    private fun row(code: String, name: String, plan: String = "", option: String = "", nav: String = "10.0000") =
        Candidate(code, name, plan, option, nav, "2026-11-13")

    private val list = listOf(
        row("1001", "Zenith Flexi Cap Fund", "Direct Plan", "Growth", "94.8149"),
        row("1002", "Zenith Flexi Cap Fund", "Regular Plan", "Growth", "88.1000"),
        row("1003", "Zenith Flexi Cap Fund", "Direct Plan", "IDCW", "40.2000"),
        row("1004", "Zenith Flexi Cap Fund", "Regular Plan", "IDCW Payout", "38.0000"),
        row("1011", "Zenith Nifty 500 Index Fund", "Direct Plan", "Growth", "27.7772"),
        row("1012", "Zenith Nifty 500 Momentum 50 Index Fund", "Direct Plan", "Growth", "8.5156"),
        row("1013", "Zenith Nifty 50 Index Fund", "Direct Plan", "Growth", "21.9689"),
        row("1014", "Zenith Nifty Next 50 Index Fund", "Direct Plan", "Growth", "19.0000"),
        row("1021", "Borealis Arbitrage Fund", "Direct Plan", "Growth Option", "16.5026"),
        row("1022", "Borealis Arbitrage Fund", "Direct Plan", "Monthly IDCW Option", "11.2000"),
        row("1023", "Borealis Arbitrage Fund", "Direct Plan", "Quarterly IDCW Option", "11.9000"),
        row("1031", "BOREALIS LARGE & MID CAP FUND", "Direct Plan", "GROWTH", "55.5000"),
        row("1041", "Borealis Children's Fund", "Direct Plan", "Growth Option", "31.0814"),
        row("1042", "Borealis Children's Fund", "Direct Plan", "Growth Option", "31.6758"),
        row("1051", "Borealis Growth Opportunities Fund", "Direct Plan", "Growth", "71.0000"),
        row("1052", "Borealis Growth Opportunities Fund", "Direct Plan", "IDCW", "30.0000"),
        row("1061", "Borealis Dividend Yield Fund", "Direct Plan", "Growth", "22.0000"),
        row("1071", "Borealis Liquid Fund", "Direct Plan", "Growth", "3001.1234"),
        row("1072", "Borealis Liquid Fund", "Direct Plan", "Growth", "3001.1234"),
        row("1081", "Borealis Large Cap Fund (erstwhile Bluechip Fund)", "Direct Plan", "Growth", "101.0000"),
        row("1091", "Borealis Regular Savings Fund", "Direct Plan", "Growth", "64.0000"),
        row("1092", "Borealis Regular Savings Fund", "Regular Plan", "Growth", "60.0000"),
        row("1101", "Borealis Banking and PSU Debt Fund", "Regular Plan", "Payout of Income Distribution cum capital withdrawal option- Direct", "12.0000"),
        row("1111", "Borealis Mid Cap Opportunities Fund", "Direct Plan", "Growth", "150.0000"),
        // older layout: everything inside the name
        row("2001", "Cobalt Small Cap Fund - Direct Plan - Growth Option", nav = "120.5000"),
        row("2002", "Cobalt Small Cap Fund - Regular Plan - Growth Option", nav = "110.0000"),
        row("2003", "Cobalt Small Cap Fund - Direct Plan - IDCW Option", nav = "60.0000"),
        row("2004", "Cobalt Fixed Term Plan - Series 12", nav = "14.0000"),
    )

    private fun code(held: String): String? = (Matcher.match(held, list.asSequence()) as? Outcome.Matched)?.candidate?.code
    private fun outcome(held: String) = Matcher.match(held, list.asSequence())

    @Test fun brokerWordingMatchesSeparateColumns() {
        assertEquals("1001", code("Zenith Flexi Cap Fund Direct Growth"))
        assertEquals("1021", code("Borealis Arbitrage Fund Direct Growth"))
    }

    @Test fun punctuationSpacingAndCaseDoNotMatter() {
        assertEquals("1001", code("ZENITH FLEXICAP FUND - DIRECT PLAN - GROWTH"))
        assertEquals("1001", code("Zenith Flexi-Cap Fund (Direct) Growth Option"))
        assertEquals("1031", code("Borealis Large and Midcap Fund Direct Growth"))
        assertEquals("1013", code("Zenith Nifty50 Index Fund Direct Growth"))
    }

    @Test fun olderLayoutWithPlanAndOptionInTheName() {
        assertEquals("2001", code("Cobalt Small Cap Fund Direct Growth"))
        assertEquals("2002", code("Cobalt Smallcap Fund Regular Plan Growth"))
        assertEquals("2003", code("Cobalt Small Cap Fund Direct IDCW"))
    }

    @Test fun planMustAgree() {
        assertEquals("1002", code("Zenith Flexi Cap Fund Regular Growth"))
        assertEquals("1092", code("Borealis Regular Savings Fund Regular Growth"))
        assertEquals("1091", code("Borealis Regular Savings Fund Direct Growth"))
        // A name that does not say Direct or Regular is never matched.
        assertEquals(Outcome.None, outcome("Zenith Flexi Cap Fund Growth"))
    }

    @Test fun optionMustAgree() {
        assertEquals("1003", code("Zenith Flexi Cap Fund Direct IDCW"))
        assertEquals("1003", code("Zenith Flexi Cap Fund Direct Dividend"))
        assertEquals("1022", code("Borealis Arbitrage Fund Direct Monthly IDCW"))
        assertEquals(Outcome.None, outcome("Borealis Arbitrage Fund Direct IDCW"))   // which IDCW? not said
        assertEquals(Outcome.None, outcome("Zenith Flexi Cap Fund Direct"))          // option not said
    }

    @Test fun growthInTheFundNameIsNotTheOption() {
        assertEquals("1051", code("Borealis Growth Opportunities Fund Direct Growth"))
        assertEquals("1052", code("Borealis Growth Opportunities Fund Direct IDCW"))
        assertEquals("1061", code("Borealis Dividend Yield Fund Direct Growth"))
    }

    @Test fun aLongerNameIsADifferentFund() {
        assertEquals("1011", code("Zenith Nifty 500 Index Fund Direct Growth"))
        assertEquals("1012", code("Zenith Nifty 500 Momentum 50 Index Fund Direct Growth"))
        assertEquals("1014", code("Zenith Nifty Next 50 Index Fund Direct Growth"))
        // Fund not in the list: its neighbours must not be offered instead.
        assertEquals(Outcome.None, outcome("Zenith Nifty 100 Index Fund Direct Growth"))
        assertEquals(Outcome.None, outcome("Zenith Nifty 500 Value 50 Index Fund Direct Growth"))
        assertEquals(Outcome.None, outcome("Cobalt Fixed Term Plan Series 12 Direct Growth"))
    }

    @Test fun twoSchemesWithOneNameAndDifferentNavsAreNotGuessed() {
        val o = outcome("Borealis Children's Fund Direct Growth")
        assertTrue(o is Outcome.Ambiguous)
        assertTrue(outcome("Borealis Childrens Fund Direct Growth") is Outcome.Ambiguous)
    }

    @Test fun twoCodesWithTheSameNavAreTheSamePrice() {
        val o = outcome("Borealis Liquid Fund Direct Growth") as Outcome.Matched
        assertEquals("1071", o.candidate.code); assertEquals("3001.1234", o.candidate.nav)
    }

    @Test fun renamedNoteInBracketsIsIgnored() {
        assertEquals("1081", code("Borealis Large Cap Fund Direct Growth"))
        assertEquals(Outcome.None, outcome("Borealis Bluechip Fund Direct Growth"))
    }

    @Test fun rowThatContradictsItselfIsNeverUsed() {
        assertEquals(Outcome.None, outcome("Borealis Banking and PSU Debt Fund Direct IDCW Payout"))
        assertEquals(Outcome.None, outcome("Borealis Banking and PSU Debt Fund Regular IDCW Payout"))
    }

    @Test fun softWordToleranceNeedsALongSharedNameAndASingleNearMatch() {
        // "Opportunities" dropped by the broker: 4 shared words of 5 is the minimum that is accepted.
        val near = Matcher.match("Borealis Bharat Mid Cap Value Fund Direct Growth",
            sequenceOf(row("3001", "Borealis Bharat Mid Cap Value Opportunities Fund", "Direct Plan", "Growth")))
        assertTrue(near is Outcome.Matched && !near.exact)
        // Short names are not stretched: 2 shared words of 3.
        assertEquals(Outcome.None, outcome("Borealis Mid Cap Fund Direct Growth"))
        // Two near matches: no guess.
        val two = Matcher.match("Borealis Bharat Mid Cap Value Fund Direct Growth", sequenceOf(
            row("3001", "Borealis Bharat Mid Cap Value Opportunities Fund", "Direct Plan", "Growth"),
            row("3002", "Borealis Bharat Mid Cap Value Equity Fund", "Direct Plan", "Growth", "11.0000")))
        assertTrue(two is Outcome.Ambiguous)
    }

    @Test fun describeReducesNamesToTheSameWords() {
        val a = Matcher.describe("Zenith Flexi Cap Fund Direct Growth")
        val b = Matcher.describe("Zenith Flexicap Fund - Direct Plan - Growth Option")
        assertEquals(a, b)
        assertEquals(Matcher.Plan.DIRECT, a.plan); assertEquals(Matcher.Option.GROWTH, a.option)
        assertEquals(setOf("zenith", "flexicap"), a.core)
    }
}
