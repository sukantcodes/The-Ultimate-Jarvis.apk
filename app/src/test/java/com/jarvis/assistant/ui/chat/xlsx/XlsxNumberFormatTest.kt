package com.jarvis.assistant.ui.chat.xlsx

import org.junit.Assert.assertEquals
import org.junit.Test

class XlsxNumberFormatTest {
    private fun f(v: Double, code: String) = XlsxNumberFormat.format(v, code, false)

    @Test fun numbersFollowTheirFormat() {
        assertEquals("1,234,567.89", f(1234567.891, "#,##0.00"))
        assertEquals("12.5%", f(0.125, "0.0%"))
        assertEquals("007", f(7.0, "000"))
        assertEquals("(5)", f(-5.0, "#,##0;(#,##0)"))
        assertEquals("-3,210.75", f(-3210.75, "#,##0.00"))
        assertEquals("1.23E+04", f(12345.678, "0.00E+00"))
        assertEquals("42", f(42.0, "General"))
    }

    @Test fun datesAndTimesFollowTheirFormat() {
        assertEquals("19-Mar-2026", f(46100.0, "dd-mmm-yyyy"))
        assertEquals("18:00", f(0.75, "h:mm"))
        assertEquals("3/19/2026 6:00 PM", f(46100.75, "m/d/yyyy h:mm AM/PM"))
    }
}
