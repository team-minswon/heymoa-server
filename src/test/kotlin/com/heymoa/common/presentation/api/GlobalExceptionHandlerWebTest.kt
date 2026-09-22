package com.heymoa.common.presentation.api

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.support.LargeJsonController
import com.heymoa.support.docs.AbstractWebTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.security.test.context.support.WithMockUser
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

/**
 * Spring 이 스스로 던지는 예외(405·404 등)가 **우리 봉투**로, **INFO** 로 나오는지를 MVC 배선까지
 * 올려서 본다. 단위 검사는 핸들러 메서드를 직접 부르므로 `@ExceptionHandler` 의 타입 목록이
 * 실제로 그 예외를 잡는지는 못 본다 — 이전엔 405 가 목록에 없어 캐치올 500 ERROR 로 떨어졌다.
 */
@WebMvcTest(LargeJsonController::class)
class GlobalExceptionHandlerWebTest : AbstractWebTest() {
    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
    private lateinit var appender: ListAppender<ILoggingEvent>

    @BeforeEach
    fun setUp() {
        mockMvc =
            MockMvcBuilders.webAppContextSetup(
                context,
            ).apply<org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder>(springSecurity()).build()
        appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
    }

    @AfterEach
    fun tearDown() {
        logger.detachAppender(appender)
    }

    @Test
    @WithMockUser
    fun `허용되지 않는 메서드는 405 봉투이고 로그는 INFO 다`() {
        mockMvc.perform(put("/v1/test/large-json"))
            .andExpect(status().isMethodNotAllowed)
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"))

        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.INFO)
        assertThat(
            appender.list[0].formattedMessage,
        ).contains("HttpRequestMethodNotSupportedException 405 PUT /v1/test/large-json")
    }

    @Test
    @WithMockUser
    fun `없는 경로는 404 봉투이고 로그는 INFO 다`() {
        mockMvc.perform(get("/v1/test/nope"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))

        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.INFO)
    }

    @Test
    @WithMockUser
    fun `지원하지 않는 요청 형식은 415 봉투이고 로그는 INFO 다`() {
        mockMvc.perform(post("/v1/test/echo").contentType(MediaType.TEXT_PLAIN).content("본문"))
            .andExpect(status().isUnsupportedMediaType)
            .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_MEDIA_TYPE"))

        assertThat(appender.list).hasSize(1)
        assertThat(appender.list[0].level).isEqualTo(Level.INFO)
    }
}
