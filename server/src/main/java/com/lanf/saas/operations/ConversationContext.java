package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;

/** Retains validated business IDs, numbers, dates and closed enums. Free text never crosses turns. */
final class ConversationContext {
    static ObjectNode compact(ObjectNode tool, JsonNode args) {
        ObjectNode state = MerchantModelAdapter.JSON.createObjectNode();
        state.put("actionId",tool.path("actionId").asText()).put("version",tool.path("version").asInt());
        state.set("arguments",minimal(tool.path("inputSchema"),args));
        return state;
    }
    private static JsonNode minimal(JsonNode schema, JsonNode value) {
        if (value.isObject()) {
            ObjectNode result=MerchantModelAdapter.JSON.createObjectNode();
            Iterator<Map.Entry<String,JsonNode>> fields=value.fields();
            while (fields.hasNext()) {
                Map.Entry<String,JsonNode> field=fields.next();
                JsonNode property=schema.path("properties").get(field.getKey());
                if (property==null) continue;
                JsonNode safe=minimal(property,field.getValue());
                if (safe!=null) result.set(field.getKey(),safe);
            }
            return result;
        }
        if (value.isArray()) {
            ArrayNode result=MerchantModelAdapter.JSON.createArrayNode();
            for (JsonNode item:value) {
                JsonNode safe=minimal(schema.path("items"),item);
                if (safe!=null) result.add(safe);
            }
            return result;
        }
        if (value.isNumber() || value.isBoolean()) return value;
        if (schema.has("enum") || Arrays.asList("date","date-time","local-date-time").contains(schema.path("format").asText()))
            return value;
        return null;
    }
    static ObjectNode allowedState(Iterable<ObjectNode> allowed, JsonNode stored) {
        if (stored==null || !stored.path("arguments").isObject()) return null;
        for (ObjectNode tool:allowed) {
            if (!tool.path("actionId").equals(stored.path("actionId")) || !tool.path("version").equals(stored.path("version"))) continue;
            if (CandidateValidator.check(tool.path("inputSchema"),stored.get("arguments"))==CandidateValidator.Result.INVALID) return null;
            return compact(tool,stored.get("arguments"));
        }
        return null;
    }
    private ConversationContext() { }
}
