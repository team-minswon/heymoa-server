package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.AudioObjectStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.Test
import org.springframework.boot.DefaultApplicationArguments
import software.amazon.awssdk.services.s3.model.S3Exception
import java.time.Duration
import java.util.concurrent.CountDownLatch

class AudioStoreWarmupTest {
    private val store = mockk<AudioObjectStore>()
    private val args = DefaultApplicationArguments()

    @Test
    fun `적재가 켜져 있으면 기동 때 S3 를 한 번 부른다`() {
        every { store.enabled } returns true
        every { store.list(any()) } returns emptyList()

        AudioStoreWarmup(store).run(args)

        verify(exactly = 1) { store.list(any()) }
    }

    @Test
    fun `적재가 꺼져 있으면 부르지 않는다 — 꺼진 저장소는 부르면 던진다`() {
        every { store.enabled } returns false
        every { store.list(any()) } throws IllegalArgumentException("적재가 꺼진 상태")

        assertThatCode { AudioStoreWarmup(store).run(args) }.doesNotThrowAnyException()
        verify(exactly = 0) { store.list(any()) }
    }

    @Test
    fun `S3 가 실패해도 기동을 막지 않는다`() {
        every { store.enabled } returns true
        every { store.list(any()) } throws S3Exception.builder().statusCode(403).message("AccessDenied").build()

        assertThatCode { AudioStoreWarmup(store).run(args) }.doesNotThrowAnyException()
    }

    @Test
    fun `S3 가 답을 안 주면 상한까지만 기다린다 — 기동이 그만큼만 늦는다`() {
        val never = CountDownLatch(1)
        every { store.enabled } returns true
        every { store.list(any()) } answers {
            never.await()
            emptyList()
        }

        val startedAt = System.nanoTime()
        AudioStoreWarmup(store, limit = Duration.ofMillis(100)).run(args)

        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(1))
        never.countDown()
    }
}
