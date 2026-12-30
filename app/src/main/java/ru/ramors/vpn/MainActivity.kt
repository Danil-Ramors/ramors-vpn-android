package ru.ramors.vpn

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.ramors.vpn.data.VpnDefaults
import ru.ramors.vpn.data.VpnPrefs
import ru.ramors.vpn.ui.theme.RamorsColors
import ru.ramors.vpn.ui.theme.RamorsVpnTheme
import ru.ramors.vpn.vpn.CertPrompt
import ru.ramors.vpn.vpn.ConnectionState
import ru.ramors.vpn.vpn.DiagItem
import ru.ramors.vpn.vpn.DnsDiagnostics
import ru.ramors.vpn.vpn.RamorsVpnService
import ru.ramors.vpn.vpn.UpdateChecker
import ru.ramors.vpn.vpn.UpdateInfo
import ru.ramors.vpn.vpn.VpnState
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val prefs = VpnPrefs(applicationContext)
        setContent {
            RamorsVpnTheme(darkTheme = true) {
                RamorsVpnScreen(prefs = prefs)
            }
        }
    }
}

@Composable
private fun RamorsVpnScreen(prefs: VpnPrefs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snap by VpnState.snapshot.collectAsState()

    var selectedGroup by remember { mutableStateOf(prefs.group) }
    var username by remember { mutableStateOf(prefs.getUsername(selectedGroup)) }
    var password by remember { mutableStateOf(prefs.getPassword(selectedGroup)) }
    var otp by remember { mutableStateOf("") } // NEVER saved to disk
    var rememberCreds by remember { mutableStateOf(prefs.rememberCredentials) }
    var showPassword by remember { mutableStateOf(false) }

    var showSettings by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }
    var diagRunning by remember { mutableStateOf(false) }
    var diagResults by remember { mutableStateOf<List<DiagItem>>(emptyList()) }
    var updateInfo by remember { mutableStateOf<UpdateInfo?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(snap.state) {
        while (snap.state == ConnectionState.CONNECTED) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    // Clear OTP automatically once connection succeeds or fails
    LaunchedEffect(snap.state) {
        if (snap.state == ConnectionState.CONNECTED || snap.state == ConnectionState.ERROR) {
            otp = ""
        }
    }

    var pendingStart by remember { mutableStateOf(false) }

    fun launchServiceConnect() {
        val cleanUser = username.trim()
        val cleanGroup = selectedGroup
        val cleanOtp = if (cleanGroup == VpnDefaults.GROUP_ADMINS) otp.trim() else ""

        if (rememberCreds) {
            prefs.rememberCredentials = true
            prefs.setUsername(cleanGroup, cleanUser)
            prefs.setPassword(cleanGroup, password)
        } else {
            prefs.rememberCredentials = false
            prefs.clearPassword(cleanGroup)
        }
        prefs.group = cleanGroup

        val intent = Intent(context, RamorsVpnService::class.java).apply {
            action = RamorsVpnService.ACTION_CONNECT
            putExtra(RamorsVpnService.EXTRA_SERVER, prefs.server)
            putExtra(RamorsVpnService.EXTRA_GROUP, cleanGroup)
            putExtra(RamorsVpnService.EXTRA_USERNAME, cleanUser)
            putExtra(RamorsVpnService.EXTRA_PASSWORD, password)
            if (cleanOtp.isNotEmpty()) {
                putExtra(RamorsVpnService.EXTRA_OTP, cleanOtp)
            }
            putExtra(RamorsVpnService.EXTRA_DNS_SERVER, prefs.dnsServer)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && pendingStart) {
            pendingStart = false
            launchServiceConnect()
        } else {
            pendingStart = false
            Toast.makeText(context, "Разрешение на VPN не выдано", Toast.LENGTH_SHORT).show()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission */ }

    fun onConnectClicked() {
        if (snap.state == ConnectionState.CONNECTED ||
            snap.state == ConnectionState.CONNECTING ||
            snap.state == ConnectionState.DISCONNECTING
        ) {
            context.startService(
                Intent(context, RamorsVpnService::class.java).apply {
                    action = RamorsVpnService.ACTION_DISCONNECT
                }
            )
            return
        }

        if (username.isBlank() || password.isEmpty()) {
            Toast.makeText(context, "Введите логин и пароль", Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedGroup == VpnDefaults.GROUP_ADMINS && otp.trim().length < 6) {
            Toast.makeText(context, "Введите 6-значный 2FA-код для Admins", Toast.LENGTH_SHORT).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        val prepare = VpnService.prepare(context)
        if (prepare != null) {
            pendingStart = true
            vpnPermissionLauncher.launch(prepare)
        } else {
            launchServiceConnect()
        }
    }

    fun switchGroup(group: String) {
        if (group == selectedGroup) return
        selectedGroup = group
        prefs.group = group
        username = prefs.getUsername(group)
        password = prefs.getPassword(group)
        otp = ""
    }

    val scroll = rememberScrollState()
    val isBusy = snap.state == ConnectionState.CONNECTING || snap.state == ConnectionState.DISCONNECTING
    val isConnected = snap.state == ConnectionState.CONNECTED
    val accentColor = when (snap.state) {
        ConnectionState.CONNECTED -> RamorsColors.Ok
        ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> RamorsColors.Warn
        ConnectionState.ERROR -> RamorsColors.Danger
        ConnectionState.DISCONNECTED -> RamorsColors.Titanium
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RamorsColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF232226), Color(0xFF141416))))
                            .border(1.dp, RamorsColors.BorderStrong, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = RamorsColors.TitaniumHi,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column {
                        Text(
                            text = "RAMORS VPN",
                            color = RamorsColors.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        )
                        Text(
                            text = "v${BuildConfig.VERSION_NAME} · OpenConnect",
                            color = RamorsColors.Muted,
                            fontSize = 11.5.sp,
                        )
                    }
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Настройки",
                        tint = RamorsColors.Titanium,
                    )
                }
            }

            // Status Hero Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = RamorsColors.Surface,
                border = BorderStroke(1.dp, if (isConnected) RamorsColors.Ok.copy(alpha = 0.45f) else RamorsColors.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = 0.14f))
                                    .border(1.dp, accentColor.copy(alpha = 0.5f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        color = accentColor,
                                        strokeWidth = 2.4.dp,
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isConnected) Icons.Rounded.CheckCircle else Icons.Rounded.PowerSettingsNew,
                                        contentDescription = null,
                                        tint = accentColor,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                            Column {
                                Text(
                                    text = when (snap.state) {
                                        ConnectionState.CONNECTED -> "Подключено"
                                        ConnectionState.CONNECTING -> "Подключение…"
                                        ConnectionState.DISCONNECTING -> "Отключение…"
                                        ConnectionState.ERROR -> "Ошибка"
                                        ConnectionState.DISCONNECTED -> "Отключено"
                                    },
                                    color = RamorsColors.Text,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when (snap.state) {
                                        ConnectionState.CONNECTED -> "${snap.group.uppercase()} · ${snap.tunnelMode} · ${formatDuration(snap.connectedAtMs, nowMs)}"
                                        else -> prefs.server
                                    },
                                    color = RamorsColors.Muted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (isConnected) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MiniStat("VPN IP", snap.vpnIp.ifBlank { "—" }, Modifier.weight(1f))
                            MiniStat("DNS", snap.dnsServer.ifBlank { "—" }, Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MiniStat("Отправлено", formatBytes(snap.txBytes), Modifier.weight(1f))
                            MiniStat("Получено", formatBytes(snap.rxBytes), Modifier.weight(1f))
                        }
                    }

                    if (snap.state == ConnectionState.ERROR && snap.lastError.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = RamorsColors.DangerSoft,
                            border = BorderStroke(1.dp, RamorsColors.Danger.copy(alpha = 0.4f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = RamorsColors.Danger, modifier = Modifier.size(18.dp))
                                Text(snap.lastError, color = RamorsColors.Text, fontSize = 12.5.sp)
                            }
                        }
                    }

                    Button(
                        onClick = { onConnectClicked() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when (snap.state) {
                                ConnectionState.CONNECTED -> RamorsColors.Danger
                                ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> RamorsColors.SurfaceHover
                                else -> RamorsColors.Titanium
                            },
                            contentColor = when (snap.state) {
                                ConnectionState.CONNECTED -> Color.White
                                ConnectionState.CONNECTING, ConnectionState.DISCONNECTING -> RamorsColors.Text
                                else -> RamorsColors.InkOnTi
                            },
                        ),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = when (snap.state) {
                                ConnectionState.CONNECTED -> "Отключить"
                                ConnectionState.CONNECTING -> "Отменить подключение"
                                ConnectionState.DISCONNECTING -> "Отключаюсь…"
                                else -> "Подключиться"
                            },
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            // Auth Card (Team / Admins switcher)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = RamorsColors.Surface,
                border = BorderStroke(1.dp, RamorsColors.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Segmented Toggle: Team / Admins
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(RamorsColors.InputBg)
                            .border(1.dp, RamorsColors.Border, RoundedCornerShape(12.dp))
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        GroupTab(
                            label = "Team",
                            icon = Icons.Rounded.Group,
                            selected = selectedGroup == VpnDefaults.GROUP_TEAM,
                            enabled = !isConnected && !isBusy,
                            onClick = { switchGroup(VpnDefaults.GROUP_TEAM) },
                            modifier = Modifier.weight(1f),
                        )
                        GroupTab(
                            label = "Admins · 2FA",
                            icon = Icons.Rounded.AdminPanelSettings,
                            selected = selectedGroup == VpnDefaults.GROUP_ADMINS,
                            enabled = !isConnected && !isBusy,
                            onClick = { switchGroup(VpnDefaults.GROUP_ADMINS) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    val fieldColors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RamorsColors.Titanium,
                        unfocusedBorderColor = RamorsColors.BorderStrong,
                        focusedTextColor = RamorsColors.Text,
                        unfocusedTextColor = RamorsColors.Text,
                        focusedLabelColor = RamorsColors.TitaniumHi,
                        unfocusedLabelColor = RamorsColors.Muted,
                        focusedContainerColor = RamorsColors.InputBg,
                        unfocusedContainerColor = RamorsColors.InputBg,
                        cursorColor = RamorsColors.TitaniumHi,
                    )

                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Логин") },
                        singleLine = true,
                        enabled = !isConnected && !isBusy,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("Пароль") },
                        singleLine = true,
                        enabled = !isConnected && !isBusy,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showPassword) "Скрыть пароль" else "Показать пароль",
                                    tint = RamorsColors.Muted,
                                )
                            }
                        },
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    AnimatedVisibility(visible = selectedGroup == VpnDefaults.GROUP_ADMINS) {
                        OutlinedTextField(
                            value = otp,
                            onValueChange = { raw ->
                                otp = raw.filter(Char::isDigit).take(6)
                            },
                            label = { Text("2FA код (не сохраняется)") },
                            placeholder = { Text("6 цифр из аутентификатора", color = RamorsColors.Muted) },
                            leadingIcon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = RamorsColors.Titanium) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val text = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                    val digits = text.filter(Char::isDigit).take(6)
                                    if (digits.isNotEmpty()) {
                                        otp = digits
                                    } else {
                                        Toast.makeText(context, "В буфере нет кода", Toast.LENGTH_SHORT).show()
                                    }
                                }) {
                                    Icon(Icons.Rounded.ContentPaste, contentDescription = "Вставить 2FA-код", tint = RamorsColors.Titanium)
                                }
                            },
                            singleLine = true,
                            enabled = !isConnected && !isBusy,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                            colors = fieldColors,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isConnected && !isBusy) { rememberCreds = !rememberCreds },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = rememberCreds,
                            onCheckedChange = if (!isConnected && !isBusy) { v -> rememberCreds = v } else null,
                            colors = CheckboxDefaults.colors(
                                checkedColor = RamorsColors.Titanium,
                                checkmarkColor = RamorsColors.InkOnTi,
                                uncheckedColor = RamorsColors.Muted,
                            ),
                        )
                        Column {
                            Text("Запомнить логин и пароль", color = RamorsColors.TextSoft, fontSize = 13.sp)
                            Text(
                                text = if (selectedGroup == VpnDefaults.GROUP_ADMINS) {
                                    "Пароль шифруется в Android Keystore, 2FA-код никогда не сохраняется"
                                } else {
                                    "Для группы Team вход только по паролю (шифруется в Keystore)"
                                },
                                color = RamorsColors.Muted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }

            // Quick Actions & Diagnostics Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = RamorsColors.Surface,
                border = BorderStroke(1.dp, RamorsColors.Border),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (!diagRunning) {
                                    diagRunning = true
                                    scope.launch {
                                        diagResults = DnsDiagnostics.run(prefs.dnsServer)
                                        diagRunning = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, RamorsColors.BorderStrong),
                        ) {
                            Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(16.dp), tint = RamorsColors.TitaniumHi)
                            Spacer(Modifier.width(6.dp))
                            Text(if (diagRunning) "Проверка…" else "Проверить DNS", color = RamorsColors.Text, fontSize = 12.5.sp)
                        }

                        OutlinedButton(
                            onClick = { openRamorsHubOrDesk(context, selectedGroup == VpnDefaults.GROUP_ADMINS) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, RamorsColors.BorderStrong),
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp), tint = RamorsColors.TitaniumHi)
                            Spacer(Modifier.width(6.dp))
                            Text("RAMORS HUB", color = RamorsColors.Text, fontSize = 12.5.sp)
                        }
                    }

                    if (diagResults.isNotEmpty()) {
                        HorizontalDivider(color = RamorsColors.Border)
                        diagResults.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(item.title, color = RamorsColors.TextSoft, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                Text(
                                    text = if (item.ok) item.detail else "✗ ${item.detail}",
                                    color = if (item.ok) RamorsColors.Ok else RamorsColors.Danger,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            // Expandable Logs Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = RamorsColors.Surface,
                border = BorderStroke(1.dp, RamorsColors.Border),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLogs = !showLogs }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Журнал (${snap.logs.size})",
                            color = RamorsColors.TextSoft,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (snap.logs.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cb.setPrimaryClip(ClipData.newPlainText("RAMORS VPN Log", snap.logs.joinToString("\n")))
                                        Toast.makeText(context, "Журнал скопирован", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Копировать журнал", tint = RamorsColors.Muted, modifier = Modifier.size(16.dp))
                                }
                            }
                            Icon(
                                imageVector = if (showLogs) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = RamorsColors.Muted,
                            )
                        }
                    }
                    AnimatedVisibility(visible = showLogs) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(RamorsColors.TermBg)
                                .border(1.dp, RamorsColors.Border, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                        ) {
                            val text = if (snap.logs.isEmpty()) "Журнал пуст" else snap.logs.takeLast(60).joinToString("\n")
                            Text(
                                text = text,
                                color = RamorsColors.TextSoft,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 15.sp,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
        }
    }

    // Peer Cert TOFU Dialog
    snap.certPrompt?.let { prompt ->
        CertTrustDialog(
            prompt = prompt,
            onAccept = { VpnState.resolveCertPrompt(true) },
            onReject = { VpnState.resolveCertPrompt(false) },
        )
    }

    // Settings Dialog
    if (showSettings) {
        SettingsDialog(
            prefs = prefs,
            checkingUpdate = checkingUpdate,
            updateInfo = updateInfo,
            onCheckUpdate = {
                checkingUpdate = true
                scope.launch {
                    updateInfo = UpdateChecker.check()
                    checkingUpdate = false
                }
            },
            onOpenDownload = { url ->
                if (url.isNotBlank()) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            },
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun GroupTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) RamorsColors.Titanium else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) RamorsColors.InkOnTi else RamorsColors.Muted,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) RamorsColors.InkOnTi else RamorsColors.TextSoft,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(RamorsColors.InputBg)
            .border(1.dp, RamorsColors.Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(label, color = RamorsColors.Muted, fontSize = 10.5.sp)
        Text(value, color = RamorsColors.Text, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CertTrustDialog(
    prompt: CertPrompt,
    onAccept: () -> Unit,
    onReject: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onReject,
        containerColor = RamorsColors.Surface,
        title = { Text("Подтверждение сертификата", color = RamorsColors.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Сервер: ${prompt.host}", color = RamorsColors.TextSoft, fontSize = 13.sp)
                Text(prompt.reason, color = RamorsColors.Warn, fontSize = 12.sp)
                if (prompt.hash.isNotBlank()) {
                    Text(
                        text = prompt.hash,
                        color = RamorsColors.TitaniumHi,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onAccept,
                colors = ButtonDefaults.buttonColors(containerColor = RamorsColors.Titanium, contentColor = RamorsColors.InkOnTi),
            ) {
                Text("Доверять")
            }
        },
        dismissButton = {
            TextButton(onClick = onReject) {
                Text("Отклонить", color = RamorsColors.Danger)
            }
        },
    )
}

@Composable
private fun SettingsDialog(
    prefs: VpnPrefs,
    checkingUpdate: Boolean,
    updateInfo: UpdateInfo?,
    onCheckUpdate: () -> Unit,
    onOpenDownload: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var server by remember { mutableStateOf(prefs.server) }
    var dnsServer by remember { mutableStateOf(prefs.dnsServer) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = RamorsColors.Titanium,
        unfocusedBorderColor = RamorsColors.BorderStrong,
        focusedTextColor = RamorsColors.Text,
        unfocusedTextColor = RamorsColors.Text,
        focusedLabelColor = RamorsColors.TitaniumHi,
        unfocusedLabelColor = RamorsColors.Muted,
        focusedContainerColor = RamorsColors.InputBg,
        unfocusedContainerColor = RamorsColors.InputBg,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RamorsColors.Surface,
        title = { Text("Настройки", color = RamorsColors.Text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it },
                    label = { Text("Сервер VPN") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = dnsServer,
                    onValueChange = { dnsServer = it },
                    label = { Text("DNS-сервер (fallback)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = {
                    prefs.clearTrustedCerts()
                    Toast.makeText(context, "Список доверенных сертификатов очищен", Toast.LENGTH_SHORT).show()
                }) {
                    Text("Сбросить закреплённые сертификаты", color = RamorsColors.Warn, fontSize = 12.5.sp)
                }
                HorizontalDivider(color = RamorsColors.Border)
                OutlinedButton(
                    onClick = onCheckUpdate,
                    enabled = !checkingUpdate,
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, RamorsColors.BorderStrong),
                ) {
                    Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp), tint = RamorsColors.TitaniumHi)
                    Spacer(Modifier.width(6.dp))
                    Text(if (checkingUpdate) "Проверка…" else "Проверить обновления", color = RamorsColors.Text)
                }
                if (updateInfo != null) {
                    Text(
                        text = updateInfo.message,
                        color = if (updateInfo.hasUpdate) RamorsColors.Ok else RamorsColors.Muted,
                        fontSize = 12.sp,
                    )
                    if (updateInfo.hasUpdate && updateInfo.downloadUrl.isNotBlank()) {
                        TextButton(onClick = { onOpenDownload(updateInfo.downloadUrl) }) {
                            Text("Скачать APK v${updateInfo.latestVersion}", color = RamorsColors.TitaniumHi)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    prefs.server = server
                    prefs.dnsServer = dnsServer
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = RamorsColors.Titanium, contentColor = RamorsColors.InkOnTi),
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть", color = RamorsColors.Muted)
            }
        },
    )
}

private fun openRamorsHubOrDesk(context: Context, preferAdmin: Boolean) {
    val pkgs = if (preferAdmin) listOf("ru.ramors.app", "ru.ramors.app.team") else listOf("ru.ramors.app.team", "ru.ramors.app")
    val pm = context.packageManager
    for (pkg in pkgs) {
        val launch = pm.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            context.startActivity(launch)
            return
        }
    }
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(VpnDefaults.DESK_URL)))
}

private fun formatDuration(startMs: Long?, nowMs: Long): String {
    if (startMs == null || nowMs <= startMs) return "00:00"
    val totalSec = (nowMs - startMs) / 1000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.2f МБ", mb)
    return String.format(Locale.US, "%.2f ГБ", mb / 1024.0)
}
