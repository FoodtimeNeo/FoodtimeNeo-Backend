package com.FoodtimeNeo.dish.tag;

import com.FoodtimeNeo.catalog.cache.CatalogQuery;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Service
public class DishTagService {
    private final JdbcTemplate jdbc;

    public DishTagService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @CatalogQuery
    public List<DishTag> listAll() {
        return jdbc.query("""
                SELECT code, label, dimension, sort_order
                FROM foodtime.dish_tags
                ORDER BY sort_order ASC, code ASC
                """, (r, n) -> new DishTag(
                r.getString("code"),
                r.getString("label"),
                r.getString("dimension"),
                DishTagCatalog.dimensionLabel(r.getString("dimension")),
                r.getInt("sort_order")));
    }

    public List<String> tagsForDish(UUID dishId) {
        return jdbc.query("""
                SELECT a.tag_code
                FROM foodtime.dish_tag_assignments a
                JOIN foodtime.dish_tags t ON t.code = a.tag_code
                WHERE a.dish_id = ?
                ORDER BY t.sort_order ASC, a.tag_code ASC
                """, (r, n) -> r.getString(1), dishId);
    }

    /** Auto-classifies and persists tags unless admin manually customized this dish's tags. */
    @Transactional
    public void syncAutoTags(UUID dishId, String dishName, String description, UUID stallId, boolean forceReset) {
        if (!forceReset) {
            List<Boolean> custom = jdbc.query(
                    "SELECT tags_customized FROM foodtime.dishes WHERE id = ?",
                    (r, n) -> r.getBoolean(1), dishId);
            if (!custom.isEmpty() && Boolean.TRUE.equals(custom.get(0))) return;
        }
        String stallName = "";
        if (stallId != null) {
            List<String> stalls = jdbc.query(
                    "SELECT name FROM foodtime.stalls WHERE id = ?",
                    (r, n) -> r.getString(1), stallId);
            if (!stalls.isEmpty()) stallName = stalls.get(0);
        }
        List<String> derived = DishTagClassifier.classify(dishName, description, stallName);
        if (forceReset) {
            jdbc.update("UPDATE foodtime.dishes SET tags_customized = false WHERE id = ?", dishId);
        }
        replaceAssignments(dishId, derived, "auto");
    }

    /** Persists admin-curated tags and protects them from being overwritten by automatic classification. */
    @Transactional
    public void saveAdminTags(UUID dishId, List<String> rawTags) {
        List<String> normalized = DishTagCatalog.normalizeCodes(rawTags);
        jdbc.update("UPDATE foodtime.dishes SET tags_customized = true WHERE id = ?", dishId);
        replaceAssignments(dishId, normalized, "admin");
    }

    private void replaceAssignments(UUID dishId, List<String> codes, String source) {
        jdbc.update("DELETE FROM foodtime.dish_tag_assignments WHERE dish_id = ?", dishId);
        for (String code : codes) {
            jdbc.update("""
                    INSERT INTO foodtime.dish_tag_assignments (dish_id, tag_code, source)
                    VALUES (?, ?, ?)
                    ON CONFLICT (dish_id, tag_code) DO UPDATE SET source = EXCLUDED.source
                    """, dishId, code, source);
        }
    }
}
