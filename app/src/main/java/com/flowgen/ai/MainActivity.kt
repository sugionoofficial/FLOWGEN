package com.flowgen.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.VideoView
import androidx.compose.ui.viewinterop.AndroidView
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ManageSearch
import androidx.compose.material.icons.filled.MovieFilter
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Help
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.flowgen.ai.auth.AuthRepository
import com.flowgen.ai.account.AppVersionHeartbeat
import com.flowgen.ai.account.DashboardAccountStats
import com.flowgen.ai.account.DashboardRepository
import com.flowgen.ai.account.SubscriptionPlan
import com.flowgen.ai.account.DashboardVideo
import com.flowgen.ai.account.ProfileRepository
import com.flowgen.ai.account.UserProfile
import com.flowgen.ai.config.FeatureKeys
import com.flowgen.ai.config.RemoteConfigRepository
import com.flowgen.ai.config.RemoteFeatureConfig
import com.flowgen.ai.update.AppUpdate
import com.flowgen.ai.update.UpdateChecker
import com.flowgen.ai.update.UpdateInstaller
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf

private val Bg = Color(0xFF09090B)
private val Panel = Color(0xFF17171C)
private val Accent = Color(0xFFFF3038)
private val Muted = Color(0xFF96969F)

class MainActivity : ComponentActivity() {
    private var recoveryAccessToken by mutableStateOf<String?>(null)
    private var authNotice by mutableStateOf<String?>(null)
    /** True while the app is in the foreground — drives the in-app update check. */
    private var appResumed by mutableStateOf(false)

    override fun onResume() {
        super.onResume()
        appResumed = true
    }

    override fun onPause() {
        appResumed = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleAuthIntent(intent)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent,
                    background = Bg,
                    surface = Panel,
                    onPrimary = Color.White,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                FlowGenRoot(
                    appResumed = appResumed,
                    recoveryAccessToken = recoveryAccessToken,
                    authNotice = authNotice,
                    onRecoveryComplete = { recoveryAccessToken = null },
                    onOpenGoogleFlow = {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://flow.google.com/")))
                    },
                    onStartGoogleFlowGeneration = { accountRef, taskJson ->
                        val accountList = GoogleFlowAccountStore.load(this).take(FlowPlanLimits.currentMaxAccounts())
                        val requestedSlot = accountRef.removePrefix("slot:").toIntOrNull()
                        val account = if (requestedSlot != null) {
                            accountList.firstOrNull { it.slot == requestedSlot }
                        } else {
                            accountList.firstOrNull { it.email.equals(accountRef, ignoreCase = true) }
                        }
                        val task = runCatching { org.json.JSONObject(taskJson) }.getOrNull()
                        if (account != null) {
                            val browserClass = FlowSlots.browserActivity(account.slot)
                            startActivity(
                                Intent(this, browserClass)
                                    .putExtra(GoogleFlowBrowserActivity.EXTRA_EMAIL, account.email)
                                    .putExtra(GoogleFlowBrowserActivity.EXTRA_TASK_JSON, taskJson)
                                    .putExtra(GoogleFlowBrowserActivity.EXTRA_APP_USER_ID, AuthRepository.currentUserId().orEmpty())
                                    .putExtra(GoogleFlowBrowserActivity.EXTRA_APP_ACCESS_TOKEN, AuthRepository.currentAccessToken().orEmpty())
                                    // Role user: generate selalu di balik layar. Admin/Owner
                                    // bisa membuka layar Google Flow lewat Admin Center › Inspek › Flow.
                                    .putExtra(
                                        GoogleFlowBrowserActivity.EXTRA_HEADLESS,
                                        !(FlowGenSession.isStaff && FlowInspectSettings.flowScreenVisible(this))
                                    )
                            )
                        } else {
                            android.widget.Toast.makeText(this, "Akun Google Flow tidak ditemukan. Muat ulang menu AKUN.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    },
                    onOpenRelease = { url ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                )
            }
        }
        // Notifikasi mail masuk (fitur Mail) di atas layar.
        com.flowgen.ai.mail.MailBanner.attach(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    /**
     * Tautan email Supabase mendarat di flowgen://auth#access_token=...&type=...
     * type=recovery membuka layar reset password; type=signup/email berarti
     * email baru saja terkonfirmasi — arahkan ke login dengan pesan jelas.
     */
    private fun handleAuthIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "flowgen" || uri.host != "auth") return
        val fragmentUri = Uri.parse("https://flowgen.invalid/?${uri.fragment.orEmpty()}")
        val type = fragmentUri.getQueryParameter("type") ?: uri.getQueryParameter("type")
        val token = fragmentUri.getQueryParameter("access_token")
            ?: uri.getQueryParameter("access_token")
        when (type) {
            "recovery" -> if (!token.isNullOrBlank()) recoveryAccessToken = token
            "signup", "email", "email_change" ->
                authNotice = "Email berhasil terkonfirmasi. Silakan login dengan akun Anda."
            else -> if (!token.isNullOrBlank()) recoveryAccessToken = token
        }
    }
}

@Composable
private fun FlowGenRoot(
    appResumed: Boolean,
    recoveryAccessToken: String?,
    authNotice: String?,
    onRecoveryComplete: () -> Unit,
    onOpenGoogleFlow: () -> Unit,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    onOpenRelease: (String) -> Unit
) {
    var signedIn by remember { mutableStateOf(false) }
    var checkingSession by remember { mutableStateOf(true) }
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateProgress by remember { mutableStateOf<Int?>(null) }
    var updateNote by remember { mutableStateOf<String?>(null) }
    var profile by remember { mutableStateOf<UserProfile?>(null) }
    var remoteConfig by remember { mutableStateOf(RemoteFeatureConfig()) }
    SideEffect { FlowGenSession.isStaff = profile?.isStaff == true }
    var accountError by remember { mutableStateOf<String?>(null) }
    val rootScope = rememberCoroutineScope()
    val appContext = LocalContext.current
    // In-app update notification (banner) while the app is already open.
    var lastUpdateCheck by remember { mutableLongStateOf(0L) }
    var bannerUpdate by remember { mutableStateOf<AppUpdate?>(null) }
    var lastBanner by remember { mutableStateOf<AppUpdate?>(null) }
    var dismissedBannerCode by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        signedIn = runCatching { AuthRepository.restoreSession() }.getOrDefault(false)
        if (signedIn) {
            runCatching { ProfileRepository.load() }
                .onSuccess { profile = it }
                .onFailure { accountError = it.message }
        }
        remoteConfig = RemoteConfigRepository.fetch()
        checkingSession = false
        update = runCatching { UpdateChecker.check() }.getOrNull()
        lastUpdateCheck = System.currentTimeMillis()
        showUpdateDialog = update != null
    }

    // Heartbeat versi (sekali sehari) untuk mengukur adopsi rilis;
    // mencakup restore sesi maupun login baru, gagal jaringan diabaikan.
    LaunchedEffect(signedIn) {
        if (signedIn) AppVersionHeartbeat.reportIfDue(appContext)
    }

    // While the app is open (foreground), re-check every 5 minutes and right
    // after returning to the app, so a release published during use is
    // announced inside the app instead of only on the next launch.
    LaunchedEffect(appResumed, checkingSession) {
        if (!appResumed || checkingSession) return@LaunchedEffect
        while (true) {
            val since = System.currentTimeMillis() - lastUpdateCheck
            if (since < UPDATE_POLL_MS) delay(UPDATE_POLL_MS - since)
            lastUpdateCheck = System.currentTimeMillis()
            val latest = runCatching { UpdateChecker.check() }.getOrNull() ?: continue
            val known = update
            if (known == null || latest.versionCode > known.versionCode) {
                update = latest
                if (!showUpdateDialog && updateProgress == null) {
                    bannerUpdate = latest
                    lastBanner = latest
                }
            } else if (!showUpdateDialog && updateProgress == null && bannerUpdate == null &&
                (latest.forceUpdate || dismissedBannerCode != latest.versionCode)
            ) {
                // Still not installed (e.g. "Nanti" was chosen) → remind again.
                bannerUpdate = latest
                lastBanner = latest
            }
        }
    }

    // Persetujuan pembayaran di perangkat admin segera tercermin saat app kembali aktif.
    LaunchedEffect(appResumed, signedIn, checkingSession) {
        if (!appResumed || !signedIn || checkingSession) return@LaunchedEffect
        while (true) {
            runCatching { ProfileRepository.load() }
                .onSuccess { profile = it; accountError = null }
            delay(30_000)
        }
    }

    // Fitur remote (info / maintenance / aktif) ikut disegarkan saat app kembali
    // dari latar belakang — perubahan Admin Center terbawa tanpa restart. Gagal
    // jaringan → config lama tetap dipakai (fetchOrNull).
    LaunchedEffect(appResumed, signedIn, checkingSession) {
        if (!appResumed || !signedIn || checkingSession) return@LaunchedEffect
        RemoteConfigRepository.fetchOrNull()?.let { remoteConfig = it }
    }

    // Email + credit of every Google Flow account are refreshed periodically in
    // the background (invisible WebView per account process) while FLOWGEN is open.
    LaunchedEffect(appResumed, signedIn) {
        if (!appResumed || !signedIn) return@LaunchedEffect
        while (true) {
            GoogleFlowAccountSync.syncAll(appContext)
            delay(GoogleFlowAccountSync.PERIODIC_MS)
        }
    }

    // Refresh profil manual (dipakai FlowGenApp dan layar akun dibatasi).
    // Gagal refresh mempertahankan profil lama; accountError hanya dicatat.
    fun refreshProfile() {
        rootScope.launch {
            runCatching { ProfileRepository.load() }
                .onSuccess { profile = it; accountError = null }
                .onFailure { accountError = it.message }
        }
    }

    // Keluar dari layar akun dibatasi: sign out lalu reset state root,
    // meniru logout FlowGenApp + reset onSignOut di bawah.
    fun signOutAndReset() {
        rootScope.launch {
            runCatching { AuthRepository.signOut() }
            signedIn = false
            profile = null
            accountError = null
        }
    }

    val currentProfile = profile
    Box(Modifier.fillMaxSize()) {
        if (!recoveryAccessToken.isNullOrBlank()) {
            ResetPasswordScreen(
                accessToken = recoveryAccessToken,
                onComplete = onRecoveryComplete
            )
        } else if (checkingSession) {
            Box(Modifier.fillMaxSize().background(Bg), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Accent)
            }
        } else if (signedIn && currentProfile != null && currentProfile.isBlocked) {
            // Gerbang suspend/ban/deleted. Sesi TIDAK di-sign-out otomatis:
            // polling profil 30 detik tetap berjalan, jadi gerbang terbuka
            // sendiri begitu admin mengaktifkan kembali akun ini.
            BlockedAccountScreen(
                profile = currentProfile,
                accountError = accountError,
                onRefreshStatus = { refreshProfile() },
                onSignOut = { signOutAndReset() }
            )
        } else if (signedIn) {
                FlowGenApp(
                    profile = profile,
                    remoteConfig = remoteConfig,
                    onConfigRefreshed = { remoteConfig = it },
                    accountError = accountError,
                    update = update,
                    updateAvailable = update != null,
                    onUpdateClick = { showUpdateDialog = true },
                    onOpenGoogleFlow = onOpenGoogleFlow,
                    onStartGoogleFlowGeneration = onStartGoogleFlowGeneration,
                    onRefreshProfile = { refreshProfile() },
                    onSignOut = {
                        signedIn = false
                        profile = null
                        accountError = null
                    }
                )
        } else {
            AuthScreen(
                initialMessage = authNotice.orEmpty(),
                onAuthenticated = {
                    runCatching { ProfileRepository.load() }
                        .onSuccess { profile = it; accountError = null }
                        .onFailure { accountError = it.message }
                    remoteConfig = RemoteConfigRepository.fetch()
                    signedIn = true
                }
            )
        }

        AnimatedVisibility(
            visible = bannerUpdate != null && !showUpdateDialog,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            lastBanner?.let { shown ->
                UpdateBanner(
                    update = shown,
                    onUpdate = {
                        bannerUpdate = null
                        update = shown
                        showUpdateDialog = true
                    },
                    onDismiss = {
                        dismissedBannerCode = shown.versionCode
                        bannerUpdate = null
                    }
                )
            }
        }
    }

    if (showUpdateDialog) update?.let { available ->
        val installing = updateProgress != null
        AlertDialog(
            onDismissRequest = {
                if (!available.forceUpdate && !installing) {
                    showUpdateDialog = false
                    updateNote = null
                }
            },
            containerColor = Panel,
            title = {
                Text("${available.title} ${available.versionName}", color = Color.White, fontWeight = FontWeight.Bold)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(available.message, color = Muted, fontSize = 13.sp)
                    val progress = updateProgress
                    if (progress != null) {
                        Text(
                            if (progress < 0) "Menyiapkan pemasangan…" else "Mengunduh pembaruan… $progress%",
                            color = Accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    updateNote?.let {
                        Text(it, color = Color(0xFFFFC46B), fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (installing) return@TextButton
                        updateNote = null
                        updateProgress = 0
                        UpdateInstaller.downloadAndInstall(
                            context = appContext,
                            update = available,
                            onProgress = { value -> updateProgress = value },
                            onDone = { error ->
                                updateProgress = null
                                if (error == null) {
                                    updateNote = "Installer sistem terbuka. Ikuti untuk menyelesaikan pembaruan."
                                } else {
                                    updateNote = error
                                }
                            }
                        )
                    },
                    enabled = !installing
                ) {
                    Text(
                        if (installing) "Memperbarui…" else "Perbarui sekarang",
                        color = Accent,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (updateNote != null && available.apkUrl.isNotBlank()) {
                        TextButton(onClick = { onOpenRelease(available.releaseUrl) }) {
                            Text("Buka lewat browser", color = Muted)
                        }
                    }
                    if (!available.forceUpdate && !installing) {
                        TextButton(onClick = {
                            showUpdateDialog = false
                            updateNote = null
                        }) {
                            Text("Nanti", color = Muted)
                        }
                    }
                }
            }
        )
    }
}


private const val UPDATE_POLL_MS = 5 * 60 * 1000L

/** Floating in-app notification shown when a new version appears while the app is open. */
@Composable
private fun UpdateBanner(update: AppUpdate, onUpdate: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = Panel,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 12.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, Accent.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
            .clickable { onUpdate() }
    ) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(38.dp).background(Accent.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = Accent) }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text("PEMBARUAN TERSEDIA", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                Text("FLOWGEN " + update.versionName + " siap dipasang", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(update.message, color = Muted, fontSize = 11.sp, maxLines = 2)
            }
            TextButton(onClick = onUpdate) { Text("Perbarui", color = Accent, fontWeight = FontWeight.Bold, fontSize = 12.sp) }
            if (!update.forceUpdate) {
                IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Tutup", tint = Muted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ResetPasswordScreen(accessToken: String, onComplete: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        focusedContainerColor = Color(0xFF101014),
        unfocusedContainerColor = Color(0xFF101014),
        cursorColor = Accent,
        focusedBorderColor = Accent,
        unfocusedBorderColor = Color(0xFF41414A),
        focusedLabelColor = Accent,
        unfocusedLabelColor = Color(0xFFB8B8C2)
    )

    Column(
        Modifier.fillMaxSize().background(Bg).verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("FLOWGEN", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text("BUAT PASSWORD BARU", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Reset password", color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Text("Tautan pemulihan terdeteksi. Masukkan password baru untuk akun FLOWGEN Anda.", color = Muted, fontSize = 13.sp)
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; message = "" },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Password baru") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(
                                imageVector = if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (visible) "Sembunyikan password" else "Tampilkan password",
                                tint = Color(0xFFB8B8C2)
                            )
                        }
                    },
                    colors = colors,
                    shape = RoundedCornerShape(13.dp)
                )
                OutlinedTextField(
                    value = confirmation,
                    onValueChange = { confirmation = it; message = "" },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ulangi password baru") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    colors = colors,
                    shape = RoundedCornerShape(13.dp)
                )
                if (message.isNotBlank()) {
                    Text(message, color = if (isError) Color(0xFFFF777D) else Color(0xFF70D99A), fontSize = 12.sp)
                }
                Button(
                    onClick = {
                        when {
                            password.length < AuthRepository.MIN_PASSWORD_LENGTH -> { message = "Password minimal ${AuthRepository.MIN_PASSWORD_LENGTH} karakter."; isError = true }
                            password != confirmation -> { message = "Konfirmasi password tidak sama."; isError = true }
                            else -> scope.launch {
                                busy = true
                                try {
                                    AuthRepository.updatePassword(accessToken, password)
                                    message = "Password berhasil diperbarui. Silakan login kembali."
                                    isError = false
                                    password = ""
                                    confirmation = ""
                                    onComplete()
                                } catch (error: Throwable) {
                                    message = error.message ?: "Tidak dapat memperbarui password."
                                    isError = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (busy) CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Text("Simpan password baru", fontWeight = FontWeight.Bold)
                }
                Text("Jika tautan sudah kedaluwarsa, kembali ke login dan kirim ulang permintaan pemulihan.", color = Muted, fontSize = 11.sp)
            }
        }
    }
}

/**
 * Layar gerbang untuk akun suspended/banned/deleted. Sesi sengaja dipertahankan
 * (tidak auto-sign-out) agar polling profil di root membuka gerbang otomatis
 * saat admin mengaktifkan kembali akun; pengguna tetap bisa keluar manual.
 */
@Composable
private fun BlockedAccountScreen(
    profile: UserProfile,
    accountError: String?,
    onRefreshStatus: () -> Unit,
    onSignOut: () -> Unit
) {
    val status = profile.userStatus.trim().lowercase()
    val explanation = when (status) {
        "suspended" ->
            "Akun Anda sedang ditangguhkan sementara (suspended) oleh admin. " +
                "Anda belum bisa menggunakan FLOWGEN sampai penangguhan ini dicabut."
        "banned" ->
            "Akun Anda telah diblokir (banned) oleh admin dan tidak dapat " +
                "digunakan sampai blokir ini dicabut."
        "deleted" ->
            "Akun Anda telah dihapus atau dinonaktifkan (deleted) oleh admin " +
                "dan tidak dapat digunakan lagi."
        else ->
            "Akses akun Anda sedang dibatasi oleh admin dan belum dapat digunakan."
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 30.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    Modifier.size(52.dp).background(Accent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Block,
                        contentDescription = null,
                        tint = Accent,
                        modifier = Modifier.size(26.dp)
                    )
                }
                Text(
                    "Akun dibatasi",
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold
                )
                if (profile.email.isNotBlank()) {
                    Text(profile.email, color = Muted, fontSize = 12.sp)
                }
                Text(explanation, color = Color(0xFFB8B8C2), fontSize = 13.sp, lineHeight = 19.sp)
                Text(
                    "Data akun dan langganan Anda tetap aman tersimpan di server. " +
                        "Jika menurut Anda ini keliru, silakan hubungi admin FLOWGEN " +
                        "untuk meminta peninjauan. Layar ini akan terbuka otomatis " +
                        "begitu akun Anda diaktifkan kembali.",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                if (!accountError.isNullOrBlank()) {
                    Text(
                        "Gagal memeriksa status terbaru: $accountError",
                        color = Color(0xFFFFC46B),
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
                Button(
                    onClick = onRefreshStatus,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    Text("Muat ulang status", color = Color.White, fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = onSignOut,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Icon(
                        imageVector = Icons.Default.Logout,
                        contentDescription = null,
                        tint = Color(0xFFFF646B),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Keluar", color = Color(0xFFFF646B), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun AuthScreen(initialMessage: String = "", onAuthenticated: suspend () -> Unit) {
    var isRegister by remember { mutableStateOf(false) }
    var isForgotPassword by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var confirmPasswordVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(initialMessage) }
    var pendingConfirmationEmail by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        disabledTextColor = Muted,
        focusedContainerColor = Color(0xFF101014),
        unfocusedContainerColor = Color(0xFF101014),
        disabledContainerColor = Color(0xFF101014),
        cursorColor = Accent,
        focusedBorderColor = Accent,
        unfocusedBorderColor = Color(0xFF41414A),
        focusedLabelColor = Accent,
        unfocusedLabelColor = Color(0xFFB8B8C2),
        focusedPlaceholderColor = Color(0xFF85858F),
        unfocusedPlaceholderColor = Color(0xFF85858F),
        focusedTrailingIconColor = Color(0xFFB8B8C2),
        unfocusedTrailingIconColor = Color(0xFFB8B8C2)
    )

    Column(
        modifier = Modifier.fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 30.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Image(
                painter = painterResource(id = R.drawable.ic_flowgen_mark),
                contentDescription = "Logo FLOWGEN",
                modifier = Modifier.size(54.dp)
            )
            Spacer(Modifier.size(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("FLOWGEN", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                    Text(".", color = Accent, fontSize = 31.sp, fontWeight = FontWeight.Black)
                }
                Text("AI CREATION WORKSPACE", color = Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
            }
        }
        Spacer(Modifier.height(30.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                Modifier.fillMaxWidth().padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    when {
                        isForgotPassword -> "Reset password"
                        isRegister -> "Create account"
                        else -> "Welcome back"
                    },
                    color = Color.White,
                    fontSize = 25.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    when {
                        isForgotPassword -> "Masukkan email akun Anda. Kami akan mengirim tautan pemulihan."
                        isRegister -> "Buat akun gratis. Bila diminta, konfirmasi email lewat tautan yang kami kirim ke inbox Anda."
                        else -> "Login untuk melanjutkan ke workspace FLOWGEN."
                    },
                    color = Color(0xFFB8B8C2),
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; message = "" },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Alamat email") },
                    placeholder = { Text("nama@email.com") },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = fieldColors,
                    shape = RoundedCornerShape(13.dp)
                )

                if (!isForgotPassword) {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; message = "" },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Password") },
                        placeholder = { Text(if (isRegister) "Minimal 8 karakter" else "Password Anda") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (passwordVisible) "Sembunyikan password" else "Tampilkan password",
                                    tint = Color(0xFFB8B8C2)
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(13.dp)
                    )
                }

                if (isRegister) {
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; message = "" },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Ulangi password") },
                        singleLine = true,
                        enabled = !busy,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (confirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { confirmPasswordVisible = !confirmPasswordVisible }) {
                                Icon(
                                    imageVector = if (confirmPasswordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (confirmPasswordVisible) "Sembunyikan password" else "Tampilkan password",
                                    tint = Color(0xFFB8B8C2)
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(13.dp)
                    )
                }

                if (!isRegister && !isForgotPassword) {
                    TextButton(
                        onClick = { isForgotPassword = true; message = "" },
                        enabled = !busy,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Lupa password?", color = Accent, fontWeight = FontWeight.SemiBold)
                    }
                }

                Button(
                    onClick = {
                        message = ""
                        messageIsError = false
                        val cleanEmail = email.trim()
                        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
                            message = "Masukkan alamat email yang valid."
                            messageIsError = true
                        } else if (isForgotPassword) {
                            scope.launch {
                                busy = true
                                try {
                                    AuthRepository.sendRecoveryEmail(cleanEmail)
                                    message = "Permintaan reset password dikirim. Periksa inbox atau folder spam email Anda."
                                } catch (error: Throwable) {
                                    message = error.message ?: "Tidak dapat mengirim email pemulihan."
                                    messageIsError = true
                                } finally {
                                    busy = false
                                }
                            }
                        } else if (isRegister && password.length < AuthRepository.MIN_PASSWORD_LENGTH) {
                            message = "Password minimal ${AuthRepository.MIN_PASSWORD_LENGTH} karakter."
                            messageIsError = true
                        } else if (isRegister && password != confirmPassword) {
                            message = "Konfirmasi password tidak sama."
                            messageIsError = true
                        } else {
                            scope.launch {
                                busy = true
                                try {
                                    if (isRegister) {
                                        val needsConfirmation =
                                            AuthRepository.signUp(cleanEmail, password)
                                        if (needsConfirmation) {
                                            // Konfirmasi email aktif di server: belum ada sesi
                                            // sampai tautan di inbox diklik.
                                            pendingConfirmationEmail = cleanEmail
                                            message = "Registrasi berhasil. Periksa inbox (atau folder spam) " +
                                                "$cleanEmail dan klik tautan konfirmasi, lalu login."
                                        } else {
                                            pendingConfirmationEmail = null
                                            message = "Registrasi berhasil. Akun langsung aktif — silakan login."
                                        }
                                        messageIsError = false
                                        isRegister = false
                                        password = ""
                                        confirmPassword = ""
                                    } else {
                                        AuthRepository.signIn(cleanEmail, password)
                                        onAuthenticated()
                                    }
                                } catch (error: Throwable) {
                                    if (!isRegister && AuthRepository.isEmailNotConfirmed(error)) {
                                        pendingConfirmationEmail = cleanEmail
                                        message = "Email Anda belum terkonfirmasi. Klik tautan konfirmasi " +
                                            "di inbox $cleanEmail, atau kirim ulang email konfirmasi di bawah."
                                    } else {
                                        message = error.message ?: "Autentikasi gagal. Periksa email dan password."
                                    }
                                    messageIsError = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    },
                    enabled = !busy && AuthRepository.isConfigured(),
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Accent,
                        disabledContainerColor = Color(0xFF633035)
                    ),
                    shape = RoundedCornerShape(13.dp)
                ) {
                    if (busy) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(19.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            when {
                                isForgotPassword -> "Kirim tautan pemulihan"
                                isRegister -> "Buat akun"
                                else -> "Login"
                            },
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (message.isNotBlank()) {
                    Text(
                        message,
                        color = if (messageIsError) Color(0xFFFF777D) else Color(0xFF8FE0A8),
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }

                pendingConfirmationEmail?.let { pendingEmail ->
                    TextButton(
                        onClick = {
                            scope.launch {
                                busy = true
                                try {
                                    AuthRepository.resendConfirmationEmail(pendingEmail)
                                    message = "Email konfirmasi dikirim ulang ke $pendingEmail. " +
                                        "Periksa inbox atau folder spam."
                                    messageIsError = false
                                } catch (error: Throwable) {
                                    message = error.message ?: "Tidak dapat mengirim ulang email konfirmasi."
                                    messageIsError = true
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Text("Kirim ulang email konfirmasi", color = Accent, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (!AuthRepository.isConfigured()) {
                    Text(
                        "Konfigurasi Supabase belum tersedia. Periksa URL project dan publishable key pada konfigurasi build.",
                        color = Color(0xFFFFC46B),
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }

                TextButton(
                    onClick = {
                        when {
                            isForgotPassword -> isForgotPassword = false
                            isRegister -> isRegister = false
                            else -> isRegister = true
                        }
                        message = ""
                        password = ""
                        confirmPassword = ""
                    },
                    enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Text(
                        when {
                            isForgotPassword -> "Kembali ke login"
                            isRegister -> "Sudah punya akun? Login"
                            else -> "Belum punya akun? Daftar"
                        },
                        color = Color(0xFFFF646B),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text("SECURE AUTHENTICATION • FLOWGEN", color = Color(0xFF777780), fontSize = 9.sp, letterSpacing = 1.1.sp)
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Dashboard("Dashboard", Icons.Default.Home),
    Generate("Generate", Icons.Default.Add),
    Arena("Arena", Icons.Default.AutoAwesome),
    ChatAI("Chat-GPT", Icons.Default.Chat),
    History("History", Icons.Default.Collections),
    Tools("Tools", Icons.Default.Build),
    Skill("Skill", Icons.Default.Edit),
    Akun("Akun", Icons.Default.AccountCircle),
    Bantuan("Bantuan", Icons.Default.Help),
    Profile("Profile", Icons.Default.Person)
}

@Composable
private fun FlowGenApp(
    profile: UserProfile?,
    remoteConfig: RemoteFeatureConfig,
    onConfigRefreshed: (RemoteFeatureConfig) -> Unit,
    accountError: String?,
    update: AppUpdate?,
    updateAvailable: Boolean,
    onUpdateClick: () -> Unit,
    onOpenGoogleFlow: () -> Unit,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    onRefreshProfile: () -> Unit,
    onSignOut: () -> Unit
) {
    var selectedTab by remember(profile?.userId) {
        mutableStateOf(Tab.Dashboard)
    }
    var metadataFromHistory by remember(profile?.userId) { mutableStateOf<HistoryMedia?>(null) }
    // Tool yang diminta dari Arena Workspace ("Buka Metadata"/"Buka Generate").
    var pendingTool by remember { mutableStateOf<String?>(null) }
    var showAdminCenter by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var nowElapsed by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            nowElapsed = System.currentTimeMillis()
            delay(1_000)
        }
    }

    val subscription = profile?.subscription
    // FLOWGEN kini gratis untuk semua: tanpa langganan, semua fitur terbuka.
    val premiumUnlocked = true

    val runtimeLabel = ""

    SideEffect {
        FlowGenSession.planCode = null
        FlowGenSession.planName = null
        FlowGenSession.maxBulkAccounts = null
        FlowGenSession.subscriptionActive = true
    }

    // (Gate langganan dihapus — semua fitur terbuka untuk semua pengguna.)

    fun openTab(tab: Tab) {
        showAdminCenter = false
        // All tabs are reachable; the subscription gate is shown only when a
        // user without an active subscription tries to Generate or Chat-GPT.
        selectedTab = tab
        // Di Chat-GPT tidak ada gesture tepi (lihat drawerSwipeEnabled), jadi
        // drawer harus benar-benar tertutup — bukan sekadar dianimasikan.
        scope.launch {
            drawerState.close()
            if (tab == Tab.ChatAI) drawerState.snapTo(DrawerValue.Closed)
        }
    }

    fun logout() {
        scope.launch {
            runCatching { AuthRepository.signOut() }
            drawerState.close()
            onSignOut()
        }
    }

    // Halaman Chat-GPT menampilkan web ChatGPT penuh: geser dari tepi kiri saat
    // scroll tidak boleh membuka drawer (dulu drawer ikut muncul ke samping dan
    // mengganggu scroll atas-bawah). Drawer tetap bisa dibuka lewat tombol menu.
    val drawerSwipeEnabled = !(selectedTab == Tab.ChatAI && !showAdminCenter)

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerSwipeEnabled,
        drawerContent = {
            BoxWithConstraints {
                Surface(
                    color = Panel,
                    shape = RoundedCornerShape(0.dp),
                    shadowElevation = 12.dp,
                    modifier = Modifier.fillMaxHeight().width(maxWidth / 2)
                ) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(12.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // nav-13: red accent square logo mark + FLOWGEN wordmark.
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Accent)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_flowgen_mark),
                                    contentDescription = "Logo FLOWGEN",
                                    modifier = Modifier.size(24.dp),
                                    colorFilter = ColorFilter.tint(Color.White)
                                )
                            }
                            Spacer(Modifier.size(10.dp))
                            Text("FLOWGEN", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                        }

                        Text(
                            "ALL",
                            color = Muted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.3.sp,
                            modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 6.dp)
                        )

                        FlowGenDrawerItem("Dashboard", Icons.Default.Home, selectedTab == Tab.Dashboard && !showAdminCenter) { openTab(Tab.Dashboard) }
                        FlowGenDrawerItem("Generate", Icons.Default.Add, selectedTab == Tab.Generate && !showAdminCenter) { openTab(Tab.Generate) }
                        if (remoteConfig.arena) {
                            FlowGenDrawerItem("Arena", Icons.Default.AutoAwesome, selectedTab == Tab.Arena && !showAdminCenter) { openTab(Tab.Arena) }
                        }
                        FlowGenDrawerItem("Chat-GPT", Icons.Default.Chat, selectedTab == Tab.ChatAI && !showAdminCenter) { openTab(Tab.ChatAI) }
                        FlowGenDrawerItem("History", Icons.Default.Collections, selectedTab == Tab.History && !showAdminCenter) { openTab(Tab.History) }
                        FlowGenDrawerItem("Tools", Icons.Default.Build, selectedTab == Tab.Tools && !showAdminCenter) { openTab(Tab.Tools) }
                        FlowGenDrawerItem("Skill", Icons.Default.Edit, selectedTab == Tab.Skill && !showAdminCenter) { openTab(Tab.Skill) }

                        HorizontalDivider(color = Color(0xFF35353D), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))

                        if (profile?.isStaff == true && remoteConfig.adminCenter) {
                            Text(
                                "ADMIN",
                                color = Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.3.sp,
                                modifier = Modifier.padding(start = 14.dp, top = 2.dp, bottom = 6.dp)
                            )
                            FlowGenDrawerItem("Admin Center", Icons.Default.AdminPanelSettings, showAdminCenter) {
                                showAdminCenter = true
                                scope.launch { drawerState.close() }
                            }
                            HorizontalDivider(color = Color(0xFF35353D), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                        }

                        Text(
                            "ACCOUNT",
                            color = Muted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.3.sp,
                            modifier = Modifier.padding(start = 14.dp, top = 2.dp, bottom = 6.dp)
                        )
                        FlowGenDrawerItem("Akun", Icons.Default.AccountCircle, selectedTab == Tab.Akun && !showAdminCenter) { openTab(Tab.Akun) }
                        FlowGenDrawerItem("Bantuan", Icons.Default.Help, selectedTab == Tab.Bantuan && !showAdminCenter) { openTab(Tab.Bantuan) }

                        HorizontalDivider(color = Color(0xFF35353D), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                        FlowGenDrawerItem("Logout", Icons.Default.Logout, false, accent = true, onClick = ::logout)

                        Spacer(Modifier.height(6.dp))
                    }

                    HorizontalDivider(color = Color(0xFF35353D), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp))
                    Text(
                        "PROFILE",
                        color = Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.3.sp,
                        modifier = Modifier.padding(start = 14.dp, top = 2.dp, bottom = 6.dp)
                    )
                    FlowGenDrawerItem("Profile", Icons.Default.Person, selectedTab == Tab.Profile && !showAdminCenter) {
                        openTab(Tab.Profile)
                    }
                }
            }
            }
        }
    ) {
        Scaffold(
            containerColor = Bg,
            topBar = {
                RuntimeTopBar(
                    runtimeLabel = runtimeLabel,
                    planName = "",
                    onMenuClick = { scope.launch { drawerState.open() } }
                )
            }
        ) { padding ->
            if (showAdminCenter && profile?.isStaff == true && remoteConfig.adminCenter) {
                AdminCenterScreen(
                    padding = padding,
                    currentUserId = profile?.userId ?: AuthRepository.currentUserId(),
                    currentRole = profile?.role ?: "user",
                    onBack = { showAdminCenter = false },
                    onSubscriptionChanged = onRefreshProfile
                )
            } else {
                when (selectedTab) {
                    Tab.Dashboard -> HomeScreen(padding, remoteConfig, profile?.userId)
                    Tab.Generate -> {
                        // Config remote (info / maintenance / aktif) diambil ulang
                        // setiap halaman Generate dibuka: perubahan Admin Center
                        // langsung terpakai tanpa restart aplikasi. Gagal jaringan →
                        // config lama tetap dipakai (fetchOrNull).
                        LaunchedEffect(Unit) {
                            RemoteConfigRepository.fetchOrNull()?.let { onConfigRefreshed(it) }
                        }
                        CreateScreen(
                            padding,
                            onStartGoogleFlowGeneration,
                            remoteConfig,
                            updateAvailable = updateAvailable,
                            onUpdateClick = onUpdateClick,
                            hasActiveSubscription = true,
                            premiumUnlocked = premiumUnlocked,
                            onRequireSubscription = { },
                            onOpenHistory = { selectedTab = Tab.History }
                        )
                    }
                    Tab.Arena -> if (remoteConfig.arena) {
                        ArenaScreen(
                            padding = padding,
                            staff = profile?.isStaff == true,
                            onOpenTool = { tool ->
                                pendingTool = if (tool == "generate") null else tool
                                selectedTab = if (tool == "generate") Tab.Generate else Tab.Tools
                            }
                        )
                    } else {
                        PlaceholderScreen(padding, "Arena nonaktif", "Arena Workspace sedang dinonaktifkan oleh Admin.")
                    }
                    Tab.ChatAI -> ChatAiScreen(padding)
                    Tab.History -> if (remoteConfig.history) {
                        GenerationHistoryScreen(
                            padding,
                            onReuse = { selectedTab = Tab.Generate },
                            onCheckMetadata = { media ->
                                metadataFromHistory = media
                                selectedTab = Tab.Tools
                            }
                        )
                    } else {
                        PlaceholderScreen(padding, "History unavailable", "Fitur riwayat sedang dinonaktifkan.")
                    }
                    Tab.Tools -> ToolsScreen(
                        padding,
                        metadataFromHistory = metadataFromHistory,
                        onHistoryMetadataClosed = { metadataFromHistory = null; selectedTab = Tab.History },
                        initialTool = pendingTool,
                        onInitialToolConsumed = { pendingTool = null }
                    )
                    Tab.Skill -> SkillScreen(
                        padding = padding,
                        planCode = subscription?.planCode,
                        planName = subscription?.planName,
                        maxBulkAccounts = subscription?.maxBulkAccounts,
                        hasActiveSubscription = true,
                        premiumUnlocked = premiumUnlocked,
                        onRequireSubscription = { },
                        onStartGoogleFlowGeneration = onStartGoogleFlowGeneration
                    )
                    Tab.Akun -> AccountHubScreen(padding, onOpenGoogleFlow)
                    Tab.Bantuan -> PlaceholderScreen(padding, "Bantuan", "Pusat bantuan dan panduan penggunaan FLOWGEN. Fitur ini sedang dalam tahap pengembangan.")
                    Tab.Profile -> ProfileScreen(
                        padding, profile, accountError, runtimeLabel, update,
                        onSignOut = ::logout,
                        onOpenSubscription = { }
                    )
                }
            }
        }
    }
}

@Composable
private fun FlowGenDrawerItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    NavigationDrawerItem(
        label = {
            Text(
                label,
                color = when {
                    accent -> Color(0xFFFF777D)
                    selected -> Color.White
                    else -> Color(0xFFD0D0D6)
                },
                fontWeight = if (selected || accent) FontWeight.Bold else FontWeight.Medium,
                fontSize = 12.sp
            )
        },
        icon = {
            Icon(
                icon,
                contentDescription = label,
                tint = if (accent) Color(0xFFFF777D) else if (selected) Accent else Muted
            )
        },
        selected = selected,
        onClick = onClick,
        colors = androidx.compose.material3.NavigationDrawerItemDefaults.colors(
            selectedContainerColor = Accent.copy(alpha = 0.15f),
            unselectedContainerColor = Color.Transparent
        ),
        shape = RoundedCornerShape(13.dp),
        modifier = Modifier.height(40.dp).padding(vertical = 1.dp)
    )
}

@Composable
private fun ToolsScreen(
    padding: PaddingValues,
    metadataFromHistory: HistoryMedia? = null,
    onHistoryMetadataClosed: () -> Unit = {},
    initialTool: String? = null,
    onInitialToolConsumed: () -> Unit = {}
) {
    if (metadataFromHistory != null) {
        BackHandler(onBack = onHistoryMetadataClosed)
        MetadataToolScreen(padding, onBack = onHistoryMetadataClosed, initialMedia = metadataFromHistory)
        return
    }
    var openTool by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(initialTool) {
        if (initialTool != null) {
            openTool = initialTool
            onInitialToolConsumed()
        }
    }
    if (openTool == "metadata") {
        BackHandler { openTool = null }
        MetadataToolScreen(
            padding = padding,
            onBack = { openTool = null }
        )
        return
    }
    if (openTool == "video") {
        BackHandler { openTool = null }
        VideoToolScreen(padding = padding, onBack = { openTool = null })
        return
    }
    if (openTool == "edit") {
        EditVideoScreen(padding = padding, onBack = { openTool = null })
        return
    }
    if (openTool == "audio") {
        AudioToolScreen(padding = padding, onBack = { openTool = null })
        return
    }
    if (openTool == "upscale") {
        UpscaleToolScreen(padding = padding, onBack = { openTool = null })
        return
    }
    if (openTool == "clip") {
        BackHandler { openTool = null }
        ClipToolScreen(padding = padding, onBack = { openTool = null })
        return
    }
    Column(
        Modifier.fillMaxSize().background(Bg).padding(padding).verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Alat", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Gratis untuk semua akun • tanpa langganan.", color = Muted, fontSize = 11.sp)
        Surface(
            onClick = { openTool = "metadata" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ManageSearch, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Metadata", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Cek tag AI pada gambar / video dengan model Vision, lalu hapus metadata secara lossless.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        // Video Tools: potong video & ambil gambar dari detik manapun.
        Surface(
            onClick = { openTool = "video" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.ContentCut, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Potong Video & Ambil Gambar", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Upload atau link TikTok / Facebook / YouTube. Potong video tanpa menurunkan kualitas, dan simpan gambar (JPG/PNG) dari detik manapun.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        // Ambil Audio: audio dari video (upload / link TikTok / Facebook / YouTube).
        Surface(
            onClick = { openTool = "audio" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Audiotrack, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Ambil Audio dari Video", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Upload video atau tempel link TikTok / Facebook / YouTube, pilih bagian, simpan audio MP3, M4A (kualitas asli) atau WAV.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        // Edit Video: gabungkan video/foto + efek, kecepatan, volume, putar mundur.
        Surface(
            onClick = { openTool = "edit" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.MovieFilter, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Edit Video", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Gabungkan video & foto, filter efek, atur kecepatan, perbesar volume, putar mundur, teks, musik latar.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        // Clip: analisis hook, saran potongan, caption, dan subtitle dengan AI.
        Surface(
            onClick = { openTool = "clip" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Clip Otomatis AI", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "TikTok / Facebook / YouTube → cari hook, potong klip, buat caption dan subtitle visual SRT/VTT siap salin.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
        // Upscale: perbesar resolusi foto (AI) & video ke 1K/2K/4K.
        Surface(
            onClick = { openTool = "upscale" },
            color = Panel,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = Accent, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Upscale Foto & Video", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Perbesar resolusi ke 1K, 2K, atau 4K. Foto dengan AI Real-ESRGAN di perangkat, video dengan GPU + penajaman.",
                        color = Muted, fontSize = 10.sp, lineHeight = 13.sp
                    )
                }
                Icon(Icons.Default.ChevronRight, null, tint = Muted, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun HomeScreen(padding: PaddingValues, config: RemoteFeatureConfig, currentUserId: String?) {
    val scope = rememberCoroutineScope()
    var accounts by remember { mutableStateOf<List<DashboardAccountStats>>(emptyList()) }
    var videos by remember { mutableStateOf<List<DashboardVideo>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var previewVideo by remember { mutableStateOf<DashboardVideo?>(null) }

    LaunchedEffect(Unit) {
        loading = true
        error = null
        try {
            val acc = DashboardRepository.loadAccountStats()
            val vids = DashboardRepository.loadVideos()
            accounts = acc
            videos = vids
        } catch (e: Exception) {
            error = e.message ?: "Gagal memuat dasbor."
        }
        loading = false
    }

    // Dashboard utama hanya menampilkan akun milik user yang login —
    // user lain tidak boleh melihat email/statistik akun orang lain.
    val myAccount = accounts.firstOrNull { it.userId == currentUserId }

    val totalImages = myAccount?.imageCount ?: 0
    val totalVideos = myAccount?.videoCount ?: 0
    val totalMusic = myAccount?.musicCount ?: 0
    val totalCreations = totalImages + totalVideos + totalMusic
    // Share of images among all creations — drives the hero progress ring.
    val imageShare = if (totalCreations > 0) totalImages.toFloat() / totalCreations else 0f

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Bg).padding(padding),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("FLOWGEN", fontSize = 25.sp, fontWeight = FontWeight.Black, letterSpacing = 1.5.sp)
                Text(".", color = Accent, fontSize = 30.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.weight(1f))
                Surface(color = Panel, shape = CircleShape) {
                    Text("BETA", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                }
            }
        }

        // Hero card: red neon gradient border + progress ring (design-7 style)
        item {
            Surface(
                color = Panel,
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.5.dp, Accent),
                shadowElevation = 16.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HomeProgressRing(progress = imageShare, modifier = Modifier.size(72.dp))
                    Spacer(Modifier.size(16.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("DASHBOARD", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                        Text("Ringkasan karya", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
                        Text("Total ${totalCreations} hasil generate dari semua akun.", color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Create without limits.", fontSize = 27.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp)
                Text("One workspace for your AI image and video workflow.", color = Muted, fontSize = 13.sp)
            }
        }

        // Per-account stat blocks — hanya akun milik user yang login
        item { Text("PROGRESS AKUN", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp) }
        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Accent)
                }
            }
        } else if (error != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Dasbor belum dapat dimuat", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(error.orEmpty(), color = Muted, fontSize = 12.sp)
                        TextButton(onClick = { scope.launch {
                            loading = true
                            try {
                                accounts = DashboardRepository.loadAccountStats()
                                videos = DashboardRepository.loadVideos()
                            } catch (_: Exception) {
                                error = "Gagal memuat dasbor."
                            }
                            loading = false
                        } }) { Text("Coba lagi", color = Accent) }
                    }
                }
            }
        } else if (myAccount == null) {
            item { Text("Belum ada data akun di dasbor.", color = Muted, fontSize = 12.sp) }
        } else {
            item {
                val account = myAccount
                Surface(
                    color = Panel,
                    shape = RoundedCornerShape(18.dp),
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.fillMaxWidth().padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(account.displayName.ifBlank { "Akun" }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            Text(account.email, color = Muted, fontSize = 12.sp)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HomeStatBlock("Gambar", account.imageCount, Icons.Default.Collections, Modifier.weight(1f))
                            HomeStatBlock("Video", account.videoCount, Icons.Default.VideoLibrary, Modifier.weight(1f))
                            HomeStatBlock("Music", account.musicCount, Icons.Default.PlayArrow, Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Example videos (managed from Admin Center Dashboard, sourced from Supabase)
        if (!loading && videos.isNotEmpty()) {
            item { Text("CONTOH VIDEO", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp) }
            val categories = listOf("vlog", "ugc", "motion", "drama", "produk")
            categories.forEach { category ->
                val items = videos.filter { it.category == category }
                if (items.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(category.uppercase(), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text("${items.size}", color = Muted, fontSize = 11.sp)
                        }
                    }
                    // 2 kartu sejajar per baris
                    for (chunk in items.chunked(2)) {
                        item {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                chunk.forEach { video ->
                                    HomeVideoCard(
                                        video = video,
                                        modifier = Modifier.weight(1f),
                                        onClick = { previewVideo = video }
                                    )
                                }
                                // Jika ganjil, tambahkan card kosong agar rata
                                if (chunk.size == 1) {
                                    Box(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (config.announcement.isNotBlank()) item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel)) {
                Text(config.announcement, color = Color.White, modifier = Modifier.padding(16.dp), fontSize = 13.sp)
            }
        }
    }

    // Floating preview dengan autoplay saat kartu contoh video diklik.
    // Ukuran blok mengambang mengikuti rasio video (16:9, 9:16, 1:1 …) dan
    // dibuat sebesar mungkin di layar (maks ±92% lebar, ±74% tinggi).
    previewVideo?.let { video ->
        Dialog(
            onDismissRequest = { previewVideo = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var playerState by remember(video.id) { mutableStateOf(if (video.url.isBlank()) "error" else "loading") }
            var ratio by remember(video.id) { mutableStateOf(9f / 16f) }
            val noRipple = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxSize()
                    .background(Color(0xB3000000))
                    .clickable(interactionSource = noRipple, indication = null) { previewVideo = null },
                contentAlignment = Alignment.Center
            ) {
                val pad = 10.dp
                val maxW = maxWidth * 0.92f - pad * 2
                val maxH = maxHeight * 0.74f
                val w = if (maxH * ratio < maxW) maxH * ratio else maxW
                val h = w / ratio
                Column(
                    Modifier
                        .width(w + pad * 2)
                        .background(Panel, RoundedCornerShape(16.dp))
                        .clickable(interactionSource = noRipple, indication = null) { }
                        .padding(pad),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            video.title.ifBlank { "Tanpa judul" }, color = Color.White, fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                        )
                        Surface(color = Accent.copy(alpha = 0.15f), shape = RoundedCornerShape(6.dp)) {
                            Text(video.category.uppercase(), color = Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                        IconButton(onClick = { previewVideo = null }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Tutup", tint = Muted)
                        }
                    }
                    Box(
                        Modifier
                            .size(width = w, height = h)
                            .background(Color.Black, RoundedCornerShape(12.dp))
                            .clip(RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        if (video.url.isNotBlank()) {
                            AndroidView(
                                factory = { context ->
                                    VideoView(context).apply {
                                        setVideoURI(Uri.parse(video.url))
                                        setOnPreparedListener { mp ->
                                            mp.isLooping = true
                                            if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                                ratio = mp.videoWidth.toFloat() / mp.videoHeight.toFloat()
                                            }
                                            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                                if (vw > 0 && vh > 0) { ratio = vw.toFloat() / vh.toFloat() }
                                            }
                                            playerState = "playing"
                                            mp.start() // autoplay
                                        }
                                        setOnErrorListener { _, _, _ ->
                                            playerState = "error"
                                            true // jangan tampilkan dialog error sistem
                                        }
                                    }
                                },
                                onRelease = { it.stopPlayback() },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (playerState == "loading") {
                            DashboardThumbs.cached(video.url)?.let { bmp ->
                                androidx.compose.foundation.Image(
                                    bmp, null, contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        when (playerState) {
                            "loading" -> CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                            "error" -> Text("Video tidak dapat diputar.", color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Red neon progress ring — the hero visual of the dashboard (design-7 style). */
@Composable
private fun HomeProgressRing(progress: Float, modifier: Modifier = Modifier) {
    val progressState = animateFloatAsState(targetValue = progress, label = "ring")
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().drawBehind {
                val stroke = 7.dp.toPx()
                val radius = (size.minDimension / 2f) - stroke
                val sweep = progressState.value * 360f
                drawArc(
                    color = Accent,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f),
                    size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                )
                drawArc(
                    color = Color(0xFF35353D),
                    startAngle = sweep,
                    sweepAngle = 360f - sweep,
                    useCenter = false,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f),
                    size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f)
                )
            }
        )
        Text(
            "${(progressState.value * 100).toInt()}%",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Black
        )
    }
}

@Composable
private fun HomeStatBlock(label: String, value: Int, icon: ImageVector, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xFF202027), RoundedCornerShape(14.dp))
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(icon, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
            Text(value.toString(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Black)
            Text(label, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun HomeVideoCard(video: DashboardVideo, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        color = Panel,
        shape = RoundedCornerShape(14.dp),
        shadowElevation = 6.dp,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val context = androidx.compose.ui.platform.LocalContext.current
            // Thumbnail diambil dari frame video (cache memori + disk) karena tabel video tidak menyimpan gambar.
            val thumb by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(
                initialValue = DashboardThumbs.cached(video.url), video.url
            ) {
                if (value == null && video.url.isNotBlank()) value = DashboardThumbs.load(context, video.url)
            }
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                thumb?.let { bmp ->
                    // Latar blur-ish (Crop) + gambar utuh (Fit) agar video tegak tetap terlihat penuh.
                    androidx.compose.foundation.Image(
                        bmp, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        alpha = 0.35f, modifier = Modifier.fillMaxSize()
                    )
                    androidx.compose.foundation.Image(
                        bmp, null, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (thumb == null && video.url.isNotBlank()) {
                    CircularProgressIndicator(color = Accent.copy(alpha = 0.5f), strokeWidth = 1.5.dp, modifier = Modifier.size(40.dp))
                }
                Box(
                    Modifier.size(34.dp)
                        .background(Accent, CircleShape)
                        .border(2.dp, Accent.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Putar video", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    video.title.ifBlank { "Tanpa judul" },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    maxLines = 1
                )
                Surface(color = Accent.copy(alpha = 0.15f), shape = RoundedCornerShape(6.dp)) {
                    Text(
                        video.category.uppercase(),
                        color = Accent,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateScreen(
    padding: PaddingValues,
    onStartGoogleFlowGeneration: (String, String) -> Unit,
    config: RemoteFeatureConfig,
    updateAvailable: Boolean = false,
    onUpdateClick: () -> Unit = {},
    hasActiveSubscription: Boolean = true,
    premiumUnlocked: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onOpenHistory: () -> Unit = {}
) {
    // Generate → Freebeat Music (halaman premium generate musik).
    var showFreebeat by remember { mutableStateOf(FreebeatUiState.open) }
    val musicAllowed = premiumUnlocked
    // Maintenance mengalahkan status paket: pengguna melihat tampilan premium
    // perawatan, fitur tidak bisa dibuka sampai admin mematikan maintenance.
    if (showFreebeat && config.maintenanceFor(FeatureKeys.FREEBEAT)) {
        BackHandler { FreebeatUiState.open = false; showFreebeat = false }
        FeatureMaintenanceScreen(
            featureName = "Freebeat Music",
            message = config.maintenanceMessageFor(FeatureKeys.FREEBEAT),
            accent = listOf(FreebeatPurple, FreebeatPink),
            onBack = { FreebeatUiState.open = false; showFreebeat = false },
            padding = padding
        )
        return
    }
    if (showFreebeat) {
        FreebeatMusicScreen(
            padding = padding,
            onBack = { FreebeatUiState.open = false; showFreebeat = false },
            hasActiveSubscription = musicAllowed,
            onRequireSubscription = onRequireSubscription,
            onOpenHistory = onOpenHistory
        )
        return
    }
    // Generate → MaxAdz Video (halaman premium generate video iklan AI).
    var showMaxAdz by remember { mutableStateOf(MaxAdzUiState.open) }
    if (showMaxAdz && config.maintenanceFor(FeatureKeys.MAXADZ)) {
        BackHandler { MaxAdzUiState.open = false; showMaxAdz = false }
        FeatureMaintenanceScreen(
            featureName = "MaxAdz",
            message = config.maintenanceMessageFor(FeatureKeys.MAXADZ),
            accent = listOf(Color(0xFFFF8A1F), Color(0xFFFF5E2B)),
            onBack = { MaxAdzUiState.open = false; showMaxAdz = false },
            padding = padding
        )
        return
    }
    if (showMaxAdz) {
        MaxAdzScreen(
            padding = padding,
            onBack = { MaxAdzUiState.open = false; showMaxAdz = false },
            hasActiveSubscription = musicAllowed,
            onRequireSubscription = onRequireSubscription
        )
        return
    }
    GoogleFlowGenerateScreen(
        padding = padding,
        onStartGoogleFlowGeneration = onStartGoogleFlowGeneration,
        enabled = config.googleFlow,
        updateAvailable = updateAvailable,
        onUpdateClick = onUpdateClick,
        hasActiveSubscription = hasActiveSubscription,
        onRequireSubscription = onRequireSubscription,
        // Kartu Freebeat/MaxAdz tetap terlihat; tanpa paket klik membuka kartu premium.
        onOpenFreebeat = { FreebeatUiState.open = true; showFreebeat = true },
        onOpenMaxAdz = { MaxAdzUiState.open = true; showMaxAdz = true },
        premiumUnlocked = musicAllowed,
        googleFlowInfo = config.infoFor(FeatureKeys.GOOGLE_FLOW),
        googleFlowMaintenance = config.maintenanceFor(FeatureKeys.GOOGLE_FLOW),
        googleFlowMaintenanceMessage = config.maintenanceMessageFor(FeatureKeys.GOOGLE_FLOW),
        freebeatInfo = config.infoFor(FeatureKeys.FREEBEAT),
        freebeatActive = config.freebeat,
        freebeatMaintenance = config.maintenanceFor(FeatureKeys.FREEBEAT),
        freebeatMaintenanceMessage = config.maintenanceMessageFor(FeatureKeys.FREEBEAT),
        maxAdzInfo = config.infoFor(FeatureKeys.MAXADZ),
        maxAdzActive = config.maxadz,
        maxAdzMaintenance = config.maintenanceFor(FeatureKeys.MAXADZ),
        maxAdzMaintenanceMessage = config.maintenanceMessageFor(FeatureKeys.MAXADZ)
    )
}

@Composable
private fun FeatureCard(title: String, description: String, icon: ImageVector, status: String, onClick: (() -> Unit)? = null) {
    Card(
        modifier = Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(18.dp)
    ) {
        Row(Modifier.padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(Accent.copy(alpha = 0.12f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Accent)
            }
            Spacer(Modifier.size(13.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(description, color = Muted, fontSize = 12.sp)
                Text(status, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ProfileScreen(
    padding: PaddingValues,
    profile: UserProfile?,
    accountError: String?,
    runtimeLabel: String,
    update: AppUpdate?,
    onSignOut: () -> Unit,
    onOpenSubscription: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().background(Bg).padding(padding).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
                // Header card — avatar, name, email, role chip + account status chip (connected to User page)
                val roleLabel = profile?.role?.uppercase() ?: "USER"
                val isStaff = profile?.isStaff == true
                val accountStatus = profile?.userStatus?.uppercase() ?: "ACTIVE"
                val accountStatusColor = when (accountStatus) {
                    "ACTIVE" -> Color(0xFF65D69A)
                    "SUSPENDED" -> Color(0xFFFFB454)
                    "BANNED", "DELETED" -> Color(0xFFFF3038)
                    else -> Color(0xFFB7B7C0)
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = Panel),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(56.dp).background(Accent.copy(alpha = 0.16f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                (profile?.displayName ?: "FLOWGEN User").take(1).uppercase(),
                                color = Accent,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                        Spacer(Modifier.size(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(profile?.displayName ?: "FLOWGEN User", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(profile?.email ?: AuthRepository.currentEmail().orEmpty(), color = Muted, fontSize = 11.sp)
                        }
                        Box(
                            Modifier.background(accountStatusColor.copy(alpha = 0.16f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(accountStatus, color = accountStatusColor, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                        }
                        Spacer(Modifier.size(6.dp))
                        Box(
                            Modifier.background(if (isStaff) Accent else Color(0xFF2A2A33), CircleShape)
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(roleLabel, color = if (isStaff) Accent else Color(0xFFB7B7C0), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                        }
                    }
                }

        if (accountError != null) {
            Surface(color = Color(0xFF3A2E14), shape = RoundedCornerShape(12.dp)) {
                Text(
                    "Data akun belum dapat dimuat: $accountError",
                    color = Color(0xFFFFB454),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(13.dp)
                )
            }
        }

        // Versi aplikasi card — versi terpasang (BuildConfig) vs versi terbaru (update).
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("VERSI APLIKASI", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    Spacer(Modifier.weight(1f))
                    if (update != null) {
                        Box(
                            Modifier.background(Accent.copy(alpha = 0.16f), CircleShape)
                                .padding(horizontal = 11.dp, vertical = 4.dp)
                        ) {
                            Text("VERSI TERBARU", color = Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                        }
                    }
                }
                ProfileInfoRow("Versi terpasang", "${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})")
                ProfileInfoRow("Versi terbaru", update?.versionName ?: "Sudah terbaru (${BuildConfig.VERSION_NAME})")
                if (update != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Perbarui dari rilis GitHub untuk versi ini.", color = Muted, fontSize = 10.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { /* pemicu update dialog */ }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                            Text("Perbarui", color = Accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Bottom actions — keluar dari akun
        Button(
            onClick = onSignOut,
            colors = ButtonDefaults.buttonColors(containerColor = Accent),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("Keluar", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ProfileSummaryColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Muted, fontSize = 9.sp, letterSpacing = 0.8.sp)
    }
}

@Composable
private fun RuntimeTopBar(runtimeLabel: String, planName: String, onMenuClick: () -> Unit) {
    // Bilah atas: tombol navigasi (≡) + logo. Tanpa runtime/paket langganan.
    Column(
        Modifier.fillMaxWidth().background(Panel).statusBarsPadding()
            .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 7.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onMenuClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Menu, contentDescription = "Buka navigasi", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(6.dp))
            Text("FLOWGEN", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Text(".", color = Accent, fontSize = 19.sp, fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun ProfileInfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Muted, fontSize = 13.sp)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun formatRemainingRuntime(expiresAt: String?, isActive: Boolean, nowMillis: Long): String {
    if (!isActive) return "Tidak aktif"
    if (expiresAt.isNullOrBlank()) return "Tidak terbatas"
    val remainingSeconds = runCatching {
        val expiryMillis = OffsetDateTime.parse(expiresAt).toInstant().toEpochMilli()
        Duration.ofMillis((expiryMillis - nowMillis).coerceAtLeast(0L)).seconds
    }.getOrDefault(0L)
    val days = remainingSeconds / 86_400
    val hours = (remainingSeconds % 86_400) / 3_600
    val minutes = (remainingSeconds % 3_600) / 60
    val seconds = remainingSeconds % 60
    return String.format(Locale.US, "%d hari • %02d:%02d:%02d", days, hours, minutes, seconds)
}

@Composable
private fun PlaceholderScreen(padding: PaddingValues, title: String, description: String) {
    Column(
        Modifier.fillMaxSize().background(Bg).padding(padding).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(description, color = Muted)
        Spacer(Modifier.height(18.dp))
        Text("This module is scheduled for the next development phase.", color = Accent, fontSize = 12.sp)
    }
}
