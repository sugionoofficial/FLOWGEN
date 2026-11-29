package com.flowgen.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Bg = Color(0xFF09090B)
private val Panel = Color(0xFF17171C)
private val Accent = Color(0xFFFF3038)
private val Muted = Color(0xFF96969F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                FlowGenApp {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://flow.google.com/")))
                }
            }
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Default.Home),
    Create("Create", Icons.Default.Add),
    History("History", Icons.Default.Collections),
    Profile("Profile", Icons.Default.Person)
}

@Composable
private fun FlowGenApp(onOpenGoogleFlow: () -> Unit) {
    var selectedTab by remember { mutableIntStateOf(0) }

    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Panel, contentColor = Color.White) {
                Tab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent,
                            selectedTextColor = Accent,
                            indicatorColor = Accent.copy(alpha = 0.13f),
                            unselectedIconColor = Muted,
                            unselectedTextColor = Muted
                        )
                    )
                }
            }
        }
    ) { padding ->
        when (Tab.entries[selectedTab]) {
            Tab.Home -> HomeScreen(padding, onOpenGoogleFlow)
            Tab.Create -> CreateScreen(padding, onOpenGoogleFlow)
            Tab.History -> PlaceholderScreen(padding, "Generation History", "Your generated images and videos will appear here.")
            Tab.Profile -> PlaceholderScreen(padding, "Your Profile", "Account, credits, subscription, and settings.")
        }
    }
}

@Composable
private fun HomeScreen(padding: PaddingValues, onOpenGoogleFlow: () -> Unit) {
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
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Create without limits.", fontSize = 29.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
                Text("One workspace for your AI image and video workflow.", color = Muted, fontSize = 14.sp)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).background(Accent.copy(alpha = 0.14f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Accent)
                        }
                        Spacer(Modifier.size(12.dp))
                        Column {
                            Text("GOOGLE FLOW", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                            Text("Official Flow workspace", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text("Continue to Google Flow using the secure browser sign-in flow.", color = Muted, fontSize = 13.sp)
                    Button(onClick = onOpenGoogleFlow, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent), shape = RoundedCornerShape(12.dp)) {
                        Text("Open Google Flow", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item { Text("CREATE WITH AI", color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp) }
        item { FeatureCard("Image Generator", "Create images with connected AI providers.", Icons.Default.Collections, "Coming in next phase") }
        item { FeatureCard("Video Generator", "Generate video through configured providers.", Icons.Default.VideoLibrary, "Coming in next phase") }
        item { Text("Workspace foundation is ready. Authentication and generation services are the next implementation stage.", color = Muted, fontSize = 12.sp, lineHeight = 18.sp) }
    }
}

@Composable
private fun CreateScreen(padding: PaddingValues, onOpenGoogleFlow: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Bg).padding(padding).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Create", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("Choose the creation workspace.", color = Muted)
        FeatureCard("Google Flow", "Open the official Google Flow workspace.", Icons.Default.PlayArrow, "Open official site", onOpenGoogleFlow)
        FeatureCard("AI Image", "Provider-based image generation.", Icons.Default.Collections, "Integration pending")
        FeatureCard("AI Video", "Provider-based video generation.", Icons.Default.VideoLibrary, "Integration pending")
    }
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
