package com.heymoa.user.domain

/** 로그인할 때 받는 필수 동의 문서. 마케팅 같은 선택 동의는 여기 없다. */
enum class ConsentDocumentType { PRIVACY, TERMS }

/** 문서 한 판. 동의 기록의 단위이고, 같은 값으로 다시 동의해도 기록은 하나다. */
data class ConsentVersion(val documentType: ConsentDocumentType, val version: String) {
    companion object {
        const val MAX_VERSION_LENGTH = 40
    }
}

/** 지금 판에 동의했나. [agreed] 가 false 면 화면이 다시 동의를 받는다. */
data class ConsentStatus(val documentType: ConsentDocumentType, val currentVersion: String, val agreed: Boolean)
