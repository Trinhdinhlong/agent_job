package com.copilot.vlance.config;

public class ConfigVersionNotFoundException extends RuntimeException {
    public ConfigVersionNotFoundException(String message) {
        super(message);
    }
}
