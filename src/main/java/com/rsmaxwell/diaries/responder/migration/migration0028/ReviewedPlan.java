package com.rsmaxwell.diaries.responder.migration.migration0028;
import java.util.List;

public record ReviewedPlan(int schemaVersion, String mode, String inputIdentity,
        String databaseIdentity, String filesRoot, List<PlannedRow> conversions,
        List<Long> deferredFragments, String producedBy) { }
