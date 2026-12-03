package io.github.fhfzfy1231.githubstore.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import io.github.fhfzfy1231.githubstore.model.GitHubPolicySettings;

/**
 * 生成仓库内的目标路径。
 *
 * <p>参考实现把「时间戳分段 + 文件名」拼在同一个 while 循环里，并用一个
 * 静态 Set 做进程内去重，既不可靠（重启/多实例失效）也不清晰。这里的做法是：
 * 文件名本身带秒级时间戳，天然唯一，无需额外占位集合。</p>
 */
@Service
public class StoragePathResolver {

    private static final DateTimeFormatter TIME_FORMAT =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    /**
     * 计算上传目标的仓库相对路径，例如 {@code 202601/photo-20260115103000.jpg}。
     */
    public String resolve(GitHubPolicySettings settings, String originalFilename) {
        var now = Instant.now().atZone(ZoneId.systemDefault());
        var fileName = buildFileName(settings, originalFilename, now);

        var segments = new StringBuilder();
        var root = settings.rootPath();
        if (!root.isEmpty()) {
            segments.append(root).append('/');
        }
        var folder = folderFor(settings.folderPatternOrDefault(), now);
        if (!folder.isEmpty()) {
            segments.append(folder).append('/');
        }
        segments.append(fileName);
        return segments.toString();
    }

    private String folderFor(String pattern, java.time.ZonedDateTime now) {
        return switch (pattern.toUpperCase(Locale.ROOT)) {
            case "NONE" -> "";
            case "YYYY" -> DateTimeFormatter.ofPattern("yyyy").format(now);
            case "YYYYMM" -> DateTimeFormatter.ofPattern("yyyy/MM").format(now);
            case "YYYYMMDD" -> DateTimeFormatter.ofPattern("yyyy/MM/dd").format(now);
            default -> DateTimeFormatter.ofPattern("yyyy/MM").format(now);
        };
    }

    private String buildFileName(GitHubPolicySettings settings, String originalFilename,
                                  java.time.ZonedDateTime now) {
        var stamp = TIME_FORMAT.format(now);
        var base = stripExtension(originalFilename);
        var ext = extensionOf(originalFilename);

        var name = switch (settings.fileNamePatternOrDefault().toUpperCase(Locale.ROOT)) {
            case "UUID" -> UUID.randomUUID().toString();
            case "TIMESTAMP_ORIGINAL" -> stamp + (base.isEmpty() ? "" : "-" + base);
            default -> base.isEmpty() ? stamp : base + "-" + stamp;
        };
        return sanitize(name) + ext;
    }

    /**
     * 清洗文件名：GitHub 路径中不允许或容易出问题的字符统一替换为连字符。
     */
    private String sanitize(String name) {
        var cleaned = name.trim()
            .replaceAll("[\\\\/:*?\"<>|\\s]+", "-")
            .replaceAll("-{2,}", "-");
        while (cleaned.startsWith("-")) {
            cleaned = cleaned.substring(1);
        }
        while (cleaned.endsWith("-") || cleaned.endsWith(".")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1);
        }
        if (cleaned.length() > 80) {
            cleaned = cleaned.substring(0, 80);
        }
        return cleaned.isEmpty() ? UUID.randomUUID().toString() : cleaned;
    }

    private String stripExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        var name = filename.trim();
        var dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private String extensionOf(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        var name = filename.trim();
        var dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        var ext = name.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return ext.isEmpty() ? "" : "." + ext;
    }
}
