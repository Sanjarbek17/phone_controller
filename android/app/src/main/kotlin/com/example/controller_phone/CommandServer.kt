package com.example.controller_phone

import android.util.Log
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Answers screen and map commands without any screen sharing, so it never competes with another
 * app's share. One JSON command per line in, one JSON answer per line out. Only reachable from the
 * phone itself; from a computer, use `adb forward`.
 */
class CommandServer(private val service: PhoneControlAccessibilityService) {
    @Volatile private var socket: ServerSocket? = null

    fun start() {
        Thread({
            try {
                val server = ServerSocket(PORT, 5, InetAddress.getByName("127.0.0.1"))
                socket = server
                while (true) {
                    val client = server.accept()
                    Thread({ serve(client) }, "CommandClient").start()
                }
            } catch (e: Exception) {
                Log.d(TAG, "stopped: ${e.message}")
            }
        }, "CommandServer").start()
    }

    fun stop() {
        try { socket?.close() } catch (_: Exception) {}
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                val output = it.getOutputStream()
                it.getInputStream().bufferedReader().forEachLine { line ->
                    val answer = try {
                        answer(service, JSONObject(line)) ?: error("unknown command")
                    } catch (e: Exception) {
                        error(e.message ?: e.javaClass.simpleName)
                    }
                    // Answers can be pretty-printed; keep each on one line.
                    output.write((JSONObject(answer).toString() + "\n").toByteArray(Charsets.UTF_8))
                    output.flush()
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "client ended: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "CommandServer"
        const val PORT = 7846
        val ACTIONS = setOf("screen", "click", "record", "maps", "goto", "describe", "find", "say")

        fun error(message: String): String = JSONObject().put("error", message).toString()

        /** The JSON answer to [command], or null if it is not one of [ACTIONS]. */
        fun answer(service: PhoneControlAccessibilityService, command: JSONObject): String? =
            when (command.optString("action")) {
                "screen" -> service.getScreenContent()
                "click" -> JSONObject().put("clicked", service.clickByLabel(command.optString("label"))).toString()
                "record" -> {
                    if (command.optBoolean("on")) service.startMapRecording() else service.stopMapRecording()
                    service.getMaps()
                }
                "maps" -> service.getMaps()
                "goto" -> service.goToScreen(command.optString("app"), command.optString("screen"))
                "describe" -> {
                    val about = command.getJSONObject("about")
                    service.describeMap(command.optString("app"), about.keys().asSequence().associateWith { about.getString(it) })
                }
                "find" -> service.findPages(command.getString("text"), command.optJSONArray("pages")?.let { pages ->
                    (0 until pages.length()).map { pages.getJSONArray(it) }.map { Page("", it.getString(0), it.getString(1)) }
                })
                "say" -> service.say(command.getString("text"))
                else -> null
            }
    }
}
