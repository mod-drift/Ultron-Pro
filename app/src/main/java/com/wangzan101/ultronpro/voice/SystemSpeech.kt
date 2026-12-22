package com.wangzan101.ultronpro.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.wangzan101.ultronpro.core.device.SystemSkin
import com.wangzan101.ultronpro.core.device.VendorFamily
import com.wangzan101.ultronpro.device.DeviceProfiles
import com.wangzan101.ultronpro.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** A service that is registered on the phone is available on [SystemSpeech.services]. [component] is short-written by the "Paper name / class." */
data class RecognizerService(val component: String, val open: Boolean, val permission: String?)

/** The mobile phone comes with identification: ability detection, how to classify error codes, and the language used for identification. */
object SystemSpeech {
    /**
     * Starting from Android 11, query RecognitionService must be declared in the manifest, otherwise it will never be available.
     * [silent] is a sign that the service has been tried before and the service is not responding (see [SpeechSettings.systemSilent]): the system can only tell whether it is present or not, and you will not know until you try it.
     */
    fun capability(context: Context, silent: Boolean = false): SystemCapability {
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        // The recognition service registered by ULTRON-PRO is only a placeholder for the default digital assistant (see assist/UltronProRecognitionService) and does not count.
        val online = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false) && services(context).isNotEmpty()
        return SystemCapability(available = online || onDevice, onDevice = onDevice, responsive = !silent)
    }

    /**
     * The error code for identifying the service is the failure; null means "this part is not spoken" (no match, no opening), reopens on time, unseals the results already given.
     * Codes outside the list (server errors, language not supported, codes customized by each company, etc.) will be handled as service problems.
     * These errors were reported after the service had been registered and had begun to identify them, and cannot be said to mean that the phone was not self-identified:
     * That is the conclusion of the capability test ([capability]). The settings page will display available at the same time, and the two sides do not match (#795).
     */
    fun failureOf(code: Int): SpeechFailure? = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS -> SpeechFailure.Busy
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, ERROR_SERVER_DISCONNECTED -> SpeechFailure.Network
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechFailure.NoPermission
        SpeechRecognizer.ERROR_AUDIO -> SpeechFailure.AudioError
        SpeechRecognizer.ERROR_CLIENT -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
        else -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
    }

    /**
     * When the local identification reports this code and nothing is heard, should you change the network identification and try again: If there is an error in the service itself (the local model is not ready,
     * Do not recognize this request, etc.); even if the network, busy, permissions, microphone and other services are changed, they will not be changed. If you do not hear the words, they will be reopened as usual.
     */
    fun onDeviceFallsBack(code: Int): Boolean = failureOf(code) is SpeechFailure.Unavailable

    /** What to do after an error code arrives: Restart, press the end you heard, report failure. */
    sealed interface Outcome {
        data object Retry : Outcome
        /** The current entry cannot be used, try the next recognition service of this session instead. */
        data object NextService : Outcome
        data object Finish : Outcome
        data class Fail(val why: SpeechFailure) : Outcome
    }

    /**
     * [holding] is still holding on to it, and [heard] is hearing words. Words heard are not lost: when you let go or you hit it, you press the end of the line.
     * The service that was released was reported to stopListening after ERROR_CLIENT, and that was not the microphone that was broken when nothing was heard.
     */
    fun afterError(code: Int, holding: Boolean, heard: Boolean, canTryNext: Boolean = false): Outcome {
        val failure = failureOf(code)
        return when {
            failure == null && holding -> Outcome.Retry
            failure == null || heard -> Outcome.Finish
            !holding && code == SpeechRecognizer.ERROR_CLIENT -> Outcome.Finish
            code == SpeechRecognizer.ERROR_CLIENT && canTryNext -> Outcome.NextService
            else -> Outcome.Fail(failure)
        }
    }

    /**
     * What to do if the recognition service in [SystemSpeechSession.NO_RESPONSE_MS] does not give a callback after starting to listen.
     * [answered] This recognizer has replied before (it means that the service is good, but this section is stuck): press the end of what has been heard, if you don’t hear anything, you just didn’t hear it clearly.
     * I never heard back because the recognition service of this phone ignores the request of the third-party app. No words will come out if I wait no longer, and [SpeechEngineSpec.Why.SystemNoResponse] is reported.
     */
    fun afterSilence(answered: Boolean): Outcome =
        if (answered) Outcome.Finish else Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse))

    /**
     * How to close when there is still no final result after releasing [SystemSpeechSession.FINAL_WAIT_MS].
     * Same as [afterSilence]: if you reply, you will end with what you have heard. If you never reply, you will not respond.
     * If you don't answer, you can't do nothing, otherwise the suspension capsule will stop at the words "transtext..."
     */
    fun afterReleaseWait(answered: Boolean): Outcome = afterSilence(answered)

    /**
     * The recognition service registered on the mobile phone (component that declares RecognitionService). [RecognizerService.open] means it is open to other apps (exported);
     * [RecognizerService.permission] is the permission to bind it. Used for diagnostic information and [attempts].
     */
    fun services(context: Context): List<RecognizerService> = runCatching {
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            // ULTRON-PRO owns the default digital assistant in position, not recognized
            .filter { it.serviceInfo.packageName != context.packageName }
            .map { r ->
                val s = r.serviceInfo
                RecognizerService(ComponentName(s.packageName, s.name).flattenToShortString(), s.exported, s.permission)
            }
    }.getOrDefault(emptyList())

    /**
     * The default recognition service for the system is not ULTRON-PRO per se: when users set ULTRON-PRO as the default digital assistant, Andre usually replaces the default recognition service with the assistant registered (in place).
     * At this time, it cannot be handed over to the system default, see skipDefault in [attempts].
     */
    fun defaultIsSelf(context: Context): Boolean = runCatching {
        Settings.Secure.getString(context.contentResolver, "voice_recognition_service")
            ?.let(ComponentName::unflattenFromString)?.packageName == context.packageName
    }.getOrDefault(false)

    /** [attempts] Connect this mobile phone: registered identification service (excluding ULTRON-PRO itself), whether the default is ULTRON-PRO. */
    fun attempts(context: Context, remembered: String?, compatibility: Boolean = false): List<String?> =
        attempts(services(context), remembered, compatibility, skipDefault = defaultIsSelf(context))

    /**
     * The identification services that are tried one after another in one session, null is the system default one (not named, selected by the system).
     * Those who have tried calling by name before and responded ([remembered], still on the phone) will be ranked first; when the default callback is not provided, then call by name and try the rest, and those open to other apps will be tried first.
     * In compatibility mode, even if only one service is registered, the named candidates are still reserved: registering a service does not mean that the system has selected the default one.
     * Other devices maintain the original candidate rules; try at most [MAX_ATTEMPTS] to avoid waiting for the person pressing.
     * [skipDefault]: The system default is ULTRON-PRO itself (see [defaultIsSelf]). Instead of trying the default one, try the other registered ones by name (try only one).
     */
    fun attempts(
        services: List<RecognizerService>, remembered: String?, compatibility: Boolean = false, skipDefault: Boolean = false,
    ): List<String?> {
        val known = remembered?.takeIf { r -> services.any { it.component == r } }
        val others = if (services.size < 2 && !compatibility && !skipDefault) emptyList() else
            services.filter { it.component != known }.sortedBy { !it.open }.map { it.component }
        val default = if (skipDefault) emptyList() else listOf(null)
        return (listOfNotNull(known) + default + others).take(MAX_ATTEMPTS)
    }

    /**
     * Only enable identification service compatibility paths for verified systems (HyperOS starting from Android 14), and do not whitelist based on individual models.
     * Both the manufacturer and the system skin are taken from the equipment file ([DeviceProfiles]), without reading or modifying the system ' s default recognition settings; other equipment remains in its original mode of call.
     * The skin needs to read the system properties, and is only selected when the manufacturer family matches.
     */
    fun serviceCompatibility(
        sdk: Int = Build.VERSION.SDK_INT,
        family: VendorFamily = DeviceProfiles.family,
        skin: () -> SystemSkin? = { DeviceProfiles.current.skin },
    ): Boolean = sdk >= 34 && family == VendorFamily.Xiaomi && skin() == SystemSkin.HyperOS

    /** A maximum of several identification services (including the default ones) can be tried in one session. */
    const val MAX_ATTEMPTS = 3

    /** Local recognition says that this language cannot be used (no language pack installed, etc.): switch to network recognition and try again. */
    internal fun languageMissing(code: Int) = code == ERROR_LANGUAGE_NOT_SUPPORTED || code == ERROR_LANGUAGE_UNAVAILABLE

    /** The recognition language corresponding to the App language (BCP-47); use the system language when following the system. When the selected language is the same as the system language (except Chinese), the system region will be used. */
    fun speechTag(language: AppLanguage, system: Locale = Locale.getDefault()): String = when {
        language == AppLanguage.System -> languageRegion(system)
        //Chinese selects Simplified and Traditional regions to determine the region, which does not follow the system
        language.language == "zh" -> language.speechTag!!
        // The system is also the area where the system is used at times (English, Mexican Spanish...), otherwise the most common language.
        // The default language for the post-linguistic process in App is it, not the area (en): there is no area to follow at this time, only en recognition service is not recognized
        AppLanguage.modernCode(system.language) == language.language && system.country.isNotEmpty() -> languageRegion(system)
        else -> language.speechTag!!
    }

    /**
     * Only the language-areas: the system language often carries a sub-label (zh-Hans-CN), and the identification service generally only uses the zh-CN type of writing
     * One more paragraph may be regarded as an unsupported language. Extensions and variants are also removed.
     */
    private fun languageRegion(locale: Locale): String =
        Locale.Builder().setLanguage(locale.language).setRegion(locale.country).build().toLanguageTag()

    /**
     * The language that the machine recognizes is installed ([installed], from checkRecognitionSupport), which is the same language and the same region as [tag]; if not, it is null.
     * The scripts are different: the Pixel machine identifies Taiwan as zh-Hant-TW and cmn-Hant-TW, sending zh-TW, which is erroneously reported by "not installed".
     * When comparing, do not look at the text subtags, cmn (Mandarin) is treated as zh; [tag] without region, the same language will be counted. Use [tag] if it is installed.
     */
    fun installedTag(tag: String, installed: List<String>): String? {
        if (tag in installed) return tag
        val (language, region) = languageAndRegion(tag)
        return installed.firstOrNull { languageAndRegion(it) == language to region }
            ?: installed.firstOrNull { region.isEmpty() && languageAndRegion(it).first == language }
    }

    private fun languageAndRegion(tag: String): Pair<String, String> {
        val locale = Locale.forLanguageTag(tag)
        val language = AppLanguage.modernCode(locale.language)
        return (if (language == "cmn") "zh" else language) to locale.country
    }

    /** ISO-639-1 language code required by the transliteration interface. */
    fun isoCode(tag: String): String = Locale.forLanguageTag(tag).language

    // Anzor 12-based error codes; write numbers, and no low-ends will be affected
    private const val ERROR_TOO_MANY_REQUESTS = 10
    private const val ERROR_SERVER_DISCONNECTED = 11
    private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    private const val ERROR_LANGUAGE_UNAVAILABLE = 13
}

/**
 * A session recognized by the phone itself. [SpeechRecognizer] can only be created and adjusted in the main thread, so all operations on it here are cast to the main thread.
 * The identification service ends in one of its own (out of the end result or "not heard") and is immediately reopened, and the sections are grouped together by [Segments];
 * StopListening after releasing, wait at most [FINAL_WAIT_MS] to get the final result, if not, use the last intermediate result.
 * Every time after startListening, there is no callback for the service in [NO_RESPONSE_MS]: the hand is still pressed and there is an untried service in [attempts], so change to the next one to listen;
 * I have tried pressing [SystemSpeech.afterSilence] to end. Call [onNoResponse] when the call has never been answered, call [onAnswered] once when the call has been answered and bring the service of the reply
 * (null is the system default): Set the number of consecutive unresponsiveness according to this number, and only record it after enough. Also remember the one who was called to try.
 * When the local machine identification reports that this language cannot be used, first ask what languages it has installed: there are the same language, but the writing method is different (see [SystemSpeech.installedTag])
 * Just change the writing method and use local recognition. If not, change to network recognition.
 */
class SystemSpeechSession(
    context: Context,
    private val onDevice: Boolean,
    private val languageTag: String,
    private val onNoResponse: () -> Unit = {},
    private val onAnswered: (String?) -> Unit = {},
    /** Try the recognition services in sequence, see [SystemSpeech.attempts]; null is the system default. */
    private val attempts: List<String?> = listOf(null),
    /** Off by default: only enabled by the portal for devices that have been confirmed to be compatible. */
    private val compatibility: Boolean = false,
    /**
     * When the recognition service says it has no permission, ask: Does the service you are using this time not have the permission to record? What is given is the package name of the service named this time (if not named, the name is null),
     * Whether the local identification is used; return it only after making sure it lacks permission (see [SpeechServiceMic.missing]), otherwise it is null.
     */
    private val serviceWithoutMic: (String?, Boolean) -> SpeechServiceTarget? = { _, _ -> null },
) : SpeechSession {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val out = SessionEvents()
    private val segments = Segments()
    override val events: Flow<SpeechEvent> = out.flow
    override val live = true

    //The following are only read and written in the main thread
    private var recognizer: SpeechRecognizer? = null
    private var serviceLease: SpeechServiceLease? = null
    private var bindingPending = false
    /** The old connection callback is invalidated when changing the recognizer or ending. */
    private var generation = 0L
    private var usingOnDevice = false
    /** The language sent to the recognition service this time; when the local recognition device is installed with another writing method, change it to that one, see [retag]. */
    private var tag = languageTag
    /** This session has already asked which languages are installed for local recognition; only ask once. */
    private var retagged = false
    /** Waiting for the machine to identify which languages are installed. */
    private var asking = false
    /** Which number in [attempts] is being tried. */
    private var attempt = 0
    private var holding = true
    private val restarts = Restarts()
    private var restartPending = false
    /** The current recognizer has not responded (determines the ending method); the error will not be recorded as the priority service next time. */
    private var answered = false
    /** The current recognizer has already reported [onAnswered]; each recognizer only reports once, and remembers it again after switching, so as to avoid writing settings for each volume callback. */
    private var reported = false
    /** This session has already been demerited once for not responding. The waiting and silent timing after release may occur one after another and cannot be recorded twice. */
    private var notedSilent = false
    // Untie [FINAL_WAIT_MS] and wait. Press the end of the conversation; no one will ever end, and can't stop at "Turn..."
    private val timeout = Runnable { concludeRelease() }
    private val silence = Runnable {
        if (done()) return@Runnable
        if (!answered && holding && attempt + 1 < attempts.size) {
            // No return call for this service: I'm still holding my hand. I'll take the next one
            attempt++
            open(preferOnDevice = false)
            return@Runnable
        }
        concludeSilence()
    }

    /** Additional bindings must also have a waiting limit. Cancellation/release cannot leave sessions waiting for connections. */
    private val bindingTimeout = Runnable {
        if (!bindingPending || done()) return@Runnable
        bindingPending = false
        if (holding && attempt + 1 < attempts.size) {
            attempt++
            open(preferOnDevice = false)
        } else concludeSilence()
    }

    /** Silence to the end, and not changing to the next service: end according to whether there is a reply. Not responding to the same session is only recorded once. */
    private fun concludeSilence() {
        if (done()) return
        when (val o = SystemSpeech.afterSilence(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }
    // Ask the machine which languages it has, no answer: no more waiting, no more network recognition
    private val askTimeout = Runnable {
        if (!asking || done()) return@Runnable
        asking = false
        toOnline()
    }
    private val restart = Runnable {
        restartPending = false
        if (done()) return@Runnable
        if (holding) listen() else concludeRelease()
    }

    /** If the waiting time after releasing is reached, or if the finger is found to have left when reopening, the session must be ended. */
    private fun concludeRelease() {
        if (done()) return
        when (val o = SystemSpeech.afterReleaseWait(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }

    private fun noteSilent() {
        if (notedSilent) return
        notedSilent = true
        onNoResponse()
    }

    override fun release() = onMain {
        if (!holding || done()) return@onMain
        holding = false
        if (bindingPending) {
            // Not yet, but not yet: no more taps after they're released.
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        if (restartPending) {
            // The previous paragraph has ended and has not been restarted yet: If you are not listening, just press the ending you have heard.
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        try {
            // Asking which languages were not heard when the machine identified; stop after rehearing. See [afterSwitch]
            if (!asking) recognizer?.stopListening()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        } finally {
            // The synchronization callback in stopListening may have ended the session, or may have removed the wait; if it is not over, it must be queued again
            if (!done()) main.postDelayed(timeout, FINAL_WAIT_MS)
        }
    }

    override fun cancel() {
        //Close the event exit first (any thread takes effect immediately), and then the main thread cleans up the recognizer
        if (!out.cancel()) return
        onMain {
            try { recognizer?.cancel() } catch (_: RuntimeException) {
                // The failure of the cancellation must also release the additional binding.
            } finally { teardown() }
        }
    }

    private fun done() = out.finished || out.cancelled

    private fun open(preferOnDevice: Boolean) {
        if (done()) return
        teardown()
        answered = false
        reported = false
        val thisGeneration = generation
        val local = if (preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
        } else null
        usingOnDevice = local != null
        if (local != null) {
            startRecognizer(local)
            return
        }
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)
        fun begin() {
            if (done() || generation != thisGeneration) return
            val rec = runCatching { SpeechRecognizer.createSpeechRecognizer(context, named) }.getOrNull()
            if (rec == null) handleError(SpeechRecognizer.ERROR_CLIENT) else startRecognizer(rec)
        }
        // The default entrance is bound by the system as it is. The public service that allows compatible path calls, with the available front desk capability of the caller during this voice session;
        // . You do not listen until you have a connection, without changing the default service, without granting permission to the user, and at the end of the period, you are untied by teardown.
        val lease = if (compatibility && named != null) SpeechServiceLease.forService(context, named,
            onReady = {
                if (generation == thisGeneration && !done() && bindingPending) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    begin()
                }
            },
            onUnavailable = {
                if (generation == thisGeneration && !done()) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    handleError(SpeechRecognizer.ERROR_CLIENT)
                }
            },
        ) else null
        if (lease != null) {
            serviceLease = lease
            bindingPending = true
            main.postDelayed(bindingTimeout, NO_RESPONSE_MS)
            if (lease.start() || done() || generation != thisGeneration) return
            serviceLease = null
            bindingPending = false
            main.removeCallbacks(bindingTimeout)
            lease.close()
        }
        begin()
    }

    private fun startRecognizer(rec: SpeechRecognizer) {
        recognizer = rec
        try {
            rec.setRecognitionListener(listenerFor(rec))
            listen()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /** If the initialization fails, you can change the entry in the compatibility mode; the words that have been heard and the ending after releasing are given priority and will never be re-recorded. */
    private fun handleError(error: Int) {
        if (done()) return
        if (usingOnDevice && SystemSpeech.languageMissing(error) && segments.full().isEmpty()) {
            heard(remember = false)
            if (!retag()) toOnline()
            return
        }
        if (usingOnDevice && holding && segments.full().isEmpty() && SystemSpeech.onDeviceFallsBack(error)) {
            android.util.Log.i(TAG, "on-device recognition failed with code $error; trying online recognition")
            heard(remember = false)
            toOnline()
            return
        }
        val outcome = SystemSpeech.afterError(error, holding, heard = segments.full().isNotEmpty(),
            canTryNext = compatibility && attempt + 1 < attempts.size)
        if (outcome == SystemSpeech.Outcome.NextService) {
            attempt++
            open(preferOnDevice = false)
            return
        }
        // Only error callbacks cannot prove that the service is available, and the component cannot be recorded as the priority service next time.
        heard(remember = SystemSpeech.failureOf(error) == null)
        when (outcome) {
            SystemSpeech.Outcome.Retry -> emptySegment()
            SystemSpeech.Outcome.Finish -> finish(SpeechEvent.Final(segments.full()))
            is SystemSpeech.Outcome.Fail -> finish(SpeechEvent.Failed(explained(outcome.why)))
            SystemSpeech.Outcome.NextService -> Unit
        }
    }

    /**
     * The recognition service says it has no permission: The recording permission of ULTRON-PRO was checked before opening the session, so it is probably because the recognition service itself did not give it. If you find out, tell the truth that it is it.
     * If it cannot be found, the original statement will be used. Before packing the identifier, ask: Which entrance is used this time? Only then will you know.
     */
    private fun explained(why: SpeechFailure): SpeechFailure {
        if (why != SpeechFailure.NoPermission) return why
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)?.packageName
        return serviceWithoutMic(named, usingOnDevice)?.let { SpeechFailure.ServiceNoPermission(it) } ?: why
    }

    private fun request(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // On the Internet, please contact the service to avoid the possibility of online identification if the mobile phone has a functional capability
            if (!usingOnDevice && onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    private fun listen() {
        val intent = request()
        main.removeCallbacks(silence)
        main.postDelayed(silence, NO_RESPONSE_MS)
        try {
            recognizer?.startListening(intent)
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /**
     * The local machine recognition reports that this language cannot be used: ask it what languages ​​are installed (from Android 13). If there is the same language but different writing methods, change the writing method and listen again.
     * If false is returned, the question cannot be asked (the system is too old, the question has been asked in this session, and the call failed), and the caller will change the network identification.
     */
    private fun retag(): Boolean {
        val rec = recognizer ?: return false
        if (retagged || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        retagged = true
        val callback = object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) = answer(support.installedOnDeviceLanguages)
            override fun onError(error: Int) = answer(emptyList())

            private fun answer(installed: List<String>) {
                if (!asking || recognizer !== rec || done()) return
                asking = false
                main.removeCallbacks(askTimeout)
                val other = SystemSpeech.installedTag(tag, installed)
                if (other == null || other == tag) {
                    toOnline()
                    return
                }
                tag = other
                listen()
                afterSwitch()
            }
        }
        asking = runCatching { rec.checkRecognitionSupport(request(), context.mainExecutor, callback) }.isSuccess
        if (asking) main.postDelayed(askTimeout, NO_RESPONSE_MS)
        return asking
    }

    /** This language cannot be used for local recognition: change to network recognition, and the language will be sent according to the original writing method. */
    private fun toOnline() {
        tag = languageTag
        open(preferOnDevice = false)
        afterSwitch()
    }

    /** After changing the recognizer or the language writing method and listening again: if you have already loosened it, just finish it and wait for the upper limit to be recalculated. */
    private fun afterSwitch() {
        if (holding || done()) return
        recognizer?.stopListening()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, FINAL_WAIT_MS)
    }

    private fun finish(e: SpeechEvent) {
        main.removeCallbacks(timeout)
        out.finish(e)
        teardown()
    }

    /** This section is empty when pressed: Press [Restarts] to decide how long it will take to restart, or not to restart again, and press the ending you have heard. Restarting is always done in the main thread and is not started directly in the callback. */
    private fun emptySegment() {
        when (val d = restarts.onEmpty(android.os.SystemClock.elapsedRealtime())) {
            Restarts.Decision.GiveUp -> finish(SpeechEvent.Final(segments.full()))
            is Restarts.Decision.Restart -> {
                restartPending = true
                main.postDelayed(restart, d.delayMs)
            }
        }
    }

    /** The service replied: This period is not considered unresponsive. */
    private fun heard(remember: Boolean = true) {
        answered = true
        main.removeCallbacks(silence)
        if (remember && !reported) {
            reported = true
            onAnswered(if (usingOnDevice) null else attempts.getOrNull(attempt))
        }
    }

    private fun teardown() {
        generation++
        bindingPending = false
        main.removeCallbacks(bindingTimeout)
        main.removeCallbacks(timeout)
        main.removeCallbacks(silence)
        main.removeCallbacks(restart)
        main.removeCallbacks(askTimeout)
        asking = false
        restartPending = false
        val rec = recognizer
        recognizer = null
        // Take it off and then the destroy:destroy may synchronize the back-to-back onError, and then no more engines can be replaced, or the nesting nest will be reopened in the failed process
        usingOnDevice = false
        rec?.let { runCatching { it.destroy() } }
        val lease = serviceLease
        serviceLease = null
        lease?.close()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun firstText(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private fun listenerFor(rec: SpeechRecognizer) = object : RecognitionListener {
        // A default entry may return two client errors in a row; the old callback after switching cannot end or pollute the new recognizer.
        private fun current() = recognizer === rec && !done()
        override fun onReadyForSpeech(params: Bundle?) { if (current()) heard() }
        override fun onBeginningOfSpeech() { if (current()) heard() }
        override fun onBufferReceived(buffer: ByteArray?) { if (current()) heard() }
        override fun onEndOfSpeech() { if (current()) heard() }
        override fun onEvent(eventType: Int, params: Bundle?) { if (current()) heard() }

        override fun onRmsChanged(rmsdB: Float) {
            if (!current()) return
            heard()
            // The recognition service gives a broadly--2.10K2KT, presses 0.1
            out.send(SpeechEvent.Level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(partialResults)
            if (text.isBlank()) return
            restarts.onSpeech()
            out.send(Segments.split(segments.partial(text)))
        }

        override fun onResults(results: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(results)
            segments.segmentDone(text)
            if (holding) {
                // The identification service felt that it was finished, but it was still pressing: follow up on the next one
                if (text.isBlank()) {
                    emptySegment()
                } else {
                    restarts.onSpeech()
                    out.send(Segments.split(segments.full()))
                    restartPending = true
                    main.post(restart)
                }
            } else {
                finish(SpeechEvent.Final(segments.full()))
            }
        }

        override fun onError(error: Int) {
            if (!current()) return
            handleError(error)
        }
    }

    // After all properties: onMain is performed on-site on the main thread, and the timers and so on are all initialised at this time
    init {
        // Default first line (not remembering the name call test), or default ULTRON-PRO itself, if not in the candidate, first identify with this machine
        onMain { open(onDevice && (attempts.firstOrNull() == null || null !in attempts)) }
    }

    companion object {
        private const val TAG = "UltronProSystemSpeech"

        /** The upper limit of waiting for the final result after releasing. */
        const val FINAL_WAIT_MS = 2_000L

        /**
         * After starting to listen, wait for the upper limit of the first callback of the recognition service (usually onReadyForSpeech, which normally occurs within a few hundred milliseconds).
         * Set aside time to identify the cold start of the service process; if it exceeds this period, it will be regarded as unresponsive.
         */
        const val NO_RESPONSE_MS = 3_000L
    }
}
