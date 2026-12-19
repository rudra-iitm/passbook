package app.passbook.ui.orb

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.passbook.ui.LocalPb
import app.passbook.ui.reducedMotion

/**
 * The assistant's orb: a soft lobed form of fused, translucent bubble volumes with fine striations, a bright rim and colour
 * sweeping round it, that shows what the assistant is doing
 * ([state]). It has no container of its own; it draws on a transparent ground inside [size].
 *
 * Every change is continuous: a new [state], [palette], [intensity] or [speed] only moves targets, and the orb travels there on
 * springs. The frame clock is read only while drawing, so a running orb redraws without recomposing anything. It stops its frame
 * loop when it leaves the screen, when the screen is not resumed, and when [paused]; with animations removed in the system's
 * settings it draws one still frame and shows its state by colour and brightness alone.
 *
 * @param level For [OrbMood.Listening]: the input level, 0..1, read once per frame.
 * @param contentDescription What TalkBack reads; without one the orb is decorative (the usual case inside a labelled button).
 */
@Composable
fun AssistantOrb(
    state: OrbMood,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    palette: OrbPalette = rememberOrbPalette(),
    intensity: Float = 1f,
    speed: Float = 1f,
    level: () -> Float = { 0f },
    paused: Boolean = false,
    contentDescription: String? = null,
) = OrbCanvas(state, modifier, size, palette, intensity, speed, level, paused, contentDescription)

/**
 * The orb's palette for the current theme. While the page light turns ([app.passbook.ui.motion.LiveAccent]) the orb takes the
 * light's colour, with the colour coming after it as its accent, and eases to each new step; with the light still it leans toward
 * [tone] (a tab's tone) when one is given.
 */
@Composable
fun rememberOrbPalette(tone: Color? = null): OrbPalette {
    val c = LocalPb.current
    val s = app.passbook.ui.motion.LiveAccent.step.intValue
    return remember(c, tone, s) {
        if (s < 0) OrbPalette.fromTheme(c, tone)
        else app.passbook.ui.motion.LiveAccent.run { OrbPalette.fromTheme(c, wash(c, s), wash(c, s + 2 * STEPS_PER_HUE)) }
    }
}

@Composable
private fun OrbCanvas(
    state: OrbMood, modifier: Modifier, size: Dp, palette: OrbPalette, intensity: Float, speed: Float, level: () -> Float,
    paused: Boolean, contentDescription: String?,
) {
    val engine = remember { OrbEngine() }
    androidx.compose.runtime.DisposableEffect(engine) { onDispose { engine.release() } }
    val still = reducedMotion()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val running = OrbMotion.shouldAnimate(lifecycle.isAtLeast(Lifecycle.State.RESUMED), paused, still)
    // While animating, the hosting View asks for a normal (~60 Hz) frame rate; see FrameRateVotes for why.
    val host = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(host, running) {
        if (!running || !FrameRateVotes.applies(android.os.Build.VERSION.SDK_INT)) return@DisposableEffect onDispose { }
        val votes = hostVotes.getOrPut(host) { FrameRateVotes() }
        votes.start(host.requestedFrameRate)?.let { host.requestedFrameRate = it }
        onDispose { votes.stop()?.let { host.requestedFrameRate = it } }
    }
    val frame = remember { mutableLongStateOf(0L) }
    // At rest the orb's motion is slow enough that half the frames show nothing new, so it draws about 30 times a second and the
    // main thread sleeps between; pressed or in any other mood it runs at the display's rate.
    val idle = rememberUpdatedState(state == OrbMood.Idle)
    LaunchedEffect(running, engine) {
        if (!running) return@LaunchedEffect
        engine.resetClock()
        while (true) {
            withFrameNanos { frame.longValue = it }
            if (idle.value) kotlinx.coroutines.delay(IDLE_FRAME_MS)
        }
    }
    // Read in the draw phase only: a change redraws the orb, it never recomposes it or its parent.
    val mood = rememberUpdatedState(state)
    val pal = rememberUpdatedState(palette)
    val inten = rememberUpdatedState(intensity)
    val spd = rememberUpdatedState(speed)
    val lvl = rememberUpdatedState(level)
    val described = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription; role = Role.Image } else Modifier
    Spacer(
        modifier.size(size).then(described).graphicsLayer().drawBehind {
            val now = frame.longValue
            drawIntoCanvas {
                engine.render(it.nativeCanvas, this.size.width, this.size.height, pal.value, mood.value, inten.value, spd.value, lvl.value, now, still)
            }
        },
    )
}

/** The pause between an idle orb's frames: with a frame's own time, about 30 frames a second. */
private const val IDLE_FRAME_MS = 25L

/** Each host View's frame-rate requests from the orbs on it (main thread only; weak, so a destroyed View is not kept). */
private val hostVotes = java.util.WeakHashMap<android.view.View, FrameRateVotes>()
