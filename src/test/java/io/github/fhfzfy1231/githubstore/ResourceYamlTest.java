package io.github.fhfzfy1231.githubstore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * 校验随插件发布的 YAML 资源：能解析、kind/apiVersion 正确、必需字段存在。
 *
 * <p>这些文件写错不会导致编译失败，但会让插件在 Halo 中加载异常，
 * 因此用测试把它们固定下来。</p>
 */
class ResourceYamlTest {

    @SuppressWarnings("unchecked")
    private Map<String, Object> load(String path) throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "资源不存在: " + path);
            var text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return (Map<String, Object>) new Yaml().load(text);
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadAll(String path) throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "资源不存在: " + path);
            var text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            var docs = new java.util.ArrayList<Map<String, Object>>();
            for (Object doc : new Yaml().loadAll(text)) {
                docs.add((Map<String, Object>) doc);
            }
            return docs;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @Test
    void pluginManifestShouldBeValid() throws Exception {
        var yaml = load("plugin.yaml");
        assertEquals("plugin.halo.run/v1alpha1", yaml.get("apiVersion"));
        assertEquals("Plugin", yaml.get("kind"));

        var metadata = map(yaml.get("metadata"));
        assertEquals("PluginGithubStore", metadata.get("name"));

        var spec = map(yaml.get("spec"));
        assertEquals("githubstore-settings", spec.get("settingName"));
        assertEquals("githubstore-configmap", spec.get("configMapName"));
        assertNotNull(spec.get("displayName"));
    }

    @Test
    void policyTemplateShouldMatchHandlerTemplateName() throws Exception {
        var yaml = load("extensions/policy-template.yaml");
        assertEquals("storage.halo.run/v1alpha1", yaml.get("apiVersion"));
        assertEquals("PolicyTemplate", yaml.get("kind"));

        var metadata = map(yaml.get("metadata"));
        var spec = map(yaml.get("spec"));
        // 必须与 GitHubAttachmentHandler.TEMPLATE_NAME 完全一致，否则策略不会被本处理器接管
        assertEquals("githubstore", metadata.get("name"));
        assertEquals("githubstore-policy-settings", spec.get("settingName"));
    }

    @Test
    void settingsShouldDeclareDefaultGroup() throws Exception {
        var yaml = load("extensions/settings.yaml");
        assertEquals("Setting", yaml.get("kind"));
        assertTrue(hasGroup(map(yaml.get("spec")), "default"));
        assertEquals("githubstore-settings", map(yaml.get("metadata")).get("name"));
    }

    @Test
    void policySettingsShouldDeclareDefaultGroup() throws Exception {
        var yaml = load("extensions/policy-settings.yaml");
        assertEquals("Setting", yaml.get("kind"));
        assertTrue(hasGroup(map(yaml.get("spec")), "default"));
        assertEquals("githubstore-policy-settings", map(yaml.get("metadata")).get("name"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void roleTemplateShouldGrantAnonymousReadOnRawSubresource() throws Exception {
        var docs = loadAll("extensions/role-template.yaml");
        assertEquals(1, docs.size());
        var role = docs.get(0);
        assertEquals("Role", role.get("kind"));

        var labels = map(map(role.get("metadata")).get("labels"));
        assertEquals("true", labels.get("halo.run/role-template"));
        assertEquals("true", labels.get("halo.run/hidden"));
        assertEquals("true", labels.get("rbac.authorization.halo.run/aggregate-to-anonymous"));

        var rules = (List<Object>) role.get("rules");
        assertEquals(1, rules.size());
        var rule = map(rules.get(0));
        assertEquals(List.of("githubstore.halo.run"), rule.get("apiGroups"));
        // 路由带 /raw 子资源，RBAC 拼接后为 attachments/raw
        assertEquals(List.of("attachments/raw"), rule.get("resources"));
        assertEquals(List.of("get"), rule.get("verbs"));
    }

    @SuppressWarnings("unchecked")
    private boolean hasGroup(Map<String, Object> spec, String group) {
        var forms = (List<Object>) spec.get("forms");
        return forms.stream().anyMatch(f -> group.equals(map(f).get("group")));
    }
}
