package br.allan.itag

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val dark = isSystemInDarkTheme()
            val gc = glassColors(dark)
            val scheme = if (dark) darkColorScheme(primary = Glass.Brick) else lightColorScheme(primary = Glass.Brick)
            MaterialTheme(colorScheme = scheme) {
                CompositionLocalProvider(LocalGlassColors provides gc, LocalContentColor provides gc.ink) {
                    GlassScaffold { AppScreen() }
                }
            }
        }
    }
}

fun neededPermissions(): Array<String> {
    val p = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 31) {
        p += Manifest.permission.BLUETOOTH_SCAN
        p += Manifest.permission.BLUETOOTH_CONNECT
    }
    if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
    return p.toTypedArray()
}

private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR"))
private fun time(t: Long) = fmt.format(Date(t))

@Composable
fun AppScreen() {
    val ctx = LocalContext.current
    val c = LocalGlassColors.current
    val tags by Repo.tags.collectAsStateWithLifecycle()
    val events by Repo.events.collectAsStateWithLifecycle()
    val alarm by Repo.alarm.collectAsStateWithLifecycle()

    fun allGranted() = neededPermissions().all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember { mutableStateOf(allGranted()) }
    var scanning by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<Tag?>(null) }
    var mapFor by remember { mutableStateOf<String?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = allGranted()
        if (granted) TagService.sync(ctx)
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        TagService.sync(ctx)
    }

    LaunchedEffect(Unit) {
        if (!granted) permLauncher.launch(neededPermissions()) else TagService.sync(ctx)
    }

    if (mapFor == null) Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 12.dp,
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 110.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(Modifier.padding(start = 6.dp, top = 8.dp, bottom = 4.dp)) {
                    Text("iTag", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = c.ink, lineHeight = 42.sp)
                    val on = tags.count { it.connected }
                    Text(
                        if (tags.isEmpty()) "Nenhuma tag cadastrada" else "$on de ${tags.size} conectada(s)",
                        fontSize = 15.sp, color = c.mute
                    )
                }
            }

            if (alarm != null) item {
                GlassPanel(tint = Glass.Brick.copy(alpha = .82f)) {
                    Text("Alarme", fontSize = 13.sp, color = Color.White.copy(alpha = .8f))
                    Text(alarm ?: "", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    GlassButton("Parar alarme", { Alarm.stop() }, Modifier.fillMaxWidth())
                }
            }

            if (!granted) item {
                Notice(
                    "O app precisa de Bluetooth, local (para achar a tag e guardar onde ela foi vista) e notificações.",
                    "Conceder permissões"
                ) { permLauncher.launch(neededPermissions()) }
            } else {
                val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
                if (adapter != null && !adapter.isEnabled) item {
                    Notice("O Bluetooth está desligado.", "Ligar Bluetooth") {
                        @SuppressLint("MissingPermission")
                        val i = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                        enableBt.launch(i)
                    }
                }
                val pm = ctx.getSystemService(PowerManager::class.java)
                if (pm != null && !pm.isIgnoringBatteryOptimizations(ctx.packageName)) item {
                    Notice(
                        "Para não perder a conexão com a tela desligada, libere o app da economia de bateria.",
                        "Liberar"
                    ) {
                        @SuppressLint("BatteryLife")
                        val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                        runCatching { ctx.startActivity(i) }
                    }
                }
            }

            if (tags.isEmpty() && granted) item {
                GlassPanel {
                    Text("Comece por aqui", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("Aperte o botão da tag para ela acordar e toque em Adicionar tag.", color = c.mute)
                }
            }

            items(tags, key = { it.address }) { t ->
                TagCard(t, onRename = { renaming = t.address }, onRemove = { removing = t }, onWhere = { mapFor = t.address })
            }

            if (events.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { SectionTitle("Histórico") }
                        GlassButton("Limpar", { Repo.clearEvents() })
                    }
                }
                item {
                    GlassPanel(padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
                        events.take(40).forEachIndexed { i, e ->
                            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.ink.copy(alpha = .08f)))
                            Row(
                                Modifier.fillMaxWidth()
                                    .then(if (e.lat != null) Modifier.clickable { openMap(ctx, e.lat, e.lon!!) } else Modifier)
                                    .padding(vertical = 10.dp)
                            ) {
                                Text(time(e.time), fontSize = 13.sp, color = c.mute, modifier = Modifier.width(104.dp))
                                Text(
                                    e.text + if (e.lat != null) "  ·  ver no mapa" else "",
                                    fontSize = 14.sp, color = c.ink
                                )
                            }
                        }
                    }
                }
            }
        }

        // Barra inferior flutuante de vidro
        if (granted) Box(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 18.dp)
        ) {
            GlassButton("+  Adicionar tag", { scanning = true }, Modifier.widthIn(min = 220.dp), accent = Glass.Brick)
        }
    }

    mapFor?.let { addr -> LossScreen(addr) { mapFor = null } }

    if (scanning) ScanDialog(onClose = { scanning = false }, onAdded = { addr -> scanning = false; renaming = addr })
    renaming?.let { addr -> tags.firstOrNull { it.address == addr }?.let { t -> PersonalizeDialog(t) { renaming = null } } }
    removing?.let { t ->
        GlassDialog(onDismiss = { removing = null }) {
            Text("Remover ${t.name}?", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("O app deixa de se conectar a esta tag. Você pode adicioná-la de novo depois.", color = LocalGlassColors.current.mute)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton("Cancelar", { removing = null }, Modifier.weight(1f))
                GlassButton("Remover", {
                    Repo.remove(t.address); TagService.sync(ctx); removing = null
                }, Modifier.weight(1f), accent = Glass.Brick)
            }
        }
    }
}

@Composable
fun Notice(text: String, action: String, onClick: () -> Unit) {
    GlassPanel {
        Text(text)
        Spacer(Modifier.height(12.dp))
        GlassButton(action, onClick, accent = Glass.Brick)
    }
}

fun openMap(ctx: android.content.Context, lat: Double, lon: Double) {
    val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(Tag)")
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }.onFailure {
        runCatching {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$lat,$lon")))
        }
    }
}

fun signalText(rssi: Int?): String = when {
    rssi == null -> "—"
    rssi > -60 -> "muito perto"
    rssi > -75 -> "perto"
    rssi > -88 -> "médio"
    else -> "longe"
}

@Composable
fun TagCard(t: Tag, onRename: () -> Unit, onRemove: () -> Unit, onWhere: () -> Unit) {
    val ctx = LocalContext.current
    val c = LocalGlassColors.current
    GlassPanel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagAvatar(t, 52.dp, Modifier.clickable { onRename() })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).clickable { onRename() }) {
                Text(t.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(Kinds.of(t.kind).label, fontSize = 13.sp, color = c.mute)
            }
            GlassPill(if (t.connected) "Conectada" else "Procurando", if (t.connected) Glass.Ok else Glass.Amber)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SignalBars(t.rssi)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (t.rssi != null) "${signalText(t.rssi)} · ${t.rssi} dBm" else "sem sinal",
                    fontSize = 14.sp, color = c.mute
                )
            }
            t.battery?.let { Text("Bateria $it%", fontSize = 14.sp, color = if (it <= 15) Glass.Brick else c.mute) }
        }
        t.lastSeen?.let {
            Text("Vista por último: ${time(it)}", fontSize = 13.sp, color = c.mute, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Apitar", { TagService.beep(ctx, t.address, 2) }, Modifier.weight(1.3f), t.connected, Glass.Brick)
            GlassButton("Baixo", { TagService.beep(ctx, t.address, 1) }, Modifier.weight(1f), t.connected)
            GlassButton("Parar", { TagService.beep(ctx, t.address, 0) }, Modifier.weight(1f), t.connected)
        }
        Spacer(Modifier.height(10.dp))
        GlassToggleRow("Celular toca quando aperto o botão", t.ringOnPress) { v -> Repo.edit(t.address) { it.copy(ringOnPress = v) } }
        GlassToggleRow("Alarme quando desconecta", t.alertOnDisconnect) { v -> Repo.edit(t.address) { it.copy(alertOnDisconnect = v) } }
        GlassToggleRow("Alarme quando se afasta", t.distanceAlert) { v -> Repo.edit(t.address) { it.copy(distanceAlert = v) } }
        if (t.distanceAlert) {
            Text(
                "Avisar abaixo de ${t.rssiThreshold} dBm (${signalText(t.rssiThreshold)})",
                fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)
            )
            Slider(
                value = t.rssiThreshold.toFloat(),
                onValueChange = { v -> Repo.edit(t.address) { it.copy(rssiThreshold = v.toInt()) } },
                valueRange = -100f..-55f,
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Glass.Brick,
                    inactiveTrackColor = c.ink.copy(alpha = .18f),
                )
            )
            Text(
                "Deixe a tag na distância em que quer ser avisado e ajuste um pouco acima do sinal atual.",
                fontSize = 13.sp, color = c.mute
            )
        }
        Spacer(Modifier.height(12.dp))
        val lastLoss = Repo.losses.collectAsStateWithLifecycle().value[t.address]?.firstOrNull()
        if (lastLoss != null && lastLoss.foundAt == null && !t.connected) {
            Text(
                "Perdeu o sinal às ${time(lastLoss.time)}",
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Glass.Brick,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        GlassButton(
            if (!t.connected && lastLoss != null) "Onde ela está?" else "Último local e radar",
            onWhere, Modifier.fillMaxWidth(), accent = if (!t.connected && lastLoss != null) Glass.Brick else null
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton("Personalizar", onRename)
            GlassButton("Remover", onRemove)
        }
    }
}

/** Diálogo de vidro. Fica em outra janela, então usa vidro fosco (sem desfoque do fundo). */
@Composable
fun GlassDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalGlassColors.current
    Dialog(onDismissRequest = onDismiss) {
        CompositionLocalProvider(LocalHaze provides null, LocalContentColor provides c.ink) {
            Column(
                Modifier.fillMaxWidth()
                    .background(c.ground.copy(alpha = .9f), RoundedCornerShape(30.dp))
                    .border(1.dp, c.rimTop.copy(alpha = .5f), RoundedCornerShape(30.dp))
                    .padding(22.dp),
                content = content
            )
        }
    }
}

/** Ícone do tipo de objeto num círculo com a cor da tag. */
@Composable
fun TagAvatar(t: Tag, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val color = TagColors.of(t.color)
    Box(
        modifier.size(size).background(color.copy(alpha = .9f), CircleShape)
            .border(1.5.dp, Color.White.copy(alpha = .7f), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(Kinds.of(t.kind).emoji, fontSize = (size.value * .48f).sp)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PersonalizeDialog(t: Tag, onClose: () -> Unit) {
    val c = LocalGlassColors.current
    var name by remember { mutableStateOf(t.name) }
    var kind by remember { mutableStateOf(t.kind) }
    var color by remember { mutableIntStateOf(t.color) }
    val preview = t.copy(name = name, kind = kind, color = color)
    GlassDialog(onDismiss = onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TagAvatar(preview, 56.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("Personalizar", fontSize = 13.sp, color = c.mute)
                Text(name.ifBlank { "Sem nome" }, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Nome", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value = name, onValueChange = { name = it.take(24) }, singleLine = true,
            textStyle = TextStyle(color = c.ink, fontSize = 17.sp),
            cursorBrush = SolidColor(Glass.Brick),
            modifier = Modifier.fillMaxWidth()
                .background(c.ink.copy(alpha = .07f), CircleShape)
                .border(1.dp, c.ink.copy(alpha = .12f), CircleShape)
                .padding(horizontal = 18.dp, vertical = 14.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("Onde ela está presa", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Kinds.all.forEach { k ->
                val on = k.id == kind
                Column(
                    Modifier.width(64.dp)
                        .background(if (on) TagColors.of(color).copy(alpha = .22f) else c.ink.copy(alpha = .05f), RoundedCornerShape(16.dp))
                        .border(1.5.dp, if (on) TagColors.of(color) else Color.Transparent, RoundedCornerShape(16.dp))
                        .clickable {
                            // Troca o nome junto só se ainda for um nome genérico
                            if (Kinds.isDefaultName(name)) name = k.label
                            kind = k.id
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(k.emoji, fontSize = 24.sp)
                    Text(k.label, fontSize = 10.sp, maxLines = 1, color = c.ink)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Cor", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TagColors.all.forEachIndexed { i, col ->
                Box(
                    Modifier.size(32.dp).background(col, CircleShape)
                        .border(if (i == color) 3.dp else 0.dp, c.ink, CircleShape)
                        .clickable { color = i }
                )
            }
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GlassButton("Cancelar", onClose, Modifier.weight(1f))
            GlassButton("Salvar", {
                Repo.edit(t.address) { it.copy(name = name.trim().ifBlank { Kinds.of(kind).label }, kind = kind, color = color) }
                onClose()
            }, Modifier.weight(1f), accent = Glass.Brick)
        }
    }
}

data class Found(val address: String, val name: String, val rssi: Int, val likely: Boolean)

@SuppressLint("MissingPermission")
@Composable
fun ScanDialog(onClose: () -> Unit, onAdded: (String) -> Unit) {
    val ctx = LocalContext.current
    val c = LocalGlassColors.current
    val found = remember { mutableStateMapOf<String, Found>() }
    var showAll by remember { mutableStateOf(false) }
    val saved = Repo.tags.collectAsStateWithLifecycle().value.map { it.address }.toSet()

    DisposableEffect(Unit) {
        val scanner = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        val btnSvc = ParcelUuid(TagService.SVC_BTN)
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val name = r.scanRecord?.deviceName ?: r.device.name ?: ""
                val likely = name.contains("tag", true) || r.scanRecord?.serviceUuids?.contains(btnSvc) == true
                found[r.device.address] = Found(r.device.address, name, r.rssi, likely)
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner?.startScan(null, settings, cb) }
            .onFailure { Repo.log("Não foi possível buscar: ${it.message}") }
        onDispose { runCatching { scanner?.stopScan(cb) } }
    }

    GlassDialog(onDismiss = onClose) {
        Text("Adicionar tag", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Aperte o botão da tag para ela acordar. A mais próxima aparece primeiro.", fontSize = 14.sp, color = c.mute)
        GlassToggleRow("Mostrar todos os aparelhos", showAll) { showAll = it }
        val list = found.values
            .filter { (showAll || it.likely) && it.address !in saved }
            .sortedByDescending { it.rssi }
        if (list.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 18.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), color = Glass.Brick, strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Procurando…")
            }
        }
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(list, key = { it.address }) { f ->
                Row(
                    Modifier.fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .background(c.ink.copy(alpha = .06f), RoundedCornerShape(18.dp))
                        .clickable {
                            Repo.add(f.address, f.name.ifBlank { "Tag" })
                            TagService.sync(ctx)
                            onAdded(f.address)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name.ifBlank { "(sem nome)" }, fontWeight = FontWeight.Bold)
                        Text(f.address, fontSize = 12.sp, color = c.mute)
                    }
                    SignalBars(f.rssi)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        GlassButton("Fechar", onClose, Modifier.fillMaxWidth())
    }
}
