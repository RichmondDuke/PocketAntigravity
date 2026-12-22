package com.agyclient.app.auth

import android.accounts.Account
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsIntent
import com.google.android.gms.auth.GoogleAuthException
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.UserRecoverableAuthException
import com.google.android.gms.common.AccountPicker
import com.agyclient.app.BuildConfig
import com.agyclient.app.data.AccountVaultCodec
import com.agyclient.app.data.AuthMode
import com.agyclient.app.data.AuthSession
import com.agyclient.app.diag.ConnectionLogStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Handles Google Account authentication using:
 * 1. Device Google Services (`AccountManager` + GMS `AccountPicker` + `GoogleAuthUtil.getToken`).
 * 2. 1-tap Loopback OAuth2 PKCE via Chrome Custom Tabs (`login_hint` pre-filled from picked
 *    device Google account so the phone's existing browser Google session signs in smoothly),
 *    using Antigravity's verified installed-app OAuth client & scopes, with `refresh_token` renewal.
 * 3. Optional manual Bearer token or Google 1P `SAPISID` cookie (`SAPISIDHASH`) import.
 */
class GoogleAuthManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(com.agyclient.app.remote.BoqApiClient.Ipv4OnlyDns)
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val prefs = context.getSharedPreferences("agy_google_auth", Context.MODE_PRIVATE)
    private val vaultLock = Any()
    private val refreshLock = Any()
    private val _savedAccounts = MutableStateFlow<List<AuthSession>>(emptyList())
    val savedAccounts: StateFlow<List<AuthSession>> = _savedAccounts.asStateFlow()

    private val _session = MutableStateFlow(AuthSession())
    val session: StateFlow<AuthSession> = _session.asStateFlow()

    init {
        val loadedVault = AccountVaultCodec.deserialize(prefs.getString(KEY_SAVED_ACCOUNTS, null))
        val legacy = loadPersistedSession()
        val migratedVault = if (legacy.mode != AuthMode.NONE) {
            AccountVaultCodec.upsert(loadedVault, legacy)
        } else {
            loadedVault
        }
        val activeKey = prefs.getString(KEY_ACTIVE_ACCOUNT, null)
        val active = migratedVault.firstOrNull { it.accountKey() == activeKey }
            ?: legacy.takeIf { it.mode != AuthMode.NONE }
            ?: migratedVault.firstOrNull()
            ?: AuthSession()

        _savedAccounts.value = migratedVault
        _session.value = active
        if (migratedVault != loadedVault && active.mode != AuthMode.NONE) {
            persistVaultAndActiveLocked(migratedVault, active)
        }
    }

    sealed class GmsTokenOutcome {
        data class Success(val session: AuthSession) : GmsTokenOutcome()
        data class RecoverableConsent(val account: Account, val intent: Intent) : GmsTokenOutcome()
        data class FallbackToOAuthPkce(val accountEmail: String, val reason: String) : GmsTokenOutcome()
    }

    /** Lists `com.google` accounts currently signed in on the Android device (if permission allows). */
    fun getDeviceGoogleAccounts(): List<Account> {
        return try {
            AccountManager.get(context).getAccountsByType("com.google").toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** Builds the system Google Play Services account chooser Intent (does not require GET_ACCOUNTS). */
    fun createAccountPickerIntent(selectedEmail: String? = null): Intent {
        val options = AccountPicker.AccountChooserOptions.Builder()
            .setAllowableAccountsTypes(listOf("com.google"))
            .setAlwaysShowAccountPicker(true)
            .apply {
                if (!selectedEmail.isNullOrBlank()) {
                    setSelectedAccount(Account(selectedEmail, "com.google"))
                }
            }
            .build()
        return AccountPicker.newChooseAccountIntent(options)
    }

    /**
     * Attempts to obtain an OAuth2 token directly from local Google Play Services (`GoogleAuthUtil`)
     * for the selected device Google account.
     *
     * Note on Android GMS security: `GoogleAuthUtil.getToken` verifies `(packageName, cert SHA-1)`
     * on Google's servers (`android.clients.google.com/auth`). If the local build's package/signing
     * key is not registered in the GCP project, GMS returns `GoogleAuthException`, in which case
     * we return [GmsTokenOutcome.FallbackToOAuthPkce] with the picked account email as `login_hint`
     * so Chrome Custom Tabs completes 1-tap OAuth with full `refresh_token` support.
     */
    suspend fun acquireTokenFromDeviceGms(account: Account): GmsTokenOutcome =
        withContext(Dispatchers.IO) {
            val gmsScope = "oauth2:$GMS_SCOPES"
            try {
                val t0 = System.currentTimeMillis()
                val token = GoogleAuthUtil.getToken(context, account, gmsScope, Bundle())
                if (token.isNotBlank()) {
                    val info = fetchTokenUserInfo(token)
                    ConnectionLogStore.info("AUTH", "GMS direct token acquired in ${System.currentTimeMillis() - t0}ms (${account.name})")
                    val newSession = AuthSession(
                        email = info.first.ifBlank { account.name },
                        displayName = info.second,
                        mode = AuthMode.GMS_DIRECT,
                        accessToken = token,
                        expiresAtMs = System.currentTimeMillis() + 3300_000L,
                        statusNote = bi("已通过本机 Google Play 服务直接获取令牌", "Token acquired directly via device Google Play Services")
                    )
                    saveAndEmit(newSession)
                    return@withContext GmsTokenOutcome.Success(newSession)
                }
                GmsTokenOutcome.FallbackToOAuthPkce(
                    accountEmail = account.name,
                    reason = bi("GMS 返回空令牌，自动切换至系统浏览器 1-tap OAuth", "GMS returned empty token; switching to browser 1-tap OAuth")
                )
            } catch (recoverable: UserRecoverableAuthException) {
                val consentIntent = recoverable.intent
                if (consentIntent != null) {
                    GmsTokenOutcome.RecoverableConsent(account, consentIntent)
                } else {
                    GmsTokenOutcome.FallbackToOAuthPkce(
                        accountEmail = account.name,
                        reason = bi("GMS 需要授权弹窗但未提供 Intent", "GMS requires consent dialog without a launcher Intent")
                    )
                }
            } catch (gae: GoogleAuthException) {
                ConnectionLogStore.warn("AUTH", "GMS GoogleAuthException (${gae.message}) -> PKCE fallback")
                GmsTokenOutcome.FallbackToOAuthPkce(
                    accountEmail = account.name,
                    reason = bi(
                        "本机 GMS (${gae.message ?: "未注册调试签名"}) 未直接放行，已带账号自动拉起系统 OAuth",
                        "Device GMS (${gae.message ?: "debug signature unregistered"}) deferred; launching browser OAuth"
                    )
                )
            } catch (e: Throwable) {
                ConnectionLogStore.warn("AUTH", "GMS error (${e.javaClass.simpleName}: ${e.message}) -> PKCE fallback")
                GmsTokenOutcome.FallbackToOAuthPkce(
                    accountEmail = account.name,
                    reason = bi(
                        "GMS 调用异常 (${e.javaClass.simpleName})，转入系统浏览器 OAuth",
                        "GMS call failed (${e.javaClass.simpleName}); switching to browser OAuth"
                    )
                )
            }
        }

    /**
     * Runs loopback OAuth2 Authorization Code + PKCE flow in system Chrome Custom Tabs,
     * pre-filling [loginHintEmail] from the picked device Google account so the already logged-in
     * Chrome Google account authorizes with minimal friction and yields a long-lived `refresh_token`.
     */
    suspend fun signInWithCustomTabsOAuth(
        launcherContext: Context,
        loginHintEmail: String? = null
    ): AuthSession = withContext(Dispatchers.IO) {
        if (!isOAuthConfigured()) {
            throw IllegalStateException(
                bi(
                    "未配置 AGY_OAUTH_CLIENT_ID / AGY_OAUTH_CLIENT_SECRET（请在 local.properties 中填写，或点击右上角钥匙图标导入 Token/Cookie）",
                    "OAuth client credentials not configured in local.properties; configure them or use the key icon to import a Token/Cookie"
                )
            )
        }
        val codeVerifier = generatePkceVerifier()
        val codeChallenge = sha256Base64Url(codeVerifier)
        val state = generateRandomHex(16)

        val serverSocket = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val port = serverSocket.localPort
        val redirectUri = "http://127.0.0.1:$port/oauth-callback"

        try {
            serverSocket.soTimeout = 180_000
            val authUrl = buildAuthorizeUrl(
                clientId = DESKTOP_CLIENT_ID,
                redirectUri = redirectUri,
                scopes = DESKTOP_SCOPES,
                codeChallenge = codeChallenge,
                state = state,
                loginHint = loginHintEmail
            )

            withContext(Dispatchers.Main) {
                openCustomTabOrBrowser(launcherContext, authUrl)
            }

            val callbackParams = awaitLoopbackCallback(serverSocket)
            val err = callbackParams["error"]
            if (!err.isNullOrBlank()) {
                throw IllegalStateException(bi("Google OAuth 授权拒绝: $err", "Google OAuth authorization denied: $err"))
            }
            val returnedState = callbackParams["state"]
            if (returnedState != state) {
                throw IllegalStateException(bi("OAuth state 校验不匹配", "OAuth state mismatch"))
            }
            val authCode = callbackParams["code"]
                ?: throw IllegalStateException(bi("OAuth 回调缺少 authorization code", "OAuth callback missing authorization code"))

            val tokenJson = exchangeAuthorizationCode(
                code = authCode,
                codeVerifier = codeVerifier,
                redirectUri = redirectUri
            )
            val accessToken = tokenJson.getString("access_token")
            val refreshToken = tokenJson.optString("refresh_token", "")
            val expiresInSec = tokenJson.optLong("expires_in", 3500L)
            val (email, displayName) = fetchTokenUserInfo(accessToken)

            val newSession = AuthSession(
                email = email.ifBlank { loginHintEmail.orEmpty() },
                displayName = displayName,
                mode = AuthMode.OAUTH_PKCE,
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtMs = System.currentTimeMillis() + (expiresInSec - 60L).coerceAtLeast(60L) * 1000L,
                statusNote = if (refreshToken.isNotBlank()) {
                    bi("已登录并持久化刷新令牌，可自动无感续期", "Signed in with persistent refresh token (auto-renewal active)")
                } else {
                    bi("已登录 (Access Token)", "Signed in (Access Token)")
                }
            )
            saveAndEmit(newSession)
            newSession
        } finally {
            try {
                serverSocket.close()
            } catch (_: Exception) {
            }
        }
    }

    /** Refreshes or validates current access token before making RPC calls. */
    suspend fun ensureValidSession(forceRefresh: Boolean = false): AuthSession =
        withContext(Dispatchers.IO) {
            val current = _session.value
            when (current.mode) {
                AuthMode.NONE -> throw IllegalStateException(bi("未登录 Google 账号", "Not signed into a Google account"))
                AuthMode.SAPISID_COOKIE -> return@withContext current
                AuthMode.BEARER_MANUAL -> {
                    if (current.accessToken.isBlank()) {
                        throw IllegalStateException(bi("手动令牌为空，请重新登录", "Manual token is empty; please sign in again"))
                    }
                    return@withContext current
                }
                AuthMode.GMS_DIRECT -> {
                    if (!forceRefresh && !current.isTokenExpiredOrExpiring()) {
                        return@withContext current
                    }
                    if (current.email.isNotBlank()) {
                        try {
                            if (forceRefresh && current.accessToken.isNotBlank()) {
                                GoogleAuthUtil.clearToken(context, current.accessToken)
                            }
                            val fresh = GoogleAuthUtil.getToken(
                                context,
                                Account(current.email, "com.google"),
                                "oauth2:$GMS_SCOPES",
                                Bundle()
                            )
                            if (fresh.isNotBlank()) {
                                val updated = current.copy(
                                    accessToken = fresh,
                                    expiresAtMs = System.currentTimeMillis() + 3300_000L
                                )
                                saveAndEmit(updated)
                                return@withContext updated
                            }
                        } catch (_: Exception) {
                            // Fall through to refresh_token if available
                        }
                    }
                    return@withContext refreshWithRefreshTokenIfPresent(current)
                }
                AuthMode.OAUTH_PKCE -> {
                    if (!forceRefresh && !current.isTokenExpiredOrExpiring()) {
                        return@withContext current
                    }
                    return@withContext refreshWithRefreshTokenIfPresent(current)
                }
            }
        }

    private fun refreshWithRefreshTokenIfPresent(current: AuthSession): AuthSession {
        synchronized(refreshLock) {
            val latest = _session.value
            if (latest.accountKey() == current.accountKey() &&
                !latest.isTokenExpiredOrExpiring() &&
                latest.accessToken.isNotBlank()
            ) {
                return latest
            }
            if (current.refreshToken.isBlank()) {
                if (current.accessToken.isNotBlank()) return current
                throw IllegalStateException(bi("登录凭证已过期，请重新点击登录", "Session expired; please sign in again"))
            }
            if (!isOAuthConfigured()) {
                throw IllegalStateException(
                    bi(
                        "当前构建未配置 OAuth 客户端参数，无法自动续期；请配置 local.properties 或重新导入 Token/Cookie",
                        "OAuth client credentials not configured in this build; cannot auto-refresh token"
                    )
                )
            }
            val body = FormBody.Builder()
                .add("client_id", DESKTOP_CLIENT_ID)
                .add("client_secret", DESKTOP_CLIENT_SECRET)
                .add("refresh_token", current.refreshToken)
                .add("grant_type", "refresh_token")
                .build()
            val t0 = System.currentTimeMillis()
            ConnectionLogStore.info("AUTH", "Refreshing OAuth access_token via refresh_token (${current.email})")
            val req = Request.Builder().url(TOKEN_ENDPOINT).post(body).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val elapsed = System.currentTimeMillis() - t0
                if (!resp.isSuccessful) {
                    ConnectionLogStore.error("AUTH", "OAuth refresh failed HTTP ${resp.code} ${elapsed}ms: ${raw.take(180)}")
                    throw IllegalStateException(bi("OAuth 令牌刷新失败 (${resp.code}): $raw", "OAuth token refresh failed (${resp.code}): $raw"))
                }
                ConnectionLogStore.info("AUTH", "OAuth refresh succeeded in ${elapsed}ms")
                val json = JSONObject(raw)
                val newAccess = json.getString("access_token")
                val expiresIn = json.optLong("expires_in", 3500L)
                val newRefresh = json.optString("refresh_token", "").ifBlank { current.refreshToken }
                val updated = current.copy(
                    accessToken = newAccess,
                    refreshToken = newRefresh,
                    expiresAtMs = System.currentTimeMillis() + (expiresIn - 60L).coerceAtLeast(60L) * 1000L,
                    statusNote = bi("令牌已自动刷新", "Token auto-refreshed")
                )
                saveAndEmit(updated)
                return updated
            }
        }
    }

    /** Imports an OAuth2 Bearer token (`ya29...`) OR Google 1P Cookie string (`SAPISID=...; ...`). */
    suspend fun importManualCredential(rawInput: String, sessionIndex: String = "0"): AuthSession =
        withContext(Dispatchers.IO) {
            val trimmed = rawInput.trim()
            require(trimmed.isNotEmpty()) { bi("请输入 Bearer Token 或 Cookie", "Enter a Bearer Token or Cookie") }

            // Accept pasted curl header or raw ya29 token
            val bearerMatch = Regex("(?:Bearer\\s+)?(ya29\\.[A-Za-z0-9._-]+)").find(trimmed)
            if (bearerMatch != null && !trimmed.contains("SAPISID=")) {
                val tok = bearerMatch.groupValues[1]
                val (email, name) = fetchTokenUserInfo(tok)
                val s = AuthSession(
                    email = email,
                    displayName = name,
                    mode = AuthMode.BEARER_MANUAL,
                    accessToken = tok,
                    expiresAtMs = System.currentTimeMillis() + 3300_000L,
                    statusNote = bi("已导入 OAuth Bearer Token", "Imported OAuth Bearer Token")
                )
                saveAndEmit(s)
                return@withContext s
            }

            // Otherwise treat as Google cookie header containing SAPISID / __Secure-3PAPISID / __Secure-1PAPISID
            val sapisid = extractCookieValue(trimmed, "SAPISID")
                ?: extractCookieValue(trimmed, "__Secure-3PAPISID")
                ?: extractCookieValue(trimmed, "__Secure-1PAPISID")
                ?: if (!trimmed.contains("=")) trimmed else ""
            require(sapisid.isNotBlank()) { bi("未能识别有效的 ya29... Token 或 SAPISID Cookie", "Could not detect a valid ya29... Token or SAPISID Cookie") }

            val cookieStr = if (trimmed.contains("=")) trimmed else "SAPISID=$trimmed"
            val s = AuthSession(
                email = "1P Cookie (u/$sessionIndex)",
                mode = AuthMode.SAPISID_COOKIE,
                sapisid = sapisid,
                cookieHeader = cookieStr,
                sessionIndex = sessionIndex,
                statusNote = bi("已配置 SAPISIDHASH 1P 鉴权", "Configured SAPISIDHASH 1P auth")
            )
            saveAndEmit(s)
            s
        }

    fun signOut() {
        val current = _session.value
        if (current.mode != AuthMode.NONE) {
            removeSavedAccount(current)
        } else {
            synchronized(vaultLock) {
                _session.value = AuthSession()
            }
        }
    }

    fun switchAccount(target: AuthSession): AuthSession {
        synchronized(vaultLock) {
            val found = _savedAccounts.value.firstOrNull { it.accountKey() == target.accountKey() } ?: target
            val updatedVault = AccountVaultCodec.upsert(_savedAccounts.value, found)
            persistVaultAndActiveLocked(updatedVault, found)
            _savedAccounts.value = updatedVault
            _session.value = found
            ConnectionLogStore.info("AUTH", "Switched account -> ${found.email.ifBlank { found.mode.name }} (${found.mode.name})")
            return found
        }
    }

    fun switchAccountByEmail(email: String): AuthSession? {
        val matched = AccountVaultCodec.findByEmail(_savedAccounts.value, email) ?: return null
        return switchAccount(matched)
    }

    fun removeSavedAccount(target: AuthSession): AuthSession {
        synchronized(vaultLock) {
            val targetKey = target.accountKey()
            val remaining = AccountVaultCodec.remove(_savedAccounts.value, targetKey)
            val currentKey = _session.value.accountKey()
            val nextActive = if (currentKey == targetKey) {
                remaining.firstOrNull() ?: AuthSession()
            } else {
                _session.value
            }
            persistVaultAndActiveLocked(remaining, nextActive)
            _savedAccounts.value = remaining
            _session.value = nextActive
            ConnectionLogStore.info(
                "AUTH",
                "Removed account $targetKey; active=${nextActive.email.ifBlank { nextActive.mode.name }}"
            )
            return nextActive
        }
    }

    fun signOutAll() {
        synchronized(vaultLock) {
            prefs.edit().clear().apply()
            _savedAccounts.value = emptyList()
            _session.value = AuthSession()
            ConnectionLogStore.info("AUTH", "Signed out all accounts")
        }
    }

    private fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
        redirectUri: String
    ): JSONObject {
        val body = FormBody.Builder()
            .add("client_id", DESKTOP_CLIENT_ID)
            .add("client_secret", DESKTOP_CLIENT_SECRET)
            .add("code", code)
            .add("code_verifier", codeVerifier)
            .add("redirect_uri", redirectUri)
            .add("grant_type", "authorization_code")
            .build()
        val req = Request.Builder().url(TOKEN_ENDPOINT).post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(bi("交换 OAuth 令牌失败 (${resp.code}): $raw", "Failed to exchange OAuth token (${resp.code}): $raw"))
            }
            return JSONObject(raw)
        }
    }

    private fun fetchTokenUserInfo(accessToken: String): Pair<String, String> {
        return try {
            val req = Request.Builder()
                .url("https://www.googleapis.com/oauth2/v3/userinfo")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return "" to ""
                val json = JSONObject(resp.body?.string().orEmpty())
                json.optString("email", "") to json.optString("name", "")
            }
        } catch (_: Exception) {
            "" to ""
        }
    }

    private fun awaitLoopbackCallback(serverSocket: ServerSocket): Map<String, String> {
        while (true) {
            val socket = try {
                serverSocket.accept()
            } catch (e: SocketTimeoutException) {
                throw IllegalStateException(bi("等待浏览器授权超时 (180s)", "Browser authorization timed out (180s)"))
            }
            socket.use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                val requestLine = reader.readLine() ?: ""
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val parts = requestLine.split(" ")
                val target = parts.getOrNull(1) ?: "/"
                if (!target.startsWith("/oauth-callback")) {
                    val notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().write(notFound.toByteArray(StandardCharsets.UTF_8))
                    sock.getOutputStream().flush()
                    return@use
                }
                val query = target.substringAfter("?", "")
                val params = parseQueryString(query)
                val pageTitle = bi("PocketAntigravity 登录成功", "PocketAntigravity Sign-In Success")
                val pageHeading = bi("授权完成", "Authorization Complete")
                val pageBody = bi("已把 Google 账号令牌传回 PocketAntigravity，可返回 App。", "Google account token delivered to PocketAntigravity. You may return to the app.")
                val html = """
                    <!DOCTYPE html>
                    <html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                    <title>$pageTitle</title>
                    <style>body{background:#0f1419;color:#e6edf3;font-family:sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;text-align:center}
                    .card{background:#161b22;border:1px solid #30363d;border-radius:16px;padding:28px;max-width:320px}</style></head>
                    <body><div class="card"><h2>$pageHeading</h2><p>$pageBody</p></div></body></html>
                """.trimIndent()
                val htmlBytes = html.toByteArray(StandardCharsets.UTF_8)
                val header = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${htmlBytes.size}\r\nConnection: close\r\n\r\n"
                sock.getOutputStream().write(header.toByteArray(StandardCharsets.UTF_8))
                sock.getOutputStream().write(htmlBytes)
                sock.getOutputStream().flush()
                return params
            }
        }
    }

    private fun openCustomTabOrBrowser(ctx: Context, url: String) {
        val uri = Uri.parse(url)
        val openedCustomTab = runCatching {
            val customTabs = CustomTabsIntent.Builder().build()
            if (ctx !is android.app.Activity) {
                customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            customTabs.launchUrl(ctx, uri)
            true
        }.getOrDefault(false)
        if (openedCustomTab) return

        val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
            if (ctx !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            ctx.startActivity(fallback)
        } catch (t: Throwable) {
            throw IllegalStateException(
                bi(
                    "未检测到可用的系统浏览器，请改用右上角钥匙图标导入 Token/Cookie (${t.javaClass.simpleName})",
                    "No compatible browser found; use the key icon to import a Token/Cookie (${t.javaClass.simpleName})"
                )
            )
        }
    }

    private fun bi(zh: String, en: String): String =
        if (com.agyclient.app.i18n.AppI18n.isEnglish) en else zh

    private fun saveAndEmit(s: AuthSession) {
        synchronized(vaultLock) {
            val updatedVault = AccountVaultCodec.upsert(_savedAccounts.value, s)
            persistVaultAndActiveLocked(updatedVault, s)
            _savedAccounts.value = updatedVault
            _session.value = s
        }
    }

    private fun persistVaultAndActiveLocked(vault: List<AuthSession>, active: AuthSession) {
        prefs.edit()
            .putString(KEY_SAVED_ACCOUNTS, AccountVaultCodec.serialize(vault))
            .putString(KEY_ACTIVE_ACCOUNT, if (active.mode != AuthMode.NONE) active.accountKey() else "")
            .putString("email", active.email)
            .putString("display_name", active.displayName)
            .putString("mode", active.mode.name)
            .putString("access_token", active.accessToken)
            .putString("refresh_token", active.refreshToken)
            .putLong("expires_at_ms", active.expiresAtMs)
            .putString("sapisid", active.sapisid)
            .putString("session_index", active.sessionIndex)
            .putString("cookie_header", active.cookieHeader)
            .putString("origin_url", active.originUrl)
            .putString("status_note", active.statusNote)
            .apply()
    }

    private fun loadPersistedSession(): AuthSession {
        val modeName = prefs.getString("mode", AuthMode.NONE.name) ?: AuthMode.NONE.name
        val mode = runCatching { AuthMode.valueOf(modeName) }.getOrDefault(AuthMode.NONE)
        return AuthSession(
            email = prefs.getString("email", "").orEmpty(),
            displayName = prefs.getString("display_name", "").orEmpty(),
            mode = mode,
            accessToken = prefs.getString("access_token", "").orEmpty(),
            refreshToken = prefs.getString("refresh_token", "").orEmpty(),
            expiresAtMs = prefs.getLong("expires_at_ms", 0L),
            sapisid = prefs.getString("sapisid", "").orEmpty(),
            sessionIndex = prefs.getString("session_index", "0").orEmpty(),
            cookieHeader = prefs.getString("cookie_header", "").orEmpty(),
            originUrl = prefs.getString("origin_url", "https://antigravity.google.com").orEmpty(),
            statusNote = prefs.getString("status_note", "").orEmpty()
        )
    }

    companion object {
        // Optional desktop/installed-app OAuth2 credentials injected via BuildConfig from local.properties or env vars.
        val DESKTOP_CLIENT_ID: String
            get() = BuildConfig.AGY_OAUTH_CLIENT_ID
        val DESKTOP_CLIENT_SECRET: String
            get() = BuildConfig.AGY_OAUTH_CLIENT_SECRET

        fun isOAuthConfigured(): Boolean =
            DESKTOP_CLIENT_ID.isNotBlank() && DESKTOP_CLIENT_SECRET.isNotBlank()

        val DESKTOP_SCOPES = listOf(
            "https://www.googleapis.com/auth/cloud-platform",
            "https://www.googleapis.com/auth/userinfo.email",
            "https://www.googleapis.com/auth/userinfo.profile",
            "https://www.googleapis.com/auth/cclog",
            "https://www.googleapis.com/auth/experimentsandconfigs",
            "https://www.googleapis.com/auth/aicode"
        )

        const val GMS_SCOPES =
            "https://www.googleapis.com/auth/cloud-platform https://www.googleapis.com/auth/userinfo.email https://www.googleapis.com/auth/userinfo.profile"

        private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
        private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
        private const val KEY_SAVED_ACCOUNTS = "saved_accounts_v1"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_key_v1"

        fun buildAuthorizeUrl(
            clientId: String,
            redirectUri: String,
            scopes: List<String>,
            codeChallenge: String,
            state: String,
            loginHint: String?
        ): String {
            val sb = StringBuilder(AUTH_ENDPOINT).append("?")
            val params = LinkedHashMap<String, String>()
            params["client_id"] = clientId
            params["redirect_uri"] = redirectUri
            params["response_type"] = "code"
            params["scope"] = scopes.joinToString(" ")
            params["code_challenge"] = codeChallenge
            params["code_challenge_method"] = "S256"
            params["state"] = state
            params["access_type"] = "offline"
            params["prompt"] = if (loginHint.isNullOrBlank()) "select_account consent" else "consent"
            if (!loginHint.isNullOrBlank()) {
                params["login_hint"] = loginHint
            }
            sb.append(
                params.entries.joinToString("&") { (k, v) ->
                    "${urlEncode(k)}=${urlEncode(v)}"
                }
            )
            return sb.toString()
        }

        /** Computes standard Google 1P `SAPISIDHASH <epoch>_<sha1hex>` header. */
        fun computeSapisidHash(
            sapisid: String,
            origin: String = "https://antigravity.google.com",
            timestampSec: Long = System.currentTimeMillis() / 1000L
        ): String {
            val input = "$timestampSec $sapisid $origin"
            val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(StandardCharsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "SAPISIDHASH ${timestampSec}_$hex"
        }

        private fun parseQueryString(query: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            if (query.isBlank()) return out
            for (pair in query.split("&")) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                    val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                    out[k] = v
                }
            }
            return out
        }

        private fun extractCookieValue(cookieHeader: String, name: String): String? {
            for (part in cookieHeader.split(";")) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq > 0 && trimmed.substring(0, eq).trim() == name) {
                    return trimmed.substring(eq + 1).trim()
                }
            }
            return null
        }

        private fun generatePkceVerifier(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

        private fun sha256Base64Url(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.US_ASCII))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
        }

        private fun generateRandomHex(numBytes: Int): String {
            val bytes = ByteArray(numBytes)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }

        private fun urlEncode(value: String): String =
            URLEncoder.encode(value, "UTF-8")
    }
}
