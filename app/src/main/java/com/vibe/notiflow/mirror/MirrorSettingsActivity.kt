package com.vibe.notiflow.mirror

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.remote.TailscaleAddress

class MirrorSettingsActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val store get() = ServiceLocator.secureStore
    private lateinit var pc: EditText
    private lateinit var status: TextView
    private lateinit var pair: Button
    private lateinit var forget: Button
    private lateinit var show: Button
    private lateinit var toggle: Button
    private var codeDialog: AlertDialog? = null
    private val refresh = object : Runnable {
        override fun run() {
            refreshStatus()
            handler.postDelayed(this, 750)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val horizontal = (resources.displayMetrics.density * 24).toInt()
            val top = (resources.displayMetrics.density * 64).toInt()
            setPadding(horizontal, top, horizontal, horizontal)
        }
        fun label(text: String, size: Float = 16f) = TextView(this).apply {
            this.text = text
            textSize = size
            content.addView(this)
        }
        fun button(title: String, action: () -> Unit) = Button(this).apply {
            text = title
            setOnClickListener { action() }
            content.addView(this)
        }
        label("PC 미러링", 26f)
        label("같은 Tailscale에 연결한 Windows PC 한 대를 등록해 주세요.")
        label("Windows PC의 Tailscale IPv4")
        pc = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(MirrorConfig.load(store)?.pc.orEmpty())
            content.addView(this)
        }
        pair = button("PC 등록 및 새 연결 코드 만들기") {
            if (Build.VERSION.SDK_INT < 34 || MirrorService.active) return@button
            val address = pc.text.toString().trim()
            if (MirrorConfig.validPc(address)) {
                displayPairing(MirrorConfig.pair(store, address))
                refreshStatus()
            } else pc.error = "PC에서 확인한 Tailscale IPv4를 입력해 주세요"
        }
        show = button("연결 코드 보기") { MirrorConfig.load(store)?.let(::displayPairing) }
        forget = button("PC 등록 해제") {
            if (Build.VERSION.SDK_INT >= 34 && !MirrorService.active) {
                MirrorConfig.remove(store)
                pc.text.clear()
                refreshStatus()
            }
        }
        status = label("")
        toggle = button("미러링 대기 시작") {
            if (Build.VERSION.SDK_INT < 34) return@button
            val intent = Intent(this, MirrorService::class.java)
            if (MirrorService.active) stopService(intent)
            else ContextCompat.startForegroundService(this, intent)
        }
        button("돌아가기") { finish() }
        setContentView(ScrollView(this).also { it.addView(content) })
    }

    override fun onResume() {
        super.onResume()
        refresh.run()
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        codeDialog?.dismiss()
        super.onPause()
    }

    private fun refreshStatus() {
        val supported = Build.VERSION.SDK_INT >= 34
        val active = supported && MirrorService.active
        val saved = MirrorConfig.load(store) != null
        val vpn = TailscaleAddress.find() != null
        pc.isEnabled = supported && !active
        pair.isEnabled = supported && !active
        forget.isEnabled = saved && !active
        show.isEnabled = saved
        toggle.isEnabled = active || supported && saved && vpn
        toggle.text = if (active) "미러링 대기 중지" else "미러링 대기 시작"
        status.text = when {
            !supported -> "Android 14 이상이 필요해요"
            !vpn -> "휴대폰에서 Tailscale을 연결해 주세요"
            !saved -> "Windows PC를 먼저 등록해 주세요"
            Build.VERSION.SDK_INT >= 34 -> MirrorService.status
            else -> "Android 14 이상이 필요해요"
        }
    }

    private fun displayPairing(config: MirrorConfig) {
        val host = TailscaleAddress.find().orEmpty()
        val body = "Windows 설정에 이 휴대폰의 Tailscale IPv4와 연결 코드를 입력해 주세요.\n\n$host\n${config.code}"
        codeDialog = AlertDialog.Builder(this).setTitle("PC 연결 정보")
            .setMessage(body).setPositiveButton("닫기", null).create().also { dialog ->
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                dialog.show()
            }
    }
}
