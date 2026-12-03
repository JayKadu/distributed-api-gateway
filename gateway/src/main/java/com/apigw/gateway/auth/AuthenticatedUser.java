package com.apigw.gateway.auth;

import java.util.List;

/**
 * The caller identity extracted from a verified JWT, stored as an exchange attribute.
 */
public record AuthenticatedUser(String subject, String tier, List<String> roles) {

    public static final String ATTRIBUTE = AuthenticatedUser.class.getName();

    public boolean hasRole(String role) {
        return roles != null && roles.contains(role);
    }
}
