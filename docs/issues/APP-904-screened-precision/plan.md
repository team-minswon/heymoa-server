# 정밀 판정 버림 사유 기록 구현 계획

- 이슈: [APP-904](https://linear.app/minswon/issue/APP-904)
- spec: docs `docs/app-904/screened-precision:projects/_미분류/spec/APP-904/spec.md` @ `e25256e`
- 프로젝트 브랜치: 없음. 독립 운영 수정이며 레포 AGENTS.md의 dev PR 절차를 따른다.
- APP 브랜치: `feature/app-904-screened-precision` ← `origin/dev`
- 병합: 검증·리뷰·계약 미러 반영 후 dev로 squash PR 병합
- 검증: `./gradlew spotlessCheck build`

## spec 검토 결과

| 관점 | 확인한 근거 |
|---|---|
| 계약 | AI apply_request가 보내는 문자열과 서버 enum 비교에서 정밀 판정 사유만 빠져 있다. OpenAPI fixture는 이전 필터 사유도 빠져 있어 현재 enum과 함께 맞춘다. |
| 실측 | CloudWatch의 해당 run에서 screened_precision과 정상 PROCESSED를 확인했다. |
| 경계 | 요청 DTO의 UNKNOWN fallback, StartTranscriptAnalysisRunHandler의 문자열 저장, 저장 IT와 노출 enum 계약 검사를 확인했다. DB는 문자열 배열이므로 마이그레이션이 없다. |
| 되돌리기 | 커밋 revert 및 직전 SHA 배포로 복구할 수 있다. 저장된 원래 사유는 남는다. |
| 사용자 결정 | 사용자가 해당 누락 개선, 병합, 배포까지 요청했다. 열린 질문이 없다. |

## 건드리는 것

- TranscriptAnalysisDropReason: 정밀 판정 사유 추가
- InternalTranscriptAnalysisControllerDocsTest: 필터 사유 요청 회귀 테스트 확장
- ApplyTranscriptAnalysisRunServiceIT: 원래 사유 저장 회귀 테스트 확장
- ExposedEnumContractTest와 proposal-schemas.yml: 노출 계약 목록 갱신

## 순서

### 1. 회귀 확인과 사유 추가

기존 필터 사유 요청 테스트에 정밀 판정 사유를 추가해 수정 전 UNKNOWN 변환 실패를 확인한다. enum 및 저장 테스트·계약 목록을 갱신한다. 해당 DocsTest와 IT를 실행한다. 변경 커밋 revert로 복구한다.

### 2. 계약 미러와 병합·배포

`./gradlew clean openapi3`로 생성 후 docs 미러 차이를 확인한다. internal 전용 enum 변경이 public web 계약에 영향을 주지 않는지 확인한다. docs를 먼저 반영하고 server PR을 병합한다. CI 이미지가 생성되면 병합 SHA로 deploy.yml을 실행해 실제 ECS 이미지와 안정화를 확인한다.

## 마지막 관문

커밋 전 `./gradlew spotlessCheck build` 전체 실행과 `codex exec review --base origin/dev`를 수행한다. base가 변경되면 새 base에서 필요한 검증을 다시 실행한다.

## 안 하는 것

AI 모델·판정 규칙 수정과 과거 UNKNOWN 기록 복구는 제외한다.
