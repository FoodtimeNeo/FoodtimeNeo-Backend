package com.FoodtimeNeo.ai.service;

import com.FoodtimeNeo.ai.dto.AiVerdict;
import com.FoodtimeNeo.ai.store.AiModerationStore;
import com.FoodtimeNeo.common.exception.BusinessException;
import com.FoodtimeNeo.community.store.CommunityStore;
import com.FoodtimeNeo.ai.AiTriageProperties;
import com.FoodtimeNeo.ai.SingleModerationProperties;
import com.FoodtimeNeo.media.service.ImageStorageService;
import com.FoodtimeNeo.moderation.service.ModerationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import com.FoodtimeNeo.common.event.SubmissionDiagnoseEvent;

/**
 * Async triage with a review chain: the fast primary model screens everything,
 * LOW verdicts below the confidence threshold are escalated to a stronger model,
 * and a fallback model covers primary outages. Photos use a vision model directly.
 * Eligible reviews/replies/community content may use confident automatic decisions.
 * Catalog text/images receive advice or high-confidence rejection only, never approval.
 */
@Service
@ConditionalOnProperty(prefix = "app.ai.triage", name = "enabled", havingValue = "true")
public class AiTriageService {
    private static final Logger LOG = LoggerFactory.getLogger(AiTriageService.class);
    private final AiModerationStore store;
    private final OpenAiCompatibleProvider openai;
    private final FakeAiProvider fake;
    private final ImageStorageService images;
    private final ModerationService moderation;
    private final CommunityStore community;
    private final java.util.concurrent.Executor triageExecutor;
    private final AiModelRouter models;
    private final AiTriageProperties properties;
    private final SingleModerationProperties single;
    private final SingleKeyModerationProvider singleKey;
    private final com.FoodtimeNeo.venue.service.VenueReviewService venues;

    public AiTriageService(AiModerationStore store, OpenAiCompatibleProvider openai, FakeAiProvider fake,
                           ImageStorageService images, ModerationService moderation, CommunityStore community,
                           @org.springframework.beans.factory.annotation.Qualifier("aiTriageExecutor")
                           java.util.concurrent.Executor triageExecutor,
                           AiModelRouter models, AiTriageProperties properties,
                           SingleModerationProperties single, SingleKeyModerationProvider singleKey, com.FoodtimeNeo.venue.service.VenueReviewService venues) {
        this.store = store; this.openai = openai; this.fake = fake;
        this.images = images; this.moderation = moderation; this.community = community;
        this.triageExecutor = triageExecutor; this.models = models; this.properties = properties;
        this.single = single; this.singleKey = singleKey;this.venues=venues;
    }

    /** 单 key 模式启动确认：明确当前生效的是直判还是旧链路。 */
    @jakarta.annotation.PostConstruct
    void logMode() {
        if (single.enabled()) {
            LOG.info("AI single-key mode ACTIVE model={}: rotation, escalation, fallback and Redis model map disabled",
                    single.model());
        } else {
            LOG.info("AI chain mode active provider={}", properties.provider());
        }
    }

    @Scheduled(fixedDelayString = "${app.ai.triage.interval:PT5M}",
            initialDelayString = "${app.ai.triage.initial-delay:PT1M}")
    public void scheduled() {
        triageOnce();
    }

    /** Diagnoses a batch of pending submissions; returns the number of verdicts recorded. */
    public int triageOnce() {
        AiProvider provider = pick();
        int checked = 0;
        for (var item : store.pendingReviews(properties.batchSize())) {
            try {
                checked += diagnosePendingReview(provider, item);
            } catch (RuntimeException exception) {
                LOG.error("AI review triage failed for {}", item.id(), exception);
                break;
            }
        }
        for (var item : store.pendingPhotos(properties.batchSize())) {
            try {
                checked += diagnosePendingPhoto(provider, item);
            } catch (RuntimeException exception) {
                LOG.error("AI photo triage failed for {}", item.id(), exception);
                break;
            }
        }
        for(var item:store.pendingDishes(properties.batchSize())) {
            try {checked+=diagnosePendingDish(provider,item);}
            catch(RuntimeException exception){LOG.error("AI dish triage deferred for {}",item.id(),exception);break;}
        }
        for(var item:store.pendingCatalogRejections(properties.autoRejectAbove(),properties.batchSize())) {
            try {moderation.recordCatalogVerdict(item.type(),item.id(),item.verdict());}
            catch(RuntimeException exception){LOG.error("AI catalog rejection deferred for {}",item.id(),exception);break;}
        }
        for (var item : store.pendingCommunityPosts(properties.batchSize())) {
            try {
                checked += diagnosePendingCommunityPost(provider, item);
            } catch (RuntimeException exception) {
                if (!(exception instanceof AiUnavailableException)) {
                    community.routePostToManual(item.id(),item.revision(),"ai_unavailable");
                }
                LOG.error("AI community triage failed for {}", item.id(), exception);
            }
        }
        for (var item : store.pendingCommunityComments(properties.batchSize())) {
            try {
                checked += diagnosePendingCommunityComment(provider, item);
            } catch (RuntimeException exception) {
                if (!(exception instanceof AiUnavailableException)) {
                    community.routeToManual("community-comment",item.id(),"ai_unavailable");
                }
                LOG.error("AI community comment triage failed for {}", item.id(), exception);
            }
        }
        for (var item : store.pendingReviewReplies(properties.batchSize())) {
            try { checked += diagnosePendingReviewReply(provider,item); }
            catch (RuntimeException e) { LOG.error("AI reply triage deferred for {}",item.id(),e); break; }
        }
        for(var item:venues.pending(properties.batchSize(),null)) {
            try {checked+=diagnoseVenue(provider,item);}catch(RuntimeException e){LOG.warn("AI venue triage deferred for {}",item.id(),e);}
        }
        if (checked > 0) LOG.info("AI triage diagnosed {} submissions", checked);
        return checked;
    }

    /**
     * Instant path: a new submission is diagnosed within seconds of creation.
     * Runs after the request transaction commits so the row is visible; the work
     * itself is handed to the bounded pool (a full pool drops the task and the
     * scheduled sweep retries it). Anything failing here stays quiet.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onSubmissionCreated(SubmissionDiagnoseEvent event) {
        LOG.info("AI instant received {} {}", event.type(), event.submissionId());
        try {
            triageExecutor.execute(() -> diagnoseAsync(event));
        } catch (java.util.concurrent.RejectedExecutionException full) {
            LOG.warn("AI instant pool full, deferred {} {}, sweep will retry", event.type(), event.submissionId());
        }
    }

    private void diagnoseAsync(SubmissionDiagnoseEvent event) {
        try {
            AiProvider provider = pick();
            if (com.FoodtimeNeo.venue.service.VenueReviewService.isType(event.type())) {
                venues.pending(1,event.submissionId()).stream().findFirst().ifPresent(item->diagnoseVenue(provider,item));
            } else if ("review".equals(event.type())) {
                store.pendingReview(event.submissionId()).ifPresent(item -> diagnosePendingReview(provider, item));
            } else if ("photo".equals(event.type())) {
                store.pendingPhoto(event.submissionId()).ifPresent(item -> diagnosePendingPhoto(provider, item));
            } else if ("dish".equals(event.type())) {
                store.pendingDish(event.submissionId()).ifPresent(item -> diagnosePendingDish(provider,item));
            } else if ("community-post".equals(event.type())) {
                store.pendingCommunityPost(event.submissionId()).ifPresent(item -> diagnosePendingCommunityPost(provider, item));
            } else if ("dish-review-reply".equals(event.type())) {
                store.pendingReviewReply(event.submissionId()).ifPresent(item -> diagnosePendingReviewReply(provider,item));
            } else if ("community-comment".equals(event.type())) {
                store.pendingCommunityComment(event.submissionId()).ifPresent(item -> diagnosePendingCommunityComment(provider, item));
            }
        } catch (RuntimeException exception) {
            if (event.type().equals("community-comment") && !(exception instanceof AiUnavailableException)) {
                community.routeToManual(event.type(),event.submissionId(),"ai_unavailable");
            }
            LOG.warn("AI instant triage deferred for {} {}, sweep will retry: {}",
                    event.type(), event.submissionId(), exception.toString());
        }
    }

    private int diagnoseVenue(AiProvider provider,com.FoodtimeNeo.venue.dto.VenueResponses.Pending item) {
        AiVerdict verdict=item.type().endsWith("-reply")?diagnoseCommunityText(provider,item.content()):diagnoseReview(provider,item.rating(),item.content());
        return venues.recordVerdict(item,verdict);
    }
    private AiProvider pick() {
        if (single.enabled()) return singleKey;
        return "fake".equals(properties.provider()) ? fake : openai;
    }

    /** 单 key 模式下旧链路（升级、兜底、Redis 模型映射）一律不进入。 */
    private boolean singleMode() {
        return single.enabled();
    }

    /** Returns 1 when a verdict was recorded, 0 when deferred to the sweep. */
    private int diagnosePendingReview(AiProvider provider, AiModerationStore.PendingReview item) {
        try {
            AiVerdict verdict = diagnoseReview(provider, item.rating(), item.content());
            int rows = store.insert(UUID.randomUUID(), "review", item.id(), verdict.riskLevel(),
                    BigDecimal.valueOf(verdict.confidence()), verdict.labels().toArray(new String[0]),
                    verdict.reason(), verdict.model());
            maybeAutoDecide(verdict, "review", item.id());
            return rows;
        } catch (AiUnavailableException exception) {
            LOG.warn("AI review triage deferred for {}: {}", item.id(), exception.getCode());
            return 0;
        }
    }

    /**
     * Hard verdicts execute immediately: confident LOW approves, confident HIGH rejects.
     * Catalog/photo decisions use the separate atomic rejection-only path below.
     * Races with a human decision are absorbed.
     */
    private void maybeAutoDecide(AiVerdict verdict, String type, UUID submissionId) {
        if (!"review".equals(type) && !"community-post".equals(type) && !"community-comment".equals(type) && !"dish-review-reply".equals(type)) return;
        double approveAbove = "community-post".equals(type)
                ? properties.communityApproveAbove()
                : properties.autoApproveAbove();
        boolean approve = verdict.riskLevel().equals("LOW") && verdict.confidence() >= approveAbove;
        boolean reject = verdict.riskLevel().equals("HIGH") && verdict.confidence() >= properties.autoRejectAbove();
        if (!approve && !reject) return;
        try {
            moderation.autoDecide(type, submissionId, verdict, approve);
            LOG.info("AI auto-{} review {}", approve ? "approved" : "rejected", submissionId);
        } catch (BusinessException busy) {
            LOG.warn("AI auto-decision skipped for {}: {}", submissionId, busy.getCode());
        }
    }

    /** Returns 1 when a verdict was recorded, 0 when deferred to the sweep. */
    private int diagnosePendingPhoto(AiProvider provider, AiModerationStore.PendingPhoto item) {
        try {
            ImageStorageService.StagedFile file = images.stagedThumbnail(fileId(item.imageUrl()));
            if(item.reviewSubmissionId()!=null) {
                AiVerdict verdict = diagnoseDishPhoto(provider,file.bytes(),file.contentType(),item.dishName());
                return moderation.recordReviewPhotoVerdict(item.id(),verdict);
            }
            AiVerdict verdict = diagnosePhoto(provider, file.bytes(), file.contentType());
            return moderation.recordCatalogVerdict("photo",item.id(),verdict);
        } catch (AiUnavailableException exception) {
            LOG.warn("AI photo triage deferred for {}: {}", item.id(), exception.getCode());
            return 0;
        } catch (BusinessException missing) {
            if (!"IMAGE_NOT_FOUND".equals(missing.getCode())) throw missing;
            // Staging file lost (manual deletion or volume loss): flag it so a human rejects the submission.
            return moderation.recordCatalogVerdict("photo",item.id(),missingImage(missing));
        } catch (IOException exception) {
            LOG.warn("AI photo triage deferred for {}: staging file unreadable", item.id());
            return 0;
        }
    }

    private int diagnosePendingDish(AiProvider provider,AiModerationStore.PendingDish item) {
        try {
            AiVerdict text=diagnoseCommunityText(provider,item.name()+"\n"+(item.content()==null?"":item.content()));
            // A proven text violation is sufficient to reject; otherwise inspect the image too.
            if("HIGH".equals(text.riskLevel())&&text.confidence()>=properties.autoRejectAbove())
                return moderation.recordCatalogVerdict("dish",item.id(),new AiVerdict(text.riskLevel(),text.confidence(),text.labels(),"文字："+text.reason(),text.model()));
            ImageStorageService.StagedFile file=images.stagedThumbnail(fileId(item.imageUrl()));
            AiVerdict image=diagnosePhoto(provider,file.bytes(),file.contentType());
            return moderation.recordCatalogVerdict("dish",item.id(),catalogVerdict(text,image));
        } catch(AiUnavailableException unavailable) {
            LOG.warn("AI dish triage deferred for {}: {}",item.id(),unavailable.getCode());return 0;
        } catch(BusinessException missing) {
            if(!"IMAGE_NOT_FOUND".equals(missing.getCode()))throw missing;
            return moderation.recordCatalogVerdict("dish",item.id(),missingImage(missing));
        } catch(IOException unreadable) {
            LOG.warn("AI dish triage deferred for {}: staging file unreadable",item.id());return 0;
        }
    }

    private static AiVerdict missingImage(BusinessException missing) {
        // Infrastructure failure is advice for a human, never a model-issued rejection.
        return new AiVerdict("HIGH",1.0,List.of("文件缺失"),missing.getMessage()+"，无法完成审核，请人工核对","system");
    }

    /** Keep the strongest risk; clean advice uses the weaker confidence of text and image. */
    static AiVerdict catalogVerdict(AiVerdict text,AiVerdict image) {
        AiVerdict chosen;
        int t=riskOrder(text.riskLevel()),i=riskOrder(image.riskLevel());
        if(t!=i)chosen=t>i?text:image;
        else if(t==0)chosen=text.confidence()<=image.confidence()?text:image;
        else chosen=text.confidence()>=image.confidence()?text:image;
        var labels=new java.util.LinkedHashSet<String>();labels.addAll(text.labels());labels.addAll(image.labels());
        String reason="文字（"+text.model()+"）："+text.reason()+"；图片（"+image.model()+"）："+image.reason();
        int end=reason.offsetByCodePoints(0,Math.min(500,reason.codePointCount(0,reason.length())));
        return new AiVerdict(chosen.riskLevel(),chosen.confidence(),labels.stream().limit(10).toList(),reason.substring(0,end),chosen.model());
    }
    private static int riskOrder(String risk){return switch(risk){case "HIGH"->2;case "MEDIUM"->1;default->0;};}

    /**
     * Community post: text goes through the review chain, every attached image
     * through the photo chain. Any HIGH rejects; approval needs a confident LOW text
     * and confident LOW on every image. Missing staging files are flagged, not dropped.
     */
    private void maybeAutoDecidePost(AiVerdict verdict,AiModerationStore.PendingCommunityPost item) {
        boolean approve=verdict.riskLevel().equals("LOW")&&verdict.confidence()>=properties.communityApproveAbove();
        boolean reject=verdict.riskLevel().equals("HIGH")&&verdict.confidence()>=properties.autoRejectAbove();
        if(!approve&&!reject)return;
        try{moderation.autoDecidePost(item.id(),item.revision(),verdict,approve);}
        catch(BusinessException changed){LOG.info("AI post decision skipped for {}: {}",item.id(),changed.getCode());}
    }

    private int diagnosePendingCommunityPost(AiProvider provider, AiModerationStore.PendingCommunityPost item) {
        try {
            AiVerdict text = diagnoseCommunityText(provider, item.content());
            int rows = moderation.recordPostVerdict(item.id(),item.revision(),text);
            if(rows<0)return 0;
            if (text.riskLevel().equals("HIGH") && text.confidence() >= properties.autoRejectAbove()) {
                maybeAutoDecidePost(text,item);
                return rows;
            }
            boolean imagesClean = true;
            for (var image : community.postImages(item.id())) {
                AiVerdict seen = diagnoseCommunityImage(provider, item.id(), item.revision(), image);
                if (seen != null && seen.riskLevel().equals("HIGH")
                        && seen.confidence() >= properties.autoRejectAbove()) {
                    maybeAutoDecidePost(new AiVerdict("HIGH", seen.confidence(), seen.labels(),
                            "配图" + seen.reason(), seen.model()), item);
                    community.routePostToManual(item.id(),item.revision(),"uncertain");
                    return rows;
                }
                if (seen == null) {
                    LOG.warn("AI community image deferred for {}; sweep will retry", item.id());
                    return 0;
                }
                if (!seen.riskLevel().equals("LOW")
                        || seen.confidence() < properties.communityApproveAbove()) {
                    imagesClean = false;
                }
            }
            if (imagesClean) maybeAutoDecidePost(text,item);
            else if (text.riskLevel().equals("LOW")
                    && text.confidence() >= properties.communityApproveAbove()) {
                LOG.info("AI community post {} stays human: an image needs a human look", item.id());
            }
            community.routePostToManual(item.id(),item.revision(),"uncertain");
            return rows;
        } catch (AiUnavailableException exception) {
            LOG.warn("AI community triage deferred for {}: {} (sweep will retry)",
                    item.id(), exception.getCode());
            return 0;
        } catch(RuntimeException failure) {
            community.routePostToManual(item.id(),item.revision(),"ai_unavailable");
            throw failure;
        }
    }

    /** Community comment: text chain only, then the same auto thresholds. */
    private int diagnosePendingCommunityComment(AiProvider provider, AiModerationStore.PendingCommunityComment item) {
        try {
            AiVerdict verdict = diagnoseCommunityText(provider, item.content());
            int rows = store.insert(UUID.randomUUID(), "community-comment", item.id(), verdict.riskLevel(),
                    BigDecimal.valueOf(verdict.confidence()), verdict.labels().toArray(new String[0]),
                    verdict.reason(), verdict.model());
            maybeAutoDecide(verdict, "community-comment", item.id());
            community.routeToManual("community-comment",item.id(),"uncertain");
            return rows;
        } catch (AiUnavailableException exception) {
            LOG.warn("AI community comment triage deferred for {}: {} (sweep will retry)",
                    item.id(), exception.getCode());
            return 0;
        }
    }

    private int diagnosePendingReviewReply(AiProvider provider,AiModerationStore.PendingReviewReply item) {
        try {
            AiVerdict verdict=diagnoseCommunityText(provider,item.content());
            int rows=store.insert(UUID.randomUUID(),"dish-review-reply",item.id(),verdict.riskLevel(),
                    BigDecimal.valueOf(verdict.confidence()),verdict.labels().toArray(new String[0]),verdict.reason(),verdict.model());
            maybeAutoDecide(verdict,"dish-review-reply",item.id());
            return rows;
        } catch(AiUnavailableException e) {LOG.warn("AI reply triage deferred for {}",item.id());return 0;}
    }

    private AiVerdict diagnoseCommunityText(AiProvider provider, String content) throws AiUnavailableException {
        if (singleMode()) return provider.checkText(single.model(), content);
        AiVerdict first;
        try {
            first = provider.checkText(models.primary(), content);
        } catch (AiUnavailableException primaryFailed) {
            return diagnoseCommunityTextFallback(provider, primaryFailed, content);
        }
        if (needsEscalation(first)) {
            try {
                return provider.checkText(models.escalation(), content);
            } catch (AiUnavailableException escalated) {
                LOG.warn("AI escalation deferred, keeping primary verdict");
                return first;
            }
        }
        return first;
    }

    private AiVerdict diagnoseCommunityTextFallback(AiProvider provider, AiUnavailableException primaryFailed,
                                                    String content) throws AiUnavailableException {
        if (!notBlank(models.fallback()) || models.fallback().equals(models.primary())) {
            throw primaryFailed;
        }
        LOG.warn("AI primary unavailable, trying fallback");
        return provider.checkText(models.fallback(), content);
    }

    /**
     * Diagnoses one attached image; null means deferred (sweep retries),
     * a HIGH system verdict means the staging file is gone.
     */
    private AiVerdict diagnoseCommunityImage(AiProvider provider, UUID postId, long revision, CommunityStore.ImageRef image) throws AiUnavailableException {
        try {
            ImageStorageService.StagedFile file = images.stagedThumbnail(fileId(image.url()));
            AiVerdict verdict = diagnosePhoto(provider, file.bytes(), file.contentType());
            moderation.recordPostImageVerdict(postId,revision,image.id(),verdict);
            return verdict;
        } catch (BusinessException missing) {
            if (!"IMAGE_NOT_FOUND".equals(missing.getCode())) throw missing;
            AiVerdict gone = new AiVerdict("HIGH", 1.0, List.of("文件缺失"),
                    missing.getMessage() + "，无法完成审核", "system");
            moderation.recordPostImageVerdict(postId,revision,image.id(),gone);
            return gone;
        } catch (IOException exception) {
            LOG.warn("AI community image triage deferred for {}: staging file unreadable", image.id());
            return null;
        }
    }

    private AiVerdict diagnoseReview(AiProvider provider, int rating, String content) throws AiUnavailableException {
        if (singleMode()) return provider.checkReview(single.model(), rating, content);
        AiVerdict first;
        try {
            first = provider.checkReview(models.primary(), rating, content);
        } catch (AiUnavailableException primaryFailed) {
            return diagnoseReviewFallback(provider, primaryFailed, rating, content);
        }
        if (needsEscalation(first)) {
            try {
                return provider.checkReview(models.escalation(), rating, content);
            } catch (AiUnavailableException escalated) {
                LOG.warn("AI escalation deferred, keeping primary verdict");
                return first;
            }
        }
        return first;
    }

    /**
     * Escalate when the fast model is unsure: LOW below the confidence threshold,
     * or any MEDIUM (the fast model punts edge cases there; the stronger model
     * separates them). Never escalate when no distinct escalation model is set.
     */
    private boolean needsEscalation(AiVerdict first) {
        if (!notBlank(models.escalation()) || models.escalation().equals(models.primary())) {
            return false;
        }
        if (first.riskLevel().equals("MEDIUM")) return true;
        return first.riskLevel().equals("LOW") && first.confidence() < properties.escalationBelowConfidence();
    }

    private AiVerdict diagnoseReviewFallback(AiProvider provider, AiUnavailableException primaryFailed,
                                             int rating, String content) throws AiUnavailableException {
        if (!notBlank(models.fallback()) || models.fallback().equals(models.primary())) {
            throw primaryFailed;
        }
        LOG.warn("AI primary unavailable, trying fallback");
        return provider.checkReview(models.fallback(), rating, content);
    }

    private AiVerdict diagnosePhoto(AiProvider provider, byte[] image, String contentType) throws AiUnavailableException {
        if (singleMode()) return provider.checkImage(single.model(), image, contentType);
        try {
            return provider.checkImage(models.photo(), image, contentType);
        } catch (AiUnavailableException primaryFailed) {
            if (!notBlank(models.fallback()) || models.fallback().equals(models.photo())) {
                throw primaryFailed;
            }
            LOG.warn("AI photo model unavailable, trying fallback");
            return provider.checkImage(models.fallback(), image, contentType);
        }
    }

    private AiVerdict diagnoseDishPhoto(AiProvider provider,byte[] image,String contentType,String dishName) {
        if(singleMode())return provider.checkDishImage(single.model(),image,contentType,dishName);
        try{return provider.checkDishImage(models.photo(),image,contentType,dishName);}
        catch(AiUnavailableException failure){
            if(!notBlank(models.fallback())||models.fallback().equals(models.photo()))throw failure;
            return provider.checkDishImage(models.fallback(),image,contentType,dishName);
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** Staged files are addressed by the file id embedded in the image reference. */
    private static UUID fileId(String imageUrl) {
        try {
            if (imageUrl == null || !imageUrl.startsWith("/api/v1/media/")) throw new IllegalArgumentException();
            return UUID.fromString(imageUrl.substring("/api/v1/media/".length()));
        } catch (IllegalArgumentException invalid) {
            throw new BusinessException("IMAGE_NOT_FOUND", "图片引用无效", HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
