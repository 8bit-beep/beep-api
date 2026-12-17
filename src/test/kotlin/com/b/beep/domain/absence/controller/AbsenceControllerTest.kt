package com.b.beep.domain.absence.controller

import com.b.beep.domain.absence.controller.dto.response.AbsenceResponse
import com.b.beep.domain.absence.service.AbsenceService
import com.b.beep.global.exception.GlobalExceptionHandler
import org.junit.jupiter.api.Test
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.data.web.PageableHandlerMethodArgumentResolver
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.LocalDate

class AbsenceControllerTest {
    private val service = mock<AbsenceService>()
    private val mvc = MockMvcBuilders.standaloneSetup(AbsenceController(service))
        .setControllerAdvice(GlobalExceptionHandler())
        .setCustomArgumentResolvers(PageableHandlerMethodArgumentResolver())
        .build()

    @Test
    fun `선택한 날짜와 페이지로 조회하고 빈 페이지도 정상 응답한다`() {
        val page = PageRequest.of(1, 10, Sort.by("id"))
        whenever(service.getAbsences(page, LocalDate.of(2026, 12, 15)))
            .thenReturn(Page.empty<AbsenceResponse>(page))

        mvc.get("/absences?date=2026-12-15&page=1&size=10").andExpect {
            status { isOk() }
            jsonPath("$.content") { isEmpty() }
            jsonPath("$.number") { value(1) }
            jsonPath("$.size") { value(10) }
        }
    }

    @Test
    fun `전체 조회와 오늘 조회는 기존 주소와 기본 페이지를 유지한다`() {
        val page = PageRequest.of(0, 20, Sort.by("id"))
        whenever(service.getAbsences(page, null)).thenReturn(Page.empty(page))
        whenever(service.getAbsencesToday(page)).thenReturn(Page.empty(page))

        mvc.get("/absences").andExpect { status { isOk() } }
        mvc.get("/absences/today").andExpect { status { isOk() } }
    }

    @Test
    fun `존재하지 않는 날짜로 전체 목록을 조회하지 않는다`() {
        mvc.get("/absences?date=2026-02-30").andExpect { status { isBadRequest() } }
        verifyNoInteractions(service)
    }
}
