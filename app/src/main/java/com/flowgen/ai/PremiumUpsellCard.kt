package com.flowgen.ai

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.DashboardRepository
import com.flowgen.ai.account.SubscriptionPlan

private val UpsellBg = Color(0xFF09090B)
private val UpsellPanel = Color(0xFF17171C)
private val UpsellAccent = Color(0xFFFF3038)
private val UpsellMuted = Color(0xFF96969F)

/**
 * Kartu pengganti halaman premium untuk pengguna tanpa paket langganan aktif.
 *
 * Dipakai oleh fitur Freebeat Music, MaxAdz, Bulk Flow, dan Chat-GPT: saat
 * fitur dibuka tanpa paket, isi fitur tidak dirender sama sekali — yang tampil
 * hanya kartu premium berisi daftar paket langganan (harga + masa aktif) dan
 * tombol menuju halaman Langganan.
 */
@Composable
fun PremiumUpsellCard(
    featureName: String,
    description: String,
    modifier: Modifier = Modifier,
    onOpenSubscription: () -> Unit
) {
    var plans by remember { mutableStateOf<List<SubscriptionPlan>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        plans = runCatching { DashboardRepository.loadPlans() }.getOrDefault(emptyList())
        loading = false
    }
    val sorted = remember(plans) { plans.sortedBy { it.priceAmount.toDoubleOrNull() ?: 0.0 } }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = UpsellPanel),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, UpsellAccent.copy(alpha = 0.45f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).background(UpsellAccent.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = UpsellAccent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "FITUR PREMIUM",
                        color = UpsellAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp
                    )
                    Text(featureName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Black)
                }
                Surface(color = UpsellAccent.copy(alpha = 0.16f), shape = CircleShape) {
                    Text(
                        "TERKUNCI",
                        color = UpsellAccent, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    )
                }
            }

            Text(description, color = UpsellMuted, fontSize = 11.sp, lineHeight = 16.sp)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.VideoLibrary, contentDescription = null, tint = UpsellAccent, modifier = Modifier.size(13.dp))
                Spacer(Modifier.size(6.dp))
                Text(
                    "PAKET LANGGANAN",
                    color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp
                )
            }

            when {
                loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = UpsellAccent, strokeWidth = 1.6.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Memuat paket…", color = UpsellMuted, fontSize = 10.sp)
                }
                sorted.isEmpty() -> Text(
                    "Belum ada paket langganan yang tersedia. Hubungi admin.",
                    color = UpsellMuted, fontSize = 11.sp
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    sorted.forEach { plan ->
                        Surface(
                            color = Color(0xFF1E1E24),
                            shape = RoundedCornerShape(11.dp),
                            modifier = Modifier.fillMaxWidth().clickable { onOpenSubscription() }
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        plan.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    if (plan.description.isNotBlank()) {
                                        Text(
                                            plan.description, color = UpsellMuted, fontSize = 9.sp,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(Modifier.size(8.dp))
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        planPriceLabel(plan), color = UpsellAccent,
                                        fontSize = 12.sp, fontWeight = FontWeight.Black
                                    )
                                    Text(
                                        FlowPlanLimits.tier(plan.code, plan.name).label,
                                        color = UpsellMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onOpenSubscription,
                modifier = Modifier.fillMaxWidth().height(42.dp),
                colors = ButtonDefaults.buttonColors(containerColor = UpsellAccent),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Pilih paket langganan", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            Text(
                "Setelah paket aktif, fitur ini langsung terbuka tanpa login ulang.",
                color = UpsellMuted, fontSize = 9.sp
            )
        }
    }
}

/**
 * Halaman penuh berisi [PremiumUpsellCard] — dipakai untuk fitur yang tidak
 * boleh diakses sama sekali tanpa paket (Freebeat Music, MaxAdz, Bulk Flow,
 * Chat-GPT). Nama fitur tetap ditampilkan agar jelas apa yang terkunci.
 */
@Composable
fun PremiumLockedScreen(
    title: String,
    featureName: String,
    description: String,
    modifier: Modifier = Modifier,
    onOpenSubscription: () -> Unit
) {
    Column(
        modifier.fillMaxSize().background(UpsellBg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(title.uppercase(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(
            "Fitur ini khusus pelanggan paket. Pilih paket di bawah untuk membuka akses.",
            color = UpsellMuted, fontSize = 11.sp
        )
        PremiumUpsellCard(
            featureName = featureName,
            description = description,
            onOpenSubscription = onOpenSubscription
        )
    }
}

/**
 * Dialog premium: isi [PremiumUpsellCard] di dalam [Dialog] transparan.
 * Dipakai untuk aksi yang dipicu dari dalam fitur (mis. tombol Generate).
 */
@Composable
fun PremiumGateDialog(
    featureName: String,
    description: String,
    onDismiss: () -> Unit,
    onOpenSubscription: () -> Unit
) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        PremiumUpsellCard(
            featureName = featureName,
            description = description,
            onOpenSubscription = onOpenSubscription
        )
    }
}
