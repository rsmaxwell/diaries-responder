package com.rsmaxwell.diaries.responder.migration.migration0028;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.rsmaxwell.diaries.responder.config.Config;

/** One-off 0028 operator tool. NEVER run from responder startup or an RPC. */
public final class Migration0028ReviewedFragments {
    private static final long ADVISORY_LOCK = 2800282026L;
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final String TOOL_VERSION = "0028-71-in-place-v1";
    private Migration0028ReviewedFragments() { }

    public static void main(String[] arguments) throws Exception {
        Map<String,String> args = arguments(arguments);
        String mode=args.getOrDefault("mode","analyse");
        ReviewedInputs.require(List.of("analyse","validate-manifest","dry-run","apply","postflight").contains(mode),"Unknown migration mode");
        Path input=existing(args,"manifest");
        Path out=Path.of(required(args,"output")).toAbsolutePath().normalize();
        ReviewedInputs.require(!Files.exists(out),"Output path must be new and non-existing");
        ReviewedInputs inputs=ReviewedInputs.load(input);
        Path planPath=args.containsKey("plan")?existing(args,"plan"):null;
        if(mode.equals("validate-manifest")) {
            Files.createDirectories(out);
            write(out.resolve("summary.json"),Map.of("mode",mode,"result","PASS_OFFLINE","count",inputs.items.size(),"inputIdentity",inputs.identity,"writes",false));
            System.out.println("PASS: 0028 reviewed 71 conversions and one DEFER; no database contacted");
            return;
        }
        Path configPath=existing(args,"config");
        Config config=Config.read(configPath.toString());
        var db=config.getDb();
        Class.forName(db.getJdbc().getDriver());
        Path root=Path.of(config.getDiaries().getRoot()).resolve(config.getDiaries().getFiles());
        ReviewedInputs.require(!out.startsWith(root.toAbsolutePath().normalize()),"Do not place evidence inside Files-root");
        Files.createDirectories(out);
        Map<String,Object> summary=new LinkedHashMap<>();
        summary.put("mode",mode);summary.put("toolVersion",TOOL_VERSION);summary.put("inputIdentity",inputs.identity);
        summary.put("startedAt",Instant.now().toString());summary.put("writes",mode.equals("apply"));
        summary.put("result","FAILED_OR_NOT_COMPLETED");
        try(Connection conn=DriverManager.getConnection(db.getJdbcUrl(db.getDatabase()),db.getAdmin().getUsername(),db.getAdmin().getPassword())) {
            if(!mode.equals("apply")) conn.setReadOnly(true);
            conn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            MigrationStore store=new MigrationStore(conn,root);
            summary.put("databaseIdentity",store.databaseIdentity());
            summary.put("filesRoot",store.filesRoot());
            if(mode.equals("analyse") || mode.equals("dry-run")) {
                ReviewedPlan plan=buildPlan(store,inputs);
                summary.put("reviewedConversions",plan.conversions().size());
                summary.put("deferredFragments",plan.deferredFragments());
                if(mode.equals("dry-run")) {
                    Path file=out.resolve("0028-reviewed-dry-run-plan.json");
                    write(file,plan);
                    summary.put("planSha256",ReviewedInputs.sha(file));
                }
                summary.put("result",mode.equals("dry-run")?"DRY_RUN_PASS":"ANALYSE_PASS");
                summary.put("mqttReplayRequiredAfterApply",true);
            } else {
                ReviewedInputs.require(planPath!=null,"--plan is required for apply and postflight");
                String planSha=ReviewedInputs.sha(planPath);
                ReviewedPlan plan=JSON.readValue(planPath.toFile(),ReviewedPlan.class);
                validatePlan(plan,inputs,store);
                summary.put("planSha256",planSha);
                if(mode.equals("postflight")) {
                    postflight(store,plan,inputs,planSha);
                    summary.put("result","POSTFLIGHT_DATABASE_PASS_MQTT_NOT_CHECKED");
                } else {
                    Path approval=existing(args,"approval");
                    checkApplyApproval(approval,args,plan,planSha);
                    summary.put("approvalSha256",ReviewedInputs.sha(approval));
                    List<Map<String,Object>> receipts=apply(conn,store,inputs,plan,planSha,out);
                    summary.put("dateReceipts",receipts);
                    summary.put("result","APPLY_COMMITTED_DATABASE_PASS_MQTT_REPLAY_PENDING");
                }
            }
        } finally {
            summary.put("endedAt",Instant.now().toString());
            write(out.resolve("summary.json"),summary);
        }
        System.out.println("PASS: 0028 " + summary.get("result") + "; evidence " + out);
        if(mode.equals("apply"))System.out.println("Do not enable writers: responder MQTT replay and independent UI checks are still required");
    }

    static ReviewedPlan buildPlan(MigrationStore store,ReviewedInputs inputs) throws Exception {
        List<PlannedRow> conversions=new ArrayList<>();List<Long> deferred=new ArrayList<>();
        for(ReviewedInputs.Item item:inputs.items) {
            MigrationStore.Source source=store.source(item.fragmentId(),false);
            store.checkSource(item,source);
            if(!item.convert()) { deferred.add(item.fragmentId()); continue; }
            ReviewedInputs.require(store.pageExists(item.destinationPage()),"Approved destination Page does not exist: "+item.destinationPage());
            store.checkCatalogue(item);
            PlannedRow p=new PlannedRow(item.fragmentId(),source.date(),source.sequence().toPlainString(),source.version(),
                    ReviewedInputs.sha(source.html()),ReviewedInputs.sha(item.newText()),item.imageId(),item.destinationPage(),
                    source.marqueeId(),item.newText(),item.link(),inputs.identity);
            conversions.add(p);
        }
        conversions.sort(Comparator.comparing(PlannedRow::date).thenComparing(p->new java.math.BigDecimal(p.sequence())).thenComparingLong(PlannedRow::fragmentId));
        ReviewedInputs.require(conversions.size()==71 && deferred.equals(List.of(1564L)),"Unexpected migration scope");
        return new ReviewedPlan(1,"dry-run",inputs.identity,store.databaseIdentity(),store.filesRoot(),List.copyOf(conversions),List.copyOf(deferred),TOOL_VERSION);
    }

    static void validatePlan(ReviewedPlan plan,ReviewedInputs inputs,MigrationStore store) throws Exception {
        ReviewedInputs.require(plan.schemaVersion()==1 && plan.mode().equals("dry-run") && plan.producedBy().equals(TOOL_VERSION),"Unknown or non-reviewed plan schema/tool");
        ReviewedInputs.require(plan.inputIdentity().equals(inputs.identity),"Plan/review digest mismatch");
        ReviewedInputs.require(plan.databaseIdentity().equals(store.databaseIdentity()) && plan.filesRoot().equals(store.filesRoot()),"Database or Files-root identity drift");
        ReviewedInputs.require(plan.conversions().size()==71 && plan.deferredFragments().equals(List.of(1564L)),"Unexpected plan scope");
        var actual=new TreeMap<Long,ReviewedInputs.Item>();
        for(var i:inputs.items) actual.put(i.fragmentId(),i);
        java.util.Set<Long> unique=new java.util.HashSet<>();
        for(PlannedRow p:plan.conversions()) {
            ReviewedInputs.require(unique.add(p.fragmentId()),"Duplicate planned Fragment");
            var reviewed=actual.get(p.fragmentId());
            ReviewedInputs.require(reviewed!=null && reviewed.convert() && p.inputIdentity().equals(inputs.identity)
                && p.imageId()==reviewed.imageId() && p.destinationPage()==reviewed.destinationPage()
                && p.newText().equals(reviewed.newText()) && p.imageLink().equals(reviewed.link())
                && p.originalVersion()==Long.parseLong(reviewed.source().get("expected_fragment_version"))
                && p.originalHtmlSha256().equals(reviewed.source().get("original_html_sha256"))
                && p.postHtmlSha256().equals(ReviewedInputs.sha(reviewed.newText())),"Plan record differs from reviewed manifest " + p.fragmentId());
        }
        for(long id:plan.deferredFragments()) ReviewedInputs.require(actual.containsKey(id) && !actual.get(id).convert(),"Unreviewed deferral");
    }

    static void checkApplyApproval(Path file, Map<String,String> args,ReviewedPlan plan,String planSha) throws Exception {
        JsonNode approval=JSON.readTree(file.toFile());
        ReviewedInputs.require("0028-apply-approval-v1".equals(approval.path("schema").asText()),"Unknown apply approval schema");
        ReviewedInputs.require(planSha.equals(approval.path("plan_sha256").asText())
            && plan.inputIdentity().equals(approval.path("input_identity").asText())
            && plan.databaseIdentity().equals(approval.path("database_identity").asText())
            && plan.filesRoot().equals(approval.path("files_root").asText()),"Approval/plan identity mismatch");
        ReviewedInputs.require(!approval.path("approved_by").asText().isBlank() && !approval.path("approved_at").asText().isBlank(),"Missing explicit apply approval identity/time");
        String scope=approval.path("scope").asText();
        ReviewedInputs.require(List.of("RESTORED_REHEARSAL","PRODUCTION").contains(scope),"Unknown approval scope");
        if(scope.equals("PRODUCTION")) {
            ReviewedInputs.require(args.containsKey("permit-production-apply")
                && "YES".equals(args.get("permit-production-apply")),"Explicit --permit-production-apply YES required");
            for(String key:List.of("verified_backup_receipt_sha256","accepted_rehearsal_receipt_sha256"))
                ReviewedInputs.require(approval.path(key).asText().matches("[0-9a-f]{64}"),"Production approval lacks " + key);
        } else ReviewedInputs.require(!args.containsKey("permit-production-apply"),"Production flag incompatible with rehearsal scope");
        ReviewedInputs.require("OFFLINE_WRITERS_STOPPED".equals(approval.path("writer_state").asText()),"Writers have not been positively acknowledged stopped");
    }

    static List<Map<String,Object>> apply(Connection conn,MigrationStore store,ReviewedInputs inputs,ReviewedPlan plan,String planSha,Path out) throws Exception {
        Map<Long,ReviewedInputs.Item> decisions=new HashMap<>();for(var item:inputs.items)decisions.put(item.fragmentId(),item);
        // Deliberately require schema to have been installed by a separate, reviewed DB operation.
        store.journalCount();
        boolean acquired;
        try(var stmt=conn.createStatement();var result=stmt.executeQuery("select pg_try_advisory_lock("+ADVISORY_LOCK+")")){
            result.next();acquired=result.getBoolean(1);
        }
        ReviewedInputs.require(acquired,"Another 0028 migration holds the advisory lock");
        try {
            // Full batch preflight before the first write, including resume state.
            for(PlannedRow p:plan.conversions()) {
                var item=decisions.get(p.fragmentId());
                store.checkCatalogue(item);
                if(store.journalExists(p.fragmentId())) store.checkJournal(p,planSha);
                else {
                    var f=store.source(p.fragmentId(),false);store.checkSource(item,f);
                    ReviewedInputs.require(f.date().equals(p.date()) && f.sequence().compareTo(new java.math.BigDecimal(p.sequence()))==0,"Planned chronology drift " + p.fragmentId());
                }
            }
            var deferred=decisions.get(1564L);
            store.checkSource(deferred,store.source(1564L,false));
            Map<String,List<PlannedRow>> dates=new TreeMap<>();
            for(PlannedRow p:plan.conversions())dates.computeIfAbsent(p.date(),key->new ArrayList<>()).add(p);
            var receipt=new ArrayList<Map<String,Object>>();
            for(var date:dates.entrySet()) {
                store.beginDate();
                int changed=0, already=0;
                try {
                    for(PlannedRow p:date.getValue()) {
                        var item=decisions.get(p.fragmentId());
                        if(store.journalExists(p.fragmentId())) {
                            store.checkJournal(p,planSha);already++;continue;
                        }
                        var source=store.source(p.fragmentId(),true);
                        store.lockPreservedMarquee(source.marqueeId());
                        store.checkSource(item,source);
                        store.checkCatalogue(item);
                        store.saveConversion(p,item,source,planSha);
                        store.checkJournal(p,planSha);
                        // Enforce no movement/resize caused by this transaction.
                        // Owner edits since the frozen Step 1 review remain allowed.
                        store.checkMarqueeUnchangedSince(source);
                        changed++;
                    }
                    store.commit();
                } catch(Exception failure) {
                    store.rollback();
                    throw new IllegalStateException("Date transaction rolled back: " + date.getKey(), failure);
                }
                receipt.add(Map.of("date",date.getKey(),"committed",changed,"alreadyApplied",already));
                // A process failure after commit must leave durable evidence of completed dates.
                // The database journal is authoritative; this is the operator's progress receipt.
                Path tmp=out.resolve("APPLY-PROGRESS.json.tmp");
                write(tmp,Map.of("status","PARTIAL_UNTIL_POSTFLIGHT","planSha256",planSha,"dates",receipt));
                try { Files.move(tmp,out.resolve("APPLY-PROGRESS.json"),java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
                catch(Exception evidenceFailure) {
                    throw new IllegalStateException("Database date committed but progress receipt could not be updated; inspect SQL journal before retry",evidenceFailure);
                }
            }
            postflight(store,plan,inputs,planSha);
            return List.copyOf(receipt);
        } finally {
            if(!conn.getAutoCommit())store.rollback();
            try(var stmt=conn.createStatement()){stmt.execute("select pg_advisory_unlock("+ADVISORY_LOCK+")");}
        }
    }

    static void postflight(MigrationStore store,ReviewedPlan plan,ReviewedInputs inputs,String planSha) throws Exception {
        ReviewedInputs.require(store.journalCount()==71,"Unexpected migration journal row count");
        Map<Long,ReviewedInputs.Item> decisions=new HashMap<>();
        for(var item:inputs.items)decisions.put(item.fragmentId(),item);
        for(PlannedRow p:plan.conversions()) {
            store.checkJournal(p,planSha);
            store.checkPreservedMarquee(decisions.get(p.fragmentId()));
            store.checkCatalogue(decisions.get(p.fragmentId()));
        }
        ReviewedInputs.Item deferred=inputs.items.stream().filter(i->i.fragmentId()==1564L).findFirst().orElseThrow();
        store.checkSource(deferred,store.source(1564L,false));
    }

    private static void write(Path target,Object value) throws Exception {
        JSON.writeValue(target.toFile(),value);
    }
    private static Map<String,String> arguments(String[] values) {
        Map<String,String> result=new HashMap<>();
        var allowed=List.of("config","mode","manifest","output","plan","approval","permit-production-apply");
        for(int i=0;i<values.length;i++) {
            if(!values[i].startsWith("--") || !allowed.contains(values[i].substring(2)) || i+1>=values.length)
                throw new IllegalArgumentException("Expected --key value; supported: " + allowed);
            String key=values[i].substring(2);
            if(result.putIfAbsent(key,values[++i])!=null)throw new IllegalArgumentException("Duplicate argument " + key);
        }
        return result;
    }
    private static String required(Map<String,String> args,String field) {
        String value=args.get(field);if(value==null || value.isBlank())throw new IllegalArgumentException("Missing --"+field);return value;
    }
    private static Path existing(Map<String,String> args,String field) throws Exception {
        Path file=Path.of(required(args,field)).toRealPath();
        if(!Files.isReadable(file))throw new IllegalArgumentException("Unreadable input: " + field);
        return file;
    }
}
