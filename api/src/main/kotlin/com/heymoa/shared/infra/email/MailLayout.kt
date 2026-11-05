package com.heymoa.shared.infra.email

import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import org.thymeleaf.context.Context
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * 모든 메일이 함께 쓰는 틀 `templates/email/layout.html` 의 값입니다(APP-1304). 종류별 템플릿은 본문 자리만 채우고,
 * 로고·버튼 하나·버튼 아래 한 문장·푸터·다크 모드·숨김 미리보기 문구는 레이아웃이 그립니다.
 * 사람이 시작한 회의 결과·공유 메일도 같은 틀을 쓰되 푸터는 [MailFooter.OnBehalf] 이고 제목 접두어를 붙이지 않습니다(APP-1327).
 *
 * 레이아웃이 읽는 값은 [context] 가 넣는 것뿐입니다 — 홍보·재방문 권유 문구를 실을 자리를 두지 않습니다.
 *
 * 문구는 메일의 언어([Language])마다 한 벌입니다(APP-1509). 아래 상수는 한국어판이고 영어판은 [Text] 가 갖습니다. 종류별 메일도
 * 같은 모양으로 언어마다 문구를 두고 템플릿에는 변수로만 넘깁니다 — 템플릿에 한 언어의 글을 박지 않습니다.
 */
object MailLayout {
    /** 시스템 메일 제목 접두어. 회의 결과·공유 메일 제목은 요청자가 정한 그대로입니다. */
    const val SUBJECT_PREFIX = "[HeyMoa] "

    const val REQUIRED_NOTICE = "서비스 이용에 필요한 안내라 수신 설정과 관계없이 보내는 메일입니다."

    /** 서비스 알림 메일이라 광고 메일 관행인 「수신거부」를 쓰지 않는다. 끄는 범위는 누른 뒤 확인 화면이 알려 준다. */
    const val UNSUBSCRIBE_LABEL = "이 메일 받지 않기"

    /** 선택 메일 푸터에서 설정 > 알림 탭으로 가는 링크 문구(APP-1346). */
    const val SETTINGS_LABEL = "알림 설정"

    /** 모든 메일 푸터 맨 아래 사이트 한 줄의 평문(APP-1404). HTML 은 「HeyMoa · heymoa.app」 링크다. */
    const val SITE_LINE = "HeyMoa · https://heymoa.app"
    const val NO_REPLY_NOTICE = "발신 전용 주소라 회신을 받지 않습니다."

    /** 틀이 쓰는 문구 한 벌. */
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

    /** 버튼 아래 문장과 푸터 종류 설명의 길이 상한. 한 문장 안내면 충분하고, 넘으면 홍보 자리가 됩니다(APP-1323). */
    const val SHORT_NOTICE_MAX_LENGTH = 60

    /**
     * [afterAction] 은 버튼 아래 흐린 글씨 한 문장입니다(예: 자동 종료 안내의 「종료된 회의에는 이어서 녹음할 수 없습니다.」).
     * 없으면 자리 자체를 그리지 않습니다. [actionUrl] 이 없으면 버튼을 그리지 않습니다(첨부만 보내는 회의록 공유).
     */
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

    /** 평문 본문 끝에 붙는 푸터. HTML 푸터와 같은 문구·같은 순서입니다. */
    fun textFooter(footer: MailFooter, language: Language = Language.KO): String {
        val text = text(language)
        val links = (footer as? MailFooter.Optional)?.let {
            listOf("${text.settingsLabel}: ${it.settingsUrl}", "${text.unsubscribeLabel}: ${it.unsubscribeUrl}")
        }
        return (listOf("---") + footerLines(footer, text) + links.orEmpty() + SITE_LINE).joinToString("\n")
    }

    /** 줄바꿈 없이, 문장 끝 부호가 끝에 하나뿐인 짧은 한 문장. 종류별 메일 코드가 넘기는 상수라 어기면 코드 버그입니다. */
    internal fun requireOneSentence(value: String, name: String) {
        require(value.isNotBlank() && value.length <= SHORT_NOTICE_MAX_LENGTH) {
            "$name 은 ${SHORT_NOTICE_MAX_LENGTH}자 이하 한 문장이어야 합니다: $value"
        }
        require(value.none { it == '\n' || it == '\r' }) { "$name 에 줄바꿈이 있습니다" }
        require(!SENTENCE_END.containsMatchIn(value.trimEnd().dropLast(1))) {
            "$name 은 한 문장이어야 합니다: $value"
        }
    }

    /**
     * `10월 23일(금) 오후 4시 20분`(KST). 정각이면 분을 생략한다. 날짜를 사람이 세지 않게 요일까지 적는다.
     * 영어판은 `Fri, Oct 23, 4:20 PM KST` 다 — 시각은 서울 기준 그대로이고, 다른 시간대의 사람이 제 시각으로 읽지 않게 끝에 시간대를 적는다.
     */
    fun at(instant: Instant, language: Language = Language.KO): String {
        val at = instant.atZone(SERVICE_ZONE)
        if (language == Language.EN) return at.format(if (at.minute == 0) EN_AT_HOUR else EN_AT) + " KST"
        val meridiem = if (at.hour < 12) "오전" else "오후"
        // 12시간제에서 자정과 정오는 둘 다 12다
        val hour = if (at.hour % 12 == 0) 12 else at.hour % 12
        val minute = if (at.minute == 0) "" else " ${at.minute}분"
        val day = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.KOREAN)
        return "${at.monthValue}월 ${at.dayOfMonth}일($day) $meridiem ${hour}시$minute"
    }

    /** 영어판 날짜(요일·월·일). [at] 의 날짜 부분이고 문의 답변의 접수 날짜가 쓴다. */
    fun date(instant: Instant, language: Language): String = when (language) {
        Language.KO -> at(instant).substringBefore(") ") + ")"
        Language.EN -> instant.atZone(SERVICE_ZONE).format(EN_DATE)
    }

    private val EN_AT = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)
    private val EN_AT_HOUR = DateTimeFormatter.ofPattern("EEE, MMM d, h a", Locale.US)
    private val EN_DATE = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

    private val SENTENCE_END = Regex("""[.!?。]""")
}

/**
 * 필수 메일(초대)은 끌 수 없음을 적고 설정·수신거부 링크를 두지 않습니다 — 받는 사람이 가입자가 아닐 수 있습니다.
 * 선택 메일은 무슨 메일인지 한 문장([kindNotice], 예: 「중지된 회의를 알려 드리는 HeyMoa 메일입니다.」)과 알림 설정 링크·수신거부
 * 링크를 둡니다. 수신거부 링크에는 UTM 을 붙이지 않고, 알림 설정 링크([settingsUrl], web 리다이렉트 라우트)에는 붙입니다(APP-1346).
 */
sealed interface MailFooter {
    data object Required : MailFooter

    data class Optional(val unsubscribeUrl: String, val settingsUrl: String, val kindNotice: String) : MailFooter {
        init {
            MailLayout.requireOneSentence(kindNotice, "kindNotice")
        }
    }

    /**
     * 사람이 시작한 메일(회의 결과·회의록 공유). 누가 보냈고 회신이 그 사람에게 간다는 문장([lines])만 적습니다 —
     * 회신을 받으므로 「발신 전용」 안내가 없고, 받는 사람이 외부인일 수 있어 수신거부 링크도 없습니다.
     */
    data class OnBehalf(val lines: List<String>) : MailFooter
}
