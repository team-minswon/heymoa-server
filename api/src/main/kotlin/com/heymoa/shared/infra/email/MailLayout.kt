package com.heymoa.shared.infra.email

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import org.thymeleaf.context.Context
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

object MailLayout {
    const val SUBJECT_PREFIX = "[HeyMoa] "

    const val REQUIRED_NOTICE = "서비스 이용에 필요한 안내라 수신 설정과 관계없이 보내는 메일입니다."

    const val UNSUBSCRIBE_LABEL = "이 메일 받지 않기"

    const val SETTINGS_LABEL = "알림 설정"

    const val SITE_LINE = "HeyMoa · https://heymoa.app"
    const val NO_REPLY_NOTICE = "발신 전용 주소라 회신을 받지 않습니다."

    data class Text(
        val requiredNotice: String,
        val unsubscribeLabel: String,
        val settingsLabel: String,
        val noReplyNotice: String,
    )

    private val KO = Text(REQUIRED_NOTICE, UNSUBSCRIBE_LABEL, SETTINGS_LABEL, NO_REPLY_NOTICE)
    private val EN = Text(
        requiredNotice = "This is a service notice, so it's sent regardless of your email settings.",
        unsubscribeLabel = "Stop these emails",
        settingsLabel = "Notification settings",
        noReplyNotice = "This address doesn't receive replies.",
    )

    fun text(language: Language): Text = when (language) {
        Language.KO -> KO
        Language.EN -> EN
    }

    const val SHORT_NOTICE_MAX_LENGTH = 60

    fun context(
        preheader: String,
        actionLabel: String?,
        actionUrl: String?,
        footer: MailFooter,
        afterAction: String? = null,
        language: Language = Language.KO,
    ): Context {
        afterAction?.let { requireOneSentence(it, "afterAction") }
        require((actionLabel == null) == (actionUrl == null)) { "버튼 문구와 주소는 함께 있거나 함께 없어야 합니다" }
        val text = text(language)
        return Context().apply {
            setVariable("lang", language.code)
            setVariable("preheader", preheader)
            setVariable("actionLabel", actionLabel)
            setVariable("actionUrl", actionUrl)
            setVariable("afterAction", afterAction)
            setVariable("footerLines", footerLines(footer, text))
            setVariable("unsubscribeUrl", (footer as? MailFooter.Optional)?.unsubscribeUrl)
            setVariable("unsubscribeLabel", text.unsubscribeLabel)
            setVariable("settingsUrl", (footer as? MailFooter.Optional)?.settingsUrl)
            setVariable("settingsLabel", text.settingsLabel)
        }
    }

    private fun footerLines(footer: MailFooter, text: Text): List<String> = when (footer) {
        MailFooter.Required -> listOf(text.requiredNotice, text.noReplyNotice)
        is MailFooter.Optional -> listOf(footer.kindNotice, text.noReplyNotice)
        is MailFooter.OnBehalf -> footer.lines
    }

    fun textFooter(footer: MailFooter, language: Language = Language.KO): String {
        val text = text(language)
        val links = (footer as? MailFooter.Optional)?.let {
            listOf("${text.settingsLabel}: ${it.settingsUrl}", "${text.unsubscribeLabel}: ${it.unsubscribeUrl}")
        }
        return (listOf("---") + footerLines(footer, text) + links.orEmpty() + SITE_LINE).joinToString("\n")
    }

    internal fun requireOneSentence(value: String, name: String) {
        require(value.isNotBlank() && value.length <= SHORT_NOTICE_MAX_LENGTH) {
            "$name 은 ${SHORT_NOTICE_MAX_LENGTH}자 이하 한 문장이어야 합니다: $value"
        }
        require(value.none { it == '\n' || it == '\r' }) { "$name 에 줄바꿈이 있습니다" }
        require(!SENTENCE_END.containsMatchIn(value.trimEnd().dropLast(1))) {
            "$name 은 한 문장이어야 합니다: $value"
        }
    }

    fun at(instant: Instant, language: Language = Language.KO): String {
        val at = instant.atZone(SERVICE_ZONE)
        if (language == Language.EN) return at.format(if (at.minute == 0) EN_AT_HOUR else EN_AT) + " KST"
        val meridiem = if (at.hour < 12) "오전" else "오후"
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        val day = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
        return "${at.monthValue}월 ${at.dayOfMonth}일($day) $meridiem ${hour}시$minute"
    }

    fun date(instant: Instant, language: Language): String = when (language) {
        Language.KO -> at(instant).substringBefore(") ") + ")"
        Language.EN -> instant.atZone(SERVICE_ZONE).format(EN_DATE)
    }

    private val EN_AT = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)
    private val EN_AT_HOUR = DateTimeFormatter.ofPattern("EEE, MMM d, h a", Locale.US)
    private val EN_DATE = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

    private val SENTENCE_END = Regex("""[.!?。]""")
}

sealed interface MailFooter {
    data object Required : MailFooter

    data class Optional(val unsubscribeUrl: String, val settingsUrl: String, val kindNotice: String) : MailFooter {
        init {
            MailLayout.requireOneSentence(kindNotice, "kindNotice")
        }
    }

    data class OnBehalf(val lines: List<String>) : MailFooter
}
