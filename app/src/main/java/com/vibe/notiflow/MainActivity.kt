package com.vibe.notiflow

import android.annotation.SuppressLint
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.vibe.notiflow.remote.RemoteServerService
import com.vibe.notiflow.remote.TailscaleAddress
import com.vibe.notiflow.remote.RemoteAccessCode
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.FrameLayout
import android.view.ViewGroup
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.cloimism.notiflow.BuildConfig
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.vibe.notiflow.di.ServiceLocator
import com.vibe.notiflow.push.PushRegistration
import com.vibe.notiflow.share.ShareInbox
import com.vibe.notiflow.update.GitHubReleaseUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val credentials by lazy { CredentialManager.create(this) }
    private val inbox by lazy { ShareInbox(this) }
    private var updateState = JSONObject().put("busy", false)
    private var lastUpdateUrl: String? = null
    private var authError: String? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val ruleManagement by lazy { RuleManagement(ServiceLocator.ruleRepository) }
    private var pendingSave: String? = null
    private var filePicking = false
    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val content = pendingSave
        pendingSave = null
        if (uri == null || content == null) {
            emit("notiflowFileSaved", JSONObject().put("cancelled", true))
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { it.write(content.toByteArray()) }
                }
            }
            emit("notiflowFileSaved", if (result.isSuccess) JSONObject().put("saved", true)
                else JSONObject().put("error", "파일을 저장하지 못했어요. 다른 위치를 선택해 주세요"))
        }
    }
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        filePicking = false
        if (uri == null) {
            emit("notiflowFileOpened", JSONObject().put("cancelled", true))
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(contentResolver.openInputStream(uri)).use { input ->
                        val bytes = input.readNBytesCompat(RuleManagement.MAX_IMPORT_CHARS + 1)
                        require(bytes.size <= RuleManagement.MAX_IMPORT_CHARS) { "규칙 파일은 1MB까지 가져올 수 있어요" }
                        bytes.toString(Charsets.UTF_8)
                    }
                }
            }
            emit("notiflowFileOpened", result.fold(
                { JSONObject().put("text", it) },
                { JSONObject().put("error", (it as? IllegalArgumentException)?.message ?: "파일을 읽지 못했어요") }
            ))
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            setBackgroundColor(Color.rgb(13, 21, 36))
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                    request?.url?.let(loader::shouldInterceptRequest)
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    if (uri.host == "appassets.androidplatform.net") return false
                    if (uri.scheme in setOf("https", "http")) {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                    }
                    return true
                }
            }
            addJavascriptInterface(Bridge(), "NotiFlowNative")
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(13, 21, 36))
            addView(webView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        setBars(false)
        webView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html" + startHash(intent))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("window.dispatchEvent(new Event('notiflowBack'))", null)
            }
        })
        auth.currentUser?.let {
            inbox.enqueuePending(it.uid)
            PushRegistration.schedule(this)
            askNotificationPermissionOnce()
        }
    }

    private fun startHash(intent: Intent?): String = when {
        intent?.getBooleanExtra("openSettings", false) == true -> "#/settings"
        intent?.getBooleanExtra("openInbox", false) == true -> "#/inbox"
        else -> ""
    }

    /** Pushes from other devices need the notification permission on Android 13 and later. */
    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("notiflow.push", MODE_PRIVATE)
        if (prefs.getBoolean("askedNotificationPermission", false)) return
        prefs.edit().putBoolean("askedNotificationPermission", true).apply()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onResume() {
        super.onResume()
        emit("notiflowNotificationAccessChanged", JSONObject().put("enabled", notificationAccessEnabled()))
    }

    private fun notificationAccessEnabled(): Boolean =
        Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.split(':')?.any { it.substringBefore('/') == packageName } == true

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val hash = startHash(intent)
        if (hash.isNotEmpty()) webView.evaluateJavascript("window.location.hash = '${hash.removePrefix("#")}'", null)
    }

    private fun setBars(light: Boolean) {
        window.statusBarColor = if (light) Color.rgb(13, 21, 36) else Color.rgb(13, 21, 36)
        window.navigationBarColor = if (Build.VERSION.SDK_INT < 26) Color.rgb(13, 21, 36) else window.statusBarColor
        WindowInsetsControllerCompat(window, webView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    private fun emit(name: String, payload: JSONObject) {
        if (!::webView.isInitialized) return
        runOnUiThread {
            if (!isDestroyed) webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('$name', {detail: $payload}))", null)
        }
    }

    private fun authState() = JSONObject().apply {
        val user = runCatching { auth.currentUser }.getOrNull()
        put("signedIn", user != null)
        user?.let {
            put("uid", it.uid)
            put("displayName", it.displayName ?: "Google 계정")
            put("email", it.email ?: "")
        }
        authError?.let { put("authError", it) }
    }

    private fun signIn() {
        lifecycleScope.launch {
            authError = null
            try {
                val id = resources.getIdentifier("default_web_client_id", "string", packageName)
                check(id != 0) { "Google 로그인 설정을 확인해 주세요" }
                val request = GetCredentialRequest.Builder().addCredentialOption(
                    GetSignInWithGoogleOption.Builder(getString(id)).build()).build()
                val credential = credentials.getCredential(this@MainActivity, request).credential
                require(credential is CustomCredential &&
                    credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
                val google = GoogleIdTokenCredential.createFrom(credential.data)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(google.idToken, null)).await()
                auth.currentUser?.let {
                    inbox.enqueuePending(it.uid)
                    PushRegistration.schedule(this@MainActivity)
                    askNotificationPermissionOnce()
                }
            } catch (_: GetCredentialCancellationException) {
                // Choosing later returns to the same login screen.
            } catch (error: Exception) {
                authError = error.message ?: "Google 로그인을 다시 시도해 주세요"
            }
            emit("notiflowAuthChanged", authState())
        }
    }

    private fun response(block: () -> JSONObject): String = runCatching {
        JSONObject().put("ok", true).put("data", block()).toString()
    }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "다시 시도해 주세요").toString() }

    private fun signedIn() { check(auth.currentUser != null) { "Google 계정으로 로그인해 주세요" } }

    private fun ruleResponse(method: String, args: JSONArray = JSONArray()): String = response {
        signedIn()
        runBlocking(Dispatchers.IO) { ruleManagement.execute(method, args) }
    }

    private fun serverState(): JSONObject {
        signedIn()
        val saved = RemoteAccessCode(ServiceLocator.secureStore).get(checkNotNull(auth.currentUser).uid)
        return RemoteServerService.snapshot().put("configuredAccessCode", saved.orEmpty())
            .put("customAccessCode", saved != null)
    }

    inner class Bridge {
        @JavascriptInterface fun getAuthState(): String = response { authState() }
        @JavascriptInterface fun getShareState(): String = response { JSONObject() }
        @JavascriptInterface fun getUpdateState(): String = response { updateState }
        @JavascriptInterface fun getAppInfo(): String = JSONObject().put("versionName", BuildConfig.VERSION_NAME).toString()
        @JavascriptInterface fun setSystemBarsTheme(light: Boolean) { runOnUiThread { setBars(light) } }
        @JavascriptInterface fun closeApp() { runOnUiThread { finish() } }
        @JavascriptInterface fun signInWithGoogle(): String = response { runOnUiThread { signIn() }; JSONObject() }
        @JavascriptInterface fun signOutGoogle(): String = response {
            runOnUiThread {
                lifecycleScope.launch {
                    stopService(Intent(this@MainActivity, RemoteServerService::class.java))
                    // Leave the relay's device list while the ID token still works; never block sign-out.
                    withTimeoutOrNull(5_000) { PushRegistration.unregister() }
                    auth.signOut()
                    runCatching { credentials.clearCredentialState(ClearCredentialStateRequest()) }
                    emit("notiflowAuthChanged", authState())
                }
            }
            JSONObject()
        }
        @JavascriptInterface fun listRules(): String = ruleResponse("listRules")
        @JavascriptInterface fun createRule(inputJson: String): String = ruleResponse("createRule", JSONArray().put(inputJson))
        @JavascriptInterface fun updateRule(inputJson: String): String = ruleResponse("updateRule", JSONArray().put(inputJson))
        @JavascriptInterface fun setRuleEnabled(id: Long, enabled: Boolean): String =
            ruleResponse("setRuleEnabled", JSONArray().put(id).put(enabled))
        @JavascriptInterface fun deleteRule(id: Long): String = ruleResponse("deleteRule", JSONArray().put(id))
        @JavascriptInterface fun listLogs(limit: Int): String = ruleResponse("listLogs", JSONArray().put(limit))
        /** Rule, inbox and device requests shared with the remote editor. */
        @JavascriptInterface fun rpc(method: String, argsJson: String): String {
            if (method !in RPC_METHODS) return response { throw IllegalArgumentException("지원하지 않는 요청입니다") }
            return ruleResponse(method, runCatching { JSONArray(argsJson) }.getOrDefault(JSONArray()))
        }
        @JavascriptInterface fun saveTextFile(fileName: String, content: String): String = response {
            signedIn()
            check(pendingSave == null) { "파일 저장 창이 이미 열려 있어요" }
            require(content.length <= RuleManagement.MAX_IMPORT_CHARS) { "파일이 너무 커요" }
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "notiflow-rules.json" }
            pendingSave = content
            runOnUiThread {
                try {
                    saveDocument.launch(safeName)
                } catch (_: Exception) {
                    pendingSave = null
                    emit("notiflowFileSaved", JSONObject().put("error", "파일을 저장할 앱을 찾지 못했어요"))
                }
            }
            JSONObject()
        }
        @JavascriptInterface fun openTextFile(): String = response {
            signedIn()
            check(!filePicking) { "파일 선택 창이 이미 열려 있어요" }
            filePicking = true
            runOnUiThread {
                try {
                    openDocument.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                } catch (_: Exception) {
                    filePicking = false
                    emit("notiflowFileOpened", JSONObject().put("error", "파일을 고를 앱을 찾지 못했어요"))
                }
            }
            JSONObject()
        }
        @JavascriptInterface fun getServerState(): String = response { serverState() }
        @JavascriptInterface fun saveServerAccessCode(value: String): String = response {
            signedIn()
            check(RemoteServerService.snapshot().optString("status") !in setOf("running", "starting")) {
                "서버를 중지한 뒤 접속 코드를 변경해 주세요"
            }
            RemoteAccessCode(ServiceLocator.secureStore).save(checkNotNull(auth.currentUser).uid, value)
            serverState()
        }
        @JavascriptInterface fun startServer(): String = response {
            signedIn()
            check(TailscaleAddress.find() != null) { "Tailscale 앱에서 연결을 켠 뒤 다시 실행해 주세요" }
            if (RemoteServerService.snapshot().optString("status") !in setOf("running", "starting")) {
                RemoteServerService.starting()
                runOnUiThread {
                    try {
                        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this@MainActivity,
                                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        ContextCompat.startForegroundService(this@MainActivity, Intent(this@MainActivity, RemoteServerService::class.java))
                    } catch (_: Exception) {
                        RemoteServerService.fail("앱을 열고 서버를 다시 실행해 주세요")
                    }
                }
            }
            RemoteServerService.snapshot()
        }
        @JavascriptInterface fun stopServer(): String = response {
            signedIn()
            stopService(Intent(this@MainActivity, RemoteServerService::class.java))
            JSONObject()
        }
        @JavascriptInterface fun openTailscale(): String = response {
            runOnUiThread {
                val launch = packageManager.getLaunchIntentForPackage("com.tailscale.ipn")
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.tailscale.ipn"))
                startActivity(launch)
            }
            JSONObject()
        }
        @JavascriptInterface fun isNotificationListenerEnabled(): Boolean = notificationAccessEnabled()
        @JavascriptInterface fun openNotificationListenerSettings() {
            runOnUiThread { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        @JavascriptInterface fun checkForUpdate(): String = response {
            if (!updateState.optBoolean("busy")) {
                updateState = JSONObject().put("busy", true)
                runOnUiThread {
                    lifecycleScope.launch {
                        updateState = runCatching {
                            val release = withContext(Dispatchers.IO) {
                                OkHttpClient().newCall(Request.Builder().url(GitHubReleaseUpdate.LATEST_RELEASE_API_URL)
                                    .header("Accept", "application/vnd.github+json").build()).execute().use { res ->
                                    if (res.code == 404) return@withContext null
                                    check(res.isSuccessful) { "업데이트 정보를 확인하지 못했어요 (${res.code})" }
                                    res.body?.string() ?: error("업데이트 정보가 비어 있어요")
                                }
                            }
                            if (release == null) JSONObject().put("available", false)
                            else {
                                val candidate = GitHubReleaseUpdate.parseLatestRelease(release, BuildConfig.VERSION_NAME,
                                    BuildConfig.APPLICATION_ID.endsWith(".dev"))
                                lastUpdateUrl = candidate.downloadUrl?.takeIf { it.isNotBlank() } ?: candidate.releaseUrl
                                JSONObject().put("available", candidate.available)
                                    .put("latestVersionName", candidate.latestVersionName)
                                    .put("currentVersionName", BuildConfig.VERSION_NAME)
                                    .put("notes", JSONObject(release).optString("body"))
                            }
                        }.getOrElse { JSONObject().put("error", it.message ?: "잠시 후 다시 확인해 주세요") }
                        updateState.put("busy", false).put("checked", true)
                        emit("notiflowUpdateChanged", updateState)
                    }
                }
            }
            JSONObject().put("started", true)
        }
        @JavascriptInterface fun downloadUpdate(): String = response {
            val url = lastUpdateUrl ?: error("먼저 업데이트를 확인해 주세요")
            val uri = Uri.parse(url)
            require(uri.scheme == "https" && uri.host == "github.com" && uri.path?.startsWith("/cloim/NotiFlow/releases/") == true)
            runOnUiThread { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
            JSONObject()
        }
    }

    private companion object {
        val RPC_METHODS = setOf("exportRules", "importRules", "listReceived", "deleteReceived", "clearReceived",
            "setInboxEnabled", "getPushState", "listDevices", "renameDevice", "removeDevice", "registerDevice")
    }

    override fun onDestroy() {
        webView.removeJavascriptInterface("NotiFlowNative")
        webView.destroy()
        super.onDestroy()
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
