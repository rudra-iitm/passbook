package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
        "state bank" to Brand("State Bank of India", "sbi.co.in", res = app.passbook.R.drawable.logo_sbi), "kotak" to Brand("Kotak Mahindra Bank", "kotakmf.com"),
        "groww" to Brand("Groww", "groww.in", res = app.passbook.R.drawable.logo_groww),
        // The rest come from the icon service. Each domain was checked to serve an icon of at least 32px; banks whose
        // site serves only a 16px icon are left out and show their initials.
        "indusind" to Brand("IndusInd Bank", "indusind.com"), "idfc" to Brand("IDFC First Bank", "idfcfirstbank.com"), "canara" to Brand("Canara Bank", "canarabank.com"),
        "au small" to Brand("AU Small Finance Bank", "aubank.in"), "rbl" to Brand("RBL Bank", "rblbank.com"), "hsbc" to Brand("HSBC", "hsbc.co.in"),
        "standard chartered" to Brand("Standard Chartered", "sc.com"), "american express" to Brand("American Express", "americanexpress.com"), "amex" to Brand("American Express", "americanexpress.com"),
        "dbs" to Brand("DBS Bank", "dbs.com"), "paytm" to Brand("Paytm", "paytm.com"),
        "federal" to Brand("Federal Bank", "federalbank.co.in", res = app.passbook.R.drawable.logo_federal),
    )

    /**
     * Fund houses, matched on how a scheme name begins ("Parag Parikh Flexi Cap Fund" is PPFAS). Where the fund house shares its
     * bank's mark, the bundled bank mark is used. Each domain was checked to serve an icon of at least 24px; houses whose site
     * serves less (UTI, Mirae, Franklin, Sundaram, Aditya Birla) have their mark bundled instead.
     */
    private val funds = listOf(
        "parag parikh" to Brand("PPFAS Mutual Fund", "amc.ppfas.com"), "ppfas" to Brand("PPFAS Mutual Fund", "amc.ppfas.com"),
        "hdfc" to Brand("HDFC Mutual Fund", "hdfcfund.com"), "sbi" to Brand("SBI Mutual Fund", "sbimf.com", res = app.passbook.R.drawable.logo_sbi),
        "icici prudential" to Brand("ICICI Prudential Mutual Fund", "www.icicipruamc.com"), "nippon" to Brand("Nippon India Mutual Fund", "mf.nipponindiaim.com"),
        "axis" to Brand("Axis Mutual Fund", "axismf.com"), "kotak" to Brand("Kotak Mutual Fund", "kotakmf.com"), "motilal oswal" to Brand("Motilal Oswal Mutual Fund", "motilaloswalmf.com"),
        "quant" to Brand("quant Mutual Fund", "quantmutual.com"), "dsp" to Brand("DSP Mutual Fund", "dspim.com"), "aditya birla" to Brand("Aditya Birla Sun Life Mutual Fund", "adityabirlacapital.com", res = app.passbook.R.drawable.logo_absl),
        "uti" to Brand("UTI Mutual Fund", "utimf.com", res = app.passbook.R.drawable.logo_uti), "mirae" to Brand("Mirae Asset Mutual Fund", "miraeassetmf.co.in", res = app.passbook.R.drawable.logo_mirae),
        "franklin" to Brand("Franklin Templeton Mutual Fund", "franklintempletonindia.com", res = app.passbook.R.drawable.logo_franklin), "sundaram" to Brand("Sundaram Mutual Fund", "sundarammutual.com", res = app.passbook.R.drawable.logo_sundaram),
        "tata" to Brand("Tata Mutual Fund", "tatamutualfund.com"), "bandhan" to Brand("Bandhan Mutual Fund", "bandhanmutual.com"), "canara robeco" to Brand("Canara Robeco Mutual Fund", "canararobeco.com"),
        "edelweiss" to Brand("Edelweiss Mutual Fund", "edelweissmf.com"), "invesco" to Brand("Invesco Mutual Fund", "invescomutualfund.com"), "navi" to Brand("Navi Mutual Fund", "navi.com"),
        "zerodha" to Brand("Zerodha Fund House", "zerodhafundhouse.com"), "groww" to Brand("Groww Mutual Fund", "groww.in", res = app.passbook.R.drawable.logo_groww),
        "pgim" to Brand("PGIM India Mutual Fund", "pgim.com"), "lic" to Brand("LIC Mutual Fund", "licmf.com"), "bajaj finserv" to Brand("Bajaj Finserv Mutual Fund", "bajajamc.com"),
        "mahindra manulife" to Brand("Mahindra Manulife Mutual Fund", "mahindramanulife.com"), "whiteoak" to Brand("WhiteOak Capital Mutual Fund", "whiteoakamc.com"), "hsbc" to Brand("HSBC Mutual Fund", "assetmanagement.hsbc.co.in"),
    )

    /** The fund house behind a scheme name; null when the name does not begin with one that is known. */
    fun fund(scheme: String?): Brand? {
        val words = scheme?.lowercase()?.split(Regex("[^a-z0-9]+"))?.filter { it.isNotEmpty() } ?: return null
        return funds.firstOrNull { (phrase, _) -> phrase.split(" ").let { p -> words.size >= p.size && words.subList(0, p.size) == p } }?.second
    }

    /** The institution behind an account name such as "Axis Bank Card". */
    fun bank(accountName: String?): Brand? = accountName?.lowercase()?.let { n -> banks.firstOrNull { n.contains(it.first) }?.second }

    val gmail = Brand("Gmail", "gmail.com", icon = "https://www.gstatic.com/images/branding/product/2x/gmail_2020q4_96dp.png")

    /** Merchants are matched on whole words of the payee name. Extend the table in MerchantBrands.kt. */
    fun merchant(payee: String?): Brand? = MerchantBrands.match(payee)
}

/** What a logo tile draws, decided apart from the drawing ([LogoShown.of]) so it is tested. */
internal sealed interface LogoShown {
    /** The name's initials on its colour: no brand is known, or logos are switched off. */
    object Initials : LogoShown

    /** A mark that ships inside the app. */
    data class Bundled(val res: Int) : LogoShown

    /** An icon asked of the web. The initials show until it arrives and stay if it never does. [own] is the brand's own artwork, set in from the tile's edge. */
    data class Fetched(val url: String, val own: Boolean) : LogoShown

    companion object {
        /**
         * The switch in Settings is about the web: with it off nothing is asked of any server. A mark that ships inside the app
         * asks nothing, so it is drawn whatever the switch says, and a new install (where the switch is off) still shows the
         * banks it knows by their marks. Every other brand is initials until the owner lets logos be fetched. So with the
         * switch off one fund house can show its mark beside another's initials; the setting's own words say why.
         */
        fun of(brand: Brand?, logosOn: Boolean): LogoShown = when {
            brand == null -> Initials
            brand.res != null -> Bundled(brand.res)
            !logosOn -> Initials
            else -> Fetched(brand.icon ?: "https://www.google.com/s2/favicons?domain=${brand.domain}&sz=128", own = brand.icon != null)
        }
    }
}

/**
 * A square logo tile. Shows the brand's icon when one is known, logos are switched on and it loads; otherwise a monogram
 * of [fallback] on a neutral tile, so every row has the same shape whether or not a logo exists. [tint], when given, is the
 * monogram's colour in place of the one [fallback]'s name gives (a brand's own colour); on the light page it is deepened to read.
 *
 * Drawn and not spoken: a logo almost always sits beside the name it stands for, and a screen reader would say that name twice, or
 * read out the monogram's two letters. Give [says] in the rare place a logo stands alone with no name beside it.
 */
@Composable
fun Logo(brand: Brand?, fallback: String, size: Dp = 40.dp, modifier: Modifier = Modifier, tint: Color? = null, says: String? = null) {
    val c = LocalPb.current
    val logosOn by Profile.webLogos.collectAsState()
    val shown = remember(brand, logosOn) { LogoShown.of(brand, logosOn) }
    val spoken = if (says == null) Modifier.unspoken() else Modifier.says(says)
    if (shown is LogoShown.Bundled) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(shown.res), contentDescription = null, contentScale = ContentScale.Fit,
            modifier = modifier.size(size).clip(RoundedCornerShape(size / 4)).background(Color.White).then(spoken),
        )
        return
    }
    // Forgotten when the switch changes: a logo that had loaded must not leave a blank white tile behind once logos are off.
    var loaded by remember(brand, logosOn) { mutableStateOf(false) }
    // A name with no logo gets a colour of its own, always the same one, so a list of payees is told apart at a glance.
    val known = fallback.any { it.isLetterOrDigit() }
    val hue = tint?.let { if (c === InkColors) it else androidx.compose.ui.graphics.lerp(it, Color.Black, 0.3f) } ?: PbData.hueFor(fallback, c)
    Box(modifier.size(size).clip(RoundedCornerShape(size / 4)).background(if (loaded) Color.White else if (known) hue.copy(alpha = 0.18f) else c.surfaceRaised).then(spoken), contentAlignment = Alignment.Center) {
        if (!loaded) {
            val letters = fallback.trim().split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
            T(letters, PbType.label.copy(fontSize = (size.value * 0.34f).sp, letterSpacing = 0.sp, fontWeight = FontWeight.Bold), if (known) hue else c.inkMuted)
        }
        if (shown is LogoShown.Fetched) {
            AsyncImage(
                model = shown.url, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(if (shown.own) size / 6 else 0.dp),
                onSuccess = { loaded = true }, onError = { loaded = false },
            )
        }
    }
}
