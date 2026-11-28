package com.FoodtimeNeo.admin.dto;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** parentId aliases the real foreign key. Dish cover is derived from approved images, never a dish column. */
public record AdminCatalogResponse(UUID id, UUID parentId, String name, String description,
        BigDecimal price, String coverImageUrl, String status, Integer sortOrder, long revision, String priceUnit,
        BigDecimal latitude, BigDecimal longitude, List<String> tags, boolean tagsCustomized) {
    public AdminCatalogResponse {
        tags = tags == null ? List.of() : List.copyOf(tags);
    }
    public AdminCatalogResponse(UUID id, UUID parentId, String name, String description,
            BigDecimal price, String coverImageUrl, String status, Integer sortOrder, long revision, String priceUnit,
            BigDecimal latitude, BigDecimal longitude) {
        this(id, parentId, name, description, price, coverImageUrl, status, sortOrder, revision, priceUnit, latitude, longitude, List.of(), false);
    }
    public AdminCatalogResponse(UUID id, UUID parentId, String name, String description,
            BigDecimal price, String coverImageUrl, String status, Integer sortOrder, long revision, String priceUnit) {
        this(id, parentId, name, description, price, coverImageUrl, status, sortOrder, revision, priceUnit, null, null, List.of(), false);
    }
}
