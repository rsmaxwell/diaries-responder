package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DateTakenCacheTest {
    @TempDir Path root;

    private ImagePathPolicy.Entry entry(Path file) throws IOException {
        return new ImagePathPolicy.Entry(file, file.getFileName().toString(),
                Files.readAttributes(file, BasicFileAttributes.class));
    }

    private Path file(String name, String content) throws IOException {
        return Files.writeString(root.resolve(name), content);
    }

    @Test void readsEachImageOnceAndRemembersDatesIncludingAbsentOnes() throws Exception {
        Path a = file("a.jpg", "a"), b = file("b.png", "b");
        Map<Path, AtomicInteger> reads = new ConcurrentHashMap<>();
        var cache = new DateTakenCache(p -> {
            reads.computeIfAbsent(p, k -> new AtomicInteger()).incrementAndGet();
            return p.equals(a) ? 1_000L : null;
        }, 2, 100);

        var first = cache.lookup(List.of(entry(a), entry(b)));
        assertEquals(1_000L, first.dates().get(a));
        assertTrue(first.dates().containsKey(b));
        assertNull(first.dates().get(b));
        assertEquals(0, first.cached());
        assertEquals(2, first.read());

        var second = cache.lookup(List.of(entry(a), entry(b)));
        assertEquals(1_000L, second.dates().get(a));
        assertNull(second.dates().get(b));
        assertEquals(2, second.cached());
        assertEquals(0, second.read());
        assertEquals(1, reads.get(a).get());
        assertEquals(1, reads.get(b).get());
    }

    @Test void readsAgainWhenTheFileChanges() throws Exception {
        Path a = file("a.jpg", "a");
        AtomicInteger reads = new AtomicInteger();
        var cache = new DateTakenCache(p -> (long) reads.incrementAndGet(), 2, 100);

        assertEquals(1L, cache.lookup(List.of(entry(a))).dates().get(a));
        Files.writeString(a, "longer content");
        Files.setLastModifiedTime(a, FileTime.fromMillis(1_700_000_000_000L));
        var after = cache.lookup(List.of(entry(a)));
        assertEquals(2L, after.dates().get(a));
        assertEquals(1, after.read());
    }

    @Test void readsMissingDatesInParallel() throws Exception {
        Path a = file("a.jpg", "a"), b = file("b.jpg", "b");
        CountDownLatch bothStarted = new CountDownLatch(2);
        var cache = new DateTakenCache(p -> {
            bothStarted.countDown();
            try {
                return bothStarted.await(5, TimeUnit.SECONDS) ? 7L : null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }, 2, 100);

        var result = cache.lookup(List.of(entry(a), entry(b)));
        assertEquals(7L, result.dates().get(a), "both reads must run at the same time");
        assertEquals(7L, result.dates().get(b));
    }

    @Test void unexpectedFailureIsNotRemembered() throws Exception {
        Path a = file("a.jpg", "a");
        AtomicInteger calls = new AtomicInteger();
        var cache = new DateTakenCache(p -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("boom");
            return 5L;
        }, 1, 100);

        assertNull(cache.lookup(List.of(entry(a))).dates().get(a));
        assertEquals(0, cache.size());
        assertEquals(5L, cache.lookup(List.of(entry(a))).dates().get(a));
        assertEquals(1, cache.size());
    }

    @Test void staysWithinItsBound() throws Exception {
        var cache = new DateTakenCache(p -> 1L, 2, 3);
        for (int i = 0; i < 10; i++) {
            Path f = file("f" + i + ".jpg", "x");
            cache.lookup(List.of(entry(f)));
            assertTrue(cache.size() <= 3, "size " + cache.size());
        }
    }
}
