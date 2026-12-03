package io.github.fhfzfy1231.githubstore.model;

import lombok.Data;

/**
 * 单个 GitHub 存储策略的配置，对应 PolicyTemplate 的 Setting。
 */
@Data
public class GitHubPolicySettings {

    private String owner;

    private String repo;

    private String branch;

    /**
     * GitHub Personal Access Token。私有仓库需要 Contents 读写权限。
     */
    private String token;

    /**
     * 仓库内的上传目录，可为空表示根目录。
     */
    private String path;

    /**
     * 文件访问方式：PROXY（站点代理，私有仓库必选）或 CDN（jsDelivr，仅公开仓库）。
     */
    private String accessMode;

    /**
     * CDN 域名，仅在 accessMode=CDN 时生效。
     */
    private String cdnHost;

    /**
     * 目录结构：NONE / yyyy / yyyyMM / yyyyMMdd。
     */
    private String folderPattern;

    /**
     * 文件命名：ORIGINAL_TIMESTAMP / TIMESTAMP_ORIGINAL / UUID。
     */
    private String fileNamePattern;

    /**
     * 单文件大小上限（MB）。
     */
    private Integer maxUploadMb;

    /**
     * 删除附件时是否同时删除仓库中的文件。
     */
    private Boolean deleteRemote;

    public String branchOrDefault() {
        return branch == null || branch.isBlank() ? "main" : branch.trim();
    }

    /**
     * 规范化后的仓库内根目录，始终不带首尾斜杠，根目录返回空串。
     */
    public String rootPath() {
        if (path == null) {
            return "";
        }
        var p = path.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    public boolean isCdnMode() {
        return "CDN".equalsIgnoreCase(accessMode);
    }

    public boolean shouldDeleteRemote() {
        return !Boolean.FALSE.equals(deleteRemote);
    }

    /**
     * GitHub Contents API 的硬性上限是 100 MB，这里再做一次防御性收敛。
     */
    public int maxUploadMbOrDefault() {
        if (maxUploadMb == null || maxUploadMb <= 0) {
            return 50;
        }
        return Math.min(maxUploadMb, 100);
    }

    public String cdnHostOrDefault() {
        return cdnHost == null || cdnHost.isBlank() ? "gcore.jsdelivr.net" : cdnHost.trim();
    }

    public String folderPatternOrDefault() {
        return folderPattern == null || folderPattern.isBlank() ? "yyyyMM" : folderPattern.trim();
    }

    public String fileNamePatternOrDefault() {
        return fileNamePattern == null || fileNamePattern.isBlank()
            ? "ORIGINAL_TIMESTAMP" : fileNamePattern.trim();
    }
}
