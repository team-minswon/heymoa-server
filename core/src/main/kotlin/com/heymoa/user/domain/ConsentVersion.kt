package com.heymoa.user.domain

enum class ConsentDocumentType { PRIVACY, TERMS }

data class ConsentVersion(val documentType: ConsentDocumentType, val version: String) {
    companion object {
        const val MAX_VERSION_LENGTH = 40
    }
}

data class ConsentStatus(val documentType: ConsentDocumentType, val currentVersion: String, val agreed: Boolean)
