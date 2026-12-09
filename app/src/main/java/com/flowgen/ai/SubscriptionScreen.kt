package com.flowgen.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale

internal val MembershipBg=Color(0xFF09090D)
internal val MembershipPanel=Color(0xFF17171F)
internal val MembershipMuted=Color(0xFFA5A5B5)
internal val MembershipAccent=Color(0xFFFF4659)
internal val MembershipGreen=Color(0xFF6EE7B7)

internal fun subscriptionMoney(amount: String, currency: String="IDR"): String {
    val value=amount.toBigDecimalOrNull() ?: BigDecimal.ZERO
    val number=NumberFormat.getNumberInstance(Locale("id","ID")).apply { maximumFractionDigits=0 }.format(value)
    return if(currency=="IDR") "Rp $number" else "$currency $number"
}

@Composable
fun SubscriptionScreen(padding: PaddingValues, profile: UserProfile?, runtimeLabel: String, onRefreshProfile: () -> Unit) {
    var plans by remember { mutableStateOf<List<SubscriptionPlan>>(emptyList()) }
    var payments by remember { mutableStateOf<List<SubscriptionPayment>>(emptyList()) }
    var selectedPlan by remember { mutableStateOf<SubscriptionPlan?>(null) }
    var selectedPayment by remember { mutableStateOf<SubscriptionPayment?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val scope=rememberCoroutineScope()
    suspend fun load() {
        loading=true; error=""
        runCatching { plans=DashboardRepository.loadPlans(); payments=SubscriptionPaymentRepository.history() }
            .onFailure { error=it.message ?: "Langganan belum bisa dimuat." }
        loading=false
    }
    LaunchedEffect(Unit) { load(); onRefreshProfile() }
    LaunchedEffect(payments.any { it.status=="pending" }) {
        while(payments.any { it.status=="pending" }) {
            delay(20_000)
            runCatching { payments=SubscriptionPaymentRepository.history() }
            onRefreshProfile()
        }
    }
    val closeCheckout: () -> Unit = {
        selectedPlan=null; selectedPayment=null
        scope.launch { load(); onRefreshProfile() }
    }
    if(selectedPlan!=null || selectedPayment!=null) {
        SubscriptionCheckoutScreen(padding,selectedPlan,selectedPayment,closeCheckout,onRefreshProfile)
        return
    }
    Column(Modifier.fillMaxSize().background(MembershipBg).padding(padding).verticalScroll(rememberScrollState())
        .padding(horizontal=18.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("FLOWGEN MEMBERSHIP",color=MembershipAccent,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=2.sp)
                Text("Langganan",color=Color.White,fontSize=28.sp,fontWeight=FontWeight.Black)
            }
            IconButton(onClick={ scope.launch { load(); onRefreshProfile() } },enabled=!loading) {
                Icon(Icons.Default.Refresh,"Perbarui status langganan",tint=MembershipMuted)
            }
        }
        CompactMembershipStatus(profile,runtimeLabel)
        Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text("Berkarya lebih jauh.",color=Color.White,fontSize=22.sp,fontWeight=FontWeight.Bold)
            Text("Pilih paketmu. Bayar via transfer, aktif setelah verifikasi admin.",color=MembershipMuted,fontSize=12.sp,lineHeight=18.sp)
        }
        payments.firstOrNull { it.isOpen }?.let { request ->
            PaymentStatusCard(request,onClick={ selectedPayment=request })
        }
        if(loading) LinearProgressIndicator(modifier=Modifier.fillMaxWidth(),color=MembershipAccent,trackColor=MembershipPanel)
        if(error.isNotBlank()) MembershipError(error) { scope.launch { load() } }
        if(!loading && error.isBlank() && plans.isEmpty()) Text("Paket belum tersedia. Silakan cek kembali nanti.",color=MembershipMuted)
        plans.sortedBy { it.priceAmount.toBigDecimalOrNull() ?: BigDecimal.ZERO }.forEach { plan ->
            MembershipPlanCard(plan) { selectedPlan=plan }
        }
        Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            Icon(Icons.Default.Lock,null,tint=MembershipMuted,modifier=Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text("Bukti privat • Diverifikasi admin • Tanpa perpanjangan otomatis",color=MembershipMuted,fontSize=10.sp)
        }
        Surface(color=MembershipPanel,shape=RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                Text("Belum ingin berlangganan?",color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=12.sp)
                Text("Google Flow tetap bisa digunakan dengan 1 akun. Semua Tools gratis untuk akun yang sudah login.",color=MembershipMuted,fontSize=11.sp,lineHeight=17.sp)
            }
        }
        if(payments.any { !it.isOpen }) {
            Text("RIWAYAT PEMBAYARAN",color=MembershipMuted,fontWeight=FontWeight.Bold,fontSize=10.sp,letterSpacing=1.sp)
            payments.filter { !it.isOpen }.take(10).forEach { request -> PaymentStatusCard(request) { selectedPayment=request } }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun CompactMembershipStatus(profile: UserProfile?, runtime: String) {
    val sub=profile?.subscription
    val active=sub?.isActive==true
    val tint=if(active) MembershipGreen else MembershipMuted
    Surface(color=MembershipPanel,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,Color(0xFF292934))) {
        Row(Modifier.fillMaxWidth().padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha=.1f)),contentAlignment=Alignment.Center) {
                Icon(if(active) Icons.Default.Verified else Icons.Default.PersonOutline,null,tint=tint,modifier=Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text(if(active) sub?.planName.orEmpty() else "Akun Gratis",color=Color.White,fontSize=14.sp,fontWeight=FontWeight.Bold)
                Text(if(active) "Sisa $runtime" else "Google Flow 1 akun + semua Tools",color=MembershipMuted,fontSize=10.sp)
                if(active) Text("Hingga ${sub?.formattedExpiry()}",color=MembershipMuted,fontSize=9.sp)
            }
            Text(if(active) "AKTIF" else "FREE",color=tint,fontSize=9.sp,fontWeight=FontWeight.Bold,
                modifier=Modifier.background(tint.copy(alpha=.1f),RoundedCornerShape(99.dp)).padding(horizontal=9.dp,vertical=5.dp))
        }
    }
}

@Composable
private fun MembershipPlanCard(plan: SubscriptionPlan, onSelect: () -> Unit) {
    val tier=FlowPlanLimits.tier(plan.code,plan.name)
    val tint=when(tier) { FlowPlanTier.TURBO->Color(0xFFFFBD76); FlowPlanTier.PERTAMAX->Color(0xFFBBA0FF); else->Color(0xFF82CBFF) }
    val glow=when(tier) { FlowPlanTier.TURBO->Color(0xFF402329); FlowPlanTier.PERTAMAX->Color(0xFF2A2244); else->Color(0xFF1A2C42) }
    val accounts=if(tier==FlowPlanTier.TURBO) "Semua slot Google Flow" else "${FlowPlanLimits.maxAccounts(tier,plan.maxBulkAccounts)} akun Google Flow"
    val model=when(tier) { FlowPlanTier.TURBO->"Semua model MaxAdz"; FlowPlanTier.PERTAMAX->"MaxFlash Fast + Ultra"; else->"MaxFlash Fast" }
    val caption=when(tier) { FlowPlanTier.TURBO->"Kebebasan penuh untuk kreator ambisius."; FlowPlanTier.PERTAMAX->"Lebih banyak akun. Lebih banyak kemungkinan."; else->"Langkah pertama untuk ide yang lebih besar." }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(listOf(glow,Color(0xFF17171F),Color(0xFF121217))))
        .border(1.dp,tint.copy(alpha=.35f),RoundedCornerShape(22.dp)).clickable(onClick=onSelect).padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Icon(if(tier==FlowPlanTier.TURBO) Icons.Default.Bolt else if(tier==FlowPlanTier.PERTAMAX) Icons.Default.AutoAwesome else Icons.Default.Diamond,
                null,tint=tint,modifier=Modifier.size(21.dp))
            Spacer(Modifier.width(8.dp))
            Text(plan.name,color=Color.White,fontSize=15.sp,fontWeight=FontWeight.Black,letterSpacing=1.sp,modifier=Modifier.weight(1f))
            if(tier==FlowPlanTier.TURBO) Text("ALL ACCESS",color=tint,fontSize=8.sp,fontWeight=FontWeight.Bold,
                modifier=Modifier.background(tint.copy(alpha=.12f),RoundedCornerShape(6.dp)).padding(horizontal=7.dp,vertical=4.dp))
        }
        Row(verticalAlignment=Alignment.Bottom) {
            Text(subscriptionMoney(plan.priceAmount,plan.currency),color=Color.White,fontSize=29.sp,fontWeight=FontWeight.Black,letterSpacing=(-1).sp)
            Text(when(plan.billingPeriod) { "yearly","year"->" / tahun"; "weekly","week"->" / minggu"; "daily","day"->" / hari"; else->" / bulan" },
                color=MembershipMuted,fontSize=11.sp,modifier=Modifier.padding(bottom=4.dp))
        }
        Text(caption,color=MembershipMuted,fontSize=11.sp)
        HorizontalDivider(color=tint.copy(alpha=.13f))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                MembershipBenefit(accounts,tint)
                MembershipBenefit("Skill + Bulk Flow",tint)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(7.dp)) {
                MembershipBenefit(model,tint)
                MembershipBenefit("Freebeat Music",tint)
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha=.13f)).padding(horizontal=12.dp,vertical=10.dp),
            horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
            Text("Pilih ${plan.name}",color=tint,fontSize=12.sp,fontWeight=FontWeight.Bold)
            Icon(Icons.Default.ArrowForward,null,tint=tint,modifier=Modifier.size(17.dp))
        }
    }
}

@Composable
private fun MembershipBenefit(text: String,tint: Color) {
    Row(verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        Icon(Icons.Default.Check,null,tint=tint,modifier=Modifier.size(13.dp))
        Text(text,color=Color(0xFFE3E1EA),fontSize=10.sp,lineHeight=14.sp)
    }
}

@Composable
internal fun PaymentStatusCard(payment: SubscriptionPayment, onClick: () -> Unit) {
    val tint=when(payment.status) { "approved"->MembershipGreen; "rejected"->MembershipAccent; else->Color(0xFFFFCB80) }
    Surface(onClick=onClick,color=MembershipPanel,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth()) {
        Row(Modifier.padding(13.dp),verticalAlignment=Alignment.CenterVertically) {
            Icon(if(payment.status=="approved") Icons.Default.CheckCircle else Icons.Default.ReceiptLong,null,tint=tint,modifier=Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                Text("${payment.planName} · ${subscriptionMoney(payment.amount,payment.currency)}",color=Color.White,fontSize=12.sp,fontWeight=FontWeight.Bold)
                Text(payment.statusLabel,color=tint,fontSize=10.sp)
            }
            Icon(Icons.Default.ChevronRight,null,tint=MembershipMuted)
        }
    }
}

@Composable
internal fun MembershipError(error: String, retry: (() -> Unit)?=null) {
    Surface(color=Color(0xFF2A1820),shape=RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(error,color=Color(0xFFFFABB4),fontSize=12.sp,lineHeight=18.sp)
            if(retry!=null) TextButton(onClick=retry) { Text("Coba lagi",color=MembershipAccent) }
        }
    }
}

@Composable
private fun SubscriptionCheckoutScreen(
    padding: PaddingValues, plan: SubscriptionPlan?, initial: SubscriptionPayment?, onBack: () -> Unit, onRefreshProfile: () -> Unit
) {
    val scope=rememberCoroutineScope(); val context=LocalContext.current
    var request by remember(plan?.id,initial?.id) { mutableStateOf(initial) }
    var loading by remember { mutableStateOf(initial==null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var proof by remember { mutableStateOf<TransferProof?>(null) }
    var uploaded by remember { mutableStateOf("") }
    var payer by remember { mutableStateOf(initial?.payerName.orEmpty()) }
    var reference by remember { mutableStateOf(initial?.reference.orEmpty()) }
    var cancelDialog by remember { mutableStateOf(false) }
    var zoomProof by remember { mutableStateOf(false) }
    fun start() {
        scope.launch {
            loading=true; error=""
            runCatching { SubscriptionPaymentRepository.create(plan?.id ?: return@launch) }
                .onSuccess { request=it }.onFailure { error=it.message ?: "Pembayaran belum tersedia." }
            loading=false
        }
    }
    LaunchedEffect(plan?.id) { if(initial==null && plan!=null) start() }
    LaunchedEffect(request?.id,request?.status) {
        while(request?.status=="pending") {
            delay(15_000)
            runCatching { SubscriptionPaymentRepository.history().firstOrNull { it.id==request?.id } }
                .onSuccess { if(it!=null) { request=it; if(it.status=="approved") onRefreshProfile() } }
        }
    }
    BackHandler { if(!busy) onBack() }
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null) scope.launch {
            busy=true; error=""
            runCatching { SubscriptionPaymentRepository.readProof(context,uri) }
                .onSuccess { proof=it; uploaded="" }.onFailure { error=it.message ?: "Bukti tidak bisa dibaca." }
            busy=false
        }
    }
    Column(Modifier.fillMaxSize().background(MembershipBg).padding(padding).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement=Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            IconButton(onClick=onBack,enabled=!busy) { Icon(Icons.Default.ArrowBack,"Kembali ke paket",tint=Color.White) }
            Column {
                Text("PEMBAYARAN",color=MembershipAccent,fontSize=10.sp,letterSpacing=1.5.sp,fontWeight=FontWeight.Bold)
                Text(request?.planName ?: plan?.name.orEmpty(),color=Color.White,fontSize=24.sp,fontWeight=FontWeight.Black)
            }
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            listOf("1  Transfer","2  Upload bukti","3  Verifikasi").forEach {
                Text(it,color=MembershipMuted,fontSize=10.sp,fontWeight=FontWeight.SemiBold)
            }
        }
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=MembershipAccent)
        if(error.isNotBlank()) MembershipError(error,if(request==null) ({ start() }) else null)
        val r=request
        if(r!=null) {
            Surface(color=MembershipPanel,shape=RoundedCornerShape(20.dp),modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("TOTAL TRANSFER",color=MembershipMuted,fontSize=10.sp,letterSpacing=1.sp)
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Text(subscriptionMoney(r.amount,r.currency),color=Color.White,fontSize=29.sp,fontWeight=FontWeight.Black,modifier=Modifier.weight(1f))
                        IconButton(onClick={ copyPaymentValue(context,r.amount.substringBefore('.')) }) { Icon(Icons.Default.ContentCopy,"Salin nominal",tint=MembershipAccent) }
                    }
                    Text("${r.planName} · ${r.durationDays} hari setelah disetujui",color=MembershipMuted,fontSize=12.sp)
                    Text("ID ${r.id.take(8).uppercase()}",color=MembershipMuted,fontSize=10.sp)
                }
            }
            if(r.status=="awaiting_payment") {
                Surface(color=MembershipPanel,shape=RoundedCornerShape(18.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                        Text("REKENING TUJUAN",color=MembershipAccent,fontSize=10.sp,fontWeight=FontWeight.Bold,letterSpacing=1.sp)
                        Text(r.bankName,color=Color.White,fontWeight=FontWeight.Bold,fontSize=16.sp)
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(r.accountNumber,color=Color.White,fontSize=22.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            IconButton(onClick={ copyPaymentValue(context,r.accountNumber) }) { Icon(Icons.Default.ContentCopy,"Salin nomor rekening",tint=MembershipAccent) }
                        }
                        Text("a.n. ${r.accountHolder}",color=MembershipMuted,fontSize=12.sp)
                        if(r.instructions.isNotBlank()) Text(r.instructions,color=MembershipMuted,fontSize=11.sp,lineHeight=17.sp)
                    }
                }
                Text("BUKTI TRANSFER",color=Color.White,fontWeight=FontWeight.Bold,fontSize=12.sp)
                Surface(onClick={ picker.launch(arrayOf("image/jpeg","image/png","image/webp")) },enabled=!busy,
                    color=MembershipPanel,shape=RoundedCornerShape(16.dp),border=BorderStroke(1.dp,Color(0xFF414150)),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        val selected=proof
                        if(selected!=null) {
                            Image(selected.preview.asImageBitmap(),"Bukti transfer terpilih",Modifier.fillMaxWidth().heightIn(max=180.dp),contentScale=ContentScale.Fit)
                            Text(selected.name,color=MembershipMuted,fontSize=11.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            Text("Ketuk untuk ganti bukti",color=MembershipAccent,fontSize=11.sp)
                        } else {
                            Icon(Icons.Default.CloudUpload,null,tint=MembershipAccent,modifier=Modifier.size(32.dp))
                            Text("Pilih bukti transfer",color=Color.White,fontWeight=FontWeight.Bold,fontSize=13.sp)
                            Text("JPG, PNG, WebP · maksimal 5 MB",color=MembershipMuted,fontSize=10.sp)
                        }
                    }
                }
                OutlinedTextField(payer,{ payer=it.take(120) },label={ Text("Nama pengirim transfer") },singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp))
                OutlinedTextField(reference,{ reference=it.take(160) },label={ Text("Catatan / nomor referensi (opsional)") },enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(12.dp))
                Text("Paket yang sama memperpanjang masa aktif. Jika berganti paket, periode baru dimulai saat disetujui; sisa paket lama tidak ditambahkan.",color=MembershipMuted,fontSize=11.sp,lineHeight=17.sp)
                Button(onClick={
                    val selected=proof ?: return@Button
                    scope.launch {
                        busy=true; error=""
                        runCatching {
                            if(uploaded.isBlank()) uploaded=SubscriptionPaymentRepository.uploadProof(r.id,selected)
                            SubscriptionPaymentRepository.submit(r.id,uploaded,payer,reference)
                        }.onSuccess { request=it; proof=null; onRefreshProfile() }
                            .onFailure { error=it.message ?: "Bukti belum terkirim. Coba lagi tanpa melakukan transfer ulang." }
                        busy=false
                    }
                },enabled=!busy && proof!=null && payer.trim().length>=2,
                    colors=ButtonDefaults.buttonColors(containerColor=MembershipAccent),shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth().height(50.dp)) {
                    if(busy) CircularProgressIndicator(Modifier.size(18.dp),color=Color.White,strokeWidth=2.dp)
                    else Text("Kirim bukti ke admin",fontWeight=FontWeight.Bold)
                }
                TextButton(onClick={ cancelDialog=true },enabled=!busy,modifier=Modifier.align(Alignment.CenterHorizontally)) { Text("Batalkan pesanan",color=MembershipMuted) }
            } else {
                PaymentStatusCard(r) { }
                val text=when(r.status) {
                    "pending"->"Bukti sudah masuk ke Admin Center → Langganan. Tidak perlu transfer ulang. Status diperbarui otomatis setelah admin memeriksa pembayaran."
                    "approved"->"Pembayaran disetujui. Langganan aktif hingga ${formatExpiry(r.activatedUntil)}."
                    "rejected"->"Alasan penolakan: ${r.reviewNote.ifBlank { "Hubungi admin untuk informasi lebih lanjut." }}. Hubungi admin sebelum melakukan transfer ulang."
                    else->"Pesanan ini dibatalkan. Anda dapat kembali memilih paket."
                }
                Text(text,color=MembershipMuted,fontSize=13.sp,lineHeight=20.sp)
                if(r.proofPath.isNotBlank()) OutlinedButton(onClick={ zoomProof=true },modifier=Modifier.fillMaxWidth()) { Text("Lihat bukti transfer",color=Color.White) }
                Button(onClick=onBack,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=MembershipAccent)) { Text("Kembali ke Langganan") }
            }
        }
    }
    if(cancelDialog) AlertDialog(onDismissRequest={ if(!busy) cancelDialog=false },containerColor=MembershipPanel,
        title={ Text("Batalkan pesanan?") },text={ Text("Jika sudah transfer, jangan batalkan. Unggah bukti atau hubungi admin.") },
        confirmButton={ TextButton(enabled=!busy,onClick={ scope.launch {
            busy=true
            runCatching { SubscriptionPaymentRepository.cancel(request!!.id) }.onSuccess { cancelDialog=false; onBack() }
                .onFailure { error=it.message.orEmpty(); cancelDialog=false }
            busy=false
        } }) { Text("Batalkan pesanan",color=MembershipAccent) } },
        dismissButton={ TextButton(onClick={ cancelDialog=false },enabled=!busy) { Text("Lanjut pembayaran") } })
    if(zoomProof && request!=null) TransferProofDialog(request!!.proofPath) { zoomProof=false }
}

private fun copyPaymentValue(context: Context, value: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Pembayaran FLOWGEN",value))
    android.widget.Toast.makeText(context,"Disalin",android.widget.Toast.LENGTH_SHORT).show()
}

@Composable
internal fun TransferProofDialog(path: String,onDismiss: () -> Unit) {
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var error by remember(path) { mutableStateOf("") }
    LaunchedEffect(path) {
        runCatching { SubscriptionPaymentRepository.proofPreview(path) }.onSuccess { bitmap=it }.onFailure { error=it.message.orEmpty() }
    }
    AlertDialog(onDismissRequest=onDismiss,containerColor=MembershipPanel,title={ Text("Bukti transfer",color=Color.White) },
        text={
            when {
                bitmap!=null->Image(bitmap!!.asImageBitmap(),"Bukti transfer",Modifier.fillMaxWidth().heightIn(max=480.dp),contentScale=ContentScale.Fit)
                error.isNotBlank()->Text(error,color=MembershipAccent)
                else->CircularProgressIndicator(color=MembershipAccent)
            }
        },confirmButton={ TextButton(onClick=onDismiss) { Text("Tutup",color=MembershipAccent) } })
}
