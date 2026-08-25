package com.heymoa.contextclassification.domain

import java.text.Normalizer

/**
 * 후보 하나의 "의미"를 가르는 키다. kind 와 NFC 정규화한 content 가 같으면 같은 의미로 본다.
 *
 * 쓰기 경로(`ContextApplyValidator`)와 읽기 경로(`ContextOperationOutboxDecoder`)가 반드시 같은
 * 기준을 봐야 한다. 둘이 따로 구현했을 때 쓰기는 통과시키고 읽기는 거절해서, 원장에는 들어갔는데
 * outbox 가 영구 격리되고 후보 변경 이벤트가 영영 발행되지 않았다.
 */
data class ContextCandidateSemanticKey(val kind: ContextCandidateKind, val normalizedContent: String) {
    companion object {
        fun of(kind: ContextCandidateKind, content: String): ContextCandidateSemanticKey =
            ContextCandidateSemanticKey(kind, Normalizer.normalize(content, Normalizer.Form.NFC))

        /** 한 연산이 여러 후보를 낼 때(RESOLVE 결과) 의미가 겹치는 것이 있으면 true 다. */
        fun hasDuplicate(keys: List<ContextCandidateSemanticKey>): Boolean = keys.toSet().size != keys.size
    }
}
