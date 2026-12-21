package com.nector.userservice.interceptors.userLogout.service;

import com.nector.userservice.interceptors.userLogout.model.LogoutRequest;
import com.nector.userservice.interceptors.userLogout.model.LogoutResponse;

public interface LogoutService {
    LogoutResponse logoutUser(LogoutRequest request);

    /** Ends the login that a refresh token belongs to. */
    LogoutResponse logoutWithRefreshToken(String refreshToken);
}