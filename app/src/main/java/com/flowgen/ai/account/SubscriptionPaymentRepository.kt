package com.flowgen.ai.account

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.flowgen.ai.BuildConfig
import com.flowgen.ai.auth.AuthRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

data class PaymentSettings(
    val enabled: Boolean = false,
    val bankName: String = "",
    val accountNumber: String = "",
    val accountHolder: String = "",
    val instructions: String = "Transfer sesuai nominal, lalu unggah bukti pembayaran."
)

data class SubscriptionPayment(
    val id: String, val planId: String, val planCode: String, val planName: String,
    val amount: String, val currency: String, val durationDays: Int,
    val bankName: String, val accountNumber: String, val accountHolder: String, val instructions: String,
    val status: String, val proofPath: String, val payerName: String, val reference: String,
    val reviewNote: String, val createdAt: String, val submittedAt: String, val activatedUntil: String,
    val email: String = ""
) {
    val isOpen: Boolean get() = status == "awaiting_payment" || status == "pending"
    val statusLabel: String get() = when (status) {
        "awaiting_payment" -> "Menunggu pembayaran"
        "pending" -> "Menunggu verifikasi admin"
        "approved" -> "Disetujui"
        "rejected" -> "Ditolak"
        "cancelled" -> "Dibatalkan"
        else -> status
    }
}

data class TransferProof(val bytes: ByteArray, val mime: String, val name: String, val preview: Bitmap)

/** All writes use ownership/staff-checked RPCs; proofs never get public URLs. */
object SubscriptionPaymentRepository {
    const val PROOF_MAX_BYTES = 5 * 1024 * 1024
    private const val BUCKET = "subscription-proofs"
    private fun str(o: JSONObject, key: String): String = o.optString(key).takeUnless { it == "null" }.orEmpty()
    private fun payment(o: JSONObject) = SubscriptionPayment(
        str(o,"id"),str(o,"plan_id"),str(o,"plan_code"),str(o,"plan_name"),str(o,"amount"),str(o,"currency"),o.optInt("duration_days"),
        str(o,"bank_name"),str(o,"account_number"),str(o,"account_holder"),str(o,"instructions"),str(o,"status"),str(o,"proof_path"),
        str(o,"payer_name"),str(o,"reference"),str(o,"review_note"),str(o,"created_at"),str(o,"submitted_at"),str(o,"activated_until"),str(o,"email")
    )
    private fun rows(value: Any?): List<SubscriptionPayment> {
        val a = value as? JSONArray ?: error("Respons daftar pembayaran tidak valid.")
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::payment) }
    }
    suspend fun history(): List<SubscriptionPayment> = withContext(Dispatchers.IO) {
        val uid=AuthRepository.currentUserId() ?: error("Silakan login kembali.")
        rows(json("/rest/v1/subscription_payment_requests?select=*&user_id=eq.$uid&order=created_at.desc&limit=30"))
    }
    suspend fun adminQueue(): List<SubscriptionPayment> = withContext(Dispatchers.IO) {
        rows(json("/rest/v1/rpc/admin_list_subscription_payments", JSONObject()))
    }
    suspend fun create(planId: String): SubscriptionPayment = withContext(Dispatchers.IO) {
        payment(json("/rest/v1/rpc/create_subscription_payment", JSONObject().put("p_plan_id", planId)) as JSONObject)
    }
    suspend fun submit(id: String, proofPath: String, payer: String, reference: String): SubscriptionPayment = withContext(Dispatchers.IO) {
        payment(json("/rest/v1/rpc/submit_subscription_payment", JSONObject().put("p_request_id",id)
            .put("p_proof_path",proofPath).put("p_payer_name",payer.trim()).put("p_reference",reference.trim())) as JSONObject)
    }
    suspend fun cancel(id: String) = withContext(Dispatchers.IO) {
        json("/rest/v1/rpc/cancel_subscription_payment",JSONObject().put("p_request_id",id)); Unit
    }
    suspend fun review(id: String, approve: Boolean, note: String): SubscriptionPayment = withContext(Dispatchers.IO) {
        payment(json("/rest/v1/rpc/admin_review_subscription_payment",JSONObject().put("p_request_id",id)
            .put("p_approve",approve).put("p_note",note.trim())) as JSONObject)
    }
    suspend fun settings(): PaymentSettings = withContext(Dispatchers.IO) {
        val row = (json("/rest/v1/app_settings?key=eq.subscription_payment&select=value") as? JSONArray)?.optJSONObject(0)
        val o = row?.optJSONObject("value") ?: JSONObject()
        PaymentSettings(o.optBoolean("enabled"),str(o,"bank_name"),str(o,"account_number"),str(o,"account_holder"),str(o,"instructions"))
    }
    suspend fun saveSettings(s: PaymentSettings) = withContext(Dispatchers.IO) {
        require(!s.enabled || (s.bankName.isNotBlank() && s.accountNumber.isNotBlank() && s.accountHolder.isNotBlank())) {
            "Lengkapi nama bank, nomor rekening, dan nama penerima sebelum mengaktifkan pembayaran."
        }
        val value = JSONObject().put("enabled",s.enabled).put("bank_name",s.bankName.trim())
            .put("account_number",s.accountNumber.trim()).put("account_holder",s.accountHolder.trim()).put("instructions",s.instructions.trim())
        request("/rest/v1/app_settings?on_conflict=key","POST",JSONObject().put("key","subscription_payment").put("value",value).toString().toByteArray(),
            "application/json",mapOf("Prefer" to "resolution=merge-duplicates,return=minimal")); Unit
    }
    suspend fun readProof(context: Context, uri: Uri): TransferProof = withContext(Dispatchers.IO) {
        var name = "Bukti transfer"
        context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { c ->
            if (c.moveToFirst()) {
                val ni=c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (ni>=0) name=c.getString(ni).orEmpty().take(120)
                val si=c.getColumnIndex(OpenableColumns.SIZE)
                if (si>=0 && !c.isNull(si)) require(c.getLong(si)<=PROOF_MAX_BYTES) { "Bukti transfer maksimal 5 MB." }
            }
        }
        val bytes=context.contentResolver.openInputStream(uri)?.use(::boundedBytes) ?: error("Bukti transfer tidak bisa dibaca.")
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        require(bounds.outMimeType in setOf("image/jpeg","image/png","image/webp") && bounds.outWidth>0 && bounds.outHeight>0) {
            "Pilih gambar JPG, PNG, atau WebP yang valid. PDF belum didukung."
        }
        TransferProof(bytes,bounds.outMimeType,name,preview(bytes,bounds))
    }
    suspend fun uploadProof(id: String, proof: TransferProof): String = withContext(Dispatchers.IO) {
        val uid=AuthRepository.currentUserId() ?: error("Silakan login kembali.")
        val ext=when(proof.mime) { "image/png"->"png"; "image/webp"->"webp"; else->"jpg" }
        val path="$uid/$id/${UUID.randomUUID()}.$ext"
        request("/storage/v1/object/$BUCKET/${Uri.encode(path,"/")}","POST",proof.bytes,proof.mime,mapOf("x-upsert" to "false"))
        path
    }
    suspend fun proofPreview(path: String): Bitmap = withContext(Dispatchers.IO) {
        require(path.isNotBlank() && !path.contains("..")) { "Lokasi bukti tidak valid." }
        val bytes=request("/storage/v1/object/authenticated/$BUCKET/${Uri.encode(path,"/")}","GET")
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        preview(bytes,bounds)
    }
    private fun preview(bytes: ByteArray, bounds: BitmapFactory.Options): Bitmap {
        var sample=1
        while (maxOf(bounds.outWidth,bounds.outHeight)/sample>1200) sample*=2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample })
            ?: error("Pratinjau bukti tidak bisa dibaca.")
    }
    private fun boundedBytes(input: InputStream): ByteArray {
        val out=ByteArrayOutputStream(); val buffer=ByteArray(8192)
        while(true) {
            val count=input.read(buffer); if(count<0) break
            require(out.size()+count<=PROOF_MAX_BYTES) { "Bukti transfer maksimal 5 MB." }
            out.write(buffer,0,count)
        }
        return out.toByteArray()
    }
    private fun json(path: String, body: JSONObject?=null): Any? {
        val data=request(path,if(body==null) "GET" else "POST",body?.toString()?.toByteArray())
        val text=data.toString(Charsets.UTF_8)
        return if(text.isBlank()) null else JSONTokener(text).nextValue()
    }
    private fun request(path: String, method: String, data: ByteArray?=null, mime: String="application/json", headers: Map<String,String> = emptyMap()): ByteArray {
        val token=AuthRepository.currentAccessToken() ?: error("Sesi berakhir. Silakan login kembali.")
        val base=BuildConfig.SUPABASE_URL.trimEnd('/')
        require(base.startsWith("https://")) { "Konfigurasi server tidak tersedia." }
        val c=(URL(base+path).openConnection() as HttpURLConnection).apply {
            requestMethod=method; connectTimeout=20_000; readTimeout=60_000
            setRequestProperty("apikey",BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            setRequestProperty("Authorization","Bearer $token")
            setRequestProperty("Content-Type",mime)
            headers.forEach { (k,v)->setRequestProperty(k,v) }
            if(data!=null) { doOutput=true; setFixedLengthStreamingMode(data.size) }
        }
        try {
            if(data!=null) c.outputStream.use { it.write(data) }
            val ok=c.responseCode in 200..299
            val bytes=(if(ok)c.inputStream else c.errorStream)?.use(::boundedBytes) ?: ByteArray(0)
            if(!ok) {
                val error=runCatching { JSONObject(bytes.toString(Charsets.UTF_8)) }.getOrNull()
                val message=error?.let { str(it,"message").ifBlank { str(it,"error") } }
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "Pembayaran gagal dimuat (${c.responseCode}). Coba lagi.")
            }
            return bytes
        } finally { c.disconnect() }
    }
}
