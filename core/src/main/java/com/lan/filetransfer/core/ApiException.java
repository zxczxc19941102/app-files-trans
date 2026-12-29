package com.lan.filetransfer.core;

import java.io.IOException;

/** An expected protocol or storage failure with a safe user-facing message. */
public final class ApiException extends IOException {
    public final int status;
    public final String code;
    public ApiException(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
}
