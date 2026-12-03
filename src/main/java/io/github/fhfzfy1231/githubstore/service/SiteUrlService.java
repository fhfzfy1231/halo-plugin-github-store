package io.github.fhfzfy1231.githubstore.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import run.halo.app.infra.ExternalUrlSupplier;

/**
 * 生成站点外部访问地址，用于拼接附件代理链接。
 *
 * <p>Halo 通过 {@link ExternalUrlSupplier} 暴露配置好的外部访问地址。
 * 这里用 {@link ObjectProvider} 注入：即使该 Bean 缺失，插件也能正常启动，
 * 只是回退为相对路径（浏览器依旧可以正确解析）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SiteUrlService {

    /**
     * 附件代理路由前缀，需与 {@code AttachmentProxyEndpoint} 中的路由保持一致。
     */
    public static final String PROXY_PREFIX = "/apis/githubstore.halo.run/v1alpha1/attachments";

    private final ObjectProvider<ExternalUrlSupplier> externalUrlSupplierProvider;

    /**
     * 附件内容的代理地址。
     */
    public String proxyUrl(String attachmentName) {
        return baseUrl() + PROXY_PREFIX + "/" + attachmentName + "/raw";
    }

    /**
     * 站点外部地址，去除结尾斜杠；不可用时返回空串。
     */
    public String baseUrl() {
        var supplier = externalUrlSupplierProvider.getIfAvailable();
        if (supplier == null) {
            return "";
        }
        try {
            var uri = supplier.get();
            if (uri == null) {
                return "";
            }
            var value = uri.toString();
            while (value.endsWith("/")) {
                value = value.substring(0, value.length() - 1);
            }
            return value;
        } catch (Exception e) {
            log.warn("获取站点外部地址失败，回退为相对路径: {}", e.toString());
            return "";
        }
    }
}
