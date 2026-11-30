package com.FoodtimeNeo.config;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/** Prevents non-string JSON scalars (numbers, booleans) from being silently coerced into text fields. */
@Configuration(proxyBeanMethods = false)
public class JacksonConfig {
    @Bean
    public JsonMapperBuilderCustomizer strictTextCoercionCustomizer() {
        return JacksonConfig::applyStrictTextCoercion;
    }

    public static void applyStrictTextCoercion(JsonMapper.Builder builder) {
        builder.withCoercionConfig(LogicalType.Textual, config -> config
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail));
    }
}
