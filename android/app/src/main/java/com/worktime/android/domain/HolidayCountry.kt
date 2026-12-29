package com.worktime.android.domain

import java.util.Locale

/** The country whose public holidays apply while no office country is set. */
const val DEFAULT_HOLIDAY_COUNTRY = "NL"

// The countries the web app offers as office country and the backend has public holidays for.
private val HOLIDAY_COUNTRIES = setOf("NL", "BE", "DE", "LU", "FR", "GB")

/** Whose public holidays apply, by the same rule as the web app and the calendar feed. */
fun holidayCountry(officeCountry: String?): String =
    officeCountry?.takeIf { it in HOLIDAY_COUNTRIES } ?: DEFAULT_HOLIDAY_COUNTRY

/** The country's name in English, the language of the app. */
fun countryName(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)
