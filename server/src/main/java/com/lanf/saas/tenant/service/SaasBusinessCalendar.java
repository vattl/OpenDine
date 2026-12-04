package com.lanf.saas.tenant.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.lanf.entity.Shop;
import com.lanf.mapper.ShopMapper;
import com.lanf.saas.tenant.entity.SaasStore;
import com.lanf.saas.tenant.mapper.SaasStoreMapper;
import com.lanf.util.ShopBusinessWindowResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;

/** 以已授权门店的配置确定同一笔交易所属的结算日。 */
@Service
@RequiredArgsConstructor
public class SaasBusinessCalendar {
    private final SaasStoreMapper stores;
    private final ShopMapper shops;

    public Window forStore(Long tenantId, Long storeId) {
        SaasStore store = stores.selectOne(new QueryWrapper<SaasStore>()
                .eq("id", storeId).eq("tenant_id", tenantId).eq("status", "ACTIVE"));
        if (store == null) {
            throw new IllegalArgumentException("无法读取该门店的营业日配置");
        }
        return forStore(store);
    }

    public Window forStore(SaasStore store) {
        if (store.getLegacy_shop_id() != null) {
            Shop shop = shops.selectById(store.getLegacy_shop_id());
            if (shop == null) {
                throw new IllegalArgumentException("绑定的 POS 门店不存在");
            }
            return new Window(ZoneId.of("Asia/Shanghai"), ShopBusinessWindowResolver.resolveSettleTimeOrDefault(shop));
        }
        if (store.getTimezone() == null || store.getSettle_time() == null) {
            throw new IllegalArgumentException("门店缺少时区或结算时间");
        }
        try {
            return new Window(ZoneId.of(store.getTimezone()), LocalTime.parse(store.getSettle_time()));
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("门店时区或结算时间无效", ex);
        }
    }

    public static final class Window {
        private final ZoneId zone;
        private final LocalTime cutoff;

        public Window(ZoneId zone, LocalTime cutoff) {
            this.zone = zone;
            this.cutoff = cutoff;
        }

        public ZoneId getZone() {
            return zone;
        }

        public LocalDate businessDay(Instant instant) {
            LocalDateTime local = LocalDateTime.ofInstant(instant, zone);
            return local.toLocalTime().isBefore(cutoff) ? local.toLocalDate().minusDays(1) : local.toLocalDate();
        }

        public Date start(LocalDate businessDate) {
            return Date.from(businessDate.atTime(cutoff).atZone(zone).toInstant());
        }
    }
}
