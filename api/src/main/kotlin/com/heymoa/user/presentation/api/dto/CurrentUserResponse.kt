package com.heymoa.user.presentation.api.dto

import com.heymoa.user.application.dto.CurrentUserResult
import com.heymoa.user.domain.ConsentDocumentType
import com.heymoa.user.domain.ConsentStatus

/** `GET /v1/users/me`. 로그인 세션 응답의 사용자([CurrentUserInfoResponse])와 달리 동의 상태를 싣는다. */
data class CurrentUserResponse(
    val userId: String,
    val name: String,
    val email: String,
    val image: String?,
    /** 화면 언어 `ko`·`en`. 고르지 않았으면 null(PRO-65) */
    val language: String?,
    /** 필수 문서 중 하나라도 지금 버전에 동의하지 않았으면 true. 화면은 동의를 받고 `POST /v1/users/me/consents` 를 부른다. */
    val consentRequired: Boolean,
    val consents: List<ConsentStatusResponse>,
) {
    companion object {
        fun from(result: CurrentUserResult): CurrentUserResponse = CurrentUserResponse(
            userId = result.user.userId,
            name = result.user.name,
            email = result.user.email,
            image = result.user.image,
            language = result.user.language?.code,
            consentRequired = result.consents.any { !it.agreed },
            consents = result.consents.map(ConsentStatusResponse::from),
        )
    }
}

data class ConsentStatusResponse(
    val documentType: ConsentDocumentType,
    val currentVersion: String,
    val agreed: Boolean,
) {
    companion object {
        fun from(status: ConsentStatus) =
            ConsentStatusResponse(status.documentType, status.currentVersion, status.agreed)
    }
}
