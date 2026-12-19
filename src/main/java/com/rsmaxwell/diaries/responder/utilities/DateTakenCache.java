package com.rsmaxwell.diaries.responder.utilities;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * 0092-FEAT: remembers each image's "date taken" and reads missing dates in parallel.
 *
 * <p>Reading the date opens and parses the image, which costs a network round trip or more per file
 * on the NAS. Entries are keyed by path, size and last-modified time, so a replaced or edited file is
 * read again. An absent date is remembered too (most PNGs have none). A read that fails unexpectedly
 * is not remembered, so it is tried again next time. The cache is held in memory only: the first
 * listing after a restart reads every file, in parallel.</p>
 */
public final class DateTakenCache {

    public static final int DEFAULT_THREADS = 8;
    public static final int DEFAULT_MAX_ENTRIES = 10_000;

    private record Key(Path path, long size, long modifiedMillis) {}

    /** Dates by path (a null value means the image has no date), with cache statistics. */
    public record Result(Map<Path, Long> dates, int cached, int read) {}

    private final Map<Key, Optional<Long>> cache = new ConcurrentHashMap<>();
    private final Function<Path, Long> reader;
    private final ExecutorService pool;
    private final int maxEntries;

    public DateTakenCache(Function<Path, Long> reader, int threads, int maxEntries) {
        this.reader = reader;
        this.maxEntries = maxEntries;
        AtomicInteger counter = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "date-taken-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    public Result lookup(List<ImagePathPolicy.Entry> files) {
        Map<Path, Long> dates = new HashMap<>();
        Map<Key, CompletableFuture<Long>> pending = new HashMap<>();
        Map<Path, Key> keys = new HashMap<>();
        int cached = 0;

        for (ImagePathPolicy.Entry file : files) {
            Key key = new Key(file.path(), file.attributes().size(), file.attributes().lastModifiedTime().toMillis());
            keys.put(file.path(), key);
            Optional<Long> known = cache.get(key);
            if (known != null) {
                dates.put(file.path(), known.orElse(null));
                cached++;
            } else if (!pending.containsKey(key)) {
                pending.put(key, CompletableFuture.supplyAsync(() -> reader.apply(key.path()), pool));
            }
        }

        if (!pending.isEmpty() && cache.size() + pending.size() > maxEntries) {
            cache.clear(); // simple bound: start again rather than track usage
        }

        List<Path> waiting = new ArrayList<>();
        for (Map.Entry<Path, Key> entry : keys.entrySet()) {
            if (!dates.containsKey(entry.getKey())) waiting.add(entry.getKey());
        }
        for (Path path : waiting) {
            Key key = keys.get(path);
            Long date;
            try {
                date = pending.get(key).join();
                cache.put(key, Optional.ofNullable(date));
            } catch (RuntimeException failure) {
                date = null; // not remembered: try again next time
            }
            dates.put(path, date);
        }
        return new Result(dates, cached, pending.size());
    }

    public int size() {
        return cache.size();
    }
}
