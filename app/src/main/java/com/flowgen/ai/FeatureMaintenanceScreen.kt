package com.flowgen.ai

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tampilan maintenance premium untuk fitur Generate yang sedang tidak bisa
 * diklik (maintenance diaktifkan admin). Bukan layar error: latar gradasi gelap
 * mewah, badge ikon berpendar animasi, dan kartu pesan perawatan dari Admin.
 */
@Composable
fun FeatureMaintenanceScreen(
    featureName: String,
    message: String,
    accent: List<Color>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues()
) {
    val primary = accent.firstOrNull() ?: Color(0xFFFFC46B)
    val secondary = accent.getOrNull(1) ?: Color(0xFFFF8A3D)
    val glow = rememberInfiniteTransition(label = "maint-glow")
    val pulse by glow.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1_400), RepeatMode.Reverse),
        label = "pulse"
    )
    val sheen by glow.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_900), RepeatMode.Reverse),
        label = "sheen"
    )
    val body = message.trim().ifBlank {
        "Fitur ini sedang dalam perawatan agar pengalaman generate tetap stabil. " +
            "Semua proses berjalan normal kembali setelah perawatan selesai — Anda tidak perlu melakukan apa pun."
    }

    Column(
        modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0B0B10), Color(0xFF12101A), Color(0xFF0A0A0F))
                )
            )
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                Icon(Icons.Default.KeyboardArrowLeft, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text("KEMBALI", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.weight(1f))
            Text(
                featureName.uppercase(),
                color = Color.White.copy(alpha = 0.75f),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.4.sp
            )
        }

        Column(
            Modifier.fillMaxWidth().padding(top = 26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                // Cincin luar berpendar (denyut halus) di belakang badge ikon.
                Box(
                    Modifier.size(132.dp)
                        .scale(pulse)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(primary.copy(alpha = 0.30f * sheen), Color.Transparent)
                            )
                        )
                )
                Box(
                    Modifier.size(96.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(primary, secondary)))
                        .border(
                            1.dp,
                            Brush.linearGradient(
                                listOf(Color.White.copy(alpha = 0.55f * sheen), Color.Transparent)
                            ),
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Build,
                        contentDescription = null,
                        tint = Color(0xFF14100B),
                        modifier = Modifier.size(44.dp)
                    )
                }
            }

            Text(
                featureName.uppercase(),
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.5.sp,
                textAlign = TextAlign.Center
            )

            Box(
                Modifier.clip(RoundedCornerShape(999.dp))
                    .background(Brush.horizontalGradient(listOf(primary, secondary)))
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Text(
                    "SEDANG PERAWATAN",
                    color = Color(0xFF14100B),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.6.sp
                )
            }

            Spacer(Modifier.height(6.dp))

            // Kartu pesan perawatan: panel kaca dengan tepi gradasi emas.
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF1A1A22), Color(0xFF131319))
                        )
                    )
                    .border(
                        1.dp,
                        Brush.linearGradient(
                            listOf(primary.copy(alpha = 0.65f), secondary.copy(alpha = 0.35f), Color.Transparent)
                        ),
                        RoundedCornerShape(18.dp)
                    )
                    .padding(horizontal = 18.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Kami sedang menyiapkan yang terbaik",
                    color = primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    body,
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center
                )
                Text(
                    "Terima kasih atas kesabaran Anda.",
                    color = Color.White.copy(alpha = 0.45f),
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(4.dp))

            Text(
                "Status perawatan dikelola oleh tim FLOWGEN dan diperbarui secara berkala.",
                color = Color.White.copy(alpha = 0.35f),
                fontSize = 9.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
