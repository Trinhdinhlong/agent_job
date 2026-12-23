package com.copilot.vlance.config;

public class ConfigLockException extends RuntimeException {
    public ConfigLockException(String message) {
        super(message);
    }
}
