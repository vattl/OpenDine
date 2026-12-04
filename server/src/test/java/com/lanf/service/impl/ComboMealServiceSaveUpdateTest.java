package com.lanf.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lanf.entity.*;
import com.lanf.mapper.ComboFixedItemMapper;
import com.lanf.mapper.ComboGroupItemMapper;
import com.lanf.mapper.ComboGroupMapper;
import com.lanf.mapper.ComboMapper;
import com.lanf.service.IDishService;
import com.lanf.util.ComboTableSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ComboMealServiceSaveUpdateTest {

    private ComboMealServiceImpl comboMealService;
    private ComboMapper comboMapper;
    private ComboFixedItemMapper comboFixedItemMapper;
    private ComboGroupMapper comboGroupMapper;
    private ComboGroupItemMapper comboGroupItemMapper;
    private IDishService dishService;
    private ComboTableSupport comboTableSupport;

    @BeforeEach
    void setUp() {
        comboMealService = new ComboMealServiceImpl();
        comboMapper = mock(ComboMapper.class);
        comboFixedItemMapper = mock(ComboFixedItemMapper.class);
        comboGroupMapper = mock(ComboGroupMapper.class);
        comboGroupItemMapper = mock(ComboGroupItemMapper.class);
        dishService = mock(IDishService.class);
        comboTableSupport = mock(ComboTableSupport.class);
        when(comboTableSupport.hasShopIdColumn()).thenReturn(true);

        ReflectionTestUtils.setField(comboMealService, "comboMapper", comboMapper);
        ReflectionTestUtils.setField(comboMealService, "comboFixedItemMapper", comboFixedItemMapper);
        ReflectionTestUtils.setField(comboMealService, "comboGroupMapper", comboGroupMapper);
        ReflectionTestUtils.setField(comboMealService, "comboGroupItemMapper", comboGroupItemMapper);
        ReflectionTestUtils.setField(comboMealService, "dishService", dishService);
        ReflectionTestUtils.setField(comboMealService, "comboTableSupport", comboTableSupport);
        ReflectionTestUtils.setField(comboMealService, "objectMapper", new ObjectMapper());

        Dish dish = new Dish();
        dish.setId(10);
        dish.setName("套餐主菜");
        when(dishService.getById(10)).thenReturn(dish);
    }

    @Test
    void saveComboDefinition_updatesExistingComboAndCleansChildItemsWithoutDeletingParent() {
        Combo existing = new Combo();
        existing.setId(88L);
        existing.setDish_id(10);
        existing.setShop_id(0);

        when(comboMapper.selectOne(any())).thenReturn(existing);

        ComboGroup g1 = new ComboGroup();
        g1.setId(101L);
        g1.setCombo_id(88L);
        when(comboGroupMapper.selectList(any())).thenReturn(Collections.singletonList(g1));

        List<Map<String, Object>> fixedItems = new ArrayList<>();
        Map<String, Object> f1 = new HashMap<>();
        f1.put("componentDishId", 201);
        f1.put("qtyPerCombo", 1);
        fixedItems.add(f1);

        List<Map<String, Object>> groups = new ArrayList<>();
        Map<String, Object> gRow = new HashMap<>();
        gRow.put("groupKey", "drinks");
        gRow.put("title", "饮料任选");
        List<Map<String, Object>> gItems = new ArrayList<>();
        Map<String, Object> gi1 = new HashMap<>();
        gi1.put("componentDishId", 301);
        gi1.put("extraPrice", 0.0);
        gItems.add(gi1);
        gRow.put("items", gItems);
        groups.add(gRow);

        Map<String, Object> commercial = new HashMap<>();
        commercial.put("limitPerOrder", 2);

        comboMealService.saveComboDefinition(10, 0, "groups", 1, fixedItems, groups, commercial);

        // 1. Must NOT delete existing combo by id
        verify(comboMapper, never()).deleteById(88L);

        // 2. Must delete old group items, old groups, old fixed items in correct order
        verify(comboGroupItemMapper).delete(any());
        verify(comboGroupMapper).delete(any());
        verify(comboFixedItemMapper).delete(any());

        // 3. Must update existing combo in place
        ArgumentCaptor<Combo> updateCaptor = ArgumentCaptor.forClass(Combo.class);
        verify(comboMapper).updateById(updateCaptor.capture());
        assertEquals(88L, updateCaptor.getValue().getId());
        assertEquals(2, updateCaptor.getValue().getLimit_per_order());

        // 4. Must NOT insert a new parent Combo
        verify(comboMapper, never()).insert(any());

        // 5. Must insert child items with combo_id = 88
        ArgumentCaptor<ComboFixedItem> fixedCaptor = ArgumentCaptor.forClass(ComboFixedItem.class);
        verify(comboFixedItemMapper).insert(fixedCaptor.capture());
        assertEquals(88L, fixedCaptor.getValue().getCombo_id());
        assertEquals(201, fixedCaptor.getValue().getComponent_dish_id());
    }

    @Test
    void saveComboDefinition_insertsNewWhenNoneExists() {
        when(comboMapper.selectOne(any())).thenReturn(null);

        doAnswer(invocation -> {
            Combo c = invocation.getArgument(0);
            c.setId(99L);
            return 1;
        }).when(comboMapper).insert(any());

        List<Map<String, Object>> fixedItems = new ArrayList<>();
        Map<String, Object> f1 = new HashMap<>();
        f1.put("componentDishId", 201);
        fixedItems.add(f1);

        comboMealService.saveComboDefinition(10, 2, "fixed", 1, fixedItems, Collections.emptyList(), null);

        verify(comboMapper).insert(any());
        verify(comboMapper, never()).updateById(any());
        verify(comboFixedItemMapper).insert(argThat(item -> item.getCombo_id() == 99L));
    }

    @Test
    void comboTableSupport_detectsAndEnsuresSchema() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ComboTableSupport support = new ComboTableSupport();
        ReflectionTestUtils.setField(support, "jdbcTemplate", jdbc);

        // Missing shop_id column
        when(jdbc.queryForObject(contains("COLUMN_NAME = 'shop_id'"), eq(Integer.class))).thenReturn(0);
        // Has old uk_combo_dish
        when(jdbc.queryForObject(contains("INDEX_NAME = 'uk_combo_dish'"), eq(Integer.class))).thenReturn(1);
        // Missing uk_combo_dish_shop
        when(jdbc.queryForObject(contains("INDEX_NAME = 'uk_combo_dish_shop'"), eq(Integer.class))).thenReturn(0);

        support.ensureSchema();

        assertTrue(support.hasShopIdColumn());
        verify(jdbc).execute(contains("ADD COLUMN `shop_id`"));
        verify(jdbc).execute(contains("DROP INDEX `uk_combo_dish`"));
        verify(jdbc).execute(contains("ADD UNIQUE KEY `uk_combo_dish_shop`"));
    }
}
