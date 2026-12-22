package com.vibe.notiflow.mirror

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.cloimism.notiflow.R
import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.remote.TailscaleAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

@RequiresApi(31)
class MirrorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val querying = AtomicBoolean()
    private val guard = Any()
    private var stopping = false
    private var begun = false
    private var server: MirrorHttpServer? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (begun) return START_NOT_STICKY
        begun = true
        status = "시작 중"
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "PC 미러링", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(this, 0, Intent(this, MirrorSettingsActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE)
            val stop = PendingIntent.getService(this, 1, Intent(this, MirrorService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_remote_server).setContentTitle("PC 미러링 대기 중")
                .setContentText("등록한 PC에서 연결 포트를 확인할 수 있어요")
                .setContentIntent(open).setOngoing(true).addAction(0, "미러링 대기 중지", stop).build()
            ServiceCompat.startForeground(this, 82, notification,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (_: Exception) {
            status = "미러링 대기를 시작하지 못했어요"
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            val config = MirrorConfig.load(ServiceLocator.secureStore)
            val host = TailscaleAddress.find()
            if (config == null || host == null) {
                status = "Tailscale을 연결하고 PC를 등록해 주세요"
                stopSelf()
                return@launch
            }
            val discovery = MirrorPortSource.create(this@MirrorService)
            val listener = MirrorHttpServer(host, PORT, config, {
                scope.isActive && TailscaleAddress.find() == host
            }) { expected ->
                if (!querying.compareAndSet(false, true)) return@MirrorHttpServer null
                try {
                    runBlocking { scope.async { discovery.find(expected) }.await() }
                } catch (_: Exception) {
                    null
                } finally {
                    querying.set(false)
                }
            }
            synchronized(guard) {
                if (stopping) return@launch
                try {
                    listener.start(5000, true)
                    server = listener
                    status = RUNNING
                } catch (_: Exception) {
                    listener.stop()
                    status = "미러링 포트를 열지 못했어요"
                    stopSelf()
                    return@launch
                }
            }
            while (isActive) {
                delay(2000)
                if (TailscaleAddress.find() != host) {
                    status = "Tailscale 연결이 끊겨 대기를 중지했어요"
                    stopSelf()
                    break
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        synchronized(guard) {
            stopping = true
            scope.cancel()
            server?.stop()
            server = null
            if (active) status = "중지됨"
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 8187
        private const val CHANNEL = "mirror"
        private const val STOP = "com.vibe.notiflow.mirror.STOP"
        private const val RUNNING = "등록한 PC 연결 대기 중"
        @Volatile var status = "중지됨"
            private set
        val active: Boolean get() = status == "시작 중" || status == RUNNING
    }
}
