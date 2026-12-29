package com.devspace.fairshare.keycloak;

import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;

/**
 * Counts what each network did in the last hour, and what all of them did today (UTC). It counts in memory, which is
 * enough for one Keycloak, and starts over when that restarts.
 */
final class Limit {
    enum Answer { TAKEN, TOO_MANY_FROM_NETWORK, TOO_MANY_TODAY }

    /** So that the memory has a limit too. Above it, the oldest is forgotten. */
    static final int MOST_KEPT = 10_000;

    private static final Duration HOUR = Duration.ofHours(1);

    private record Entry(String network, Instant at) {}

    private final int perHour;
    private final int perDay;
    private final InstantSource clock;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private LocalDate today = LocalDate.MIN;
    private int takenToday;

    /** 0 means no limit. */
    Limit(int perHour, int perDay, InstantSource clock) {
        this.perHour = Math.min(perHour, MOST_KEPT);
        this.perDay = perDay;
        this.clock = clock;
    }

    /** Checks and counts in one step, so that two at once can't both get the last place. */
    synchronized Answer take(String network) {
        Instant now = clock.instant();
        while (!entries.isEmpty() && !entries.peekFirst().at().plus(HOUR).isAfter(now)) entries.removeFirst();
        if (!dayOf(now).equals(today)) {
            today = dayOf(now);
            takenToday = 0;
        }

        if (perHour > 0 && entries.stream().filter(entry -> entry.network().equals(network)).count() >= perHour)
            return Answer.TOO_MANY_FROM_NETWORK;
        if (perDay > 0 && takenToday >= perDay) return Answer.TOO_MANY_TODAY;

        if (entries.size() == MOST_KEPT) entries.removeFirst();
        entries.addLast(new Entry(network, now));
        takenToday++;
        return Answer.TAKEN;
    }

    /** Frees the network's newest place, for something that didn't happen after all. */
    synchronized void giveBack(String network) {
        for (Iterator<Entry> newestFirst = entries.descendingIterator(); newestFirst.hasNext(); ) {
            Entry entry = newestFirst.next();
            if (!entry.network().equals(network)) continue;
            newestFirst.remove();
            if (dayOf(entry.at()).equals(today)) takenToday--;
            return;
        }
    }

    private static LocalDate dayOf(Instant instant) {
        return LocalDate.ofInstant(instant, ZoneOffset.UTC);
    }
}
