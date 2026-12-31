package com.example.controller_phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ScreenReaderTest {
    private fun row(title: String, summary: String? = null, checked: Boolean? = null, enabled: Boolean = true) =
        ScreenNode(
            id = "android:id/row", clickable = true, enabled = enabled,
            children = listOfNotNull(
                ScreenNode(children = listOfNotNull(
                    ScreenNode(text = title, id = "android:id/title"),
                    summary?.let { ScreenNode(text = it, id = "android:id/summary") },
                )),
                checked?.let { ScreenNode(checked = it) },
            ),
        )

    @Test
    fun pressesTheRowAroundTheText() {
        val bluetooth = row("Bluetooth")
        val root = ScreenNode(children = listOf(row("Wi-Fi"), bluetooth))
        assertSame(bluetooth, ScreenReader.findPressTarget(root, " bluetooth "))
    }

    @Test
    fun exactMatchBeatsAnEarlierPartialMatch() {
        val display = row("Display")
        val root = ScreenNode(children = listOf(row("Advanced display"), row("Display size"), display))
        assertSame(display, ScreenReader.findPressTarget(root, "Display"))
    }

    @Test
    fun nothingToPress() {
        val root = ScreenNode(children = listOf(
            ScreenNode(text = "About"),
            row("Hotspot", enabled = false),
            ScreenNode(text = "Hidden", clickable = true, visible = false),
        ))
        assertNull(ScreenReader.findPressTarget(root, "About"))
        assertNull(ScreenReader.findPressTarget(root, "Hotspot"))
        assertNull(ScreenReader.findPressTarget(root, "Hidden"))
        assertNull(ScreenReader.findPressTarget(root, ""))
    }

    @Test
    fun aRowIsOneElementWithItsSwitchState() {
        val root = ScreenNode(children = listOf(
            ScreenNode(text = "Settings"),
            ScreenNode(scrollable = true, id = "list", children = listOf(row("Bluetooth", "Not connected", true))),
        ))
        val found = ScreenReader.elements(root)
        assertEquals(listOf("text", "list", "switch"), found.map { it.type })
        val bluetooth = found.last()
        assertEquals("Bluetooth", bluetooth.label)
        assertEquals("Not connected", bluetooth.detail)
        assertEquals("android:id/row", bluetooth.id)
        assertEquals(true, bluetooth.checked)
        assertEquals(true, bluetooth.pressable)
    }

    @Test
    fun aButtonInsideARowStaysSeparate() {
        val gear = ScreenNode(description = "Details", clickable = true)
        val root = ScreenNode(clickable = true, children = listOf(ScreenNode(text = "Home Wi-Fi"), gear))
        val found = ScreenReader.elements(root)
        assertEquals(listOf("Home Wi-Fi", "Details"), found.map { it.label })
        assertEquals("", found.first().detail)
        assertSame(gear, ScreenReader.findPressTarget(root, "Details"))
    }
}
