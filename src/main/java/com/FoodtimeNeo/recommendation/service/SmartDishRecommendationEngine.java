package com.FoodtimeNeo.recommendation.service;

import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.dish.service.DishSearchService;
import com.FoodtimeNeo.dish.tag.DishTagCatalog;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendRequest;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse.RecommendedDish;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Pure, deterministic smart dish recommendation engine.
 * Supports multi-dimension tag matching (OR within same dimension, AND across dimensions),
 * strict excludeTags (忌口 never relaxed), single-portion budget mode, Bayesian quality ranking,
 * seeded variety ("帮我抽一道 / 换一批"), and progressive relaxed fallback when exact matches are empty.
 */
public final class SmartDishRecommendationEngine {
    public static final int DEFAULT_LIMIT = 10;
    public static final int MAX_LIMIT = 30;
    public static final int MAX_EXCLUDE_DISHES = 100;
    private static final int QUALITY_PRIOR = 5;
    private static final double DEFAULT_GLOBAL_AVG = 3.8d;
    private static final Set<String> SORTS = Set.of("match", "price_asc", "rating_desc", "distance");
    private static final Set<String> PORTION_UNITS = Set.of("serving", "bowl");

    private SmartDishRecommendationEngine() { }

    public record Candidate(
            UUID id, String name, BigDecimal price, String priceUnit, String imageUrl,
            UUID stallId, String stallName, UUID diningHallId, String diningHallName,
            BigDecimal averageScore, long reviewCount, Double distanceMeters, List<String> tags) {
        public Candidate { tags = tags == null ? List.of() : List.copyOf(tags); }
    }

    public record NormalizedQuery(
            List<UUID> diningHallIds, BigDecimal minPrice, BigDecimal maxPrice,
            boolean portionOnly, BigDecimal minRating,
            List<String> includeTags, Map<String, List<String>> includeByDimension,
            List<String> excludeTags, Set<UUID> excludeDishIds,
            String sort, Double latitude, Double longitude, int limit, long seed) { }

    public static NormalizedQuery normalize(SmartDishRecommendRequest raw) {
        SmartDishRecommendRequest req = raw == null
                ? new SmartDishRecommendRequest(null, null, null, null, null, null, null, null, null, null, null, null, null)
                : raw;
        var base = DishSearchService.normalize("", req.diningHallIds(), req.minPrice(), req.maxPrice(), req.minRating(), "relevance");
        String sort = req.sort() == null || req.sort().isBlank() ? "match" : req.sort().strip();
        if (!SORTS.contains(sort)) {
            throw new BusinessException("VALIDATION_ERROR", "推荐排序方式不合法", HttpStatus.BAD_REQUEST);
        }
        if ("distance".equals(sort) && (req.latitude() == null || req.longitude() == null)) {
            throw new BusinessException("LOCATION_REQUIRED", "按距离推荐请先获取当前位置", HttpStatus.BAD_REQUEST);
        }
        List<String> includeTags = DishTagCatalog.normalizeCodes(req.includeTags());
        List<String> excludeTags = DishTagCatalog.normalizeCodes(req.excludeTags());
        for (String code : includeTags) {
            if (excludeTags.contains(code)) {
                throw new BusinessException("VALIDATION_ERROR",
                        "不能同时想吃并排除同一标签：" + DishTagCatalog.labelOf(code), HttpStatus.BAD_REQUEST);
            }
        }
        Set<UUID> excludeDishes = new LinkedHashSet<>();
        if (req.excludeDishIds() != null) {
            for (UUID id : req.excludeDishIds()) {
                if (id == null) throw new BusinessException("VALIDATION_ERROR", "排除菜品参数无效", HttpStatus.BAD_REQUEST);
                excludeDishes.add(id);
            }
            if (excludeDishes.size() > MAX_EXCLUDE_DISHES) {
                throw new BusinessException("VALIDATION_ERROR", "单次最多排除" + MAX_EXCLUDE_DISHES + "道已看过菜品", HttpStatus.BAD_REQUEST);
            }
        }
        int limit = req.limit() == null ? DEFAULT_LIMIT : req.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException("VALIDATION_ERROR", "推荐数量须在1到" + MAX_LIMIT + "之间", HttpStatus.BAD_REQUEST);
        }
        long seed = req.seed() == null ? 0L : req.seed();
        return new NormalizedQuery(
                base.diningHallIds(), base.minPrice(), base.maxPrice(),
                Boolean.TRUE.equals(req.portionOnly()), base.minRating(),
                includeTags, DishTagCatalog.groupByDimension(includeTags),
                excludeTags, Collections.unmodifiableSet(excludeDishes),
                sort, req.latitude(), req.longitude(), limit, seed);
    }

    public static SmartDishRecommendResponse recommend(List<Candidate> allCandidates, NormalizedQuery query) {
        // Strict safety filter: never violate hall filter or excludeTags (忌口).
        List<Candidate> eligible = allCandidates.stream()
                .filter(c -> query.diningHallIds().isEmpty() || query.diningHallIds().contains(c.diningHallId()))
                .filter(c -> Collections.disjoint(c.tags(), query.excludeTags()))
                .toList();
        if (eligible.isEmpty()) {
            return new SmartDishRecommendResponse(true, 0, 0, List.of(), null, List.of());
        }

        double globalAvg = computeGlobalAverage(eligible);

        List<Evaluated> exact = new ArrayList<>();
        for (Candidate c : eligible) {
            Evaluated eval = evaluate(c, query, globalAvg);
            if (eval.exact()) exact.add(eval);
        }

        if (!exact.isEmpty()) {
            List<Evaluated> fresh = exact.stream()
                    .filter(e -> !query.excludeDishIds().contains(e.candidate().id()))
                    .toList();
            List<Evaluated> pool = fresh.isEmpty() ? exact : fresh;
            List<RecommendedDish> ranked = rankAndTrim(pool, query, globalAvg);
            RecommendedDish picked = pickSpotlight(ranked, query.seed());
            return new SmartDishRecommendResponse(true, exact.size(), ranked.size(), List.of(), picked, ranked);
        }

        // Exact matches == 0 -> progressive relaxation (never violates excludeTags忌口 or hall restriction).
        BigDecimal relaxedMax = query.maxPrice() == null
                ? null
                : query.maxPrice().multiply(new BigDecimal("1.30")).setScale(2, RoundingMode.HALF_UP);
        List<Evaluated> relaxed = new ArrayList<>();
        for (Candidate c : eligible) {
            Evaluated eval = evaluate(c, query, globalAvg);
            if (relaxedMax != null && c.price() != null && c.price().compareTo(relaxedMax) > 0) continue;
            if (query.minPrice() != null && c.price() != null && c.price().compareTo(query.minPrice()) < 0) continue;
            if (!query.includeByDimension().isEmpty() && eval.matchedDimensions() == 0) continue;
            relaxed.add(eval);
        }
        // If even partial tag match is empty, allow any non-excluded dish in selected halls within soft budget.
        boolean droppedAllTags = false;
        if (relaxed.isEmpty()) {
            droppedAllTags = !query.includeByDimension().isEmpty();
            for (Candidate c : eligible) {
                if (relaxedMax != null && c.price() != null && c.price().compareTo(relaxedMax) > 0) continue;
                relaxed.add(evaluate(c, query, globalAvg));
            }
        }
        if (relaxed.isEmpty()) {
            for (Candidate c : eligible) relaxed.add(evaluate(c, query, globalAvg));
        }

        List<Evaluated> freshRelaxed = relaxed.stream()
                .filter(e -> !query.excludeDishIds().contains(e.candidate().id()))
                .toList();
        List<Evaluated> pool = freshRelaxed.isEmpty() ? relaxed : freshRelaxed;
        List<RecommendedDish> ranked = rankAndTrim(pool, query, globalAvg);
        List<String> hints = buildRelaxedHints(query, ranked, droppedAllTags);
        RecommendedDish picked = pickSpotlight(ranked, query.seed());
        return new SmartDishRecommendResponse(false, 0, ranked.size(), hints, picked, ranked);
    }

    private record Evaluated(
            Candidate candidate, boolean exact, int matchedDimensions, int totalDimensions,
            List<String> matchedTags, List<String> missedRequirements, List<String> reasons,
            double score) { }

    private static Evaluated evaluate(Candidate c, NormalizedQuery q, double globalAvg) {
        Set<String> dishTags = new HashSet<>(c.tags());
        List<String> matchedTags = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        int matchedDims = 0;
        int totalDims = q.includeByDimension().size();

        for (var entry : q.includeByDimension().entrySet()) {
            List<String> hits = entry.getValue().stream().filter(dishTags::contains).toList();
            if (!hits.isEmpty()) {
                matchedDims++;
                matchedTags.addAll(hits);
            } else {
                String wanted = entry.getValue().stream().map(DishTagCatalog::labelOf).reduce((a, b) -> a + "/" + b).orElse("");
                missed.add("未命中" + DishTagCatalog.dimensionLabel(entry.getKey()) + "（" + wanted + "）");
            }
        }

        boolean unitOk = !q.portionOnly() || (c.price() != null && PORTION_UNITS.contains(c.priceUnit()));
        if (!unitOk) {
            missed.add(c.price() == null ? "价格待补" : "非按份/碗计价");
        }

        boolean minPriceOk = q.minPrice() == null
                || (c.price() == null ? !q.portionOnly() : c.price().compareTo(q.minPrice()) >= 0);
        boolean maxPriceOk = q.maxPrice() == null
                || (c.price() == null ? !q.portionOnly() : c.price().compareTo(q.maxPrice()) <= 0);
        if (!minPriceOk && c.price() != null) missed.add("低于最低预算 ¥" + strip(q.minPrice()));
        if (!maxPriceOk && c.price() != null) {
            BigDecimal diff = c.price().subtract(q.maxPrice());
            missed.add("超出预算 ¥" + strip(diff));
        }

        boolean ratingOk = q.minRating() == null
                || (c.averageScore() != null && c.averageScore().compareTo(q.minRating()) >= 0);
        if (!ratingOk) {
            missed.add(c.averageScore() == null ? "暂无评分" : "低于 " + strip(q.minRating()) + "★");
        }

        boolean exact = matchedDims == totalDims && unitOk && minPriceOk && maxPriceOk && ratingOk;

        // Composite score in [0, 1]
        double dimRatio = totalDims == 0 ? 1.0d : (double) matchedDims / totalDims;
        double tagDepth = q.includeTags().isEmpty() ? 0.5d : (double) matchedTags.size() / q.includeTags().size();
        double quality = bayesianQuality(c.reviewCount(), c.averageScore(), globalAvg);
        double budgetFit = budgetFitScore(c.price(), q.minPrice(), q.maxPrice(), unitOk);
        double distBonus = distanceBonus(c.distanceMeters());
        double jitter = q.seed() == 0L ? 0d : stableJitter(q.seed(), c.id()) * 0.045d;

        double rawScore = 0.42d * dimRatio
                + 0.08d * tagDepth
                + 0.24d * quality
                + 0.16d * budgetFit
                + (unitOk ? 0.06d : 0d)
                + (ratingOk ? 0.04d : 0d)
                + distBonus
                + jitter;
        double score = Math.max(0d, Math.min(1d, Math.round(rawScore * 10000d) / 10000d));

        List<String> reasons = buildReasons(c, q, matchedTags, unitOk, maxPriceOk, minPriceOk);
        return new Evaluated(c, exact, matchedDims, totalDims, matchedTags, missed, reasons, score);
    }

    private static List<String> buildReasons(Candidate c, NormalizedQuery q, List<String> matchedTags,
            boolean unitOk, boolean maxPriceOk, boolean minPriceOk) {
        List<String> reasons = new ArrayList<>();
        if (c.price() != null) {
            String unitText = unitLabel(c.priceUnit());
            String priceStr = "¥" + strip(c.price()) + (unitText.isEmpty() ? "" : "/" + unitText);
            if (q.maxPrice() != null && maxPriceOk && minPriceOk && unitOk) {
                reasons.add(priceStr + " · 符合预算");
            } else {
                reasons.add(priceStr);
            }
        }
        if (!matchedTags.isEmpty()) {
            String labels = matchedTags.stream().limit(3).map(DishTagCatalog::labelOf)
                    .reduce((a, b) -> a + " · " + b).orElse("");
            reasons.add("命中：" + labels);
        }
        if (c.averageScore() != null && c.reviewCount() > 0) {
            reasons.add("口碑 " + strip(c.averageScore()) + "★（" + c.reviewCount() + "评）");
        }
        if (c.distanceMeters() != null && Double.isFinite(c.distanceMeters())) {
            reasons.add(c.distanceMeters() < 100 ? "距离 <100m"
                    : c.distanceMeters() < 1000 ? "距离约 " + Math.round(c.distanceMeters() / 10) * 10 + "m"
                    : String.format(Locale.ROOT, "距离约 %.1fkm", c.distanceMeters() / 1000));
        }
        return reasons;
    }

    private static List<String> buildRelaxedHints(NormalizedQuery q, List<RecommendedDish> ranked, boolean droppedAllTags) {
        LinkedHashSet<String> hints = new LinkedHashSet<>();
        if (droppedAllTags) {
            hints.add("当前组合暂无同时命中的菜品，已保留食堂与忌口限制并推荐高口碑菜品");
        } else if (!q.includeByDimension().isEmpty()) {
            hints.add("已优先保留满足大部分偏好的近似菜品");
        }
        if (q.portionOnly() && ranked.stream().anyMatch(d -> d.missedRequirements().stream().anyMatch(m -> m.contains("计价") || m.contains("价格待补")))) {
            hints.add("已放宽“仅按份/碗计价”限制");
        }
        if (q.maxPrice() != null && ranked.stream().anyMatch(d -> d.missedRequirements().stream().anyMatch(m -> m.contains("超出预算")))) {
            hints.add("预算上限适当放宽了约 30%");
        }
        if (q.minRating() != null && ranked.stream().anyMatch(d -> d.missedRequirements().stream().anyMatch(m -> m.contains("暂无评分") || m.contains("低于")))) {
            hints.add("已放宽最低评分门槛");
        }
        if (!q.excludeTags().isEmpty()) {
            hints.add("仍严格遵守你的忌口排除条件");
        }
        return List.copyOf(hints);
    }

    private static List<RecommendedDish> rankAndTrim(List<Evaluated> pool, NormalizedQuery query, double globalAvg) {
        Comparator<Evaluated> comparator = switch (query.sort()) {
            case "price_asc" -> Comparator
                    .<Evaluated, Integer>comparing(e -> e.candidate().price() == null ? 1 : 0)
                    .thenComparing(e -> e.candidate().price(), Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Comparator.comparingDouble(Evaluated::score).reversed())
                    .thenComparing(e -> e.candidate().id());
            case "rating_desc" -> Comparator
                    .<Evaluated, Integer>comparing(e -> e.candidate().averageScore() == null ? 1 : 0)
                    .thenComparing(e -> e.candidate().averageScore(), Comparator.nullsLast(Comparator.reverseOrder()))
                    .thenComparing(Comparator.comparingDouble(Evaluated::score).reversed())
                    .thenComparing(e -> e.candidate().id());
            case "distance" -> Comparator
                    .<Evaluated, Integer>comparing(e -> e.candidate().distanceMeters() == null ? 1 : 0)
                    .thenComparing(e -> e.candidate().distanceMeters(), Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Comparator.comparingDouble(Evaluated::score).reversed())
                    .thenComparing(e -> e.candidate().id());
            default -> Comparator
                    .comparingInt(Evaluated::matchedDimensions).reversed()
                    .thenComparing(Comparator.comparingDouble(Evaluated::score).reversed())
                    .thenComparing(e -> e.candidate().id());
        };
        return pool.stream()
                .sorted(comparator)
                .limit(query.limit())
                .map(e -> new RecommendedDish(
                        e.candidate().id(), e.candidate().name(), e.candidate().price(), e.candidate().priceUnit(),
                        e.candidate().imageUrl(), e.candidate().stallId(), e.candidate().stallName(),
                        e.candidate().diningHallId(), e.candidate().diningHallName(),
                        e.candidate().averageScore(), e.candidate().reviewCount(), e.candidate().distanceMeters(),
                        e.candidate().tags(), e.matchedTags(), e.missedRequirements(), e.reasons(), e.score()))
                .toList();
    }

    private static RecommendedDish pickSpotlight(List<RecommendedDish> ranked, long seed) {
        if (ranked.isEmpty()) return null;
        if (seed == 0L || ranked.size() == 1) return ranked.get(0);
        int topWindow = Math.min(ranked.size(), 5);
        int idx = (int) Math.floorMod(seed, topWindow);
        return ranked.get(idx);
    }

    private static double computeGlobalAverage(List<Candidate> candidates) {
        long totalReviews = candidates.stream().mapToLong(Candidate::reviewCount).sum();
        if (totalReviews == 0L) return DEFAULT_GLOBAL_AVG;
        double weighted = candidates.stream()
                .filter(c -> c.averageScore() != null && c.reviewCount() > 0)
                .mapToDouble(c -> c.reviewCount() * c.averageScore().doubleValue())
                .sum();
        return weighted <= 0d ? DEFAULT_GLOBAL_AVG : weighted / totalReviews;
    }

    private static double bayesianQuality(long reviewCount, BigDecimal avgScore, double globalAvg) {
        double n = Math.max(0L, reviewCount);
        double avg = avgScore == null ? globalAvg : avgScore.doubleValue();
        return (n * avg + QUALITY_PRIOR * globalAvg) / (n + QUALITY_PRIOR) / 5.0d;
    }

    private static double budgetFitScore(BigDecimal price, BigDecimal min, BigDecimal max, boolean unitOk) {
        if (price == null) return unitOk ? 0.35d : 0.1d;
        if (max == null && min == null) return 0.75d;
        if (max != null && price.compareTo(max) > 0) {
            double over = price.subtract(max).doubleValue() / Math.max(1d, max.doubleValue());
            return Math.max(0.05d, 0.5d - over);
        }
        if (min != null && price.compareTo(min) < 0) return 0.25d;
        return 1.0d;
    }

    private static double distanceBonus(Double meters) {
        if (meters == null || !Double.isFinite(meters) || meters < 0) return 0d;
        return 0.05d / (1d + meters / 500d);
    }

    private static double stableJitter(long seed, UUID id) {
        try {
            byte[] input = (seed + ":" + id).getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input);
            long bits = ByteBuffer.wrap(digest, 0, Long.BYTES).getLong() >>> 11;
            return bits * 0x1.0p-53;
        } catch (NoSuchAlgorithmException e) {
            return 0d;
        }
    }

    private static String strip(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    private static String unitLabel(String unit) {
        if (unit == null) return "";
        return switch (unit) {
            case "serving" -> "份";
            case "bowl" -> "碗";
            case "piece" -> "个";
            case "jin" -> "斤";
            case "100g" -> "100g";
            case "kg" -> "kg";
            default -> "";
        };
    }
}
