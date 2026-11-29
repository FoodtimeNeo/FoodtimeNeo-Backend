package com.FoodtimeNeo.admin.mapper;

import com.FoodtimeNeo.admin.dto.*;
import com.FoodtimeNeo.admin.dto.AdminReviewResponse;
import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import java.util.*;

@Repository
public class CatalogAdminStore {
    private final JdbcTemplate jdbc;
    private static final String REVIEW_FILTER = " WHERE r.deleted_at IS NULL AND (strpos(lower(u.email),lower(?)) > 0 OR strpos(lower(u.display_name),lower(?)) > 0 OR strpos(r.user_id::text,lower(?)) > 0)";
    private static final RowMapper<AdminCatalogResponse> ROW = (r,n) -> new AdminCatalogResponse(
            r.getObject("id",UUID.class),r.getObject("parent_id",UUID.class),r.getString("name"),r.getString("description"),
            r.getBigDecimal("price"),r.getString("cover_image_url"),r.getString("status"),r.getObject("sort_order",Integer.class),r.getLong("revision"),r.getString("price_unit"),
            r.getBigDecimal("latitude"),r.getBigDecimal("longitude"),readTags(r),r.getBoolean("tags_customized"));
    private static List<String> readTags(java.sql.ResultSet result) throws java.sql.SQLException {
        java.sql.Array column = result.getArray("tags");
        if (column == null) return List.of();
        Object raw = column.getArray();
        if (!(raw instanceof Object[] items)) return List.of();
        List<String> out = new ArrayList<>(items.length);
        for (Object item : items) {
            if (item != null) out.add(item.toString());
        }
        return out;
    }
    public CatalogAdminStore(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<AdminCatalogResponse> page(String type, UUID parent, int size, long offset) {
        String filter = parent == null || type.equals("dining-halls") ? "" : " WHERE " + parentColumn(type) + " = ?";
        var args = new ArrayList<Object>(); if (!filter.isEmpty()) args.add(parent);
        args.add(size); args.add(offset);
        String order = type.equals("dishes") ? "t.name,t.id" : "t.sort_order,t.id";
        return jdbc.query(select(type) + filter + " ORDER BY " + order + " LIMIT ? OFFSET ?",ROW,args.toArray());
    }
    public long count(String type, UUID parent) {
        if (parent == null || type.equals("dining-halls")) return jdbc.queryForObject("SELECT COUNT(*) FROM " + table(type),Long.class);
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table(type) + " WHERE " + parentColumn(type) + " = ?",Long.class,parent);
    }
    public AdminCatalogResponse get(String type, UUID id, boolean lock) {
        var items = jdbc.query(select(type) + " WHERE t.id = ?" + (lock ? " FOR UPDATE OF t" : ""),ROW,id);
        return items.isEmpty() ? null : items.get(0);
    }
    public boolean parentExists(String type, UUID id) {
        String parentTable = type.equals("stalls") ? "foodtime.dining_halls" : "foodtime.stalls";
        return !jdbc.query("SELECT id FROM " + parentTable + " WHERE id = ? FOR SHARE",(r,n) -> r.getObject(1,UUID.class),id).isEmpty();
    }
    public void save(String type, UUID id, UUID parent, CatalogEditRequest body, String status, int sort,
            java.math.BigDecimal latitude, java.math.BigDecimal longitude, boolean create) {
        if (create) {
            if (type.equals("dining-halls")) jdbc.update("INSERT INTO foodtime.dining_halls(id,name,description,cover_image_url,status,sort_order,latitude,longitude) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",id,body.name().strip(),body.description(),body.coverImageUrl(),status,sort,latitude,longitude);
            else if (type.equals("stalls")) jdbc.update("INSERT INTO foodtime.stalls(id,dining_hall_id,name,description,cover_image_url,status,sort_order) VALUES (?, ?, ?, ?, ?, ?, ?)",id,parent,body.name().strip(),body.description(),body.coverImageUrl(),status,sort);
            else jdbc.update("INSERT INTO foodtime.dishes(id,stall_id,name,description,price,status,price_unit) VALUES (?, ?, ?, ?, ?, ?, COALESCE(?, 'unspecified'))",id,parent,body.name().strip(),body.description(),body.price(),status,body.priceUnit());
        } else {
            if (type.equals("dishes")) jdbc.update("UPDATE foodtime.dishes SET name = ?,description = ?,price = ?,status = ?,price_unit = COALESCE(?,price_unit),revision = revision + 1 WHERE id = ?",body.name().strip(),body.description(),body.price(),status,body.priceUnit(),id);
            else if (type.equals("dining-halls")) jdbc.update("UPDATE foodtime.dining_halls SET name = ?,description = ?,cover_image_url = ?,status = ?,sort_order = ?,latitude = ?,longitude = ?,revision = revision + 1 WHERE id = ?",body.name().strip(),body.description(),body.coverImageUrl(),status,sort,latitude,longitude,id);
            else jdbc.update("UPDATE " + table(type) + " SET name = ?,description = ?,cover_image_url = ?,status = ?,sort_order = ?,revision = revision + 1 WHERE id = ?",body.name().strip(),body.description(),body.coverImageUrl(),status,sort,id);
        }
    }
    public List<AdminReviewResponse> reviews(String q,int size,long offset) {
        return jdbc.query("""
                SELECT r.*,d.name AS dish_name,s.id AS stall_id,s.name AS stall_name,h.id AS hall_id,h.name AS hall_name,
                u.display_name AS user_display_name,u.email AS user_email,
                a.risk_level AS ai_risk_level,a.confidence AS ai_confidence,a.labels AS ai_labels,
                a.reason AS ai_reason,a.checked_at AS ai_checked_at
                FROM foodtime.dish_reviews r JOIN foodtime.dishes d ON d.id = r.dish_id
                JOIN foodtime.stalls s ON s.id = d.stall_id JOIN foodtime.dining_halls h ON h.id = s.dining_hall_id
                JOIN foodtime.users u ON u.id = r.user_id
                LEFT JOIN foodtime.ai_moderation_results a ON a.submission_type = 'review' AND a.submission_id = r.submission_id
                """ + REVIEW_FILTER + " ORDER BY r.created_at DESC,r.id ASC LIMIT ? OFFSET ?",
                (r,n) -> new AdminReviewResponse(r.getObject("id",UUID.class),r.getObject("dish_id",UUID.class),r.getObject("user_id",UUID.class),r.getString("user_display_name"),r.getInt("rating"),r.getString("content"),r.getTimestamp("created_at").toInstant(),r.getTimestamp("updated_at").toInstant(),r.getString("dish_name"),r.getObject("stall_id",UUID.class),r.getString("stall_name"),r.getObject("hall_id",UUID.class),r.getString("hall_name"),r.getString("ai_risk_level"),r.getBigDecimal("ai_confidence"),readLabels(r),r.getString("ai_reason"),readInstant(r),r.getString("user_email")),q,q,q,size,offset);
    }

    private static java.util.List<String> readLabels(java.sql.ResultSet result) throws java.sql.SQLException {
        java.sql.Array column = result.getArray("ai_labels");
        if (column == null) return null;
        return java.util.List.of((String[]) column.getArray());
    }

    private static java.time.Instant readInstant(java.sql.ResultSet result) throws java.sql.SQLException {
        java.sql.Timestamp value = result.getTimestamp("ai_checked_at");
        return value == null ? null : value.toInstant();
    }
    public long reviewCount(String q) { return jdbc.queryForObject("SELECT COUNT(*) FROM foodtime.dish_reviews r JOIN foodtime.users u ON u.id = r.user_id" + REVIEW_FILTER,Long.class,q,q,q); }
    public int removeReview(UUID id) { return jdbc.update("UPDATE foodtime.dish_reviews SET deleted_at = now() WHERE id = ? AND deleted_at IS NULL",id); }
    public int remove(String type,UUID id) { return jdbc.update("DELETE FROM " + table(type) + " WHERE id = ?",id); }

    private String select(String type) {
        String parent = type.equals("dining-halls") ? "NULL::uuid" : "t." + parentColumn(type);
        String price = type.equals("dishes") ? "t.price" : "NULL::numeric";
        String cover = type.equals("dishes") ? "(SELECT image_url FROM foodtime.dish_images WHERE dish_id = t.id AND status = 'approved' ORDER BY created_at DESC,id ASC LIMIT 1)" : "t.cover_image_url";
        String sort = type.equals("dishes") ? "NULL::integer" : "t.sort_order";
        String coords = type.equals("dining-halls") ? "t.latitude,t.longitude" : "NULL::numeric AS latitude,NULL::numeric AS longitude";
        String tags = type.equals("dishes")
                ? "COALESCE((SELECT array_agg(a.tag_code ORDER BY dt.sort_order ASC, a.tag_code ASC) FROM foodtime.dish_tag_assignments a JOIN foodtime.dish_tags dt ON dt.code = a.tag_code WHERE a.dish_id = t.id), ARRAY[]::text[]) AS tags,t.tags_customized AS tags_customized"
                : "ARRAY[]::text[] AS tags,false AS tags_customized";
        return "SELECT t.id," + parent + " AS parent_id,t.name,t.description," + price + " AS price," + (type.equals("dishes") ? "t.price_unit" : "NULL::text") + " AS price_unit," + cover + " AS cover_image_url,t.status," + sort + " AS sort_order,t.revision," + coords + "," + tags + " FROM " + table(type) + " t";
    }
    private String parentColumn(String type) { return type.equals("stalls") ? "dining_hall_id" : "stall_id"; }
    private String table(String type) {
        return switch(type) { case "dining-halls" -> "foodtime.dining_halls"; case "stalls" -> "foodtime.stalls"; case "dishes" -> "foodtime.dishes"; default -> throw new IllegalArgumentException("Unknown catalog type"); };
    }
}
