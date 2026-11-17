package com.heymoa.common.presentation.api.security

import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackController
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.support.docs.AbstractWebTest
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.presentation.api.UserController
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class InternalTokenAuthenticationFilterIT : AbstractWebTest() {
    @Autowired
    private lateinit var service: ReceiveMeetingAnalysisCallbackService

    @Autowired
    private lateinit var reader: MeetingAnalysisCallbackReader

    @Autowired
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
        // 이 필터는 스프링 빈이 아닙니다. 빈이면 Boot 가 서블릿 필터로도 등록해 모든 요청에서 돌고 쿠키 인증 주체를 덮어씁니다.
        mockMvc.perform(get("/v1/users/me").header(INTERNAL_TOKEN_HEADER, TEST_TOKEN))
            .andExpect(status().isUnauthorized)

        verify(exactly = 0) { getCurrentUserInfoService(any()) }
    }

    private fun callback() = post("/internal/v1/callbacks/meeting-analyses/{requestId}", DocsFixtures.ANALYSIS_ID)
        .contentType(MediaType.APPLICATION_JSON)
        .content("{}")

    companion object {
        private const val TEST_TOKEN = "test-internal-token"
    }
}
