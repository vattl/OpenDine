package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

final class CapabilitySpec {
    // Reviewing a new manifest and extending this allowlist are separate from activating a store.
    static final Map<String, CapabilitySpec> DEPLOYED = loadIds(Arrays.asList(
            "store.profile.read", "purchase.create", "expense.create",
            "product.price.update", "payment.channel.update", "inventory.adjustDishStock",
            "staff.scheduleShift", "marketing.createDraft", "dish.aiProfile.batchSet"));
    static final Map<String, CapabilitySpec> READ_EXTENSIONS = loadIds(Arrays.asList(
            "report.overview.read", "daily.close.read", "dish.catalog.search", "dish.aiProfile.read",
            "inventory.stock.read", "report.topDishes.read", "order.recent.read",
            "weather.forecast.read", "map.poi.search",
            "prep.forecast.read", "member.summary.read", "table.live.read", "skill.load.read"));
    static final Map<String, CapabilitySpec> ALL_DEPLOYED = combine(DEPLOYED, READ_EXTENSIONS);
    private final ObjectNode manifest;
    final String fingerprint;

    private CapabilitySpec(ObjectNode manifest, ObjectMapper mapper) throws IOException, NoSuchAlgorithmException {
        this.manifest = manifest;
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(manifest));
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest) hex.append(String.format("%02x", b));
        fingerprint = hex.toString();
    }

    static CapabilitySpec find(String actionId) {
        return actionId == null ? null : ALL_DEPLOYED.get(actionId);
    }

    private static Map<String, CapabilitySpec> loadIds(java.util.List<String> ids) {
        ObjectMapper mapper = new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        Map<String, CapabilitySpec> approved = new LinkedHashMap<>();
        for (String id : ids) {
            ClassPathResource resource = new ClassPathResource("saas-v21-capabilities/" + id + ".json");
            try (InputStream input = resource.getInputStream()) {
                ObjectNode data = (ObjectNode) mapper.readTree(input);
                CapabilitySpec candidate = new CapabilitySpec(data, mapper);
                if (!id.equals(candidate.text("actionId"))) throw new IllegalStateException("Manifest ID mismatch");
                approved.put(id, candidate);
            } catch (IOException | NoSuchAlgorithmException e) {
                throw new IllegalStateException("Cannot load capability " + id, e);
            }
        }
        return Collections.unmodifiableMap(approved);
    }

    private static Map<String, CapabilitySpec> combine(Map<String, CapabilitySpec> base, Map<String, CapabilitySpec> extra) {
        Map<String, CapabilitySpec> merged = new LinkedHashMap<>(base);
        merged.putAll(extra);
        return Collections.unmodifiableMap(merged);
    }

    String text(String field) { return manifest.path(field).asText(); }
    int version() { return manifest.path("version").asInt(); }
    boolean autoExecute() { return manifest.path("autoExecute").asBoolean(false); }
    boolean accepts(String list, String value) {
        for (JsonNode item : manifest.path(list)) if (item.asText().equals(value)) return true;
        return false;
    }
    ObjectNode view() {
        ObjectNode copy = manifest.deepCopy();
        copy.remove(Arrays.asList("roles", "executorKey", "preconditions", "permission", "entitlement"));
        return copy;
    }
    JsonNode schema() { return manifest.get("inputSchema").deepCopy(); }
}
