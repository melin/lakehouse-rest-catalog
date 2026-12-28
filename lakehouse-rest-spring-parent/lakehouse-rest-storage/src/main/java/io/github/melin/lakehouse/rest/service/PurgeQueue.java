package io.github.melin.lakehouse.rest.service;

public interface PurgeQueue {
    record Task(String catalogId, String tableId, String path, String canonicalPath, long catalogVersion) {}

    void enqueuePurge(Task task);
}
