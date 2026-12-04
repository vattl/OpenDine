package com.lanf.payment.service;

import com.lanf.common.ApiException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

/** Serialize new cashier WeChat attempts and an operator closure at the same database store row. */
@Service
@ConditionalOnProperty(name="opendine.v21.payment-closure.enabled",havingValue="true")
public class CashierWechatAdmission {
    private final JdbcTemplate jdbc;
    public CashierWechatAdmission(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    public void lockStore(int shop) {
        if (jdbc.queryForList("SELECT id FROM t_shop WHERE id=? FOR UPDATE",Integer.class,shop).size()!=1)
            throw new ApiException(403,"PAYMENT_STORE_DENIED","当前门店不可用");
    }

    public boolean allowsUnderLock(int shop) {
        lockStore(shop);
        List<Integer> rows=jdbc.queryForList("SELECT cashier_wechat_enabled FROM t_payment_capability WHERE shop_id=? FOR UPDATE",Integer.class,shop);
        return rows.isEmpty() || !Integer.valueOf(0).equals(rows.get(0));
    }

    @Transactional
    public void reserve(int shop,Runnable reservation) {
        if (!allowsUnderLock(shop)) throw new ApiException(409,"CASHIER_WECHAT_DISABLED","门店收银端微信支付已停用");
        reservation.run();
    }
}
