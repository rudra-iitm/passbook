package app.passbook.prices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed interface RefreshResult {
    /** The source was read. [priced] schemes have a NAV from this fetch; [unpriced] found no confident match. */
    data class Updated(val priced: Int, val unpriced: Int, val at: Long) : RefreshResult
    /** Nothing was fetched: prices were checked recently, or there is nothing held. */
    data class Skipped(val reason: String) : RefreshResult
    /** The source could not be read. Stored prices were left as they were. */
    data class Failed(val error: String, val at: Long) : RefreshResult
}

sealed interface RefreshState {
    data object Idle : RefreshState
    data object Working : RefreshState
    data class Finished(val result: RefreshResult, val at: Long) : RefreshState
}

/** Keeps [FundPrice] up to date from AMFI. All prices are Indian rupees per unit. */
object Prices {
    /** A check that worked is not repeated for this long unless forced. A failed check is retried at the next call. */
    const val FRESH_MS = 6 * 60 * 60 * 1000L

    private val lock = Mutex()
    private val _state = MutableStateFlow<RefreshState>(RefreshState.Idle)
    /** What the refresh is doing, for the screen. Lives for the life of the process; the lasting record is in FundPrice. */
    val state: StateFlow<RefreshState> = _state

    /**
     * The one entry point: background sync and the manual refresh both call this.
     * Safe to call from several places at once; a caller that waited for another refresh does not download again.
     * Never throws, except for cancellation.
     */
    suspend fun refresh(
        dao: PriceDao, force: Boolean = false, now: () -> Long = System::currentTimeMillis,
        fetch: suspend (Collection<String>) -> Amfi.Scan = { Amfi.fetch(it) },
    ): RefreshResult {
        val asked = now()
        return lock.withLock {
            val held = dao.heldSchemes()
            if (held.isEmpty()) return@withLock skipped("No funds held", force, now())
            val before = dao.pricesNow().associateBy { it.scheme }
            // Worked for every held scheme since: (a) this caller asked, or (b) within the freshness window.
            val since = if (force) asked else now() - FRESH_MS
            if (held.all { s -> before[s]?.let { (it.lastError == null || it.lastError == NOT_FOUND) && (it.lastAttemptAt ?: 0L) >= since } == true }) {
                return@withLock skipped("Checked recently", force, now())
            }
            _state.value = RefreshState.Working
            val result = try {
                val scan = fetch(held)
                val at = now()
                val rows = held.map { s -> merge(s, before[s], scan.outcomes[s] ?: Matcher.Outcome.None, at) }
                dao.upsert(rows)
                RefreshResult.Updated(rows.count { it.lastError == null && it.status == FundPrice.OK }, rows.count { it.status != FundPrice.OK }, at)
            } catch (e: CancellationException) {
                _state.value = RefreshState.Idle
                throw e
            } catch (e: Exception) {
                val at = now()
                val error = describe(e)
                // Keep every stored price; record only that this attempt failed.
                dao.upsert(held.map { s ->
                    (before[s] ?: FundPrice(s, null, null, null, null, null, FundPrice.OK, null, null)).copy(lastAttemptAt = at, lastError = error)
                })
                RefreshResult.Failed(error, at)
            }
            _state.value = RefreshState.Finished(result, now())
            result
        }
    }

    /** A manual refresh always ends in a finished state, so the screen never waits for nothing. */
    private fun skipped(reason: String, force: Boolean, at: Long): RefreshResult =
        RefreshResult.Skipped(reason).also { if (force && _state.value !is RefreshState.Finished) _state.value = RefreshState.Finished(it, at) }

    internal const val NOT_FOUND = "Not found in the latest AMFI file"

    internal fun merge(scheme: String, old: FundPrice?, outcome: Matcher.Outcome, at: Long): FundPrice = when (outcome) {
        is Matcher.Outcome.Matched -> FundPrice(
            scheme, outcome.candidate.code, outcome.candidate.label, outcome.candidate.nav, outcome.candidate.navDate,
            fetchedAt = at, status = FundPrice.OK, lastAttemptAt = at, lastError = null,
        )
        // No confident match now. A price that was matched on an earlier day is kept (it will show as ageing); otherwise there is none.
        else -> {
            val status = if (outcome is Matcher.Outcome.Ambiguous) FundPrice.AMBIGUOUS else FundPrice.UNMATCHED
            if (old?.navText != null) old.copy(lastAttemptAt = at, lastError = NOT_FOUND)
            else FundPrice(scheme, null, null, null, null, null, status, at, null)
        }
    }

    internal fun describe(e: Exception): String = when (e) {
        is Amfi.BadFile -> e.message ?: "AMFI file could not be read"
        is UnknownHostException -> "No connection to AMFI"
        is SocketTimeoutException -> "AMFI took too long to answer"
        is IOException -> "No connection to AMFI"
        else -> "Prices could not be read (${e.javaClass.simpleName})"
    }
}
