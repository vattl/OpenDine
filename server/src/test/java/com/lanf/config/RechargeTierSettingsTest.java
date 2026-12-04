package com.lanf.config;

import com.lanf.constant.RechargeTierConfigKeys;
import com.lanf.entity.R;
import com.lanf.payment.support.WxRechargeGiftTierValidator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RechargeTierSettingsTest {

    @AfterEach
    void resetValidator() {
        WxRechargeGiftTierValidator.bindDynamicSettings(null);
    }

    @Test
    void dynamicTiersUpdateValidatorAndSortAscending() {
        RechargeTierSettings settings = new RechargeTierSettings();
        settings.bindValidator();

        Map<String, Object> t1 = new HashMap<>();
        t1.put("amount", 300);
        t1.put("gift", 30);
        Map<String, Object> t2 = new HashMap<>();
        t2.put("amount", 100);
        t2.put("gift", 5);

        List<RechargeTierSettings.Tier> parsed = RechargeTierSettings.parseTiersFromObject(Arrays.asList(t1, t2));
        settings.setMinYuan(20);
        settings.setMaxYuan(5000);
        settings.setTiers(parsed);

        assertEquals(20.0, WxRechargeGiftTierValidator.minYuan());
        assertEquals(5000.0, WxRechargeGiftTierValidator.maxYuan());
        assertEquals(new BigDecimal("100.00"), settings.getTiers().get(0).getAmount());
        assertEquals(new BigDecimal("300.00"), settings.getTiers().get(1).getAmount());

        assertNull(WxRechargeGiftTierValidator.validate(new BigDecimal("300.00"), new BigDecimal("30.00")));
        R err = WxRechargeGiftTierValidator.validate(new BigDecimal("200.00"), new BigDecimal("10.00"));
        assertNotNull(err);
    }

    @Test
    void applyFromKeyValueParsesPersistedJson() {
        RechargeTierSettings settings = new RechargeTierSettings();
        settings.applyFromKeyValue(RechargeTierConfigKeys.MIN_YUAN, "30");
        settings.applyFromKeyValue(RechargeTierConfigKeys.MAX_YUAN, "20000");
        settings.applyFromKeyValue(RechargeTierConfigKeys.CUSTOM_ENABLED, "false");
        settings.applyFromKeyValue(RechargeTierConfigKeys.TIERS, "[{\"amount\":50,\"gift\":0},{\"amount\":500,\"gift\":88}]");

        assertEquals(30.0, settings.getMinYuan());
        assertEquals(20000.0, settings.getMaxYuan());
        assertFalse(settings.isCustomEnabled());
        assertEquals(2, settings.getTiers().size());
        assertEquals(new BigDecimal("88.00"), settings.getGiftTierMap().get(new BigDecimal("500.00")));
    }
}
