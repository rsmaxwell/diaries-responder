package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.responder.utilities.ImagePathPolicy;

/** Narrow JDBC adapter. Never creates schema, mutates media or connects to MQTT. */
public final class MigrationStore {
    public record Source(long id, long version, String type, Long pageId, Long imageId,
            int year, int month, int day, BigDecimal sequence, String html, String imageLink,
            boolean locked, Long marqueeId, Long marqueePageId, Long marqueeVersion,
            Double marqueeX, Double marqueeY, Double marqueeWidth, Double marqueeHeight) {
        public String date() { return String.format("%04d-%02d-%02d",year,month,day); }
    }
    public record Catalogue(long id, String relativePath, String checksum) { }
    private final Connection connection;
    private final ImagePathPolicy paths;
    private final boolean legacyMarqueePageColumn;

    public MigrationStore(Connection connection, Path filesRoot) throws Exception {
        this.connection = connection;
        this.paths = new ImagePathPolicy(filesRoot);
        try (var columns = connection.getMetaData().getColumns(null, "public", "marquee", "page_id")) {
            this.legacyMarqueePageColumn = columns.next();
        }
    }
    public String filesRoot() {return paths.root().toString();}
    public String databaseIdentity() throws Exception {
        try(var stmt=connection.createStatement(); var rows=stmt.executeQuery(
                "select current_database() || ':' || (select oid::text from pg_database where datname=current_database()) || ':' || coalesce(inet_server_addr()::text,'local') || ':' || coalesce(inet_server_port()::text,'local') || ':' || current_setting('server_version')")) {
            if(!rows.next())throw new IllegalStateException("No database identity");
            return rows.getString(1);
        }
    }
    static Long nullableLong(ResultSet rs,String field) throws Exception {
        long value=rs.getLong(field); return rs.wasNull()?null:value;
    }
    static Double nullableDouble(ResultSet rs,String field) throws Exception {
        double value=rs.getDouble(field); return rs.wasNull()?null:value;
    }
    public Source source(long id,boolean lockRow) throws Exception {
        String sql="""
                select f.id, f.version, f.type, f.page_id, f.image_id,
                       f.year,f.month,f.day,f.sequence,f.text,f.image_link_url,
                       f.lock_user_id,f.lock_session_id,
                       m.id as marquee_id, %s as marquee_page_id,m.version as marquee_version,
                       m.x as marquee_x,m.y as marquee_y,m.width as marquee_width,m.height as marquee_height
                from public.fragment f left join public.marquee m on m.fragment_id=f.id
                where f.id=?
                """.formatted(legacyMarqueePageColumn ? "m.page_id" : "CASE WHEN m.id IS NOT NULL THEN f.page_id END")
                + (lockRow ? " for update of f" : "");
        try(var stmt=connection.prepareStatement(sql)) {
            stmt.setLong(1,id);
            try(var rs=stmt.executeQuery()) {
                if(!rs.next())throw new IllegalStateException("Missing reviewed fragment " + id);
                Source f=new Source(rs.getLong("id"),rs.getLong("version"),rs.getString("type"),nullableLong(rs,"page_id"),nullableLong(rs,"image_id"),
                    rs.getInt("year"),rs.getInt("month"),rs.getInt("day"),rs.getBigDecimal("sequence"),rs.getString("text"),rs.getString("image_link_url"),
                    nullableLong(rs,"lock_user_id")!=null || rs.getString("lock_session_id")!=null,
                    nullableLong(rs,"marquee_id"),nullableLong(rs,"marquee_page_id"),nullableLong(rs,"marquee_version"),
                    nullableDouble(rs,"marquee_x"),nullableDouble(rs,"marquee_y"),nullableDouble(rs,"marquee_width"),nullableDouble(rs,"marquee_height"));
                if(rs.next())throw new IllegalStateException("Multiple Marquees for Fragment "+id);
                return f;
            }
        }
    }
    public Catalogue catalogue(long id) throws Exception {
        try(var stmt=connection.prepareStatement("select id,relative_path,checksum from public.image where id=?")) {
            stmt.setLong(1,id);
            try(var rs=stmt.executeQuery()) {
                if(!rs.next())throw new IllegalStateException("Missing Image ID "+id);
                Catalogue c = new Catalogue(rs.getLong(1),rs.getString(2),rs.getString(3));
                if(rs.next())throw new IllegalStateException("Duplicate catalogue image "+id);
                return c;
            }
        }
    }
    public void checkCatalogue(ReviewedInputs.Item item) throws Exception {
        Catalogue c=catalogue(item.imageId());
        ReviewedInputs.require(c.relativePath().equals(item.image().get("resolved_relative_path")),"Image path changed: "+c.id());
        ReviewedInputs.require(c.checksum().equals(item.image().get("expected_image_checksum")),"Image database checksum changed: "+c.id());
        Path file=paths.resolve(c.relativePath());
        ReviewedInputs.require(Files.isRegularFile(file),"Missing reviewed image file: "+c.id());
        ReviewedInputs.require(ReviewedInputs.sha(file).equals(c.checksum()),"Image file checksum differs: "+c.id());
    }
    public void checkSource(ReviewedInputs.Item item,Source f) throws Exception {
        var m=item.source();var v=item.v2();
        ReviewedInputs.require(f.id()==item.fragmentId() && f.version()==Long.parseLong(m.get("expected_fragment_version")),"Fragment version drift: "+item.fragmentId());
        ReviewedInputs.require(Objects.equals(f.pageId(),numberOrNull(m.get("page_id"))),"Original page association drift: "+item.fragmentId());
        ReviewedInputs.require(Objects.equals(f.type(),emptyToNull(m.get("fragment_type_before"))),"Fragment type drift: "+item.fragmentId());
        ReviewedInputs.require(f.imageId()==null,"Legacy fragment already has catalogue Image: "+item.fragmentId());
        ReviewedInputs.require(f.year()==Integer.parseInt(m.get("year")) && f.month()==Integer.parseInt(m.get("month")) && f.day()==Integer.parseInt(m.get("day")),"Chronology date drift: "+item.fragmentId());
        ReviewedInputs.require(f.sequence().compareTo(new BigDecimal(m.get("sequence")))==0,"Chronology sequence drift: "+item.fragmentId());
        ReviewedInputs.require(!f.locked(),"Fragment currently locked: "+item.fragmentId());
        ReviewedInputs.require(ReviewedInputs.sha(f.html()).equals(m.get("original_html_sha256")),"Original HTML changed: "+item.fragmentId());
        ReviewedInputs.require(f.imageLink()==null || f.imageLink().isBlank(),"Unexpected existing IMAGE link: "+item.fragmentId());
        checkMarqueeSafety(item, f);
        if (item.convert()) {
            // The reviewed signature is retained as historical evidence, but is
            // not an apply gate: the owner may have improved Marquee placement.
            if ("PRESERVE".equals(v.get("marquee_handling"))
                    && !marqueeHash(f).equals(v.get("source_marquee_geometry_sha256"))) {
                System.out.println("INFO: accepted current Marquee geometry/version for Fragment "
                        + item.fragmentId() + " (differs from frozen review; identity and Page verified)");
            }
            HtmlSourceReview.validate(item,f.html());
            ReviewedInputs.require(item.newText().length()<=4096,"IMAGE caption exceeds fragment limit: "+item.fragmentId());
        }
    }
    /**
     * Owner-approved 0028 policy: only the Marquee's coordinates/size and their
     * ordinary version increments may drift from the frozen Step 1 review.
     * Presence, ID, owning Fragment and Page remain exact requirements.
     * Called both before conversion and during postflight, including resume.
     */
    static void checkMarqueeSafety(ReviewedInputs.Item item, Source f) {
        ReviewedInputs.require(f.id() == item.fragmentId(), "Marquee/Fragment identity mismatch: " + item.fragmentId());
        Long frozenId = numberOrNull(item.source().get("marquee_id"));
        ReviewedInputs.require(Objects.equals(f.marqueeId(), frozenId),
                "Marquee presence or identity changed: " + item.fragmentId());
        if (!item.convert()) return;
        if ("PRESERVE".equals(item.v2().get("marquee_handling"))) {
            Long reviewedId = numberOrNull(item.v2().get("source_marquee_id"));
            Long reviewedPage = numberOrNull(item.v2().get("source_marquee_page_id"));
            Long reviewedVersion = numberOrNull(item.v2().get("source_marquee_version"));
            ReviewedInputs.require(reviewedId != null && reviewedPage != null && reviewedVersion != null
                    && Objects.equals(f.marqueeId(), reviewedId)
                    && Objects.equals(f.marqueePageId(), reviewedPage)
                    && Objects.equals(f.marqueePageId(), item.destinationPage()),
                    "Preserved Marquee missing, replaced or reassigned: " + item.fragmentId());
            // UpdateMarquee increments version when the owner moves/resizes it.
            ReviewedInputs.require(f.marqueeVersion() != null && f.marqueeVersion() >= reviewedVersion,
                    "Preserved Marquee version moved backwards: " + item.fragmentId());
            requireFiniteMarqueeGeometry(f);
        } else {
            ReviewedInputs.require("NOT_APPLICABLE".equals(item.v2().get("marquee_handling"))
                    && f.marqueeId() == null,
                    "Unexpected Marquee: " + item.fragmentId());
        }
    }

    private static void requireFiniteMarqueeGeometry(Source f) {
        ReviewedInputs.require(f.marqueeX() != null && f.marqueeY() != null
                && f.marqueeWidth() != null && f.marqueeHeight() != null
                && Double.isFinite(f.marqueeX()) && Double.isFinite(f.marqueeY())
                && Double.isFinite(f.marqueeWidth()) && Double.isFinite(f.marqueeHeight()),
                "Incomplete or invalid Marquee geometry: " + f.id());
    }

    private static String marqueeHash(Source f) throws Exception {
        requireFiniteMarqueeGeometry(f);
        return marqueeHash(f.marqueeId(), f.marqueePageId(), f.marqueeVersion(),
                f.marqueeX(), f.marqueeY(), f.marqueeWidth(), f.marqueeHeight());
    }

    // The frozen Step 1 source is PostgreSQL json_build_object, subsequently
    // SHA-256 hashed as Python json.dumps(sort_keys=True,separators=(',',':')).
    // PostgreSQL renders whole-valued DOUBLE PRECISION coordinates as JSON
    // integers (e.g. 100), whereas Jackson serializes Java Double as 100.0.
    // Reproduce the frozen number representation for optional drift reporting.
    // The frozen hash is no longer an acceptance gate for user-edited placement.
    static String marqueeHash(long id,long pageId,long version,
            double x,double y,double width,double height) throws Exception {
        Map<String,Object> map=new TreeMap<>();
        map.put("id",id);map.put("page_id",pageId);map.put("version",version);
        map.put("x",canonicalGeometryNumber(x));map.put("y",canonicalGeometryNumber(y));
        map.put("width",canonicalGeometryNumber(width));map.put("height",canonicalGeometryNumber(height));
        return ReviewedInputs.sha(new ObjectMapper().writeValueAsString(map));
    }

    private static Number canonicalGeometryNumber(double value) {
        ReviewedInputs.require(Double.isFinite(value),"Non-finite Marquee coordinate");
        if (value >= Long.MIN_VALUE && value <= Long.MAX_VALUE && value == Math.rint(value))
            return (long)value;
        return value;
    }
    static Long numberOrNull(String value) {return value==null || value.isBlank()?null:Long.valueOf(value);}
    static String emptyToNull(String value) {return value==null || value.isEmpty()?null:value;}
    public boolean pageExists(long id) throws Exception {
        try(var stmt=connection.prepareStatement("select exists(select 1 from public.page where id=?)")) {
            stmt.setLong(1,id);try(var rs=stmt.executeQuery()){rs.next();return rs.getBoolean(1);}
        }
    }
    public long journalCount() throws Exception {
        try(var stmt=connection.createStatement();var rs=stmt.executeQuery("select count(*) from public.migration0028_source")){
            rs.next();return rs.getLong(1);
        }
    }
    public boolean journalExists(long id) throws Exception {
        try(var stmt=connection.prepareStatement("select exists(select 1 from public.migration0028_source where fragment_id=?)")) {
            stmt.setLong(1,id);try(var rs=stmt.executeQuery()){rs.next();return rs.getBoolean(1);}
        }
    }
    public void checkPreservedMarquee(ReviewedInputs.Item item) throws Exception {
        // Postflight is intentionally as strict on presence, ID and Page as preflight,
        // while accepting owner-edited geometry/version.
        checkMarqueeSafety(item, source(item.fragmentId(), false));
    }
    /** A migration must not move a Marquee even when owner edits since the review are allowed. */
    static void checkMarqueeUnchangedDuringConversion(Source before, Source after) {
        ReviewedInputs.require(before.id() == after.id()
                && Objects.equals(before.marqueeId(), after.marqueeId())
                && Objects.equals(before.marqueePageId(), after.marqueePageId())
                && Objects.equals(before.marqueeVersion(), after.marqueeVersion())
                && Objects.equals(before.marqueeX(), after.marqueeX())
                && Objects.equals(before.marqueeY(), after.marqueeY())
                && Objects.equals(before.marqueeWidth(), after.marqueeWidth())
                && Objects.equals(before.marqueeHeight(), after.marqueeHeight()),
                "Migration changed the current Marquee: " + before.id());
    }
    public void checkMarqueeUnchangedSince(Source before) throws Exception {
        checkMarqueeUnchangedDuringConversion(before, source(before.id(), false));
    }

    public void checkJournal(PlannedRow p,String planSha) throws Exception {
        try(var stmt=connection.prepareStatement("select input_identity,plan_sha256,post_html_sha256,post_version from public.migration0028_source where fragment_id=?")) {
            stmt.setLong(1,p.fragmentId());
            try(var rs=stmt.executeQuery()) {
                ReviewedInputs.require(rs.next(),"Missing journal row: "+p.fragmentId());
                ReviewedInputs.require(rs.getString(1).equals(p.inputIdentity()) && rs.getString(2).equals(planSha)
                    && rs.getString(3).equals(p.postHtmlSha256()) && rs.getLong(4)==p.originalVersion()+1,
                    "Divergent journal entry: "+p.fragmentId());
            }
        }
        Source f=source(p.fragmentId(),false);
        ReviewedInputs.require(f.version()==p.originalVersion()+1 && "IMAGE".equals(f.type())
            && Objects.equals(f.pageId(),p.destinationPage()) && Objects.equals(f.imageId(),p.imageId())
            && f.sequence().compareTo(new BigDecimal(p.sequence()))==0 && f.date().equals(p.date())
            && ReviewedInputs.sha(f.html()).equals(p.postHtmlSha256())
            && Objects.equals(emptyToNull(f.imageLink()),emptyToNull(p.imageLink())),
            "Committed fragment differs from journal: "+p.fragmentId());
        ReviewedInputs.require(Objects.equals(f.marqueeId(),p.marqueeId()),"Preserved Marquee changed: "+p.fragmentId());
    }
    public void lockPreservedMarquee(Long id) throws Exception {
        if (id == null) return;
        try(var stmt=connection.prepareStatement("select id from public.marquee where id=? for update")) {
            stmt.setLong(1,id);
            try(var rows=stmt.executeQuery()) {
                ReviewedInputs.require(rows.next(), "Preserved Marquee disappeared: " + id);
            }
        }
    }
    public void beginDate() throws Exception {
        connection.setReadOnly(false);
        connection.setAutoCommit(false);
        try(var stmt=connection.createStatement()) {
            stmt.execute("SET LOCAL lock_timeout='5s'");
        }
    }
    public void saveConversion(PlannedRow p,ReviewedInputs.Item item,Source source,String planSha) throws Exception {
        try(var stmt=connection.prepareStatement("""
                update public.fragment
                   set type='IMAGE', image_id=?, page_id=?, text=?, image_link_url=?, version=version+1
                 where id=? and version=? and type is not distinct from ? and image_id is null
                """)) {
            stmt.setLong(1,p.imageId());stmt.setLong(2,p.destinationPage());stmt.setString(3,p.newText());
            stmt.setString(4,emptyToNull(p.imageLink()));stmt.setLong(5,p.fragmentId());stmt.setLong(6,p.originalVersion());
            stmt.setString(7,emptyToNull(item.source().get("fragment_type_before")));
            ReviewedInputs.require(stmt.executeUpdate()==1,"Conflict updating Fragment "+p.fragmentId());
        }
        try(var stmt=connection.prepareStatement("""
                insert into public.migration0028_source
                 (fragment_id,input_identity,plan_sha256,source_date,original_version,
                  original_page_id,original_html_sha256,original_html,post_html_sha256,
                  post_version,image_id,destination_page_id,old_marquee_id)
                values (?,?,?,?,?,?,?,?,?,?,?,?,?)
                """)) {
            stmt.setLong(1,p.fragmentId());stmt.setString(2,p.inputIdentity());stmt.setString(3,planSha);
            stmt.setObject(4,java.time.LocalDate.parse(p.date()));stmt.setLong(5,p.originalVersion());
            if(source.pageId()==null)stmt.setNull(6,java.sql.Types.BIGINT);else stmt.setLong(6,source.pageId());
            stmt.setString(7,p.originalHtmlSha256());stmt.setString(8,source.html());stmt.setString(9,p.postHtmlSha256());
            stmt.setLong(10,p.originalVersion()+1);stmt.setLong(11,p.imageId());stmt.setLong(12,p.destinationPage());
            if(source.marqueeId()==null)stmt.setNull(13,java.sql.Types.BIGINT);else stmt.setLong(13,source.marqueeId());
            stmt.executeUpdate();
        }
        try(var stmt=connection.prepareStatement("""
                insert into public.migration0028_image_occurrence
                    (source_fragment_id,ordinal,image_id,image_checksum,original_src_sha256,post_caption,post_link_url)
                values (?,1,?,?,?,?,?)
                """)) {
            stmt.setLong(1,p.fragmentId());stmt.setLong(2,p.imageId());stmt.setString(3,item.image().get("expected_image_checksum"));
            stmt.setString(4,item.image().get("original_src_sha256"));stmt.setString(5,p.newText());
            stmt.setString(6,emptyToNull(p.imageLink()));stmt.executeUpdate();
        }
    }
    public void commit() throws Exception {connection.commit();}
    public void rollback(){try {connection.rollback();}catch(Exception ignore){} }
}
