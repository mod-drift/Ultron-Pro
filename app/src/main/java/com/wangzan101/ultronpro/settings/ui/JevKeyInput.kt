package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.settings.DecisionSettings

/**
 * Decision Settings Page API KK1KT input box: The box shows whether "Key borrowed from a Gemini service provider" or "Specific Key" that the user has manually filled out.
 *
 * The service provider's Key is shown in the loaned input box, but it's given to the user
 * The explicit Key of [DecisionSettings.save] / [DecisionSettings.testModel] is an empty string:
 * Only the visible Key that is empty will run on the "Gemini service provider key pool rotation" route.
 * Once the user manually changes the input box, it will be converted into an explicit Key and the borrowed state will end.
 */
internal data class JevKeyInput(val text: String, val borrowed: Boolean) {
    /** The explicit Key passed to [DecisionSettings]: the borrowed state is an empty string, and the rest is the content of the box. */
    val explicit: String get() = if (borrowed) "" else text

    /** The user manually changed the input box: it is an explicit Key from now on. */
    fun typed(value: String): JevKeyInput = JevKeyInput(value, borrowed = false)

    /** The interface address has been changed: the old Key cannot be brought over, clear it and exit the borrowed state. */
    fun endpointChanged(): JevKeyInput = JevKeyInput("", borrowed = false)

    companion object {
        /** When opening the page: The empty explicit Key is saved and it is currently the Google default, so it is borrowed from the Gemini service provider; otherwise, the saved explicit Key is displayed. */
        fun atStart(settings: DecisionSettings): JevKeyInput =
            if (JevPreset.of(settings.state.value) == JevPreset.Google && settings.apiKey().isBlank()) {
                JevKeyInput(settings.storedGeminiApiKey(), borrowed = true)
            } else {
                JevKeyInput(settings.apiKey(), borrowed = false)
            }

        /** Cut to the Google preset: displays the service provider 's Key and returns to the loan mode when you come with another address or when you have not filled in the Key in your box. */
        fun onGooglePreset(current: JevKeyInput, storedGemini: String, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged || current.text.isBlank()) JevKeyInput(storedGemini, borrowed = true) else current

        /** Switch to another preset (address changed): clear the input box. */
        fun onOtherPreset(current: JevKeyInput, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged) JevKeyInput("", borrowed = false) else current

        /** After successful saving: If the saved explicit key is empty, Google will continue to borrow it by default, otherwise it will be displayed according to the saved explicit key. */
        fun afterSave(savedExplicit: String, savedIsGoogle: Boolean, storedGemini: String): JevKeyInput =
            if (savedExplicit.isBlank() && savedIsGoogle) JevKeyInput(storedGemini, borrowed = true)
            else JevKeyInput(savedExplicit.trim(), borrowed = false)
    }
}
