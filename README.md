# GitHub 仓库存储（Halo 2 插件）

把 Halo 的附件存到**你自己的 GitHub 仓库**，并且**支持私有仓库**。

> 本项目参考了 [guicaiyue/plugin-githuboss](https://github.com/guicaiyue/plugin-githuboss) 的思路重新实现。
> 原插件只支持公开仓库（依赖 jsDelivr 回源），本项目补齐了私有仓库的完整链路。

## 为什么需要重做一个

参考插件把「存储」和「访问」都交给了 jsDelivr：

```
Halo --上传--> GitHub 仓库          （OK，PAT 鉴权）
访客 <--读取-- https://cdn.jsdelivr.net/gh/owner/repo@branch/path
```

问题在于 jsDelivr **只能回源公开仓库**。仓库一旦设为私有：

- jsDelivr 返回 404，文章里的图片全部变成裂图；
- 插件也没有任何「由 Halo 代为读取」的通道，因为它的所有读取路径都硬编码为 CDN 域名。

也就是说，只要你想用私有仓库，原插件的 `getPermalink()` 就必然产出一个不可访问的链接。

## 本项目的做法

关键改动只有一处，但决定了整体架构：**把文件读取从 CDN 移到 Halo 自己身上**。

```
Halo --PAT 上传--> GitHub 私有仓库
Halo <--PAT 读取-- GitHub Contents API   （服务端持令牌取回字节）
访客 <--公开----- Halo 代理路由 /apis/githubstore.halo.run/v1alpha1/attachments/{name}/raw
```

这样令牌永远不出服务端，访客也不需要任何 GitHub 凭证。

### 与参考实现的主要差异

| 方面 | 参考实现 | 本项目 |
| --- | --- | --- |
| 私有仓库 | 不支持（链接指向 jsDelivr，404） | 支持，走站点代理 |
| 公开仓库 | 支持 | 支持（可切换为 CDN 模式） |
| 访问令牌 | 用于上传 | 上传 + 读取都带，私有一次有效 |
| 处理器归属 | 未按 `templateName` 过滤 | 严格过滤，不会抢占其他存储策略 |
| 路径唯一性 | 静态 `Set` 占位 + 秒级重试 | 文件名自带时间戳，天然唯一 |
| 大小校验 | 先整体读入内存，再判断是否超限 | 读入后立即校验，并在策略层收敛到 GitHub 的 100 MB 硬上限 |
| 删除定位 | 依赖 `permalink`（可被外部改写） | 依赖附件注解里的仓库路径 + sha |
| 前缀污染 | 上传前先探测 GitHub 连通性，失败则整个上传失败 | 不做无谓的预探测，直接尝试并给出可读的错误原因 |
| JSON 请求体 | 字符串拼接 + 手工转义 | Jackson 序列化 |
| URL 编码 | 路径直接拼进 URL | 逐段编码，中文/空格文件名安全 |

## 安装

1. 构建（需要 JDK 21）：

   ```bash
   ./gradlew build
   ```

   产物：`build/libs/halo-plugin-github-store-1.0.0.jar`

2. 在 Halo 控制台「插件」页面安装该 jar，然后启用。

3. 准备一个 GitHub 仓库（**可以是私有的**）。

## 配置

### 1. 全局设置

控制台 → 设置 → GitHub 仓库存储：

| 项 | 说明 |
| --- | --- |
| 启用 HTTP 代理 | 服务器无法直连 `api.github.com` 时开启 |
| 代理主机 / 端口 | 例如 `127.0.0.1` / `7890` |
| 请求超时 | 默认 20000 毫秒 |
| 附件读取缓存上限 | 默认 64 MB，设为 0 关闭 |

### 2. 创建存储策略

附件 → 存储策略 → 新建 → 选择「GitHub 仓库存储」：

| 项 | 说明 |
| --- | --- |
| 仓库所有者 | GitHub 用户名或组织名 |
| 仓库名称 | 例如 `halo-media` |
| 分支 | 默认 `main` |
| 访问令牌 | 见下方说明 |
| 上传目录 | 仓库内子目录，留空为根目录 |
| 文件访问方式 | **私有仓库选「站点代理」**；公开仓库才可选 CDN |
| CDN 域名 | 仅 CDN 模式生效 |
| 目录结构 | 不分目录 / 按年 / 按月 / 按日 |
| 文件命名 | 原文件名-时间戳 / 时间戳-原文件名 / UUID |
| 单文件大小上限 | 默认 50 MB，最大 100 MB |
| 删除附件时同步删除仓库文件 | 默认开启 |

### 3. 访问令牌（PAT）

私有仓库需要一个有 **Contents 读写**权限的令牌：

- **Fine-grained token**（推荐）：Settings → Developer settings → Personal access tokens → Fine-grained tokens
  - Repository access：选择目标仓库
  - Permissions → Contents：`Read and write`
- **Classic token**：勾选 `repo` 整组权限

> 令牌保存在 Halo 的存储策略配置里，只在服务端使用，不会出现在任何前端响应中。

## 使用

配置完成后，在文章编辑器中正常上传附件即可，文件会落到仓库的指定目录，
附件列表里的链接形如：

```
https://<你的站点>/apis/githubstore.halo.run/v1alpha1/attachments/<attachment-name>/raw
```

该地址由 `anonymous` 角色开放读取，前台访客无需登录。

### 目录与命名示例

策略设为「上传目录 `assets`、按月、原文件名-时间戳」，上传 `my photo.png`：

```
assets/2026/12/my-photo-20261203101530.png
```

## 设计要点

### 处理器必须按 templateName 过滤

Halo 在 `DefaultAttachmentService` 中是这样选择处理器的：

```java
extensionGetter.getExtensions(AttachmentHandler.class)
    .concatMap(handler -> handler.upload(uploadContext))
    .next()
```

它会**依次调用所有处理器，取第一个有返回值的**。所以每个处理器必须在入口先判断
「这个策略是不是我的」，不是就返回 `Mono.empty()` 交给下一个：

```java
boolean shouldHandle(Policy policy) {
    return policy != null
        && policy.getSpec() != null
        && TEMPLATE_NAME.equals(policy.getSpec().getTemplateName());
}
```

Halo 自带的 `LocalAttachmentUploadHandler` 也是这么做的（它的 `templateName` 是 `local`）。
漏掉这一步会抢占其他所有存储策略的上传。

### 公开路由需要子资源形式的 RBAC 规则

路由是 `/attachments/{name}/raw`。Halo 的 `RequestInfoFactory` 会把路径解析成
`resource=attachments`、`subresource=raw`，而 `RbacRequestEvaluation` 匹配时用的是
拼接后的 `attachments/raw`：

```yaml
rules:
  - apiGroups: [ "githubstore.halo.run" ]
    resources: [ "attachments/raw" ]   # 注意不是 attachments
    verbs: [ "get" ]
```

只写 `attachments` 匹配不到，前台会拿到 401/403。

### permalink 由 reconciler 写入

`AttachmentReconciler` 在上传后会兜底调用 `attachmentService.getPermalink()`，
把结果写进 `status.permalink`。因此 `getPermalink()` 必须返回稳定的、可匿名访问的地址，
否则附件状态里的链接不可用。本项目在 `buildAttachment()` 里预写了同样的值，
reconciler 复查时会得到一致结果。

## 已知限制

- **单文件上限 100 MB**：GitHub Contents API 的限制，不是插件选择。超大文件需要改用
  Git LFS 或 Release Assets，那会引入完全不同的实现。
- **每次写入一次 commit**：GitHub Contents API 是「一个文件一次提交」，
  批量上传会产生多条提交记录。
- **读取有网络往返**：命中缓存时无网络开销；未命中时需要经 Halo 回源 GitHub，
  首次加载比 CDN 慢。建议保留默认的 64 MB 缓存。
- **不建议把 GitHub 当作高流量图床**：私有仓库流量全部经过你的 Halo 实例，
  带宽成本由站点承担。

## 目录结构

```
src/main/java/io/github/fhfzfy1231/githubstore/
├── GitHubStorePlugin.java              插件入口
├── endpoint/AttachmentProxyEndpoint.java  匿名可读的附件代理路由
├── handler/GitHubAttachmentHandler.java   存储策略处理器（上传/删除/链接）
├── model/
│   ├── GitHubGlobalSettings.java       全局设置
│   └── GitHubPolicySettings.java       策略设置
└── service/
    ├── AttachmentCache.java            附件字节 LRU 缓存
    ├── GitHubApiClient.java            GitHub Contents API 封装
    ├── SettingsService.java            设置读取与校验
    ├── SiteUrlService.java             站点外部地址拼接
    └── StoragePathResolver.java        仓库内路径与文件名生成
```

## 构建

需要 JDK 21：

```bash
./gradlew build
```

产物：`build/libs/halo-plugin-github-store-1.0.0.jar`

Maven 坐标：`io.github.fhfzfy1231:halo-plugin-github-store:1.0.0`

## 命名空间约定

- **Java 包名 / groupId**：`io.github.fhfzfy1231` —— 用于保证全球唯一，不占用 Halo 官方的 `run.halo.*` 命名空间。
- **Halo API group**：`githubstore.halo.run` —— 插件内部资源分组，与 Java 包名解耦，这是 Halo 生态的常见做法（如 `s3os.halo.run`）。
- **插件名**：`PluginGithubStore` —— Halo 中展示与安装时使用的唯一标识。


## 许可证

GPL-3.0
