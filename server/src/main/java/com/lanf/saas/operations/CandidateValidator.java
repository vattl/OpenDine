package com.lanf.saas.operations;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Iterator;
import java.util.Map;

/** Only accepts the bounded, closed JSON Schema subset used in the code-reviewed manifests. */
final class CandidateValidator {
    enum Result { VALID, MISSING, INVALID }

    static Result check(JsonNode schema, JsonNode value) {
        if (value == null || value.isNull()) return Result.INVALID;
        JsonNode forbidden = schema.path("not").get("const");
        if (forbidden != null && (forbidden.equals(value) || (forbidden.isNumber() && value.isNumber()
                && forbidden.decimalValue().compareTo(value.decimalValue()) == 0))) return Result.INVALID;
        if (schema.has("enum")) {
            boolean found = false;
            for (JsonNode choice : schema.get("enum")) found |= choice.equals(value);
            if (!found) return Result.INVALID;
        }
        switch (schema.path("type").asText()) {
            case "object":
                if (!value.isObject()) return Result.INVALID;
                boolean missing = false;
                Iterator<Map.Entry<String, JsonNode>> fields = value.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    JsonNode property = schema.path("properties").get(field.getKey());
                    if (property == null) return Result.INVALID;
                    Result checked = check(property, field.getValue());
                    if (checked == Result.INVALID) return checked;
                    missing |= checked == Result.MISSING;
                }
                for (JsonNode required : schema.path("required"))
                    missing |= !value.has(required.asText());
                return missing ? Result.MISSING : Result.VALID;
            case "array":
                if (!value.isArray() || value.size() < schema.path("minItems").asInt()
                        || value.size() > schema.path("maxItems").asInt()) return Result.INVALID;
                Result result = Result.VALID;
                for (JsonNode item : value) {
                    Result checked = check(schema.path("items"), item);
                    if (checked == Result.INVALID) return checked;
                    if (checked == Result.MISSING) result = checked;
                }
                return result;
            case "string":
                if (!value.isTextual()) return Result.INVALID;
                String text = value.textValue();
                int length = text.codePointCount(0, text.length());
                if (length < schema.path("minLength").asInt() || length > schema.path("maxLength").asInt(Integer.MAX_VALUE))
                    return Result.INVALID;
                try {
                    switch (schema.path("format").asText()) {
                        case "date": LocalDate.parse(text); break;
                        case "date-time": OffsetDateTime.parse(text); break;
                        case "local-date-time": LocalDateTime.parse(text); break;
                        default: break;
                    }
                } catch (DateTimeParseException e) { return Result.INVALID; }
                return Result.VALID;
            case "integer":
                if (!value.isIntegralNumber()) return Result.INVALID;
                return inRange(schema, value);
            case "boolean":
                return value.isBoolean() ? Result.VALID : Result.INVALID;
            case "number":
                if (!value.isNumber() || !Double.isFinite(value.doubleValue())) return Result.INVALID;
                return inRange(schema, value);
            default:
                return Result.INVALID;
        }
    }

    private static Result inRange(JsonNode schema, JsonNode value) {
        return value.decimalValue().compareTo(schema.path("minimum").decimalValue()) >= 0
                && value.decimalValue().compareTo(schema.path("maximum").decimalValue()) <= 0
                ? Result.VALID : Result.INVALID;
    }

    private CandidateValidator() { }
}
