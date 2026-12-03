## 核心特性

把 Halo 2 的附件存进**你自己的 GitHub 仓库**，并且**完整支持私有仓库**。

这是与同类插件最关键的差别：它不依赖 jsDelivr 回源，而是由 Halo 服务端持访问令牌回源 GitHub，再把内容转发给访客。

```
Halo --PAT 上传--> GitHub 私有仓库
Halo <--PAT 读取-- GitHub Contents API
访客 <--匿名可读-- /apis/githubstore.halo.run/v1alpha1/attachments/{name}/raw
```

因此仓库设为私有后，文章里的图片依然能正常显示。

## 安装

1. 下载下方 `halo-plugin-github-store-1.0.0.jar`
2. Halo 控制台 → 插件 → 安装 → 上传 jar
3. 启用插件

要求：Halo >= 2.23，JDK 21。

## 配置步骤

### 1. 全局设置

控制台 → 设置 → GitHub 仓库存储

| 项 | 说明 |
| --- | --- |
| 启用 HTTP 代理 | 服务器无法直连 `api.github.com` 时开启 |
| 代理主机 / 端口 | 例如 `127.0.0.1` / `7890` |
| 请求超时 | 默认 20000 毫秒 |
| 附件读取缓存上限 | 默认 64 MB，设为 0 关闭 |

### 2. 创建存储策略

附件 → 存储策略 → 新建 → 选择「GitHub 仓库存储」

| 项 | 说明 |
| --- | --- |
| 仓库所有者 | GitHub 用户名或组织名 |
| 仓库名称 | 例如 `halo-media` |
| 分支 | 默认 `main` |
| 访问令牌 | 需要 Contents 读写权限的 PAT |
| 上传目录 | 仓库内子目录，留空为根目录 |
| 文件访问方式 | **私有仓库选「站点代理」** |
| 目录结构 | 不分目录 / 按年 / 按月 / 按日 |
| 文件命名 | 原文件名-时间戳 / 时间戳-原文件名 / UUID |
| 单文件大小上限 | 默认 50 MB，最大 100 MB |

## 创建私有仓库并获取令牌

### 第一步：建私有仓库

GitHub → New repository → 填名字（如 `halo-media`）→ 选 **Private** → Create。
不需要勾选 README，空仓库也可以。

### 第二步：申请 Fine-grained token（推荐）

Settings → Developer settings → Personal access tokens → **Fine-grained tokens** → Generate new token

- **Expiration**：按需，建议 90 天或 1 年
- **Repository access**：选 `Only select repositories` → 勾选刚建的 `halo-media`
- **Permissions** → Repository permissions → **Contents** → 设为 `Read and write`
- 生成后复制令牌（只显示一次）

> 必须给 Contents 读写权限，否则上传会返回 403。

### 第三步：填进存储策略

把 owner、仓库名、分支、令牌填进去，文件访问方式保持「站点代理」。

## 已知限制

| 限制 | 原因 |
| --- | --- |
| 单文件最大 100 MB | GitHub Contents API 的硬性上限 |
| 每个文件一次 commit | GitHub Contents API 的工作方式，批量上传会多条提交 |
| 首次加载需回源 | 未命中缓存时要经 Halo 拉取，比 CDN 慢；建议保留默认 64 MB 缓存 |
| 流量走自己站点 | 私有仓库内容不能走 CDN，带宽由 Halo 实例承担 |

## 技术要点

- 处理器按 `templateName` 严格过滤，不会抢占其他存储策略的上传
- 匿名读取权限按子资源形式声明（`attachments/raw`），只写 `attachments` 匹配不到
- 附件注解记录仓库路径与 blob sha，删除不依赖可被改写的 permalink
- 路径逐段 URL 编码，中文与空格文件名安全
- 附件字节 LRU 缓存，减少 GitHub API 调用

## 校验状态

- 构建：Gradle clean build 通过，无编译警告
- 单测：19 项全部通过（路径生成 9 项、策略语义 5 项、YAML 资源校验 5 项）
- 端到端：**尚未在真实 Halo 实例 + 真实私有仓库上验证**，本次发布为可安装的自测版本

## 许可证

GPL-3.0。思路参考 [guicaiyue/plugin-githuboss](https://github.com/guicaiyue/plugin-githuboss)，代码为独立实现。
