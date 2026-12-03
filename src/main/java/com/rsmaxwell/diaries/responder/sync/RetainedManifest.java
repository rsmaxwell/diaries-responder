package com.rsmaxwell.diaries.responder.sync;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Counts distinct retained topics covered by the Reader's five canonical filters.
 * Callers must initialise from the reconciled broker tree and record only acknowledged
 * retained publications, in publication order. This class does not perform MQTT I/O.
 */
public final class RetainedManifest {
    public static final String TOPIC = "diaries/manifest";
    public static final int SCHEMA_VERSION = 1;
    private static final List<String> FAMILIES = List.of(
            "diaries", "pages", "fragments", "marquees", "images");
    private final Map<String, Set<String>> topics = new LinkedHashMap<>();

    public RetainedManifest(Collection<String> retainedTopics) {
        for (String family : FAMILIES) {
            topics.put(family, new LinkedHashSet<>());
        }
        for (String topic : retainedTopics) {
            recordPublication(topic, false);
        }
    }

    /** Match the MQTT single-level filters, not the validity of a payload or ID.
     * A malformed canonical publication must still count as received by the Reader.
     */
    public static boolean isCanonicalTopic(String topic) {
        return canonicalFamily(topic) != null;
    }

    private static String canonicalFamily(String topic) {
        String[] parts = topic.split("/", -1);
        if (parts.length != 3 || !"diaries".equals(parts[0]) || !FAMILIES.contains(parts[1])) {
            return null;
        }
        return parts[1];
    }

    private Set<String> familyTopics(String topic) {
        return topics.get(canonicalFamily(topic));
    }

    /** Returns true only when the manifest counts change. Empty payloads are tombstones. */
    public synchronized boolean recordPublication(String topic, boolean tombstone) {
        Set<String> family = familyTopics(topic);
        if (family == null) {
            return false;
        }
        return tombstone ? family.remove(topic) : family.add(topic);
    }

    public synchronized Map<String, Integer> counts() {
        Map<String, Integer> result = new LinkedHashMap<>();
        topics.forEach((family, members) -> result.put(family, members.size()));
        return java.util.Collections.unmodifiableMap(result);
    }

    /** Fixed schema: all five counts are delivered in a single retained publication. */
    public synchronized byte[] payload() {
        StringBuilder json = new StringBuilder("{\"schemaVersion\":")
                .append(SCHEMA_VERSION).append(",\"counts\":{");
        boolean first = true;
        for (var entry : topics.entrySet()) {
            if (!first) json.append(',');
            first = false;
            json.append('"').append(entry.getKey()).append("\":")
                    .append(entry.getValue().size());
        }
        return json.append("}}").toString().getBytes(StandardCharsets.UTF_8);
    }
}
