package com.fishfind.docapi.push;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.push.FcmSender.Outcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** {@link FcmSender} against a local HTTP server: the sign-in, the message and what each answer means. */
@ExtendWith(OutputCaptureExtension.class)
class FcmSenderTest {

    private static final String PHONE = "test_Device-0123456789:APA91b_Test";
    private static final Map<String, String> DATA = Map.of("type", "news", "newsId", "n1");

    @TempDir
    Path dir;

    private FakePushServices fake;
    private FcmSender fcm;

    @BeforeEach
    void start() throws Exception {
        fake = new FakePushServices();
        fcm = fake.sender(dir);
    }

    @AfterEach
    void stop() {
        fake.close();
    }

    @Test
    void signsInOnceAndSendsADataOnlyMessage() {
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.SENT);
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.SENT);

        assertThat(fake.signIns).isEqualTo(1);
        JsonNode m = fake.sent.get(0);
        assertThat(m.path("token").asText()).isEqualTo(PHONE);
        assertThat(m.path("data").path("newsId").asText()).isEqualTo("n1");
        assertThat(m.path("android").path("priority").asText()).isEqualTo("NORMAL");
        assertThat(m.path("android").path("ttl").asText()).isEqualTo("86400s");
        assertThat(m.has("notification")).isFalse();
    }

    @Test
    void onlyUnregisteredMakesAPhoneDead() {
        fake.answers.put(PHONE, FakePushServices.UNREGISTERED);
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DEAD_TOKEN);

        fake.answers.put(PHONE, FakePushServices.error(404, "NOT_FOUND", null));    // a wrong project
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DOWN);
        fake.answers.put(PHONE, FakePushServices.error(403, "PERMISSION_DENIED", null));    // a key without the role
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DOWN);
        fake.answers.put(PHONE, FakePushServices.error(403, "PERMISSION_DENIED", "SENDER_ID_MISMATCH"));
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.REFUSED);
        fake.answers.put(PHONE, FakePushServices.error(400, "INVALID_ARGUMENT", "INVALID_ARGUMENT"));
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.REFUSED);
        for (int status : new int[]{429, 500, 503}) {
            fake.answers.put(PHONE, FakePushServices.error(status, "UNAVAILABLE", "UNAVAILABLE"));
            assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.FAILED);
        }
    }

    @Test
    void aWithdrawnSignInIsRenewedOnce() {
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.SENT);
        fake.withdrawn.add("access-1");
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.SENT);
        assertThat(fake.signIns).isEqualTo(2);

        fake.withdrawn.add("access-2");
        fake.withdrawn.add("access-3");
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DOWN);
        assertThat(fake.signIns).isEqualTo(3);
    }

    @Test
    void aRefusedKeyOrAnUnreachableFcmSendsNothing() {
        fake.signInStatus = 400;
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DOWN);
        assertThat(fake.sends).isZero();
        fake.close();
        assertThat(fcm.send(PHONE, DATA)).isEqualTo(Outcome.DOWN);
    }

    @Test
    void aBadKeyFileIsNamedButNeverQuoted() throws Exception {
        ObjectMapper json = new ObjectMapper();
        String good = Files.readString(fake.keyFile(dir));
        String[] bad = {"", "SECRETPART not json", good.replace("private_key\"", "other\""), good.replace("BEGIN PRIVATE KEY-----", "BEGIN PRIVATE KEY-----SECRETPART"), "[]"};
        for (String text : bad) {
            Path file = Files.writeString(dir.resolve("bad.json"), text);
            assertThatThrownBy(() -> new FcmSender(file, fake.url(), json)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("service-account key file").hasMessageNotContaining("SECRETPART").hasNoCause();
        }
        assertThatThrownBy(() -> new FcmSender(dir.resolve("absent.json"), fake.url(), json))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void noTokenOrKeyIsLogged(CapturedOutput output) {
        fake.answers.put(PHONE, FakePushServices.error(500, "INTERNAL", null));
        fcm.send(PHONE, DATA);
        fake.answers.put(PHONE, FakePushServices.error(400, PHONE, PHONE));
        fcm.send(PHONE, DATA);
        fake.close();
        fcm.send(PHONE, DATA);
        assertThat(output.getAll()).contains("FCM answered 500 INTERNAL").doesNotContain("APA91b").doesNotContain("access-1")
                .doesNotContain("may quote").doesNotContain("PRIVATE KEY");
    }
}
