package com.citywalk.content.web;

import com.citywalk.content.domain.ContentEntity;
import com.citywalk.content.domain.ContentStatus;
import com.citywalk.content.search.ContentSearcher;
import com.citywalk.content.service.ContentService;
import com.citywalk.platform.common.api.ApiResponse;
import com.citywalk.platform.common.auth.AuthContext;
import com.citywalk.platform.common.auth.RequireAuth;
import com.citywalk.platform.common.auth.UserRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/v1/contents")
@RequiredArgsConstructor
public class ContentController {

    private final ContentService contentService;
    private final ContentSearcher contentSearcher;

    @RequireAuth
    @PostMapping
    public ApiResponse<Long> publish(@Valid @RequestBody PublishRequest req) {
        ContentEntity content = new ContentEntity();
        content.setAuthorId(AuthContext.currentUid());
        content.setType(req.type() == null ? 1 : req.type());
        content.setTitle(req.title());
        content.setBody(req.body());
        content.setPoiIds(req.poiIds());
        content.setLng(req.lng());
        content.setLat(req.lat());
        return ApiResponse.ok(contentService.publish(content));
    }

    /** 状态迁移入口:审核通过/驳回/下线都走这里,由状态机守卫 */
    @RequireAuth(roles = {UserRole.ADMIN})
    @PostMapping("/{contentId}/status")
    public ApiResponse<Void> transition(@PathVariable long contentId,
                                        @Valid @RequestBody StatusRequest req) {
        contentService.transition(contentId, ContentStatus.of(req.target()));
        return ApiResponse.ok();
    }

    @GetMapping("/{contentId}")
    public ApiResponse<ContentEntity> get(@PathVariable long contentId) {
        return ApiResponse.ok(contentService.get(contentId));
    }

    /** 全文搜索:ES(profile=full)/ DB LIKE 兜底,同一接口 */
    @GetMapping("/search")
    public ApiResponse<List<ContentEntity>> search(@RequestParam String keyword,
                                                   @RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(contentSearcher.search(keyword, Math.min(Math.max(limit, 1), 50)));
    }

    public record PublishRequest(
            Integer type,
            @NotBlank(message = "标题不能为空") String title,
            String body,
            String poiIds,
            Double lng,
            Double lat) {
    }

    public record StatusRequest(@NotNull(message = "target 状态不能为空") Integer target) {
    }
}
