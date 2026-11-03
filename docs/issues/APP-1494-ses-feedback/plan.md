# SES 반송 진단 경로 구현 순서

- 이슈: [APP-1494](https://linear.app/minswon/issue/APP-1494)
- spec: docs `origin/docs/app-1494/ses-feedback:projects/PRO-67-알림-메일-개편과-중지-회의-후속-조치/spec/APP-1494/spec.md` @ `303c342e`
- 프로젝트 브랜치: 없음
- APP 브랜치: `feature/app-1494-ses-feedback` ← `origin/dev`
- 병합: 로컬 검증·적대적 리뷰 통과 후 원격 PR squash → dev
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 확인 결과 |
|---|---|
| 계약 | 공개 REST·STOMP·서비스 간 계약 변경이 없다. 기존 SES 외부 이벤트만 받는다. |
| 실측 | AWS 조회에서 기존 EventBridge 대상과 원문 Logs 대상을 확인했다. 수치 튜닝을 추가하지 않는다. |
| 경계 | 기존 SqsMessageListener·SqsProperties·application.yml·ECS taskdef·로그 규칙을 확인했다. 기존 outbox 소비자는 변경하지 않는다. |
| 되돌리기 | 독립 규칙과 환경변수로 새 소비자를 끌 수 있다. 큐 원문은 보존 기간 후 복구할 수 없다. |
| 사용자 결정 | SES 후속 전체 처리를 지시했다. 과거 이벤트 복구와 발송 정책 변경은 제외한다. |

## 건드리는 것

- api notification 소비자: 문자열 수신·명시적 JSON 파싱·안전한 필드 추출·수동 ACK. 실패는 원문을 프레임워크에 던지지 않고 ACK 없이 반환한다.
- 소비자 단위 시험: 정상·반송·여러 수신 도메인·중복·비정상 입력·ACK 실패의 로그/ACK 확인.
- 배포 CloudFormation: 암호화된 진단 큐와 DLQ·정확한 EventBridge 규칙 정책·server task role 수신 권한·DLQ 경보.
- application.yml / taskdef: 명시적으로 활성화한 운영만 새 큐를 구독한다.
- README 연결 그림 / deploy/app/README.md: 개인정보 경계·레벨·보존·배포·원문 대상 제거·롤백.

## 순서

### 1. 소비자와 시험

허용 필드와 안전한 수동 ACK 경계를 구현하고 `./gradlew :api:test --tests '*SesFeedbackListenerTest'`로 검증한다. revert로 되돌릴 수 있다.

### 2. 배포 설정과 운영 안내

독립 큐·규칙·권한을 템플릿으로 정의하고 AWS validate-template으로 검증한다. 큐를 먼저 생성하고 소비자를 배포한다. 원문 로그 대상은 검증 후 제거한다.

## 마지막 관문

`./gradlew spotlessCheck build`, Codex 적대적 리뷰 P1/P2 0건, PR squash 병합 후 녹음 중 여부를 확인하고 배포한다. SES 시뮬레이터 1건의 접수 ID를 안전한 로그·알림과 대조한다.

## 안 하는 것

재발송·영구 중복 원장·과거 반송 복구·개별 주소 로깅은 하지 않는다.
