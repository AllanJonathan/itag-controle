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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Brick = Color(0xFFC8371E)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val scheme = if (dark) darkColorScheme(
                primary = Brick, background = Color(0xFF171513), surface = Color(0xFF211F1C),
                surfaceVariant = Color(0xFF2B2825), onBackground = Color(0xFFF1EEE9), onSurface = Color(0xFFF1EEE9)
            ) else lightColorScheme(
                primary = Brick, background = Color(0xFFE7E4DF), surface = Color.White,
                surfaceVariant = Color(0xFFF3F1ED), onBackground = Color(0xFF141210), onSurface = Color(0xFF141210)
            )
            MaterialTheme(colorScheme = scheme) { AppScreen() }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScreen() {
    val ctx = LocalContext.current
    val tags by Repo.tags.collectAsStateWithLifecycle()
    val events by Repo.events.collectAsStateWithLifecycle()
    val alarm by Repo.alarm.collectAsStateWithLifecycle()

    fun allGranted() = neededPermissions().all {
        ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED
    }
    var granted by remember { mutableStateOf(allGranted()) }
    var scanning by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Tag?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = allGranted()
        if (granted) TagService.sync(ctx)
    }
    val enableBt = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        TagService.sync(ctx)
    }

    LaunchedEffect(Unit) {
        if (!granted) permLauncher.launch(neededPermissions())
        else TagService.sync(ctx)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("iTag Controle", fontWeight = FontWeight.Bold) }) },
        floatingActionButton = {
            if (granted) ExtendedFloatingActionButton(
                onClick = { scanning = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Adicionar tag") },
                containerColor = Brick, contentColor = Color.White
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (alarm != null) item {
                Card(colors = CardDefaults.cardColors(containerColor = Brick)) {
                    Row(Modifier.padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(alarm ?: "", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        Button(
                            onClick = { Alarm.stop() },
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Brick)
                        ) { Text("Parar alarme") }
                    }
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

            if (tags.isEmpty()) item {
                Text(
                    "Nenhuma tag cadastrada. Aperte o botão da tag para ligá-la e toque em Adicionar tag.",
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = .7f),
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }

            items(tags, key = { it.address }) { t -> TagCard(t, onRename = { renaming = t }) }

            if (events.isNotEmpty()) {
                item {
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Histórico", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { Repo.clearEvents() }) { Text("Limpar") }
                    }
                }
                items(events.take(50)) { e ->
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (e.lat != null) Modifier.clickable { openMap(ctx, e.lat, e.lon!!) } else Modifier)
                            .padding(vertical = 6.dp)
                    ) {
                        Text(time(e.time), fontSize = 13.sp, color = MaterialTheme.colorScheme.onBackground.copy(alpha = .6f), modifier = Modifier.width(110.dp))
                        Text(e.text + if (e.lat != null) "  · ver no mapa" else "", fontSize = 14.sp)
                    }
                }
            }
        }
    }

    if (scanning) ScanDialog(onClose = { scanning = false })
    renaming?.let { t -> RenameDialog(t) { renaming = null } }
}

@Composable
fun Notice(text: String, action: String, onClick: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp)) {
            Text(text)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onClick) { Text(action) }
        }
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
    rssi > -60 -> "muito perto ($rssi dBm)"
    rssi > -75 -> "perto ($rssi dBm)"
    rssi > -88 -> "médio ($rssi dBm)"
    else -> "longe ($rssi dBm)"
}

@Composable
fun TagCard(t: Tag, onRename: () -> Unit) {
    val ctx = LocalContext.current
    var confirmRemove by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).clickable { onRename() })
                AssistChip(
                    onClick = {},
                    label = { Text(if (t.connected) "Conectada" else "Procurando…") },
                    colors = AssistChipDefaults.assistChipColors(
                        labelColor = if (t.connected) Color(0xFF2E9E62) else Brick
                    )
                )
            }
            Text(
                buildString {
                    append("Sinal: ${signalText(t.rssi)}")
                    t.battery?.let { append(" · Bateria $it%") }
                    t.lastSeen?.let { append("\nVista por último: ${time(it)}") }
                },
                fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .7f)
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { TagService.beep(ctx, t.address, 2) }, enabled = t.connected) { Text("Apitar") }
                OutlinedButton(onClick = { TagService.beep(ctx, t.address, 1) }, enabled = t.connected) { Text("Baixo") }
                OutlinedButton(onClick = { TagService.beep(ctx, t.address, 0) }, enabled = t.connected) { Text("Parar") }
            }
            Spacer(Modifier.height(8.dp))
            Toggle("Celular toca quando aperto o botão da tag", t.ringOnPress) { v -> Repo.edit(t.address) { it.copy(ringOnPress = v) } }
            Toggle("Alarme quando a tag desconecta", t.alertOnDisconnect) { v -> Repo.edit(t.address) { it.copy(alertOnDisconnect = v) } }
            Toggle("Alarme quando a tag se afasta", t.distanceAlert) { v -> Repo.edit(t.address) { it.copy(distanceAlert = v) } }
            if (t.distanceAlert) {
                Text(
                    "Disparar abaixo de ${t.rssiThreshold} dBm (${signalText(t.rssiThreshold).substringBefore(" (")})",
                    fontSize = 14.sp
                )
                Slider(
                    value = t.rssiThreshold.toFloat(),
                    onValueChange = { v -> Repo.edit(t.address) { it.copy(rssiThreshold = v.toInt()) } },
                    valueRange = -100f..-55f
                )
                Text(
                    "Dica: deixe a tag na distância em que quer ser avisado e ajuste para um pouco acima do sinal atual.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface.copy(alpha = .6f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                if (t.lastLat != null && t.lastLon != null) {
                    TextButton(onClick = { openMap(ctx, t.lastLat, t.lastLon) }) { Text("Último local") }
                }
                TextButton(onClick = onRename) { Text("Renomear") }
                TextButton(onClick = { confirmRemove = true }) { Text("Remover", color = Brick) }
            }
        }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text("Remover ${t.name}?") },
        text = { Text("O app deixa de se conectar a esta tag. Você pode adicioná-la de novo depois.") },
        confirmButton = {
            TextButton(onClick = { confirmRemove = false; Repo.remove(t.address); TagService.sync(ctx) }) { Text("Remover") }
        },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Cancelar") } }
    )
}

@Composable
fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onChange(!value) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, Modifier.weight(1f), fontSize = 15.sp)
        Switch(checked = value, onCheckedChange = onChange)
    }
}

@Composable
fun RenameDialog(t: Tag, onClose: () -> Unit) {
    var name by remember { mutableStateOf(t.name) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Nome da tag") },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { Repo.edit(t.address) { it.copy(name = name.trim().ifBlank { t.name }) }; onClose() }) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancelar") } }
    )
}

data class Found(val address: String, val name: String, val rssi: Int, val likely: Boolean)

@SuppressLint("MissingPermission")
@Composable
fun ScanDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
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

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Adicionar tag") },
        text = {
            Column {
                Text("Aperte o botão da tag para ela acordar. A mais próxima aparece primeiro.", fontSize = 14.sp)
                Toggle("Mostrar todos os aparelhos", showAll) { showAll = it }
                val list = found.values
                    .filter { (showAll || it.likely) && it.address !in saved }
                    .sortedByDescending { it.rssi }
                if (list.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 16.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Procurando…")
                    }
                }
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(list, key = { it.address }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                Repo.add(f.address, f.name.ifBlank { "Tag" })
                                TagService.sync(ctx)
                                onClose()
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name.ifBlank { "(sem nome)" }, fontWeight = FontWeight.Bold)
                                Text(f.address, fontSize = 12.sp)
                            }
                            Text(signalText(f.rssi).substringBefore(" ("), fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fechar") } }
    )
}
