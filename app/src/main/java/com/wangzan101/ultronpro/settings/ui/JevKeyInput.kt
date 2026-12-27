package com.wangzan101.ultronpro.settings.ui

import com.wangzan101.ultronpro.settings.DecisionSettings

/**
 * Status of the API Key input box on the decision settings page: the box shows whether the key borrowed from the Gemini service provider is a "key manually filled in by the user."
 *
 * In borrowed mode, the input box displays the service provider's key (so users can see which one is used), but it is handed over
 * The explicit key of [DecisionSettings.save] / [DecisionSettings.testModel] is an empty string:
 * Only explicit keys stored in space will run on the "rotation according to Gemini service provider key pools."
 * Once the user manually changes the input box, it switches to explicit Key, ending the borrowing state.
 */
internal data class JevKeyInput(val text: String, val borrowed: Boolean) {
    /** Given to [DecisionSettings], the explicit Key: borrowed state is an empty string, the rest is the content inside the box. */
    val explicit: String get() = if (borrowed) "" else text

    /** The user manually changed the input box: from then on, it was the explicit Key. */
    fun typed(value: String): JevKeyInput = JevKeyInput(value, borrowed = false)

    /** Changed the interface address: old keys cannot be carried over; clear and exit the borrowed state. */
    fun endpointChanged(): JevKeyInput = JevKeyInput("", borrowed = false)

    companion object {
        /** When opening the page: the stored air-display key is currently a Google preset, so borrow it from the Gemini service provider; Otherwise, display the stored explicit key. */
        fun atStart(settings: DecisionSettings): JevKeyInput =
            if (JevPreset.of(settings.state.value) == JevPreset.Google && settings.apiKey().isBlank()) {
                JevKeyInput(settings.storedGeminiApiKey(), borrowed = true)
            } else {
                JevKeyInput(settings.apiKey(), borrowed = false)
            }

        /** Switch to Google preset: When bringing another address or before entering a key in the box, display the provider's key and return to borrowed mode. */
        fun onGooglePreset(current: JevKeyInput, storedGemini: String, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged || current.text.isBlank()) JevKeyInput(storedGemini, borrowed = true) else current

        /** Switch to another preset (address changed): Clear the input box. */
        fun onOtherPreset(current: JevKeyInput, endpointChanged: Boolean): JevKeyInput =
            if (endpointChanged) JevKeyInput("", borrowed = false) else current

        /** After successful saving: Google presets that are stored as explicit keys will continue to be borrowed; otherwise, display the saved explicit keys. */
        fun afterSave(savedExplicit: String, savedIsGoogle: Boolean, storedGemini: String): JevKeyInput =
            if (savedExplicit.isBlank() && savedIsGoogle) JevKeyInput(storedGemini, borrowed = true)
            else JevKeyInput(savedExplicit.trim(), borrowed = false)
    }
}
