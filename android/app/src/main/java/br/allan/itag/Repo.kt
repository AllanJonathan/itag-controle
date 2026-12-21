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

data class Event(val time: Long, val text: String, val lat: Double? = null, val lon: Double? = null)

object Repo {
    private const val PREFS = "itag"
    private lateinit var ctx: Context

    private val _tags = MutableStateFlow<List<Tag>>(emptyList())
    val tags: StateFlow<List<Tag>> = _tags.asStateFlow()

    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events: StateFlow<List<Event>> = _events.asStateFlow()

    private val _alarm = MutableStateFlow<String?>(null)
    /** Motivo do alarme tocando agora, ou null. */
    val alarm: StateFlow<String?> = _alarm.asStateFlow()

    fun init(context: Context) {
        ctx = context.applicationContext
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _tags.value = runCatching { parseTags(p.getString("tags", "[]")!!) }.getOrDefault(emptyList())
        _events.value = runCatching { parseEvents(p.getString("events", "[]")!!) }.getOrDefault(emptyList())
    }

    fun get(address: String) = _tags.value.firstOrNull { it.address == address }

    fun add(address: String, name: String) {
        if (get(address) != null) return
        _tags.update { it + Tag(address, name.ifBlank { "Tag" }) }
        save()
    }

    fun remove(address: String) {
        _tags.update { list -> list.filterNot { it.address == address } }
        save()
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
                .put("a", it.address).put("n", it.name)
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
