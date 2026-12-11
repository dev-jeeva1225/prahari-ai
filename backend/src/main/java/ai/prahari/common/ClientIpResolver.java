package ai.prahari.common;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Finds the caller's IP address for per-IP rate limits.
 *
 * <p>{@code X-Forwarded-For} is a comma-separated list that every proxy appends to, so only the
 * entries added by our own proxies can be trusted: the leftmost entries are whatever the client
 * sent. With {@code trustedProxyHops = n}, the client address is the n-th entry from the right
 * (default 1). The live deployment, reached through the Vercel rewrite, uses 4 (client, Vercel,
 * Cloudflare, Render), read from {@code GET /api/v1/network-check}. Without the header, or with
 * fewer entries than trusted hops, the TCP peer address is used.
 *
 * <p>Spring's forwarded-header handling is turned off ({@code server.forward-headers-strategy:
 * none}) because it trusts the leftmost, client-controlled entry.
 */
@Component
public class ClientIpResolver {

    private final int trustedProxyHops;

    public ClientIpResolver(@Value("${prahari.network.trusted-proxy-hops:1}") int trustedProxyHops) {
        if (trustedProxyHops < 0) {
            throw new IllegalArgumentException("prahari.network.trusted-proxy-hops must be >= 0");
        }
        this.trustedProxyHops = trustedProxyHops;
    }

    public int trustedProxyHops() {
        return trustedProxyHops;
    }

    public String resolve(HttpServletRequest request) {
        return resolve(request.getHeader("X-Forwarded-For"), request.getRemoteAddr());
    }

    String resolve(String forwardedFor, String remoteAddr) {
        if (trustedProxyHops == 0 || forwardedFor == null || forwardedFor.isBlank()) {
            return remoteAddr;
        }
        String[] hops = forwardedFor.split(",");
        int index = hops.length - trustedProxyHops;
        if (index < 0) {
            return remoteAddr;
        }
        String ip = hops[index].strip();
        // Bucket keys are stored in the database: never let a malformed header become one.
        return ip.isEmpty() || ip.length() > 45 || !ip.matches("[0-9A-Fa-f:.]+") ? remoteAddr : ip;
    }
}
