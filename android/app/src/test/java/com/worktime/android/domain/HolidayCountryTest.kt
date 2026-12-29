package com.worktime.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class HolidayCountryTest {
    @Test
    fun followsASupportedOfficeCountryAndOtherwiseTheDefault() {
        assertEquals("BE", holidayCountry("BE"))
        assertEquals("NL", holidayCountry(null))
        assertEquals("NL", holidayCountry("US"))
    }

    @Test
    fun namesTheCountryInEnglish() {
        assertEquals("Belgium", countryName("BE"))
    }
}
