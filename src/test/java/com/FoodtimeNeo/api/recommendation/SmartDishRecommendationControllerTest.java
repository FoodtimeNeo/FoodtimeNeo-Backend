package com.FoodtimeNeo.api.recommendation;

import com.FoodtimeNeo.api.dish.DishTagController;
import com.FoodtimeNeo.api.search.SearchController;
import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.common.exception.GlobalExceptionHandler;
import com.FoodtimeNeo.common.web.EndpointRateLimiter;
import com.FoodtimeNeo.dish.tag.DishTag;
import com.FoodtimeNeo.dish.tag.DishTagService;
import com.FoodtimeNeo.recommendation.service.SmartDishRecommendationService;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendRequest;
import com.FoodtimeNeo.recommendation.dto.SmartDishRecommendResponse;
import com.FoodtimeNeo.search.service.CatalogSearchService;
import com.FoodtimeNeo.search.service.HallDistanceProvider;
import com.FoodtimeNeo.search.service.NoteSearchService;
import com.FoodtimeNeo.search.dto.SearchRequest;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SmartDishRecommendationControllerTest {
    @Test
    void recommendsDishesAndAppliesRateLimit() throws Exception {
        var service = mock(SmartDishRecommendationService.class);
        var limiter = mock(EndpointRateLimiter.class);
        UUID id = UUID.randomUUID();
        var item = new SmartDishRecommendResponse.RecommendedDish(
                id, "清蒸鸡胸肉饭", new BigDecimal("14.50"), "serving", null,
                UUID.randomUUID(), "轻食档口", UUID.randomUUID(), "留园",
                new BigDecimal("4.7"), 12, null,
                List.of("rice", "poultry", "steamed", "healthy"),
                List.of("rice", "healthy"), List.of(), List.of("¥14.5/份 · 符合预算"), 0.91d);
        when(service.recommend(any())).thenReturn(
                new SmartDishRecommendResponse(true, 1, 1, List.of(), item, List.of(item)));

        var mvc = MockMvcBuilders.standaloneSetup(new SmartDishRecommendationController(service, limiter))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(post("/api/v1/recommendations/dishes/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"maxPrice":15,"portionOnly":true,"includeTags":["rice","healthy"],"excludeTags":["spicy"],"seed":7}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.exactMode").value(true))
                .andExpect(jsonPath("$.data.picked.id").value(id.toString()))
                .andExpect(jsonPath("$.data.items[0].matchedTags[0]").value("rice"));

        var captor = ArgumentCaptor.forClass(SmartDishRecommendRequest.class);
        verify(service).recommend(captor.capture());
        assertThat(captor.getValue().portionOnly()).isTrue();
        assertThat(captor.getValue().includeTags()).containsExactly("rice", "healthy");
        assertThat(captor.getValue().excludeTags()).containsExactly("spicy");
        assertThat(captor.getValue().seed()).isEqualTo(7L);
        verify(limiter).check(eq("smart-recommend"), any(), any(), eq(120), eq(600), any());
    }

    @Test
    void propagatesValidationErrorFromRecommendationService() throws Exception {
        var service = mock(SmartDishRecommendationService.class);
        var limiter = mock(EndpointRateLimiter.class);
        when(service.recommend(any())).thenThrow(new BusinessException("LOCATION_REQUIRED", "按距离推荐请先获取当前位置", HttpStatus.BAD_REQUEST));

        var mvc = MockMvcBuilders.standaloneSetup(new SmartDishRecommendationController(service, limiter))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(post("/api/v1/recommendations/dishes/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sort\":\"distance\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("LOCATION_REQUIRED"));
    }

    @Test
    void listsDishTagVocabulary() throws Exception {
        var tagService = mock(DishTagService.class);
        when(tagService.listAll()).thenReturn(List.of(
                new DishTag("rice", "米饭盖浇", "category", "主食 / 品类", 10),
                new DishTag("healthy", "清淡健康", "style", "饮食偏向", 40)));

        var mvc = MockMvcBuilders.standaloneSetup(new DishTagController(tagService))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(get("/api/v1/dishes/tags"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].code").value("rice"))
                .andExpect(jsonPath("$.data[1].dimensionLabel").value("饮食偏向"));
    }

    @Test
    void bindsPortionOnlyAndTagArraysOnPublicGetSearch() throws Exception {
        var catalog = mock(CatalogSearchService.class);
        var notes = mock(NoteSearchService.class);
        var locations = mock(HallDistanceProvider.class);
        var limiter = mock(EndpointRateLimiter.class);
        when(catalog.search(any())).thenReturn(PageResponse.of(List.of(), 0, new PageRequest(1, 20)));

        var mvc = MockMvcBuilders.standaloneSetup(new SearchController(catalog, notes, locations, limiter))
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(get("/api/v1/search/stalls")
                        .param("maxPrice", "15")
                        .param("portionOnly", "true")
                        .param("tags", "rice", "poultry")
                        .param("excludeTags", "spicy"))
                .andExpect(status().isOk());

        var captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(catalog).search(captor.capture());
        assertThat(captor.getValue().maxPrice()).isEqualByComparingTo("15");
        assertThat(captor.getValue().portionOnly()).isTrue();
        assertThat(captor.getValue().tags()).containsExactly("rice", "poultry");
        assertThat(captor.getValue().excludeTags()).containsExactly("spicy");
    }
}
