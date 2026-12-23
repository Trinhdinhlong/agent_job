package com.copilot.vlance.config;

public class ConfigApplyException extends RuntimeException {
    public ConfigApplyException(String message, Throwable cause) {
        super(message, cause);
    }

    public ConfigApplyException(String message) {
        super(message);
    }
}
