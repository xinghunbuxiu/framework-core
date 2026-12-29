package io.framework.core.plugin;

public class PluginScanException extends RuntimeException {
    public PluginScanException(String message) {
        super(message);
    }

    public PluginScanException(String message, Throwable cause) {
        super(message, cause);
    }
}
