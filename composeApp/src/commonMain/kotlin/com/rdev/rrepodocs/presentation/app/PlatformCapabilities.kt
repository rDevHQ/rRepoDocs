package com.rdev.rrepodocs.presentation.app

/**
 * True when the platform ships a real local Markdown folder picker. The picker is desktop-only, so
 * Android and iOS must not show an action that cannot do anything.
 */
expect val supportsLocalFolderPicker: Boolean
