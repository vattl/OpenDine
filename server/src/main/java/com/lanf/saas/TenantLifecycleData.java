package com.lanf.saas;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tenant-owned records contributed to a locked lifecycle transaction. */
public interface TenantLifecycleData {
    Set<String> collections();

    /** Return only tenant-owned, allowlisted rows ordered by numeric id after the cursor. */
    List<Map<String, Object>> export(long tenantId, String collection, long afterId, int limit);

    /** Refuse deletion when an operation still has an unresolved external or financial outcome. */
    default void beforeDelete(long tenantId) {
    }

    /** Remove deletable records. Retained immutable accounting facts stay outside this purge. */
    default void delete(long tenantId) {
    }
}
