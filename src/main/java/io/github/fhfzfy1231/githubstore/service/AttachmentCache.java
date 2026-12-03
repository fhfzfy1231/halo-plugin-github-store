package io.github.fhfzfy1231.githubstore.service;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 附件内容的进程内 LRU 缓存。
 *
 * <p>GitHub Contents API 每次读取都要经过网络与鉴权，而文章图片会在短时间内被反复请求，
 * 因此加一层有上限的字节缓存。缓存未命中不影响正确性，只是为了降低延迟与 API 调用量。</p>
 */
@Slf4j
@Service
public class AttachmentCache {

    private static final Duration TTL = Duration.ofHours(6);

    private final Map<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);

    private long currentBytes;

    private int maxMb = 64;

    /**
     * 由全局设置更新容量上限；容量变小时立即淘汰最久未使用的条目。
     */
    public synchronized void configure(int maxMb) {
        this.maxMb = Math.max(0, maxMb);
        evictIfNeeded();
    }

    public synchronized byte[] get(String key) {
        var entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expiresAt.isBefore(Instant.now())) {
            entries.remove(key);
            currentBytes -= entry.content.length;
            return null;
        }
        return entry.content;
    }

    public synchronized void put(String key, byte[] content) {
        if (maxMb <= 0 || content == null) {
            return;
        }
        var limitBytes = (long) maxMb * 1024 * 1024;
        if (content.length > limitBytes) {
            // 单个文件就超过整体容量，缓存它反而会挤掉其他条目
            return;
        }
        var previous = entries.remove(key);
        if (previous != null) {
            currentBytes -= previous.content.length;
        }
        entries.put(key, new Entry(content, Instant.now().plus(TTL)));
        currentBytes += content.length;
        evictIfNeeded();
    }

    public synchronized void invalidate(String key) {
        var previous = entries.remove(key);
        if (previous != null) {
            currentBytes -= previous.content.length;
        }
    }

    public synchronized int maxMb() {
        return maxMb;
    }

    private void evictIfNeeded() {
        var limitBytes = (long) maxMb * 1024 * 1024;
        var iterator = entries.entrySet().iterator();
        while (currentBytes > limitBytes && iterator.hasNext()) {
            var entry = iterator.next();
            currentBytes -= entry.getValue().content.length;
            iterator.remove();
            log.debug("附件缓存超出上限，淘汰 {}", entry.getKey());
        }
    }

    private record Entry(byte[] content, Instant expiresAt) {
    }
}
