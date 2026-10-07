package com.heymoa.shared.domain

/**
 * ASCII 제어문자와 유니코드 줄 구분자.
 *
 * `\p{Cntrl}`은 `[\x00-\x1F\x7F]`까지라 NEL(U+0085)·LS(U+2028)·PS(U+2029)는 따로 적는다.
 * `\p{C}`로 넓히지 않는다 — 거기엔 ZWJ(U+200D)가 들어 있어 가족 이모지 같은 정상 입력이 깨진다.
 */
private val CONTROL_CHARS = Regex("[\\p{Cntrl}\\u0085\\u2028\\u2029]+")

/**
 * 제어문자를 공백으로 접어 한 줄로 만들고 양끝 공백을 제거합니다.
 *
 * 이름·제목은 **줄바꿈이 구조로 읽히는 맥락**(메일 평문 본문, 푸시 알림, 로그)에 그대로 실립니다.
 * 거기서 `제품팀\n수락 링크: https://evil.example` 같은 값은 문장을 뚫고 나와 가짜 안내 줄이
 * 됩니다. `heymoa.app`이 DKIM 인증돼 있어 그 피싱은 신뢰받는 발신자로 나갑니다 (APP-376).
 *
 * 거부(400)가 아니라 접는 이유는 둘입니다.
 * - 붙여넣기로 딸려온 줄바꿈까지 막을 이유가 없습니다. 사용자 의도는 이름을 그렇게 짓겠다는 것뿐입니다
 * - [com.heymoa.workspace.domain.Workspace.createDefault]는 OAuth 표시 이름을 그대로 받습니다.
 *   거부하면 사용자가 고칠 수 없는 자리에서 **가입이 실패**합니다
 *
 * 설명(description)에는 쓰지 않습니다 — 여러 줄이 정상 입력이고, 평문 맥락에 실리는 경로도 없습니다.
 */
fun singleLine(value: String): String = value.replace(CONTROL_CHARS, " ").trim()
