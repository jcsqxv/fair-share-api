package com.devspace.fairshare.keycloak;

import static com.devspace.fairshare.keycloak.Limit.Answer.TAKEN;
import static com.devspace.fairshare.keycloak.Limit.Answer.TOO_MANY_FROM_NETWORK;
import static com.devspace.fairshare.keycloak.Limit.Answer.TOO_MANY_TODAY;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/** Runs while the image is built, without a test library. What needs a Keycloak is in hosting/test/sign_ups.py. */
final class LimitTest {
    private static Instant now = Instant.parse("2026-01-01T10:00:00Z");

    public static void main(String[] arguments) {
        anHourRolls();
        aDayEndsAtMidnight();
        whatDidNotHappenIsGivenBack();
        zeroMeansNone();
        manyAtOnce();
        theOldestIsForgotten();
        networks();
        System.out.println("The limit works");
    }

    private static void anHourRolls() {
        Limit limit = limit(2, 0);
        same(TAKEN, limit.take("a"));
        pass(Duration.ofMinutes(30));
        same(TAKEN, limit.take("a"));
        same(TOO_MANY_FROM_NETWORK, limit.take("a"));
        same(TAKEN, limit.take("b"));
        pass(Duration.ofMinutes(30).minusNanos(1));
        same(TOO_MANY_FROM_NETWORK, limit.take("a"));
        pass(Duration.ofNanos(1));
        same(TAKEN, limit.take("a"));
        same(TOO_MANY_FROM_NETWORK, limit.take("a"));
    }

    private static void aDayEndsAtMidnight() {
        now = Instant.parse("2026-01-01T23:59:59Z");
        Limit limit = limit(0, 2);
        same(TAKEN, limit.take("a"));
        same(TAKEN, limit.take("b"));
        same(TOO_MANY_TODAY, limit.take("c"));
        pass(Duration.ofSeconds(1));
        same(TAKEN, limit.take("c"));
        // Yesterday's doesn't make room today
        limit.giveBack("a");
        same(TAKEN, limit.take("c"));
        same(TOO_MANY_TODAY, limit.take("c"));
    }

    private static void whatDidNotHappenIsGivenBack() {
        Limit limit = limit(1, 1);
        same(TAKEN, limit.take("a"));
        limit.giveBack("a");
        limit.giveBack("a");
        same(TAKEN, limit.take("a"));
        same(TOO_MANY_FROM_NETWORK, limit.take("a"));
        same(TOO_MANY_TODAY, limit.take("b"));
    }

    private static void zeroMeansNone() {
        Limit limit = limit(0, 0);
        for (int i = 0; i < 1000; i++) same(TAKEN, limit.take("a"));
    }

    private static void manyAtOnce() {
        Limit limit = limit(20, 0);
        same(20L, IntStream.range(0, 10_000).parallel().filter(i -> limit.take("a") == TAKEN).count());
    }

    private static void theOldestIsForgotten() {
        Limit limit = limit(1, 0);
        for (int i = 0; i < Limit.MOST_KEPT; i++) same(TAKEN, limit.take("network " + i));
        same(TOO_MANY_FROM_NETWORK, limit.take("network 0"));
        same(TAKEN, limit.take("one more"));
        same(TAKEN, limit.take("network 0"));
    }

    private static void networks() {
        same("203.0.113.7", Visitor.networkOf(List.of("203.0.113.7")));
        same("203.0.113.7", Visitor.networkOf(List.of("::ffff:203.0.113.7")));
        String network = Visitor.networkOf(List.of("2001:db8:1:2::1"));
        same("20010db800010002/64", network);
        same(network, Visitor.networkOf(List.of("[2001:0DB8:1:2:ffff::9]")));
        same(false, network.equals(Visitor.networkOf(List.of("2001:db8:1:3::1"))));

        same(Visitor.UNKNOWN, Visitor.networkOf(null));
        same(Visitor.UNKNOWN, Visitor.networkOf(List.of()));
        same(Visitor.UNKNOWN, Visitor.networkOf(List.of("203.0.113.7", "203.0.113.8")));
        for (String wrong : List.of("", "example.com", "1.2.3", "1.2.3.4.", "1.2.3.256", "1.2.3.4:80", "1.2.3.4, 5.6.7.8", "a:b"))
            same(Visitor.UNKNOWN, Visitor.networkOf(List.of(wrong)));
    }

    private static Limit limit(int perHour, int perDay) {
        return new Limit(perHour, perDay, () -> now);
    }

    private static void pass(Duration time) {
        now = now.plus(time);
    }

    private static void same(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("Expected " + expected + ", not " + actual);
    }
}
