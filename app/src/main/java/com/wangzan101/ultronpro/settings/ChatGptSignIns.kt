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

/** For the latest login failure, only the diagnostic information is used: time, type of cause, server error code, and a short description (desensitized). */
data class ChatGptSignInFailureRecord(val atMs: Long, val kind: String, val code: String?, val detail: String)

/** This login is which. The front desk service and interface are rebuilt using it to avoid showing the login as ChatGPT. */
enum class SignInTarget { None, ChatGpt, Xai, OpenRouter }

/** The device code login shows the user code, verification page and when it will expire. The device code itself is not here. */
data class DevicePrompt(val userCode: String, val openUrl: String, val expiresAtMs: Long = 0)

/**
 * The result of an account login (xAI, OpenRouter): success is the saved service provider ID, failure is the reason shown to the user.
 * Put it in [ChatGptSignIns] instead of the interface status: the interface may be rebuilt during login, and the result will be handed over to the interface you are in at that time.
 */
data class AccountOutcome(val target: SignInTarget, val providerId: String? = null, val failure: String? = null)

/**
 * Use the account to log in (ChatGPT, xAI, OpenRouter) in the process. Login requires the user to enter their password in an external browser and pass two-step verification. During this period, ULTRON-PRO is in the background:
 * Run in the scope [scope] of the App (the interface is rebuilt and retreated to the background continuously), and [keepAlive] is called at the beginning to support the process (foreground service,
 * To prevent the process from being frozen and no one to answer the local callback); if it cannot get up, just remember one sentence and log in as usual. The front desk service looks at [running], and when it returns to false, it stops itself.
 * So success, failure, cancellation, overtime, and so, only once at the same time, [cancel] gives up (the "cancellation" on the notification also goes here).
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

    /** The latest failure (see [recordFailure]); only in memory. */
    @Volatile var lastFailure: ChatGptSignInFailureRecord? = null
        private set

    /** The latest login failure for other accounts (xAI, OpenRouter) indicates that the account has also been desensitized. */
    @Volatile var lastAccountFailure: ChatGptSignInFailureRecord? = null
        private set

    /** Which company is in progress; not [SignInTarget.None] when logging in. */
    @Volatile var target: SignInTarget = SignInTarget.None
        private set

    /** The text on the front desk notification; if empty, use the two sentences from ChatGPT. */
    @Volatile var noticeTitle: String? = null
        private set

    @Volatile var noticeBody: String? = null
        private set

    private val _device = MutableStateFlow<DevicePrompt?>(null)
    /** Device code login is displaying the user code; it will be cleared after the login is completed. It continues to display after the interface is rebuilt. */
    val device: StateFlow<DevicePrompt?> = _device.asStateFlow()
    val devicePrompt: DevicePrompt? get() = _device.value

    fun showDevice(prompt: DevicePrompt) {
        _device.value = prompt
    }

    private val _outcome = MutableStateFlow<AccountOutcome?>(null)
    /** The result of the latest account login, after the interface is displayed [consumeOutcome]. */
    val outcome: StateFlow<AccountOutcome?> = _outcome.asStateFlow()

    fun finishAccount(o: AccountOutcome) {
        _outcome.value = o
    }

    fun consumeOutcome(o: AccountOutcome) {
        _outcome.compareAndSet(o, null)
    }

    /** To start a login, run [block]; if it is not opened once during running, return false. */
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
        // There is no exception handling in the App scope: only the leaked exceptions are recorded to prevent the process from crashing.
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

    /** Failed to log in to the subscription account. Just write down the category and error code, and then go through the desensitization again. */
    fun recordAccountFailure(provider: String, reason: String, code: String?) {
        val detail = Diagnostics.sanitize(listOfNotNull(reason, code).joinToString(": ")).take(MAX_DETAIL)
        lastAccountFailure = ChatGptSignInFailureRecord(now(), provider, code, detail)
    }

    private companion object {
        const val MAX_DETAIL = 160
    }
}
