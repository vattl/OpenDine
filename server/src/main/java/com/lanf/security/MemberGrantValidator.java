package com.lanf.security;

import io.jsonwebtoken.Claims;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Checks signed member claims against current database authority on every JWT entry path. */
@Component
public class MemberGrantValidator {
    private final JdbcTemplate jdbc;

    public MemberGrantValidator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean containsGrantClaims(Claims claims) {
        return claims.containsKey("gid") || claims.containsKey("uid") || claims.containsKey("ep");
    }

    public static boolean currentRawOrigin(com.lanf.mapper.UserMapper origins, Claims claims) {
        long epoch = claims.containsKey("aep") ? positiveInteger(claims.get("aep")) : 1L;
        return origins.validRawLogin(claims.getId()) == 1
                && Long.valueOf(epoch).equals(origins.activeIdentityEpoch(claims.getId()));
    }

    public static boolean currentOriginalOrigin(com.lanf.mapper.UserMapper origins, Claims claims) {
        if (containsGrantClaims(claims) || !claims.containsKey("aep")) return false;
        long epoch = positiveInteger(claims.get("aep"));
        return Long.valueOf(epoch).equals(origins.originalIdentityEpoch(claims.getId()));
    }

    private static long positiveInteger(Object value) {
        if (!(value instanceof Integer) && !(value instanceof Long)) throw invalid();
        long number = ((Number) value).longValue();
        if (number <= 0) throw invalid();
        return number;
    }

    static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid member grant");
    }

    @org.springframework.transaction.annotation.Transactional
    public long remainingMillis(Claims claims, long maxTtl) {
        if (claims.getExpiration() == null || !claims.getExpiration().after(new java.util.Date()))
            throw new com.lanf.common.ApiException(401,"INVALID_IDENTITY_GRANT","请重新验证");
        try {
            validate(claims, true);
        } catch (IllegalArgumentException e) {
            throw new com.lanf.common.ApiException(401,"INVALID_IDENTITY_GRANT","请重新验证");
        }
        Long seconds = jdbc.queryForObject("SELECT TIMESTAMPDIFF(SECOND,CURRENT_TIMESTAMP(6),expires_at) "
                + "FROM t_user_identity_grant WHERE grant_id=? LOCK IN SHARE MODE",Long.class,claims.get("gid"));
        long ttl = Math.min(maxTtl,seconds == null ? 0L : seconds * 1000L);
        if (ttl < 1000L) throw new com.lanf.common.ApiException(401,"INVALID_IDENTITY_GRANT","请重新验证");
        return ttl;
    }

    public void validate(Claims claims) {
        validate(claims, false);
    }

    void validate(Claims claims, boolean lock) {
        Object gid = claims.get("gid");
        if (!(gid instanceof String) || !((String) gid).matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
                || claims.getId() == null || claims.getExpiration() == null) throw invalid();
        long owner = positiveInteger(claims.get("uid"));
        long epoch = positiveInteger(claims.get("ep"));
        long anchorEpoch = positiveInteger(claims.get("aep"));
        Integer matches = jdbc.queryForObject(
                "SELECT COUNT(*) FROM t_user_identity_grant g "
                + "JOIN t_user_identity_anchor a ON a.physical_openid=g.physical_openid "
                + "JOIN t_user source ON source.id=a.anchor_user_id AND source.id=g.source_user_id "
                + "JOIN t_user owner ON owner.id=g.owner_user_id "
                + "WHERE g.grant_id=? AND g.physical_openid=BINARY ? AND a.status='ACTIVE' "
                + "AND BINARY source.openid=g.physical_openid AND a.identity_epoch=g.identity_epoch "
                + "AND owner.merged_into_user_id IS NULL AND (source.id=owner.id OR source.merged_into_user_id=owner.id) "
                + "AND owner.credential_epoch=g.owner_epoch AND owner.official_phone_verified_at IS NOT NULL "
                + "AND BINARY owner.official_verified_phone=BINARY g.verified_phone "
                + "AND g.owner_user_id=? AND g.owner_epoch=? AND g.identity_epoch=? "
                + "AND g.revoked_at IS NULL AND g.issued_at<=CURRENT_TIMESTAMP(6) AND g.expires_at>CURRENT_TIMESTAMP(6)" + (lock ? " LOCK IN SHARE MODE" : ""),
                Integer.class, gid, claims.getId(), owner, epoch, anchorEpoch);
        if (!Integer.valueOf(1).equals(matches)) throw invalid();
    }
}
