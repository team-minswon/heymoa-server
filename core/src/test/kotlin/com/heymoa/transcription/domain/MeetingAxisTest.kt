package com.heymoa.transcription.domain

import com.heymoa.shared.domain.TranscriptionSessionEndReason
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.Instant

class MeetingAxisTest {
    /**
     * **세션 길이의 정본은 소리다.** 벽시계에는 연결 전후의 틈과, 서버가 죽은 뒤 워치독이
     * 닫기까지의 죽은 시간이 들어간다 — 그만큼 다음 세션이 소리 없이 밀린다.
     */
    @Nested
    inner class SessionLengthMs {
        private val startedAt = Instant.parse("2026-09-25T04:00:00Z")
        private val endedAt = Instant.parse("2026-09-25T04:01:00Z")

        @Test
        fun `봉인된 캡처 길이가 있으면 벽시계 대신 그것을 쓴다`() {
            // 벽시계 60초, 캡처 58.75초
            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, 940_000, 16_000)).isEqualTo(58_750)
        }

        @Test
        fun `봉인 전이거나 0 으로 정산된 세션은 벽시계로 떨어진다`() {
            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, null, 16_000)).isEqualTo(60_000)
            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, 0, 16_000)).isEqualTo(60_000)
        }

        @Test
        fun `레이트가 비어 있으면 계약값으로 나눈다`() {
            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, 16_000, null)).isEqualTo(1_000)
        }

        @Test
        fun `시계가 뒤로 가도 음수가 안 된다`() {
            assertThat(MeetingAxis.sessionLengthMs(endedAt, startedAt, null, 16_000)).isEqualTo(0)
        }

        /** D-25. 끊긴 뒤 리스가 식을 때까지는 녹음 중이어야 했던 시간이다. 빼면 다음 세션이 그만큼 당겨진다. */
        @Test
        fun `버려져 닫힌 세션은 소리가 끊긴 뒤 리스가 식을 때까지를 길이에 넣는다`() {
            val abandonedUntil = startedAt.plusSeconds(90)

            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, 940_000, 16_000, abandonedUntil))
                .isEqualTo(90_000)
        }

        @Test
        fun `버려진 끝이 소리 끝보다 앞이면 소리 길이 그대로다`() {
            val abandonedUntil = startedAt.plusSeconds(30)

            assertThat(MeetingAxis.sessionLengthMs(startedAt, endedAt, 940_000, 16_000, abandonedUntil))
                .isEqualTo(58_750)
        }
    }

    @Nested
    inner class AbandonedUntil {
        private val endedAt = Instant.parse("2026-09-25T04:02:30Z")
        private val leaseUntil = Instant.parse("2026-09-25T04:01:15Z")

        @Test
        fun `워치독이 닫은 세션은 종료와 리스 끝 중 이른 쪽이다`() {
            val reason = TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT

            assertThat(MeetingAxis.abandonedUntil(reason, endedAt, leaseUntil)).isEqualTo(leaseUntil)
            // 같은 탭이 리스가 살아 있는 채로 새로 시작해 닫았다
            assertThat(MeetingAxis.abandonedUntil(reason, leaseUntil, endedAt)).isEqualTo(leaseUntil)
            assertThat(MeetingAxis.abandonedUntil(reason, endedAt, null)).isEqualTo(endedAt)
        }

        @Test
        fun `사람이 멈췄거나 다른 사유로 닫힌 세션은 없다`() {
            assertThat(MeetingAxis.abandonedUntil(null, endedAt, leaseUntil)).isNull()
            TranscriptionSessionEndReason.entries
                .filter { it != TranscriptionSessionEndReason.HEARTBEAT_TIMEOUT }
                .forEach { assertThat(MeetingAxis.abandonedUntil(it, endedAt, leaseUntil)).isNull() }
        }
    }

    @Nested
    inner class ToMeetingMs {
        @Test
        fun `첫 세션은 원점이 0이라 샘플이 그대로 시각이 된다`() {
            assertThat(MeetingAxis.toMeetingMs(16_000, 16_000, 0)).isEqualTo(1_000)
        }

        @Test
        fun `두 번째 세션은 앞선 세션들의 길이만큼 밀린다`() {
            // 앞 세션이 10분이었다
            assertThat(MeetingAxis.toMeetingMs(16_000, 16_000, 600_000))
                .isEqualTo(601_000)
        }

        @Test
        fun `나눠떨어지지 않으면 내림한다`() {
            // 1 샘플 = 0.0625ms
            assertThat(MeetingAxis.toMeetingMs(1, 16_000, 0)).isEqualTo(0)
            assertThat(MeetingAxis.toMeetingMs(15, 16_000, 0)).isEqualTo(0)
            assertThat(MeetingAxis.toMeetingMs(16, 16_000, 0)).isEqualTo(1)
        }

        @Test
        fun `세션마다 레이트가 달라도 각자의 값으로 변환한다`() {
            // 16 kHz 를 못 여는 기기가 48 kHz 로 열렸다
            assertThat(MeetingAxis.toMeetingMs(48_000, 48_000, 0)).isEqualTo(1_000)
        }

        @Test
        fun `한 시간짜리 회의에서도 오차가 안 쌓인다`() {
            // 정수 샘플로 한 번에 나누므로 누적 오차가 없다
            val oneHourSamples = 16_000L * 3_600
            assertThat(MeetingAxis.toMeetingMs(oneHourSamples, 16_000, 0))
                .isEqualTo(3_600_000)
        }

        @Test
        fun `음수 입력을 거부한다`() {
            assertThatThrownBy { MeetingAxis.toMeetingMs(-1, 16_000, 0) }
                .isInstanceOf(IllegalArgumentException::class.java)
            assertThatThrownBy { MeetingAxis.toMeetingMs(0, 0, 0) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class SamplesOf {
        @Test
        fun `바이트를 둘로 나눈다`() {
            assertThat(MeetingAxis.samplesOf(3_200)).isEqualTo(1_600)
            assertThat(MeetingAxis.samplesOf(0)).isEqualTo(0)
        }

        @Test
        fun `홀수 바이트는 잘린 샘플이라 오류다`() {
            assertThatThrownBy { MeetingAxis.samplesOf(3) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Nested
    inner class LengthMs {
        private val t0 = Instant.parse("2026-07-13T00:00:00Z")

        private fun span(offsetMs: Long, startedAfterS: Long, lengthS: Long?) = MeetingAxis.SessionSpan(
            noteOffsetMs = offsetMs,
            startedAt = t0.plusSeconds(startedAfterS),
            endedAt = lengthS?.let { t0.plusSeconds(startedAfterS + it) },
            captureSpanSamples = null,
            sampleRate = null,
            endReason = null,
            leaseUntil = null,
        )

        @Test
        fun `순서와 상관없이 끝이 가장 늦은 세션의 끝이다`() {
            // 원점이 길이 합보다 늦게 굳은 옛 세션 뒤라 합(60초)보다 길다
            val spans = listOf(span(70_000, 100, 20), span(0, 0, 40))

            assertThat(MeetingAxis.lengthMs(spans)).isEqualTo(90_000)
        }

        @Test
        fun `열린 세션은 now 가 있으면 지금까지, 없으면 원점까지다`() {
            val spans = listOf(span(0, 0, 40), span(40_000, 100, null))

            assertThat(MeetingAxis.lengthMs(spans, t0.plusSeconds(130))).isEqualTo(70_000)
            assertThat(MeetingAxis.lengthMs(spans)).isEqualTo(40_000)
        }

        @Test
        fun `세션이 없으면 0 이다`() {
            assertThat(MeetingAxis.lengthMs(emptyList())).isZero()
        }
    }
}
