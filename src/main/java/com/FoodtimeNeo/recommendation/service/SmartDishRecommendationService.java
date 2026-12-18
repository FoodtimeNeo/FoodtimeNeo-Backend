package com.FoodtimeNeo.recommendation.service;

import com.FoodtimeNeo.recommendation.service.SmartDishRecommendationEngine.Candidate;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendRequest;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse;
import com.FoodtimeNeo.search.service.HallDistanceProvider;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Array;
import java.util.*;

@Service
public class SmartDishRecommendationService {
    private final NamedParameterJdbcTemplate jdbc;
    private final HallDistanceProvider locations;

    public SmartDishRecommendationService(NamedParameterJdbcTemplate jdbc, HallDistanceProvider locations) {
        this.jdbc = jdbc;
        this.locations = locations;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ, readOnly = true)
    public SmartDishRecommendResponse recommend(SmartDishRecommendRequest request) {
        var query = SmartDishRecommendationEngine.normalize(request);
        var distances = locations.distances(query.latitude(), query.longitude());
        var params = new MapSqlParameterSource();
        StringBuilder where = new StringBuilder("WHERE d.status='active'");
        if (!query.diningHallIds().isEmpty()) {
            where.append(" AND h.id IN (:halls)");
            params.addValue("halls", query.diningHallIds());
        }
        if (!query.excludeTags().isEmpty()) {
            where.append(" AND NOT EXISTS (SELECT 1 FROM foodtime.dish_tag_assignments ta WHERE ta.dish_id=d.id AND ta.tag_code IN (:excTags))");
            params.addValue("excTags", query.excludeTags());
        }
        List<Candidate> candidates = jdbc.query("""
                SELECT d.id, d.name, d.price, d.price_unit,
                       s.id AS stall_id, s.name AS stall_name,
                       h.id AS hall_id, h.name AS hall_name,
                       r.average_score, COALESCE(r.review_count, 0) AS review_count,
                       image.image_url,
                       COALESCE((SELECT array_agg(ta.tag_code ORDER BY dt.sort_order, ta.tag_code)
                                 FROM foodtime.dish_tag_assignments ta
                                 JOIN foodtime.dish_tags dt ON dt.code = ta.tag_code
                                 WHERE ta.dish_id = d.id), ARRAY[]::text[]) AS tags
                FROM foodtime.dishes d
                JOIN foodtime.stalls s ON s.id = d.stall_id AND s.status = 'active'
                JOIN foodtime.dining_halls h ON h.id = s.dining_hall_id AND h.status = 'active'
                LEFT JOIN foodtime.dish_rating_summary r ON r.dish_id = d.id
                LEFT JOIN LATERAL (
                    SELECT image_url FROM foodtime.dish_images
                    WHERE dish_id = d.id AND status = 'approved'
                    ORDER BY created_at DESC, id LIMIT 1
                ) image ON true
                """ + where, params, (row, n) -> {
            UUID hallId = row.getObject("hall_id", UUID.class);
            return new Candidate(
                    row.getObject("id", UUID.class),
                    row.getString("name"),
                    row.getBigDecimal("price"),
                    row.getString("price_unit"),
                    row.getString("image_url"),
                    row.getObject("stall_id", UUID.class),
                    row.getString("stall_name"),
                    hallId,
                    row.getString("hall_name"),
                    row.getBigDecimal("average_score"),
                    row.getLong("review_count"),
                    distances.get(hallId),
                    readTags(row));
        });
        return SmartDishRecommendationEngine.recommend(candidates, query);
    }

    private static List<String> readTags(java.sql.ResultSet row) throws java.sql.SQLException {
        Array arr = row.getArray("tags");
        if (arr == null) return List.of();
        Object raw = arr.getArray();
        if (raw instanceof String[] strings) return List.of(strings);
        if (raw instanceof Object[] objs) {
            List<String> list = new ArrayList<>(objs.length);
            for (Object o : objs) if (o != null) list.add(o.toString());
            return List.copyOf(list);
        }
        return List.of();
    }
}
