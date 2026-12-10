package com.flowgen.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Native browser chrome only: never restyles the TikTok page, login or CAPTCHA. */
internal val TikTokBrowserColors = darkColorScheme(
    primary = Color(0xFF39E4DB),
    onPrimary = Color(0xFF00201E),
    background = Color(0xFF09090B),
    onBackground = Color(0xFFF4F4F7),
    surface = Color(0xFF17171C),
    onSurface = Color(0xFFF4F4F7),
    surfaceVariant = Color(0xFF24242D),
    onSurfaceVariant = Color(0xFFC5C5D0),
)

/**
 * A color scheme alone does not provide LocalContentColor. A standalone Activity
 * can otherwise render plain Text in inherited black on its dark background.
 * The root Surface supplies both background and foreground, including error UI.
 */
@Composable
internal fun TikTokBrowserTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = TikTokBrowserColors) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
            contentColor = MaterialTheme.colorScheme.onBackground,
            content = content,
        )
    }
}

@Composable
internal fun TikTokBrowserReplyCard(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurface,
        content = content,
    )
}

@Composable
internal fun TikTokBrowserUnavailable(message: String, onClose: () -> Unit) {
    TikTokBrowserTheme {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp)) {
            Text(message)
            Button(onClick = onClose) { Text("Tutup") }
        }
    }
}
