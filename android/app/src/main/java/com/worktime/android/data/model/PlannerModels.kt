package com.worktime.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ShiftDay(val date: String, @SerialName("shift_code") val shiftCode: String, val shift: ShiftSummary)

@Serializable
data class ShiftCalendarResponse(
    @SerialName("start_date") val startDate: String,
    @SerialName("end_date") val endDate: String,
    @SerialName("team_number") val teamNumber: Int? = null,
    val items: List<ShiftDay>
)

@Serializable
data class TimeOffEntry(
    @SerialName("entry_id") val entryId: String,
    @SerialName("entry_kind") val entryKind: String,
    val date: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val weekday: Int? = null,
    @SerialName("entry_type") val entryType: String,
    @SerialName("entry_flag") val entryFlag: String,
    val note: String? = null
)

@Serializable
data class TimeOffListResponse(val items: List<TimeOffEntry>, val total: Int)

/** Always sends the whole entry; an empty [note] clears it, since null fields are left out of the request. */
@Serializable
data class TimeOffMutationRequest(
    @SerialName("entry_id") val entryId: String? = null,
    @SerialName("entry_kind") val entryKind: String,
    val date: String? = null,
    @SerialName("start_date") val startDate: String? = null,
    @SerialName("end_date") val endDate: String? = null,
    val weekday: Int? = null,
    @SerialName("entry_type") val entryType: String,
    @SerialName("entry_flag") val entryFlag: String,
    val note: String
)

@Serializable
data class TaskStopRequest(@SerialName("stop_time") val stopTime: String)

@Serializable
data class PublicHoliday(
    val date: String,
    val localName: String,
    val name: String,
    @SerialName("global") val isGlobal: Boolean = true,
    val counties: List<String>? = null
) {
    val isNationwide: Boolean get() = isGlobal && counties.isNullOrEmpty()
}
