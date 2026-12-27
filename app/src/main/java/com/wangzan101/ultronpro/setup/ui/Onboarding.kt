package com.wangzan101.ultronpro.setup.ui

import android.content.Context
import com.wangzan101.ultronpro.settings.ui.models.edit

/** Three steps for the first time. */
enum class OnboardingStep { Welcome, Model, Phone }

/**
 * What steps do you take when opening for the first time (pure functions, easy to test). Just like with the phone's guidance, click 'Have you watched or not' to judge it; it doesn't pop up every time:
 * - Welcome and configure models: Only leave if you don't have a main model yet, nor have you matched models in the onboarding process. Models that have already been configured (including existing users) can skip directly.
 * - Mobile Control: If the system is new, the phone is not yet ready to operate, or the guidance hasn't been viewed, it will be used to leave.
 */
object Onboarding {
    data class Inputs(
        val hasMainModel: Boolean,
        val modelSetupDone: Boolean,
        /** The system is new and the phone is not yet ready to operate. */
        val phoneNeeded: Boolean,
        val phoneGuideSeen: Boolean,
    )

    fun start(i: Inputs): OnboardingStep? = when {
        !i.hasMainModel && !i.modelSetupDone -> OnboardingStep.Welcome
        i.phoneNeeded && !i.phoneGuideSeen -> OnboardingStep.Phone
        else -> null
    }

    /** [step] The next step after finishing; No more null (enter conversation). */
    fun next(step: OnboardingStep, i: Inputs): OnboardingStep? = when (step) {
        OnboardingStep.Welcome -> OnboardingStep.Model
        OnboardingStep.Model -> if (i.phoneNeeded && !i.phoneGuideSeen) OnboardingStep.Phone else null
        OnboardingStep.Phone -> null
    }

    /** Bottom section page point: Which step in the three steps. */
    fun dot(step: OnboardingStep): Int = step.ordinal
    const val DOTS = 3
}

/** Have you finished "configuring the model" in the onboarding process? Exists locally. */
class OnboardingState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun modelSetupDone(): Boolean = prefs.getBoolean(MODEL_DONE, false)

    fun markModelSetupDone() {
        prefs.edit().putBoolean(MODEL_DONE, true).apply()
    }

    private companion object {
        const val PREFS = "onboarding"
        const val MODEL_DONE = "model_setup_done"
    }
}
