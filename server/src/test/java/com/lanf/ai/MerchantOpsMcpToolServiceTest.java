package com.lanf.ai;

import com.lanf.ai.dto.AiMenuSnapshotDTO;
import com.lanf.ai.dto.AiMenuSnapshotDTO.AiMenuItemDTO;
import com.lanf.ai.dto.DinerMemberDTO;
import com.lanf.ai.service.IAiMenuAdapterService;
import com.lanf.ai.service.impl.AiMcpToolServiceImpl;
import com.lanf.ai.solver.LexicographicalMealSolver;
import com.lanf.ai.solver.SolverInput;
import com.lanf.ai.solver.SolverResult;
import com.lanf.common.ApiException;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.MockitoAnnotations;

import java.util.*;

/**
 * B端智能经营参谋助手与供应链调度 MCP 工具集单元测试 (WI-080)
 * 验证 5 大开源方法论与生产红线 (T8~T12, 试点门店 shop_id=3, 整数分 *_fen, 双阶段提交, 烤台泄洪)
 */
public class MerchantOpsMcpToolServiceTest {

    @InjectMocks
    private AiMcpToolServiceImpl mcpToolService;

    @Mock
    private IAiMenuAdapterService menuAdapterService;

    @Mock
    private com.lanf.ai.mapper.StoreSolverStrategyConfigMapper strategyConfigMapper;

    private LexicographicalMealSolver solver;
    private List<AiMenuItemDTO> mockMenu;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        com.lanf.ai.service.McpMerchantGuard guard=McpTestAuthority.open();
        org.springframework.test.util.ReflectionTestUtils.setField(mcpToolService,"merchantGuard",guard);
        org.springframework.test.util.ReflectionTestUtils.setField(mcpToolService,"strategyCommands",new com.lanf.ai.service.McpStrategyCommandService(
            Mockito.mock(org.springframework.jdbc.core.JdbcTemplate.class),Mockito.mock(com.lanf.access.service.ApprovalService.class),guard));
        solver = new LexicographicalMealSolver();
        mockMenu = new ArrayList<>();

        // 1. 牛肉串 (慢烤 skewer, 4元/串, 成本1.95元, 月销4200串)
        AiMenuItemDTO beef = new AiMenuItemDTO();
        beef.setDish_id(101);
        beef.setName("齐齐哈尔大片牛肉串");
        beef.setPrice_fen(400);
        beef.setFactory_amortized_cost_fen(195);
        beef.setMonthlysale(4200);
        beef.setCategory_group("skewer");
        beef.setPrep_station("GRILL_SLOW");
        beef.setCharcoal_grill_seconds(90);
        beef.setActive(true);
        beef.setSold_out(false);
        beef.setNon_spicy_available(true);
        mockMenu.add(beef);

        // 2. 羊肉串 (慢烤 skewer, 4元/串, 成本1.90元, 月销4500串)
        AiMenuItemDTO mutton = new AiMenuItemDTO();
        mutton.setDish_id(102);
        mutton.setName("呼伦贝尔鲜切羊肉串");
        mutton.setPrice_fen(400);
        mutton.setFactory_amortized_cost_fen(190);
        mutton.setMonthlysale(4500);
        mutton.setCategory_group("skewer");
        mutton.setPrep_station("GRILL_SLOW");
        mutton.setCharcoal_grill_seconds(90);
        mutton.setActive(true);
        mutton.setSold_out(false);
        mutton.setNon_spicy_available(true);
        mockMenu.add(mutton);

        // 3. 沈阳大鸡架 (预熟快烤 skewer, 16元/份, 成本4.80元, 月销950份)
        AiMenuItemDTO chicken = new AiMenuItemDTO();
        chicken.setDish_id(103);
        chicken.setName("秘制炭烤沈阳大鸡架");
        chicken.setPrice_fen(1600);
        chicken.setFactory_amortized_cost_fen(480);
        chicken.setMonthlysale(950);
        chicken.setCategory_group("skewer");
        chicken.setPrep_station("GRILL_FAST");
        chicken.setCharcoal_grill_seconds(30);
        chicken.setActive(true);
        chicken.setSold_out(false);
        chicken.setNon_spicy_available(true);
        mockMenu.add(chicken);

        // 4. 锡纸酸菜五花肉 (免烤电磁炉 side_dish, 26元/份, 成本6.80元, 月销620份)
        AiMenuItemDTO foil = new AiMenuItemDTO();
        foil.setDish_id(201);
        foil.setName("锡纸酸菜五花肉");
        foil.setPrice_fen(2600);
        foil.setFactory_amortized_cost_fen(680);
        foil.setMonthlysale(620);
        foil.setCategory_group("side_dish");
        foil.setPrep_station("FOIL_POT");
        foil.setCharcoal_grill_seconds(0);
        foil.setActive(true);
        foil.setSold_out(false);
        foil.setNon_spicy_available(true);
        mockMenu.add(foil);

        // 5. 东北麻酱大拉皮 (3分钟极速凉菜 side_dish, 18元/份, 成本3.60元, 月销310份)
        AiMenuItemDTO lapi = new AiMenuItemDTO();
        lapi.setDish_id(203);
        lapi.setName("东北麻酱大拉皮");
        lapi.setPrice_fen(1800);
        lapi.setFactory_amortized_cost_fen(360);
        lapi.setMonthlysale(310);
        lapi.setCategory_group("side_dish");
        lapi.setPrep_station("COLD_DRINK");
        lapi.setCharcoal_grill_seconds(0);
        lapi.setActive(true);
        lapi.setSold_out(false);
        lapi.setNon_spicy_available(true);
        mockMenu.add(lapi);

        // 6. 大窑嘉宾 (3分钟极速酒水 beverage, 7元/瓶, 成本2.20元, 月销1500瓶)
        AiMenuItemDTO dayao = new AiMenuItemDTO();
        dayao.setDish_id(301);
        dayao.setName("大窑嘉宾(520ml)");
        dayao.setPrice_fen(700);
        dayao.setFactory_amortized_cost_fen(220);
        dayao.setMonthlysale(1500);
        dayao.setCategory_group("beverage");
        dayao.setPrep_station("COLD_DRINK");
        dayao.setCharcoal_grill_seconds(0);
        dayao.setActive(true);
        dayao.setSold_out(false);
        dayao.setNon_spicy_available(true);
        mockMenu.add(dayao);

        AiMenuSnapshotDTO snapshot = new AiMenuSnapshotDTO();
        snapshot.setShop_id(3);
        snapshot.setMenu_version("v_test_snapshot");
        snapshot.setItems(mockMenu);
        Mockito.when(menuAdapterService.getStoreMenuSnapshot(3)).thenReturn(snapshot);
    }

    @org.junit.After public void cleanupAuthority(){McpTestAuthority.close();}

    @Test
    public void testPilotStoreInvariantFailsNonPilotShop() {
        try {
            mcpToolService.executeTool("get_store_operation_metrics", Collections.singletonMap("shop_id", 99));
            Assert.fail("Expected ApiException for non-pilot shop");
        } catch (ApiException e) {
            Assert.assertEquals(403, e.getHttpStatus());
            Assert.assertEquals("MCP_SHOP_MISMATCH", e.getErrorCode());
        }
    }

    // WI110 intentionally replaces the WI080 sample-as-production assertion.
    @Test
    public void testGetStoreOperationMetrics() {
        Map<String, Object> res = mcpToolService.executeTool("get_store_operation_metrics", Collections.singletonMap("shop_id", 3));
        Assert.assertEquals("UNKNOWN", res.get("status"));
        Assert.assertEquals("UNAVAILABLE", res.get("source"));
        Assert.assertEquals("NONE", res.get("completeness"));
        Assert.assertNull(res.get("period"));
    }

    // WI110 intentionally replaces the WI080 sample-as-production assertion.
    @Test
    public void testAnalyzeMenuProfitMatrix() {
        Map<String, Object> res = mcpToolService.executeTool("analyze_menu_profit_matrix", Collections.singletonMap("shop_id", 3));
        Assert.assertEquals("UNKNOWN", res.get("status"));
        Assert.assertEquals("UNAVAILABLE", res.get("source"));
        Assert.assertEquals("NONE", res.get("completeness"));
        Assert.assertNull(res.get("period"));
    }

    // WI110 intentionally replaces the WI080 sample-as-production assertion.
    @Test
    public void testGetKdsLoadAndBottleneck() {
        Map<String, Object> res = mcpToolService.executeTool("get_kds_load_and_bottleneck", Collections.singletonMap("shop_id", 3));
        Assert.assertEquals("UNKNOWN", res.get("status"));
        Assert.assertEquals("UNAVAILABLE", res.get("source"));
        Assert.assertEquals("NONE", res.get("completeness"));
        Assert.assertNull(res.get("period"));
    }

    @Test
    public void testManagerConfirmationCannotReplaceStrictCommandApproval() {
        Map<String,Object> args=new HashMap<>();args.put("shop_id",3);args.put("solver_mode","RELIEVE_GRILL");
        args.put("manager_confirmed",true);args.put("idempotency_key","boolean-only");
        ApiException denied=Assert.assertThrows(ApiException.class,()->mcpToolService.executeTool("apply_profit_boost_strategy",args));
        Assert.assertEquals("MCP_INVALID_ARGUMENT",denied.getErrorCode());
        Mockito.verifyNoInteractions(strategyConfigMapper);
    }

    // WI110 intentionally replaces the WI080 sample-as-production assertion.
    @Test
    public void testCalcFactorySupplyPlan() {
        Map<String, Object> res = mcpToolService.executeTool("calc_factory_supply_plan", Collections.singletonMap("shop_id", 3));
        Assert.assertEquals("UNKNOWN", res.get("status"));
        Assert.assertEquals("UNAVAILABLE", res.get("source"));
        Assert.assertEquals("NONE", res.get("completeness"));
        Assert.assertNull(res.get("period"));
    }

    @Test
    public void testSolverRelieveGrillCongestion() {
        SolverInput input = new SolverInput();
        input.setParty_size(4);
        input.setBudget_fen(16000); // 160元
        input.setStrategy("relieve_grill");
        input.setCurrent_grill_backlog_skewers(420); // 超过300串警戒线
        input.setMenu_items(mockMenu);

        List<DinerMemberDTO> members = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            DinerMemberDTO m = new DinerMemberDTO();
            m.setDiner_id("P" + i);
            m.setIs_non_spicy(i == 1); // P1免辣
            members.add(m);
        }
        input.setMembers(members);

        SolverResult result = solver.solve(input);
        Assert.assertTrue(result.isFeasible());
        Assert.assertTrue(result.getPrice_total_fen() <= 16000);

        // 验证烤台泄洪策略注入：必须包含 3分钟凉菜(COLD_DRINK) 或 5分钟电磁炉副菜(FOIL_POT)
        boolean hasColdDrinkOrFoil = result.getLine_items().stream().anyMatch(
                it -> it.getName().contains("拉皮") || it.getName().contains("五花肉") || it.getName().contains("大窑")
        );
        Assert.assertTrue("泄洪模式必须注入极速上桌副菜以分流炭烤压力", hasColdDrinkOrFoil);
    }
}
