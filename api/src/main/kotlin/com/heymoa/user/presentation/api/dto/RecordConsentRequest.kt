package com.heymoa.user.presentation.api.dto

import com.heymoa.user.domain.ConsentDocumentType
import com.heymoa.user.domain.ConsentVersion
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

data class RecordConsentRequest(@field:NotEmpty @field:Size(max = 10) @field:Valid val consents: List<ConsentItem>) {
    data class ConsentItem(
        val documentType: ConsentDocumentType,
        @field:NotBlank @field:Size(max = ConsentVersion.MAX_VERSION_LENGTH) val version: String,
    ) {
        fun toDomain() = ConsentVersion(documentType, version)
    }
}
