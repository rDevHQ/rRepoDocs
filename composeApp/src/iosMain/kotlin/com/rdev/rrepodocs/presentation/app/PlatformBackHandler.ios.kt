package com.rdev.rrepodocs.presentation.app

import androidx.compose.runtime.Composable

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // iOS navigation is driven by the app UI; there is no system back gesture to intercept.
}
