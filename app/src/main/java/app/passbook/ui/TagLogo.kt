package app.passbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.passbook.data.TxnRow

/** The brand whose logo [name] shows ([TagStore.brandOf]): the owner's choice in its style, else the brand its name names. */
@Composable
internal fun tagBrand(name: String): Brand? {
    val styles by TagStore.styles.collectAsStateWithLifecycle()
    val style = styles[name.lowercase()]
    return remember(name, style) { TagStore.brandOf(name, style) }
}

/** A brand lent by a tag or title, drawn as a logo tile: its icon, else its initials in its own colour. */
@Composable
internal fun LentLogo(brand: Brand, size: Dp, modifier: Modifier = Modifier) =
    Logo(brand, brand.name, size, modifier, tint = BrandLook.colour(brand)?.let { Color(it) })

/** A tag's mark at icon size, on its chips: the brand's logo when the tag shows one, else its glyph in its colour. */
@Composable
internal fun TagIcon(name: String, size: Dp) {
    val brand = tagBrand(name)
    if (brand != null) LentLogo(brand, size) else LineIcon(tagGlyph(name), tagHue(name), size)
}

/**
 * Which mark a transaction's row carries ([RowLabel.mark]), from the owner's title, tags and subcategory as they stand. [label] is the
 * row's purpose naming when the list is by purpose, else null. Worked out again only when one of those changes, not on every frame.
 */
@Composable
internal fun rowMark(row: TxnRow, label: RowLabel.Label?): RowLabel.Mark {
    val extras by TxnExtras.all.collectAsStateWithLifecycle()
    val book by app.passbook.data.Categories.book.collectAsStateWithLifecycle()
    val styles by TagStore.styles.collectAsStateWithLifecycle()
    val x = extras[row.id]
    val sub = book.parentOf(row.categoryId)?.let { book.name(row.categoryId) }
    val purposeNamed = label != null && label.source != RowLabel.Source.Payee
    return remember(row.payee, x?.title, x?.tags, sub, purposeNamed, styles) {
        RowLabel.mark(Brands.merchant(row.payee), x?.title, x?.tags.orEmpty(), sub, label) { TagStore.brandOf(it, styles[it.lowercase()]) }
    }
}

/** A row's logo tile for [mark] (not [RowLabel.Mark.Purpose]): the brand's logo with the right fallback, or the payee's monogram. */
@Composable
internal fun MarkLogo(row: TxnRow, mark: RowLabel.Mark, size: Dp, modifier: Modifier = Modifier) {
    val payee = row.payee ?: "?"
    val tile = (mark as? RowLabel.Mark.Logo)?.tile(payee) ?: RowLabel.Tile(null, payee, null)
    Logo(tile.brand, tile.fallback, size, modifier, tint = tile.tint?.let { Color(it) })
}

/** A tag's mark in a circle on its colour, or its brand's logo tile: on the tags list, Home's pinned tag and Ask's answers. */
@Composable
internal fun TagMarkTile(name: String, size: Dp) {
    val brand = tagBrand(name)
    if (brand != null) { LentLogo(brand, size); return }
    val hue = tagHue(name)
    Box(Modifier.size(size).clip(CircleShape).background(hue.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { LineIcon(tagGlyph(name), hue, size * 0.56f) }
}
