package com.rsmaxwell.diaries.responder.handlers;

import static org.junit.jupiter.api.Assertions.*;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.eclipse.paho.mqttv5.client.*;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.packet.UserProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.config.Config;
import com.rsmaxwell.diaries.responder.dto.*;
import com.rsmaxwell.diaries.responder.model.*;
import com.rsmaxwell.diaries.responder.repository.*;
import com.rsmaxwell.diaries.responder.utilities.*;
import com.rsmaxwell.mqtt.rpc.exceptions.RpcStatusException;
import jakarta.persistence.*;

/** Handler-level contracts with strict in-memory seams; database races live in the integration suite. */
class FragmentLifecycleContractTest {
    final Map<Long, Fragment> rows = new HashMap<>();
    final Map<Long, Marquee> marquees = new HashMap<>();
    final Map<String, String> retained = new HashMap<>();
    final List<String> publications = new ArrayList<>();
    final Image shared = Image.builder().id(91L).relativePath("shared.png").mimeType("image/png")
            .originalFilename("shared.png").width(5).height(6).checksum("a".repeat(64)).build();
    final Page page = new Page();
    DiaryContext context;
    MqttAsyncClient publisher;
    boolean active;
    int commits, rollbacks, writes;
    long nextFragmentId = 3000L, nextMarqueeId = 4000L;

    @BeforeEach void setup() throws Exception {
        Diary diary = new Diary(); diary.setId(7L); page.setId(22L); page.setDiary(diary);
        EntityTransaction tx = proxy(EntityTransaction.class, (p, m, a) -> switch (m.getName()) {
            case "isActive" -> active;
            case "begin" -> { assertFalse(active); active = true; yield null; }
            case "commit" -> { assertTrue(active); active = false; commits++; yield null; }
            case "rollback" -> { assertTrue(active); active = false; rollbacks++; yield null; }
            default -> throw new AssertionError(m.getName());
        });
        EntityManager em = proxy(EntityManager.class, (p, m, a) -> switch (m.getName()) {
            case "getTransaction" -> tx;
            case "createNativeQuery" -> {
                assertTrue(active); assertTrue(((String) a[0]).contains("for update"));
                Long[] id = {null};
                yield proxy(TypedQuery.class, (q, method, args) -> switch (method.getName()) {
                    case "setParameter" -> { id[0] = (Long) args[1]; yield q; }
                    case "getResultList" -> rows.containsKey(id[0]) ? List.of(id[0]) : List.of();
                    default -> throw new AssertionError(method.getName());
                });
            }
            default -> throw new AssertionError(m.getName());
        });
        FragmentRepository fragments = proxy(FragmentRepository.class, (p, m, a) -> switch (m.getName()) {
            case "findById" -> Optional.ofNullable(rows.get(a[0])).map(this::dbDto);
            case "findAllByDate" -> rows.values().stream()
                    .filter(f -> Objects.equals(f.getYear(), a[0]))
                    .filter(f -> Objects.equals(f.getMonth(), a[1]))
                    .filter(f -> Objects.equals(f.getDay(), a[2]))
                    .sorted(Comparator.comparing(Fragment::getSequence).thenComparing(Fragment::getId))
                    .map(this::dbDto).toList();
            case "save" -> {
                assertTrue(active);
                Fragment f = (Fragment) a[0];
                if (f.getId() == null || f.getId() == 0L) f.setId(nextFragmentId++);
                rows.put(f.getId(), f); writes++; yield f.getId();
            }
            case "update" -> { assertTrue(active); Fragment f = (Fragment) a[0]; rows.put(f.getId(), f); writes++; yield 1; }
            case "findStaleLocks" -> {
                assertTrue(active);
                long cutoff = ((java.time.Instant) a[0]).toEpochMilli();
                yield rows.values().stream()
                        .filter(f -> f.getLock() != null && f.getLock().isLocked() && f.getLock().lockTimeStamp() != null
                                && f.getLock().lockTimeStamp() < cutoff)
                        .sorted(Comparator.comparing(Fragment::getId)).map(this::dbDto).toList();
            }
            case "updateSequence" -> {
                assertTrue(active);
                Fragment f = rows.get((Long) a[0]);
                long expectedVersion = (Long) a[1];
                if (f == null || f.getVersion() != expectedVersion) yield 0;
                f.setSequence((BigDecimal) a[2]);
                f.incrementVersion();
                writes++;
                yield 1;
            }
            default -> throw new AssertionError(m.getName());
        });
        MarqueeRepository marqueeRepository = proxy(MarqueeRepository.class, (p, m, a) -> switch (m.getName()) {
            case "findByFragment" -> Optional.ofNullable(marquees.get(((Fragment) a[0]).getId())).map(mq -> MarqueeDBDTO.builder().id(mq.getId()).build());
            case "save" -> {
                assertTrue(active);
                Marquee mq = (Marquee) a[0];
                if (mq.getId() == null || mq.getId() == 0L) mq.setId(nextMarqueeId++);
                marquees.put(mq.getFragment().getId(), mq); writes++; yield mq.getId();
            }
            case "delete" -> { assertTrue(active); writes++; yield marquees.remove(((Marquee) a[0]).getFragment().getId()) == null ? 0 : 1; }
            case "update" -> { assertTrue(active); Marquee mq = (Marquee) a[0]; marquees.put(mq.getFragment().getId(), mq); writes++; yield 1; }
            default -> throw new AssertionError("Unexpected Marquee operation: " + m.getName());
        });
        context = new DiaryContext() {
            @Override public Fragment inflateFragment(Long id) { return copy(rows.get(id)); }
            @Override public Fragment inflateFragment(FragmentDBDTO dto) { return copy(rows.get(dto.getId())); }
            @Override public Page inflatePage(Long id) { assertEquals(page.getId(), id); return page; }
            @Override public Marquee inflateMarquee(Long id) {
                Marquee original = marquees.values().stream().filter(m -> m.getId().equals(id)).findFirst().orElseThrow();
                return marqueeCopy(original, copy(rows.get(original.getFragment().getId())));
            }
            @Override public ResolvedFragmentState resolveFragmentState(Fragment f) {
                Marquee original = marquees.get(f.getId());
                return new ResolvedFragmentState(f, original == null ? null : marqueeCopy(original, f));
            }
            @Override public Integer deleteFragment(Fragment f) { assertTrue(active); writes++; return rows.remove(f.getId()) == null ? 0 : 1; }
            @Override public Image lockImageForFragmentWrite(Long id) {
                assertTrue(active);
                if (id == null) return null;
                if (!shared.getId().equals(id)) throw new IllegalArgumentException("Image not found");
                return shared;
            }
        };
        context.setConfig(new Config()); context.setEntityManager(em);
        context.setFragmentRepository(fragments); context.setMarqueeRepository(marqueeRepository);
        context.setImageRepository(proxy(ImageRepository.class, (p, m, a) -> { throw new AssertionError("Fragment lifecycle must not write/delete Image: " + m.getName()); }));
        context.setSecret(Base64.getEncoder().encodeToString("01234567890123456789012345678901".getBytes(StandardCharsets.UTF_8)));
        publisher = new MqttAsyncClient("tcp://localhost:1883", "fragment-contract", new MemoryPersistence()) {
            @Override public IMqttToken publish(String topic, byte[] bytes, int qos, boolean retain) {
                assertFalse(active); assertTrue(commits > 0); assertEquals(1, qos); assertTrue(retain);
                publications.add(topic);
                if (bytes.length == 0) retained.remove(topic); else retained.put(topic, new String(bytes, StandardCharsets.UTF_8));
                return null;
            }
        };
        context.setPublisherClient(publisher);
        retained.put("diaries/images/91", new ImagePublishDTO(shared).toJson());
    }
    @AfterEach void close() throws Exception { publisher.close(); }
    Fragment copy(Fragment f) {
        Fragment result = new Fragment(new FragmentPublishDTO(f, null)); result.setPage(page);
        if (f.getImage() != null) result.setImage(f.getImage()); return result;
    }
    Marquee marqueeCopy(Marquee original, Fragment fragment) {
        return Marquee.builder().id(original.getId()).version(original.getVersion())
                .fragment(fragment).x(original.getX()).y(original.getY())
                .width(original.getWidth()).height(original.getHeight()).build();
    }
    FragmentDBDTO dbDto(Fragment f) {
        return FragmentDBDTO.builder().id(f.getId()).version(f.getVersion()).pageId(f.getPageId())
                .imageId(f.getImageId()).imageLinkUrl(f.getImageLinkUrl()).lock(f.getLock()).year(f.getYear()).month(f.getMonth()).day(f.getDay()).sequence(f.getSequence()).text(f.getText()).build();
    }
    // 0093-CHG: one fragment kind; IMAGE / TEXT now only mean "with or without the shared Image".
    static final boolean IMAGE = true, TEXT = false;
    Fragment seed(long id, boolean image, boolean marquee) throws Exception {
        return seed(id, image, marquee, BigDecimal.ONE);
    }
    Fragment seed(long id, boolean image, boolean marquee, BigDecimal sequence) throws Exception {
        Fragment f = Fragment.builder().id(id).version(0L).page(page).placement(FragmentPlacement.DATED).image(image ? shared : null)
                .year(1830).month(3).day(8).sequence(sequence).text("Entry").build();
        rows.put(id, f);
        if (marquee) marquees.put(id, Marquee.builder().id(id + 100).fragment(f).x(0d).y(0d).width(40d).height(40d).build());
        FragmentPublishDTO dto = new FragmentPublishDTO(f, marquees.get(id));
        retained.put("diaries/fragments/" + id, dto.toJson()); retained.put("diaries/dates/1830/3/8/" + id, dto.toJson());
        return f;
    }
    List<UserProperty> auth(long user, String session) {
        return List.of(new UserProperty("accessToken", Authorization.getTokenWithClaims(context.getSecret(), "access", 5,
                java.time.temporal.ChronoUnit.MINUTES, Map.of("role", "EDITOR", "status", "ACTIVE", "userId", user,
                        "sessionId", session, "username", "editor", "knownAs", "Editor"))));
    }
    @Test void sameLockOwnershipConflictAndUnlockContractWithAndWithoutImage() throws Exception {
        for (boolean image : new boolean[] {IMAGE, TEXT}) {
            long id = image ? 123L : 124L; seed(id, image, !image);
            var response = new LockFragment().handleRequest(context, Map.of("id", id), auth(42L, "mine"));
            assertEquals(200, response.status().code()); assertEquals(id, response.payload());
            assertTrue(rows.get(id).getLock().isLockedBy(42L, "mine"));
            var json = new ObjectMapper().readTree(retained.get("diaries/fragments/" + id));
            assertFalse(json.has("type")); assertFalse(json.get("lock").isNull());
            int published = publications.size();
            for (var other : List.of(auth(43L, "other"), auth(42L, "other-session"))) {
                assertEquals(409, assertThrows(RpcStatusException.class, () -> new LockFragment().handleRequest(context, Map.of("id", id), other)).getStatus().code());
                assertEquals(409, assertThrows(RpcStatusException.class, () -> new UnlockFragment().handleRequest(context, Map.of("id", id), other)).getStatus().code());
                assertTrue(rows.get(id).getLock().isLockedBy(42L, "mine"));
            }
            assertEquals(published, publications.size());
            assertEquals(id, new UnlockFragment().handleRequest(context, Map.of("id", id), auth(42L, "mine")).payload());
            assertNull(rows.get(id).getLock()); assertEquals(22L, rows.get(id).getPageId());
            assertEquals(image ? 91L : null, rows.get(id).getImageId());
            assertTrue(new ObjectMapper().readTree(retained.get("diaries/fragments/" + id)).get("lock").isNull());
        }
        assertTrue(publications.stream().allMatch(t -> t.startsWith("diaries/fragments/") || t.startsWith("diaries/dates/")));
    }
    // 0069-FEAT: fragment-lock expiry and refresh
    @Test void expiryReleasesOnlyLocksOlderThanTheTimeoutAndPublishesAfterCommit() throws Exception {
        java.time.Instant now = java.time.Instant.parse("2026-12-16T12:00:00Z");
        seed(201L, TEXT, false); seed(202L, TEXT, false); seed(203L, IMAGE, false);
        rows.get(201L).setLock(LockInfo.locked(42L, "editor", "Editor", "walked-away", now.minusSeconds(901)));
        rows.get(202L).setLock(LockInfo.locked(42L, "editor", "Editor", "typing", now.minusSeconds(899)));
        assertEquals(1, FragmentLockExpiry.releaseExpired(context, now));
        assertNull(rows.get(201L).getLock());
        assertTrue(rows.get(202L).getLock().isLockedBy(42L, "typing"));
        assertNull(rows.get(203L).getLock());
        assertEquals(1, commits); assertEquals(0, rollbacks); assertFalse(active);
        assertTrue(publications.contains("diaries/fragments/201"));
        assertTrue(publications.stream().allMatch(t -> t.endsWith("/201")), publications.toString());
        assertTrue(new ObjectMapper().readTree(retained.get("diaries/fragments/201")).get("lock").isNull());
        publications.clear();
        assertEquals(0, FragmentLockExpiry.releaseExpired(context, now));
        assertTrue(publications.isEmpty());
    }
    @Test void ownerRelockRefreshesTheLockAndOthersTakeOverOnlyAfterExpiry() throws Exception {
        seed(211L, TEXT, false);
        java.time.Instant earlier = java.time.Instant.now().minusSeconds(600);
        rows.get(211L).setLock(LockInfo.locked(42L, "editor", "Editor", "mine", earlier));
        assertEquals(409, assertThrows(RpcStatusException.class, () ->
                new LockFragment().handleRequest(context, Map.of("id", 211L), auth(43L, "other"))).getStatus().code());
        assertEquals(200, new LockFragment().handleRequest(context, Map.of("id", 211L), auth(42L, "mine")).status().code());
        assertTrue(rows.get(211L).getLock().isLockedBy(42L, "mine"));
        assertTrue(rows.get(211L).getLock().lockTimeStamp() > earlier.toEpochMilli());
        rows.get(211L).setLock(LockInfo.locked(42L, "editor", "Editor", "mine", java.time.Instant.now().minusSeconds(901)));
        assertEquals(200, new LockFragment().handleRequest(context, Map.of("id", 211L), auth(43L, "other")).status().code());
        assertTrue(rows.get(211L).getLock().isLockedBy(43L, "other"));
    }
    /** 0087-DEF: a bad id is a 400 naming the argument, not a 500, and changes nothing. */
    @Test void lockWithANullOrWrongTypeIdIsABadRequestWithoutSideEffects() throws Exception {
        seed(231L, TEXT, false); int published = publications.size();
        Map<String, Object> nullId = new HashMap<>(); nullId.put("id", null);
        RpcStatusException nullError = assertThrows(RpcStatusException.class,
                () -> new LockFragment().handleRequest(context, nullId, auth(42L, "mine")));
        assertEquals(400, nullError.getStatus().code()); assertEquals("argumentNull", nullError.getReason()); assertEquals(List.of("id"), nullError.getInserts());
        RpcStatusException typeError = assertThrows(RpcStatusException.class,
                () -> new LockFragment().handleRequest(context, Map.of("id", "abc"), auth(42L, "mine")));
        assertEquals(400, typeError.getStatus().code());
        assertEquals("argumentWrongType", typeError.getReason());
        assertEquals(List.of("id", "number", "string"), typeError.getInserts());
        assertNull(rows.get(231L).getLock()); assertEquals(published, publications.size());
    }
    @Test void saveAfterExpiryNeedsTheLockAgainAndStillChecksTheVersion() throws Exception {
        seed(221L, TEXT, false);
        rows.get(221L).setLock(LockInfo.locked(42L, "editor", "Editor", "mine", java.time.Instant.now().minusSeconds(901)));
        assertEquals(1, FragmentLockExpiry.releaseExpired(context, java.time.Instant.now()));
        var args = Map.<String,Object>of("id",221L,"version",0L,"year",1830,"month",3,"day",8,"sequence",1,"text","Draft");
        assertEquals(400, assertThrows(RpcStatusException.class, () ->
                new UpdateFragment().handleRequest(context, args, auth(42L, "mine"))).getStatus().code());
        // Another session edits and saves meanwhile: version 0 -> 1.
        assertEquals(200, new LockFragment().handleRequest(context, Map.of("id", 221L), auth(43L, "other")).status().code());
        assertEquals(200, new UpdateFragment().handleRequest(context,
                Map.<String,Object>of("id",221L,"version",0L,"year",1830,"month",3,"day",8,"sequence",1,"text","Theirs"),
                auth(43L, "other")).status().code());
        // The first session re-takes the lock, but its draft is based on version 0: refused, nothing written.
        assertEquals(200, new LockFragment().handleRequest(context, Map.of("id", 221L), auth(42L, "mine")).status().code());
        int before = writes;
        assertEquals(400, assertThrows(RpcStatusException.class, () ->
                new UpdateFragment().handleRequest(context, args, auth(42L, "mine"))).getStatus().code());
        assertEquals(before, writes); assertEquals("Theirs", rows.get(221L).getText());
    }
    @Test void deletingOneSharedReferenceLeavesOtherFragmentAndImageUntouched() throws Exception {
        seed(123L, IMAGE, false); seed(124L, IMAGE, false);
        String imageBefore = retained.get("diaries/images/91"), otherBefore = retained.get("diaries/fragments/124");
        String metadataBefore = new ImagePublishDTO(shared).toJson();
        var response = new DeleteFragment().handleRequest(context, Map.of("id", 123L), auth(42L, "mine"));
        assertEquals(200, response.status().code()); assertEquals(123L, response.payload());
        assertFalse(rows.containsKey(123L)); assertEquals(91L, rows.get(124L).getImageId());
        assertEquals(otherBefore, retained.get("diaries/fragments/124"));
        assertEquals(imageBefore, retained.get("diaries/images/91")); assertEquals(metadataBefore, new ImagePublishDTO(shared).toJson());
        assertEquals(Set.of("diaries/fragments/123", "diaries/dates/1830/3/8/123"), new HashSet<>(publications));
        assertFalse(retained.containsKey("diaries/fragments/123")); assertFalse(retained.containsKey("diaries/dates/1830/3/8/123"));
    }
    @Test void deletingMiddleImageFragmentNormalisesAndPublishesSurvivingChronology() throws Exception {
        seed(4L, TEXT, true, new BigDecimal("1.0000"));
        seed(5L, TEXT, true, new BigDecimal("2.0000"));
        seed(2332L, IMAGE, false, new BigDecimal("3.0000"));
        seed(1L, TEXT, true, new BigDecimal("4.0000"));
        seed(2L, TEXT, true, new BigDecimal("5.0000"));
        seed(3L, TEXT, true, new BigDecimal("6.0000"));

        String imageBefore = retained.get("diaries/images/91");
        var response = new DeleteFragment().handleRequest(context, Map.of("id", 2332L), auth(42L, "mine"));

        assertEquals(200, response.status().code());
        assertEquals(2332L, response.payload());
        assertFalse(rows.containsKey(2332L));
        assertEquals(new BigDecimal("1.0000"), rows.get(4L).getSequence());
        assertEquals(new BigDecimal("2.0000"), rows.get(5L).getSequence());
        assertEquals(new BigDecimal("3.0000"), rows.get(1L).getSequence());
        assertEquals(new BigDecimal("4.0000"), rows.get(2L).getSequence());
        assertEquals(new BigDecimal("5.0000"), rows.get(3L).getSequence());
        assertEquals(0L, rows.get(4L).getVersion());
        assertEquals(0L, rows.get(5L).getVersion());
        assertEquals(1L, rows.get(1L).getVersion());
        assertEquals(1L, rows.get(2L).getVersion());
        assertEquals(1L, rows.get(3L).getVersion());

        assertFalse(retained.containsKey("diaries/fragments/2332"));
        assertFalse(retained.containsKey("diaries/dates/1830/3/8/2332"));
        assertEquals(imageBefore, retained.get("diaries/images/91"));

        ObjectMapper mapper = new ObjectMapper();
        for (long id : List.of(1L, 2L, 3L)) {
            var canonical = mapper.readTree(retained.get("diaries/fragments/" + id));
            var byDate = mapper.readTree(retained.get("diaries/dates/1830/3/8/" + id));
            assertEquals(id + 2, canonical.get("sequence").decimalValue().longValue());
            assertEquals(1L, canonical.get("version").longValue());
            assertEquals(canonical, byDate);
        }

        assertEquals(Set.of(
                "diaries/fragments/2332", "diaries/dates/1830/3/8/2332",
                "diaries/fragments/1", "diaries/dates/1830/3/8/1",
                "diaries/fragments/2", "diaries/dates/1830/3/8/2",
                "diaries/fragments/3", "diaries/dates/1830/3/8/3"),
                new HashSet<>(publications));
        assertFalse(active);
        assertEquals(1, commits);
        assertEquals(0, rollbacks);
    }
    @Test void addingMiddleImageFragmentNormalisesAndPublishesSurvivingChronology() throws Exception {
        seed(4L, TEXT, true, new BigDecimal("1.0000"));
        seed(5L, TEXT, true, new BigDecimal("2.0000"));
        seed(1L, TEXT, true, new BigDecimal("3.0000"));
        seed(2L, TEXT, true, new BigDecimal("4.0000"));
        seed(3L, TEXT, true, new BigDecimal("5.0000"));

        var args = new HashMap<String,Object>(Map.of(
                "pageId", 22L, "year", 1830, "month", 3, "day", 8,
                "sequence", new BigDecimal("2.5000"), "text", "Image insertion", "imageId", 91L));
        var response = new AddFragment().handleRequest(context, args, auth(42L, "mine"));
        assertEquals(200, response.status().code());
        var created = (FragmentPublishDTO) response.payload();
        long createdId = created.getId();

        assertNull(marquees.get(createdId));
        assertEquals(FragmentPlacement.DATED, rows.get(createdId).getPlacement());
        assertEquals(91L, rows.get(createdId).getImageId());
        assertEquals(new BigDecimal("3.0000"), rows.get(createdId).getSequence());
        assertEquals(new BigDecimal("4.0000"), rows.get(1L).getSequence());
        assertEquals(new BigDecimal("5.0000"), rows.get(2L).getSequence());
        assertEquals(new BigDecimal("6.0000"), rows.get(3L).getSequence());
        assertEquals(1L, rows.get(createdId).getVersion());
        assertEquals(1L, rows.get(1L).getVersion());
        assertEquals(1L, rows.get(2L).getVersion());
        assertEquals(1L, rows.get(3L).getVersion());
        assertEquals(0L, rows.get(4L).getVersion());
        assertEquals(0L, rows.get(5L).getVersion());

        ObjectMapper mapper = new ObjectMapper();
        for (long id : List.of(createdId, 1L, 2L, 3L)) {
            var canonical = mapper.readTree(retained.get("diaries/fragments/" + id));
            var byDate = mapper.readTree(retained.get("diaries/dates/1830/3/8/" + id));
            assertEquals(canonical, byDate);
        }
        assertEquals(retained.get("diaries/images/91"), new ImagePublishDTO(shared).toJson());
        assertEquals(Set.of(
                "diaries/fragments/" + createdId, "diaries/dates/1830/3/8/" + createdId,
                "diaries/fragments/1", "diaries/dates/1830/3/8/1",
                "diaries/fragments/2", "diaries/dates/1830/3/8/2",
                "diaries/fragments/3", "diaries/dates/1830/3/8/3"),
                new HashSet<>(publications));
        assertFalse(active);
        assertEquals(1, commits);
        assertEquals(0, rollbacks);
    }

    @Test void addingMiddleMarqueeFragmentNormalisesAndPublishesSurvivingChronology() throws Exception {
        seed(4L, TEXT, true, new BigDecimal("1.0000"));
        seed(5L, IMAGE, false, new BigDecimal("2.0000"));
        seed(1L, TEXT, true, new BigDecimal("3.0000"));
        seed(2L, IMAGE, false, new BigDecimal("4.0000"));
        seed(3L, TEXT, true, new BigDecimal("5.0000"));

        var args = new HashMap<String,Object>(Map.of(
                "pageId", 22L, "year", 1830, "month", 3, "day", 8,
                "sequence", new BigDecimal("2.5000"), "text", "Marquee insertion",
                "x", 10d, "y", 20d, "width", 40d, "height", 50d));
        var response = new AddFragment().handleRequest(context, args, auth(42L, "mine"));
        assertEquals(200, response.status().code());
        var created = (FragmentPublishDTO) response.payload();
        long createdId = created.getId();
        long marqueeId = created.getMarqueeId();

        assertNull(rows.get(createdId).getImageId());
        assertEquals(new BigDecimal("3.0000"), rows.get(createdId).getSequence());
        assertEquals(new BigDecimal("4.0000"), rows.get(1L).getSequence());
        assertEquals(new BigDecimal("5.0000"), rows.get(2L).getSequence());
        assertEquals(new BigDecimal("6.0000"), rows.get(3L).getSequence());
        assertEquals(createdId, marquees.get(createdId).getFragment().getId());
        assertEquals(marqueeId, marquees.get(createdId).getId());

        ObjectMapper mapper = new ObjectMapper();
        for (long id : List.of(createdId, 1L, 2L, 3L)) {
            var canonical = mapper.readTree(retained.get("diaries/fragments/" + id));
            var byDate = mapper.readTree(retained.get("diaries/dates/1830/3/8/" + id));
            assertEquals(canonical, byDate);
        }
        assertEquals(Set.of(
                "diaries/fragments/" + createdId, "diaries/dates/1830/3/8/" + createdId,
                "diaries/fragments/1", "diaries/dates/1830/3/8/1",
                "diaries/fragments/2", "diaries/dates/1830/3/8/2",
                "diaries/fragments/3", "diaries/dates/1830/3/8/3",
                "diaries/marquees/" + marqueeId, "diaries/diaries/7/22/" + marqueeId),
                new HashSet<>(publications));
        assertFalse(active);
        assertEquals(1, commits);
        assertEquals(0, rollbacks);
    }

    @Test void updateRejectsOwnershipChangesAndMissingImagesBeforeAnyWriteOrPublication() throws Exception {
        for (boolean image : new boolean[] {IMAGE, TEXT}) {
            Fragment row = seed(123L, image, false); row.setLock(LockInfo.lockedNow(42L, "editor", "Editor", "mine"));
            for (var change : List.of(Map.<String,Object>of("pageId", 23L), Map.<String,Object>of("imageId", 999L))) {
                var args = new HashMap<String,Object>(Map.of("id",123L,"version",0L,"year",1830,"month",3,"day",8,"sequence",1,"text","Edited"));
                args.putAll(change);
                int before = writes;
                assertEquals(400, assertThrows(RpcStatusException.class, () -> new UpdateFragment().handleRequest(context, args, auth(42L,"mine"))).getStatus().code());
                assertEquals(before, writes); assertSame(row, rows.get(123L)); assertTrue(publications.isEmpty()); assertFalse(active);
            }
        }
    }
    @Test void imageWithExistingMarqueeSupportsOrdinaryEditAndDependentDeletion() throws Exception {
        Fragment row = seed(123L, IMAGE, true);
        row.setImageLinkUrl("https://example.invalid/map?z=1#point");
        row.setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
        var args = Map.<String,Object>of("id",123L,"version",0L,"year",1830,"month",3,"day",8,
                "sequence",1,"text","Edited");
        var changed = new UpdateFragment().handleRequest(context,args,auth(42L,"mine"));
        assertEquals(200, changed.status().code());
                assertEquals(91L, rows.get(123L).getImageId());
        assertEquals("https://example.invalid/map?z=1#point",rows.get(123L).getImageLinkUrl());
        assertEquals(223L, marquees.get(123L).getId());
        assertTrue(retained.get("diaries/fragments/123").contains("https://example.invalid/map?z=1#point"));
        var deleted = new DeleteFragment().handleRequest(context,Map.of("id",123L),auth(42L,"mine"));
        assertEquals(200, deleted.status().code());
        assertFalse(rows.containsKey(123L));
        assertFalse(marquees.containsKey(123L));
        assertFalse(retained.containsKey("diaries/fragments/123"));
        assertEquals(2,commits); assertEquals(0,rollbacks);
    }
    @Test void clearingTheImageAlsoClearsTheLink() throws Exception {
        Fragment row = seed(123L, IMAGE, false);
        row.setImageLinkUrl("https://example.invalid/map");
        row.setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
        var args = new HashMap<String,Object>(Map.of("id",123L,"version",0L,"year",1830,"month",3,"day",8,
                "sequence",1,"text","Entry"));
        args.put("imageId", null);
        assertEquals(200, new UpdateFragment().handleRequest(context,args,auth(42L,"mine")).status().code());
        assertNull(rows.get(123L).getImageId());
        assertNull(rows.get(123L).getImageLinkUrl());
        assertTrue(new ObjectMapper().readTree(retained.get("diaries/fragments/123")).get("imageLinkUrl").isNull());
    }
    @Test void aLinkWithoutAnImageIsRefused() throws Exception {
        for (boolean clearImageInSameRequest : new boolean[] {false, true}) {
            Fragment row = seed(123L, clearImageInSameRequest ? IMAGE : TEXT, false);
            row.setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
            var args = new HashMap<String,Object>(Map.of("id",123L,"version",0L,"year",1830,"month",3,"day",8,
                    "sequence",1,"text","Entry","imageLinkUrl","https://example.invalid/map"));
            if (clearImageInSameRequest) args.put("imageId", null);
            int before = writes;
            RpcStatusException refused = assertThrows(RpcStatusException.class, () ->
                    new UpdateFragment().handleRequest(context,args,auth(42L,"mine")));
            assertEquals(400, refused.getStatus().code());
            assertEquals("imageLinkRequiresImage", refused.getReason());
            assertEquals(before, writes);
            assertNull(rows.get(123L).getImageLinkUrl());
        }
    }
    @Test void imageMarqueeRejectsStaleFragmentVersionWithoutSideEffects() throws Exception {
        for (Long reference : new Long[] {null, 91L}) {
            Fragment row = seed(123L, IMAGE, false);
            if (reference == null) row.setImage(null);
            row.setLock(LockInfo.lockedNow(42L, "editor", "Editor", "mine"));
            var args = Map.<String,Object>of("pageId",22L,"fragmentId",123L,
                    "fragmentVersion",999L,"x",0d,"y",0d,"width",40d,"height",40d);
            assertEquals(409, assertThrows(RpcStatusException.class, () ->
                    new AddMarquee().handleRequest(context,args,auth(42L,"mine"))).getStatus().code());
            assertEquals(0,writes); assertTrue(publications.isEmpty());
            assertTrue(marquees.isEmpty());
            assertTrue(row.getLock().isLockedBy(42L,"mine"));
            assertEquals(reference,row.getImageId());         }
    }
    @Test void imageMarqueeAttachEditRemoveKeepsImageAndLinkIndependent() throws Exception {
        Fragment row = seed(123L, IMAGE, false);
        row.setImageLinkUrl("https://example.invalid/maps?a=2#location");
        row.setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
        var added = new AddMarquee().handleRequest(context,Map.of("pageId",22L,"fragmentId",123L,
                "fragmentVersion",0L,"x",10d,"y",11d,"width",40d,"height",50d),auth(42L,"mine"));
        assertEquals(200,added.status().code());
        Marquee mq = marquees.get(123L);
        assertNotNull(mq);         assertEquals(91L,rows.get(123L).getImageId());
        assertEquals("https://example.invalid/maps?a=2#location",rows.get(123L).getImageLinkUrl());
        assertEquals(1L,rows.get(123L).getVersion());
        assertNull(rows.get(123L).getLock());
        assertEquals(mq.getId(),new ObjectMapper().readTree(retained.get("diaries/fragments/123")).get("marqueeId").longValue());
        rows.get(123L).setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
        var updated = new UpdateMarquee().handleRequest(context,Map.of("id",mq.getId(),"version",0L,
                "pageId",22L,"fragmentId",123L,"x",12d,"y",13d,"width",42d,"height",52d),auth(42L,"mine"));
        assertEquals(200,updated.status().code());
        assertEquals(12d,marquees.get(123L).getX());
        assertEquals(1L,marquees.get(123L).getVersion());
        rows.get(123L).setLock(LockInfo.lockedNow(42L,"editor","Editor","mine"));
        var deleted = new DeleteMarquee().handleRequest(context,
                Map.of("id",mq.getId(),"version",1L),auth(42L,"mine"));
        assertEquals(200,deleted.status().code());
        assertFalse(marquees.containsKey(123L));
        assertTrue(new ObjectMapper().readTree(retained.get("diaries/fragments/123")).get("marqueeId").isNull());
                assertEquals(91L,rows.get(123L).getImageId());
        assertEquals("https://example.invalid/maps?a=2#location",rows.get(123L).getImageLinkUrl());
        assertEquals(3,commits); assertEquals(0,rollbacks);
    }

    @SuppressWarnings("unchecked") static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }
}
