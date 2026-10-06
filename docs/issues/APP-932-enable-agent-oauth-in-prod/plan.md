# APP-932 운영 외부 에이전트 OAuth 켜기와 에이전트별 연결 확인 — 실행 순서

- 이슈: [APP-932](https://linear.app/minswon/issue/APP-932)
- spec: docs `origin/main:projects/PRO-54-외부-에이전트-연결/spec/APP-932/spec.md` @ `aa26fe5`
- 프로젝트 브랜치: `pro-54/외부-에이전트-연결` ← `dev` (지금 `cced0b5c`, APP-885·886·887. dev `84860654` 보다 3 앞서고 9 뒤처짐)
- APP 브랜치: `feat/app-932/enable-agent-oauth-in-prod` ← `dev` (1단계로 PRO-54 가 dev 에 들어간 뒤 딴다)
- 병합: PRO → dev 는 PR 의 Rebase and merge, APP → dev 는 PR squash(`[APP-932] …`)
- 검증: `./gradlew spotlessCheck build`

**APP 브랜치를 PRO 브랜치가 아니라 dev 에서 따는 이유.** 켜기 PR 은 1단계로 PRO-54 가 dev 에 다 들어간 뒤에 연다. 그때 PRO 브랜치는 dev 와 같아서, PRO 를 거치면 같은 한 줄을 PR 두 번으로 넣게 된다. PRO-48 이 같은 모양이었다 — server#355(`pro-48/…` → dev, rebase)로 들어간 뒤, 운영 플래그 켜기 server#356 은 dev 에서 딴 브랜치로 dev 에 들어갔다.

**이 이슈는 운영을 바꾼다.** **운영 배포(`deploy.yml`)는 사용자가 누른다**(워크플로 주석 「배포는 사람이 누릅니다」) — 나는 SHA 와 명령을 주고 실행을 지켜본 뒤 확인한다. 공유 브랜치 force push 도 사용자가 실행한다(auto mode 가 막는다). PRO 브랜치 force push·web `dev`·`main` push 는 단계마다 사용자 승인을 받고 실행한다. server PR 병합은 사용자가 한다.

## spec 검토 결과

| 관점 | 물은 것 | 답 |
|---|---|---|
| 계약 | 우리가 발행한 약속과 어긋나나 | **하나 어긋난다.** docs `contracts/server-agent.md` 50행이 허용 호스트 기본값을 `claude.ai`·`chatgpt.com` 으로 적었다. 켜기 PR 에서 `claude.com` 을 더하면 이 줄이 낡으므로, 4단계에서 docs PR 로 같이 고친다(미러가 먼저 — server PR 병합 전). REST 계약은 1단계에서 확인한다 — PRO-48(server#355)이 dev 에 들어와 docs 미러(`openapi3-server.yml`)의 PRO-48 변경이 이제 dev 에 있다. rebase 한 트리로 `./gradlew clean openapi3` 를 만들어 미러와 같은지 본다. 다르면 미러 PR 이 먼저다 |
| 실측 | 근거로 댄 숫자가 실제로 잰 것인가 | 운영 SHA 는 `deploy.yml` 마지막 실행 로그의 입력(`84860654…`, 10/6 10:32 UTC). 앞섬·뒤처짐은 `git rev-list --left-right --count`. 충돌은 `git merge-tree --write-tree origin/dev origin/pro-54/…` 로 `Fixtures.kt` 하나뿐임을 봤다(나머지 8 파일 자동 병합). web 은 같은 방법으로 충돌 0. 1시간·90일·10초는 `AgentOAuthProperties` 기본값이고 운영 태스크 정의가 덮지 않는다 |
| 경계 | 영향받는 호출자·마이그레이션·테스트 더블을 모두 확인했나 | 허용 호스트 기본값을 읽는 곳은 `AgentOAuthProperties` 하나, 그 값을 고정한 시험은 없다(`AgentOAuthClientRulesTest` 는 자기 집합을 넘긴다). 태스크 정의는 `deploy/ecs/taskdef.json` 의 `environment` 배열, `ANALYSIS_TWO_PHASE` 와 같은 자리. 마이그레이션 3 개는 더하기만 하고 `out-of-order: true`. 사용자의 기존 개인 토큰 연결은 `~/code/project/heymoa` 의 Claude Code 프로젝트 설정(`https://api.heymoa.app/mcp`)이라, 그 폴더에서 `claude mcp list` 로 설정을 바꾸지 않고 연결만 확인할 수 있다 |
| 되돌리기 | 복구 비용은 얼마인가 | 1단계 배포는 직전 SHA(`84860654`) 재배포로 되돌린다 — 테이블 3 개는 남고 옛 코드가 읽지 않는다. 2단계는 Vercel 의 직전 운영 배포로 되돌린다(사용자). 3단계 켜기는 워크플로 요약의 「직전 이미지」 SHA 재배포. 4단계 운영 확인은 시험 연결 회수로 끝난다 |
| 사람에게 물은 것 | spec 의 열린 질문에 답이 났나 | 둘 다 아직이다. 검증 워크스페이스 `0R1Q3TMN6P4QY` 멤버 여부와 ChatGPT 요금제 계정은 spec 이 정한 대로 5단계 직전에 묻는다. 그 전 단계는 이 답과 상관없다 |

## 무엇을 건드리나

| 파일 | 지금 무엇인가 | 무엇으로 바뀌나 |
|---|---|---|
| server `src/test/kotlin/com/heymoa/support/fixture/Fixtures.kt` | dev 와 pro-54 가 같은 생성자 인자 자리를 각각 고쳤다 | rebase 때 양쪽 인자를 다 남긴다 |
| server `deploy/ecs/taskdef.json` | `AGENT_OAUTH_ENABLED` 없음 | `environment` 에 `AGENT_OAUTH_ENABLED=true` |
| server `src/main/kotlin/com/heymoa/agentdelegation/infra/oauth/AgentOAuthProperties.kt` | `allowedRedirectHosts = setOf("claude.ai", "chatgpt.com")` | `claude.com` 을 더하고 KDoc 에 Anthropic 권고를 한 줄 적는다 |
| server `src/test/kotlin/com/heymoa/agentdelegation/presentation/oauth/AgentOAuthClientRulesTest.kt` | 자기 허용 집합으로 규칙을 본다 | 그대로 둔다 — 기본값을 고정하지 않는다 |
| server `docs/issues/APP-932-enable-agent-oauth-in-prod/plan.md` | (신규, 메인 체크아웃에 미추적) | APP 브랜치 첫 커밋으로 옮긴다 |
| docs `contracts/server-agent.md` 50행 | 기본 `claude.ai`·`chatgpt.com` | 기본 `claude.ai`·`claude.com`·`chatgpt.com` |
| web | 새 코드 없음 | PRO 브랜치를 dev·main 으로 올리기만 한다 |

## 순서

### 1. server PRO-54 를 dev 에 합친다

- 바꾸는 것
  - 메인 트리에서 `git worktree add .worktrees/pro-54 pro-54/외부-에이전트-연결`(로컬 브랜치가 없으면 원격에서 만든다), 그 워크트리에서 `git rebase origin/dev`.
  - `Fixtures.kt` 충돌은 양쪽 인자를 남겨 푼다.
  - `./gradlew clean openapi3` 산출물의 경로 수와 내용을 docs `contracts/specs/openapi3-server.yml` 과 대조한다. 같으면 미러 작업은 없다.
- 검증: `./gradlew spotlessCheck build`. 맥에서 나는 나노초 시각 시험 2 건 실패는 dev 에도 있는 것이라(별도 작업) 그 둘만 실패하면 통과로 본다 — 다른 실패가 하나라도 있으면 멈춘다.
- 승인 받고: `git push --force-with-lease=pro-54/외부-에이전트-연결:cced0b5c… origin pro-54/외부-에이전트-연결`, PR `pro-54/외부-에이전트-연결` → `dev` 를 연다. 제목 `[PRO-54] 외부 에이전트 OAuth 연결 (server)`, 본문은 PR 템플릿(Related Issue 에 APP-885·886·887·932, Impact 에 마이그레이션 3 개·설정 `agent-oauth.enabled` 기본 꺼짐·계약 미러 SHA).
- 사용자가 **Rebase and merge** 로 병합한다(squash 아님 — dev 에 APP 커밋 3 개가 그대로 남아야 한다).
- 되돌리기: 병합 전이면 PR 을 닫으면 끝. 병합 뒤면 dev 에서 3 커밋 revert(운영에 아직 안 나갔으므로 데이터 영향 없음).

### 2. server 를 OAuth 꺼진 채 운영에 배포하고 기준선을 남긴다

- 바꾸는 것: 운영 server 이미지.
- 배포 직전에 `git log --oneline <운영 SHA>..origin/dev` 를 보여준다. PRO-54 의 3 커밋 말고 다른 것이 있으면 목록을 보이고 사용자가 정한다.
- `ci.yml` 의 `image` 잡이 그 SHA 를 다 구웠는지 본 뒤, 사용자에게 SHA 를 주고 사용자가 `gh workflow run deploy.yml -R team-minswon/heymoa-server -f sha=<40자>`(또는 Actions 화면)로 누른다. 나는 실행 로그와 결과를 본다.
- 검증(운영 기준선)
  - `curl -s -o /dev/null -w '%{http_code}' https://api.heymoa.app/.well-known/oauth-protected-resource/mcp` 와 `…/.well-known/oauth-authorization-server` — 꺼짐의 기준선은 **보호 리소스 메타데이터 200 이지만 `authorization_servers` 없음**(web 쿠키 체인의 `oauth2ResourceServer` 가 붙이는 Spring 기본 필터, PRO-54 이전부터), **인가 서버 메타데이터 401**(없는 경로 — 로그인 안 된 요청은 없는 경로도 401). spec 의 「404」는 틀렸다(Linear ③).
  - 토큰 없는 `POST https://api.heymoa.app/mcp` 가 401.
  - `~/code/project/heymoa` 에서 `claude mcp list` 가 heymoa 를 연결됨으로 보인다(사용자 개인 토큰, 설정은 바꾸지 않는다).
  - Grafana Loki `{service_name="heymoa-server"}` 에서 마이그레이션 3 개 적용 로그와 기동 뒤 오류가 없는지 본다.
  - 이 SHA 를 「꺼짐 기준 SHA」로 Linear 에 남긴다.
- 되돌리기: `deploy.yml` 을 `84860654…` 로 다시 실행.

### 3. web PRO-54 를 dev·main 으로 올린다 (안내 꺼짐)

- 바꾸는 것: web `dev`·`main`. 새 코드는 없다.
- web `.worktrees/pro-54` 에서 `git fetch && git rebase origin/dev`, 그다음 전체 관문: `corepack pnpm@10.34.5 test:run && corepack pnpm@10.34.5 verify`, `pnpm test:e2e`(pnpm shim, 프리뷰 서버를 먼저 끈다), `playwright.oauth.config.ts` e2e.
- 메인 트리(`dev`)에서 `git pull --ff-only` 뒤 `$HOME/.heymoa/moa/scripts/merge-worktree.sh .worktrees/pro-54` — PRO → integration 이라 rebase·verify 뒤 fast-forward 한다.
- 승인 받고 `git push`(dev), 이어서 web merging 4단계대로 `git checkout main && git merge --ff-only dev && git push && git checkout dev`. `main` push 가 Vercel 운영 배포다.
- 검증
  - `gh api repos/team-minswon/heymoa-web/deployments` 에서 새 SHA 의 Production 배포가 생기고 상태가 성공이다.
  - 사용자 확인: 설정 › 계정 › 외부 에이전트에서 기존 연결에 「개인 토큰」 뱃지, 「새 연결」은 개인 토큰 폼.
- 되돌리기: Vercel 의 직전 운영 배포로 되돌린다(사용자). 코드는 그다음에 고친다.

### 4. 켜기 PR (APP 브랜치)

- 바꾸는 것
  - server 메인 트리에서 `git pull --ff-only` 뒤 `git worktree add .worktrees/app-932 -b feat/app-932/enable-agent-oauth-in-prod dev`. Linear 를 In Progress 로 옮기고 ① 댓글.
  - 첫 커밋: 이 plan 을 메인 체크아웃에서 옮긴다.
  - 둘째 커밋: `taskdef.json` 에 `AGENT_OAUTH_ENABLED=true`, `AgentOAuthProperties` 기본값에 `claude.com`.
  - docs 전용 워크트리에서 `contracts/server-agent.md` 50행을 고친다. `docs-commit.sh --finish` 는 `projects/` 밖을 거부하므로 docs#181 처럼 손으로 커밋·push·PR 한다(브랜치 `docs/app-932/allowed-redirect-hosts`, 병합 시 Linear 자동 닫힘 되돌리기).
- 검증
  - `./gradlew spotlessCheck build`.
  - `deploy/` 는 어떤 도구도 안 본다(rule `testing`). `jq -e '.containerDefinitions[0].environment[] | select(.name=="AGENT_OAUTH_ENABLED" and .value=="true")' deploy/ecs/taskdef.json` 로 JSON 이 깨지지 않았고 값이 들어갔는지 본다. PR Impact 에 배포 뒤 볼 것(5단계 검증)을 적는다.
  - **켰다 끈 뒤의 동작을 로컬에서 본다** — 이 브랜치로 이미지를 굽고 일회용 DB compose(scratchpad `oauth-local` 의 APP-889 구성)에서
    - `AGENT_OAUTH_ENABLED=true` 로 띄워 Codex 를 임시 `CODEX_HOME` 으로 OAuth 연결한다.
    - `false` 로 다시 띄워 `hmo_` 토큰 401, 개인 토큰 `tools/list` 정상, 메타데이터가 1단계 기준선과 같음(`authorization_servers` 없음·인가 서버 메타데이터 401), 연결 목록에 OAuth 연결이 「활성」으로 남음을 본다.
    - `true` 로 다시 띄워 같은 토큰이 다시 통하는지 본다.
  - `codex exec review --base dev`(노력 high, 임시 `CODEX_HOME` 아님 — 사용자 로그인 세션은 쓰기 전에 묻는다). P1·P2 를 고치고 다시 돈다.
- 승인 받고 push, docs PR 먼저 → server PR(`feat/app-932/…` → dev, 제목 `[APP-932] 운영 외부 에이전트 OAuth 켜기`).
- **server PR 이 병합되면 Linear 연동이 APP-932 를 Done 으로 옮긴다.** 운영 확인이 남았으므로 바로 In Progress 로 되돌린다.
- 되돌리기: 병합 전이면 PR 을 닫는다. 병합 뒤 배포 전이면 revert PR.

### 5. 운영 OAuth 를 켠다

- 바꾸는 것: 운영 server 이미지(켜기 커밋).
- 2단계와 같이 `운영 SHA..배포 SHA` 를 보이고, 사용자가 `deploy.yml` 을 누른다. 워크플로 요약의 「직전 이미지」 SHA 를 「끄기 SHA」로 Linear 에 남긴다.
- 검증
  - 1단계 기준선과 달라져야 한다 — 보호 리소스 메타데이터에 `authorization_servers`(`https://api.heymoa.app`)·`scopes_supported`(`mcp:read`)가 생기고, 인가 서버 메타데이터가 401 → 200 이며 `issuer` 가 `https://api.heymoa.app` 이다.
  - 토큰 없는 `/mcp` 401 의 `WWW-Authenticate` 에 `resource_metadata`.
  - `~/code/project/heymoa` 에서 `claude mcp list` 가 여전히 연결됨(개인 토큰).
  - Loki 에 기동 오류가 없다.
- 하나라도 어긋나면 바로 「끄기 SHA」로 재배포하고 멈춘다.

### 6. 에이전트별 운영 확인

- 시작 전에 사용자에게 묻는다: 검증 워크스페이스 `0R1Q3TMN6P4QY` 멤버인가, ChatGPT 개발자 모드 요금제 계정이 있는가.
- **연결** — 모두 검증 워크스페이스로 위임한다.
  - Claude Code: scratchpad 의 임시 `CLAUDE_CONFIG_DIR` 에서, 한 작업 폴더 안에서 `claude mcp add --transport http heymoa https://api.heymoa.app/mcp` → `script -q /dev/null claude mcp login heymoa --no-browser` 가 낸 주소를 사용자가 운영에 로그인한 브라우저에서 열어 허락 → `claude mcp list` 가 연결됨.
  - Codex: 임시 `CODEX_HOME` 에서 `codex mcp add heymoa --url https://api.heymoa.app/mcp`(추가가 곧 로그인을 시작한다) → 사용자가 허락 → 저장된 access 토큰으로 `tools/list` 와 `list_projects` 를 부른다. 토큰은 출력하지 않고, 결과는 도구 수와 프로젝트 수만 본다.
  - claude.ai: 사용자가 「사용자 지정 커넥터 추가」에 `https://api.heymoa.app/mcp` 를 넣고 로그인·동의한 뒤, 대화에서 HeyMoa 도구를 한 번 부르게 한다.
  - ChatGPT: 계정이 있으면 개발자 모드에서 같은 방식, 그 요금제를 적는다. 없으면 「확인 못 함」과 OpenAI 도움말 조건만 적는다.
  - 설정 화면 목록에 시험 연결들이 「OAuth」 뱃지로 보이는지 사용자가 본다.
- **refresh** — 마지막 연결 뒤 1시간이 넘으면
  - Claude Code: 같은 임시 설정으로 `claude mcp list` 가 다시 허락 없이 연결됨.
  - Codex: 가짜 모델 제공자(`base_url=http://127.0.0.1:9/v1`)를 둔 임시 `CODEX_HOME` 으로 `codex exec` 를 띄워 세션 시작의 MCP 연결에서 갱신하게 한 뒤, 새 access 토큰으로 `tools/list`.
- **회수** — refresh 확인 뒤에 한다(먼저 회수하면 Codex refresh 를 못 본다). 사용자가 설정 화면에서 Codex 연결을 회수 → Codex 토큰의 다음 `/mcp` 호출 401, `claude mcp list` 는 여전히 연결됨.
- **정리** — 사용자가 남은 시험 연결을 모두 회수, 임시 폴더에서 `claude mcp logout heymoa` 뒤 임시 폴더를 지운다. claude.ai·ChatGPT 커넥터는 사용자가 남길지 정한다.
- 검증: 위 각 줄의 결과를 Linear ⑤ 에 적는다(토큰·개인 데이터 없이).

### 7. 마무리

- server: PR 병합을 `MERGED` 로 확인한 뒤 원격 `pro-54/외부-에이전트-연결`·`feat/app-932/…` 를 지우고 `.worktrees/pro-54`·`.worktrees/app-932` 를 지운다.
- web: `main` 승격까지 끝났으므로 `.worktrees/pro-54` 와 원격 `pro-54/외부-에이전트-연결` 을 지운다(dev 에 다 들어갔는지 `git branch -r --contains` 로 확인한 뒤).
- Linear APP-932 ⑤ 와 Done. APP-933 의 블로커가 풀렸음을 알린다.

## 마지막 관문

- server 는 PR 이라 CI 가 다시 돈다. 그래도 1단계와 4단계에서 `./gradlew spotlessCheck build` 를 로컬에서 통째로 먼저 돌린다.
- web 은 PR·CI 가 없어 3단계의 관문(`pnpm test:run && pnpm verify`, `pnpm test:e2e`, OAuth e2e)이 **유일한 관문**이다. 여기서 안 걸리면 운영에서 걸린다.
- 운영 단계(2·5·6)의 관문은 각 단계의 운영 확인이다. 하나라도 어긋나면 다음 단계로 가지 않는다.

## 안 하는 것

- web 운영 안내 켜기와 꺼짐 갈래 정리 — APP-933
- OAuth 전용 관측 지표 — spec 범위 밖
- 운영에서 실제로 껐다 켜기 — 로컬에서 본다(spec 결정 4)
- 나노초 시각 시험 2 건 — 별도 작업으로 이미 떼어 두었다
- 사용자 평소 Claude Code·Codex 설정에 운영 OAuth 연결 더하기 — 임시 설정 폴더만 쓴다
