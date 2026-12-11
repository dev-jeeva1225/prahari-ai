package ai.prahari.admin;

import ai.prahari.common.ClientIpResolver;
import jakarta.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Shows how the backend sees the caller's own request: the forwarding headers each proxy added
 * and the client IP that per-IP rate limits will use. It lets an admin set
 * {@code PRAHARI_TRUSTED_PROXY_HOPS} from evidence after deploying behind Vercel, Render and
 * Cloudflare. Admins only, and it only ever echoes the admin's own request.
 */
@RestController
@RequestMapping("/api/v1/network-check")
public class NetworkCheckController {

    private static final String[] HEADERS = {
            "X-Forwarded-For", "X-Real-IP", "True-Client-IP", "CF-Connecting-IP", "X-Vercel-Forwarded-For", "Forwarded",
    };

    private final ClientIpResolver clientIp;

    public NetworkCheckController(ClientIpResolver clientIp) {
        this.clientIp = clientIp;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Map<String, Object> check(HttpServletRequest request) {
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : HEADERS) {
            String value = request.getHeader(name);
            if (value != null) {
                // Header values are only echoed back to the admin who sent them; cap their length anyway.
                headers.put(name, value.length() > 300 ? value.substring(0, 300) : value);
            }
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("trustedProxyHops", clientIp.trustedProxyHops());
        body.put("resolvedClientIp", clientIp.resolve(request));
        body.put("remoteAddr", request.getRemoteAddr());
        body.put("headers", headers);
        return body;
    }
}
