package com.wangzan101.ultronpro.core.proactive

import com.wangzan101.ultronpro.core.model.ChatModel

/** Determine the actual service provider and model used (lightweight model, no main model); [providerName] only tells the interface which one it is. */
data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/**
 * What kind of model request is there in the background. There is a huge difference in the length of the reply: judging and summarizing the topic will reply with a few short tags; summarizing by segment, day, week, and month will reply
 * More than a dozen sentences, each with hundreds of words ([long]). Set the upper limit of recovery accordingly when building the model. You cannot have one upper limit for everything.
 */
enum class ProactiveCall(val long: Boolean) {
    Triage(false), Learn(false), Notes(true), Day(true), Span(true),
}

/** The built model and the service provider and model it uses: both come from the same read configuration. Check and agree with this [target] before sending a request. */
class TargetedModel(val target: TriageTarget, val model: ChatModel)

/**
 * Which model is sent to which company this time: when the read notification is on, it will be the one selected on the model page (no additional questions). Make a note of the request when you send it out, and check it when you come back.
 * If you change the model or turn off the switch midway, the results this time will not be used.
 */
data class TriageConsent(val providerId: String, val model: String) {
    /** Counts if the model is available; does not count if there is no model. */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** Make a note of whether the model belongs to the same company (if the connection fails, note who cannot connect, and try again immediately if it is changed). */
    fun isFor(target: TriageTarget?): Boolean = target != null && target.providerId == providerId && target.model == model

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)
    }
}

/** Whether background model requests (judgment and induction) can be sent now. */
enum class TriageGate {
    Off,
    /** On, but no model configured. */
    NoModel,
    /** It is turned on, but it has not been agreed yet (it is turned on when the model is not configured, and confirmed on the page after it is configured). */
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
