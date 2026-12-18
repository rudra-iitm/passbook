package app.passbook.ui.motion

import androidx.compose.runtime.Composable

/** The motion playground exists only in debug builds; here there is none, and the "motion" route is never registered. */
internal val motionPlayground: (@Composable (onBack: () -> Unit) -> Unit)? = null
