package com.lanf.interceptor.legacy;

import com.lanf.config.properties.UserIdentityCompatibilityProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.servlet.http.HttpServletRequest;
import java.util.Set;

/**
 * Retired compatibility entry point retained for source/configuration compatibility.
 * Request identifiers and resource ownership are never authentication credentials.
 */
@Deprecated
@Component
public class LegacyUserIdentityCompatibilityResolver {
    public LegacyUserIdentityCompatibilityResolver() { }

    public LegacyUserIdentityCompatibilityResolver(UserIdentityCompatibilityProperties properties) { }

    public LegacyUserIdentityCompatibilityResolver(UserIdentityCompatibilityProperties properties,
                                                   JdbcTemplate jdbcTemplate) { }

    /** Always rejects: legacy configuration cannot restore credential-free access. */
    public boolean tryResolveAndBind(HttpServletRequest request, String normalizedPath, Set<String> suppliedOpenids) {
        return false;
    }
}
