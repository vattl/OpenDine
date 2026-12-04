package com.lanf.mapper;

import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class OrderMapperBindingTest {

    private static Configuration configuration;

    @BeforeAll
    public static void setup() throws Exception {
        configuration = new Configuration();
        // Register required type aliases
        configuration.getTypeAliasRegistry().registerAlias("Order", com.lanf.entity.Order.class);
        configuration.getTypeAliasRegistry().registerAlias("SalesVolume", com.lanf.entity.SalesVolume.class);
        configuration.getTypeAliasRegistry().registerAlias("CategorySalesDTO", com.lanf.dto.CategorySalesDTO.class);

        ClassPathResource resource = new ClassPathResource("mybatis/mapper/OrderMapper.xml");
        try (InputStream inputStream = resource.getInputStream()) {
            XMLMapperBuilder builder = new XMLMapperBuilder(inputStream, configuration, resource.getPath(), configuration.getSqlFragments());
            builder.parse();
        }
    }

    @Test
    public void testCountByTimeRangeParamBinding() {
        MappedStatement ms = configuration.getMappedStatement("com.lanf.mapper.OrderMapper.countByTimeRange");
        assertNotNull(ms);

        // Parameters as constructed by MyBatis MapperMethod for countByTimeRange(@Param("startTime"), @Param("endTime"), @Param("shopId"))
        Map<String, Object> param = new org.apache.ibatis.binding.MapperMethod.ParamMap<>();
        param.put("startTime", new Date());
        param.put("endTime", new Date());
        param.put("shopId", 1);
        param.put("param1", param.get("startTime"));
        param.put("param2", param.get("endTime"));
        param.put("param3", param.get("shopId"));

        assertDoesNotThrow(() -> {
            BoundSql boundSql = ms.getBoundSql(param);
            assertNotNull(boundSql.getSql());
        });
    }

    @Test
    public void testAggregateCurrentBusinessDayPaidOrderMetricsParamBinding() {
        MappedStatement ms = configuration.getMappedStatement("com.lanf.mapper.OrderMapper.aggregateCurrentBusinessDayPaidOrderMetrics");
        assertNotNull(ms);

        Map<String, Object> param = new org.apache.ibatis.binding.MapperMethod.ParamMap<>();
        param.put("shopId", 1);
        param.put("startTime", "2026-11-04 04:00:00");
        param.put("endTime", "2026-11-05 04:00:00");
        param.put("param1", param.get("shopId"));
        param.put("param2", param.get("startTime"));
        param.put("param3", param.get("endTime"));

        assertDoesNotThrow(() -> {
            BoundSql boundSql = ms.getBoundSql(param);
            assertNotNull(boundSql.getSql());
        });
    }

    @Test
    public void testListRevenueByPaymentMethodCurrentBusinessDayParamBinding() {
        MappedStatement ms = configuration.getMappedStatement("com.lanf.mapper.OrderMapper.listRevenueByPaymentMethodCurrentBusinessDay");
        assertNotNull(ms);

        Map<String, Object> param = new org.apache.ibatis.binding.MapperMethod.ParamMap<>();
        param.put("shopId", 1);
        param.put("startTime", "2026-11-04 04:00:00");
        param.put("endTime", "2026-11-05 04:00:00");
        param.put("param1", param.get("shopId"));
        param.put("param2", param.get("startTime"));
        param.put("param3", param.get("endTime"));

        assertDoesNotThrow(() -> {
            BoundSql boundSql = ms.getBoundSql(param);
            assertNotNull(boundSql.getSql());
        });
    }

    @Test
    public void testGetSalesVolumeByEveningPeriodParamBinding() {
        MappedStatement ms = configuration.getMappedStatement("com.lanf.mapper.OrderMapper.getSalesVolumeByEveningPeriod");
        assertNotNull(ms);

        Map<String, Object> param = new org.apache.ibatis.binding.MapperMethod.ParamMap<>();
        param.put("period", "day");
        param.put("shopId", 1);
        param.put("payment_method", "wechat");
        param.put("openTime", "08:00");
        param.put("settleTime", "04:00");
        param.put("date", "2026-11-04");
        param.put("param1", param.get("period"));
        param.put("param2", param.get("shopId"));
        param.put("param3", param.get("payment_method"));
        param.put("param4", param.get("openTime"));
        param.put("param5", param.get("settleTime"));
        param.put("param6", param.get("date"));

        assertDoesNotThrow(() -> {
            BoundSql boundSql = ms.getBoundSql(param);
            assertNotNull(boundSql.getSql());
        });
    }
}
