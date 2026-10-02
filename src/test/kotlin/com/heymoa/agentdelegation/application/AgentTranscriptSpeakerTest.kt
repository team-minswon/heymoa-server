package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.GetAgentMeetingTranscriptService.Companion.speakerOf
import com.heymoa.transcription.application.dto.TranscriptSegmentProjection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 화면(web `speaker-identity`·회의록 복사)과 같은 화자 규칙. 규칙이 갈리면 에이전트와 화면이 같은 발화를 다른 사람의 말로 읽는다. */
class AgentTranscriptSpeakerTest {
    private val names = mapOf("P-MINSU" to "김민수", "P-GUEST" to "이상호 멘토님")

    @Test
    fun `발화에 직접 붙인 참석자가 라벨의 참석자보다 먼저다`() {
        val segment = segment(label = "A", assigned = "P-GUEST")

        assertThat(speakerOf(segment, mapOf("A" to "P-MINSU"), names)).isEqualTo("이상호 멘토님")
    }

    @Test
    fun `직접 지정이 없으면 라벨에 붙인 참석자 이름이다`() {
        assertThat(speakerOf(segment(label = "A"), mapOf("A" to "P-MINSU"), names)).isEqualTo("김민수")
    }

    /** 「참석자 아님」으로 확정한 라벨(지정이 `null`)과 아직 아무도 안 붙은 라벨 둘 다 이름이 없다. */
    @Test
    fun `라벨에 아무도 안 붙었으면 화자 라벨이다`() {
        assertThat(speakerOf(segment(label = "A"), mapOf("A" to null), names)).isEqualTo("화자 A")
        assertThat(speakerOf(segment(label = "B"), mapOf("A" to "P-MINSU"), names)).isEqualTo("화자 B")
    }

    @Test
    fun `화자 분리 전에는 라벨을 내보내지 않는다`() {
        assertThat(speakerOf(segment(label = "A"), null, names)).isNull()
        assertThat(speakerOf(segment(label = null), mapOf("A" to "P-MINSU"), names)).isNull()
    }

    @Test
    fun `직접 지정은 화자 분리 전에도 이름이다`() {
        assertThat(speakerOf(segment(label = null, assigned = "P-MINSU"), null, names)).isEqualTo("김민수")
    }

    @Test
    fun `이름을 못 찾는 참석자는 라벨로 물러난다`() {
        assertThat(speakerOf(segment(label = "A", assigned = "P-GONE"), mapOf("A" to "P-GONE"), names))
            .isEqualTo("화자 A")
    }

    private fun segment(label: String?, assigned: String? = null) =
        TranscriptSegmentProjection("S1", "T1", 1, "발화", 0, 100, label, assigned)
}
