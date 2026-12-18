package com.roottools.macchanger

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BgDark = Color(0xFF0F172A)
private val CardDark = Color(0xFF1E293B)
private val ConsoleBg = Color(0xFF020617)
private val BorderSubtle = Color(0xFF334155)
private val AccentSky = Color(0xFF38BDF8)
private val AccentGreen = Color(0xFF34D399)
private val AccentRed = Color(0xFFF87171)
private val AccentAmber = Color(0xFFFBBF24)
private val TextPrimary = Color(0xFFF1F5F9)
private val TextSecondary = Color(0xFF94A3B8)

private val AppDarkColorScheme = darkColorScheme(
    primary = AccentSky,
    onPrimary = Color(0xFF082F49),
    secondary = AccentGreen,
    background = BgDark,
    onBackground = TextPrimary,
    surface = CardDark,
    onSurface = TextPrimary,
    surfaceVariant = Color(0xFF263449),
    onSurfaceVariant = TextSecondary,
    error = AccentRed,
    outline = BorderSubtle
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = AppDarkColorScheme) {
                MacChangerScreen()
            }
        }
    }
}

@Composable
private fun MacChangerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { MacChangerController(context, scope) }
    var showOriginalMacDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        controller.initialize()
    }

    Scaffold(
        containerColor = BgDark,
        bottomBar = {
            Surface(
                color = Color(0xFF0B1220),
                border = BorderStroke(1.dp, BorderSubtle.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_info),
                        contentDescription = null,
                        tint = AccentAmber,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "使用前請先將手機該 Wi-Fi 的隱私設定改為『使用裝置 MAC』",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            HeaderSection(
                rootStatus = controller.rootStatus,
                lspStatus = controller.lspStatus,
                isBusy = controller.isBusy,
                onRecheck = { controller.initialize() }
            )

            StatusCard(
                currentMac = controller.currentMac,
                originalMac = controller.originalMac,
                isBusy = controller.isBusy,
                rootGranted = controller.rootStatus == RootStatus.GRANTED,
                onRefresh = { controller.refreshStatus() },
                onManageOriginalMac = { showOriginalMacDialog = true }
            )

            TargetMacInputSection(
                value = controller.targetMacInput,
                validation = controller.targetMacValidation,
                enabled = !controller.isBusy,
                onValueChange = { controller.onTargetMacInputChanged(it) },
                onRandomize = { controller.generateRandomTargetMac() }
            )

            ActionButtonsSection(
                isBusy = controller.isBusy,
                busyMessage = controller.busyMessage,
                canApply = !controller.isBusy &&
                    controller.rootStatus == RootStatus.GRANTED &&
                    controller.isTargetMacValid,
                canRestore = !controller.isBusy &&
                    controller.rootStatus == RootStatus.GRANTED &&
                    !controller.originalMac.isNullOrBlank(),
                onApply = { controller.applyTargetMac() },
                onRestore = { controller.restoreOriginalMac() }
            )

            ConsoleLogSection(
                logs = controller.logs,
                isBusy = controller.isBusy,
                onInspectHook = { controller.inspectHookLog() },
                onCopyAll = {
                    val allText = controller.formatAllLogs()
                    if (allText.isNotBlank()) {
                        val clipboard =
                            context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("MAC Changer Console Log", allText))
                        Toast.makeText(context, "已複製全部 Log", Toast.LENGTH_SHORT).show()
                    }
                },
                onClear = { controller.clearLogs() },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }

    if (showOriginalMacDialog) {
        AlertDialog(
            onDismissRequest = { showOriginalMacDialog = false },
            containerColor = CardDark,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = {
                Text(
                    text = "管理原廠 MAC 備份",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "可從 /sys/class/net/wlan0/address 重新抓取目前位址並覆寫原廠紀錄，或清除目前保存的 original_mac。\n\n請確認目前裝置正處於原廠 MAC 狀態，再執行重新抓取。",
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showOriginalMacDialog = false
                        controller.recaptureOriginalMac()
                    },
                    enabled = controller.rootStatus == RootStatus.GRANTED && !controller.isBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentSky,
                        contentColor = Color(0xFF082F49)
                    )
                ) {
                    Text("重新抓取原廠 MAC", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showOriginalMacDialog = false
                            controller.clearOriginalMacRecord()
                        },
                        enabled = !controller.originalMac.isNullOrBlank() && !controller.isBusy
                    ) {
                        Text("重設清除", color = AccentRed)
                    }
                    TextButton(onClick = { showOriginalMacDialog = false }) {
                        Text("取消", color = TextSecondary)
                    }
                }
            }
        )
    }
}

@Composable
private fun HeaderSection(
    rootStatus: RootStatus,
    lspStatus: LspStatus,
    isBusy: Boolean,
    onRecheck: () -> Unit
) {
    val (rootText, rootColor, rootIcon) = when (rootStatus) {
        RootStatus.GRANTED -> Triple("Root 狀態：已授權", AccentGreen, R.drawable.ic_shield_check)
        RootStatus.DENIED -> Triple("Root 狀態：未授權", AccentRed, R.drawable.ic_shield_alert)
        RootStatus.CHECKING -> Triple("Root 狀態：檢查中...", AccentAmber, R.drawable.ic_shield_alert)
    }

    val (lspText, lspColor, lspIcon) = when (lspStatus) {
        LspStatus.ACTIVE_HOOKED -> Triple("LSPosed：已掛載", AccentGreen, R.drawable.ic_shield_check)
        LspStatus.ACTIVE_NO_WIFI_HOOK -> Triple("LSPosed：等待 Wi-Fi Hook", AccentAmber, R.drawable.ic_shield_alert)
        LspStatus.INACTIVE -> Triple("LSPosed：未啟用", AccentRed, R.drawable.ic_shield_alert)
        LspStatus.CHECKING -> Triple("LSPosed：檢查中...", AccentAmber, R.drawable.ic_shield_alert)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Wi-Fi MAC 修改器",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "wlan0 Root + LSPosed",
                color = TextSecondary,
                fontSize = 12.sp
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusBadge(
                text = rootText,
                color = rootColor,
                iconRes = rootIcon,
                enabled = !isBusy,
                onClick = onRecheck
            )
            StatusBadge(
                text = lspText,
                color = lspColor,
                iconRes = lspIcon,
                enabled = !isBusy,
                onClick = onRecheck
            )
        }
    }
}

@Composable
private fun StatusBadge(
    text: String,
    color: Color,
    iconRes: Int,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = text,
                color = color,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun StatusCard(
    currentMac: String?,
    originalMac: String?,
    isBusy: Boolean,
    rootGranted: Boolean,
    onRefresh: () -> Unit,
    onManageOriginalMac: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = CardDark,
        border = BorderStroke(1.dp, BorderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_wifi),
                        contentDescription = null,
                        tint = AccentSky,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "wlan0 位址狀態",
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, BorderSubtle),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_refresh),
                        contentDescription = "重新整理",
                        tint = AccentSky,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "重新整理",
                        color = TextPrimary,
                        fontSize = 12.sp
                    )
                }
            }

            HorizontalDivider(color = BorderSubtle.copy(alpha = 0.6f))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "目前 wlan0 實際 MAC",
                    color = TextSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = currentMac ?: if (rootGranted) "無法取得" else "等待 Root 授權",
                    color = if (currentMac != null) AccentSky else TextSecondary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "已備份的原廠 MAC",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Text(
                        text = originalMac ?: "尚未備份",
                        color = if (originalMac != null) AccentGreen else TextSecondary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                TextButton(
                    onClick = onManageOriginalMac,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "重新抓取 / 重設",
                        color = AccentAmber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun TargetMacInputSection(
    value: String,
    validation: MacValidationResult,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    onRandomize: () -> Unit
) {
    val isValid = validation is MacValidationResult.Valid
    val helperText = when (validation) {
        is MacValidationResult.Valid -> "格式正確（自動整理大小寫、無冒號、- 或空格）"
        is MacValidationResult.Invalid -> validation.reason
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                isError = !isValid,
                label = { Text("目標 MAC 位址") },
                placeholder = {
                    Text(
                        text = MacAddressManager.DEFAULT_TARGET_MAC,
                        fontFamily = FontFamily.Monospace
                    )
                },
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii
                ),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentSky,
                    unfocusedBorderColor = BorderSubtle,
                    errorBorderColor = AccentRed,
                    focusedContainerColor = CardDark,
                    unfocusedContainerColor = CardDark,
                    errorContainerColor = CardDark,
                    focusedLabelColor = AccentSky,
                    unfocusedLabelColor = TextSecondary
                ),
                modifier = Modifier.weight(1f)
            )

            OutlinedButton(
                onClick = onRandomize,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, AccentSky.copy(alpha = 0.65f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = CardDark,
                    contentColor = AccentSky,
                    disabledContentColor = TextSecondary.copy(alpha = 0.5f)
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .padding(top = 6.dp)
                    .height(54.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_shuffle),
                    contentDescription = "隨機產生 MAC",
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "隨機",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Text(
            text = helperText,
            color = if (isValid) TextSecondary else AccentRed,
            fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
}

@Composable
private fun ActionButtonsSection(
    isBusy: Boolean,
    busyMessage: String,
    canApply: Boolean,
    canRestore: Boolean,
    onApply: () -> Unit,
    onRestore: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onApply,
            enabled = canApply,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AccentSky,
                contentColor = Color(0xFF082F49),
                disabledContainerColor = BorderSubtle.copy(alpha = 0.5f),
                disabledContentColor = TextSecondary
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = busyMessage.ifBlank { "執行中..." },
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
            } else {
                Icon(
                    painter = painterResource(id = R.drawable.ic_check),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "一鍵修改 MAC",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
        }

        OutlinedButton(
            onClick = onRestore,
            enabled = canRestore,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(
                width = 1.dp,
                color = if (canRestore) AccentGreen.copy(alpha = 0.7f) else BorderSubtle
            ),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = AccentGreen,
                disabledContentColor = TextSecondary.copy(alpha = 0.5f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_rotate_ccw),
                contentDescription = null,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "一鍵還原原廠 MAC",
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp
            )
        }
    }
}

@Composable
private fun ConsoleLogSection(
    logs: List<ConsoleLogEntry>,
    isBusy: Boolean,
    onInspectHook: () -> Unit,
    onCopyAll: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .background(ConsoleBg, RoundedCornerShape(12.dp))
            .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_terminal),
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Console Log",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TextButton(
                    onClick = onInspectHook,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_shield_check),
                        contentDescription = "Hook 紀錄",
                        tint = AccentGreen,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "Hook",
                        color = AccentGreen,
                        fontSize = 11.sp
                    )
                }

                TextButton(
                    onClick = onCopyAll,
                    enabled = logs.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_copy),
                        contentDescription = "複製全部",
                        tint = if (logs.isNotEmpty()) AccentSky else TextSecondary.copy(alpha = 0.5f),
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "複製",
                        color = if (logs.isNotEmpty()) AccentSky else TextSecondary.copy(alpha = 0.5f),
                        fontSize = 11.sp
                    )
                }

                TextButton(
                    onClick = onClear,
                    enabled = logs.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_trash),
                        contentDescription = "清除紀錄",
                        tint = TextSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "清除",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        HorizontalDivider(
            color = BorderSubtle.copy(alpha = 0.5f),
            modifier = Modifier.padding(vertical = 6.dp)
        )

        if (logs.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "尚無執行紀錄",
                    color = TextSecondary.copy(alpha = 0.6f),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(logs, key = { it.id }) { entry ->
                    val titleColor = when (entry.level) {
                        LogLevel.INFO -> AccentSky
                        LogLevel.SUCCESS -> AccentGreen
                        LogLevel.ERROR -> AccentRed
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                color = CardDark.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "[${entry.timestamp}] ${entry.title}",
                            color = titleColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp
                        )
                        if (!entry.detail.isNullOrBlank()) {
                            Text(
                                text = entry.detail,
                                color = if (entry.level == LogLevel.ERROR) {
                                    AccentRed.copy(alpha = 0.9f)
                                } else {
                                    TextPrimary.copy(alpha = 0.85f)
                                },
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
