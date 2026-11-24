package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.nio.file.Path;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Immutable, hash-pinned 0028 Step 1 input package. No database access. */
public final class ReviewedInputs {
    public static final List<String> DISPOSITIONS = List.of("fragment_id", "expected_fragment_version", "page_id", "marquee_id", "fragment_type_before", "year", "month", "day", "sequence", "original_html_sha256", "embedded_image_count", "disposition", "review_note", "reviewed_by", "reviewed_at");
    public static final List<String> IMAGES = List.of("fragment_id", "embedded_image_ordinal", "original_src", "original_src_sha256", "resolved_relative_path", "match_method", "resolved_image_id", "expected_image_checksum", "occurrence_action", "image_text", "review_note");
    public static final List<String> PRESERVATION = List.of("fragment_id", "embedded_image_ordinal", "approved_page_id", "page_provenance", "suffix_verified", "text_allocation", "caption_override", "v2_review_confirmed", "reviewed_by", "reviewed_at", "link_handling", "source_link_url_sha256", "image_link_url_PRIVATE", "review_clear_confirmed", "marquee_handling", "source_marquee_status", "source_marquee_id", "source_marquee_page_id", "source_marquee_version", "source_marquee_geometry_sha256", "review_remove_marquee_confirmed", "original_html_sha256", "source_img_sha256", "review_note");
    public record Item(long fragmentId, Map<String, String> source, Map<String, String> image, Map<String, String> v2) {
        public boolean convert() { return source.get("disposition").equals("CONVERT_TO_IMAGE"); }
        public long destinationPage() { return Long.parseLong(v2.get("approved_page_id")); }
        public long imageId() { return Long.parseLong(image.get("resolved_image_id")); }
        public String newText() { return image.get("image_text"); }
        public String link() { return v2.get("image_link_url_PRIVATE"); }
    }
    public final List<Item> items;
    public final Map<String, String> hashes;
    public final String identity;

    private ReviewedInputs(List<Item> items, Map<String,String> hashes) {
        this.items = List.copyOf(items);
        this.hashes = Map.copyOf(hashes);
        this.identity = hashes.get("0028-dispositions.csv") + ":" + hashes.get("0028-image-decisions.csv") + ":" + hashes.get("0028-v2-preservation-decisions.PRIVATE.csv");
    }
    public static String sha(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }
    public static String sha(String data) throws Exception { return sha(data.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
    public static String sha(Path path) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(var stream=Files.newInputStream(path)) {
            byte[] block=new byte[1024*1024];
            for(int size;(size=stream.read(block))!=-1;)digest.update(block,0,size);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
    public static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
    public static ReviewedInputs load(Path directory) throws Exception {
        var mapper = new ObjectMapper();
        JsonNode receipt = mapper.readTree(directory.resolve("PREPARATION-RESULT.json").toFile());
        require("0028-step1-prepared-migration-inputs-v1".equals(receipt.path("schema").asText()), "Unknown preparation receipt schema");
        require("PREPARED_NOT_APPROVED".equals(receipt.path("status").asText()) && !receipt.path("productionApplyAllowed").asBoolean(true) && !receipt.path("migrationApproved").asBoolean(true), "Unexpected preparation authority");
        Map<String,String> hashes = new TreeMap<>();
        for (String name : List.of("0028-dispositions.csv", "0028-image-decisions.csv", "0028-v2-preservation-decisions.PRIVATE.csv")) {
            String hash = sha(directory.resolve(name));
            require(hash.equals(receipt.path("output_sha256").path(name).asText()), "Prepared CSV hash mismatch: " + name);
            hashes.put(name,hash);
        }
        var ds = RfcCsv.read(directory.resolve("0028-dispositions.csv"), DISPOSITIONS);
        var images = RfcCsv.read(directory.resolve("0028-image-decisions.csv"), IMAGES);
        var policies = RfcCsv.read(directory.resolve("0028-v2-preservation-decisions.PRIVATE.csv"), PRESERVATION);
        require(ds.size()==72 && images.size()==72 && policies.size()==72, "Review occurrence count must be exactly 72");
        Map<String,Map<String,String>> imap=new HashMap<>(), vmap=new HashMap<>();
        for (var row:images) require(imap.putIfAbsent(key(row),row)==null, "Duplicate image occurrence " + key(row));
        for (var row:policies) require(vmap.putIfAbsent(key(row),row)==null, "Duplicate preservation occurrence " + key(row));
        require(imap.keySet().equals(vmap.keySet()), "Image/preservation key coverage differs");
        var result = new ArrayList<Item>();
        Set<Long> seen = new HashSet<>();
        int conversions = 0, deferred = 0, links = 0, marquees = 0;
        for (var source:ds) {
            long fid = positiveLong(source.get("fragment_id"));
            require(seen.add(fid), "Multiple dispositions for Fragment " + fid);
            String key = fid + ":1";
            require("1".equals(source.get("embedded_image_count")), "Unexpected occurrence count for " + fid);
            var img = imap.get(key); var v = vmap.get(key);
            require(img!=null && v!=null, "Missing occurrence " + key);
            require(shaHex(source.get("original_html_sha256")) && source.get("original_html_sha256").equals(v.get("original_html_sha256")), "Source HTML hash mismatch " + fid);
            require(shaHex(img.get("original_src_sha256")) && img.get("original_src_sha256").equals(v.get("source_img_sha256")), "Source image hash mismatch " + fid);
            require("1".equals(img.get("embedded_image_ordinal")), "Unexpected embedded image ordinal " + fid);
            require(source.get("reviewed_at")!=null && !source.get("reviewed_at").isBlank(), "Missing source review timestamp " + fid);
            require(source.get("reviewed_by")!=null && !source.get("reviewed_by").isBlank(), "Missing source reviewer " + fid);
            if (source.get("disposition").equals("DEFER")) {
                require(fid==1564 && "DEFER".equals(img.get("occurrence_action")), "Unexpected deferral " + fid);
                require(img.get("resolved_image_id").isBlank(), "Deferred occurrence has an image " + fid);
                deferred++;
            } else {
                require("CONVERT_TO_IMAGE".equals(source.get("disposition")), "Unsupported disposition (no implicit split): " + fid);
                conversions++;
                require("REMOVE_AS_IMAGE".equals(img.get("occurrence_action")), "Unexpected image action " + fid);
                require("YES".equals(v.get("v2_review_confirmed")) && !v.get("reviewed_at").isBlank() && !v.get("reviewed_by").isBlank(), "V2 confirmation absent " + fid);
                require("YES".equals(v.get("suffix_verified")) && !v.get("page_provenance").isBlank() && !v.get("text_allocation").isBlank(), "Unreviewed Page or text allocation " + fid);
                positiveLong(v.get("approved_page_id")); positiveLong(img.get("resolved_image_id"));
                require(shaHex(img.get("expected_image_checksum")) && !img.get("resolved_relative_path").isBlank(), "Missing catalogue evidence " + fid);
                // Older reviewed V2 entries omit these optional consent fields entirely.
                // Blank and NO both mean there is NO authorisation to clear a link or remove
                // a Marquee.  YES and every other value still fail closed; preservation rules
                // below independently require original links and Marquees to be retained.
                require(noDestructiveApproval(v.get("review_clear_confirmed"))
                    && noDestructiveApproval(v.get("review_remove_marquee_confirmed")),
                    "Destructive operation is outside reviewed scope " + fid);
                require(v.get("image_link_url_PRIVATE").length()<=4096,"IMAGE external link exceeds DB limit " + fid);
                require(img.get("image_text").length()<=4096,"Reviewed IMAGE caption exceeds DB limit " + fid);
                String link = v.get("link_handling");
                require(Set.of("PRESERVE","NOT_PRESENT").contains(link), "Unreviewed link handling " + fid);
                if (link.equals("PRESERVE")) {
                    links++;
                    require(!v.get("image_link_url_PRIVATE").isBlank() && sha(v.get("image_link_url_PRIVATE")).equals(v.get("source_link_url_sha256")), "Link hash mismatch " + fid);
                } else require(v.get("image_link_url_PRIVATE").isEmpty(), "Unexpected link URL " + fid);
                String marquee = v.get("marquee_handling");
                require(Set.of("PRESERVE", "NOT_APPLICABLE").contains(marquee), "Unreviewed Marquee " + fid);
                if (marquee.equals("PRESERVE")) {
                    marquees++;
                    require("COMPLETE".equals(v.get("source_marquee_status")) && shaHex(v.get("source_marquee_geometry_sha256")), "Unfrozen Marquee geometry " + fid);
                    positiveLong(v.get("source_marquee_id")); positiveLong(v.get("source_marquee_page_id"));
                } else require("ABSENT".equals(v.get("source_marquee_status")), "Marquee source status not ABSENT " + fid);
            }
            result.add(new Item(fid,source,img,v));
        }
        require(imap.size()==seen.size() && vmap.size()==seen.size(), "Unaccounted review occurrence");
        require(conversions==71 && deferred==1 && links==30 && marquees==22, "Approved scope changed (71/1/30/22 expected)");
        result.sort(Comparator.comparingLong(Item::fragmentId));
        return new ReviewedInputs(result,hashes);
    }
    static boolean noDestructiveApproval(String value) {
        return "".equals(value) || "NO".equals(value);
    }
    private static String key(Map<String,String> row) {return row.get("fragment_id") + ":" + row.get("embedded_image_ordinal");}
    private static long positiveLong(String s) {long v=Long.parseLong(s); require(v>0,"Expected positive ID"); return v;}
    private static boolean shaHex(String s) {return s!=null && s.matches("[0-9a-f]{64}");}
}
