package com.worktime.android.data.repository

import com.worktime.android.data.api.WorktimeApi
import com.worktime.android.domain.TimeOffDraft
import com.worktime.android.domain.TimeOffFlag
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The planner against a real HTTP server, so paths, queries and bodies are the ones the backend gets. */
class WorktimePlannerRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var planner: WorktimePlannerRepository
    private val monday = LocalDate.parse("2026-05-25")
    private val draft =
        TaskDraft(
            text = "Report",
            labelId = "label-1",
            start = Instant.parse("2026-05-25T06:00:00Z"),
            stop = Instant.parse("2026-05-25T07:00:00Z"),
            includesBreak = false
        )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val api = WorktimeApi.create(server.url("/").toString(), enableNetworkLogging = false)
        planner = WorktimePlannerRepository(api, WorktimeRepository(api, FakeSessionController("token-123")))
    }

    @After
    fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()
    )

    private fun lastRequest() = server.takeRequest().let { request ->
        assertEquals("Bearer token-123", request.headers["Authorization"])
        request.requestLine.substringBeforeLast(' ') to request.body?.utf8().orEmpty()
    }

    private fun assertJson(expected: String, actual: String) =
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(actual))

    @Test
    fun readsShiftsForAPeriod() = runTest {
        respond(
            """{"start_date":"2026-05-25","end_date":"2026-05-31","team_number":3,"items":[
            {"date":"2026-05-25","shift_code":"2622.1M","shift":{"code":"M","display_code":"M","name":"Morning",
            "start_hour":7,"end_hour":15,"is_working":true}}]}"""
        )

        val result = planner.loadShifts(monday, monday.plusDays(6))

        assertEquals("2622.1M", (result as MutationResult.Success).value.single().shiftCode)
        assertEquals("GET /api/read-models/shifts?start_date=2026-05-25&end_date=2026-05-31", lastRequest().first)
    }

    @Test
    fun sendsTimeOffWithoutTheFieldsOfOtherKinds() = runTest {
        val saved = """{"entry_id":"a","entry_kind":"weekly","weekday":3,"entry_type":"vacation",
            "entry_flag":"half_am"}"""
        respond(saved)
        respond(saved)
        val request =
            TimeOffDraft(weekly = true, start = monday, weekday = 3, flag = TimeOffFlag.Morning).toRequest()

        planner.createTimeOff(request)
        planner.updateTimeOff("a", request)

        val body =
            """{"entry_kind":"weekly","weekday":3,"entry_type":"vacation","entry_flag":"half_am","note":""}"""
        val (create, created) = lastRequest()
        assertEquals("POST /api/time-off", create)
        assertJson(body, created)
        val (update, updated) = lastRequest()
        assertEquals("PATCH /api/time-off/a", update)
        assertJson(body, updated)
    }

    @Test
    fun sendsATaskInFullAndAStopWithOnlyItsTime() = runTest {
        val saved = """{"id":"a","text":"Report","start_time":"2026-05-25T06:00:00Z","includes_break":false,
            "created_at":"2026-05-25T06:00:00Z"}"""
        respond(saved)
        respond(saved)

        planner.createTask(draft)
        planner.stopTask("a", Instant.parse("2026-05-25T06:30:00Z"))

        val (create, created) = lastRequest()
        assertEquals("POST /api/time-tracking/tasks", create)
        assertJson(
            """{"text":"Report","label_id":"label-1","start_time":"2026-05-25T06:00:00Z",
            "stop_time":"2026-05-25T07:00:00Z","includes_break":false}""",
            created
        )
        val (stop, stopped) = lastRequest()
        assertEquals("POST /api/time-tracking/tasks/a/stop", stop)
        assertJson("""{"stop_time":"2026-05-25T06:30:00Z"}""", stopped)
    }

    @Test
    fun explainsWhyATaskWasRefused() = runTest {
        respond("""{"detail":"Task overlaps","code":"task_overlap"}""", code = 409)

        val result = planner.createTask(draft)

        assertEquals("That overlaps another task. Adjust the times and try again.", result.failure())
    }
}
