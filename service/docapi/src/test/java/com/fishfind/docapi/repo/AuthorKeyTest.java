package com.fishfind.docapi.repo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Phones keep these keys, so the formula is pinned: a change here unblocks everybody. */
class AuthorKeyTest {

    @Test
    void theFormulaNeverChanges() {
        assertThat(AuthorKey.sql("c.author")).isEqualTo("CASE WHEN c.author <> @viewer THEN LOWER(CONVERT(char(32), "
                + "HASHBYTES('SHA2_256', CONVERT(char(36), @viewer) + ':' + CONVERT(char(36), c.author)), 2)) END");
    }

    @Test
    void allThreeListsUseItAndDeclareTheViewerFirst() {
        for (String sql : new String[] {JdbcRiverQueryRepository.MAP_POINTS_SQL, JdbcRiverQueryRepository.CATCHES_SQL,
                JdbcRiverCommentRepository.AUTHOR_KEYS_SQL}) {
            assertThat(sql).contains("HASHBYTES('SHA2_256'");
            assertThat(sql.indexOf('?')).isEqualTo(sql.indexOf("DECLARE @viewer UNIQUEIDENTIFIER = ?") + 35);
        }
        assertThat(JdbcRiverQueryRepository.MAP_POINTS_SQL.chars().filter(c -> c == '?').count()).isEqualTo(3);
        assertThat(JdbcRiverQueryRepository.CATCHES_SQL.chars().filter(c -> c == '?').count()).isEqualTo(4);
    }
}
