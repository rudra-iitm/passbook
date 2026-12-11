package app.passbook.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull

/**
 * What a screen reader makes of a page, worked out from the tree Compose hands it (the unmerged one, as the phone's accessibility
 * service gets it). A stop is a place a swipe lands: a control or a group read as one, or words standing on their own. At a stop,
 * the description set on it is what is said; with none, its own text and then everything inside it that is not a stop itself. What
 * sits under something that clears its contents is never reached.
 *
 * This follows how TalkBack reads a Compose page; it is a model of it for tests, not TalkBack itself.
 */
internal object Heard {
    /** Every stop under [root], in the order they are met. */
    fun stops(root: SemanticsNode): List<SemanticsNode> {
        val out = ArrayList<SemanticsNode>()
        fun walk(n: SemanticsNode, inside: Boolean) {
            val one = n.config.isMergingSemanticsOfDescendants
            val speaks = n.config.contains(SemanticsProperties.ContentDescription) || n.config.contains(SemanticsProperties.Text)
            if (one || (speaks && !inside)) out += n
            if (!n.config.isClearingSemantics) n.children.forEach { walk(it, inside || one) }
        }
        walk(root, false)
        return out
    }

    /** What is said at [stop]. */
    fun at(stop: SemanticsNode): String {
        val named = stop.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(", ").orEmpty()
        if (named.isNotEmpty()) return named
        val own = stop.config.getOrNull(SemanticsProperties.Text)?.joinToString(", ") { it.text }.orEmpty()
        val within = if (stop.config.isClearingSemantics) emptyList() else stop.children.filter { !it.config.isMergingSemanticsOfDescendants }.map(::at)
        return (listOf(own) + within).filter { it.isNotBlank() }.joinToString(", ")
    }

    /** Every stop under [root] as it is said. */
    fun all(root: SemanticsNode): List<String> = stops(root).map(::at)
}
