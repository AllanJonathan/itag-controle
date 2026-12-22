package br.allan.itag

import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.UUID

/**
 * Serviço em primeiro plano que mantém as tags conectadas mesmo com a tela desligada.
 * Protocolo iTag:
 *  - 0x1802 / 0x2A06  Immediate Alert: escrever 0 (parar), 1 (baixo), 2 (alto)
 *  - 0xFFE0 / 0xFFE1  botão: notificação a cada aperto
 *  - 0x180F / 0x2A19  bateria em %
 */
@SuppressLint("MissingPermission")
class TagService : Service() {

    companion object {
        const val ACTION_SYNC = "sync"
        const val ACTION_BEEP = "beep"
        const val ACTION_STOP_ALARM = "stop_alarm"
        const val EXTRA_ADDR = "addr"
        const val EXTRA_LEVEL = "level"
        private const val NOTIF_ID = 1

        fun uuid16(x: Int): UUID = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", x))
        val SVC_ALERT = uuid16(0x1802)
        val CHR_ALERT = uuid16(0x2A06)
        val SVC_BTN = uuid16(0xFFE0)
        val CHR_BTN = uuid16(0xFFE1)
        val SVC_BAT = uuid16(0x180F)
        val CHR_BAT = uuid16(0x2A19)
        val CCCD = uuid16(0x2902)
        /** Sinal a partir do qual a tag está bem perto (poucos metros). */
        const val STRONG_RSSI = -75
        /** Sinal abaixo do qual a tag está no limite do alcance. */
        const val WEAK_RSSI = -88
        private const val TRAIL_MAX = 240
        private const val TRAIL_WINDOW_MS = 45 * 60_000L

        fun sync(ctx: Context) = send(ctx, Intent(ctx, TagService::class.java).setAction(ACTION_SYNC))
        fun beep(ctx: Context, addr: String, level: Int) = send(
            ctx, Intent(ctx, TagService::class.java).setAction(ACTION_BEEP)
                .putExtra(EXTRA_ADDR, addr).putExtra(EXTRA_LEVEL, level)
        )
        private fun send(ctx: Context, i: Intent) {
            runCatching { ContextCompat.startForegroundService(ctx, i) }
                .onFailure { Repo.log("Não foi possível iniciar o serviço: ${it.message}") }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val conns = mutableMapOf<String, Conn>()

    // ---- trajeto: posição do celular enquanto alguma tag está conectada ----
    private var lastLoc: Location? = null
    private var tracking = false
    private val locListener = LocationListener { loc -> onLocation(loc) }

    private fun hasLocPerm() = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Liga o GPS/rede só enquanto houver tag conectada, para poupar bateria. */
    private fun updateTracking() {
        val any = conns.values.any { Repo.get(it.addr)?.connected == true }
        val lm = getSystemService(LocationManager::class.java) ?: return
        if (any && !tracking && hasLocPerm()) {
            val providers = if (Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER))
                listOf(LocationManager.FUSED_PROVIDER)
            else listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
                runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
            }
            providers.forEach { p ->
                runCatching { lm.requestLocationUpdates(p, 15_000L, 8f, locListener, Looper.getMainLooper()) }
            }
            tracking = providers.isNotEmpty()
            if (!tracking) Repo.log("Localização do celular desligada: o último local das tags não será gravado")
        } else if (!any && tracking) {
            runCatching { lm.removeUpdates(locListener) }
            tracking = false
        }
    }

    private fun onLocation(loc: Location) {
        // Ignora leituras muito imprecisas quando já há uma melhor e recente
        val prev = lastLoc
        if (prev != null && loc.accuracy > 150 && prev.accuracy < loc.accuracy &&
            loc.time - prev.time < 60_000) return
        lastLoc = loc
        conns.values.forEach { c ->
            if (Repo.get(c.addr)?.connected == true) c.addPoint(loc)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            ACTION_BEEP -> conns[intent.getStringExtra(EXTRA_ADDR)]?.beep(intent.getIntExtra(EXTRA_LEVEL, 2))
            ACTION_STOP_ALARM -> Alarm.stop()
        }
        syncConnections()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { getSystemService(LocationManager::class.java)?.removeUpdates(locListener) }
        tracking = false
        conns.values.forEach { it.close() }
        conns.clear()
        super.onDestroy()
    }

    private fun goForeground() {
        val hasLoc = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        var type = 0
        if (Build.VERSION.SDK_INT >= 29) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (hasLoc) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type) }
            .onFailure {
                // Sem permissão de local: tenta só como dispositivo conectado
                runCatching {
                    ServiceCompat.startForeground(
                        this, NOTIF_ID, buildNotification(),
                        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
                    )
                }.onFailure { e -> Repo.log("Serviço não pôde ficar em primeiro plano: ${e.message}") }
            }
    }

    private fun buildNotification(): Notification {
        val tags = Repo.tags.value
        val on = tags.count { it.connected }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, App.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_stat_tag)
            .setContentTitle("iTag Controle")
            .setContentText(if (tags.isEmpty()) "Nenhuma tag cadastrada" else "$on de ${tags.size} tag(s) conectada(s)")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    private fun refreshNotification() {
        runCatching {
            getSystemService(android.app.NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        }
    }

    /** Conecta tags novas e fecha as removidas. */
    private fun syncConnections() {
        val wanted = Repo.tags.value.map { it.address }.toSet()
        (conns.keys - wanted).forEach { conns.remove(it)?.close() }
        val bt = getSystemService(BluetoothManager::class.java)?.adapter
        if (bt == null || !bt.isEnabled) {
            Repo.log("Bluetooth desligado. Ligue o Bluetooth para conectar as tags.")
            return
        }
        (wanted - conns.keys).forEach { addr ->
            runCatching { conns[addr] = Conn(bt.getRemoteDevice(addr)).also { it.open() } }
                .onFailure { Repo.log("Falha ao abrir $addr: ${it.message}") }
        }
        if (wanted.isEmpty()) {
            refreshNotification()
        }
    }

    private fun name(addr: String) = Repo.get(addr)?.name ?: addr

    /** Último local conhecido do celular (sem Google Play Services). */
    private fun lastLocation(onResult: (Location?) -> Unit) {
        val lm = getSystemService(LocationManager::class.java)
        val granted = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (lm == null || !granted) { onResult(null); return }
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        val best = providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
        val fresh = best != null && System.currentTimeMillis() - best.time < 2 * 60_000
        if (fresh || Build.VERSION.SDK_INT < 30) { onResult(best); return }
        val provider = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER
        else LocationManager.NETWORK_PROVIDER
        var done = false
        val fallback = Runnable { if (!done) { done = true; onResult(best) } }
        main.postDelayed(fallback, 15_000)
        runCatching {
            lm.getCurrentLocation(provider, null, mainExecutor) { loc ->
                if (!done) { done = true; main.removeCallbacks(fallback); onResult(loc ?: best) }
            }
        }.onFailure { main.removeCallbacks(fallback); if (!done) { done = true; onResult(best) } }
    }

    /**
     * Registra uma perda de sinal: onde o celular estava, o último ponto com sinal forte,
     * desde quando o sinal vinha fraco e o trajeto dos minutos anteriores.
     */
    private fun recordLoss(conn: Conn, reason: String) {
        val addr = conn.addr
        val now = System.currentTimeMillis()
        val trail = conn.trail.toList()
        val strong = trail.lastOrNull { (it.rssi ?: -127) >= STRONG_RSSI }
        // Início da sequência final de pontos com sinal fraco
        var weakSince: Long? = null
        for (p in trail.asReversed()) {
            if ((p.rssi ?: -127) < WEAK_RSSI) weakSince = p.time else break
        }
        Repo.edit(addr) { it.copy(lastSeen = now) }
        lastLocation { loc ->
            val l = loc ?: lastLoc
            Repo.addLoss(
                addr,
                LossRecord(
                    time = now, reason = reason,
                    lat = l?.latitude, lon = l?.longitude, acc = l?.accuracy,
                    strong = strong, weakSince = weakSince, trail = trail,
                )
            )
            if (l != null) {
                Repo.edit(addr) { it.copy(lastLat = l.latitude, lastLon = l.longitude) }
                Repo.log(reason, l.latitude, l.longitude)
            } else {
                Repo.log("$reason (local indisponível)")
            }
        }
        conn.trail.clear()
    }

    /** Uma conexão GATT com fila de operações (o Android só aceita uma operação por vez). */
    private inner class Conn(val device: BluetoothDevice) {
        val addr: String = device.address
        var gatt: BluetoothGatt? = null
        var closed = false
        var everConnected = false
        val queue = ArrayDeque<() -> Boolean>()
        var busy = false
        var presses = 0
        var rssiEma: Double? = null
        var lowCount = 0
        var farAlerted = false
        val trail = ArrayDeque<TrailPoint>()

        fun addPoint(loc: Location) {
            trail.addLast(TrailPoint(loc.latitude, loc.longitude, loc.accuracy, System.currentTimeMillis(), rssiEma?.toInt()))
            val cutoff = System.currentTimeMillis() - TRAIL_WINDOW_MS
            while (trail.size > TRAIL_MAX || (trail.isNotEmpty() && trail.first().time < cutoff)) trail.removeFirst()
        }

        val pressTimer = Runnable {
            val n = presses; presses = 0
            val t = Repo.get(addr) ?: return@Runnable
            if (n >= 2) {
                Repo.log("${t.name}: clique duplo")
                Alarm.stop()
            } else {
                Repo.log("${t.name}: botão apertado")
                when {
                    Alarm.ringing -> Alarm.stop()
                    t.ringOnPress -> Alarm.start(this@TagService, "Botão da ${t.name} apertado")
                }
            }
        }

        val rssiPoll = object : Runnable {
            override fun run() {
                if (closed) return
                gatt?.readRemoteRssi()
                main.postDelayed(this, 3_000)
            }
        }

        fun open() {
            closed = false
            gatt = device.connectGatt(this@TagService, true, callback, BluetoothDevice.TRANSPORT_LE)
        }

        fun close() {
            closed = true
            main.removeCallbacks(rssiPoll)
            main.removeCallbacks(pressTimer)
            runCatching { gatt?.disconnect() }
            runCatching { gatt?.close() }
            gatt = null
            Repo.live(addr) { it.copy(connected = false, rssi = null) }
        }

        fun reopenLater() {
            runCatching { gatt?.close() }
            gatt = null
            main.postDelayed({ if (!closed && conns[addr] === this) open() }, 2_000)
        }

        fun enqueue(op: () -> Boolean) {
            queue.addLast(op)
            if (!busy) next()
        }

        var opId = 0

        fun next() {
            while (queue.isNotEmpty()) {
                val op = queue.removeFirst()
                val id = ++opId
                busy = runCatching { op() }.getOrDefault(false)
                if (busy) {
                    // Se a tag não responder, segue a fila mesmo assim
                    main.postDelayed({ done(id) }, 3_000)
                    return
                }
            }
            busy = false
        }

        /** Libera a fila; com id, só se ainda for a mesma operação. */
        fun done(id: Int = opId) {
            main.post { if (busy && id == opId) { busy = false; next() } }
        }

        fun beep(level: Int) {
            val g = gatt ?: return
            enqueue {
                val c = g.getService(SVC_ALERT)?.getCharacteristic(CHR_ALERT) ?: return@enqueue false
                val v = byteArrayOf(level.coerceIn(0, 2).toByte())
                val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                val ok = if (Build.VERSION.SDK_INT >= 33) {
                    g.writeCharacteristic(c, v, type) == BluetoothGatt.GATT_SUCCESS
                } else {
                    @Suppress("DEPRECATION") run { c.writeType = type; c.value = v; g.writeCharacteristic(c) }
                }
                // Sem resposta: libera a fila logo em seguida
                if (ok) { val id = opId; main.postDelayed({ done(id) }, 150) }
                ok
            }
        }

        fun enableNotify(svc: UUID, chr: UUID) {
            val g = gatt ?: return
            enqueue {
                val c = g.getService(svc)?.getCharacteristic(chr) ?: return@enqueue false
                g.setCharacteristicNotification(c, true)
                val d = c.getDescriptor(CCCD) ?: return@enqueue false
                val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(d, v) == BluetoothGatt.GATT_SUCCESS
                else @Suppress("DEPRECATION") run { d.value = v; g.writeDescriptor(d) }
            }
        }

        fun readBattery() {
            val g = gatt ?: return
            enqueue {
                val c = g.getService(SVC_BAT)?.getCharacteristic(CHR_BAT) ?: return@enqueue false
                g.readCharacteristic(c)
            }
        }

        fun onValue(uuid: UUID, value: ByteArray) = main.post {
            when (uuid) {
                CHR_BTN -> {
                    presses++
                    main.removeCallbacks(pressTimer)
                    main.postDelayed(pressTimer, 450)
                }
                CHR_BAT -> if (value.isNotEmpty()) {
                    val pct = value[0].toInt() and 0xFF
                    val before = Repo.get(addr)?.battery
                    Repo.live(addr) { it.copy(battery = pct) }
                    if (pct <= 15 && (before == null || before > 15)) {
                        Repo.log("${name(addr)}: bateria fraca ($pct%)")
                    }
                }
            }
            Unit
        }

        fun onRssi(rssi: Int) = main.post {
            val ema = rssiEma?.let { it * 0.7 + rssi * 0.3 } ?: rssi.toDouble()
            rssiEma = ema
            Repo.live(addr) { it.copy(rssi = ema.toInt()) }
            val t = Repo.get(addr) ?: return@post
            if (!t.distanceAlert) { lowCount = 0; farAlerted = false; return@post }
            if (ema < t.rssiThreshold) {
                lowCount++
                if (lowCount >= 3 && !farAlerted) {
                    farAlerted = true
                    Alarm.start(this@TagService, "${t.name} está se afastando")
                    recordLoss(this@Conn, "${t.name} se afastando")
                }
            } else if (ema > t.rssiThreshold + 5) {
                lowCount = 0
                farAlerted = false
            }
        }

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                main.post {
                    if (closed) return@post
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        val back = everConnected
                        everConnected = true
                        queue.clear(); busy = false
                        Repo.live(addr) { it.copy(connected = true) }
                        Repo.edit(addr) { it.copy(lastSeen = System.currentTimeMillis()) }
                        Repo.log(if (back) "${name(addr)} reconectada" else "${name(addr)} conectada")
                        if (back && Alarm.ringing && Repo.alarm.value?.contains(name(addr)) == true) Alarm.stop()
                        refreshNotification()
                        if (back) Repo.markFound(addr)
                        updateTracking()
                        lastLoc?.let { if (System.currentTimeMillis() - it.time < 60_000) addPoint(it) }
                        g.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        val wasConnected = Repo.get(addr)?.connected == true
                        main.removeCallbacks(rssiPoll)
                        queue.clear(); busy = false
                        rssiEma = null; lowCount = 0; farAlerted = false
                        Repo.live(addr) { it.copy(connected = false, rssi = null) }
                        refreshNotification()
                        updateTracking()
                        if (wasConnected) {
                            val t = Repo.get(addr)
                            if (t?.alertOnDisconnect == true) {
                                Alarm.start(this@TagService, "${t.name} perdeu a conexão")
                            }
                            recordLoss(this@Conn, "${name(addr)} perdeu a conexão")
                        }
                        reopenLater()
                    }
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                main.post {
                    enableNotify(SVC_BTN, CHR_BTN)
                    enableNotify(SVC_BAT, CHR_BAT)
                    readBattery()
                    main.removeCallbacks(rssiPoll)
                    main.postDelayed(rssiPoll, 1_000)
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { done() }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { done() }

            @Deprecated("Android 12 e anteriores")
            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT < 33) c.value?.let { onValue(c.uuid, it) }
                done()
            }

            override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
                onValue(c.uuid, value)
                done()
            }

            @Deprecated("Android 12 e anteriores")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT < 33) c.value?.let { onValue(c.uuid, it) }
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                onValue(c.uuid, value)
            }

            override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) onRssi(rssi)
            }
        }
    }
}
