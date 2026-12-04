package com.lanf.saas.operations;

import com.lanf.saas.tenant.service.TenantContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.sql.Date;
import java.util.Map;
import static com.lanf.saas.operations.OperationJson.fields;

@Service
public class MerchantExpenseService {
    private final JdbcTemplate jdbc;
    public MerchantExpenseService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    Map<String,Object> record(TenantContext ctx, String proposalId, Map<String,Object> arguments) {
        jdbc.update("INSERT INTO saas_store_expense(tenant_id,store_id,source_proposal_id,amount_fen,business_date,category,remark,created_by) VALUES (?,?,?,?,?,?,?,?)",
                ctx.getTenantId(), ctx.getSaasStoreId(), proposalId, arguments.get("amountFen"),
                Date.valueOf((String)arguments.get("businessDate")), arguments.get("category"), arguments.get("remark"), ctx.getAdminId());
        return jdbc.queryForObject("SELECT * FROM saas_store_expense WHERE tenant_id=? AND store_id=? AND source_proposal_id=?",
                (r,n) -> fields("expenseId", r.getLong("id"), "category", r.getString("category"),
                        "businessDate", r.getDate("business_date").toLocalDate().toString(), "amountFen", r.getLong("amount_fen"),
                        "remark", r.getString("remark"), "sourceProposalId", r.getString("source_proposal_id")),
                ctx.getTenantId(), ctx.getSaasStoreId(), proposalId);
    }
}
