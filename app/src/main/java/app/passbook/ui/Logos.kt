package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

/**
 * Who a name refers to, when that is certain. A brand carries the web domain its logo is fetched from.
 * Matching is deliberately strict: a wrong logo is worse than none, so anything uncertain returns null
 * and the caller shows the monogram fallback.
 */
data class Brand(val name: String, val domain: String, val icon: String? = null, val res: Int? = null)

object Brands {
    private val banks = listOf(
        // Bank marks are bundled at 256px. The web's favicons for these banks are 16px and blur when enlarged,
        // and a bundled mark needs no network request.
        "axis" to Brand("Axis Bank", "axisbank.com", res = app.passbook.R.drawable.logo_axis), "hdfc" to Brand("HDFC Bank", "hdfcbank.com", res = app.passbook.R.drawable.logo_hdfc),
        "baroda" to Brand("Bank of Baroda", "bankofbaroda.in", res = app.passbook.R.drawable.logo_bob), "icici" to Brand("ICICI Bank", "icicibank.com", res = app.passbook.R.drawable.logo_icici),
        "state bank" to Brand("State Bank of India", "sbi.co.in", res = app.passbook.R.drawable.logo_sbi), "kotak" to Brand("Kotak Mahindra Bank", "kotak.com"),
        "groww" to Brand("Groww", "groww.in", res = app.passbook.R.drawable.logo_groww),
    )

    /** The institution behind an account name such as "Axis Bank Card". */
    fun bank(accountName: String?): Brand? = accountName?.lowercase()?.let { n -> banks.firstOrNull { n.contains(it.first) }?.second }

    val gmail = Brand("Gmail", "gmail.com", icon = "https://www.gstatic.com/images/branding/product/2x/gmail_2020q4_96dp.png")

    /** Merchants are matched on whole words of the payee name. Extend the table in MerchantBrands.kt. */
    fun merchant(payee: String?): Brand? = MerchantBrands.match(payee)
}

/**
 * A square logo tile. Shows the brand's icon when one is known and loads; otherwise a monogram
 * of [fallback] on a neutral tile, so every row has the same shape whether or not a logo exists.
 */
@Composable
fun Logo(brand: Brand?, fallback: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val c = LocalPb.current
    if (brand?.res != null) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(brand.res), contentDescription = brand.name, contentScale = ContentScale.Fit,
            modifier = modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Color.White),
        )
        return
    }
    var loaded by remember(brand) { mutableStateOf(false) }
    // A name with no logo gets a colour of its own, always the same one, so a list of payees is told apart at a glance.
    val known = fallback.any { it.isLetterOrDigit() }
    val hue = PbData.hues(c).let { it[Math.floorMod(fallback.trim().lowercase().hashCode(), it.size)] }
    Box(modifier.size(size).clip(RoundedCornerShape(size / 4)).background(if (loaded) Color.White else if (known) hue.copy(alpha = 0.18f) else c.surfaceRaised), contentAlignment = Alignment.Center) {
        if (!loaded) {
            val letters = fallback.trim().split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
            T(letters, PbType.label.copy(fontSize = (size.value * 0.34f).sp, letterSpacing = 0.sp, fontWeight = FontWeight.Bold), if (known) hue else c.inkMuted)
        }
        if (brand != null) {
            AsyncImage(
                model = brand.icon ?: "https://www.google.com/s2/favicons?domain=${brand.domain}&sz=128",
                contentDescription = brand.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(if (brand.icon != null) size / 6 else 0.dp),
                onSuccess = { loaded = true }, onError = { loaded = false },
            )
        }
    }
}
