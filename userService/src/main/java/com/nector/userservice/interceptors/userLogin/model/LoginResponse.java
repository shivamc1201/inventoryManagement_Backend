package com.nector.userservice.interceptors.userLogin.model;

import com.nector.userservice.common.BaseLoginResponse;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;
import java.util.Set;

@Data
@Schema(description = "User login response")
public class LoginResponse implements BaseLoginResponse {
    @Schema(description = "JWT token", example = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9...")
    private String token;
    
    @Schema(description = "Token type", example = "Bearer")
    private String type;
    
    @Schema(description = "Username", example = "john_doe")
    private String username;
    
    @Schema(description = "Login status message", example = "Login successful")
    private String message;
    
    @Schema(description = "User role type")
    private String roleType;
    
    @Schema(description = "User ID")
    private Long userId;
    
    @Schema(description = "User features with details")
    private List<Object> features;
    
    @Schema(description = "Feature names for quick lookup")
    private Set<String> featureNames;

    @Schema(description = "LOGIN/LOGOUT status")
    private String loginStatus;

    @Schema(description = "Seconds the access token stays valid")
    private Integer expiresIn;

    @Schema(description = "Refresh token. Sent in the body only to the Android app; browsers get it in an HttpOnly cookie")
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    private String refreshToken;

    @Schema(description = "Full name of the logged-in user")
    private String name;
    
    public LoginResponse(String token, String type, String username, String message) {
        this.token = token;
        this.type = type;
        this.username = username;
        this.message = message;
        this.loginStatus = "LOGGED_IN";
    }
    
    public LoginResponse(String token, String type, String username, String message, String roleType, Long userId, List<Object> features, Set<String> featureNames, String loginStatus) {
        this.token = token;
        this.type = type;
        this.username = username;
        this.message = message;
        this.roleType = roleType;
        this.userId = userId;
        this.features = features;
        this.featureNames = featureNames;
        this.loginStatus = loginStatus;
    }
}