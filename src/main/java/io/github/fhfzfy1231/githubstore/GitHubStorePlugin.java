package io.github.fhfzfy1231.githubstore;

import org.springframework.stereotype.Component;
import run.halo.app.plugin.BasePlugin;
import run.halo.app.plugin.PluginContext;

/**
 * 插件主类。
 *
 * <p>本插件不注册自定义模型，因此无需在 start/stop 中注册 Scheme，
 * 仅作为插件生命周期的锚点存在。</p>
 */
@Component
public class GitHubStorePlugin extends BasePlugin {

    public GitHubStorePlugin(PluginContext pluginContext) {
        super(pluginContext);
    }
}
