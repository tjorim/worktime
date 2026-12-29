package com.worktime.android.core.home

import com.worktime.android.core.auth.SessionState
import com.worktime.android.data.repository.FakePlannerRepository
import com.worktime.android.data.repository.vacation
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeRefreshTest {
    private val today = LocalDate.parse("2026-05-26")
    private val repository = FakePlannerRepository().apply { timeOff = listOf(vacation("a", "$today")) }

    @Test
    fun savesWhatItRead() = runTest {
        refreshCachedPlan(repository, today)

        assertEquals(listOf("a"), repository.cachedPlan?.timeOff?.map { it.entryId })
    }

    @Test
    fun neverSavesOneAccountsPlanUnderAnother() = runTest {
        repository.duringLoadCachedPlan = {
            repository.sessionState.value = SessionState.Authenticated(true, 2, "account-b")
        }

        refreshCachedPlan(repository, today)

        assertNull(repository.cachedPlan)
    }
}
