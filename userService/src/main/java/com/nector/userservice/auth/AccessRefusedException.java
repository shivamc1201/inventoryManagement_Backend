package com.nector.userservice.auth;

import lombok.Getter;

@Getter
public class AccessRefusedException extends RuntimeException {

    private final int status;
    private final String code;

    public AccessRefusedException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }
}
