package io.github.fhfzfy1231.githubstore.model;

import lombok.Data;

/**
 * 插件全局设置（插件 Settings，非存储策略）。
 */
@Data
public class GitHubGlobalSettings {

    /**
     * 是否启用 HTTP/HTTPS 代理。
     */
    private Boolean proxyEnabled;

    private String proxyHost;

    private Integer proxyPort;

    /**
     * 请求超时时间（毫秒）。
     */
    private Integer timeoutMs;

    /**
     * 附件内容内存缓存上限（MB），0 表示关闭。
     */
    private Integer cacheMaxMb;

    public int timeoutMsOrDefault() {
        return timeoutMs == null || timeoutMs <= 0 ? 20000 : timeoutMs;
    }

    public int cacheMaxMbOrDefault() {
        return cacheMaxMb == null || cacheMaxMb < 0 ? 64 : cacheMaxMb;
    }

    public boolean proxyActive() {
        return Boolean.TRUE.equals(proxyEnabled)
            && proxyHost != null && !proxyHost.isBlank()
            && proxyPort != null && proxyPort > 0;
    }
}
