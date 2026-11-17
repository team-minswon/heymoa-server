package com.heymoa.shared.application

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.MailKind

object WebLinks {
    fun note(baseUrl: String, workspaceId: String, noteId: String): String = "$baseUrl/w/$workspaceId/notes/$noteId"

    fun notificationSettings(baseUrl: String): String = "$baseUrl/settings/notifications"

    fun myPayments(baseUrl: String): String = "$baseUrl/settings/payments"

    fun workspacePlans(baseUrl: String, workspaceId: String): String = "$baseUrl/w/$workspaceId?settings=billing"

    fun inquiry(baseUrl: String, feedbackId: String): String = "$baseUrl/inquiries/$feedbackId"

    fun invite(baseUrl: String, token: String): String = "$baseUrl/invite?token=$token"

    fun termsRefund(baseUrl: String, language: Language): String = when (language) {
        Language.KO -> "$baseUrl/terms#section-13"
        Language.EN -> "$baseUrl/en/terms#section-13"
    }

    fun fromMail(url: String, kind: MailKind): String {
        val separator = if ('?' in url) '&' else '?'
        return "$url${separator}utm_source=heymoa&utm_medium=email&utm_campaign=${kind.utmCampaign}"
    }
}
