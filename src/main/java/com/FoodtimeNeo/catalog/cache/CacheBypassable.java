package com.FoodtimeNeo.catalog.cache;

/** Implemented by query arguments whose calls must bypass the shared public catalog cache. */
public interface CacheBypassable {
    boolean bypassCache();
}
