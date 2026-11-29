package com.FoodtimeNeo.common.json;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.regex.Pattern;

/** Strict JSON deserializers that reject implicit cross-type coercion on validated input fields. */
public final class StrictJsonDeserializers {
    private static final Pattern CANONICAL_UUID = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private StrictJsonDeserializers() { }

    /** Accepts only JSON number tokens (int or float); rejects strings (including empty strings) and booleans. */
    public static final class StrictBigDecimal extends ValueDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
            JsonToken token = parser.currentToken();
            if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT) {
                return parser.getDecimalValue();
            }
            return (BigDecimal) context.handleUnexpectedToken(BigDecimal.class, parser);
        }
    }

    /** Accepts only exact JSON integer tokens; rejects decimals (e.g. 4.0, 3.5), strings, and booleans. */
    public static final class StrictInteger extends ValueDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
            if (parser.currentToken() == JsonToken.VALUE_NUMBER_INT) {
                return parser.getIntValue();
            }
            return (Integer) context.handleUnexpectedToken(Integer.class, parser);
        }
    }

    /** Accepts only canonical 36-character UUID strings; rejects empty strings (instead of coercing to null) and non-strings. */
    public static final class StrictUuid extends ValueDeserializer<UUID> {
        @Override
        public UUID deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
            if (parser.currentToken() == JsonToken.VALUE_STRING) {
                String value = parser.getString();
                if (value != null && CANONICAL_UUID.matcher(value).matches()) {
                    return UUID.fromString(value);
                }
            }
            return (UUID) context.handleUnexpectedToken(UUID.class, parser);
        }
    }
}
