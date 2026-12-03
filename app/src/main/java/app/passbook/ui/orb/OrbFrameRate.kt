package app.passbook.ui.orb

/**
 * Keeps the screen's frame rate up while an orb animates.
 *
 * From Android 15 the toolkit votes a frame rate for each window from its Views ("View voting", see
 * developer.android.com/develop/ui/views/animations/adaptive-refresh-rate and AOSP View#calculateFrameRateCategory /
 * ViewRootImpl#setPreferredFrameRateCategory): a View votes only when it redraws, by default from its size (small Views vote LOW),
 * whether its updates look intermittent, or nothing at all when idle; the window's category goes to SurfaceFlinger, which may
 * run the app below the display rate. On the owner's Pixel 10 (SDK 37, 60 Hz under Battery Saver) the idle orb drew at 30 fps
 * with no missed deadlines: the app was simply given every other vsync.
 *
 * While an orb animates, its host View asks explicitly for [NORMAL] (about 60 Hz): an explicit category takes precedence over
 * every size, intermittency and idle rule (View#votePreferredFrameRate). NORMAL rather than HIGH: a slow, soft form gains nothing
 * visible from 120 Hz and would cost battery. When the last orb on a View stops, the View's previous request is restored, so
 * the rest of the app keeps the platform's own voting.
 */
internal class FrameRateVotes {
    private var count = 0
    private var saved = Float.NaN

    /** An orb on this View starts animating. Returns the value to request now, or null to leave the View as it is. */
    fun start(current: Float): Float? {
        if (count++ == 0) { saved = current; return NORMAL }
        return null
    }

    /** An orb on this View stops. Returns the value to restore now (the View's own, saved at the first start), or null. */
    fun stop(): Float? {
        if (count == 0) return null
        if (--count == 0) return saved
        return null
    }

    companion object {
        /** View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL. */
        const val NORMAL = -3f
        /** View#setRequestedFrameRate exists from API 35. */
        @androidx.annotation.ChecksSdkIntAtLeast(api = 35, parameter = 0)
        fun applies(sdk: Int): Boolean = sdk >= 35
    }
}
