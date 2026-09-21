package com.heymoa.analysis.infra.ai

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonMapperBuilder

class MeetingAnalysisRequestReaderTest {
    private val reader = MeetingAnalysisRequestReader(jacksonMapperBuilder().findAndAddModules().build())

    @Test
    fun `보관한 요청 본문을 못 읽으면 AI 거절이 아니라 불변식 위반이고 본문은 메시지에 남지 않습니다`() {
        for (stored in listOf("""{"requestId":"비밀""", """{"requestId":"비밀 요청","inputs":{}}""")) {
            assertThatThrownBy { reader.read(stored) }
                .isInstanceOf(IllegalStateException::class.java)
                .hasMessageNotContaining("비밀")
        }
    }
}
