# 데이터 마이그레이션

Flyway가 `src/main/resources/db/migration/`에서 기동 전에 돕니다. **되돌릴 수 없는 것이
나가기 전에** 여기 걸립니다.

## 값을 덮기 전에 원본을 남길 자리를 정합니다

기존 행의 값을 `UPDATE`로 덮으면 **그 값은 사라집니다.** 되돌릴 계획이 없으면 나중에 복원이
추측이 됩니다.

실제로 그렇게 됐습니다. `V16`이 `UPDATE notes SET meeting_status='IN_PROGRESS' WHERE
meeting_status='PAUSED'`로 덮었고, 이틀 뒤 `V17`이 다른 컬럼으로 복원을 시도했지만 식이
휴리스틱이라 **원래 `IN_PROGRESS`였던 행과 `PAUSED`였던 행을 구분하지 못합니다.**

덮기 전에 셋 중 하나를 고릅니다.

- 원본을 남길 컬럼을 추가한다 (가장 안전, 나중에 지우면 됨)
- 덮지 않고 새 값을 병행시킨 뒤 코드가 다 옮겨간 다음 지운다
- 정말 버려도 되면, **버린다고 SQL 주석에 적는다**

## 되돌릴 계획을 SQL 주석에 적습니다

`DROP COLUMN`과 값 덮어쓰기에는 주석으로 남깁니다.

- 왜 이 값으로 정했나
- 되돌리려면 무엇이 필요한가 (되돌릴 수 없으면 그렇다고)
- 안 건드리는 것이 있으면 왜

## V 번호는 `origin/dev` 최댓값 + 1입니다

**브랜치를 파기 전에** 확인합니다. 워크트리나 브랜치가 여럿 살아 있으면 같은 번호를 둘이
쓰고, 나중에 병합하는 쪽이 Flyway 체크섬 충돌로 기동에 실패합니다.

```bash
git ls-tree -r origin/dev --name-only -- src/main/resources/db/migration | sort | tail -1
```

## `baseline-on-migrate: true`의 의미

`application.yml`이 이 값을 켜 두었습니다. `flyway_schema_history`가 **없는** DB에 붙으면
지금까지의 마이그레이션을 **전부 건너뛰고 조용히 성공합니다.**

기존 DB에 Flyway를 처음 붙일 때 필요한 설정이지만, 빈 DB에 붙으면 스키마가 없는 채로
애플리케이션이 뜹니다. 새 환경을 만들 때 이 사실을 기억합니다.
