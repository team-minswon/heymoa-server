# APP-459 Task 6 생성 계약 handoff

검증 기준 server owner branch: `feature/app-459/candidate-revision-delivery`

## 산출물

- REST 생성 계약: `build/api-spec/openapi3.yml`
- REST 생성물 SHA-256: `87fade9c0a86441fca150501e03de436306de4e46364f804ccd084a862c56edc`
- AsyncAPI 수기 원본: `asyncapi.yml`
- AsyncAPI SHA-256: `bd1c564fab4d16855063ea597c97eedbd68cf05c8c6991f8c6397a3fe7b9a992`
- 생성 시점 server HEAD: `cac3d17b4eeaf261703d3577366258d27b46da3a`

OpenAPI에는 `/v1/notes/{noteId}/context-candidates`와
`/v1/notes/{noteId}/context-candidates/{candidateId}/revisions` 두 public 조회 경로가
포함됩니다. 생성물은 `ContextCandidateRevision`의 status/closeReason `oneOf` 세 분기,
`revisionSource=LIVE`, RESOLVE result의 `operation=RESOLVE`, NFC·500 code point·512-token
content 설명, `ContextClassificationAppliedRange`의 두 saturation 설명을 보존합니다.

Web은 이 파일에서 `/internal/**` 경로를 제거한 사본만 `openapi3.yml`로 미러하고 orval을
실행합니다. `asyncapi.yml`은 생성·orval 입력이 아니며, 두 Note topic payload와 best-effort
WebSocket + REST recovery/dedup 계약을 수기 대조합니다.

## 검증 결과

- `./gradlew openapi3 -x test --no-daemon`: exit 0. `normalizeOpenApi3` 포함.
- `npx --yes @asyncapi/cli validate asyncapi.yml`: exit 0. 오류/경고 0, AsyncAPI 3.1 권고 정보 1건.
- fresh `clean openapi3`의 XML: 197 suites 중 failure/error suite 1개이며,
  `FlacEncoderIT` 홀수 1-byte 입력의 기존 ffmpeg 8.0 exit 69 환경 의존 실패만 포함합니다.
- 계약 테스트 XML: `OpenApi3NormalizerTest` 13/13, `ContextCandidateControllerDocsTest` 4/4,
  `ExposedEnumContractTest` 1/1, failures/errors 0. 테스트 worker가 UI 중단으로 종료되어 이 묶음의
  Gradle process exit code 자체는 보존되지 않았지만 XML은 모두 녹색입니다.
- Task 5 최종 gate와 `spotlessCheck`는 Task 5 commit에서 exit 0으로 확인했습니다.

## 소유권과 다음 단계

- server owner commit/push에 이 handoff 문서를 포함합니다. PR/merge는 만들지 않습니다.
- docs worktree `docs/app-459/candidate-revision-delivery`는 현재 clean이며 HEAD
  `bd4330dc266ed46cb6fa32f1fe9684fab8900a1d`입니다. docs mirror commit은 이 server Task6
  owner commit에서 자동 생성하지 않고, OpenAPI SHA와 root AsyncAPI SHA를 전달해 별도 mirror
  작업으로 남깁니다.
- heymoa-web은 server 생성 OpenAPI SHA를 받아 internal 경로를 제거한 뒤 orval/typecheck를
  실행하고, AsyncAPI는 root 수기 원본과 대조합니다. web 제품 코드와 AI 코드는 이 Task에서
  수정하지 않았습니다.
- APP-476~478을 포함한 최신 `origin/dev` 기반 integration worktree/replay와 migration
  V30~V33 수동 재번호화는 사용자 지시가 있을 때 별도 단계로 시작합니다.
