package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.push.FcmSender.Outcome;
import com.fishfind.docapi.repo.CsNewsClient;
import com.fishfind.docapi.repo.CsNewsUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static com.fishfind.docapi.push.PushDeliveryRepository.CLOSED;
import static com.fishfind.docapi.push.PushDeliveryRepository.FAILED;
import static com.fishfind.docapi.push.PushDeliveryRepository.NOT_TRIED;
import static com.fishfind.docapi.push.PushDeliveryRepository.SENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link PushNotifier}: what a sweep does with each answer. The database rules are envfish-db's unit tests. */
@ExtendWith(OutputCaptureExtension.class)
class PushNotifierTest {

    private static final PushStory STORY = new PushStory("AAAAAAAA-0000-7000-8000-000000000001", "Big walleye", "Bugle",
            "2026-12-29T10:00:00.000Z", "cccccccc-0000-7000-8000-000000000001", List.of());
    private static final PushDelivery ONE = delivery("1", "phone-1", "phone-2");
    private static final PushDelivery TWO = delivery("2", "phone-3");
    private static final PushDelivery THREE = delivery("3", "phone-4");

    private final RecentNews news = mock(RecentNews.class);
    private final PushDeliveryRepository repository = mock(PushDeliveryRepository.class);
    private final FcmSender fcm = mock(FcmSender.class);
    private final PushNotifier notifier = new PushNotifier(news, repository, fcm, 1);

    private static PushDelivery delivery(String user, String... tokens) {
        return new PushDelivery("aaaaaaaa-0000-7000-8000-000000000001", "0190aaaa-0000-7000-8000-00000000000" + user, "Laurel Creek", List.of(tokens));
    }

    @BeforeEach
    void setUp() {
        when(repository.anyDevice()).thenReturn(true);
        when(news.read()).thenReturn(List.of(STORY));
        when(repository.claim(any(), anyInt())).thenReturn(List.of(ONE, TWO, THREE)).thenReturn(List.of());
        when(fcm.send(anyString(), anyMap())).thenReturn(Outcome.SENT);
    }

    @Test
    void sendsToEveryPhoneAndRecordsEachDeliveryBeforeTheNext() {
        assertThat(notifier.sweep()).isEqualTo(3);
        InOrder order = inOrder(fcm, repository);
        Map<String, String> message = PushNotifier.message(ONE, STORY);
        order.verify(fcm).send("phone-1", message);
        order.verify(fcm).send("phone-2", message);
        order.verify(repository).result(ONE, SENT);
        order.verify(fcm).send(eq("phone-3"), anyMap());
        order.verify(repository).result(TWO, SENT);
        assertThat(message).containsEntry("type", "news").containsEntry("userId", ONE.userId())
                .containsEntry("newsId", STORY.newsId()).containsEntry("title", "Big walleye")
                .containsEntry("source", "Bugle").containsEntry("about", "Laurel Creek");
    }

    @Test
    void asksNoNewsWhileNoPhoneIsRegistered() {
        when(repository.anyDevice()).thenReturn(false);
        assertThat(notifier.sweep()).isZero();
        verifyNoInteractions(news, fcm);
    }

    @Test
    void aDeadPhoneIsForgottenAndTheOthersStillGetIt() {
        when(fcm.send(eq("phone-1"), anyMap())).thenReturn(Outcome.DEAD_TOKEN);
        when(fcm.send(eq("phone-3"), anyMap())).thenReturn(Outcome.DEAD_TOKEN);
        when(fcm.send(eq("phone-4"), anyMap())).thenReturn(Outcome.REFUSED);
        doThrow(new DataAccessResourceFailureException("down")).when(repository).removeDevice(TWO.userId(), "phone-3");
        assertThat(notifier.sweep()).isEqualTo(1);
        verify(repository).removeDevice(ONE.userId(), "phone-1");
        verify(repository, never()).removeDevice(THREE.userId(), "phone-4");
        verify(repository).result(ONE, SENT);
        verify(repository).result(TWO, CLOSED);
        verify(repository).result(THREE, CLOSED);
    }

    @Test
    void aFailureEndsTheSweepAndGivesTheRestBack() {
        when(fcm.send(eq("phone-3"), anyMap())).thenReturn(Outcome.FAILED);
        assertThat(notifier.sweep()).isEqualTo(1);
        verify(repository).result(ONE, SENT);
        verify(repository).result(TWO, FAILED);
        verify(repository).result(THREE, NOT_TRIED);
        verify(repository, times(1)).claim(any(), anyInt());
        verify(fcm, never()).send(eq("phone-4"), anyMap());
    }

    @Test
    void withFcmDownNothingCountsAsATry() {
        when(fcm.send(anyString(), anyMap())).thenReturn(Outcome.DOWN);
        assertThat(notifier.sweep()).isZero();
        verify(fcm, times(1)).send(anyString(), anyMap());
        for (PushDelivery d : List.of(ONE, TWO, THREE)) {
            verify(repository).result(d, NOT_TRIED);
        }
    }

    @Test
    void oneOfTwoPhonesReachedSettlesTheStory() {
        when(fcm.send(eq("phone-2"), anyMap())).thenReturn(Outcome.FAILED);
        notifier.sweep();
        verify(repository).result(ONE, SENT);
    }

    /** SQL Server goes away between the send and its record: the next sweep records it before it claims anything. */
    @Test
    void aResultThatCouldNotBeRecordedIsRecordedFirstNextTime() {
        doThrow(new DataAccessResourceFailureException("down")).when(repository).result(ONE, SENT);
        assertThatThrownBy(notifier::sweep).isInstanceOf(DataAccessResourceFailureException.class);
        verify(repository, times(PushNotifier.RECORD_ATTEMPTS)).result(ONE, SENT);
        assertThatThrownBy(notifier::sweep).isInstanceOf(DataAccessResourceFailureException.class);
        verify(repository, times(1)).claim(any(), anyInt());    // still down: nothing new is claimed

        org.mockito.Mockito.doNothing().when(repository).result(ONE, SENT);
        notifier.sweep();
        notifier.sweep();
        verify(repository, times(PushNotifier.RECORD_ATTEMPTS + 2)).result(ONE, SENT);
        verify(fcm, times(1)).send(eq("phone-1"), anyMap());
    }

    @Test
    void anErrorEndsOnlyThatSweep(CapturedOutput output) {
        when(news.read()).thenThrow(new CsNewsUnavailableException("csnews-env circuit open", null)).thenReturn(List.of(STORY));
        notifier.run();
        verify(repository, never()).claim(any(), anyInt());
        notifier.run();
        verify(repository).result(THREE, SENT);
        when(repository.anyDevice()).thenThrow(new DataAccessResourceFailureException("no such procedure"));
        notifier.run();
        assertThat(output.getAll()).contains("sweep ended early").doesNotContain("phone-1").doesNotContain("phone-3");
    }

    @Test
    void stoppingGivesTheRestOfTheBatchBack() {
        when(fcm.send(eq("phone-3"), anyMap())).thenAnswer(i -> {
            notifier.stop();
            return Outcome.SENT;
        });
        notifier.sweep();
        verify(repository).result(TWO, SENT);
        verify(repository).result(THREE, NOT_TRIED);
        verify(repository, times(1)).claim(any(), anyInt());
    }

    @Test
    void withoutAKeyItNeverRuns() {
        PushNotifier off = new PushNotifier(news, repository, null);
        off.start();
        off.stop();
        assertThat(off.enabled()).isFalse();
        verifyNoInteractions(news, repository);
    }

    @Test
    void longTextIsCutToWhatFcmTakes() {
        PushStory s = new PushStory(STORY.newsId(), "🎣".repeat(400), null, STORY.created(), null, List.of());
        Map<String, String> m = PushNotifier.message(ONE, s);
        assertThat(m.get("title")).hasSizeLessThanOrEqualTo(PushNotifier.MAX_TITLE).endsWith("🎣…");
        assertThat(m.get("source")).isEmpty();
        assertThat(ONE.toString()).doesNotContain("phone-1");
    }

    @Test
    void recentNewsIsReadToTheLastPage() throws Exception {
        try (FakePushServices fake = new FakePushServices()) {
            PushStory older = new PushStory("bbbbbbbb-0000-7000-8000-000000000001", null, null, "2026-12-28T10:00:00.000Z", null, List.of("f1"));
            fake.recentPages.addAll(List.of(FakePushServices.page(17L, List.of(STORY)), FakePushServices.page(null, List.of(older))));
            RecentNews recent = new RecentNews(new CsNewsClient(fake.url(), Duration.ofSeconds(2), Duration.ofSeconds(5),
                    new ObjectMapper().configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false),
                    CircuitBreaker.ofDefaults("t")));
            assertThat(recent.read()).containsExactly(STORY, older);
            assertThat(fake.recentQueries).containsExactly("days=3&limit=500", "days=3&limit=500&before=17");
            fake.recentStatus = 404;    // a csnews-env older than 0.7.0
            assertThatThrownBy(recent::read).isInstanceOf(CsNewsUnavailableException.class);
        }
    }
}
