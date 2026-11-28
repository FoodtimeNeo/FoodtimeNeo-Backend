package com.FoodtimeNeo.dish.tag;

import com.FoodtimeNeo.common.exception.BusinessException;
import org.springframework.http.HttpStatus;

import java.util.*;

/** Canonical dish tag taxonomy shared across search, smart recommendations, and catalog admin. */
public final class DishTagCatalog {
    public static final int MAX_TAGS_PER_QUERY = 20;
    public static final Map<String, String> DIMENSION_LABELS = Map.of(
            "category", "主食/品类",
            "ingredient", "肉类/食材",
            "method", "做法",
            "style", "饮食偏向");

    private static final List<DishTag> ALL = List.of(
            new DishTag("rice", "米饭/盖饭", "category", "主食/品类", 10),
            new DishTag("noodle", "面食/粉面", "category", "主食/品类", 20),
            new DishTag("western", "西餐/轻食", "category", "主食/品类", 30),
            new DishTag("breakfast", "粥饼/早点", "category", "主食/品类", 40),
            new DishTag("home_dish", "小炒/家常菜", "category", "主食/品类", 50),
            new DishTag("pork", "猪肉", "ingredient", "肉类/食材", 110),
            new DishTag("poultry", "鸡鸭禽类", "ingredient", "肉类/食材", 120),
            new DishTag("beef_lamb", "牛羊肉", "ingredient", "肉类/食材", 130),
            new DishTag("seafood", "鱼虾海鲜", "ingredient", "肉类/食材", 140),
            new DishTag("vegetarian", "素菜/蛋豆", "ingredient", "肉类/食材", 150),
            new DishTag("steamed", "蒸", "method", "做法", 210),
            new DishTag("stewed", "炖/煮/汤", "method", "做法", 220),
            new DishTag("stir_fried", "炒/煎", "method", "做法", 230),
            new DishTag("roasted", "烤", "method", "做法", 240),
            new DishTag("fried", "炸/酥脆", "method", "做法", 250),
            new DishTag("cold_braised", "凉拌/卤", "method", "做法", 260),
            new DishTag("healthy", "健康清淡", "style", "饮食偏向", 310),
            new DishTag("spicy", "香辣/麻辣", "style", "饮食偏向", 320),
            new DishTag("savory", "下饭重口", "style", "饮食偏向", 330));

    private static final Map<String, DishTag> BY_CODE;
    static {
        Map<String, DishTag> map = new LinkedHashMap<>();
        for (DishTag tag : ALL) map.put(tag.code(), tag);
        BY_CODE = Collections.unmodifiableMap(map);
    }

    private DishTagCatalog() { }

    public static List<DishTag> all() { return ALL; }

    public static DishTag find(String code) { return code == null ? null : BY_CODE.get(code); }

    public static String labelOf(String code) {
        DishTag tag = find(code);
        return tag == null ? code : tag.label();
    }

    public static String dimensionLabel(String dimension) {
        return DIMENSION_LABELS.getOrDefault(dimension, dimension);
    }

    /** Validates, deduplicates, and preserves canonical sort order. */
    public static List<String> normalizeCodes(List<String> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        LinkedHashSet<String> valid = new LinkedHashSet<>();
        for (String item : raw) {
            if (item == null || item.isBlank()) continue;
            String code = item.strip().toLowerCase(Locale.ROOT);
            if (!BY_CODE.containsKey(code)) {
                throw new BusinessException("VALIDATION_ERROR", "菜品标签不合法：" + item, HttpStatus.BAD_REQUEST);
            }
            valid.add(code);
        }
        if (valid.size() > MAX_TAGS_PER_QUERY) {
            throw new BusinessException("VALIDATION_ERROR", "一次最多选择" + MAX_TAGS_PER_QUERY + "个标签", HttpStatus.BAD_REQUEST);
        }
        return valid.stream()
                .sorted(Comparator.comparingInt(c -> BY_CODE.get(c).sortOrder()))
                .toList();
    }

    /** Groups normalized tag codes by their taxonomy dimension (OR within dimension, AND across dimensions). */
    public static Map<String, List<String>> groupByDimension(List<String> codes) {
        Map<String, List<String>> groups = new LinkedHashMap<>();
        for (String code : codes) {
            DishTag tag = BY_CODE.get(code);
            if (tag != null) {
                groups.computeIfAbsent(tag.dimension(), k -> new ArrayList<>()).add(code);
            }
        }
        return groups;
    }
}
