package com.heymoa.contextclassification.application

import org.springframework.stereotype.Component
import java.text.Normalizer

/**
 * 명제 content 의 상한은 코드포인트 하나다. 토큰 예산은 ai 가 자기 토크나이저로 세므로 서버가
 * 같은 것을 다시 세지 않는다 (APP-543).
 */
@Component
class ContextCandidateContentValidator {
    operator fun invoke(content: String): String {
        val normalized = Normalizer.normalize(content, Normalizer.Form.NFC)
        if (normalized.isEmpty()) throw ContextApplyInvalidException(ContextApplyRejectReason.CONTENT_EMPTY)
        if (normalized.codePointCount(0, normalized.length) > MAX_CODE_POINTS) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.CONTENT_LENGTH_EXCEEDED)
        }
        return normalized
    }

    companion object {
        const val MAX_CODE_POINTS = 500
    }
}
