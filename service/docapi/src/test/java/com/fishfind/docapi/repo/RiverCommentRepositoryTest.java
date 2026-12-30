package com.fishfind.docapi.repo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link JdbcRiverCommentRepository} on the saved real answer of {@code dbo.fn_lake_comment_list_json} (local envionx,
 * Guelph Lake, two comments by test accounts, rolled back), and the procedures' result rows.
 */
class RiverCommentRepositoryTest {

    private static final String GUELPH = "0c61747e-849c-20c3-5ba4-2c626455a57a";
    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";

    private final ObjectMapper om = new ObjectMapper();

    static String fixture() throws IOException {
        try (InputStream in = RiverCommentRepositoryTest.class.getResourceAsStream("/fixtures/river-comments-guelph-lake.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void listParsesTheFunctionsRealAnswer() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcRiverCommentRepository.LIST_SQL, String.class, GUELPH, ME, 50)).thenReturn(fixture());

        JsonNode list = new JdbcRiverCommentRepository(jdbc, om).list(GUELPH, ME, 50);

        assertThat(list.get("lakeName").asText()).isEqualTo("Guelph Lake");
        assertThat(list.get("total").asInt()).isEqualTo(2);
        assertThat(list.get("comments")).hasSize(2);
        JsonNode newest = list.get("comments").get(0);
        assertThat(newest.get("author").isNull()).isTrue();     // an e-mail userName is not shown
        assertThat(newest.get("mine").asBoolean()).isFalse();
        assertThat(list.get("comments").get(1).get("author").asText()).isEqualTo("lake_tester");
        assertThat(list.get("comments").get(1).get("mine").asBoolean()).isTrue();
        assertThat(newest.get("created").asText()).endsWith("Z");
    }

    @Test
    void eachCommentCarriesItsAuthorsKey() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcRiverCommentRepository.LIST_SQL, String.class, GUELPH, ME, 50)).thenReturn(fixture());
        String other = om.readTree(fixture()).get("comments").get(0).get("commentId").asText();
        doAnswer(inv -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("id")).thenReturn(other);
            when(rs.getString("authorKey")).thenReturn("0123456789abcdef0123456789abcdef");
            ((RowCallbackHandler) inv.getArgument(1)).processRow(rs);
            return null;
        }).when(jdbc).query(eq(JdbcRiverCommentRepository.AUTHOR_KEYS_SQL), any(RowCallbackHandler.class), eq(ME), eq(GUELPH));

        JsonNode comments = new JdbcRiverCommentRepository(jdbc, om).list(GUELPH, ME, 50).get("comments");

        assertThat(comments.get(0).get("authorKey").asText()).isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(comments.get(1).get("authorKey").isNull()).isTrue();     // the viewer's own
    }

    @Test
    void anUnknownWaterBodyListsAsNull() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcRiverCommentRepository.LIST_SQL, String.class, GUELPH, ME, 50)).thenReturn(null);

        assertThat(new JdbcRiverCommentRepository(jdbc, om).list(GUELPH, ME, 50)).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void addMapsTheResultAndLowerCasesTheId() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("r")).thenReturn(1);
        when(rs.getString("id")).thenReturn("01A2574C-95E6-7B51-B2FB-6DDA254B9540");
        when(jdbc.queryForObject(eq(JdbcRiverCommentRepository.ADD_SQL), any(RowMapper.class), eq(GUELPH), eq(ME), eq("hi")))
                .thenAnswer(inv -> ((RowMapper<?>) inv.getArgument(1)).mapRow(rs, 0));

        RiverCommentRepository.Added added = new JdbcRiverCommentRepository(jdbc, om).add(GUELPH, ME, "hi");

        assertThat(added).isEqualTo(new RiverCommentRepository.Added(1, "01a2574c-95e6-7b51-b2fb-6dda254b9540"));
    }

    @Test
    void deletePassesTheAdminFlag() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(JdbcRiverCommentRepository.DELETE_SQL, Integer.class, GUELPH, "c1", ME, true)).thenReturn(1);
        when(jdbc.queryForObject(JdbcRiverCommentRepository.DELETE_SQL, Integer.class, GUELPH, "c1", ME, false)).thenReturn(-1);

        JdbcRiverCommentRepository repo = new JdbcRiverCommentRepository(jdbc, om);
        assertThat(repo.delete(GUELPH, "c1", ME, true)).isEqualTo(RiverCommentRepository.DELETED);
        assertThat(repo.delete(GUELPH, "c1", ME, false)).isEqualTo(RiverCommentRepository.NOT_YOURS);
    }
}
