package com.personal.cardvault

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.personal.cardvault.ui.components.CardFacePreset
import com.personal.cardvault.ui.components.CardFlipAxis
import com.personal.cardvault.ui.components.FlippableCardFace
import com.personal.cardvault.ui.screens.vault.CardItemUiModel
import com.personal.cardvault.ui.screens.vault.VaultCardLayoutMode
import com.personal.cardvault.ui.screens.vault.VaultScreen
import com.personal.cardvault.ui.screens.vault.VaultUiState
import com.personal.cardvault.ui.theme.AppThemePreset
import com.personal.cardvault.ui.theme.CardVaultTheme
import com.personal.cardvault.ui.theme.ThemeDarkMode

/**
 * Debug-only visual inspection harness for verifying real Android HWUI + AGSL lighting,
 * shadows, edges, and 3D flip alignment on emulator without touching user data.
 */
class CardVisualCheckActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val mode = intent.getStringExtra("mode") ?: "carousel_angle"
        val yawDeg = intent.getFloatExtra("yaw", 0f)
        val pitchDeg = intent.getFloatExtra("pitch", 0f)
        val dark = intent.getBooleanExtra("dark", false)

        val blueArtBitmap = run {
            val bmp = Bitmap.createBitmap(640, 404, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 640f, 404f,
                    intArrayOf(0xFF3E4FA8.toInt(), 0xFF283A8A.toInt(), 0xFF1F2B6B.toInt()),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, 640f, 404f, paint)
            bmp.asImageBitmap()
        }

        setContent {
            CardVaultTheme(
                themePreset = AppThemePreset.ARCHIVAL_PAPER,
                darkMode = if (dark) ThemeDarkMode.DARK else ThemeDarkMode.LIGHT,
            ) {
                when (mode) {
                    "stack" -> {
                        val cards = remember {
                            listOf(
                                CardItemUiModel(1, "招商银行一卡通", "招商银行", "•••• 7122", CardFacePreset.TITANIUM, artBitmap = blueArtBitmap, number = "5240123456787122", network = "MASTERCARD", cardType = "DEBIT"),
                                CardItemUiModel(2, "工商银行工资卡", "工商银行", "•••• 4321", CardFacePreset.OBSIDIAN, number = "6212260200004321", network = "UNIONPAY", cardType = "DEBIT"),
                                CardItemUiModel(3, "中国银行外币卡", "中国银行", "•••• 1024", CardFacePreset.SLATE_GRID, number = "4563510000001024", network = "VISA", cardType = "CREDIT"),
                            )
                        }
                        VaultScreen(
                            state = VaultUiState.UNLOCKED,
                            cards = cards,
                            layoutMode = VaultCardLayoutMode.WALLET_STACK,
                            enableMotionEffects = false,
                        )
                    }
                    else -> {
                        // Exact replica of VaultCarouselContent's HorizontalPager + FlippableCardFace with controlled yaw/pitch
                        Scaffold(containerColor = MaterialTheme.colorScheme.surface) { inner ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(inner)
                                    .padding(top = 12.dp, bottom = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "VISUAL CHECK: yaw=${yawDeg}°, pitch=${pitchDeg}°, dark=$dark",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                                )
                                val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
                                HorizontalPager(
                                    state = pagerState,
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    pageSpacing = 4.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .zIndex(10f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp)
                                            .padding(top = 20.dp, bottom = 42.dp),
                                    ) {
                                        FlippableCardFace(
                                            name = "招商银行一卡通",
                                            issuer = "招商银行",
                                            numberPreview = "•••• 7122",
                                            preset = CardFacePreset.TITANIUM,
                                            artBitmap = blueArtBitmap,
                                            cardNumber = "5240123456787122",
                                            network = "MASTERCARD",
                                            cardType = "DEBIT",
                                            expiryDisplay = "08/29",
                                            cvvDisplay = "•••",
                                            elevation = 18.dp,
                                            flipAxis = CardFlipAxis.HORIZONTAL,
                                            enableGyroTilt = false,
                                            externalYawDegProvider = { yawDeg },
                                            externalPitchDegProvider = { pitchDeg },
                                            externalTiltXProvider = { (yawDeg / 25f).coerceIn(-1f, 1f) },
                                            externalTiltYProvider = { (-pitchDeg / 12f).coerceIn(-1f, 1f) },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .size(width = 20.dp, height = 6.dp),
                                    ) {}
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        modifier = Modifier
                                            .padding(horizontal = 4.dp)
                                            .size(6.dp),
                                    ) {}
                                }
                                Surface(
                                    shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp),
                                ) {
                                    Box(modifier = Modifier.fillMaxSize().padding(20.dp)) {
                                        Text("敏感信息工作台区域（检验遮挡与裁切边界）", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
