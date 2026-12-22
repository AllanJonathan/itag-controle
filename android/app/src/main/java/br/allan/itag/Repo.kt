package br.allan.itag

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/** Configuração salva de uma tag + estado ao vivo (conexão, bateria, sinal). */
data class Tag(
    val address: String,
    val name: String,
    val kind: String = "outro",
    val color: Int = 0,
    val ringOnPress: Boolean = true,
    val alertOnDisconnect: Boolean = true,
    val distanceAlert: Boolean = false,
    val rssiThreshold: Int = -85,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastSeen: Long? = null,
    // ao vivo, não salvo
    val connected: Boolean = false,
    val battery: Int? = null,
    val rssi: Int? = null,
)

/** Posição do celular num momento em que a tag estava conectada, com o sinal dela naquele instante. */
data class TrailPoint(val lat: Double, val lon: Double, val acc: Float, val time: Long, val rssi: Int?)

/** O que se sabe sobre uma perda de sinal. */
data class LossRecord(
    val time: Long,
    val reason: String,
    val lat: Double?,
    val lon: Double?,
    val acc: Float?,
    /** Último ponto do trajeto com sinal forte (tag bem perto). */
    val strong: TrailPoint?,
    /** Desde quando o sinal vinha fraco antes de cair. */
    val weakSince: Long?,
    /** Trajeto dos últimos minutos antes da perda. */
    val trail: List<TrailPoint>,
    /** Preenchido quando a tag volta a conectar. */
    val foundAt: Long? = null,
)

data class Event(val time: Long, val text: String, val lat: Double? = null, val lon: Double? = null)

object Repo {
    private const val PREFS = "itag"
    private lateinit var ctx: Context

    private val _tags = MutableStateFlow<List<Tag>>(emptyList())
    val tags: StateFlow<List<Tag>> = _tags.asStateFlow()

    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events: StateFlow<List<Event>> = _events.asStateFlow()

    private val _losses = MutableStateFlow<Map<String, List<LossRecord>>>(emptyMap())
    /** Perdas de sinal por tag, a mais recente primeiro (até 10 por tag). */
    val losses: StateFlow<Map<String, List<LossRecord>>> = _losses.asStateFlow()

    private val _alarm = MutableStateFlow<String?>(null)
    /** Motivo do alarme tocando agora, ou null. */
    val alarm: StateFlow<String?> = _alarm.asStateFlow()

    fun init(context: Context) {
        ctx = context.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _tags.value = runCatching { parseTags(p.getString("tags", "[]")!!) }.getOrDefault(emptyList())
        _events.value = runCatching { parseEvents(p.getString("events", "[]")!!) }.getOrDefault(emptyList())
        _losses.value = runCatching { parseLosses(p.getString("losses", "{}")!!) }.getOrDefault(emptyMap())
    }

    fun addLoss(address: String, rec: LossRecord) {
        _losses.update { m -> m + (address to (listOf(rec) + (m[address] ?: emptyList())).take(10)) }
        saveLosses()
    }

    /** Marca a perda mais recente ainda aberta como reencontrada. */
    fun markFound(address: String) {
        val list = _losses.value[address] ?: return
        val first = list.firstOrNull() ?: return
        if (first.foundAt != null) return
        _losses.update { m -> m + (address to listOf(first.copy(foundAt = System.currentTimeMillis())) + list.drop(1)) }
        saveLosses()
    }

    private fun ptJson(p: TrailPoint) = JSONObject()
        .put("la", p.lat).put("lo", p.lon).put("ac", p.acc.toDouble()).put("t", p.time).putOpt("r", p.rssi)

    private fun ptParse(o: JSONObject) = TrailPoint(
        o.getDouble("la"), o.getDouble("lo"), o.optDouble("ac", 0.0).toFloat(), o.getLong("t"),
        if (o.has("r")) o.getInt("r") else null
    )

    private fun saveLosses() {
        val root = JSONObject()
        _losses.value.forEach { (addr, list) ->
            root.put(addr, JSONArray(list.map { r ->
                JSONObject().put("t", r.time).put("why", r.reason)
                    .putOpt("la", r.lat).putOpt("lo", r.lon).putOpt("ac", r.acc?.toDouble())
                    .putOpt("strong", r.strong?.let { ptJson(it) })
                    .putOpt("weak", r.weakSince).putOpt("found", r.foundAt)
                    .put("trail", JSONArray(r.trail.map { ptJson(it) }))
            }))
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("losses", root.toString()).apply()
    }

    private fun parseLosses(s: String): Map<String, List<LossRecord>> {
        val root = JSONObject(s)
        return root.keys().asSequence().associateWith { addr ->
            val a = root.getJSONArray(addr)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val tr = o.optJSONArray("trail") ?: JSONArray()
                LossRecord(
                    time = o.getLong("t"),
                    reason = o.optString("why", "Perda de sinal"),
                    lat = if (o.has("la")) o.getDouble("la") else null,
                    lon = if (o.has("lo")) o.getDouble("lo") else null,
                    acc = if (o.has("ac")) o.getDouble("ac").toFloat() else null,
                    strong = o.optJSONObject("strong")?.let { ptParse(it) },
                    weakSince = if (o.has("weak")) o.getLong("weak") else null,
                    trail = (0 until tr.length()).map { ptParse(tr.getJSONObject(it)) },
                    foundAt = if (o.has("found")) o.getLong("found") else null,
                )
            }
        }
    }

    fun get(address: String) = _tags.value.firstOrNull { it.address == address }

    fun add(address: String, name: String) {
        if (get(address) != null) return
        _tags.update { it + Tag(address, name.ifBlank { "Tag" }, color = it.size % TagColors.all.size) }
        save()
    }

    fun remove(address: String) {
        _tags.update { list -> list.filterNot { it.address == address } }
        save()
        _losses.update { it - address }
        saveLosses()
    }

    /** Altera configuração (salva em disco). */
    fun edit(address: String, f: (Tag) -> Tag) {
        _tags.update { list -> list.map { if (it.address == address) f(it) else it } }
        save()
    }

    /** Altera só estado ao vivo (não salva). */
    fun live(address: String, f: (Tag) -> Tag) {
        _tags.update { list -> list.map { if (it.address == address) f(it) else it } }
    }

    fun log(text: String, lat: Double? = null, lon: Double? = null) {
        _events.update { (listOf(Event(System.currentTimeMillis(), text, lat, lon)) + it).take(100) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("events", JSONArray(_events.value.map {
                JSONObject().put("t", it.time).put("x", it.text).putOpt("la", it.lat).putOpt("lo", it.lon)
            }).toString()).apply()
    }

    fun clearEvents() {
        _events.value = emptyList()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("events").apply()
    }

    fun setAlarm(reason: String?) { _alarm.value = reason }

    private fun save() {
        val arr = JSONArray(_tags.value.map {
            JSONObject()
                .put("a", it.address).put("n", it.name).put("k", it.kind).put("c", it.color)
                .put("ring", it.ringOnPress).put("disc", it.alertOnDisconnect)
                .put("dist", it.distanceAlert).put("thr", it.rssiThreshold)
                .putOpt("la", it.lastLat).putOpt("lo", it.lastLon).putOpt("seen", it.lastSeen)
        })
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("tags", arr.toString()).apply()
    }

    private fun parseTags(s: String): List<Tag> {
        val a = JSONArray(s)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Tag(
                address = o.getString("a"),
                name = o.optString("n", "Tag"),
                kind = o.optString("k", "outro"),
                color = o.optInt("c", i % TagColors.all.size),
                ringOnPress = o.optBoolean("ring", true),
                alertOnDisconnect = o.optBoolean("disc", true),
                distanceAlert = o.optBoolean("dist", false),
                rssiThreshold = o.optInt("thr", -85),
                lastLat = if (o.has("la")) o.getDouble("la") else null,
                lastLon = if (o.has("lo")) o.getDouble("lo") else null,
                lastSeen = if (o.has("seen")) o.getLong("seen") else null,
            )
        }
    }

    private fun parseEvents(s: String): List<Event> {
        val a = JSONArray(s)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Event(
                o.getLong("t"), o.getString("x"),
                if (o.has("la")) o.getDouble("la") else null,
                if (o.has("lo")) o.getDouble("lo") else null,
            )
        }
    }
}
