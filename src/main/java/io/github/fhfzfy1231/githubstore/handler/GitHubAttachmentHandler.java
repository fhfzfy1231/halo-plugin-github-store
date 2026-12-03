package io.github.fhfzfy1231.githubstore.handler;

import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.pf4j.Extension;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Attachment;
import run.halo.app.core.extension.attachment.Attachment.AttachmentStatus;
import run.halo.app.core.extension.attachment.Policy;
import run.halo.app.core.extension.attachment.endpoint.AttachmentHandler;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.Metadata;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;
import io.github.fhfzfy1231.githubstore.service.GitHubApiClient;
import io.github.fhfzfy1231.githubstore.service.SettingsService;
import io.github.fhfzfy1231.githubstore.service.SiteUrlService;
import io.github.fhfzfy1231.githubstore.service.StoragePathResolver;

/**
 * 把 Halo 的附件读写挂到 GitHub 仓库上。
 *
 * <p>Halo 会把<b>所有</b> {@link AttachmentHandler} 依次调用并取第一个有返回值的，
 * 因此每个方法都必须先用 {@link #shouldHandle(Policy)} 过滤：
 * 只有自己这份「GitHub 仓库存储」策略的附件才处理，否则返回 {@code Mono.empty()}
 * 让下一个 handler 接手。缺少该过滤会抢占其他存储策略（如本地存储）的上传。</p>
 */
@Slf4j
@Extension
@Component
@RequiredArgsConstructor
public class GitHubAttachmentHandler implements AttachmentHandler {

    /**
     * 本插件 PolicyTemplate 的名称，与 policy-template.yaml 中的 metadata.name 一致。
     */
    public static final String TEMPLATE_NAME = "githubstore";

    /**
     * 附件注解：仓库内相对路径。
     */
    public static final String ANNOTATION_PATH = "githubstore.halo.run/path";

    /**
     * 附件注解：远端文件 blob sha。
     */
    public static final String ANNOTATION_SHA = "githubstore.halo.run/sha";

    private static final String COMMIT_MESSAGE_UPLOAD = "Upload via Halo";
    private static final String COMMIT_MESSAGE_DELETE = "Delete via Halo";

    private final GitHubApiClient gitHubApiClient;
    private final SettingsService settingsService;
    private final StoragePathResolver pathResolver;
    private final SiteUrlService siteUrlService;

    /**
     * 声明本处理器只负责 templateName 为 {@value #TEMPLATE_NAME} 的存储策略。
     */
    boolean shouldHandle(Policy policy) {
        return policy != null
            && policy.getSpec() != null
            && TEMPLATE_NAME.equals(policy.getSpec().getTemplateName());
    }

    @Override
    public Mono<Attachment> upload(UploadContext context) {
        return Mono.just(context)
            .filter(ctx -> shouldHandle(ctx.policy()))
            .flatMap(ctx -> {
                var filePart = ctx.file();
                return settingsService.policySettings(ctx.policy())
                    .flatMap(settings -> readBytes(filePart)
                        .flatMap(bytes -> verifySize(bytes, settings))
                        .flatMap(bytes -> {
                            var repoPath = pathResolver.resolve(settings, filePart.filename());
                            return gitHubApiClient
                                .upload(settings, repoPath, bytes, COMMIT_MESSAGE_UPLOAD)
                                .map(remote -> buildAttachment(remote.path(), remote.sha(),
                                    bytes.length, ctx.policy(), settings));
                        }));
            })
            .onErrorMap(this::friendlyError);
    }

    @Override
    public Mono<Attachment> delete(DeleteContext context) {
        return Mono.just(context)
            .filter(ctx -> shouldHandle(ctx.policy()))
            .flatMap(ctx -> {
                var attachment = ctx.attachment();
                var annotations = attachment.getMetadata().getAnnotations();
                var repoPath = annotations == null ? null : annotations.get(ANNOTATION_PATH);
                if (repoPath == null || repoPath.isBlank()) {
                    log.warn("附件 {} 没有记录仓库路径，跳过远端删除",
                        attachment.getMetadata().getName());
                    return Mono.just(attachment);
                }
                return settingsService.policySettings(ctx.policy())
                    .flatMap(settings -> {
                        if (!settings.shouldDeleteRemote()) {
                            log.info("策略已关闭远端同步删除，仅移除 Halo 记录: {}", repoPath);
                            return Mono.just(attachment);
                        }
                        var sha = Optional.ofNullable(annotations.get(ANNOTATION_SHA))
                            .orElse("");
                        return resolveSha(settings, repoPath, sha)
                            .flatMap(resolved -> gitHubApiClient.delete(settings, repoPath,
                                resolved, COMMIT_MESSAGE_DELETE))
                            .thenReturn(attachment);
                    })
                    // 远端删除失败不应阻断 Halo 侧删除，否则附件永远删不掉
                    .onErrorResume(error -> {
                        log.error("删除远端文件失败 path={}", repoPath, error);
                        return Mono.just(attachment);
                    });
            });
    }

    @Override
    public Mono<URI> getSharedURL(Attachment attachment, Policy policy, ConfigMap configMap,
                                  Duration ttl) {
        return getPermalink(attachment, policy, configMap);
    }

    @Override
    public Mono<URI> getPermalink(Attachment attachment, Policy policy, ConfigMap configMap) {
        if (!shouldHandle(policy)) {
            return Mono.empty();
        }
        var annotations = attachment.getMetadata().getAnnotations();
        var repoPath = annotations == null ? null : annotations.get(ANNOTATION_PATH);
        if (repoPath == null || repoPath.isBlank()) {
            return Mono.empty();
        }
        return settingsService.policySettings(policy)
            .map(settings -> URI.create(buildUrl(settings, attachment)));
    }

    /**
     * 根据访问方式生成对外 URL。
     *
     * <p>私有仓库必须走站点代理：jsDelivr 只服务公开仓库，对私有仓库返回 404。</p>
     */
    private String buildUrl(GitHubPolicySettings settings, Attachment attachment) {
        var repoPath = attachment.getMetadata().getAnnotations().get(ANNOTATION_PATH);
        if (settings.isCdnMode()) {
            return "https://%s/gh/%s/%s@%s/%s".formatted(
                settings.cdnHostOrDefault(), settings.getOwner(), settings.getRepo(),
                settings.branchOrDefault(), repoPath);
        }
        return siteUrlService.proxyUrl(attachment.getMetadata().getName());
    }

    /**
     * 删除前确保拿到有效 sha：注解里没有时回查远端，已不存在则用空 sha 走幂等删除。
     */
    private Mono<String> resolveSha(GitHubPolicySettings settings, String repoPath, String sha) {
        if (sha != null && !sha.isBlank()) {
            return Mono.just(sha);
        }
        return gitHubApiClient.stat(settings, repoPath)
            .map(GitHubApiClient.RemoteFile::sha)
            .onErrorResume(error -> {
                log.warn("回查文件 sha 失败，尝试用空 sha 删除 path={}", repoPath, error);
                return Mono.just("");
            });
    }

    private Attachment buildAttachment(String repoPath, String sha, long size, Policy policy,
                                       GitHubPolicySettings settings) {
        var metadata = new Metadata();
        metadata.setName(UUID.randomUUID().toString());
        var annotations = new HashMap<String, String>();
        annotations.put(ANNOTATION_PATH, repoPath);
        if (sha != null && !sha.isBlank()) {
            annotations.put(ANNOTATION_SHA, sha);
        }
        metadata.setAnnotations(annotations);

        var spec = new Attachment.AttachmentSpec();
        spec.setSize(size);
        spec.setDisplayName(fileNameOf(repoPath));
        spec.setMediaType(MediaTypeFactory.getMediaType(spec.getDisplayName())
            .orElse(MediaType.APPLICATION_OCTET_STREAM).toString());
        spec.setPolicyName(policy.getMetadata().getName());

        var attachment = new Attachment();
        attachment.setMetadata(metadata);
        attachment.setSpec(spec);

        // 先写入 permalink，Halo 的 reconciler 随后会用同样结果覆盖
        var status = new AttachmentStatus();
        status.setPermalink(buildUrl(settings, attachment));
        attachment.setStatus(status);
        return attachment;
    }

    private Mono<byte[]> readBytes(org.springframework.http.codec.multipart.FilePart filePart) {
        return DataBufferUtils.join(filePart.content())
            .map(dataBuffer -> {
                try {
                    var bytes = new byte[dataBuffer.readableByteCount()];
                    dataBuffer.read(bytes);
                    return bytes;
                } finally {
                    DataBufferUtils.release(dataBuffer);
                }
            })
            .defaultIfEmpty(new byte[0]);
    }

    private Mono<byte[]> verifySize(byte[] bytes, GitHubPolicySettings settings) {
        if (bytes.length == 0) {
            return Mono.error(new IllegalArgumentException("文件内容为空，无法上传"));
        }
        var limit = settings.maxUploadMbOrDefault() * 1024L * 1024L;
        if (bytes.length > limit) {
            return Mono.error(new IllegalArgumentException(
                "文件大小 %.2f MB 超过策略上限 %d MB".formatted(
                    bytes.length / 1024.0 / 1024.0, settings.maxUploadMbOrDefault())));
        }
        return Mono.just(bytes);
    }

    /**
     * 把底层异常转换成语义清晰的提示，避免把 GitHub 原始响应暴露给用户。
     */
    private Throwable friendlyError(Throwable error) {
        if (error instanceof GitHubApiClient.GitHubApiException apiError) {
            return switch (apiError.getStatusCode()) {
                case 401 -> new IllegalStateException(
                    "GitHub 鉴权失败：请检查访问令牌是否有效、是否具备仓库 Contents 读写权限");
                case 403 -> new IllegalStateException(
                    "GitHub 拒绝访问：令牌权限不足或触发速率限制，请稍后重试");
                case 404 -> new IllegalStateException(
                    "GitHub 仓库或分支不存在：请检查仓库名称、分支以及令牌的仓库访问范围");
                case 409 -> new IllegalStateException("GitHub 仓库存在并发提交冲突，请重试");
                case 422 -> new IllegalStateException(
                    "GitHub 拒绝了本次提交：目标路径可能已存在同名文件，请重试");
                default -> new IllegalStateException(apiError.getMessage());
            };
        }
        if (error instanceof IllegalArgumentException) {
            return error;
        }
        return new IllegalStateException("上传到 GitHub 失败：" + error.getMessage(), error);
    }

    private static String fileNameOf(String repoPath) {
        var index = repoPath.lastIndexOf('/');
        return index >= 0 ? repoPath.substring(index + 1) : repoPath;
    }
}
