package com.lanf.saas.operations;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.lanf.common.ApiException;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

final class OperationJson {
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final TypeReference<Map<String,Object>> MAP = new TypeReference<Map<String,Object>>() {};
    private OperationJson() {}

    static String encode(Object value) {
        try { return MAPPER.writeValueAsString(value); }
        catch (java.io.IOException e) { throw new IllegalStateException("Cannot encode operation", e); }
    }

    static Map<String,Object> decode(String json) {
        try { return MAPPER.readValue(json, MAP); }
        catch (java.io.IOException e) { throw new IllegalStateException("Cannot decode stored operation", e); }
    }

    static Map<String,Object> fields(Object... pairs) {
        Map<String,Object> values = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put((String)pairs[i], pairs[i+1]);
        return values;
    }

    static void only(Map<String,Object> body, String... keys) {
        if (body == null || !Arrays.asList(keys).containsAll(body.keySet())) throw invalid("请求字段有误");
    }

    static String text(Map<String,Object> body, String name, int max) {
        Object value = body.get(name);
        if (!(value instanceof String) || ((String)value).trim().isEmpty() || ((String)value).length() > max)
            throw invalid(name + " 格式有误");
        return (String)value;
    }

    static int integer(Map<String,Object> body, String name, int minimum) {
        Object value = body.get(name);
        if (!(value instanceof Integer || value instanceof Long) || ((Number)value).longValue() < minimum
                || ((Number)value).longValue() > Integer.MAX_VALUE) throw invalid(name + " 必须是有效整数");
        return ((Number)value).intValue();
    }

    @SuppressWarnings("unchecked")
    static Map<String,Object> object(Object raw) {
        if (!(raw instanceof Map)) throw invalid("需要 JSON 对象");
        return (Map<String,Object>)raw;
    }

    static ApiException invalid(String message) { return new ApiException(400, "OPERATION_INVALID", message); }
    static ApiException conflict(String message) { return new ApiException(409, "OPERATION_CONFLICT", message); }
    static ApiException missing() { return new ApiException(404, "OPERATION_NOT_FOUND", "记录不存在或无权访问"); }
}
