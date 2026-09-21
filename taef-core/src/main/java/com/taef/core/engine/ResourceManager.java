package com.taef.core.engine;

public interface ResourceManager {

    void reserve(String resourceId, String transactionId);

    void commit(String resourceId, String transactionId);

    void release(String resourceId, String transactionId);
}
