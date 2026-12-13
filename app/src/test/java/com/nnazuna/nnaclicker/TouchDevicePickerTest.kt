package com.nnazuna.nnaclicker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TouchDevicePickerTest {

    private fun dev(n: Int, name: String, mt: Boolean, direct: Boolean = false) = buildString {
        appendLine("add device $n: /dev/input/event$n")
        appendLine("  name:     \"$name\"")
        appendLine("  events:")
        if (mt) {
            appendLine("    ABS (0003): ABS_MT_POSITION_X     : value 0, min 0, max 1599, fuzz 0, flat 0, resolution 0")
            appendLine("                ABS_MT_POSITION_Y     : value 0, min 0, max 2559, fuzz 0, flat 0, resolution 0")
        }
        appendLine("  input props:")
        appendLine(if (direct) "    INPUT_PROP_DIRECT" else "    <none>")
    }

    @Test fun galaxyTabS8PicksScreenNotTouchpadOrPen() {
        val text = dev(12, "sec-touchpad", true) +
            dev(11, "sec_touchscreen", true, direct = true) +
            dev(10, "hall-logical", false) +
            dev(9, "sec-e-pen", true, direct = true) +
            dev(0, "gpio-keys", false)
        assertEquals("/dev/input/event11", TouchDevicePicker.pick(text)?.path)
    }

    @Test fun directPropertyWinsWhenNamesAreUnknown() {
        val text = dev(3, "vendor-a", true) + dev(2, "vendor-b", true, direct = true)
        assertEquals("/dev/input/event2", TouchDevicePicker.pick(text)?.path)
    }

    @Test fun singleGenericDeviceStillWorks() {
        val p = TouchDevicePicker.pick(dev(4, "fts", true, direct = true))
        assertEquals("/dev/input/event4", p?.path)
        assertEquals(1599, p?.maxX)
        assertEquals(2559, p?.maxY)
    }

    @Test fun tieKeepsGeteventOrder() {
        val text = dev(5, "first", true) + dev(6, "second", true)
        assertEquals("/dev/input/event5", TouchDevicePicker.pick(text)?.path)
    }

    @Test fun noMultitouchDeviceReturnsNull() {
        assertNull(TouchDevicePicker.pick(dev(0, "gpio-keys", false)))
    }
}
