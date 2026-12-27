package com.earthtoernie.ilo.redfish;

public class RedfishException extends Exception {
    private final int statusCode;

    public RedfishException(String message) {
        this(message, -1, null);
    }

    public RedfishException(String message, Throwable cause) {
        this(message, -1, cause);
    }

    public RedfishException(String message, int statusCode) {
        this(message, statusCode, null);
    }

    public RedfishException(String message, int statusCode, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
