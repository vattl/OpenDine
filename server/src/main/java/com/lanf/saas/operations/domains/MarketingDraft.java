package com.lanf.saas.operations.domains;

import com.lanf.marketing.service.FirstOrderCampaignService;
import com.lanf.saas.operations.MerchantOperationHandler;
import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

@Component("v21MarketingDraft")
public class MarketingDraft implements MerchantOperationHandler {
    private final FirstOrderCampaignService campaigns;
    private final JdbcTemplate jdbc;

    public MarketingDraft(FirstOrderCampaignService campaigns, JdbcTemplate jdbc) {
        this.campaigns = campaigns;
        this.jdbc = jdbc;
    }

    public String actionId() { return "marketing.createDraft"; }

    public void validate(TenantContext ctx, Map<String, Object> args) {
        OperationArguments.shop(ctx);
        OperationArguments.text(args, "name", 80);
        long threshold = OperationArguments.integer(args, "thresholdFen", 0, 100000000L);
        long discount = OperationArguments.integer(args, "discountFen", 1, 100000000L);
        if (threshold > 0 && discount > threshold) throw new IllegalArgumentException("满减金额超过门槛");
        try {
            LocalDateTime start = LocalDateTime.parse(OperationArguments.text(args, "startsAt", 32));
            LocalDateTime end = LocalDateTime.parse(OperationArguments.text(args, "endsAt", 32));
            if (!start.isBefore(end)) throw new IllegalArgumentException("活动结束时间必须晚于开始时间");
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("活动时段格式无效", ex);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Object> execute(TenantContext ctx, String proposalId, Map<String, Object> args) {
        validate(ctx, args);
        Map<String, Object> draft = new LinkedHashMap<>();
        draft.put("name", OperationArguments.text(args, "name", 80));
        draft.put("status", "DRAFT");
        draft.put("campaignType", "DISCOUNT");
        draft.put("thresholdAmount", BigDecimal.valueOf(((Number) args.get("thresholdFen")).longValue(), 2));
        draft.put("discountValue", BigDecimal.valueOf(((Number) args.get("discountFen")).longValue(), 2));
        draft.put("startTime", args.get("startsAt"));
        draft.put("endTime", args.get("endsAt"));
        int shop = OperationArguments.shop(ctx);
        Map<String, Object> created = campaigns.createCampaign(shop, draft, ctx.getAdminId());
        return jdbc.queryForMap("SELECT id,shop_id AS shopId,name,status,version FROM t_first_order_campaign "
                + "WHERE id=? AND shop_id=? AND status='DRAFT'", created.get("id"), shop);
    }
}
