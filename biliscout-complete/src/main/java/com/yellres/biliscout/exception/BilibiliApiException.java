package com.yellres.biliscout.exception;

public class BilibiliApiException extends RuntimeException {
    private final int code;

    public BilibiliApiException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int code() {
        return code;
    }
}
