package com.rsmaxwell.diaries.responder.utilities;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VerifiedDirectoryCacheTest {
    @TempDir Path root;

    private static final long TTL = 1_000;

    @Test void readResolvesLikeResolveAndReturnsAttributes() throws Exception {
        var policy = new ImagePathPolicy(root);
        Path maps = Files.createDirectories(root.resolve("diary/images"));
        Files.writeString(maps.resolve("a.png"), "abc");
        var cache = new VerifiedDirectoryCache();

        var target = policy.resolveFileForRead("diary/images/a.png", cache);
        assertEquals(policy.resolve("diary/images/a.png"), target.path());
        assertTrue(target.attributes().isRegularFile());
        assertEquals(3L, target.attributes().size());
        assertEquals(3, cache.size(), "root, diary and images remembered");

        assertTrue(policy.resolveFileForRead("diary/images", cache).attributes().isDirectory());
        assertThrows(NoSuchFileException.class, () -> policy.resolveFileForRead("diary/images/missing.png", cache));
        assertThrows(IllegalArgumentException.class, () -> policy.resolveFileForRead("../outside.png", cache));
        assertThrows(IllegalArgumentException.class, () -> policy.resolveFileForRead(".image-staging/x.png", cache));
    }

    @Test void findsFilesAddedSinceTheListingWasRemembered() throws Exception {
        var policy = new ImagePathPolicy(root);
        Files.writeString(root.resolve("a.png"), "a");
        var cache = new VerifiedDirectoryCache();
        policy.resolveFileForRead("a.png", cache);
        Files.writeString(root.resolve("b.png"), "b");
        assertEquals(root.resolve("b.png"), policy.resolveFileForRead("b.png", cache).path());
    }

    @Test void deletedFileIsNotServedFromTheRememberedListing() throws Exception {
        var policy = new ImagePathPolicy(root);
        Path a = Files.writeString(root.resolve("a.png"), "a");
        var cache = new VerifiedDirectoryCache();
        policy.resolveFileForRead("a.png", cache);
        Files.delete(a);
        assertThrows(IOException.class, () -> policy.resolveFileForRead("a.png", cache));
    }

    @Test void linksAreRefusedEvenWhenTheFolderIsRemembered() throws Exception {
        var policy = new ImagePathPolicy(root);
        Files.writeString(root.resolve("plain.png"), "x");
        var cache = new VerifiedDirectoryCache();
        policy.resolveFileForRead("plain.png", cache);
        try { Files.createSymbolicLink(root.resolve("link.png"), root.resolve("plain.png")); }
        catch (IOException | UnsupportedOperationException unavailable) { Assumptions.assumeTrue(false, "symbolic links unavailable"); }
        try {
            assertThrows(IOException.class, () -> policy.resolveFileForRead("link.png", cache));
        } finally {
            Files.deleteIfExists(root.resolve("link.png"));
        }
    }

    @Test void linkedFoldersCannotEscapeTheRoot() throws Exception {
        var policy = new ImagePathPolicy(root);
        Path outside = Files.createTempDirectory(root.getParent(), "read-outside-");
        try {
            Files.writeString(outside.resolve("secret.png"), "secret");
            try { Files.createSymbolicLink(root.resolve("escape"), outside); }
            catch (IOException | UnsupportedOperationException unavailable) { Assumptions.assumeTrue(false, "symbolic links unavailable"); }
            var cache = new VerifiedDirectoryCache();
            assertThrows(IOException.class, () -> policy.resolveFileForRead("escape/secret.png", cache));
            assertThrows(IOException.class, () -> policy.resolveFileForRead("escape/secret.png", cache));
        } finally {
            Files.deleteIfExists(root.resolve("escape"));
            Files.deleteIfExists(outside.resolve("secret.png"));
            Files.deleteIfExists(outside);
        }
    }

    @Test void aliasesAreRefusedAndANewAliasIsSeenOnceTheListingExpires() throws Exception {
        var policy = new ImagePathPolicy(root);
        Path maps = Files.createDirectory(root.resolve("Maps"));
        Files.writeString(maps.resolve("Image.png"), "one");
        AtomicLong now = new AtomicLong();
        var cache = new VerifiedDirectoryCache(TTL, 100, now::get);
        policy.resolveFileForRead("Maps/Image.png", cache);
        try { Files.writeString(maps.resolve("image.png"), "two", java.nio.file.StandardOpenOption.CREATE_NEW); }
        catch (java.nio.file.FileAlreadyExistsException caseInsensitive) { Assumptions.assumeTrue(false, "case-insensitive file system"); }

        // Within the remembered period the folder is trusted as listed (documented trade-off).
        assertEquals(maps.resolve("Image.png"), policy.resolveFileForRead("Maps/Image.png", cache).path());
        // The new name is not in the remembered listing, so it is listed afresh — and refused as an alias.
        assertThrows(IOException.class, () -> policy.resolveFileForRead("Maps/image.png", cache));
        now.addAndGet(TTL);
        assertThrows(IOException.class, () -> policy.resolveFileForRead("Maps/Image.png", cache));
    }

    @Test void entriesExpireAndTheCacheStaysWithinItsBound() {
        AtomicLong now = new AtomicLong();
        var cache = new VerifiedDirectoryCache(TTL, 2, now::get);
        cache.put(root.resolve("a"), List.of("x"));
        assertEquals(List.of("x"), cache.names(root.resolve("a")));
        now.addAndGet(TTL - 1);
        assertEquals(List.of("x"), cache.names(root.resolve("a")));
        now.addAndGet(1);
        assertNull(cache.names(root.resolve("a")));

        cache.put(root.resolve("b"), List.of());
        cache.put(root.resolve("c"), List.of());
        cache.put(root.resolve("d"), List.of());
        assertTrue(cache.size() <= 2, "size " + cache.size());

        assertFalse(cache.rootFresh(root));
        cache.rootVerified(root);
        assertTrue(cache.rootFresh(root));
        now.addAndGet(TTL);
        assertFalse(cache.rootFresh(root));
    }
}
