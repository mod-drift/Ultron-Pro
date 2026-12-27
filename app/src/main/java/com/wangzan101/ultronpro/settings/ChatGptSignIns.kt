package com.wangzan101.ultronpro.settings

import com.wangzan101.ultronpro.about.Diagnostics
import com.wangzan101.ultronpro.core.model.chatgpt.SignInException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The most recent login failed only provides diagnostic information such as: time, category of reason, server-side error code, and a short description (anxious). */
data class ChatGptSignInFailureRecord(val atMs: Long, val kind: String, val code: String?, val detail: String)

/** Which company is this time registered? When rebuilding front-end services and interfaces, it relies on it to avoid displaying other users' logins as ChatGPT. */
enum class SignInTarget { None, ChatGpt, Xai, OpenRouter }

/** The device code login shows the user code, the verification page, and when it expires. The device code itself is not here. */
data class DevicePrompt(val userCode: String, val openUrl: String, val expiresAtMs: Long = 0)

/**
 * Result of one account login (xAI, OpenRouter): success is the stored service provider ID; failure is the reason shown to the user.
 * Placed in [ChatGptSignIns] instead of the interface state: During login, the interface may be rebuilt, and the result depends on the interface that was present at that time.
 */
data class AccountOutcome(val target: SignInTarget, val providerId: String? = null, val failure: String? = null)

/**
 * Log in with your account (ChatGPT, xAI, OpenRouter) in the process section. Login requires the user to enter a password in an external browser and complete two-step verification. During this time, ULTRON-PRO runs in the background:
 * Running within the app's scope [scope] (interface reconstruction and backlog to background are continuous), and at startup, the process is supported by [keepAlive] (front-end service,
 * to avoid process freezing and local callbacks without anyone responding); If it can't get up, just remember one sentence: log in as usual. The front desk service watches [running], then stops automatically when it becomes a false one,
 * So success, failure, cancellation, and timeout will all stop. There is only one login at a time; [cancel] Give up (the "cancel" on the notification also goes here).
 */
class ChatGptSignIns(
    private val scope: CoroutineScope,
    private val keepAlive: () -> Unit = {},
    private val log: (String, Throwable) -> Unit = { _, _ -> },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private var job: Job? = null

    /** Most recent failure (see [recordFailure]); Only in memory. */
    @Volatile var lastFailure: ChatGptSignInFailureRecord? = null
        private set

    /** Other accounts (xAI, OpenRouter) failed their most recent login; This indicates that it has also been desensitized. */
    @Volatile var lastAccountFailure: ChatGptSignInFailureRecord? = null
        private set

    /** Which company is currently underway; Not [SignInTarget.None] at login. */
    @Volatile var target: SignInTarget = SignInTarget.None
        private set

    /** Text on front-end notifications; If empty, use those two sentences from ChatGPT. */
    @Volatile var noticeTitle: String? = null
        private set

    @Volatile var noticeBody: String? = null
        private set

    private val _device = MutableStateFlow<DevicePrompt?>(null)
    /** Device code login user code currently displayed; Clear it after logging in. After the interface is rebuilt, it continues to display with it. */
    val device: StateFlow<DevicePrompt?> = _device.asStateFlow()
    val devicePrompt: DevicePrompt? get() = _device.value

    fun showDevice(prompt: DevicePrompt) {
        _device.value = prompt
    }

    private val _outcome = MutableStateFlow<AccountOutcome?>(null)
    /** The result of the most recent account login, when displayed, the interface shows [consumeOutcome]. */
    val outcome: StateFlow<AccountOutcome?> = _outcome.asStateFlow()

    fun finishAccount(o: AccountOutcome) {
        _outcome.value = o
    }

    fun consumeOutcome(o: AccountOutcome) {
        _outcome.compareAndSet(o, null)
    }

    /** Start a login and run [block]; There was once a time when running but not open, returning to the false spot. */
    fun start(
        target: SignInTarget = SignInTarget.ChatGpt,
        noticeTitle: String? = null,
        noticeBody: String? = null,
        block: suspend CoroutineScope.() -> Unit,
    ): Boolean = synchronized(this) {
        if (_running.value) return false
        this.target = target
        this.noticeTitle = noticeTitle
        this.noticeBody = noticeBody
        _device.value = null
        _outcome.value = null
        _running.value = true
        runCatching(keepAlive).onFailure { log("sign-in keep-alive could not start", it) }
        // The app's scope has no exception handling: only leaked exceptions are recorded, preventing process crashes
        val j = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("sign-in ended with an unexpected error", e)
            }
        }
        job = j
        j.invokeOnCompletion {
            synchronized(this) {
                if (job === j) {
                    job = null
                    _running.value = false
                    this.target = SignInTarget.None
                    _device.value = null
                    this.noticeTitle = null
                    this.noticeBody = null
                }
            }
        }
        true
    }

    fun cancel() {
        synchronized(this) { job }?.cancel()
    }

    fun recordFailure(e: SignInException) {
        val detail = Diagnostics.sanitize(e.message.orEmpty()).take(MAX_DETAIL)
        lastFailure = ChatGptSignInFailureRecord(now(), e.reason.name, e.code, detail)
    }

    /** Subscription account login failed. Only note the category and error code, indicating another mask process. */
    fun recordAccountFailure(provider: String, reason: String, code: String?) {
        val detail = Diagnostics.sanitize(listOfNotNull(reason, code).joinToString(": ")).take(MAX_DETAIL)
        lastAccountFailure = ChatGptSignInFailureRecord(now(), provider, code, detail)
    }

    private companion object {
        const val MAX_DETAIL = 160
    }
}
