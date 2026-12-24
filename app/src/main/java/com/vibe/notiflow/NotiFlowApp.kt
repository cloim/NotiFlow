package com.vibe.notiflow

import android.app.Application
import android.app.NotificationManager
import android.os.Build
import com.vibe.notiflow.di.ServiceLocator
import kotlin.concurrent.thread

class NotiFlowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        removeRetiredMirrorData()
    }

    // PC 미러링은 슈웅(Shuung)으로 옮겼다. 이전 버전이 남긴 PC 등록 정보와 알림 채널을 지운다.
    private fun removeRetiredMirrorData() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.deleteNotificationChannel("mirror")
        }
        thread(name = "retired-mirror-cleanup", isDaemon = true) {
            runCatching { ServiceLocator.secureStore.removeSecret("mirror.pc.v1") }
        }
    }
}
