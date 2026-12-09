package com.crudocam.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

@Composable
internal fun CrudoCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = RawAmber,
            onPrimary = Ink,
            background = Ink,
            onBackground = Bone,
            surface = Charcoal,
            onSurface = Bone,
            surfaceVariant = Charcoal,
            onSurfaceVariant = Bone,
        ),
        content = content,
    )
}
