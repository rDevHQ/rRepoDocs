package com.rdev.rrepodocs.presentation.app

import androidx.compose.runtime.Composable

/**
 * Handles the platform back gesture. Only Android has a system back action today; desktop and iOS
 * use the no-op actual so callers can stay common.
 */
@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)
