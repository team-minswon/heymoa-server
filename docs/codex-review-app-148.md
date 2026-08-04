# APP-148 codex 게이트 기록 (통합 → dev)

`codex exec review --base dev`. 서브 PR(#134·#135·#139·#140)은 각자 GitHub `@codex` 리뷰를
받았고, 이 문서는 **통합 브랜치를 dev에 올리는 PR #142**의 회차만 담는다. 3회차, P1 2건·P2 1건
전부 반영. 3회차 클린.

## R1 — P1 1건, P2 1건

### 1. [P1] 프로덕션 배포에 SES가 전달되지 않는다 (deploy/app/compose.yml) — 반영

`INVITATION_EMAIL_ENABLED`가 compose 환경변수에 없고 prod 설정에도 재정의가 없어 기본값
`false`로 남는다. 초대는 만들어지는데 메일만 안 가는, **배포 후에야 알아챌** 종류의 결함이다.
SES SDK가 읽을 AWS 자격증명도 배선돼 있지 않았다.

**반영:** `INVITATION_EMAIL_ENABLED`·`AWS_ACCESS_KEY_ID`·`AWS_SECRET_ACCESS_KEY`를 compose에
넘기고 배포 README의 필수 키 표에 "셋이 함께 있어야 발송된다"를 적었다. SES가 샌드박스인
동안은 인증되지 않은 수신자에게 거부되므로 기본값은 `false`로 둔다.

### 2. [P2] 계약 미러를 옛 폴더에 넣었다 (docs repo) — 반영

계약은 2026-08-02에 `develop/MVP1/contracts/` → `develop/MVP2/contracts/`로 옮겨졌는데
MVP1에 넣었다. **pr-flow 스킬이 "깊은 경로를 외우지 말고 INDEX.md로 확인하라, 또 옮겨질 수
있다"고 경고한 바로 그 함정이다** — MVP1의 api-registry를 먼저 읽고 그 옆 경로를 썼다.

**반영:** MVP1 편집을 되돌리고(그 폴더는 "MVP1 종료 시점 기록으로 동결, 소급 수정 금지")
MVP2에 반영했다. docs `344d40c`.

## R2 — P1 1건

### 1. [P1] lower(email) 유니크 인덱스가 기존 데이터에서 실패할 수 있다 (V21) — 반영

케이스만 다른 계정이 이미 있으면 `uk_users_email_lower`와 PENDING 유니크 생성이 중복 키로
실패해 Flyway가 기동을 막는다.

확인한 것: 그런 행이 생길 경로는 없다. 로그인은 `(provider, accountId)`로 사용자를 찾지
이메일로 찾지 않고(`OAuth2LoginService`), 구글 계정 이메일은 케이스를 구분하지 않는다.
**그러나 스키마가 그것을 강제한 적은 없다** — 기존 `uk_users_email`은 정확 일치라
케이스 변형 행을 막지 못한다. 마이그레이션 주석은 이 확인되지 않은 전제를 "기존 데이터 충돌
없음"이라고 **사실처럼 적어 두었다.** 그것이 실제 결함이었다.

**반영:** 인덱스 생성 전에 충돌을 검출해 어떤 이메일이 걸렸는지 알려주고 멈추는 블록을 넣었다.
계정 병합은 사람이 판단할 일이라 자동으로 고치지 않는다. 주석의 단언도 "위 블록이 확인한다"로
바꿨다.

## R3 — 클린

"변경된 초대 이메일·토큰 수락 흐름과 데이터 마이그레이션을 검토했으며, 명확하고 재현 가능한
결함은 확인되지 않았습니다."

## dev 병합 충돌 (리뷰와 별개)

브랜치를 딴 뒤 dev가 APP-347·APP-357을 받아 충돌했다. 머지 커밋 `88e076f`에서 해소:

- **마이그레이션 번호 충돌** — APP-347의 `V20__session_rotation_grace`가 선점해 Flyway가
  "version 20이 둘"로 컨텍스트 로딩을 통째로 실패시켰다(59개 테스트 클래스 동반 실패).
  초대 마이그레이션을 **V21**로 올렸다. 규칙(`data-migration.md`)이 "브랜치를 파기 전에
  origin/dev 최댓값을 확인하라"고 적어 둔 이유가 이것이다 — 긴 통합 브랜치는 그 사이에도
  선점당한다.
- **테스트 층 재편** — APP-357이 준비 코드를 공용 `Fixtures`로 모으고 파일별 `saveUser`를
  걷어냈다. 만료 검증(`jdbcTemplate`)·발송 검증(`RecordingInvitationEmailSender`)을 새 구조
  위에 다시 얹었다.
- **E2E → 인수 테스트 이관** — dev가 지운 `WorkspaceInvitationControllerE2eTest`의 미가입자
  시나리오를 새 층 규약대로 `InvitationEmailAcceptanceTest`로 옮기고 `WorkspaceSteps`에
  `토큰으로_초대를_수락한다`를 더했다.
