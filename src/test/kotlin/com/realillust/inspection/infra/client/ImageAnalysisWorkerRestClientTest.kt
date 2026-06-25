package com.realillust.inspection.infra.client

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.realillust.inspection.application.dto.ImageAnalysisWorkerRequest
import com.realillust.inspection.application.dto.ImageAnalysisWorkerResponse
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.core.io.ByteArrayResource

class ImageAnalysisWorkerRestClientTest {

    @Test
    fun `delegates image and temporary field to the HTTP client`() {
        val httpClient = mockk<ImageAnalysisWorkerHttpClient>()
        val client = ImageAnalysisWorkerRestClient(httpClient)
        val image = object : ByteArrayResource("image".toByteArray()) {
            override fun getFilename(): String = "sample.png"
        }
        val request = ImageAnalysisWorkerRequest(
            image = image,
            temporaryField = "temporary-request",
        )
        val expected = ImageAnalysisWorkerResponse(
            temporaryField = "temporary-response",
        )

        every {
            httpClient.analyze(image, "temporary-request")
        } returns expected

        val actual = client.analyze(request)

        actual shouldBe expected
        verify(exactly = 1) {
            httpClient.analyze(image, "temporary-request")
        }
    }

    @Test
    fun `logs worker completion event`() {
        val httpClient = mockk<ImageAnalysisWorkerHttpClient>()
        val client = ImageAnalysisWorkerRestClient(httpClient)
        val image = object : ByteArrayResource("image".toByteArray()) {
            override fun getFilename(): String = "sample.png"
        }

        every {
            httpClient.analyze(image, "temporary-request")
        } returns ImageAnalysisWorkerResponse(temporaryField = "temporary-response")

        val formattedLogs = captureLogs(ImageAnalysisWorkerRestClient::class.java) {
            client.analyze(
                ImageAnalysisWorkerRequest(
                    image = image,
                    temporaryField = "temporary-request",
                ),
            )
        }

        formattedLogs shouldHaveSize 1
        formattedLogs.first() shouldContain "image_analysis_worker_completed"
        formattedLogs.first() shouldContain "durationMs="
    }

    private fun captureLogs(loggerClass: Class<*>, block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(loggerClass) as Logger
        val appender = ListAppender<ILoggingEvent>()
        appender.start()
        logger.addAppender(appender)
        try {
            block()
            return appender.list.map { it.formattedMessage }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }
}
