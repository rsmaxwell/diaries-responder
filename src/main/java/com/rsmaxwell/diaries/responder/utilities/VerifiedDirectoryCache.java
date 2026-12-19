package com.rsmaxwell.diaries.responder.utilities;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 0092-FEAT: short-lived memory of directories that {@link ImagePathPolicy} has verified, with their
 * listings, so that serving an image does not list and re-verify every ancestor folder on the NAS.
 *
 * <p>An entry lasts {@link #DEFAULT_TTL_NANOS} (30 s). Within that time a change to a folder (a new
 * alias or a replaced folder) may go unnoticed by reads; the file itself is always checked on each
 * request. Used only for reading; uploads and listings still verify in full.</p>
 */
public final class VerifiedDirectoryCache {

    public static final long DEFAULT_TTL_NANOS = TimeUnit.SECONDS.toNanos(30);
    public static final int DEFAULT_MAX_ENTRIES = 1_000;

    private record Listing(List<String> names, long expiresAt) {}

    private final Map<Path, Listing> listings = new ConcurrentHashMap<>();
    private final long ttlNanos;
    private final int maxEntries;
    private final LongSupplier clock;
    private volatile Path verifiedRoot;
    private volatile long rootExpiresAt;

    public VerifiedDirectoryCache() {
        this(DEFAULT_TTL_NANOS, DEFAULT_MAX_ENTRIES, System::nanoTime);
    }

    public VerifiedDirectoryCache(long ttlNanos, int maxEntries, LongSupplier clock) {
        this.ttlNanos = ttlNanos;
        this.maxEntries = maxEntries;
        this.clock = clock;
    }

    boolean rootFresh(Path root) {
        return root.equals(verifiedRoot) && clock.getAsLong() - rootExpiresAt < 0;
    }

    void rootVerified(Path root) {
        rootExpiresAt = clock.getAsLong() + ttlNanos;
        verifiedRoot = root;
    }

    /** The names in a verified directory, or null when unknown or expired. */
    List<String> names(Path directory) {
        Listing listing = listings.get(directory);
        if (listing == null) return null;
        if (clock.getAsLong() - listing.expiresAt() >= 0) {
            listings.remove(directory, listing);
            return null;
        }
        return listing.names();
    }

    void put(Path directory, List<String> names) {
        if (listings.size() >= maxEntries && !listings.containsKey(directory)) listings.clear();
        listings.put(directory, new Listing(List.copyOf(names), clock.getAsLong() + ttlNanos));
    }

    public int size() {
        return listings.size();
    }
}
