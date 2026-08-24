package com.heymoa.contextclassification.application

import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import org.springframework.stereotype.Component
import java.text.Normalizer

@Component
class ContextCandidateContentValidator {
    operator fun invoke(content: String): String {
        val normalized = Normalizer.normalize(content, Normalizer.Form.NFC)
        if (
            normalized.isEmpty() ||
            normalized.codePointCount(0, normalized.length) > MAX_CODE_POINTS ||
            ENCODING.countTokens(normalized) > MAX_TOKENS
        ) {
            throw ContextApplyInvalidException()
        }
        return normalized
    }

    companion object {
        private const val MAX_CODE_POINTS = 500
        private const val MAX_TOKENS = 512
        private val ENCODING =
            Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.O200K_BASE)
    }
}
