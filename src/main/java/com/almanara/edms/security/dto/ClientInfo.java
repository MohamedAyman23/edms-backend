package com.almanara.edms.security.dto;

import jakarta.servlet.http.HttpServletRequest;

/** Audit metadata stored with each refresh token. */
public record ClientInfo(String userAgent, String ipAddress) {

    public static ClientInfo from(HttpServletRequest request) {
        // Behind Cloudflare/a proxy, set server.forward-headers-strategy=native so getRemoteAddr() is the real client.
        return new ClientInfo(request.getHeader("User-Agent"), request.getRemoteAddr());
    }
}
