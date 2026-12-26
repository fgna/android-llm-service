package de.fgna.androidllmservice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal sealed interface LocalApiStatus {
    data object Stopped : LocalApiStatus
    data class Running(val config: LocalApiConfig) : LocalApiStatus
    /** Not a data class: a second identical failure must still reach the screen. */
    class Failed(val reason: String) : LocalApiStatus
}

/** Foreground host for the opt-in HTTP API, so the owner always sees when it is listening. */
class LocalApiService : Service() {
    private var server: LocalApiServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val store = LocalApiStore(this)
        if (intent?.action == ACTION_STOP) store.setEnabled(false)
        val config = store.load()
        // startForegroundService() requires this call even if the service stops right away.
        showNotification(config)
        server?.close()
        server = null
        if (!config.enabled) {
            mutableStatus.value = LocalApiStatus.Stopped
            stopSelf()
            return START_NOT_STICKY
        }
        mutableStatus.value = runCatching {
            val modelStore = ModelStore(this)
            val provider = OnDeviceInferenceProvider(this, modelStore)
            server = LocalApiServer(config, object : LocalApiBackend {
                override fun models() = modelStore.all()
                override fun activeModel() = modelStore.current()
                override suspend fun generate(modelId: String, prompt: String, onToken: ((String) -> Unit)?) =
                    provider.generateStreaming(modelId, prompt, onToken = onToken)
            }).also { it.start() }
        }.fold({ LocalApiStatus.Running(config) }, { LocalApiStatus.Failed(it.message ?: it.javaClass.simpleName) })
        if (mutableStatus.value is LocalApiStatus.Failed) {
            store.setEnabled(false)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        server?.close()
        server = null
        if (mutableStatus.value is LocalApiStatus.Running) mutableStatus.value = LocalApiStatus.Stopped
        super.onDestroy()
    }

    private fun showNotification(config: LocalApiConfig) {
        val german = Locale.getDefault().language == "de"
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, if (german) "Lokale API" else "Local API",
            NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, LocalApiService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (german) "Lokale LLM-API aktiv" else "Local LLM API running")
            .setContentText("${config.normalizedBindAddress}:${config.port}")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, if (german) "Beenden" else "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL = "local-api"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "de.fgna.androidllmservice.STOP_LOCAL_API"
        private val mutableStatus = MutableStateFlow<LocalApiStatus>(LocalApiStatus.Stopped)
        internal val status: StateFlow<LocalApiStatus> = mutableStatus

        /** Applies the stored configuration; stops the listener if the API is disabled. */
        internal fun apply(context: Context) {
            val intent = Intent(context, LocalApiService::class.java)
            if (LocalApiStore(context).load().enabled) context.startForegroundService(intent)
            else context.stopService(intent)
        }
    }
}
