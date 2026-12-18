package app.passbook.gmail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** The day the stored mail reaches back to, as it is kept from one fetch to the next. */
class MailReachTest {
    private fun feb(day: Int) = LocalDate.of(2026, 2, day)
    private fun mar(day: Int) = LocalDate.of(2026, 3, day)

    @Test fun aFetchThatBroughtInEverythingReachesBackToTheFirstDayItAskedFor() {
        // Asked on 20 March for 20 days: the 1st to the 20th.
        assertEquals(mar(1), MailReach.firstDay(20, mar(20)))
        assertEquals(mar(20), MailReach.firstDay(1, mar(20)))
        assertEquals(mar(1), MailReach.after(null, true, 20, mar(20), null))
        // The first email of those days came on the 3rd. Mail was still fetched from the 1st.
        assertEquals(mar(1), MailReach.after(null, true, 20, mar(20), mar(3)))
    }

    @Test fun aNarrowerFetchLaterNeverMovesTheDayForward() {
        // The start day is moved to 20 March and mail is asked for from then on. What was fetched from the 1st is still stored.
        assertEquals(mar(1), MailReach.after(mar(1), true, 6, mar(25), null))
    }

    @Test fun aWiderFetchMovesTheDayBackOnlyOnceItHasBroughtInEverything() {
        // The start day is moved back from 10 March to 1 February: 53 days on 25 March. The first run downloads only part of it.
        assertEquals(mar(10), MailReach.after(mar(10), false, 53, mar(25), null))
        assertEquals(feb(1), MailReach.after(mar(10), true, 53, mar(25), null))
    }

    @Test fun mailStoredBeforeTheDayWasFirstKeptCountsFromItsOldestEmail() {
        // An earlier, wider fetch stored mail from 3 February; nothing was kept then. Today's fetch asks from 10 March.
        assertEquals(feb(3), MailReach.after(null, true, 16, mar(25), feb(3)))
        // A fetch that did not bring in everything keeps nothing, whatever is stored.
        assertNull(MailReach.after(null, false, 16, mar(25), feb(3)))
    }
}
