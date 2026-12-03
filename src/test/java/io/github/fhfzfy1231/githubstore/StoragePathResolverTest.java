package io.github.fhfzfy1231.githubstore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;
import io.github.fhfzfy1231.githubstore.service.StoragePathResolver;

/**
 * 路径生成规则的单元测试。
 */
class StoragePathResolverTest {

    private final StoragePathResolver resolver = new StoragePathResolver();

    private GitHubPolicySettings settings() {
        var settings = new GitHubPolicySettings();
        settings.setOwner("me");
        settings.setRepo("media");
        settings.setToken("token");
        settings.setBranch("main");
        return settings;
    }

    @Test
    void shouldUseRootWhenPathBlank() {
        var settings = settings();
        settings.setPath("");
        settings.setFolderPattern("NONE");
        assertFalse(resolver.resolve(settings, "a.png").startsWith("/"));

        settings.setPath(null);
        assertFalse(resolver.resolve(settings, "a.png").startsWith("/"));
    }

    @Test
    void shouldStripLeadingAndTrailingSlashes() {
        var settings = settings();
        settings.setPath("/assets/media/");
        settings.setFolderPattern("NONE");
        assertEquals("assets/media/", resolver.resolve(settings, "a.png")
            .substring(0, "assets/media/".length()));
    }

    @Test
    void shouldBuildMonthlyFolder() {
        var settings = settings();
        settings.setPath("img");
        settings.setFolderPattern("YYYYMM");
        var path = resolver.resolve(settings, "photo.jpg");
        // img/yyyy/MM/photo-<timestamp>.jpg
        assertTrue(path.matches("img/\\d{4}/\\d{2}/photo-\\d{14}\\.jpg"), path);
    }

    @Test
    void shouldBuildDailyFolder() {
        var settings = settings();
        settings.setFolderPattern("YYYYMMDD");
        var path = resolver.resolve(settings, "photo.jpg");
        assertTrue(path.matches("\\d{4}/\\d{2}/\\d{2}/photo-\\d{14}\\.jpg"), path);
    }

    @Test
    void shouldSupportTimestampFirst() {
        var settings = settings();
        settings.setFolderPattern("NONE");
        settings.setFileNamePattern("TIMESTAMP_ORIGINAL");
        var path = resolver.resolve(settings, "photo.jpg");
        assertTrue(path.matches("\\d{14}-photo\\.jpg"), path);
    }

    @Test
    void shouldSupportUuid() {
        var settings = settings();
        settings.setFolderPattern("NONE");
        settings.setFileNamePattern("UUID");
        var path = resolver.resolve(settings, "photo.JPG");
        assertTrue(path.matches("[0-9a-f-]{36}\\.jpg"), path);
    }

    @Test
    void shouldSanitizeUnsafeCharacters() {
        var settings = settings();
        settings.setFolderPattern("NONE");
        var path = resolver.resolve(settings, "my photo (1):v2*.png");
        assertFalse(path.contains(" "));
        assertFalse(path.contains(":"));
        assertFalse(path.contains("*"));
        assertTrue(path.endsWith(".png"), path);
        assertEquals(1, path.split("/").length, path);
    }

    @Test
    void shouldHandleFilenameWithoutExtension() {
        var settings = settings();
        settings.setFolderPattern("NONE");
        var path = resolver.resolve(settings, "README");
        assertTrue(path.matches("README-\\d{14}"), path);
    }

    @Test
    void shouldHandleChineseFilename() {
        var settings = settings();
        settings.setFolderPattern("NONE");
        var path = resolver.resolve(settings, "图片 测试.png");
        assertTrue(path.endsWith(".png"), path);
        assertFalse(path.contains(" "));
    }
}
