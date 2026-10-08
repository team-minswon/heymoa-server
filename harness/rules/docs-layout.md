# 문서를 쓰는 자리

| 어디 | 무엇 | 수명 |
|---|---|---|
| docs repo `projects/PRO-N-슬러그/spec/APP-N/spec.md` | 이슈 설계 (spec) | **이 레포에 두지 않습니다** |
| `docs/superpowers/plans/` | writing-plans 산출물 (계획) | 작업과 함께 굳습니다 |
| `docs/issues/APP-N-슬러그/plan.md` | moa `writing-a-plan` 산출물(이슈별 폴더). 검증 스크립트·기록도 같은 폴더 | 작업과 함께 굳습니다 |
| `api/src/test/kotlin/com/heymoa/support/docs/AGENTS.md` (REST), `realtime/src/test/kotlin/com/heymoa/support/docs/asyncapi/AGENTS.md` (WebSocket) | 문서화 테스트를 어떻게 쓰나 | 지원 코드가 바뀌면 같이 고칩니다 |

spec은 PRD와 같은 자리에 삽니다 — docs repo의 `projects/`가 프로젝트(PRD) 아래 이슈별 spec을
답니다. **spec은 이 레포의 판단이 아닙니다** — 구현 착수 전에 쓰이고 팀 리뷰를 거친 그
문서가 이 작업의 입력입니다. 이 레포에는 구현 계획만 남습니다.

## plan을 언제 쓰나

**plan은 없어도 됩니다.** 여러 파일에 걸쳐 **순서가 중요할 때**만 씁니다. 파일 하나 안에서
끝나는 작업에 plan을 쓰지 않습니다.

**없이 갔으면 이슈 댓글 ①에 그렇게 적습니다.** 안 적으면 다음 사람이 문서를 찾다가 없어서
빠뜨린 것으로 오해합니다.

**`plans/`의 파일명은 `YYYY-MM-DD-APP-N-이슈제목.md`입니다.**

```
2026-08-04-APP-378-워크스페이스-멤버의-역할을-바꾸거나-내보낼-수-없습니다.md
```

- 날짜는 문서를 쓴 날, `APP`은 대문자, 제목은 **Linear 이슈 제목 그대로**입니다
- 제목은 Linear가 이슈 URL에 쓰는 슬러그를 그대로 씁니다 — 공백은 하이픈, 특수문자는 제거,
  영문은 소문자입니다. 직접 줄여 쓰지 않습니다
- **이슈 번호를 빼지 않습니다.** 빼면 이 문서가 어느 작업의 산출물인지 git log를 뒤져야
  압니다. 실제로 초기 문서 20건이 번호 없이 쌓였고, 되짚을 수 없어 지웠습니다
- 번호를 못 붙일 문서면 plan을 쓸 자리가 아닙니다

**writing-plans skill의 기본 파일명(`YYYY-MM-DD-<feature-name>.md`)에는 번호가 없습니다.**
그대로 두면 또 번호 없는 문서가 쌓입니다. 위 형식으로 고쳐 저장하세요.

heymoa-ai의 `docs/issues/APP-N-slug/`로 통일하지 않았습니다 — 옮기면 마이그레이션만 생깁니다.

## 어디에 안 넣나

- 공용 계약의 원본을 이 레포 `docs/`에 복사하지 않습니다. 자리는 docs repo이고 여기는 서비스별 계획만 둡니다. 복사 방향은 rule [`api-contract`](api-contract.md)이 정합니다.
- 코드가 원본인 값(경로·클래스 이름·개수·명령어)을 문서에 옮기지 않습니다. 기준만 쓰고 원본을 링크합니다. 옮기면 반드시 낡고, 낡은 것을 아무도 안 잡습니다.
- 하네스 안(`harness/`)에 설계 문서를 쓰지 않습니다. 하네스는 지시이고 설계는 docs repo입니다. 왜 이렇게 나눴는지도 여기 안 적습니다.
