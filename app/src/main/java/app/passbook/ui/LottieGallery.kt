package app.passbook.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.LottieConstants
import com.airbnb.lottie.compose.animateLottieCompositionAsState
import com.airbnb.lottie.compose.rememberLottieComposition

/** Plays one bundled animation. It loops unless [once]; with the phone's animations off it holds its last frame. */
@Composable
fun Motion(res: Int, modifier: Modifier = Modifier, size: Dp = 160.dp, once: Boolean = false) {
    val composition by rememberLottieComposition(LottieCompositionSpec.RawRes(res))
    val still = reducedMotion()
    val progress by animateLottieCompositionAsState(composition, isPlaying = !still, iterations = if (once) 1 else LottieConstants.IterateForever)
    LottieAnimation(composition, { if (still) 1f else progress }, modifier.size(size))
}

/** The candidate animations side by side, for choosing. Reached only by a debug link. */
@Composable
fun LottieGalleryScreen(onBack: () -> Unit) {
    val c = LocalPb.current
    val all = listOf(
        "1 Connect" to app.passbook.R.raw.lottie_connect, "2 Mail" to app.passbook.R.raw.lottie_mail, "3 Reading" to app.passbook.R.raw.lottie_read,
        "4 Sync" to app.passbook.R.raw.lottie_sync, "5 Upload" to app.passbook.R.raw.lottie_upload, "6 Done" to app.passbook.R.raw.lottie_done,
    )
    Screen(c.toneNeutral, "Animations", root = false, onBack = onBack) {
        all.chunked(2).forEachIndexed { i, pair ->
            item(key = "row-$i") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PbSpace.s3)) {
                    pair.forEach { (name, res) ->
                        Card(Modifier.weight(1f)) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Motion(res, Modifier.aspectRatio(1f), size = 150.dp)
                                T(name, PbType.bodyStrong)
                            }
                        }
                    }
                }
            }
        }
    }
}
