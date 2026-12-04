package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class AgentSkillRegistryTest {

    @Test
    public void loadsInventoryDemandPlanningCatalogAndSections() {
        AgentSkillRegistry registry = new AgentSkillRegistry();
        assertFalse(registry.isEmpty(), "Skill library should load inventory-demand-planning");

        List<Map<String, Object>> catalog = registry.listCatalog();
        assertTrue(catalog.stream().anyMatch(m -> "inventory-demand-planning".equals(m.get("skillId"))));

        String compactHint = registry.buildCompactCatalogHint();
        assertTrue(compactHint.contains("inventory-demand-planning"));
        assertTrue(compactHint.length() < 600, "Catalog hint must stay compact and never inline full SKILL.md");

        Map<String, Object> core = registry.loadSkillSection("inventory-demand-planning", "core");
        assertNotNull(core);
        assertEquals("1.0.0", core.get("version"));
        assertEquals("core", core.get("section"));
        assertTrue(core.get("content").toString().length() > 500);

        Map<String, Object> frameworks = registry.loadSkillSection("inventory-demand-planning", "frameworks");
        assertNotNull(frameworks);
        assertEquals("frameworks", frameworks.get("section"));
        assertTrue(frameworks.get("content").toString().length() > 500);

        assertNull(registry.loadSkillSection("../etc/passwd", "core"));
        assertNull(registry.loadSkillSection("nonexistent-skill", "core"));
    }

    @Test
    public void smartIntentMatchingTriggersOnlyOnDemand() {
        AgentSkillRegistry registry = new AgentSkillRegistry();

        // Prep / replenishment / demand forecast queries MUST trigger inventory-demand-planning
        assertEquals(Collections.singletonList("inventory-demand-planning"),
                registry.matchForIntent("明天周末怎么备货？帮我算下采购量", Collections.emptyList()));
        assertEquals(Collections.singletonList("inventory-demand-planning"),
                registry.matchForIntent("帮我核算核心肉类的安全库存和补货点", Collections.emptyList()));
        assertEquals(Collections.singletonList("inventory-demand-planning"),
                registry.matchForIntent("帮我看看明天卖多少", Collections.singletonList("prep.forecast.read")));

        // Ordinary queries MUST NOT load inventory-demand-planning (zero token waste)
        assertTrue(registry.matchForIntent("今天营业额多少钱", Collections.singletonList("report.overview.read")).isEmpty());
        assertTrue(registry.matchForIntent("现在还有几张空桌", Collections.singletonList("table.live.read")).isEmpty());
        assertTrue(registry.matchForIntent("查一下最近5笔订单", Collections.singletonList("order.recent.read")).isEmpty());
        assertTrue(registry.matchForIntent("把招牌牛肉面改成32元", Collections.singletonList("product.price.update")).isEmpty());
    }

    @Test
    public void skillLoadCapabilityManifestIsDeployed() {
        CapabilitySpec spec = CapabilitySpec.find("skill.load.read");
        assertNotNull(spec, "skill.load.read must be registered in CapabilitySpec.READ_EXTENSIONS");
        assertEquals("READ", spec.text("risk"));
        assertEquals("merchantReadQueryService", spec.text("executorKey"));

        ObjectNode validArgs = MerchantModelAdapter.JSON.createObjectNode()
                .put("skillId", "inventory-demand-planning")
                .put("section", "core");
        assertEquals(CandidateValidator.Result.VALID, CandidateValidator.check(spec.schema(), validArgs));
    }
}
