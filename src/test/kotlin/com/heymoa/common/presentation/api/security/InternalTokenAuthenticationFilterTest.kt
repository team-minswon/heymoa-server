package com.heymoa.common.presentation.api.security

import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackController
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.support.docs.AbstractWebTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.presentation.api.UserController
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

/**
 * `/internal` 하위 전 경로의 기본값이 **차단**인지 봅니다. 분석 콜백 컨트롤러는 검증을 직접 부르지 않으므로,
 * 필터가 빠지면 이 경로가 그대로 열립니다.
 */
@WebMvcTest(controllers = [MeetingAnalysisCallbackController::class, UserController::class])
class InternalTokenAuthenticationFilterTest : AbstractWebTest() {
    @MockkBean
    private lateinit var service: ReceiveMeetingAnalysisCallbackService

    @MockkBean
    private lateinit var reader: MeetingAnalysisCallbackReader

    @MockkBean
    private lateinit var getCurrentUserInfoService: GetCurrentUserInfoService

    @BeforeEach
    fun setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
            .apply<DefaultMockMvcBuilder>(springSecurity())
            .build()
    }

    @Test
    fun `토큰이 없으면 401이고 서비스를 호출하지 않는다`() {
        mockMvc.perform(callback())
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))

        verify(exactly = 0) { service(any(), any()) }
    }

    @Test
    fun `토큰이 틀리면 401이고 서비스를 호출하지 않는다`() {
        mockMvc.perform(callback().header(INTERNAL_TOKEN_HEADER, "틀린-토큰"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))

        verify(exactly = 0) { service(any(), any()) }
    }

    @Test
    fun `토큰이 맞으면 통과한다`() {
        every { reader.read(any(), any()) } returns mockk()
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        mockMvc.perform(callback().header(INTERNAL_TOKEN_HEADER, TEST_TOKEN))
            .andExpect(status().isNoContent)

        verify { service(DocsFixtures.ANALYSIS_ID, any()) }
    }

    @Test
    fun `internal 토큰으로는 일반 API에 들어갈 수 없다`() {
        // 이 필터는 스프링 빈이 아니다 — 빈이면 Boot가 서블릿 필터로도 등록해 모든 요청에서 돌고,
        // 유효한 토큰이 함께 오면 쿠키 인증으로 세운 주체를 덮어쓴다. 그 회귀를 여기서 잡는다.
        mockMvc.perform(get("/v1/users/me").header(INTERNAL_TOKEN_HEADER, TEST_TOKEN))
            .andExpect(status().isUnauthorized)

        verify(exactly = 0) { getCurrentUserInfoService(any()) }
    }

    private fun callback() = post("/internal/v1/callbacks/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{}")

    companion object {
        /** application-test.yml의 internal-api.token */
        private const val TEST_TOKEN = "test-internal-token"
    }
}
