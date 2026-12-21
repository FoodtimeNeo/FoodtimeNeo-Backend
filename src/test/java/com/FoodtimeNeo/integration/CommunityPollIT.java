package com.FoodtimeNeo.integration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CommunityPollIT extends IntegrationApiSupport {

    private Map<String, Object> pollPost(String title, String content, String question, List<String> options) {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("title", title);
        payload.put("content", content);
        payload.put("clientRequestId", UUID.randomUUID());
        payload.put("imageUrls", List.of());
        payload.put("poll", Map.of("question", question, "options", options));
        return payload;
    }

    private void decide(Browser admin, UUID id, long revision, String action) throws Exception {
        var res = admin.call("POST", "/api/v1/admin/community/posts/" + id,
                Map.of("action", action, "reason", "核验通过", "contentRevision", revision));
        assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
    }

    @Test
    void imagelessPollPostLifecycleVotingLockAndModeration() throws Exception {
        Browser author = login(owner), voter = login(other), admin = login(account("admin"));

        // 无图且无投票仍被拒绝
        assertThat(author.call("POST", "/api/v1/community/posts", Map.of(
                "title", "纯文字无投票", "content", "应当拒绝",
                "clientRequestId", UUID.randomUUID(), "imageUrls", List.of())).statusCode()).isEqualTo(400);

        // 带投票可不传图片，且幂等重试须一致
        var createdPayload = pollPost("中午吃啥", "纠结了半小时", "今天中午吃哪家？", List.of("学一瓦罐汤", "留园麻辣烫", "明湖小炒"));
        var created = author.call("POST", "/api/v1/community/posts", createdPayload);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(202);
        UUID postId = UUID.fromString(body(created).path("data").path("id").asString());

        assertThat(author.call("POST", "/api/v1/community/posts", createdPayload).statusCode()).isEqualTo(202);
        var conflictRetry = new LinkedHashMap<>(createdPayload);
        conflictRetry.put("poll", Map.of("question", "换个题目", "options", List.of("A", "B")));
        assertThat(author.call("POST", "/api/v1/community/posts", conflictRetry).statusCode()).isEqualTo(409);

        // 过审前对他人不可见且不可投票
        assertThat(voter.call("GET", "/api/v1/community/posts/" + postId, null).statusCode()).isEqualTo(404);
        var beforeApproval = body(author.call("GET", "/api/v1/community/posts/" + postId, null)).path("data");
        assertThat(beforeApproval.path("pollLocked").asBoolean()).isFalse();
        assertThat(beforeApproval.path("poll").path("resultsVisible").asBoolean()).isFalse();
        UUID pendingOptId = UUID.fromString(beforeApproval.path("poll").path("options").get(0).path("id").asString());
        assertThat(author.call("POST", "/api/v1/community/posts/" + postId + "/poll/vote",
                Map.of("optionId", pendingOptId)).statusCode()).isEqualTo(404);

        // 过审前可修改投票并记录版本快照
        var pendingEdit = new LinkedHashMap<String, Object>();
        pendingEdit.put("expectedRevision", 1);
        pendingEdit.put("clientRequestId", UUID.randomUUID());
        pendingEdit.put("title", "中午吃啥（更新）");
        pendingEdit.put("content", "新增一个选项");
        pendingEdit.put("imageUrls", List.of());
        pendingEdit.put("poll", Map.of("question", "中午吃哪家更好？", "options", List.of("学一瓦罐汤", "明湖小炒")));
        assertThat(author.call("PUT", "/api/v1/community/posts/" + postId, pendingEdit).statusCode()).isEqualTo(200);

        // 审核详情包含完整投票信息
        var adminDetail = body(admin.call("GET", "/api/v1/admin/community/posts/" + postId, null)).path("data").path("post");
        assertThat(adminDetail.path("poll").path("question").asString()).isEqualTo("中午吃哪家更好？");
        assertThat(adminDetail.path("poll").path("options")).hasSize(2);

        // 审核通过后，pollLocked 置为 true
        decide(admin, postId, 2, "approve");

        // 未投票前不可看到分项票数与比例
        var voterBefore = body(voter.call("GET", "/api/v1/community/posts/" + postId, null)).path("data").path("poll");
        assertThat(voterBefore.path("resultsVisible").asBoolean()).isFalse();
        assertThat(voterBefore.path("myOptionId").isNull()).isTrue();
        assertThat(voterBefore.path("options").get(0).path("voteCount").isNull()).isTrue();
        assertThat(voterBefore.path("options").get(0).path("percentage").isNull()).isTrue();

        UUID opt1 = UUID.fromString(voterBefore.path("options").get(0).path("id").asString());
        UUID opt2 = UUID.fromString(voterBefore.path("options").get(1).path("id").asString());

        // 并发双投同用户仅允许一次成功，另一次返回 409 POLL_ALREADY_VOTED
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var voter2 = login(other);
            var f1 = pool.submit(() -> {
                barrier.await();
                return voter.call("POST", "/api/v1/community/posts/" + postId + "/poll/vote", Map.of("optionId", opt1)).statusCode();
            });
            var f2 = pool.submit(() -> {
                barrier.await();
                return voter2.call("POST", "/api/v1/community/posts/" + postId + "/poll/vote", Map.of("optionId", opt2)).statusCode();
            });
            assertThat(List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS))).containsExactlyInAnyOrder(200, 409);
        }

        // 已投票用户再次改投返回 409
        var revote = voter.call("POST", "/api/v1/community/posts/" + postId + "/poll/vote", Map.of("optionId", opt2));
        assertThat(revote.statusCode()).isEqualTo(409);
        assertThat(body(revote).path("code").asString()).isEqualTo("POLL_ALREADY_VOTED");

        // 作者尚未投票，仍看不到结果；投票后看到累计结果与百分比
        var authorBefore = body(author.call("GET", "/api/v1/community/posts/" + postId, null)).path("data").path("poll");
        assertThat(authorBefore.path("resultsVisible").asBoolean()).isFalse();
        assertThat(authorBefore.path("totalVotes").asLong()).isEqualTo(1L);

        UUID voterChosen = UUID.fromString(body(voter.call("GET", "/api/v1/community/posts/" + postId, null))
                .path("data").path("poll").path("myOptionId").asString());
        UUID authorChoice = voterChosen.equals(opt1) ? opt2 : opt1;
        var authorVoted = author.call("POST", "/api/v1/community/posts/" + postId + "/poll/vote", Map.of("optionId", authorChoice));
        assertThat(authorVoted.statusCode()).isEqualTo(200);
        var authorPoll = body(authorVoted).path("data");
        assertThat(authorPoll.path("resultsVisible").asBoolean()).isTrue();
        assertThat(authorPoll.path("totalVotes").asLong()).isEqualTo(2L);
        assertThat(authorPoll.path("options").get(0).path("voteCount").asLong()).isEqualTo(1L);
        assertThat(authorPoll.path("options").get(0).path("percentage").asDouble()).isEqualTo(50.0);

        // 过审后编辑帖子：改动投票或移除投票均被拒绝 (409 POLL_LOCKED)，保持原投票编辑正文允许且保留票数
        var tamperedPollEdit = new LinkedHashMap<String, Object>();
        tamperedPollEdit.put("expectedRevision", 2);
        tamperedPollEdit.put("clientRequestId", UUID.randomUUID());
        tamperedPollEdit.put("title", "中午吃啥（更新）");
        tamperedPollEdit.put("content", "试图改投票");
        tamperedPollEdit.put("imageUrls", List.of());
        tamperedPollEdit.put("poll", Map.of("question", "改题", "options", List.of("学一瓦罐汤", "明湖小炒")));
        var tampered = author.call("PUT", "/api/v1/community/posts/" + postId, tamperedPollEdit);
        assertThat(tampered.statusCode()).isEqualTo(409);
        assertThat(body(tampered).path("code").asString()).isEqualTo("POLL_LOCKED");

        var removePollEdit = new LinkedHashMap<>(tamperedPollEdit);
        removePollEdit.remove("poll");
        assertThat(author.call("PUT", "/api/v1/community/posts/" + postId, removePollEdit).statusCode()).isEqualTo(409);

        var bodyOnlyEdit = new LinkedHashMap<>(tamperedPollEdit);
        bodyOnlyEdit.put("content", "补充一下：只改正文不改投票");
        bodyOnlyEdit.put("poll", Map.of("question", "中午吃哪家更好？", "options", List.of("学一瓦罐汤", "明湖小炒")));
        assertThat(author.call("PUT", "/api/v1/community/posts/" + postId, bodyOnlyEdit).statusCode()).isEqualTo(200);
        var afterEdit = body(author.call("GET", "/api/v1/community/posts/" + postId, null)).path("data");
        assertThat(afterEdit.path("pollLocked").asBoolean()).isTrue();
        assertThat(afterEdit.path("poll").path("totalVotes").asLong()).isEqualTo(2L);
    }
}
