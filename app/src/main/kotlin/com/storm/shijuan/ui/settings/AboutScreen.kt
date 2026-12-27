package com.storm.shijuan.ui.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.storm.shijuan.BuildConfig
import com.storm.shijuan.ui.components.*
import com.storm.shijuan.ui.theme.AppThemeStyle
import com.storm.shijuan.ui.theme.LocalAppThemeStyle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.pow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(
    jmEnabled: Boolean = false,
    onJmEnabledChanged: (Boolean) -> Unit = {},
    onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val isMiuix = LocalAppThemeStyle.current == AppThemeStyle.MiuiX
    val miuixScrollBehavior = top.yukonga.miuix.kmp.basic.MiuixScrollBehavior()
    val appIcon = remember(ctx) {
        runCatching {
            ctx.packageManager.getApplicationIcon(ctx.applicationInfo).toBitmap(192, 192).asImageBitmap()
        }.getOrNull()
    }
    var iconPressing by remember { mutableStateOf(false) }
    val iconScale by animateFloatAsState(
        targetValue = if (iconPressing) 0.92f else 1f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "about-icon-press",
    )
    val vibrator = remember(ctx) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            (ctx.getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            ctx.getSystemService(android.content.Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        }
    }
    val maintainers = remember {
        listOf(
            Triple("stormsnow2233", "项目作者 / 核心维护者", "https://github.com/stormsnow2233") to com.storm.shijuan.R.drawable.avatar_stormsnow2233,
            Triple("StarWhiteIsBusy", "核心贡献者 / 维护者", "https://github.com/StarWhiteIsBusy") to com.storm.shijuan.R.drawable.avatar_starwhiteisbusy,
        )
    }

    Scaffold(
        modifier = if (isMiuix) Modifier.nestedScroll(miuixScrollBehavior.nestedScrollConnection) else Modifier,
        containerColor = Color.Transparent,
        topBar = {
            if (isMiuix) {
                top.yukonga.miuix.kmp.basic.SmallTopAppBar(
                    title = "关于",
                    color = Color.Transparent,
                    scrollBehavior = miuixScrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("关于", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .adaptiveOverScroll()
                .verticalScroll(rememberPersistedScrollState("settings_about"))
                .padding(horizontal = 16.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                    .clip(RoundedCornerShape(22.dp))
                    .pointerInput(jmEnabled) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            iconPressing = true
                            val vibJob = scope.launch {
                                val startMs = System.currentTimeMillis()
                                val totalMs = 5_000L
                                while (true) {
                                    val elapsed = System.currentTimeMillis() - startMs
                                    if (elapsed >= totalMs) {
                                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                            vibrator?.vibrate(
                                                android.os.VibrationEffect.createOneShot(
                                                    120L,
                                                    android.os.VibrationEffect.DEFAULT_AMPLITUDE,
                                                )
                                            )
                                        } else {
                                            @Suppress("DEPRECATION")
                                            vibrator?.vibrate(120L)
                                        }
                                        if (!jmEnabled) {
                                            onJmEnabledChanged(true)
                                            Toast.makeText(ctx, "JM 源已解锁", Toast.LENGTH_SHORT).show()
                                        } else {
                                            Toast.makeText(ctx, "JM 源已处于开启状态", Toast.LENGTH_SHORT).show()
                                        }
                                        break
                                    }
                                    val p = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                                    val pulseMs = (16f + p * 16f).toLong()
                                    val amp = (65f + p * 190f).toInt().coerceIn(1, 255)
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                        vibrator?.vibrate(android.os.VibrationEffect.createOneShot(pulseMs, amp))
                                    } else {
                                        @Suppress("DEPRECATION")
                                        vibrator?.vibrate(pulseMs)
                                    }
                                    // 类似 Android 16 彩蛋的“慢 -> 快”渐进加速节奏
                                    val intervalMs = (620.0 * (1.0 - p).pow(1.6) + 55.0).toLong()
                                    delay(intervalMs)
                                }
                            }
                            try {
                                waitForUpOrCancellation()
                            } finally {
                                vibJob.cancel()
                                iconPressing = false
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (appIcon != null) {
                    Image(
                        bitmap = appIcon,
                        contentDescription = "拾卷",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.AutoStories,
                                contentDescription = "拾卷",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(44.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "拾卷",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(28.dp))
            Column(Modifier.fillMaxWidth()) {
                MiuixSectionHeader("作者")
                MiuixCardGroup {
                    maintainers.forEachIndexed { idx, (info, avatarRes) ->
                        val (name, role, url) = info
                        if (idx > 0) MiuixDivider(hasIcon = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    runCatching {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Image(
                                painter = androidx.compose.ui.res.painterResource(id = avatarRes),
                                contentDescription = name,
                                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = role,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        }
                    }
                    MiuixDivider(hasIcon = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = "Antigravity",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Antigravity",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = "AI 协作者 / 工程构建助手",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            MiuixSectionHeader("致谢")
            MiuixCardGroup {
                val thanksList = listOf(
                    Triple("Miuix", "澎湃风格 Compose UI 组件库", "https://github.com/compose-miuix/miuix"),
                    Triple("OkHttp", "高性能 HTTP 网络请求库", "https://github.com/square/okhttp"),
                    Triple("Jsoup", "HTML 解析与网页抓取库", "https://github.com/jhy/jsoup"),
                    Triple("Coil", "Compose 异步图片加载库", "https://github.com/coil-kt/coil"),
                    Triple("Jetpack Compose", "Google 声明式 UI 框架", "https://github.com/androidx/androidx"),
                    Triple("EhViewer", "下载页交互与悬浮操作参考", "https://github.com/FooIbar/EhViewer"),
                    Triple("Obsidian", "阅读笔记 Vault 知识库同步与 Markdown 导出生态", "https://obsidian.md"),
                    Triple("静读天下 (Moon+ Reader)", "云同步设置项与进书进度同步交互参考", "https://www.moondownload.com/"),
                    Triple("MewX LightNovelLibrary", "轻小说文库中继加速架构思路参考", "https://github.com/MewX/light-novel-library_Wenku8_Android"),
                )
                thanksList.forEachIndexed { index, (name, desc, url) ->
                    if (index > 0) MiuixDivider(hasIcon = false)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                            contentDescription = "打开仓库",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Image(
                painter = painterResource(id = com.storm.shijuan.R.drawable.winefox_thanks),
                contentDescription = "酒狐感谢",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(20.dp)),
            )
            Spacer(Modifier.height(20.dp))
            TextButton(
                onClick = {
                    val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("QQ交流群", "892101334"))
                    Toast.makeText(ctx, "已复制 QQ 交流群号：892101334", Toast.LENGTH_SHORT).show()
                }
            ) {
                Text(
                    text = "QQ 交流群：892101334",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

