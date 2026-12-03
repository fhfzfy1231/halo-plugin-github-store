package io.github.fhfzfy1231.githubstore.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import run.halo.app.core.extension.attachment.Policy;
import run.halo.app.extension.ConfigMap;
import run.halo.app.extension.ReactiveExtensionClient;
import run.halo.app.plugin.ReactiveSettingFetcher;
import io.github.fhfzfy1231.githubstore.model.GitHubGlobalSettings;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;

/**
 * 读取插件全局设置与存储策略设置。
 *
 * <p>策略参数来自 Policy 关联的 ConfigMap 的 {@code default} 键，
 * 这正是一份 Halo 在「存储策略」表单中保存的 JSON。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettingsService {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ReactiveSettingFetcher settingFetcher;
    private final ReactiveExtensionClient client;

    /**
     * 读取插件全局设置，缺失时回退到默认值。
     */
    public Mono<GitHubGlobalSettings> globalSettings() {
        return settingFetcher.fetch("default", GitHubGlobalSettings.class)
            .onErrorResume(e -> {
                log.warn("读取插件全局设置失败，使用默认值: {}", e.toString());
                return Mono.just(new GitHubGlobalSettings());
            })
            .defaultIfEmpty(new GitHubGlobalSettings())
            .map(settings -> settings == null ? new GitHubGlobalSettings() : settings);
    }

    /**
     * 读取指定策略的 GitHub 配置。
     */
    public Mono<GitHubPolicySettings> policySettings(Policy policy) {
        return Mono.justOrEmpty(policy)
            .flatMap(p -> {
                var configMapName = p.getSpec() == null ? null : p.getSpec().getConfigMapName();
                if (configMapName == null || configMapName.isBlank()) {
                    return Mono.error(new IllegalStateException(
                        "存储策略 " + p.getMetadata().getName() + " 未关联配置，请先填写策略参数"));
                }
                return client.fetch(ConfigMap.class, configMapName)
                    .switchIfEmpty(Mono.error(new IllegalStateException(
                        "未找到存储策略配置: " + configMapName)));
            })
            .map(cm -> {
                var data = cm.getData();
                var json = data == null ? null : data.get("default");
                if (json == null || json.isBlank()) {
                    throw new IllegalStateException("存储策略配置为空，请先填写仓库信息");
                }
                GitHubPolicySettings settings;
                try {
                    settings = MAPPER.readValue(json, GitHubPolicySettings.class);
                } catch (Exception e) {
                    throw new IllegalStateException("存储策略配置解析失败: " + e.getMessage(), e);
                }
                validate(settings);
                return settings;
            });
    }

    /**
     * 由策略名读取策略配置，供 Console 端接口使用。
     */
    public Mono<GitHubPolicySettings> policySettings(String policyName) {
        return client.fetch(Policy.class, policyName)
            .switchIfEmpty(Mono.error(new IllegalStateException("存储策略不存在: " + policyName)))
            .flatMap(this::policySettings);
    }

    public Mono<Policy> policy(String policyName) {
        return client.fetch(Policy.class, policyName)
            .switchIfEmpty(Mono.error(new IllegalStateException("存储策略不存在: " + policyName)));
    }

    private void validate(GitHubPolicySettings settings) {
        if (isBlank(settings.getOwner())) {
            throw new IllegalStateException("请填写 GitHub 仓库所有者");
        }
        if (isBlank(settings.getRepo())) {
            throw new IllegalStateException("请填写 GitHub 仓库名称");
        }
        if (isBlank(settings.getToken())) {
            throw new IllegalStateException("请填写 GitHub 访问令牌（PAT）");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
