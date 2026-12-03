package app.passbook.ui.orb

import androidx.compose.runtime.Composable

/** The orb gallery exists only in debug builds; here there is none, and the "orbs" route is never registered. */
internal val orbGallery: (@Composable (onBack: () -> Unit) -> Unit)? = null
