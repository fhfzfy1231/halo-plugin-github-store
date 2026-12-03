package io.github.fhfzfy1231.githubstore.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import io.github.fhfzfy1231.githubstore.model.GitHubGlobalSettings;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;

/**
 * GitHub Contents API 客户端。
 *
 * <p>与参考实现的关键差异：所有请求（含读取）都附带 Authorization 头，
 * 因此可以正常读写<b>私有仓库</b>；请求体使用 Jackson 序列化而不是字符串拼接；
 * 二进制内容按字节收发，避免字符集损坏。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GitHubApiClient {

    private static final String API_HOST = "https://api.github.com";
    private static final String API_VERSION = "2022-11-28";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final SettingsService settingsService;

    /**
     * 上传文件到仓库，返回远端文件信息（含 blob sha，用于后续删除）。
     */
    public Mono<RemoteFile> upload(GitHubPolicySettings policy, String repoPath, byte[] content,
                                   String commitMessage) {
        return settingsService.globalSettings()
            .flatMap(global -> Mono.<RemoteFile>fromCallable(() -> {
                var body = new LinkedHashMap<String, Object>();
                body.put("message", commitMessage);
                body.put("content", Base64.getEncoder().encodeToString(content));
                body.put("branch", policy.branchOrDefault());

                var request = newRequest(global, policy, contentsPath(policy, repoPath))
                    .PUT(HttpRequest.BodyPublishers.ofString(
                        MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
                var response = sendText(global, request);
                if (!isSuccess(response.statusCode())) {
                    throw githubError("上传文件", response);
                }
                var node = MAPPER.readTree(response.body());
                var sha = node.path("content").path("sha").asText(null);
                log.info("GitHub 上传成功 {}/{}@{} path={} sha={}", policy.getOwner(),
                    policy.getRepo(), policy.branchOrDefault(), repoPath, sha);
                return new RemoteFile(repoPath, sha, content.length);
            }).subscribeOn(Schedulers.boundedElastic()));
    }

    /**
     * 读取仓库文件原始字节，用于站点代理回传。私有仓库亦可读取。
     */
    public Mono<byte[]> read(GitHubPolicySettings policy, String repoPath) {
        return settingsService.globalSettings()
            .flatMap(global -> Mono.<byte[]>fromCallable(() -> {
                var request = newRequest(global, policy, contentsPath(policy, repoPath))
                    .header("Accept", "application/vnd.github.raw")
                    .GET()
                    .build();
                var response = sendBytes(global, request);
                if (response.statusCode() == 404) {
                    throw new GitHubApiException(404, "文件不存在: " + repoPath);
                }
                if (!isSuccess(response.statusCode())) {
                    throw new GitHubApiException(response.statusCode(),
                        "读取文件失败（HTTP %d）".formatted(response.statusCode()));
                }
                return response.body();
            }).subscribeOn(Schedulers.boundedElastic()));
    }

    /**
     * 删除仓库中的文件，需要提供 sha。404 视为已删除，保证幂等。
     */
    public Mono<Void> delete(GitHubPolicySettings policy, String repoPath, String sha,
                             String commitMessage) {
        return settingsService.globalSettings()
            .flatMap(global -> Mono.<Void>fromCallable(() -> {
                var body = new LinkedHashMap<String, Object>();
                body.put("message", commitMessage);
                body.put("sha", sha);
                body.put("branch", policy.branchOrDefault());

                var request = newRequest(global, policy, contentsPath(policy, repoPath))
                    .method("DELETE", HttpRequest.BodyPublishers.ofString(
                        MAPPER.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
                var response = sendText(global, request);
                if (response.statusCode() == 404) {
                    return null;
                }
                if (!isSuccess(response.statusCode())) {
                    throw githubError("删除文件", response);
                }
                return null;
            }).subscribeOn(Schedulers.boundedElastic()).then());
    }

    /**
     * 查询仓库文件元信息（sha / size），用于删除前兜底获取 sha。
     */
    public Mono<RemoteFile> stat(GitHubPolicySettings policy, String repoPath) {
        return settingsService.globalSettings()
            .flatMap(global -> Mono.<RemoteFile>fromCallable(() -> {
                var request = newRequest(global, policy, contentsPath(policy, repoPath))
                    .GET()
                    .build();
                var response = sendText(global, request);
                if (response.statusCode() == 404) {
                    throw new GitHubApiException(404, "文件不存在: " + repoPath);
                }
                if (!isSuccess(response.statusCode())) {
                    throw githubError("查询文件", response);
                }
                var node = MAPPER.readTree(response.body());
                if (node.isArray()) {
                    throw new GitHubApiException(400, "路径指向目录而非文件: " + repoPath);
                }
                return new RemoteFile(repoPath, node.path("sha").asText(null),
                    node.path("size").asLong(0));
            }).subscribeOn(Schedulers.boundedElastic()));
    }

    /**
     * 探测仓库可访问性，供 Console 端「测试连接」使用。
     */
    public Mono<ConnectionInfo> testConnection(GitHubPolicySettings policy) {
        return settingsService.globalSettings()
            .flatMap(global -> Mono.<ConnectionInfo>fromCallable(() -> {
                var request = newRequest(global, policy,
                    "/repos/%s/%s".formatted(policy.getOwner(), policy.getRepo()))
                    .GET()
                    .build();
                var response = sendText(global, request);
                if (response.statusCode() == 401) {
                    throw new GitHubApiException(401, "令牌无效或已过期");
                }
                if (response.statusCode() == 404) {
                    throw new GitHubApiException(404,
                        "仓库不存在或令牌无权访问：" + policy.getOwner() + "/" + policy.getRepo());
                }
                if (!isSuccess(response.statusCode())) {
                    throw githubError("测试连接", response);
                }
                var node = MAPPER.readTree(response.body());
                return new ConnectionInfo(
                    node.path("full_name").asText(policy.getOwner() + "/" + policy.getRepo()),
                    node.path("default_branch").asText("main"),
                    node.path("private").asBoolean(false));
            }).subscribeOn(Schedulers.boundedElastic()));
    }

    private String contentsPath(GitHubPolicySettings policy, String repoPath) {
        return "/repos/%s/%s/contents/%s".formatted(
            policy.getOwner(), policy.getRepo(), encodePath(repoPath));
    }

    private HttpRequest.Builder newRequest(GitHubGlobalSettings global,
                                           GitHubPolicySettings policy,
                                           String apiPath) {
        return HttpRequest.newBuilder()
            .uri(URI.create(API_HOST + apiPath))
            .header("Authorization", "Bearer " + policy.getToken())
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", API_VERSION)
            .timeout(Duration.ofMillis(global.timeoutMsOrDefault()));
    }

    private HttpResponse<String> sendText(GitHubGlobalSettings global, HttpRequest request)
        throws IOException, InterruptedException {
        return httpClient(global).send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<byte[]> sendBytes(GitHubGlobalSettings global, HttpRequest request)
        throws IOException, InterruptedException {
        return httpClient(global).send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    /**
     * 按全局设置构建 HttpClient；代理变更后需要重建，因此不做缓存复用。
     */
    private HttpClient httpClient(GitHubGlobalSettings global) {
        var builder = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(global.timeoutMsOrDefault()))
            .followRedirects(HttpClient.Redirect.NORMAL);
        if (global.proxyActive()) {
            builder.proxy(ProxySelector.of(
                new InetSocketAddress(global.getProxyHost(), global.getProxyPort())));
        }
        return builder.build();
    }

    private GitHubApiException githubError(String action, HttpResponse<String> response) {
        var message = response.body();
        try {
            var node = MAPPER.readTree(response.body());
            if (node.hasNonNull("message")) {
                message = node.get("message").asText();
            }
        } catch (Exception ignored) {
            // 非 JSON 响应，直接使用原始文本
        }
        return new GitHubApiException(response.statusCode(),
            "%s失败（HTTP %d）：%s".formatted(action, response.statusCode(), message));
    }

    private static boolean isSuccess(int status) {
        return status >= 200 && status < 300;
    }

    /**
     * 对仓库路径逐段编码，避免文件名中的空格、中文、# 等字符破坏 URL。
     */
    private static String encodePath(String repoPath) {
        var segments = repoPath.split("/");
        var sb = new StringBuilder();
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) {
                sb.append('/');
            }
            sb.append(URLEncoder.encode(segments[i], StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    /**
     * 仓库文件描述。
     */
    public record RemoteFile(String path, String sha, long size) {
    }

    /**
     * 仓库连通性信息。
     */
    public record ConnectionInfo(String fullName, String defaultBranch, boolean privateRepo) {
    }

    /**
     * GitHub API 调用异常，携带 HTTP 状态码便于上层区分处理。
     */
    public static class GitHubApiException extends RuntimeException {

        private final int statusCode;

        public GitHubApiException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }
    }
}
