package io.github.fhfzfy1231.githubstore.endpoint;

import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.core.extension.attachment.Policy;
import run.halo.app.core.extension.endpoint.CustomEndpoint;
import run.halo.app.extension.GroupVersion;
import run.halo.app.extension.ReactiveExtensionClient;
import io.github.fhfzfy1231.githubstore.handler.GitHubAttachmentHandler;
import io.github.fhfzfy1231.githubstore.model.GitHubGlobalSettings;
import io.github.fhfzfy1231.githubstore.service.AttachmentCache;
import io.github.fhfzfy1231.githubstore.service.GitHubApiClient;
import io.github.fhfzfy1231.githubstore.service.SettingsService;
/**
 * 附件内容代理。
 *
 * <p>这是支持私有仓库的关键：浏览器无法直接访问私有仓库的文件，
 * 因此由 Halo 服务端持令牌取回内容再转发给访客。</p>
 *
 * <p>路由为 {@code GET /apis/githubstore.halo.run/v1alpha1/attachments/{name}/raw}，
 * 该资源被聚合到 anonymous 角色，前台无需登录即可访问。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AttachmentProxyEndpoint implements CustomEndpoint {

    private final ReactiveExtensionClient client;
    private final SettingsService settingsService;
    private final GitHubApiClient gitHubApiClient;
    private final AttachmentCache cache;

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        return RouterFunctions.route()
            .GET("/attachments/{name}/raw", this::raw)
            .build();
    }

    @Override
    public GroupVersion groupVersion() {
        return new GroupVersion("githubstore.halo.run", "v1alpha1");
    }

    private Mono<ServerResponse> raw(ServerRequest request) {
        var name = request.pathVariable("name");

        return settingsService.globalSettings()
            .doOnNext(settings -> cache.configure(settings.cacheMaxMbOrDefault()))
            .flatMap(settings -> loadAttachment(name)
                .flatMap(attachment -> deliver(attachment, settings)))
            .switchIfEmpty(Mono.defer(() -> notFound("附件不存在")))
            .onErrorResume(error -> {
                log.warn("代理读取附件 {} 失败", name, error);
                return notFound("附件内容读取失败");
            });
    }

    private Mono<Attachment> loadAttachment(String name) {
        return client.fetch(Attachment.class, name);
    }

    private Mono<ServerResponse> deliver(Attachment attachment, GitHubGlobalSettings settings) {
        var annotations = attachment.getMetadata().getAnnotations();
        var repoPath = annotations == null
            ? null : annotations.get(GitHubAttachmentHandler.ANNOTATION_PATH);
        if (repoPath == null || repoPath.isBlank()) {
            return notFound("该附件不是 GitHub 仓库存储，或无对应文件路径");
        }

        var policyName = attachment.getSpec() == null
            ? null : attachment.getSpec().getPolicyName();
        if (policyName == null || policyName.isBlank()) {
            return notFound("附件缺少存储策略信息");
        }

        var mediaType = resolveMediaType(attachment);

        var cached = cache.get(attachment.getMetadata().getName());
        if (cached != null) {
            return respond(cached, mediaType);
        }

        return client.fetch(Policy.class, policyName)
            .flatMap(settingsService::policySettings)
            .flatMap(policySettings -> gitHubApiClient.read(policySettings, repoPath)
                .doOnNext(content -> cache.put(attachment.getMetadata().getName(), content)))
            .flatMap(content -> respond(content, mediaType))
            .switchIfEmpty(Mono.defer(() -> notFound("无法读取附件内容")));
    }

    private Mono<ServerResponse> respond(byte[] content, MediaType mediaType) {
        return ServerResponse.ok()
            .contentType(mediaType)
            .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
            .header(HttpHeaders.CONTENT_LENGTH, String.valueOf(content.length))
            .body(BodyInserters.fromValue(content));
    }

    private MediaType resolveMediaType(Attachment attachment) {
        var declared = attachment.getSpec() == null
            ? null : attachment.getSpec().getMediaType();
        if (declared != null && !declared.isBlank()) {
            try {
                return MediaType.parseMediaType(declared);
            } catch (Exception ignored) {
                // 媒体类型非法时回退到按文件名推断
            }
        }
        var displayName = attachment.getSpec() == null
            ? null : attachment.getSpec().getDisplayName();
        return MediaTypeFactory.getMediaType(displayName)
            .orElse(MediaType.APPLICATION_OCTET_STREAM);
    }

    private Mono<ServerResponse> notFound(String message) {
        return ServerResponse.status(HttpStatus.NOT_FOUND)
            .contentType(MediaType.TEXT_PLAIN)
            .bodyValue(message);
    }
}
