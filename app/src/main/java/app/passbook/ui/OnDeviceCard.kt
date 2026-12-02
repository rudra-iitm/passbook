package app.passbook.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.passbook.ai.OnDevice
import com.google.mlkit.genai.common.DownloadStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * What this phone's own model can do for the app, said as it is: ready, fetchable, fetching, or absent. The model is the phone's
 * (Gemini Nano, kept by Android's AICore), so the app can only ask for it; it never ships or stores one itself.
 */
@Composable
fun OnDeviceCard() {
    val c = LocalPb.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<OnDevice.State?>(null) }
    var progress by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var fraction by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) { state = OnDevice.state() }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T("On-device Gemini", PbType.heading)
                T(when (state) {
                    null -> "Checking"
                    OnDevice.State.Ready -> "Ready on this phone"
                    OnDevice.State.Downloadable -> "Available for this phone, not downloaded yet"
                    OnDevice.State.Downloading -> progress ?: "Downloading"
                    OnDevice.State.Unavailable -> "Not available on this phone"
                }, PbType.caption, if (state == OnDevice.State.Ready) c.gain else c.inkMuted)
            }
            InfoButton("On-device Gemini", listOf(
                "Some phones (recent Pixels and others) carry Gemini Nano, a small model that runs on the phone. When it is ready, Passbook uses it for two things: wording the summary at the top of Home, and reading a bank email when Gemini cloud cannot be reached.",
                "Nothing it reads or writes leaves the phone. It answers only while Passbook is open on screen, so background syncs do not use it.",
                "Its answers are checked the same way as any other reader's: an amount must be printed in the email, and a summary may only repeat figures from your ledger.",
                "Without it the app works the same, with exact rules and plain wording in its place.",
            ))
        }
        when (state) {
            OnDevice.State.Downloadable -> {
                Gap(PbSpace.s3)
                T("The model is downloaded and kept by Android, not by Passbook, and is shared with other apps that use it. It is large; Wi-Fi is best.", PbType.caption, c.inkMuted)
                Gap(PbSpace.s3)
                PrimaryButton("Download", onClick = {
                    state = OnDevice.State.Downloading; failed = null
                    scope.launch {
                        try {
                            var total = 0L
                            OnDevice.download().collect { s ->
                                when (s) {
                                    is DownloadStatus.DownloadStarted -> { total = s.bytesToDownload; progress = "Downloading"; fraction = null }
                                    is DownloadStatus.DownloadProgress -> { fraction = if (total > 0) (s.totalBytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else null; progress = if (total > 0) "Downloading, ${(s.totalBytesDownloaded * 100 / total).coerceIn(0, 100)}%" else "Downloading" }
                                    is DownloadStatus.DownloadCompleted -> state = OnDevice.State.Ready
                                    is DownloadStatus.DownloadFailed -> { failed = "The download did not finish. Try again on Wi-Fi."; state = OnDevice.State.Downloadable }
                                }
                            }
                            if (state == OnDevice.State.Downloading) state = OnDevice.state()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { failed = "The download could not start."; state = OnDevice.state() }
                    }
                })
            }
            // The app's one row of coins: it pulses until Android says how large the download is, then lights as the bytes arrive.
            OnDevice.State.Downloading -> { Gap(PbSpace.s3); WorkArc(fraction, app.passbook.ui.workflow.Mark.Gemini, app.passbook.ui.workflow.OpState.Running, progress ?: "Downloading", Modifier.align(Alignment.CenterHorizontally), width = 168.dp) }
            else -> {}
        }
        failed?.let { Gap(PbSpace.s3); Banner("Not downloaded.", it) }
    }
}
