package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.ChatModel

/** Determine the actual service providers and models used (lightweight models, no main models); [providerName] Only tell the interface which company it is. */
data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/**
 * Which type of backend model request is used? How long a reply is varies greatly: judging or summarizing topics is answered with a few short marks; Segments, days, weeks, and months summarize as follows
 * A dozen or so sentences, each over a hundred words ([long]). When building the model, the recovery limit is set accordingly; no single limit can control everything.
 */
enum class ProactiveCall(val long: Boolean) {
    Triage(false), Learn(false), Notes(true), Day(true), Span(true),
}

/** The built model and its service provider/model: both come from the same read configuration, and before sending the request, check for consent on this [target]. */
class TargetedModel(val target: TriageTarget, val model: ChatModel)

/**
 * This time, which model is sent to: when the read notification is open, it's the model selected on the model page (no need to ask separately). Record requests when sending them and check them when you return,
 * I changed the model or turned off the switch midway, but this time I didn't need it.
 */
data class TriageConsent(val providerId: String, val model: String) {
    /** If you have a model to use, count it; It does not count when there is no model. */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** Note whether the model is exactly for this brand (if you can't connect, note who can't connect; if you replace it, try again immediately). */
    fun isFor(target: TriageTarget?): Boolean = target != null && target.providerId == providerId && target.model == model

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)
    }
}

/** Can the backend model requests (judgments and inductions) be sent now? */
enum class TriageGate {
    Off,
    /** It's on, but it doesn't come with a model. */
    NoModel,
    /** Running, but haven't agreed yet (opened before modeling, confirmed on the page after setup). */
    NeedsConsent,
    Ready;

    companion object {
        fun of(on: Boolean, consent: TriageConsent?, target: TriageTarget?): TriageGate = when {
            !on -> Off
            target == null -> NoModel
            consent?.covers(target) != true -> NeedsConsent
            else -> Ready
        }
    }
}
