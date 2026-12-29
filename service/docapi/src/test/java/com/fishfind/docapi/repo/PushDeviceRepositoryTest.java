package com.fishfind.docapi.repo;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** {@link JdbcPushDeviceRepository}: the procedures' result codes, and errors that do not name the token. */
class PushDeviceRepositoryTest {

    private static final String ME = "0190aaaa-0000-7000-8000-000000000001";
    private static final String TOKEN = "test_Device-0123456789:APA91b_Test";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JdbcPushDeviceRepository repository = new JdbcPushDeviceRepository(jdbc);

    @Test
    void passesTheProceduresResultOn() {
        when(jdbc.queryForObject(JdbcPushDeviceRepository.SET_SQL, Integer.class, ME, TOKEN)).thenReturn(1, -3, null);

        assertThat(repository.set(ME, TOKEN)).isEqualTo(PushDeviceRepository.REGISTERED);
        assertThat(repository.set(ME, TOKEN)).isEqualTo(PushDeviceRepository.NO_ACCOUNT);
        assertThat(repository.set(ME, TOKEN)).isEqualTo(PushDeviceRepository.INVALID);
    }

    @Test
    void removesOnlyFromTheGivenAccount() {
        repository.remove(ME, TOKEN);
        verify(jdbc).queryForObject(JdbcPushDeviceRepository.REMOVE_SQL, Integer.class, ME, TOKEN);
    }

    @Test
    void aFailureDoesNotNameTheToken() {
        Throwable cause = new CannotAcquireLockException("deadlock victim");
        assertThatThrownBy(() -> repository.setFallback(ME, TOKEN, cause)).satisfies(this::hidesTheToken);
        assertThatThrownBy(() -> repository.removeFallback(ME, TOKEN, cause)).satisfies(this::hidesTheToken);
    }

    private void hidesTheToken(Throwable ex) {
        StringWriter trace = new StringWriter();
        ex.printStackTrace(new PrintWriter(trace));
        assertThat(trace.toString()).contains("deadlock victim").doesNotContain("APA91b");
    }

    @Test
    void inMemoryATokenHasOneOwnerAndAnAccountTenDevices() {
        InMemoryPushDeviceRepository memory = new InMemoryPushDeviceRepository();
        for (int i = 1; i <= 11; i++) {
            assertThat(memory.set(ME, TOKEN + i)).isEqualTo(PushDeviceRepository.REGISTERED);
        }
        assertThat(memory.owner(TOKEN + 1)).isNull();
        assertThat(memory.owner(TOKEN + 11)).isEqualTo(ME);

        memory.set("0190bbbb-0000-7000-8000-000000000002", TOKEN + 11);
        memory.remove(ME, TOKEN + 11);
        assertThat(memory.owner(TOKEN + 11)).isEqualTo("0190bbbb-0000-7000-8000-000000000002");
    }
}
