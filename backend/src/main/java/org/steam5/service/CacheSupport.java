package org.steam5.service;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import java.util.function.Supplier;

public final class CacheSupport {

    private CacheSupport() {
    }

    public static <T> T getOrPut(final CacheManager cacheManager, final String cacheName, final Object key,
                                 final Class<T> type, final Supplier<T> loader) {
        final Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            final Cache.ValueWrapper wrapper = cache.get(key);
            if (wrapper != null && type.isInstance(wrapper.get())) {
                return type.cast(wrapper.get());
            }
        }
        final T value = loader.get();
        if (cache != null) {
            cache.put(key, value);
        }
        return value;
    }
}
