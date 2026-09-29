package com.heymoa.config

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/**
 * 적용된 스키마의 인덱스 불변식. 표 목록을 적지 않고 카탈로그에서 찾는다 — 새 표가 생겨도 여기서 걸린다.
 */
class IndexCoverageIT(private val jdbcTemplate: JdbcTemplate) : AbstractIntegrationTest() {
    /**
     * 노트 하나를 지우면 CASCADE 로 지워지는 표를 가리키는 FK 는, 부모 한 행마다 자식 표를 찾는다.
     * 자식 열이 어떤 인덱스의 선두 열이 아니면 그 검사가 매 행 표 전체를 훑는다(APP-767: 발화 175개
     * 노트 삭제 355ms 중 대부분). 부분 인덱스와 INCLUDE 열은 FK 검사 조건을 못 덮어 치지 않는다.
     */
    @Test
    fun `노트 삭제로 지워지는 표를 가리키는 FK 는 전부 선두 열 인덱스가 있다`() {
        val uncovered = jdbcTemplate.queryForList(
            """
            with recursive doomed(rel) as (
                select 'notes'::regclass
                union
                select c.conrelid::regclass from pg_constraint c join doomed d on c.confrelid = d.rel
                where c.contype = 'f' and c.confdeltype = 'c'
            )
            select c.conname || ' (' || c.conrelid::regclass || '.' ||
                   (select string_agg(a.attname, ',') from pg_attribute a
                    where a.attrelid = c.conrelid and a.attnum = any (c.conkey)) || ')'
            from pg_constraint c
            where c.contype = 'f' and c.confrelid in (select rel from doomed)
              and not exists (
                  select 1 from pg_index i
                  where i.indrelid = c.conrelid and i.indisvalid and i.indpred is null
                    and cardinality(c.conkey) <= i.indnkeyatts
                    and (select array_agg(k order by k)
                         from unnest((i.indkey::int2[])[0:cardinality(c.conkey) - 1]) k)
                      = (select array_agg(k order by k) from unnest(c.conkey) k)
              )
            order by 1
            """.trimIndent(),
            String::class.java,
        )

        assertThat(uncovered).describedAs("선두 열 인덱스가 없는 FK").isEmpty()
    }

    /** 다른 인덱스의 앞부분과 같은 일반 인덱스는 쓰기마다 값만 치른다. 유니크·부분·식 인덱스는 뺀다. */
    @Test
    fun `다른 인덱스의 접두사와 같은 일반 인덱스가 없다`() {
        val redundant = jdbcTemplate.queryForList(
            """
            select a.indexrelid::regclass || ' ⊂ ' || b.indexrelid::regclass
            from pg_index a
            join pg_index b on b.indrelid = a.indrelid and b.indexrelid <> a.indexrelid
            join pg_class ca on ca.oid = a.indexrelid
            join pg_am am on am.oid = ca.relam and am.amname = 'btree'
            where not a.indisunique and a.indpred is null and a.indexprs is null
              and b.indpred is null and b.indexprs is null
              and cardinality(a.indkey::int2[]) <= cardinality(b.indkey::int2[])
              and (a.indkey::int2[])[0:cardinality(a.indkey::int2[]) - 1]
                = (b.indkey::int2[])[0:cardinality(a.indkey::int2[]) - 1]
              and (cardinality(a.indkey::int2[]) < cardinality(b.indkey::int2[])
                   or b.indisunique or a.indexrelid > b.indexrelid)
            order by 1
            """.trimIndent(),
            String::class.java,
        )

        assertThat(redundant).describedAs("다른 인덱스에 덮이는 인덱스").isEmpty()
    }

    /** 쓰던 워치독이 없어진 부분 인덱스. 카탈로그로는 「안 쓰임」을 알 수 없어 이름으로 본다. */
    @Test
    fun `워치독이 없어진 부분 인덱스는 없다`() {
        val present = jdbcTemplate.queryForList(
            "select indexname from pg_indexes where indexname in ('ix_agent_chat_turns_stale', 'idx_analysis_jobs_watchdog')",
            String::class.java,
        )

        assertThat(present).isEmpty()
    }
}
