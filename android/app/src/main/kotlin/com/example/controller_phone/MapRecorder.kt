package com.example.controller_phone

/**
 * Learns steps while a person uses the phone: a press on one screen followed by a different screen
 * of the same app is a step. Presses that stay on the same screen (switches) are not recorded.
 */
class MapRecorder(private val onStep: (app: String, step: Step) -> Unit) {
    private var current: Screen? = null
    private var pressed: Press? = null

    fun onPress(app: String, press: Press) {
        pressed = press.takeIf { current?.app == app && (it.label != null || it.id != null) }
    }

    /** Call when the screen has stopped changing. */
    fun onSettled(screen: Screen) {
        val from = current
        val press = pressed
        current = screen
        // Forget the press even if nothing opened, or a later "back" would be blamed on it.
        pressed = null
        if (from == null || press == null || from.app != screen.app) return
        val fromName = from.name ?: return
        val toName = screen.name ?: return
        if (fromName != toName) onStep(screen.app, Step(fromName, press, toName))
    }
}
