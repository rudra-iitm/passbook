package app.passbook.ui

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.ai.Brief
import app.passbook.ai.BriefFacts
import app.passbook.ai.OnDevice
import kotlinx.coroutines.flow.MutableStateFlow

/** What the summary card shows: the words, whether the phone's model chose them, and whether it is choosing right now. */
data class BriefShown(val text: String, val byModel: Boolean, val writing: Boolean)

/**
 * Keeps the Home summary. The exact wording is shown at once. If Gemini Nano is ready, it is asked once per set of facts to
 * rephrase them; an answer that passes [Brief.accept] replaces the exact wording and is remembered, so the model is not asked
 * again until the figures change. Any refusal, timeout or failed check leaves the exact wording in place.
 */
object BriefWriter {
    val shown = MutableStateFlow<BriefShown?>(null)
    private const val PREFS = "passbook-brief"
    private var askedFor: Int? = null

    suspend fun show(context: Context, facts: BriefFacts) {
        val plain = Brief.plain(facts)
        val key = facts.hashCode()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val kept = prefs.getString("text", null)?.takeIf { prefs.getInt("key", 0) == key }?.let { Brief.accept(it, facts) }
        if (kept != null) { shown.value = BriefShown(kept, byModel = true, writing = false); return }
        shown.value = BriefShown(plain, byModel = false, writing = false)
        if (askedFor == key || !Brief.worthAsking(facts) || !OnDevice.usable()) return
        askedFor = key
        shown.value = BriefShown(plain, byModel = false, writing = true)
        try {
            val answer = OnDevice.ask(Brief.SYSTEM, Brief.prompt(facts), maxOutputTokens = 120, timeoutMs = 20_000, temperature = 0.3f)
            val text = (answer as? OnDevice.Text)?.let { Brief.accept(it.text, facts) }
            if (text != null) {
                prefs.edit().putInt("key", key).putString("text", text).apply()
                shown.value = BriefShown(text, byModel = true, writing = false)
            } else {
                // A refusal that may pass (busy, timed out) is worth one more try the next time Home is opened.
                if (answer is OnDevice.Refused && OnDevice.worthRetrying(answer.why)) askedFor = null
                shown.value = BriefShown(plain, byModel = false, writing = false)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            askedFor = null   // interrupted, not answered: ask again the next time Home shows these figures
            throw e
        } finally {
            // Leaving Home mid-answer cancels the request; the card must not be left saying it is still writing.
            shown.value?.takeIf { it.writing }?.let { shown.value = it.copy(writing = false) }
        }
    }
}

/**
 * The month in two sentences, set as a paragraph on the page rather than in a card: it is the one thing on Home meant to be read
 * rather than scanned, and the boxes around it are for figures. While the phone's model is choosing words a band of light crosses
 * the text, and only for as long as something is actually being written.
 */
@Composable
fun BriefCard(facts: BriefFacts?, title: String) {
    val c = LocalPb.current
    val context = LocalContext.current.applicationContext
    val shown by BriefWriter.shown.collectAsStateWithLifecycle()
    LaunchedEffect(facts) { if (facts != null) BriefWriter.show(context, facts) }
    val s = shown ?: return
    val calm = reducedMotion()
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth().padding(start = PbSpace.s1, top = PbSpace.s3, bottom = PbSpace.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(title, Modifier.weight(1f))
            InfoButton("About this summary", listOf(
                "Every figure here is worked out from your transactions: the same numbers as the cards below.",
                "On phones with Gemini Nano, the wording is written on the phone itself. Nothing is sent anywhere to produce it.",
                "Before the phone's wording is shown, each amount in it is checked against your ledger. If any check fails, you see the plain wording instead.",
            ), Modifier.padding(start = PbSpace.s2))
        }
        AnimatedContent(s.text, transitionSpec = { fadeIn(tween(PbMotion.medium)) togetherWith fadeOut(tween(PbMotion.short)) }, label = "brief") { text ->
            T(text, PbType.lead, modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.then(if (s.writing && !calm) Modifier.sweep(c.accent, c.gain) else Modifier))
        }
        if (s.byModel || s.writing) Row(Modifier.padding(top = PbSpace.s3), verticalAlignment = Alignment.CenterVertically) {
            T(if (s.writing) "Writing on this phone" else "Worded on this phone by Gemini Nano", PbType.caption, c.inkMuted, maxLines = 1)
        }
    }
}

/** A soft band of two colours travelling left to right across whatever it is applied to. */
@Composable
private fun Modifier.sweep(a: Color, b: Color): Modifier {
    val t by rememberInfiniteTransition(label = "sweep").animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "x")
    return graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val x = size.width * t; val w = size.width * 0.35f
        drawRect(Brush.horizontalGradient(listOf(Color.Transparent, a.copy(alpha = 0.55f), b.copy(alpha = 0.55f), Color.Transparent), startX = x - w, endX = x + w),
            topLeft = Offset.Zero, size = size, blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop)
    }
}
