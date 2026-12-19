package app.passbook.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A short confirmation ("Saved 36 transactions"), floating as a pill above the bar, after the ones Gemini floats above its composer.
 * It replaces Android's system toast, which is drawn in the system's style, in the wrong place for a page with a floating bar, and
 * is cut off on recent Android versions after two lines.
 *
 * One at a time: a new message replaces the one showing, which is what a person acting quickly wants to read.
 */
object PbToast {
    /** What is showing and a count, so the same words said twice still show twice. */
    data class Shown(val text: String, val n: Long)

    private val state = MutableStateFlow<Shown?>(null)
    val shown: StateFlow<Shown?> = state
    private var count = 0L

    /** Shows [text]. Safe from any thread. */
    fun show(text: String) { state.value = Shown(text, ++count) }

    internal fun clear(n: Long) { if (state.value?.n == n) state.value = null }

    /** How long a message stays: long enough to read at a steady pace, never under two and a half seconds. */
    fun holdMillis(text: String): Long = (2500L + text.length * 35L).coerceAtMost(6000L)
}

/**
 * Where [PbToast]s appear: over everything, above the floating bar. It rises on the spatial spring and fades, and is spoken as it
 * appears. With animations removed it simply appears and goes.
 */
@Composable
fun ToastHost(modifier: Modifier = Modifier) {
    val c = LocalPb.current
    val shown by PbToast.shown.collectAsStateWithLifecycle()
    val calm = reducedMotion()
    LaunchedEffect(shown) { shown?.let { delay(PbToast.holdMillis(it.text)); PbToast.clear(it.n) } }
    AnimatedContent(
        shown, modifier,
        transitionSpec = {
            if (calm) fadeIn(androidx.compose.animation.core.snap()) togetherWith fadeOut(androidx.compose.animation.core.snap())
            else (fadeIn(PbMotion.effects()) + slideInVertically(PbMotion.spatial()) { it / 2 }) togetherWith (fadeOut(PbMotion.effectsFast()) + slideOutVertically(PbMotion.spatialFast()) { it / 3 })
        },
        contentAlignment = Alignment.BottomCenter, label = "toast",
    ) { now ->
        if (now == null) Box(Modifier) else Box(
            Modifier.padding(horizontal = PbSpace.s5).widthIn(max = 480.dp).heightIn(min = 44.dp)
                .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.3f), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(CircleShape).background(c.bar).announced().padding(horizontal = PbSpace.s5, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) { T(now.text, PbType.control, c.ink, maxLines = 3) }
    }
}
