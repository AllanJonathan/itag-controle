package br.allan.itag

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        // Mapas do OpenStreetMap: identificação exigida pelos servidores e cache dentro do app
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = packageName
            osmdroidBasePath = java.io.File(cacheDir, "osm")
            osmdroidTileCache = java.io.File(cacheDir, "osm/tiles")
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Conexão com as tags", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Mantém as tags conectadas em segundo plano"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, "Alarmes das tags", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Botão apertado, tag desconectada ou se afastando"
                setSound(null, null) // o som é tocado pelo próprio app, no volume de alarme
                enableVibration(false)
            }
        )
    }

    companion object {
        const val CH_SERVICE = "service"
        const val CH_ALARM = "alarm"
    }
}
