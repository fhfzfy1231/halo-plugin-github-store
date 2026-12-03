package io.github.fhfzfy1231.githubstore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;

/**
 * 策略配置语义的单元测试。
 */
class GitHubPolicySettingsTest {

    @Test
    void shouldDefaultBranchToMain() {
        var settings = new GitHubPolicySettings();
        assertEquals("main", settings.branchOrDefault());
        settings.setBranch("  ");
        assertEquals("main", settings.branchOrDefault());
        settings.setBranch("dev");
        assertEquals("dev", settings.branchOrDefault());
    }

    @Test
    void shouldDefaultToProxyMode() {
        var settings = new GitHubPolicySettings();
        // 未配置时必须是代理模式，否则私有仓库会生成不可访问的 jsDelivr 链接
        assertFalse(settings.isCdnMode());
        settings.setAccessMode("CDN");
        assertTrue(settings.isCdnMode());
        settings.setAccessMode("proxy");
        assertFalse(settings.isCdnMode());
    }

    @Test
    void shouldCapUploadSizeAtGithubLimit() {
        var settings = new GitHubPolicySettings();
        assertEquals(50, settings.maxUploadMbOrDefault());
        settings.setMaxUploadMb(500);
        // GitHub Contents API 硬性上限 100MB
        assertEquals(100, settings.maxUploadMbOrDefault());
        settings.setMaxUploadMb(0);
        assertEquals(50, settings.maxUploadMbOrDefault());
    }

    @Test
    void shouldDeleteRemoteByDefault() {
        var settings = new GitHubPolicySettings();
        assertTrue(settings.shouldDeleteRemote());
        settings.setDeleteRemote(false);
        assertFalse(settings.shouldDeleteRemote());
    }

    @Test
    void shouldNormalizeRootPath() {
        var settings = new GitHubPolicySettings();
        assertEquals("", settings.rootPath());
        settings.setPath("/a/b/");
        assertEquals("a/b", settings.rootPath());
        settings.setPath("a\\b");
        assertEquals("a/b", settings.rootPath());
    }
}
