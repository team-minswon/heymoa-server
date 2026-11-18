# APP-1615 서비스 운영자 권한과 운영자 조회

## 운영자 판정

- 로그인 세션 사용자의 `users.email` 이 설정 `operator.emails`(환경 변수 `OPERATOR_EMAILS`, 쉼표로 여럿, 기본 `team.minswon@gmail.com`)에 있으면 운영자다.
- 대소문자·앞뒤 공백을 무시한다. 탈퇴한 계정(`deleted_at`)·없는 사용자는 운영자가 아니다. 목록이 비면 아무도 운영자가 아니다.
- 판정은 `OperatorAccessHandler`(core `user.application`) 한 곳이다. 옛 설정 `feedback.admin.emails`·`billing.operator-user-ids` 는 지웠다.
- 운영 배포는 기본값을 쓴다(`deploy/` 에 `OPERATOR_EMAILS` 없음).

## 보호 경로와 응답

- 운영자 전용 경로는 `/v1/admin/**`·`/v1/billing/operator/**` 이고, 목록은 `OperatorAccessInterceptor.OPERATOR_PATHS` 한 곳에 있다.
- 로그인하지 않은 요청: 다른 보호 경로와 같은 401.
- 운영자가 아닌 로그인 사용자: **이 서버에 없는 경로와 같은 404**(상태·본문 같음, `error.code` = `NOT_FOUND`). 인터셉터가 본문 변환·검증보다 먼저 가르므로 본문이 깨졌어도 400 이 아니라 404 다. `/v1/admin/` 아래 없는 경로도 같다.
- 결제 운영 명령 다섯과 문의 답변 서비스는 서비스 안에서도 판정을 한 번 더 한다(`NotOperatorException` → 같은 404).
- `/mcp` 쪽 권한은 이 판정과 무관하다.

## 조회 셋

목록 모두 커서는 `(createdAt, id)` 쌍이다. `afterCreatedAt` 과 `afterXxxId`(워크스페이스 사용량은 `afterId`)를 함께 보내고, 하나만 오면 처음부터다. `limit` 기본 100, 1~500.
응답의 `hasMore` 가 true 면 `nextCreatedAt`·`nextXxxId`(`nextId`)를 다음 요청에 그대로 넘긴다.

### `GET /v1/admin/users`

탈퇴하지 않은 사용자, 가입 최신순. 뜻은 재방문 메일 대상 선별 쿼리와 같다.

| 항목 | 뜻 |
|---|---|
| `userId`·`name`·`email`·`language`·`createdAt`·`firstRecordingAt` | `users` 의 값 |
| `lastLoginAt` · `lastActiveAt` | 로그인 세션 `created_at` · `updated_at` 의 최댓값 |
| `meetingCount` · `lastMeetingAt` | 그 사용자가 시작한 회의(`notes.meeting_started_by_user_id`, `meeting_started_at` 있음)의 수 · 마지막 시작 시각 |
| `workspaceCount` | 소속 워크스페이스 수 |
| `teamRecorded` | 소속 워크스페이스 어디에든 시작된 회의가 하나라도 있다 |
| `testWorkspaceMember` | 시험 워크스페이스(`app.metrics.test-workspace-ids`) 소속이다 |
| `emailMuted` | `notification_settings.mute_email` (행이 없으면 false) |
| `onboardingMailSentAt` | `onboarding_mail_schedules` 의 `status='SENT'` 인 `sent_at` |

### `GET /v1/admin/feedbacks`

전체 문의, 접수 최신순. 선택 인자 `answered`(true = 답한 것만, false = 답하지 않은 것만).
항목: `feedbackId`·`kind`·`message`·`createdAt`·`answer`·`answeredAt`·`answerSeenAt`, 문의한 사용자의 `userId`·`name`·`email`.

### `GET /v1/admin/workspaces/usage`

삭제 중이 아닌 워크스페이스, 생성 최신순. 워크스페이스와 멤버를 질의 둘로 읽고(멤버는 `workspace_id IN (쪽의 id)`), 사용량만 워크스페이스마다 계산한다.

| 항목 | 뜻 |
|---|---|
| `workspaceId`·`name`·`createdAt` | `workspaces` 의 값 |
| `usage` | `GET /v1/workspaces/{id}/billing/usage` 와 같은 계산·같은 모양. `RecordingUsageQueryHandler` 한 곳이 두 경로의 계산을 맡고 멤버 확인만 다르다(사용자 화면은 멤버, 이 조회는 운영자) |
| `members[]` | `userId`·`name`·`email`·`role`·`joinedAt`(워크스페이스 참여 시각), 참여 순. 탈퇴한 사용자는 없다 |

참여자별 이번 기간 녹음 분은 싣지 않는다. 사용량 장부(`billing_usage_sessions`)가 사용자별이 아니라 세션별이고, 기간이 워크스페이스마다 달라 따로 계산하면 `usage` 와 갈라질 수 있다.

## 감사 로그

운영자 조회마다 INFO `운영자 조회 완료: userId=…, target=…(, answered=…), count=…` 한 줄. 결제 운영 명령·문의 답변은 기존 완료 줄이 남는다.
이름·이메일·문의 내용·답변 본문은 싣지 않는다.
