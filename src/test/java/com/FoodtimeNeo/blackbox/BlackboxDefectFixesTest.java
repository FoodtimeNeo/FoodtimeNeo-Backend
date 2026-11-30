package com.FoodtimeNeo.blackbox;

import com.FoodtimeNeo.ai.mapper.AiModerationStore;
import com.FoodtimeNeo.api.admin.CommunityAdminController;
import com.FoodtimeNeo.api.admin.ModerationController;
import com.FoodtimeNeo.api.community.CommunityController;
import com.FoodtimeNeo.api.review.DishReviewController;
import com.FoodtimeNeo.api.submission.CatalogSubmissionController;
import com.FoodtimeNeo.auth.security.SessionAuthenticationService;
import com.FoodtimeNeo.common.api.CursorPageResponse;
import com.FoodtimeNeo.common.api.PageRequest;
import com.FoodtimeNeo.common.api.PageResponse;
import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.common.exception.GlobalExceptionHandler;
import com.FoodtimeNeo.community.dto.CommunityCommentResponse;
import com.FoodtimeNeo.community.dto.CommunityPostResponse;
import com.FoodtimeNeo.community.dto.CreatePostRequest;
import com.FoodtimeNeo.community.mapper.CommunityStore;
import com.FoodtimeNeo.community.mapper.CommunityThreadStore;
import com.FoodtimeNeo.community.pin.CommunityDiscoveryService;
import com.FoodtimeNeo.community.pin.CommunityPinService;
import com.FoodtimeNeo.community.service.CommunityCommentService;
import com.FoodtimeNeo.community.service.CommunityInteractionService;
import com.FoodtimeNeo.community.service.CommunityModerationService;
import com.FoodtimeNeo.community.service.CommunityNotificationService;
import com.FoodtimeNeo.community.service.CommunityPostService;
import com.FoodtimeNeo.config.JacksonConfig;
import com.FoodtimeNeo.config.properties.AiTriageProperties;
import com.FoodtimeNeo.media.service.ImageStorageService;
import com.FoodtimeNeo.moderation.dto.ModerationItem;
import com.FoodtimeNeo.moderation.dto.ModerationRequest;
import com.FoodtimeNeo.moderation.dto.ModerationResult;
import com.FoodtimeNeo.moderation.mapper.ModerationStore;
import com.FoodtimeNeo.moderation.service.ModerationService;
import com.FoodtimeNeo.review.dto.ReviewCreatedResponse;
import com.FoodtimeNeo.review.mapper.PublishedReviewMapper;
import com.FoodtimeNeo.review.service.PublishedReviewService;
import com.FoodtimeNeo.review.service.ReviewAccessService;
import com.FoodtimeNeo.search.SearchRequest;
import com.FoodtimeNeo.submission.dto.SubmissionCreatedResponse;
import com.FoodtimeNeo.submission.dto.SubmitDishRequest;
import com.FoodtimeNeo.submission.mapper.CatalogSubmissionMapper;
import com.FoodtimeNeo.submission.service.CatalogSubmissionService;
import com.FoodtimeNeo.submission.service.SubmissionRateLimiter;
import com.FoodtimeNeo.user.entity.UserProfile;
import com.FoodtimeNeo.venue.VenueReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression tests for blackbox test report defects B04, B05, B07, B08, B09, B12, B14, and B17.
 */
class BlackboxDefectFixesTest {
    private static final UUID USER_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID ADMIN_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID STALL_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID DISH_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID POST_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final UUID SUBMISSION_ID = UUID.fromString("66666666-6666-4666-8666-666666666666");
    private static final String VALID_IMG = "/api/v1/media/aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String VALID_REQ_ID = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private static final UserProfile USER = new UserProfile(USER_ID, "u@bjtu.edu.cn", "User", "user", "active", Instant.now());
    private static final UserProfile ADMIN = new UserProfile(ADMIN_ID, "a@bjtu.edu.cn", "Admin", "admin", "active", Instant.now());

    private CatalogSubmissionService catalogSubmissions;
    private SubmissionRateLimiter limiter;
    private PublishedReviewService publishedReviews;
    private ModerationStore moderationStore;
    private ModerationService moderationService;
    private CommunityStore communityStore;
    private ImageStorageService imageStorage;
    private CommunityPostService communityPostService;
    private CommunityCommentService communityCommentService;
    private CommunityInteractionService communityInteractionService;
    private CommunityModerationService communityModerationService;
    private JsonMapper mapper;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var builder = JsonMapper.builder();
        new JacksonConfig().strictTextCoercionCustomizer().customize(builder);
        mapper = builder.build();

        catalogSubmissions = mock(CatalogSubmissionService.class);
        limiter = mock(SubmissionRateLimiter.class);
        publishedReviews = mock(PublishedReviewService.class);
        moderationStore = mock(ModerationStore.class);
        communityStore = mock(CommunityStore.class);
        imageStorage = mock(ImageStorageService.class);
        communityCommentService = mock(CommunityCommentService.class);
        communityInteractionService = mock(CommunityInteractionService.class);
        var communityNotifications = mock(CommunityNotificationService.class);
        var events = mock(ApplicationEventPublisher.class);

        moderationService = new ModerationService(
                moderationStore,
                mock(PublishedReviewMapper.class),
                mock(CatalogSubmissionMapper.class),
                communityStore,
                mock(ReviewAccessService.class),
                mock(AiModerationStore.class),
                mock(AiTriageProperties.class),
                mock(VenueReviewService.class),
                communityNotifications);

        communityPostService = new CommunityPostService(
                communityStore, imageStorage, limiter, events, communityNotifications, false);
        var pinService = mock(CommunityPinService.class);
        var discovery = new CommunityDiscoveryService(communityPostService, pinService);
        communityModerationService = new CommunityModerationService(
                communityStore, moderationService, mock(CommunityThreadStore.class), communityNotifications);

        mvc = MockMvcBuilders.standaloneSetup(
                        new CatalogSubmissionController(catalogSubmissions, limiter),
                        new DishReviewController(publishedReviews, limiter),
                        new ModerationController(moderationService),
                        new CommunityAdminController(communityModerationService),
                        new CommunityController(communityPostService, communityCommentService, communityInteractionService, discovery))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(mapper))
                .build();
    }

    // ---- B04: Text fields reject numeric and boolean scalars ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":12,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":true,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"description\":12,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"description\":true,\"imageUrl\":\"" + VALID_IMG + "\"}"
    })
    void b04_dishSubmissionRejectsNonStringTextFields(String body) throws Exception {
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(catalogSubmissions);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"reject\",\"reason\":12}",
            "{\"action\":\"reject\",\"reason\":true}"
    })
    void b04_moderationRejectsNonStringReason(String body) throws Exception {
        mvc.perform(post("/api/v1/admin/moderation/dish/" + SUBMISSION_ID)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(moderationStore);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"rating\":5,\"content\":12}",
            "{\"rating\":5,\"content\":true}"
    })
    void b04_reviewRejectsNonStringContent(String body) throws Exception {
        mvc.perform(post("/api/v1/dishes/" + DISH_ID + "/reviews")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(publishedReviews);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"title\":12,\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"]}",
            "{\"title\":true,\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"]}",
            "{\"title\":\"标题\",\"content\":12,\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"]}",
            "{\"title\":\"标题\",\"content\":true,\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"]}"
    })
    void b04_communityPostRejectsNonStringTitleOrContent(String body) throws Exception {
        mvc.perform(post("/api/v1/community/posts")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(communityStore);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"content\":12}",
            "{\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"content\":true}"
    })
    void b04_communityCommentRejectsNonStringContent(String body) throws Exception {
        mvc.perform(post("/api/v1/community/posts/" + POST_ID + "/comments")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(communityCommentService);
    }

    // ---- B05: Price rejects strings (including empty string) while keeping JSON numbers and null ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"测试菜\",\"price\":\"12.30\",\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":\"\",\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":\"abc\",\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":true,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":[],\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":{},\"imageUrl\":\"" + VALID_IMG + "\"}"
    })
    void b05_dishSubmissionRejectsNonNumericPrice(String body) throws Exception {
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(catalogSubmissions);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"name\":\"测试菜\",\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":null,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":0,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":0.01,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":12.34,\"imageUrl\":\"" + VALID_IMG + "\"}",
            "{\"name\":\"测试菜\",\"price\":99999999.99,\"imageUrl\":\"" + VALID_IMG + "\"}"
    })
    void b05_dishSubmissionAcceptsNumericAndNullPrice(String body) throws Exception {
        when(catalogSubmissions.dish(eq(STALL_ID), eq(USER_ID), any()))
                .thenReturn(new SubmissionCreatedResponse(SUBMISSION_ID, "pending", Instant.now()));
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("pending"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"approve\",\"price\":\"12.30\"}",
            "{\"action\":\"approve\",\"price\":\"\"}",
            "{\"action\":\"approve\",\"price\":true}"
    })
    void b05_moderationRejectsStringPrice(String body) throws Exception {
        mvc.perform(post("/api/v1/admin/moderation/dish/" + SUBMISSION_ID)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(moderationStore);
    }

    @Test
    void b05_searchRequestStillAcceptsStringPriceFiltersForWebCompatibility() {
        SearchRequest req = mapper.readValue("{\"minPrice\":\"15\",\"maxPrice\":\"25.5\",\"minRating\":\"4\"}", SearchRequest.class);
        assertThat(req.minPrice()).isEqualByComparingTo("15");
        assertThat(req.maxPrice()).isEqualByComparingTo("25.5");
        assertThat(req.minRating()).isEqualByComparingTo("4");
    }

    // ---- B07: Moderation queue rejects explicit empty status while preserving defaults ----

    @Test
    void b07_moderationQueueRejectsEmptyStatusAndPreservesOptionalDefaults() throws Exception {
        mvc.perform(get("/api/v1/admin/moderation?type=dish&status=")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mvc.perform(get("/api/v1/admin/community/posts?status=")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mvc.perform(get("/api/v1/admin/community/comments?status=")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        when(moderationStore.page("pending", null, 20, 0)).thenReturn(List.of());
        when(moderationStore.count("pending", null)).thenReturn(0L);
        mvc.perform(get("/api/v1/admin/moderation")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));

        when(moderationStore.page("pending", "dish", 20, 0)).thenReturn(List.of());
        when(moderationStore.count("pending", "dish")).thenReturn(0L);
        mvc.perform(get("/api/v1/admin/moderation?type=dish")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    // ---- B08: Moderation reason enforces 500-char max after trimming ----

    @Test
    void b08_moderationRejectsReasonLongerThan500AndAllows500WithSpaces() throws Exception {
        ModerationItem pending = new ModerationItem(SUBMISSION_ID, "dish", STALL_ID, USER_ID, "User",
                "测试菜", "描述", new BigDecimal("12.30"), VALID_IMG, null, "pending", null,
                Instant.now(), null, null, List.of(), null, null);
        when(moderationStore.lock("dish", SUBMISSION_ID)).thenReturn(pending);

        // 501 chars -> 400 VALIDATION_ERROR, never completes or logs
        String tooLong = "菜".repeat(501);
        mvc.perform(post("/api/v1/admin/moderation/dish/" + SUBMISSION_ID)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"reject\",\"reason\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verify(moderationStore, never()).complete(any(), any(), any(), any(), any(), any(), any());
        verify(moderationStore, never()).log(any(), any(), any(), any(), any(), any());

        // 500 chars with surrounding whitespace -> trimmed to 500 chars -> 200 rejected
        String exact500 = "菜".repeat(500);
        mvc.perform(post("/api/v1/admin/moderation/dish/" + SUBMISSION_ID)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"reject\",\"reason\":\" " + exact500 + " \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("rejected"));
        verify(moderationStore).complete(eq(pending), eq(ADMIN_ID), eq(null), eq("rejected"), eq(exact500), eq(null), eq(new BigDecimal("12.30")));
    }

    // ---- B09: Rating accepts only JSON integers 1..5; rejects decimals & numeric strings ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"rating\":0.99,\"content\":\"味道好\"}",
            "{\"rating\":1.01,\"content\":\"味道好\"}",
            "{\"rating\":3.5,\"content\":\"味道好\"}",
            "{\"rating\":4.0,\"content\":\"味道好\"}",
            "{\"rating\":5.01,\"content\":\"味道好\"}",
            "{\"rating\":\"1\",\"content\":\"味道好\"}",
            "{\"rating\":\"5\",\"content\":\"味道好\"}",
            "{\"rating\":\"abc\",\"content\":\"味道好\"}",
            "{\"rating\":\"\",\"content\":\"味道好\"}",
            "{\"rating\":true,\"content\":\"味道好\"}",
            "{\"rating\":[],\"content\":\"味道好\"}",
            "{\"rating\":{},\"content\":\"味道好\"}"
    })
    void b09_reviewRejectsDecimalAndStringRatings(String body) throws Exception {
        mvc.perform(post("/api/v1/dishes/" + DISH_ID + "/reviews")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(publishedReviews);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void b09_reviewAcceptsExactIntegerRatings(int rating) throws Exception {
        when(publishedReviews.submit(eq(DISH_ID), eq(USER_ID), any()))
                .thenReturn(new ReviewCreatedResponse(SUBMISSION_ID, DISH_ID, rating, "味道好", "pending", Instant.now()));
        mvc.perform(post("/api/v1/dishes/" + DISH_ID + "/reviews")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":" + rating + ",\"content\":\"味道好\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("pending"));
    }

    // ---- B12: Post dishId rejects empty string, non-UUIDs, and nonexistent dishes ----

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":\"\"}",
            "{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":\"bad\"}",
            "{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":1}",
            "{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":[]}"
    })
    void b12_communityPostRejectsInvalidDishIdSyntax(String body) throws Exception {
        mvc.perform(post("/api/v1/community/posts")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(communityStore);
    }

    @Test
    void b12_communityPostRejectsNonexistentDishAndAcceptsUppercaseClientRequestId() throws Exception {
        when(imageStorage.ownedImage(VALID_IMG, USER_ID))
                .thenReturn(new ImageStorageService.UploadedImage(UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"), VALID_IMG, 100, 100));
        when(communityStore.lockVisibleDish(DISH_ID)).thenReturn(false);

        mvc.perform(post("/api/v1/community/posts")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"ABCDEF01-0000-4000-8000-000000000099\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":\"" + DISH_ID + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("DISH_NOT_FOUND"));
        verify(communityStore, never()).create(any(), any(), any(), anyBoolean());
    }

    // ---- B14: Community cursor feed rejects out-of-range size (<1 or >50) ----

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 51, 100})
    void b14_feedCursorRejectsOutOfRangeSize(int size) throws Exception {
        mvc.perform(get("/api/v1/community/feed/cursor?size=" + size)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        mvc.perform(get("/api/v1/community/authors/" + USER_ID + "/posts?size=" + size)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 20, 50})
    void b14_feedCursorAcceptsValidSizeRange(int size) throws Exception {
        when(communityStore.feedAfter(eq(USER_ID), eq(size + 1), eq(null), eq(null), eq(false), eq("")))
                .thenReturn(List.of());
        when(communityStore.feedCount(USER_ID, null, false, "")).thenReturn(0L);

        mvc.perform(get("/api/v1/community/feed/cursor?size=" + size)
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    // ---- B17: Dish name is trimmed before @NotBlank / @Size(max=120) validation ----

    @Test
    void b17_dishNameTrimsBeforeLengthValidation() throws Exception {
        when(catalogSubmissions.dish(eq(STALL_ID), eq(USER_ID), any()))
                .thenReturn(new SubmissionCreatedResponse(SUBMISSION_ID, "pending", Instant.now()));

        String exact120 = "菜".repeat(120);
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" " + exact120 + " \",\"description\":\" " + "描".repeat(500) + " \",\"imageUrl\":\"" + VALID_IMG + "\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("pending"));

        var captor = ArgumentCaptor.forClass(SubmitDishRequest.class);
        verify(catalogSubmissions).dish(eq(STALL_ID), eq(USER_ID), captor.capture());
        assertThat(captor.getValue().name()).isEqualTo(exact120);
        assertThat(captor.getValue().description()).isEqualTo("描".repeat(500));

        // 121 chars after trim -> 400 VALIDATION_ERROR
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\" " + "菜".repeat(121) + " \",\"imageUrl\":\"" + VALID_IMG + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // Blank spaces only -> 400 VALIDATION_ERROR
        mvc.perform(post("/api/v1/stalls/" + STALL_ID + "/submissions")
                        .requestAttr(SessionAuthenticationService.CURRENT_USER, USER)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"   \",\"imageUrl\":\"" + VALID_IMG + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    void jacksonAutoConfigurationAppliesStrictTextCoercionCustomizer() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .withUserConfiguration(JacksonConfig.class)
                .run(context -> {
                    JsonMapper configured = context.getBean(JsonMapper.class);
                    assertThatThrownBy(() -> configured.readValue(
                            "{\"name\":12,\"imageUrl\":\"" + VALID_IMG + "\"}", SubmitDishRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                    assertThatThrownBy(() -> configured.readValue(
                            "{\"name\":true,\"imageUrl\":\"" + VALID_IMG + "\"}", SubmitDishRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                    assertThatThrownBy(() -> configured.readValue(
                            "{\"name\":\"菜\",\"price\":\"12.30\",\"imageUrl\":\"" + VALID_IMG + "\"}", SubmitDishRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                    assertThatThrownBy(() -> configured.readValue(
                            "{\"rating\":4.0,\"content\":\"味道好\"}", com.FoodtimeNeo.review.dto.SubmitReviewRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                    assertThatThrownBy(() -> configured.readValue(
                            "{\"title\":\"标题\",\"content\":\"正文\",\"clientRequestId\":\"" + VALID_REQ_ID + "\",\"imageUrls\":[\"" + VALID_IMG + "\"],\"dishId\":\"\"}",
                            CreatePostRequest.class))
                            .isInstanceOf(MismatchedInputException.class);
                });
    }
}
