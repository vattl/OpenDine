package com.lanf.saas.operations;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

public class SaasAiAgentConsoleServiceTest {

    private JdbcTemplate jdbc;
    private AgentSkillRegistry skillRegistry;
    private SaasAiAgentConsoleService service;

    @BeforeEach
    public void setUp() {
        jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString())).thenReturn(Collections.emptyList());
        skillRegistry = new AgentSkillRegistry();
        skillRegistry.setJdbcForTest(jdbc);
        service = new SaasAiAgentConsoleService(jdbc, skillRegistry);
    }

    @Test
    public void testRouteSimulationHitsPrepAndSkipsOrdinary() {
        Map<String, Object> prepRes = service.testSkillRoute("明天周末怎么备货？算一下安全库存", Collections.emptyList());
        assertEquals(true, prepRes.get("willLoadSkill"));
        assertEquals(1, prepRes.get("matchedCount"));

        Map<String, Object> revRes = service.testSkillRoute("今天营业额多少钱", Collections.singletonList("report.overview.read"));
        assertEquals(false, revRes.get("willLoadSkill"));
        assertEquals(0, revRes.get("matchedCount"));
    }

    @Test
    public void testUploadMarkdownAndZipSkillValidatesAndPersists() throws Exception {
        String md = "---\nname: menu-pricing-coach\ndescription: 菜单定价与毛利诊断方法论\n---\n# Menu Pricing\nUse contribution margin.";
        when(jdbc.update(contains("INSERT INTO saas_ai_skill"),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);
        service.uploadSkillFile("menu-pricing-coach.md", md.getBytes(StandardCharsets.UTF_8), null, 1);
        verify(jdbc, times(1)).update(contains("INSERT INTO saas_ai_skill"),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        // ZIP package (ClawHub style)
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("_meta.json"));
            zos.write("{\"slug\":\"promo-lift-calc\",\"version\":\"1.2.0\",\"ownerId\":\"clawhub\"}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("SKILL.md"));
            zos.write("# Promo Lift\nCalculate promotional elasticity.".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        service.uploadSkillFile("promo-lift-calc.zip", baos.toByteArray(), null, 1);
        verify(jdbc, times(2)).update(contains("INSERT INTO saas_ai_skill"),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any());

        // Unsupported file extension rejected
        assertThrows(IllegalArgumentException.class, () ->
                service.uploadSkillFile("evil.exe", "abc".getBytes(StandardCharsets.UTF_8), null, 1));
    }

    @Test
    public void testListAndToggleCapabilities() {
        List<Map<String, Object>> caps = service.listCapabilities();
        assertTrue(caps.size() >= 15);
        assertTrue(caps.stream().anyMatch(c -> "skill.load.read".equals(c.get("actionId"))));
        assertTrue(caps.stream().anyMatch(c -> "prep.forecast.read".equals(c.get("actionId"))));

        when(jdbc.update(contains("UPDATE saas_ai_capability_release"), any(), any(), any(), any())).thenReturn(1);
        Map<String, Object> toggled = service.toggleCapability("prep.forecast.read", false);
        assertEquals("DISABLED", toggled.get("status"));
        assertEquals(false, toggled.get("enabled"));
    }

    @Test
    public void testSaveMcpServerValidatesUrl() {
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("serverCode", "bad-mcp");
        bad.put("endpointUrl", "file:///etc/passwd");
        assertThrows(IllegalArgumentException.class, () -> service.saveMcpServer(bad, 1));

        Map<String, Object> good = new LinkedHashMap<>();
        good.put("serverCode", "weather-mcp");
        good.put("name", "Weather MCP");
        good.put("protocol", "STREAMABLE_HTTP");
        good.put("endpointUrl", "https://mcp.example.com/v1");
        good.put("authType", "NONE");
        when(jdbc.update(contains("INSERT INTO saas_ai_mcp_server"),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        service.saveMcpServer(good, 1);
        verify(jdbc, times(1)).update(contains("INSERT INTO saas_ai_mcp_server"),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any());
    }
}
