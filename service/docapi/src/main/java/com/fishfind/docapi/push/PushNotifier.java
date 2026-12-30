package com.fishfind.docapi.push;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Tells followers about new stories (envfish-droid P2-16): 1 minute after the start and then every 5 minutes it reads the
 * stories of the last 3 days from csnews-env, claims from SQL Server whom to tell, sends through FCM and records what
 * became of each. Off when there is no {@link FcmSender} ({@code FCM_CREDENTIALS_FILE} not set).
 *
 * <p>A sweep, not a hook in the publish call: a restart or an outage loses nothing, the next sweep finds the same stories.
 * Nothing is sent twice, because a delivery is claimed in the database first and its result is recorded right after it.
 * Only a docapi that dies between those two sends a story again (10 minutes later); the app shows a story once.
 *
 * <p>Runs on its own thread, so a slow FCM delays no other timer, and outside the shared circuit breakers, so a failing
 * sweep takes no endpoint down.
 */
public class PushNotifier implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(PushNotifier.class);

    static final long FIRST_RUN_SECONDS = 60;
    static final long INTERVAL_SECONDS = 5 * 60;
    static final int BATCH = 50;
    /** A batch must end well before its claims are handed out again (10 minutes). */
    static final long BATCH_NANOS = TimeUnit.MINUTES.toNanos(4);
    static final int RECORD_ATTEMPTS = 3;
    static final int MAX_TITLE = 300;
    static final int MAX_SOURCE = 100;

    private final RecentNews news;
    private final PushDeliveryRepository repository;
    private final FcmSender fcm;
    private final long recordWaitMs;

    /** Sent, but SQL Server did not take the result: recorded before anything else is claimed. */
    private final Map<PushDelivery, Integer> unrecorded = new LinkedHashMap<>();
    private ScheduledExecutorService scheduler;
    private volatile boolean running;
    private volatile boolean stopping;

    /** @param fcm null = push is off */
    public PushNotifier(RecentNews news, PushDeliveryRepository repository, FcmSender fcm) {
        this(news, repository, fcm, 1000);
    }

    PushNotifier(RecentNews news, PushDeliveryRepository repository, FcmSender fcm, long recordWaitMs) {
        this.news = news;
        this.repository = repository;
        this.fcm = fcm;
        this.recordWaitMs = recordWaitMs;
    }

    @Override
    public void start() {
        running = true;
        if (fcm == null) {
            log.info("News push is off (FCM_CREDENTIALS_FILE not set or not usable).");
            return;
        }
        stopping = false;
        log.info("News push is on: a sweep every {} seconds.", INTERVAL_SECONDS);
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "news-push");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::run, FIRST_RUN_SECONDS, INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** Lets the message in progress end and its result be recorded; the rest of the batch is given back. */
    @Override
    public void stop() {
        running = false;
        stopping = true;
        if (scheduler == null) {
            return;
        }
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(15, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException ex) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    boolean enabled() {
        return fcm != null;
    }

    /** One sweep; an error ends it and is logged, and the next one starts over. */
    void run() {
        try {
            int sent = sweep();
            if (sent > 0) {
                log.info("News push: {} alerts sent", sent);
            }
        } catch (RuntimeException ex) {
            log.warn("News push sweep ended early; the next one is in {} seconds", INTERVAL_SECONDS, ex);
        }
    }

    /** @return how many deliveries reached a phone */
    int sweep() {
        for (Map.Entry<PushDelivery, Integer> e : List.copyOf(unrecorded.entrySet())) {
            repository.result(e.getKey(), e.getValue());
            unrecorded.remove(e.getKey());
        }
        if (!repository.anyDevice()) {
            return 0;
        }
        List<PushStory> stories = news.read();
        if (stories.isEmpty()) {
            return 0;
        }
        Map<String, PushStory> byId = new HashMap<>();
        stories.forEach(s -> byId.put(s.newsId().toLowerCase(Locale.ROOT), s));

        int sent = 0;
        boolean goOn = true;
        while (goOn && !stopping) {
            List<PushDelivery> batch = repository.claim(stories, BATCH);
            if (batch.isEmpty()) {
                break;
            }
            long end = System.nanoTime() + BATCH_NANOS;
            for (PushDelivery d : batch) {
                if (!goOn || stopping || System.nanoTime() - end > 0) {
                    giveBack(d);
                    continue;
                }
                PushStory story = byId.get(d.newsId().toLowerCase(Locale.ROOT));
                Result r = deliver(d, message(d, story));
                sent += r.outcome == PushDeliveryRepository.SENT ? 1 : 0;
                goOn = r.goOn;
                record(d, r.outcome);
            }
        }
        return sent;
    }

    /** @param goOn false when FCM is failing: the rest waits for the next sweep */
    private record Result(int outcome, boolean goOn) {
    }

    private Result deliver(PushDelivery d, Map<String, String> message) {
        boolean sent = false;
        boolean failed = false;
        boolean down = false;
        for (String token : d.tokens()) {
            switch (fcm.send(token, message)) {
                case SENT -> sent = true;
                case DEAD_TOKEN -> forget(d.userId(), token);
                case REFUSED -> { }
                case FAILED -> failed = true;
                case DOWN -> down = true;
            }
            if (failed || down) {
                break;
            }
        }
        // One phone that got it settles the story: trying again would send it to that phone twice.
        int outcome = sent ? PushDeliveryRepository.SENT
                : failed ? PushDeliveryRepository.FAILED
                : down ? PushDeliveryRepository.NOT_TRIED
                : PushDeliveryRepository.CLOSED;
        return new Result(outcome, !failed && !down);
    }

    /** What the app gets: it checks {@code userId} against the signed-in account and shows a story once. */
    static Map<String, String> message(PushDelivery d, PushStory story) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("type", "news");
        m.put("userId", d.userId());
        m.put("newsId", story == null ? d.newsId() : story.newsId());
        m.put("title", cut(story == null ? null : story.title(), MAX_TITLE));
        m.put("source", cut(story == null ? null : story.source(), MAX_SOURCE));
        m.put("about", cut(d.about(), MAX_SOURCE));
        return m;
    }

    /** FCM takes 4096 bytes of data. */
    private static String cut(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.strip();
        if (t.length() <= max) {
            return t;
        }
        int end = Character.isHighSurrogate(t.charAt(max - 2)) ? max - 2 : max - 1;
        return t.substring(0, end) + "…";
    }

    private void forget(String userId, String token) {
        try {
            repository.removeDevice(userId, token);
            log.info("News push: a phone FCM no longer knows was removed");
        } catch (RuntimeException ex) {
            // the next story for that phone removes it
            log.warn("News push: a dead phone could not be removed: {}", ex.getClass().getSimpleName());
        }
    }

    private void giveBack(PushDelivery d) {
        try {
            repository.result(d, PushDeliveryRepository.NOT_TRIED);
        } catch (RuntimeException ex) {
            // the claim runs out by itself
            log.warn("News push: {} could not be given back: {}", d, ex.getClass().getSimpleName());
        }
    }

    private void record(PushDelivery d, int outcome) {
        if (outcome == PushDeliveryRepository.NOT_TRIED) {
            giveBack(d);
            return;
        }
        for (int attempt = 1; ; attempt++) {
            try {
                repository.result(d, outcome);
                return;
            } catch (RuntimeException ex) {
                if (attempt == RECORD_ATTEMPTS) {
                    unrecorded.put(d, outcome);
                    throw ex;
                }
                try {
                    Thread.sleep(recordWaitMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }
}
