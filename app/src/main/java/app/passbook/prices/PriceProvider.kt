package app.passbook.prices

import java.time.LocalDate
import java.time.ZonedDateTime

/** One security's price on one day, as a public end-of-day file gives it. Indian rupees per unit; [price] is the decimal text as published. */
data class Quote(val isin: String, val price: String, val day: LocalDate, val source: String, val name: String? = null) {
    companion object {
        /** AMFI's daily NAV file: mutual funds. */
        const val AMFI = "amfi"
        /** BSE's end-of-day file: the closing price of shares and ETFs. */
        const val BSE = "bse"
    }
}

/** What asking a source came to. A failure to reach it is thrown (an IOException), never returned. */
sealed interface Feed {
    /**
     * The file was read. [quotes] holds only what was asked for and found. [stamp] is what the server says the file was last changed,
     * to be handed back next time; [day] is the day the file is for when the source publishes one file a day.
     */
    data class Got(val quotes: Map<String, Quote>, val stamp: String? = null, val day: LocalDate? = null) : Feed
    /** The file has not changed since the [PriceProvider.quotes] `stamp` handed in, so it was not downloaded again. */
    data object Unchanged : Feed
    /** The source has nothing to give for now (no file for any recent trading day). Not a fault of the connection, so not worth retrying. */
    data class NoFile(val why: String) : Feed
}

/**
 * A free, public source of end-of-day prices that needs no key and is told nothing about the owner: the whole file is downloaded
 * and only the lines for [quotes]' `isins` are kept, on the phone. A source can be replaced by another behind this interface.
 */
interface PriceProvider {
    val source: String
    suspend fun quotes(isins: Set<String>, now: ZonedDateTime, stamp: String?): Feed
}
