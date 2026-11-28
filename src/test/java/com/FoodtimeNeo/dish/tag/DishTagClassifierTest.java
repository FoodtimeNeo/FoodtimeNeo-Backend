package com.FoodtimeNeo.dish.tag;

import com.FoodtimeNeo.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.*;

class DishTagClassifierTest {
    @Test
    void avoidsFishFalsePositiveOnYuxiangDishes() {
        List<String> tags = DishTagClassifier.classify("鱼香肉丝盖浇饭", "微辣下饭", "家常风味");
        assertThat(tags).contains("rice", "pork", "spicy", "savory").doesNotContain("seafood", "vegetarian");
    }

    @Test
    void classifiesVegetarianAndHealthyWithoutMeatOrFrying() {
        List<String> tags = DishTagClassifier.classify("清炒小白菜", "少油爽口", "家常自选");
        assertThat(tags).contains("home_dish", "vegetarian", "stir_fried", "healthy")
                .doesNotContain("pork", "poultry", "beef_lamb", "seafood", "fried");
    }

    @Test
    void excludesHealthyWhenDishIsFried() {
        List<String> tags = DishTagClassifier.classify("香脆炸鸡排沙拉", "外酥里嫩", "西式简餐");
        assertThat(tags).contains("western", "poultry", "fried").doesNotContain("healthy", "vegetarian");
    }

    @Test
    void classifiesNoodleBeefAndStewedMethod() {
        List<String> tags = DishTagClassifier.classify("红烧牛肉拉面", "慢炖浓汤", "兰州拉面");
        assertThat(tags).contains("noodle", "beef_lamb", "stewed", "savory")
                .doesNotContain("vegetarian", "pork");
    }

    @Test
    void classifiesSteamedSeafoodProperly() {
        List<String> tags = DishTagClassifier.classify("清蒸鲈鱼", "原汁原味鲜嫩", "蒸菜档口");
        assertThat(tags).contains("seafood", "steamed", "healthy", "home_dish")
                .doesNotContain("vegetarian");
    }

    @Test
    void classifiesBreakfastAndRoastedItems() {
        assertThat(DishTagClassifier.classify("现磨豆浆配肉包", "", "早餐窗口"))
                .contains("breakfast", "pork");
        assertThat(DishTagClassifier.classify("奥尔良烤鸡腿饭", "", "铁板烤肉"))
                .contains("rice", "poultry", "roasted");
    }

    @Test
    void fallsBackToHomeDishWhenNoCategoryMatches() {
        List<String> tags = DishTagClassifier.classify("秘制招牌小菜", "今日特供", "一号窗口");
        assertThat(tags).contains("home_dish");
    }

    @Test
    void prioritizesDishCategoryOverStallNameAndOnlyInheritsSingleSpecialtyStall() {
        // 干炒牛河 in a mixed fried-rice/grilled-fish stall should be noodle, NOT rice
        assertThat(DishTagClassifier.classify("干炒牛河", "", "云南菌菇炒饭·烤鱼"))
                .contains("noodle", "beef_lamb", "stir_fried")
                .doesNotContain("rice");
        // Home stir-fry in a mixed stall should stay home_dish, NOT inherit rice
        assertThat(DishTagClassifier.classify("外婆菜炒鸡蛋", "", "云南菌菇炒饭·烤鱼"))
                .contains("home_dish", "stir_fried")
                .doesNotContain("rice");
        // Ambiguous item in a single-specialty bibimbap stall inherits rice
        assertThat(DishTagClassifier.classify("香汁肥牛", "", "玖灵猫土豆泥拌饭"))
                .contains("rice", "beef_lamb");
    }

    @Test
    void catalogRejectsUnknownTagsAndDeduplicatesInCanonicalOrder() {
        assertThat(DishTagCatalog.normalizeCodes(List.of("spicy", "rice", "RICE")))
                .containsExactly("rice", "spicy");
        assertThatThrownBy(() -> DishTagCatalog.normalizeCodes(List.of("unknown_tag")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("VALIDATION_ERROR");
                    assertThat(e.getStatus().value()).isEqualTo(400);
                });
    }
}
