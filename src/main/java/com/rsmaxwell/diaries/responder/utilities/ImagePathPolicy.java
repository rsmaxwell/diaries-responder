package com.rsmaxwell.diaries.responder.utilities;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.rsmaxwell.diaries.responder.model.Image;

/** Portable user-path syntax and conservative, read-only resolution beneath a real Files root. */
public final class ImagePathPolicy {
    static final String STAGING = ".image-staging";
    private final Path root;

    public ImagePathPolicy(Path configuredRoot) throws IOException {
        root = configuredRoot.toRealPath();
        if (!Files.isDirectory(root)) throw new IOException("Files root is not a directory");
    }

    public Path root() { return root; }

    public String canonicalPath(String input) {
        String result = canonicalDirectory(input);
        Image.validateCanonicalRelativePath(result);
        return result;
    }

    /** Empty string denotes the root for directory guards; no URL decoding or traversal collapse. */
    public String canonicalDirectory(String input) {
        if (input == null) throw new IllegalArgumentException("Relative path is required");
        String portable = Normalizer.normalize(input.replace('\\', '/'), Normalizer.Form.NFC);
        if (portable.startsWith("/") || portable.contains(":"))
            throw new IllegalArgumentException("Absolute paths and URIs are forbidden");
        var segments = new ArrayList<String>();
        for (String part : portable.split("/", -1)) {
            if (part.equals("..")) throw new IllegalArgumentException("Path traversal is forbidden");
            if (part.isEmpty() || part.equals(".")) continue;
            validateSegment(part);
            if (part.equalsIgnoreCase(STAGING)) throw new IllegalArgumentException("Reserved upload directory");
            segments.add(part);
        }
        return String.join("/", segments);
    }

    public String uploadPath(String subdirectory, String filename) {
        if (filename == null || filename.isBlank() || filename.contains("/") || filename.contains("\\")
                || filename.equals(".") || filename.equals(".."))
            throw new IllegalArgumentException("Upload name must be a basename");
        String directory = canonicalDirectory(subdirectory);
        return canonicalPath((directory.isEmpty() ? "" : directory + "/") + filename);
    }

    private static void validateSegment(String value) {
        String stem = value.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
        if (value.isBlank() || value.endsWith(".") || value.endsWith(" ")
                || value.codePoints().anyMatch(c -> Character.isISOControl(c) || "<>\"|?*".indexOf(c) >= 0)
                || stem.matches("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]"))
            throw new IllegalArgumentException("Non-portable path segment");
    }

    public Path resolve(String input) throws IOException {
        return resolveCanonical(canonicalPath(input));
    }

    public Path resolveDirectory(String input) throws IOException {
        return resolveCanonical(canonicalDirectory(input));
    }

    private Path resolveCanonical(String canonical) throws IOException {
        verifyRoot();
        Path current = root;
        if (canonical.isEmpty()) return current;
        for (String segment : canonical.split("/")) {
            if (Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) {
                // Reject existing case/NFC aliases on either OS. Database folding remains authoritative.
                try (var children = Files.newDirectoryStream(current)) {
                    for (Path child : children) {
                        String actual = child.getFileName().toString();
                        if (Normalizer.normalize(actual, Normalizer.Form.NFC).equalsIgnoreCase(segment)
                                && !actual.equals(segment)) throw new IOException("Existing path has a case or Unicode alias");
                    }
                }
            }
            current = current.resolve(segment);
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) verifyEntry(current);
        }
        return current;
    }

    void verifyRoot() throws IOException {
        if (!root.toRealPath().equals(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Files root identity changed");
    }

    static void verifyEntry(Path path) throws IOException {
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther() || !path.toRealPath().equals(path.toAbsolutePath().normalize()))
            throw new IOException("Symlinks and reparse-point aliases are forbidden beneath Files root");
    }

    /** One child of a verified directory listing, with the attributes read for it (0092-FEAT). */
    public record Entry(Path path, String name, BasicFileAttributes attributes) {}

    /**
     * 0092-FEAT: lists a directory that was obtained from {@link #resolveDirectory} with one directory
     * read and one attribute read per child, instead of resolving every child from the root (which
     * enumerated every ancestor directory again for each child — O(n²) work on the NAS).
     * <p>
     * A child is omitted when {@link #resolve} would reject it: a non-portable or reserved name, a name
     * that is not NFC, a case/NFC alias of another child, a symbolic link or other special entry. The
     * per-child real-path check is not repeated: the directory itself is verified, and a child taken
     * from its own listing that is neither a link nor a special entry has that directory as its real
     * parent and its listed name as its real name.
     */
    public List<Entry> listVerified(Path directory) throws IOException {
        verifyRoot();
        Path dir = directory.toAbsolutePath().normalize();
        if (!dir.startsWith(root)) throw new IOException("Directory is outside the Files root");
        if (!dir.equals(root)) verifyEntry(dir);
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a directory");

        List<Path> children = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) children.add(child);
        }
        List<String> names = new ArrayList<>(children.size());
        for (Path child : children) names.add(child.getFileName().toString());

        String parent = root.relativize(dir).toString().replace('\\', '/');
        List<Entry> entries = new ArrayList<>(children.size());
        for (int i = 0; i < children.size(); i++) {
            String name = names.get(i);
            String segment;
            try {
                canonicalPath(parent.isEmpty() ? name : parent + "/" + name);
                segment = Normalizer.normalize(name, Normalizer.Form.NFC);
            } catch (IllegalArgumentException rejected) {
                continue;
            }
            if (!segment.equals(name) || hasAlias(names, segment)) continue;
            BasicFileAttributes attributes;
            try {
                attributes = Files.readAttributes(children.get(i), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (IOException vanished) {
                continue;
            }
            if (attributes.isSymbolicLink() || attributes.isOther()) continue;
            entries.add(new Entry(children.get(i), name, attributes));
        }
        return entries;
    }

    /** A file found by {@link #resolveFileForRead}, with the attributes read for it. */
    public record ReadTarget(Path path, BasicFileAttributes attributes) {}

    /**
     * 0092-FEAT: resolves an existing entry for reading (the static file server), remembering verified
     * directories and their listings in {@code cache} so that a request costs one attribute read when
     * the folders are known.
     * <p>
     * The rules are those of {@link #resolve} for an existing path: portable canonical syntax, a
     * verified root, each folder verified (not a link or reparse point, real path equal to itself, a
     * directory), and no case/NFC alias beside any segment. Each segment must also appear exactly in
     * its folder's listing, so the entry's listed name is its real name and the per-entry real-path
     * check is not needed (as in {@link #listVerified}). The entry itself is read on every call and
     * refused when it is a link or special entry. A name missing from a remembered listing causes one
     * fresh listing (for files added since).
     */
    public ReadTarget resolveFileForRead(String input, VerifiedDirectoryCache cache) throws IOException {
        String canonical = canonicalPath(input);
        if (canonical.isEmpty()) throw new NoSuchFileException(input);
        if (!cache.rootFresh(root)) {
            verifyRoot();
            cache.rootVerified(root);
        }
        Path current = root;
        for (String segment : canonical.split("/")) {
            List<String> names = verifiedNames(current, cache, false);
            if (!names.contains(segment)) names = verifiedNames(current, cache, true);
            if (!names.contains(segment)) throw new NoSuchFileException(canonical);
            if (hasAlias(names, segment)) throw new IOException("Existing path has a case or Unicode alias");
            current = current.resolve(segment);
        }
        BasicFileAttributes attributes = Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther())
            throw new IOException("Symlinks and reparse-point aliases are forbidden beneath Files root");
        return new ReadTarget(current, attributes);
    }

    private List<String> verifiedNames(Path directory, VerifiedDirectoryCache cache, boolean refresh) throws IOException {
        if (!refresh) {
            List<String> known = cache.names(directory);
            if (known != null) return known;
        }
        if (!directory.equals(root)) verifyEntry(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Not a directory");
        List<String> names = new ArrayList<>();
        try (var stream = Files.newDirectoryStream(directory)) {
            for (Path child : stream) names.add(child.getFileName().toString());
        }
        cache.put(directory, names);
        return names;
    }

    /** The same alias rule as {@link #resolve}: another entry equal ignoring case after NFC, but not identical. */
    private static boolean hasAlias(List<String> names, String segment) {
        for (String actual : names) {
            if (Normalizer.normalize(actual, Normalizer.Form.NFC).equalsIgnoreCase(segment) && !actual.equals(segment))
                return true;
        }
        return false;
    }

    /** Creates only validated parent directories, rechecking each component after creation. */
    public Path createParentDirectories(String canonical) throws IOException {
        Path target = resolve(canonical);
        Path current = root;
        for (Path segment : root.relativize(target.getParent())) {
            if (segment.toString().isEmpty()) continue;
            current = current.resolve(segment);
            if (!Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                try { Files.createDirectory(current); }
                catch (java.nio.file.FileAlreadyExistsException concurrentCreation) { /* Validate below. */ }
            }
            verifyEntry(current);
            if (!Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Parent is not a directory");
        }
        return resolve(canonical);
    }
}
