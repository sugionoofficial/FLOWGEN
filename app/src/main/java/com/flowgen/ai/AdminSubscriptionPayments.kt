package com.flowgen.ai

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowgen.ai.account.PaymentSettings
import com.flowgen.ai.account.SubscriptionPayment
import com.flowgen.ai.account.SubscriptionPaymentRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun AdminSubscriptionHub(onSubscriptionChanged: () -> Unit, planManager: @Composable () -> Unit) {
    var tab by remember { mutableStateOf("Pembayaran") }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("Pembayaran","Rekening","Paket").forEach { title ->
                FilterChip(selected=tab==title,onClick={ tab=title },label={ Text(title,fontSize=11.sp) })
            }
        }
        Box(Modifier.weight(1f)) {
            when(tab) {
                "Pembayaran" -> PaymentReviewQueue(onSubscriptionChanged)
                "Rekening" -> PaymentDestinationSettings()
                else -> planManager()
            }
        }
    }
}

@Composable
private fun PaymentReviewQueue(onSubscriptionChanged: () -> Unit) {
    val scope=rememberCoroutineScope()
    var rows by remember { mutableStateOf<List<SubscriptionPayment>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var showAll by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<SubscriptionPayment?>(null) }
    suspend fun refresh() {
        loading=true; error=""
        runCatching { SubscriptionPaymentRepository.adminQueue() }.onSuccess { rows=it }.onFailure { error=it.message.orEmpty() }
        loading=false
    }
    LaunchedEffect(Unit) { refresh(); while(true) { delay(20_000); if(selected==null) refresh() } }
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Verifikasi pembayaran",color=Color.White,fontSize=17.sp,fontWeight=FontWeight.Bold)
                Text("${rows.count { it.status=="pending" }} menunggu persetujuan",color=MembershipMuted,fontSize=11.sp)
            }
            IconButton(onClick={ scope.launch { refresh() } },enabled=!loading) { Icon(Icons.Default.Refresh,"Muat ulang pembayaran",tint=MembershipAccent) }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            FilterChip(!showAll,{ showAll=false },label={ Text("Menunggu",fontSize=11.sp) })
            FilterChip(showAll,{ showAll=true },label={ Text("Semua riwayat",fontSize=11.sp) })
        }
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=MembershipAccent)
        if(error.isNotBlank()) MembershipError(error) { scope.launch { refresh() } }
        if(message.isNotBlank()) Text(message,color=MembershipGreen,fontSize=11.sp)
        val visible=rows.filter { showAll || it.status=="pending" }
        LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp),contentPadding=PaddingValues(bottom=18.dp)) {
            if(!loading && visible.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.ReceiptLong,null,tint=MembershipMuted,modifier=Modifier.size(30.dp))
                    Text("Belum ada pembayaran ${if(showAll) "" else "menunggu verifikasi"}",color=MembershipMuted,fontSize=12.sp)
                    Text("Bukti yang dikirim pengguna muncul otomatis di sini.",color=MembershipMuted,fontSize=11.sp)
                }
            }
            items(visible,key={ it.id }) { r ->
                Surface(onClick={ selected=r },color=MembershipPanel,shape=RoundedCornerShape(14.dp),modifier=Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(r.planName,color=Color.White,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            Text(subscriptionMoney(r.amount,r.currency),color=MembershipAccent,fontWeight=FontWeight.Bold,fontSize=14.sp)
                        }
                        Text(r.email,color=Color.White,fontSize=12.sp)
                        Text("Pengirim: ${r.payerName}",color=MembershipMuted,fontSize=11.sp)
                        Text("${formatExpiry(r.submittedAt)} · ${r.durationDays} hari",color=MembershipMuted,fontSize=10.sp)
                        Text(r.statusLabel,color=if(r.status=="approved") MembershipGreen else if(r.status=="rejected") MembershipAccent else Color(0xFFFFCB80),fontSize=11.sp)
                        Text(if(r.status=="pending") "Periksa bukti & beri keputusan →" else "Lihat detail pembayaran →",color=Color.White,fontSize=11.sp,fontWeight=FontWeight.SemiBold)
                    }
                }
            }
        }
    }
    selected?.let { r ->
        PaymentReviewDialog(r,onDismiss={ selected=null },onReviewed={ result ->
            selected=null; message="Pembayaran ${result.planName} ${if(result.status=="approved") "disetujui; paket sudah aktif" else "ditolak"}."
            scope.launch { refresh(); onSubscriptionChanged() }
        })
    }
}

@Composable
private fun PaymentReviewDialog(payment: SubscriptionPayment,onDismiss: () -> Unit,onReviewed: (SubscriptionPayment) -> Unit) {
    val scope=rememberCoroutineScope()
    var proof by remember(payment.id) { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var checked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(payment.id) {
        runCatching { SubscriptionPaymentRepository.proofPreview(payment.proofPath) }.onSuccess { proof=it }.onFailure { error=it.message.orEmpty() }
    }
    fun review(approve: Boolean) {
        if(!approve && note.isBlank()) { error="Isi alasan penolakan agar pengguna tahu yang perlu diperbaiki."; return }
        scope.launch {
            busy=true; error=""
            runCatching { SubscriptionPaymentRepository.review(payment.id,approve,note) }
                .onSuccess(onReviewed).onFailure { error=it.message ?: "Gagal memproses pembayaran." }
            busy=false
        }
    }
    AlertDialog(onDismissRequest={ if(!busy) onDismiss() },containerColor=MembershipPanel,
        title={ Text("${payment.planName} · ${subscriptionMoney(payment.amount,payment.currency)}",fontSize=18.sp,fontWeight=FontWeight.Bold) },
        text={
            Column(Modifier.heightIn(max=520.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
                Text(payment.email,color=Color.White,fontSize=12.sp)
                Text("Pengirim: ${payment.payerName}\nTujuan: ${payment.bankName} · ${payment.accountNumber}\na.n. ${payment.accountHolder}",color=MembershipMuted,fontSize=11.sp)
                if(payment.reference.isNotBlank()) Text("Catatan: ${payment.reference}",color=MembershipMuted,fontSize=11.sp)
                if(proof!=null) Image(proof!!.asImageBitmap(),"Bukti pembayaran pengguna",Modifier.fillMaxWidth().heightIn(max=240.dp),contentScale=ContentScale.Fit)
                else if(error.isBlank()) CircularProgressIndicator(Modifier.size(22.dp),color=MembershipAccent)
                Text("${payment.durationDays} hari · ${formatExpiry(payment.submittedAt)}",color=MembershipMuted,fontSize=11.sp)
                if(payment.status=="pending") {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(checked,onCheckedChange={ checked=it },enabled=!busy)
                        Text("Saya sudah memeriksa bukti dan memastikan dana masuk.",color=Color.White,fontSize=11.sp,modifier=Modifier.weight(1f))
                    }
                    OutlinedTextField(note,{ note=it.take(1000) },label={ Text("Catatan / alasan penolakan") },enabled=!busy,modifier=Modifier.fillMaxWidth(),minLines=2)
                    Text("Setujui akan mengaktifkan paket secara langsung. Periksa rekening, nominal, dan pengirim sebelum menyetujui.",color=MembershipMuted,fontSize=10.sp)
                } else {
                    Text(payment.statusLabel,color=MembershipGreen,fontWeight=FontWeight.Bold)
                    if(payment.reviewNote.isNotBlank()) Text(payment.reviewNote,color=MembershipMuted)
                }
                if(error.isNotBlank()) Text(error,color=MembershipAccent,fontSize=11.sp)
            }
        },
        confirmButton={
            if(payment.status=="pending") Button(onClick={ review(true) },enabled=!busy && checked && proof!=null,
                colors=ButtonDefaults.buttonColors(containerColor=MembershipGreen,contentColor=Color(0xFF10281E))) {
                if(busy) CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp) else Text("Setujui")
            } else TextButton(onClick=onDismiss) { Text("Tutup") }
        },
        dismissButton={
            Row {
                TextButton(onClick=onDismiss,enabled=!busy) { Text("Kembali",color=MembershipMuted) }
                if(payment.status=="pending") TextButton(onClick={ review(false) },enabled=!busy) { Text("Tolak",color=MembershipAccent) }
            }
        })
}

@Composable
private fun PaymentDestinationSettings() {
    val scope=rememberCoroutineScope()
    var config by remember { mutableStateOf(PaymentSettings()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    fun refresh() { scope.launch {
        loading=true; error=""
        runCatching { SubscriptionPaymentRepository.settings() }.onSuccess { config=it }.onFailure { error=it.message.orEmpty() }
        loading=false
    } }
    LaunchedEffect(Unit) { refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text("Rekening pembayaran",color=Color.White,fontSize=18.sp,fontWeight=FontWeight.Bold)
        Text("Isi rekening resmi penerima transfer. Data ini ditampilkan saat pengguna memilih paket. Perubahan hanya berlaku untuk pesanan baru.",color=MembershipMuted,fontSize=12.sp,lineHeight=18.sp)
        if(loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=MembershipAccent)
        if(error.isNotBlank()) MembershipError(error) { refresh() }
        if(!loading) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text("Aktifkan pembayaran transfer",color=Color.White,fontSize=13.sp,modifier=Modifier.weight(1f))
                Switch(config.enabled,{ config=config.copy(enabled=it); message="" },enabled=!busy)
            }
            OutlinedTextField(config.bankName,{ config=config.copy(bankName=it.take(80)); message="" },label={ Text("Nama bank / e-wallet") },singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
            OutlinedTextField(config.accountNumber,{ config=config.copy(accountNumber=it.take(80)); message="" },label={ Text("Nomor rekening / nomor tujuan") },singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
            OutlinedTextField(config.accountHolder,{ config=config.copy(accountHolder=it.take(120)); message="" },label={ Text("Atas nama penerima") },singleLine=true,modifier=Modifier.fillMaxWidth(),enabled=!busy)
            OutlinedTextField(config.instructions,{ config=config.copy(instructions=it.take(1000)); message="" },label={ Text("Instruksi pembayaran") },modifier=Modifier.fillMaxWidth(),minLines=3,enabled=!busy)
            Button(onClick={ scope.launch {
                busy=true; error=""; message=""
                runCatching { SubscriptionPaymentRepository.saveSettings(config) }.onSuccess { message="Pengaturan rekening tersimpan." }.onFailure { error=it.message.orEmpty() }
                busy=false
            } },enabled=!busy,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=MembershipAccent)) {
                if(busy) CircularProgressIndicator(Modifier.size(18.dp),color=Color.White) else Text("Simpan rekening")
            }
        }
        if(message.isNotBlank()) Text(message,color=MembershipGreen,fontSize=12.sp)
        Spacer(Modifier.height(20.dp))
    }
}
