package com.heymoa.common.presentation.api

import com.heymoa.support.docs.AbstractWebTest
import com.heymoa.support.docs.WithMockMember
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders

/** 오류 봉투의 `message`·`details[].message` 가 `Accept-Language`(ko·en, 그 밖은 ko)를 따르는지 MVC·보안 배선까지 올려 본다(PRO-65). */
class ErrorMessageLanguageIT : AbstractWebTest() {
    @BeforeEach
    fun setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply<DefaultMockMvcBuilder>(springSecurity()).build()
    }

    private fun MockHttpServletRequestBuilder.lang(value: String?) =
        apply { if (value != null) header(HttpHeaders.ACCEPT_LANGUAGE, value) }

    @Test
    @WithMockMember
    fun `영어 요청의 404 는 영어 문구다`() {
        mockMvc.perform(get("/v1/no-such-path").lang("en-US,ko;q=0.9"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.message").value("We couldn't find what you're looking for."))
    }

    @Test
    @WithMockMember
    fun `영어 요청의 읽을 수 없는 본문은 영어 400 이다`() {
        mockMvc.perform(post("/v1/test/echo").lang("en").contentType(MediaType.APPLICATION_JSON).content("{"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.message").value("This request isn't valid."))
    }

    @Test
    @WithMockMember
    fun `검증 오류의 필드 문구도 요청 언어를 따른다`() {
        val request = { language: String? ->
            patch(
                "/v1/users/me",
            ).lang(language).contentType(MediaType.APPLICATION_JSON).content("""{"language":"ja"}""")
        }
        mockMvc.perform(request("ja,en;q=0.5"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.message").value("This request isn't valid."))
            .andExpect(jsonPath("$.error.details[0].message").value("The format isn't valid."))
        mockMvc.perform(request(null))
            .andExpect(jsonPath("$.error.message").value("잘못된 요청입니다."))
            .andExpect(jsonPath("$.error.details[0].message").value("형식이 올바르지 않습니다."))
    }

    @Test
    fun `보안 필터의 401 도 요청 언어를 따른다`() {
        mockMvc.perform(get("/v1/users/me").lang("en"))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.error.message").value("Please sign in to continue."))
        mockMvc.perform(get("/v1/users/me").lang("ja"))
            .andExpect(jsonPath("$.error.message").value("인증이 필요합니다."))
        mockMvc.perform(get("/v1/users/me"))
            .andExpect(jsonPath("$.error.message").value("인증이 필요합니다."))
    }
}
