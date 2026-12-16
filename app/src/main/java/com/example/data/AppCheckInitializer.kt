package com.example.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "AppCheckInit"

// App Check contract keys defined by the Firebase SDK and runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val TOKEN_STORE_PREFIX = "com.google.firebase.appcheck.store."
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private const val XPLOR_APPCHECK_PREFS = "xplor_appcheck_config"
private const val KEY_HAS_HARNESS_TOKEN = "has_harness_debug_token"
private const val KEY_MANUAL_DEBUG_TOKEN = "manual_debug_token"
private const val KEY_AI_OFFLINE_FIRST = "ai_offline_first_enabled"
private const val KEY_DEVICE_SIGNATURE = "bound_device_signature"
private const val KEY_APP_VERSION_CODE = "bound_app_version_code"

private const val PRIMARY_AI_TIMEOUT_MS = 25_000L
private const val FALLBACK_AI_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

enum class AppCheckProviderMode(val label: String) {
    RECAPTCHA_AUTO("reCAPTCHA Enterprise (Otomatis Semua HP & Update)"),
    MANUAL_DEBUG("Debug Token Manual (HP)"),
    HARNESS_DEBUG("Debug Token (AI Studio)"),
    UNINITIALIZED("Belum Aktif")
}

data class AppCheckVerificationStatus(
    val isChecking: Boolean = false,
    val isValid: Boolean = false,
    val providerMode: AppCheckProviderMode = AppCheckProviderMode.UNINITIALIZED,
    val headline: String = "Memeriksa status App Check...",
    val detail: String = "Menyiapkan verifikasi token keamanan Firebase.",
    val expireTimeLabel: String? = null
)

/**
 * Universal, cross-device Firebase App Check manager:
 * - Binds App Check state to device fingerprint + BuildConfig.VERSION_CODE so moving or restoring
 *   the APK onto another phone automatically purges stale tokens & debug flags before attestation.
 * - Installs RecaptchaAppCheckProviderFactory idempotently once per process using applicationContext
 *   with auto-refresh enabled (preventing RecaptchaClient teardown on rotation / onNewIntent).
 * - Validates real 3-part JWT tokens (catching Firebase SDK's dummy {"error":...} fallback token).
 * - Warms up reCAPTCHA asynchronously at app startup and guards every Cloud Gemini call with
 *   pre-flight token verification + automatic 1-retry token cache reset on 403 / invalid token.
 */
object AppCheckManager {
    private val _status = MutableStateFlow(AppCheckVerificationStatus())
    val status: StateFlow<AppCheckVerificationStatus> = _status.asStateFlow()

    private val installLock = Any()
    private val tokenRefreshMutex = Mutex()
    private val warmupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var activeProviderMode: AppCheckProviderMode = AppCheckProviderMode.UNINITIALIZED

    @Volatile
    private var installedTokenSignature: String? = null

    @Volatile
    private var warmupStarted: Boolean = false

    @Volatile
    private var lastVerifiedExpireMillis: Long = 0L

    fun loadSavedAiOfflineFirst(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_AI_OFFLINE_FIRST, true)
    }

    fun setAiOfflineFirst(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AI_OFFLINE_FIRST, enabled)
            .apply()
        AiRuntimeConfig.setOfflineFirst(enabled)
    }

    fun getManualDebugToken(context: Context): String {
        return context.applicationContext.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_DEBUG_TOKEN, "")
            ?.trim()
            .orEmpty()
    }

    fun getRecaptchaSiteKey(context: Context): String {
        val appCtx = context.applicationContext
        val resId = appCtx.resources.getIdentifier(
            RECAPTCHA_SITE_KEY_RES,
            "string",
            appCtx.packageName
        )
        return if (resId != 0) appCtx.getString(resId).trim() else ""
    }

    @SuppressLint("HardwareIds")
    private fun computeDeviceSignature(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        return "$androidId|${Build.FINGERPRINT}|${Build.MODEL}|${Build.BRAND}"
    }

    private fun writeDebugSecretSync(context: Context, token: String) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val debugPrefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        // CRITICAL: synchronous commit() so DebugAppCheckProviderFactory reads it immediately.
        debugPrefs.edit()
            .putString(DEBUG_SECRET_KEY, token.trim())
            .commit()
    }

    private fun readExistingDebugSecret(context: Context): String? {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        return context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        ).getString(DEBUG_SECRET_KEY, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * Synchronously removes stale Firebase App Check token caches (and optionally debug secrets)
     * so tokens restored from another phone or old app version can never trigger HTTP 403.
     */
    private fun purgeStaleAppCheckStores(context: Context, clearDebugSecrets: Boolean) {
        runCatching {
            val persistenceKey = FirebaseApp.getInstance().persistenceKey
            context.getSharedPreferences("$TOKEN_STORE_PREFIX$persistenceKey", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.deleteSharedPreferences("$TOKEN_STORE_PREFIX$persistenceKey")
            }
            if (clearDebugSecrets) {
                context.getSharedPreferences("$DEBUG_STORE_PREFIX$persistenceKey", Context.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    context.deleteSharedPreferences("$DEBUG_STORE_PREFIX$persistenceKey")
                }
            }

            // Also scan shared_prefs dir for any lingering App Check store files from other persistence keys.
            val prefsDir = File(context.applicationInfo.dataDir, "shared_prefs")
            prefsDir.listFiles()?.forEach { file ->
                val prefName = file.name.removeSuffix(".xml")
                val isTokenStore = prefName.startsWith(TOKEN_STORE_PREFIX)
                val isDebugStore = clearDebugSecrets && prefName.startsWith(DEBUG_STORE_PREFIX)
                if (isTokenStore || isDebugStore) {
                    context.getSharedPreferences(prefName, Context.MODE_PRIVATE)
                        .edit()
                        .clear()
                        .commit()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        context.deleteSharedPreferences(prefName)
                    } else {
                        file.delete()
                    }
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Non-fatal warning while purging stale App Check stores: ${err.message}")
        }
        lastVerifiedExpireMillis = 0L
    }

    /**
     * Validates that Firebase returned a genuine 3-part App Check JWT (not Firebase SDK's
     * base64-encoded dummy error token {"error":"..."}) and that it has not expired.
     */
    internal fun isValidAppCheckJwt(token: String, expireTimeMillis: Long): Boolean {
        if (token.isBlank()) return false
        val parts = token.split('.')
        if (parts.size != 3 || parts.any { it.isBlank() }) return false
        val payloadJson = runCatching {
            val decoded = Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            String(decoded, Charsets.UTF_8)
        }.getOrNull() ?: return false
        if (payloadJson.contains("\"error\"") && !payloadJson.contains("\"exp\"")) return false
        return expireTimeMillis > System.currentTimeMillis() + 15_000L
    }

    internal fun configureInternal(
        context: Context,
        intent: Intent?,
        forceReinstall: Boolean = false
    ) {
        synchronized(installLock) {
            try {
                val appCtx = context.applicationContext
                appContext = appCtx

                AiRuntimeConfig.setOfflineFirst(loadSavedAiOfflineFirst(appCtx))

                if (FirebaseApp.getApps(appCtx).isEmpty()) {
                    FirebaseApp.initializeApp(appCtx)
                }

                val xplorPrefs = appCtx.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
                val currentDeviceSig = computeDeviceSignature(appCtx)
                val savedDeviceSig = xplorPrefs.getString(KEY_DEVICE_SIGNATURE, null)
                val savedVersionCode = xplorPrefs.getInt(KEY_APP_VERSION_CODE, -1)

                // Detect transfer/clone/backup-restore to a different phone:
                // purge all inherited App Check caches & debug flags immediately!
                if (savedDeviceSig != currentDeviceSig) {
                    Log.i(TAG, "New device detected; purging any restored App Check caches & debug flags.")
                    purgeStaleAppCheckStores(appCtx, clearDebugSecrets = true)
                    xplorPrefs.edit()
                        .remove(KEY_HAS_HARNESS_TOKEN)
                        .remove(KEY_MANUAL_DEBUG_TOKEN)
                        .putString(KEY_DEVICE_SIGNATURE, currentDeviceSig)
                        .putInt(KEY_APP_VERSION_CODE, BuildConfig.VERSION_CODE)
                        .commit()
                    activeProviderMode = AppCheckProviderMode.UNINITIALIZED
                    installedTokenSignature = null
                } else if (savedVersionCode != BuildConfig.VERSION_CODE) {
                    // App version updated on same phone: clear stale cached JWT so a fresh one is minted.
                    Log.i(TAG, "App update detected ($savedVersionCode -> ${BuildConfig.VERSION_CODE}); refreshing App Check token cache.")
                    purgeStaleAppCheckStores(appCtx, clearDebugSecrets = false)
                    xplorPrefs.edit()
                        .putInt(KEY_APP_VERSION_CODE, BuildConfig.VERSION_CODE)
                        .commit()
                }

                val intentDebugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().orEmpty()
                val manualDebugToken = xplorPrefs.getString(KEY_MANUAL_DEBUG_TOKEN, "")?.trim().orEmpty()
                val hasHarnessToken = xplorPrefs.getBoolean(KEY_HAS_HARNESS_TOKEN, false)
                val siteKey = getRecaptchaSiteKey(appCtx)

                val desiredMode: AppCheckProviderMode
                val desiredSig: String

                when {
                    // Tier 1: AI Studio harness debug token delivered via launch Intent extra
                    intentDebugToken.isNotBlank() -> {
                        desiredMode = AppCheckProviderMode.HARNESS_DEBUG
                        desiredSig = "harness:$intentDebugToken"
                    }

                    // Tier 2: User explicitly configured a Manual Debug Token in Settings
                    manualDebugToken.isNotBlank() -> {
                        desiredMode = AppCheckProviderMode.MANUAL_DEBUG
                        desiredSig = "manual:$manualDebugToken"
                    }

                    // Tier 3: Emulator warm restart from recents with persisted harness token
                    BuildConfig.DEBUG && hasHarnessToken && readExistingDebugSecret(appCtx) != null -> {
                        desiredMode = AppCheckProviderMode.HARNESS_DEBUG
                        desiredSig = "harness:${readExistingDebugSecret(appCtx).orEmpty()}"
                    }

                    // Tier 4 (UNIVERSAL DEFAULT for ANY real phone, ANY reinstall, & ANY app update):
                    siteKey.isNotBlank() -> {
                        desiredMode = AppCheckProviderMode.RECAPTCHA_AUTO
                        desiredSig = "recaptcha:$siteKey"
                    }

                    else -> {
                        desiredMode = AppCheckProviderMode.HARNESS_DEBUG
                        desiredSig = "debug:fallback"
                    }
                }

                val appCheck = FirebaseAppCheck.getInstance()

                // Strictly idempotent: do NOT reinstall the same provider factory on Activity
                // recreation or rotation, because reinstalling tears down RecaptchaClient mid-handshake!
                if (!forceReinstall && activeProviderMode == desiredMode && installedTokenSignature == desiredSig) {
                    appCheck.setTokenAutoRefreshEnabled(true)
                    return
                }

                when (desiredMode) {
                    AppCheckProviderMode.HARNESS_DEBUG -> {
                        if (intentDebugToken.isNotBlank()) {
                            writeDebugSecretSync(appCtx, intentDebugToken)
                            xplorPrefs.edit().putBoolean(KEY_HAS_HARNESS_TOKEN, true).commit()
                        }
                        appCheck.installAppCheckProviderFactory(
                            DebugAppCheckProviderFactory.getInstance(),
                            true
                        )
                        Log.d(TAG, "Installed DebugAppCheckProviderFactory (AI Studio harness).")
                    }

                    AppCheckProviderMode.MANUAL_DEBUG -> {
                        writeDebugSecretSync(appCtx, manualDebugToken)
                        appCheck.installAppCheckProviderFactory(
                            DebugAppCheckProviderFactory.getInstance(),
                            true
                        )
                        Log.d(TAG, "Installed DebugAppCheckProviderFactory (manual debug token).")
                    }

                    AppCheckProviderMode.RECAPTCHA_AUTO -> {
                        appCheck.installAppCheckProviderFactory(
                            RecaptchaAppCheckProviderFactory.getInstance(siteKey),
                            true
                        )
                        Log.d(TAG, "Installed RecaptchaAppCheckProviderFactory (universal auto-attestation).")
                    }

                    AppCheckProviderMode.UNINITIALIZED -> Unit
                }

                appCheck.setTokenAutoRefreshEnabled(true)
                activeProviderMode = desiredMode
                installedTokenSignature = desiredSig
                lastVerifiedExpireMillis = 0L

                _status.value = AppCheckVerificationStatus(
                    isChecking = false,
                    isValid = true,
                    providerMode = activeProviderMode,
                    headline = "Token App Check Siap",
                    detail = "Provider aktif: ${activeProviderMode.label}."
                )
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize Firebase App Check", e)
                _status.value = AppCheckVerificationStatus(
                    isChecking = false,
                    isValid = false,
                    providerMode = activeProviderMode,
                    headline = "Inisialisasi App Check Terkendala",
                    detail = e.localizedMessage ?: "AI Offline tetap aktif penuh di perangkat."
                )
            }
        }
    }

    /**
     * Fires once per app process right after startup so RecaptchaClient finishes its attestation
     * handshake in the background before the user triggers any Cloud Gemini feature.
     */
    fun warmupAsync(context: Context) {
        appContext = context.applicationContext
        if (warmupStarted) return
        warmupStarted = true
        warmupScope.launch {
            runCatching {
                ensureValidTokenBeforeAiCall(forceRefresh = false)
            }.onFailure { err ->
                Log.d(TAG, "Background App Check warmup skipped/deferred: ${err.message}")
            }
        }
    }

    private suspend fun fetchAndValidateJwt(forceRefresh: Boolean): Pair<String, Long> =
        withTimeout(15_000L) {
            val result = suspendCancellableCoroutine { cont ->
                FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh)
                    .addOnSuccessListener { tokenResult ->
                        if (cont.isActive) cont.resume(tokenResult.token to tokenResult.expireTimeMillis)
                    }
                    .addOnFailureListener { err ->
                        if (cont.isActive) cont.resumeWithException(err)
                    }
            }
            if (!isValidAppCheckJwt(result.first, result.second)) {
                throw IllegalStateException("Firebase App Check mengembalikan token sementara/tidak valid.")
            }
            result
        }

    private fun switchToRecaptchaAutoSync(ctx: Context): Boolean {
        val siteKey = getRecaptchaSiteKey(ctx)
        if (siteKey.isBlank()) return false
        synchronized(installLock) {
            purgeStaleAppCheckStores(ctx, clearDebugSecrets = true)
            ctx.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_MANUAL_DEBUG_TOKEN)
                .putBoolean(KEY_HAS_HARNESS_TOKEN, false)
                .commit()
            val appCheck = FirebaseAppCheck.getInstance()
            appCheck.installAppCheckProviderFactory(
                RecaptchaAppCheckProviderFactory.getInstance(siteKey),
                true
            )
            appCheck.setTokenAutoRefreshEnabled(true)
            activeProviderMode = AppCheckProviderMode.RECAPTCHA_AUTO
            installedTokenSignature = "recaptcha:$siteKey"
            lastVerifiedExpireMillis = 0L
        }
        return true
    }

    /**
     * Pre-flight guard before every Cloud Gemini call:
     * Ensures a genuine, unexpired 3-part App Check JWT is minted and ready.
     * Automatically purges stale token caches and heals back to RecaptchaAppCheckProviderFactory
     * if a stale debug/dummy token is detected.
     */
    suspend fun ensureValidTokenBeforeAiCall(forceRefresh: Boolean = false): Boolean {
        val ctx = appContext
        if (!forceRefresh && lastVerifiedExpireMillis > System.currentTimeMillis() + 60_000L) {
            return true
        }
        return tokenRefreshMutex.withLock {
            if (!forceRefresh && lastVerifiedExpireMillis > System.currentTimeMillis() + 60_000L) {
                return@withLock true
            }
            if (ctx != null && activeProviderMode == AppCheckProviderMode.UNINITIALIZED) {
                configureInternal(ctx, null)
            }
            // Attempt 1: mint/verify real JWT
            val firstAttempt = runCatching { fetchAndValidateJwt(forceRefresh) }
            if (firstAttempt.isSuccess) {
                val (_, expireMillis) = firstAttempt.getOrThrow()
                lastVerifiedExpireMillis = expireMillis
                updateValidStatus(expireMillis)
                return@withLock true
            }
            val firstErr = firstAttempt.exceptionOrNull()
            Log.w(TAG, "App Check pre-flight attempt 1 failed (${activeProviderMode.label}): ${firstErr?.message}")

            // Attempt 2: purge stale token cache (and switch to universal reCAPTCHA if stuck on debug)
            if (ctx != null) {
                if (activeProviderMode != AppCheckProviderMode.RECAPTCHA_AUTO) {
                    switchToRecaptchaAutoSync(ctx)
                } else {
                    purgeStaleAppCheckStores(ctx, clearDebugSecrets = false)
                }
            }
            delay(500L)

            val secondAttempt = runCatching { fetchAndValidateJwt(forceRefresh = true) }
            if (secondAttempt.isSuccess) {
                val (_, expireMillis) = secondAttempt.getOrThrow()
                lastVerifiedExpireMillis = expireMillis
                updateValidStatus(expireMillis)
                return@withLock true
            }
            Log.w(TAG, "App Check pre-flight attempt 2 failed: ${secondAttempt.exceptionOrNull()?.message}")
            false
        }
    }

    private fun updateValidStatus(expireMillis: Long) {
        val expireText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(expireMillis))
        _status.value = AppCheckVerificationStatus(
            isChecking = false,
            isValid = true,
            providerMode = activeProviderMode,
            headline = "Token App Check Valid & Aktif",
            detail = "Token App Check valid & aktif (${activeProviderMode.label}).",
            expireTimeLabel = expireText
        )
    }

    suspend fun saveManualDebugTokenAndVerify(context: Context, token: String): AppCheckVerificationStatus {
        val appCtx = context.applicationContext
        appContext = appCtx
        val clean = token.trim()
        val xplorPrefs = appCtx.getSharedPreferences(XPLOR_APPCHECK_PREFS, Context.MODE_PRIVATE)
        if (clean.isBlank()) {
            xplorPrefs.edit().remove(KEY_MANUAL_DEBUG_TOKEN).commit()
        } else {
            xplorPrefs.edit().putString(KEY_MANUAL_DEBUG_TOKEN, clean).commit()
        }
        purgeStaleAppCheckStores(appCtx, clearDebugSecrets = false)
        configureInternal(appCtx, null, forceReinstall = true)
        return verifyToken(appCtx, forceRefresh = true)
    }

    suspend fun resetToAutoRecaptchaAndVerify(context: Context): AppCheckVerificationStatus {
        val appCtx = context.applicationContext
        appContext = appCtx
        switchToRecaptchaAutoSync(appCtx)
        return verifyToken(appCtx, forceRefresh = true)
    }

    suspend fun verifyToken(context: Context, forceRefresh: Boolean = false): AppCheckVerificationStatus =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            appContext = appCtx
            _status.value = _status.value.copy(
                isChecking = true,
                headline = "Memverifikasi Token App Check...",
                detail = "Menghubungi Firebase App Check (${activeProviderMode.label})..."
            )

            try {
                val (_, expireMillis) = fetchAndValidateJwt(forceRefresh)
                lastVerifiedExpireMillis = expireMillis
                updateValidStatus(expireMillis)
                _status.value
            } catch (firstErr: Exception) {
                Log.w(TAG, "Primary App Check verify failed (${activeProviderMode.label}): ${firstErr.message}")

                // Auto-heal: clear stale caches and force universal reCAPTCHA Enterprise
                val siteKey = getRecaptchaSiteKey(appCtx)
                if (siteKey.isNotBlank()) {
                    try {
                        if (activeProviderMode != AppCheckProviderMode.RECAPTCHA_AUTO) {
                            switchToRecaptchaAutoSync(appCtx)
                        } else {
                            purgeStaleAppCheckStores(appCtx, clearDebugSecrets = false)
                        }
                        delay(450L)
                        val (_, expireMillis) = fetchAndValidateJwt(forceRefresh = true)
                        lastVerifiedExpireMillis = expireMillis
                        updateValidStatus(expireMillis)
                        return@withContext _status.value
                    } catch (secondErr: Exception) {
                        Log.w(TAG, "Auto-heal reCAPTCHA verify also failed: ${secondErr.message}")
                    }
                }

                val rawMsg = firstErr.message.orEmpty()
                val isOfflineErr = rawMsg.contains("Unable to resolve host", ignoreCase = true) ||
                    rawMsg.contains("network", ignoreCase = true) ||
                    rawMsg.contains("timeout", ignoreCase = true)
                val fail = AppCheckVerificationStatus(
                    isChecking = false,
                    isValid = false,
                    providerMode = activeProviderMode,
                    headline = if (isOfflineErr) {
                        "Perangkat Sedang Offline (AI Offline Aktif)"
                    } else {
                        "Verifikasi Cloud App Check Belum Aktif"
                    },
                    detail = if (isOfflineErr) {
                        "Tidak ada koneksi internet untuk verifikasi Cloud. Seluruh AI Offline tetap dapat dipakai penuh tanpa batas!"
                    } else {
                        "Pastikan tanggal & jam HP otomatis serta Google Play Services aktif. Provider ${activeProviderMode.label} (${firstErr.localizedMessage ?: "403"}). Mode AI Offline tetap aktif penuh."
                    }
                )
                _status.value = fail
                fail
            }
        }

    fun isAppCheckTokenError(error: Throwable?): Boolean {
        if (error == null) return false
        val combined = buildString {
            var cur: Throwable? = error
            var depth = 0
            while (cur != null && depth < 4) {
                append(cur.message.orEmpty()).append(' ')
                cur = cur.cause
                depth++
            }
        }.lowercase(Locale.ROOT)
        return combined.contains("app check") ||
            combined.contains("appcheck") ||
            combined.contains("firebase token") ||
            combined.contains("token is invalid") ||
            combined.contains("token invalid") ||
            combined.contains("attestation") ||
            Regex("\\b403\\b").containsMatchIn(combined)
    }

    fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase(Locale.ROOT)
            if (isAppCheckTokenError(e) || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    /**
     * Executes a Cloud Gemini call with:
     * 1. Pre-flight App Check JWT validation/warmup.
     * 2. Automatic 1-retry with forced token cache reset if the server rejects a stale token (403/invalid token).
     * 3. Split-timeout failover from primary (gemini-4-hydrogen, 25s) to fallback (gemini-3.5-flash-lite, 35s)
     *    strictly on transient availability failures (timeout, 429, 503, 504).
     */
    suspend fun <T> runCloudAiWithRecovery(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_AI_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_AI_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T
    ): T {
        ensureValidTokenBeforeAiCall(forceRefresh = false)

        suspend fun executePrimaryOnce(): T {
            return try {
                withTimeout(primaryTimeoutMs) { block(primary) }
            } catch (e: TimeoutCancellationException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isAppCheckTokenError(e)) {
                    Log.w(TAG, "Cloud AI rejected App Check token; forcing token cache purge & 1 retry...")
                    lastVerifiedExpireMillis = 0L
                    ensureValidTokenBeforeAiCall(forceRefresh = true)
                    withTimeout(primaryTimeoutMs) { block(primary) }
                } else {
                    throw e
                }
            }
        }

        try {
            return executePrimaryOnce()
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; failing over to flash-lite", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; failing over to flash-lite", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    AppCheckManager.configureInternal(context, intent)
}
