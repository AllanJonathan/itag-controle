package br.allan.itag

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val hm = SimpleDateFormat("HH:mm", Locale("pt", "BR"))
private val dhm = SimpleDateFormat("dd/MM 'às' HH:mm", Locale("pt", "BR"))
private fun hhmm(t: Long) = hm.format(Date(t))

private val Me = Color(0xFF2F7BF6)

fun meters(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Float {
    val r = FloatArray(1)
    Location.distanceBetween(aLat, aLon, bLat, bLon, r)
    return r[0]
}

fun distText(m: Float) = if (m < 1000) "${m.roundToInt()} m" else String.format(Locale("pt", "BR"), "%.1f km", m / 1000)

@SuppressLint("MissingPermission")
fun myLastLocation(ctx: Context): Location? {
    val ok = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    if (!ok) return null
    val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
    return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }
}

/** Raio provável da tag em volta do ponto da perda: alcance do Bluetooth + erro do GPS. */
fun probableRadius(rec: LossRecord): Float = 30f + (rec.acc ?: 20f).coerceAtMost(200f)

private fun dot(color: Color, sizePx: Int) = GradientDrawable().apply {
    shape = GradientDrawable.OVAL
    setColor(color.toArgb())
    setStroke(sizePx / 6, android.graphics.Color.WHITE)
    setSize(sizePx, sizePx)
}

@Composable
fun LossScreen(address: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val ctx = LocalContext.current
    val c = LocalGlassColors.current
    val tag = Repo.tags.collectAsStateWithLifecycle().value.firstOrNull { it.address == address }
    val losses = Repo.losses.collectAsStateWithLifecycle().value[address].orEmpty()
    var sel by remember(address) { mutableIntStateOf(0) }
    val rec = losses.getOrNull(sel)
    var me by remember { mutableStateOf(myLastLocation(ctx)) }
    var radar by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { while (true) { delay(10_000); me = myLastLocation(ctx) } }

    Column(
        Modifier.fillMaxSize()
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
    ) {
        Row(Modifier.fillMaxWidth().padding(16.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
            tag?.let { TagAvatar(it, 44.dp); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(tag?.name ?: "Tag", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = c.ink)
                Text("Onde ela foi vista por último", fontSize = 14.sp, color = c.mute)
            }
            GlassButton("Fechar", onClose)
        }

        if (rec == null || rec.lat == null || rec.lon == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                GlassPanel {
                    Text("Nenhuma perda de sinal registrada", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Quando a tag desconectar, o app grava aqui onde o celular estava, o último ponto com sinal forte e o trajeto dos minutos anteriores. A localização do celular precisa estar ligada.",
                        color = c.mute
                    )
                    if (tag?.lastLat != null && tag.lastLon != null) {
                        Spacer(Modifier.height(12.dp))
                        GlassButton("Ver último local salvo", { openMap(ctx, tag.lastLat, tag.lastLon) })
                    }
                }
            }
        } else {
            LossMap(rec, me, Modifier.fillMaxWidth().weight(1f))
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                    .padding(16.dp, 12.dp, 16.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (losses.size > 1) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        losses.forEachIndexed { i, r ->
                            GlassButton(
                                if (i == 0) "Última · ${hhmm(r.time)}" else dhm.format(Date(r.time)),
                                { sel = i }, accent = if (i == sel) Glass.Brick else null
                            )
                        }
                    }
                }
                LossInfo(rec, me)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Ir até lá", { navigate(ctx, rec.lat, rec.lon) }, Modifier.weight(1f), accent = Glass.Brick)
                    GlassButton(if (radar) "Fechar radar" else "Radar", { radar = !radar }, Modifier.weight(1f))
                }
                if (radar) RadarPanel(address)
            }
        }
    }
}

@Composable
private fun LossInfo(rec: LossRecord, me: Location?) {
    val c = LocalGlassColors.current
    val lat = rec.lat!!; val lon = rec.lon!!
    GlassPanel {
        Text(
            if (rec.foundAt != null) "Reencontrada às ${hhmm(rec.foundAt)}" else "Ainda não reencontrada",
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (rec.foundAt != null) Glass.Ok else Glass.Brick
        )
        Text("${rec.reason} · ${dhm.format(Date(rec.time))}", fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        InfoRow(Glass.Brick, "Ponto da perda", "Área provável: até ${distText(probableRadius(rec))} em volta")
        rec.strong?.let { s ->
            val d = meters(s.lat, s.lon, lat, lon)
            InfoRow(Glass.Ok, "Último sinal forte às ${hhmm(s.time)}", "${distText(d)} antes do ponto da perda")
        }
        rec.weakSince?.let { w ->
            val min = ((rec.time - w) / 60_000).toInt()
            InfoRow(Glass.Amber, "Sinal fraco desde ${hhmm(w)}", if (min < 1) "menos de 1 min antes de cair" else "$min min antes de cair")
        }
        if (me != null) {
            InfoRow(Me, "Você está a ${distText(meters(me.latitude, me.longitude, lat, lon))}", "do ponto da perda")
        }
        if (rec.trail.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Sem trajeto gravado para esta perda.", fontSize = 13.sp, color = c.mute)
        }
    }
}

@Composable
private fun InfoRow(color: Color, title: String, sub: String) {
    val c = LocalGlassColors.current
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(12.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.ink)
            Text(sub, fontSize = 13.sp, color = c.mute)
        }
    }
}

fun navigate(ctx: Context, lat: Double, lon: Double) {
    val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$lat,$lon&mode=w"))
    runCatching { ctx.startActivity(nav) }.onFailure { openMap(ctx, lat, lon) }
}

@Composable
private fun LossMap(rec: LossRecord, me: Location?, modifier: Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val density = ctx.resources.displayMetrics.density
    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 4.0
            maxZoomLevel = 20.0
        }
    }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        map.onResume()
        onDispose { lifecycle.removeObserver(obs); map.onPause(); map.onDetach() }
    }

    AndroidView(
        factory = { map },
        modifier = modifier,
        update = { mv ->
            mv.overlays.clear()
            val loss = GeoPoint(rec.lat!!, rec.lon!!)
            val pts = mutableListOf(loss)

            // Área provável
            mv.overlays += Polygon(mv).apply {
                points = Polygon.pointsAsCircle(loss, probableRadius(rec).toDouble())
                fillPaint.color = Glass.Brick.copy(alpha = .16f).toArgb()
                outlinePaint.color = Glass.Brick.copy(alpha = .6f).toArgb()
                outlinePaint.strokeWidth = 2 * density
                setOnClickListener { _, _, _ -> false }
            }
            // Trajeto
            if (rec.trail.size >= 2) {
                mv.overlays += Polyline(mv).apply {
                    setPoints(rec.trail.map { GeoPoint(it.lat, it.lon) })
                    outlinePaint.color = Glass.Teal.toArgb()
                    outlinePaint.strokeWidth = 4 * density
                    setOnClickListener { _, _, _ -> false }
                }
                pts += rec.trail.map { GeoPoint(it.lat, it.lon) }
            }
            fun mark(p: GeoPoint, color: Color, title: String, size: Int) {
                mv.overlays += Marker(mv).apply {
                    position = p
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                    icon = dot(color, (size * density).toInt())
                    this.title = title
                }
            }
            rec.strong?.let {
                val p = GeoPoint(it.lat, it.lon); pts += p
                mark(p, Glass.Ok, "Último sinal forte às ${hhmm(it.time)}", 18)
            }
            mark(loss, Glass.Brick, "Perdeu o sinal às ${hhmm(rec.time)}", 22)
            me?.let {
                val p = GeoPoint(it.latitude, it.longitude)
                mark(p, Me, "Você", 16)
                if (meters(it.latitude, it.longitude, loss.latitude, loss.longitude) < 3000) pts += p
            }
            mv.invalidate()
            mv.post {
                if (pts.size == 1 || pts.all { meters(it.latitude, it.longitude, loss.latitude, loss.longitude) < 25 }) {
                    mv.controller.setZoom(18.0); mv.controller.setCenter(loss)
                } else {
                    runCatching { mv.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.4f), false, (48 * density).toInt()) }
                        .onFailure { mv.controller.setZoom(17.0); mv.controller.setCenter(loss) }
                }
            }
        }
    )
}

/**
 * Radar: mostra se você está chegando perto pela força do sinal.
 * Com a tag conectada usa o sinal da conexão; senão procura o anúncio dela.
 */
@SuppressLint("MissingPermission")
@Composable
fun RadarPanel(address: String) {
    val ctx = LocalContext.current
    val c = LocalGlassColors.current
    val tag = Repo.tags.collectAsStateWithLifecycle().value.firstOrNull { it.address == address }
    var scanRssi by remember { mutableStateOf<Int?>(null) }
    var scanAt by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var vibrate by remember { mutableStateOf(true) }

    val connected = tag?.connected == true
    DisposableEffect(connected) {
        if (connected) return@DisposableEffect onDispose { }
        val scanner = ctx.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        val cb = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val ema = scanRssi?.let { (it * 0.6 + r.rssi * 0.4).roundToInt() } ?: r.rssi
                scanRssi = ema; scanAt = System.currentTimeMillis()
            }
        }
        val filters = listOf(ScanFilter.Builder().setDeviceAddress(address).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner?.startScan(filters, settings, cb) }
        onDispose { runCatching { scanner?.stopScan(cb) } }
    }
    LaunchedEffect(Unit) { while (true) { delay(500); now = System.currentTimeMillis() } }

    val rssi: Int? = if (connected) tag?.rssi else scanRssi.takeIf { now - scanAt < 6_000 }
    val level = rssi?.let { ((it + 100) / 50f).coerceIn(0f, 1f) } ?: 0f
    val shown by animateFloatAsState(level, label = "lvl")
    val label = when {
        rssi == null -> "Sem sinal"
        rssi > -60 -> "Muito perto"
        rssi > -72 -> "Perto"
        rssi > -84 -> "Esquentando"
        else -> "Longe"
    }

    // Vibra mais rápido quanto mais perto
    LaunchedEffect(rssi != null, vibrate) {
        if (!vibrate) return@LaunchedEffect
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31)
            ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        while (true) {
            val r = if (connected) Repo.get(address)?.rssi else scanRssi.takeIf { System.currentTimeMillis() - scanAt < 6_000 }
            if (r == null) { delay(1000); continue }
            v.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
            val lvl = ((r + 100) / 50f).coerceIn(0f, 1f)
            delay((1600 - lvl * 1400).toLong())
        }
    }

    GlassPanel {
        Text("Radar", fontSize = 13.sp, color = c.mute)
        Text(label, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = if (rssi == null) c.mute else c.ink)
        Text(
            when {
                rssi == null -> "Ande pela área provável. A tag aparece quando estiver a uns 10 a 40 m."
                connected -> "Conectada · $rssi dBm. Toque em Apitar para ouvir onde ela está."
                else -> "$rssi dBm · a tag está por perto e vai conectar sozinha em instantes."
            },
            fontSize = 14.sp, color = c.mute
        )
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(14.dp).background(c.ink.copy(alpha = .1f), RoundedCornerShape(7.dp))) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(shown)
                    .background(if (level > .6f) Glass.Ok else if (level > .3f) Glass.Amber else Glass.Brick, RoundedCornerShape(7.dp))
            )
        }
        Spacer(Modifier.height(8.dp))
        GlassToggleRow("Vibrar mais rápido quando perto", vibrate) { vibrate = it }
        if (connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton("Apitar", { TagService.beep(ctx, address, 2) }, Modifier.weight(1f), accent = Glass.Brick)
                GlassButton("Parar", { TagService.beep(ctx, address, 0) }, Modifier.weight(1f))
            }
        }
    }
}
