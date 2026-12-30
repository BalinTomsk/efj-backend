package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.CsNewsClient;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole chain with the real procedures: a fake csnews-env and FCM over HTTP, and a THROWAWAY SQL Server database built
 * from envfish-db's scripts (it leaves rows there). Opt-in: {@code PUSH_TEST_DB_URL}, {@code PUSH_TEST_DB_USER} and
 * {@code PUSH_TEST_DB_PASSWORD}.
 */
@EnabledIfEnvironmentVariable(named = "PUSH_TEST_DB_URL", matches = "jdbc:sqlserver://(localhost|127\\.0\\.0\\.1).+")
class PushSqlEngineTest {

    @TempDir
    Path dir;

    private final ObjectMapper json = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    private final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("PUSH_TEST_DB_URL"),
            System.getenv("PUSH_TEST_DB_USER"), System.getenv("PUSH_TEST_DB_PASSWORD")));
    private final String user = UUID.randomUUID().toString();
    private final String lake = UUID.randomUUID().toString();
    private final String phone = "engine:" + user + "a".repeat(100);
    private FakePushServices fake;

    @BeforeEach
    void setUp() throws Exception {
        fake = new FakePushServices();
        jdbc.update("DELETE FROM dbo.push_device");
        jdbc.update("INSERT INTO dbo.Users (id, userName, psw, firstName, lastName, email, question, answer, authType, deleted) "
                + "VALUES (?, 'engine', 0x00000000000000000000000000000000, N'F', N'L', ?, N'q', 0x00000000000000000000000000000000, N'OAuth', 0)", user, user + "@test");
        jdbc.update("INSERT INTO dbo.lake (lake_id, lake_name, locType) VALUES (?, N'Étang Test', 1)", lake);
        jdbc.update("INSERT INTO dbo.user_follow (user_follow_userid, user_follow_kind, user_follow_target, user_follow_created) VALUES (?, 1, ?, DATEADD(DAY, -10, SYSUTCDATETIME()))", user, lake);
        register(phone);
    }

    @AfterEach
    void tearDown() {
        fake.close();
    }

    private void register(String token) {
        jdbc.update("EXEC dbo.sp_push_device_set @userid = ?, @token = ?", user, token);
        jdbc.update("UPDATE dbo.push_device SET push_device_created = DATEADD(DAY, -1, SYSUTCDATETIME()) WHERE push_device_token = ?", token);
    }

    /** A new docapi: nothing kept in memory. */
    private PushNotifier restarted() throws Exception {
        CsNewsClient csnews = new CsNewsClient(fake.url(), Duration.ofSeconds(2), Duration.ofSeconds(5), json, CircuitBreaker.ofDefaults("t"));
        return new PushNotifier(new RecentNews(csnews), new PushDeliveryRepository(jdbc, json), fake.sender(dir), 1);
    }

    private String story(long minutesAgo) throws Exception {
        String id = UUID.randomUUID().toString().toUpperCase();
        fake.recentPages.clear();
        fake.recentPages.add(FakePushServices.page(null, List.of(new PushStory(id, "Pêche", "Bugle",
                Instant.now().minus(minutesAgo, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS).toString(), lake, List.of()))));
        return id;
    }

    private void hoursLater() {
        jdbc.update("UPDATE dbo.push_delivery SET push_delivery_claimed = DATEADD(HOUR, -5, push_delivery_claimed) WHERE push_delivery_userid = ?", user);
    }

    @Test
    void aStoryIsSentOnceAlsoAfterARestart() throws Exception {
        String id = story(5);
        assertThat(restarted().sweep()).isEqualTo(1);
        assertThat(restarted().sweep()).isZero();
        hoursLater();
        assertThat(restarted().sweep()).isZero();
        assertThat(fake.phones()).containsExactly(phone);
        assertThat(fake.sent.get(0).path("data").path("newsId").asText()).isEqualTo(id);
        assertThat(fake.sent.get(0).path("data").path("about").asText()).isEqualTo("Étang Test");
        assertThat(fake.sent.get(0).path("data").path("userId").asText()).isEqualTo(user);
    }

    @Test
    void nothingOldIsSentOnAFirstRun() throws Exception {
        story(2 * 24 * 60);     // inside the window, before the phone was registered
        assertThat(restarted().sweep()).isZero();
        story(4 * 24 * 60);
        assertThat(restarted().sweep()).isZero();
        assertThat(fake.sends).isZero();
    }

    @Test
    void aDeadPhoneIsRemoved() throws Exception {
        String dead = "engine-dead:" + user + "a".repeat(100);
        register(dead);
        fake.answers.put(dead, FakePushServices.UNREGISTERED);
        story(5);
        assertThat(restarted().sweep()).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT push_device_token FROM dbo.push_device WHERE push_device_userid = ?", String.class, user))
                .containsExactly(phone);
    }

    @Test
    void anOutageLosesNothingAndAFailureIsTriedThreeTimes() throws Exception {
        story(5);
        fake.signInStatus = 503;
        PushNotifier notifier = restarted();
        for (int i = 0; i < 5; i++) {
            assertThat(notifier.sweep()).isZero();
        }
        assertThat(fake.sends).isZero();
        fake.signInStatus = 200;
        fake.answers.put(phone, FakePushServices.error(503, "UNAVAILABLE", "UNAVAILABLE"));
        for (int i = 0; i < 5; i++) {
            notifier.sweep();
            hoursLater();
        }
        assertThat(fake.sends).isEqualTo(3);
        story(4);
        fake.answers.clear();
        assertThat(notifier.sweep()).isEqualTo(1);
    }
}
