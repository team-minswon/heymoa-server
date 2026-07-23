package com.heymoa.common.presentation.api.security

import com.heymoa.analysis.application.PersistAnalysisResultService
import com.heymoa.analysis.presentation.api.AnalysisCallbackController
import com.heymoa.common.presentation.api.security.InternalTokenAuthenticationFilter.Companion.INTERNAL_TOKEN_HEADER
import com.heymoa.support.docs.AbstractWebTest
import com.heymoa.support.docs.DocsFixtures
import com.ninjasquad.springmockk.MockkBean
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

/**
 * `/internal` 하위 전 경로의 기본값이 **차단**인지 본다. 분석 콜백으로 검증하는 이유: 이 경로는 컨트롤러가
 * 검증을 호출하지 않아 실제로 무방비였다 — 메서드별 검증이 "빠뜨리면 열리는" 구조라는 증거다.
 */
@WebMvcTest(AnalysisCallbackController::class)
class InternalTokenAuthenticationFilterTest : AbstractWebTest() {
    @MockkBean
    private lateinit var service: PersistAnalysisResultService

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
        every { service(DocsFixtures.ANALYSIS_ID, any()) } just Runs

        mockMvc.perform(callback().header(INTERNAL_TOKEN_HEADER, TEST_TOKEN))
            .andExpect(status().isNoContent)

        verify { service(DocsFixtures.ANALYSIS_ID, any()) }
    }

    private fun callback() = post("/internal/v1/callbacks/analyses/{analysisId}", DocsFixtures.ANALYSIS_ID)
        .contentType(MediaType.APPLICATION_JSON)
        .content("""{"status":"SUCCEEDED","overview":"# 개요","actionItems":"- 액션","insights":"- 인사이트"}""")

    companion object {
        /** application-test.yml의 internal-api.token */
        private const val TEST_TOKEN = "test-internal-token"
    }
}
