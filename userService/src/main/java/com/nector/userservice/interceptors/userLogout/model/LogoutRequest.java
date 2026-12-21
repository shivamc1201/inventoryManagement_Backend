package com.nector.userservice.interceptors.userLogout.model;

import lombok.Data;

@Data
public class LogoutRequest {
    /** The username, for callers that have no session. Callers with one send an Authorization header instead. */
    private String token;

    /** The Android app sends its refresh token here, so a sign-out still works after the access token has expired. */
    private String refreshToken;
}