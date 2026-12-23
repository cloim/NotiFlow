package com.vibe.notiflow.mirror

import android.content.Context
import android.os.Build
import java.net.Inet4Address

/** 요청 시점에 자기 무선 디버깅 포트를 찾는다. 결과는 저장하지 않는다. */
internal interface MirrorPortSource {
    suspend fun find(expected: Inet4Address): Int?

    companion object {
        /** PC 미러링이 동작하는 최소 Android 버전(Android 12). */
        const val MIN_SDK = 31

        val supported: Boolean get() = Build.VERSION.SDK_INT >= MIN_SDK

        fun create(context: Context): MirrorPortSource =
            if (Build.VERSION.SDK_INT >= 34) MirrorPortLookup(context) else LegacyMirrorPortLookup(context)
    }
}
