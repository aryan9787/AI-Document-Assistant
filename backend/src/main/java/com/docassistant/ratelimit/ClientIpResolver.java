package com.docassistant.ratelimit;

import com.docassistant.config.AppProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Resolves the real client IP address safely.
 * X-Forwarded-For is honored ONLY when the direct TCP peer (remoteAddr)
 * belongs to the configured list of trusted reverse proxies.
 */
@Component
public class ClientIpResolver {

    private final AppProperties properties;

    public ClientIpResolver(AppProperties properties) {
        this.properties = properties;
    }

    public String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = normalizeIp(request.getRemoteAddr());
        List<String> trustedProxies = properties.getSecurity().getTrustedProxyList();

        if (trustedProxies.isEmpty() || !isTrustedProxy(remoteAddr, trustedProxies)) {
            return remoteAddr;
        }

        String xff = request.getHeader("X-Forwarded-For");
        if (xff == null || xff.isBlank()) {
            return remoteAddr;
        }

        // Walk right-to-left to find the first address not belonging to a trusted proxy.
        // This prevents clients from spoofing the leftmost entry in X-Forwarded-For.
        String[] hops = xff.split(",");
        for (int i = hops.length - 1; i >= 0; i--) {
            String hop = normalizeIp(hops[i]);
            if (!hop.isEmpty() && !isTrustedProxy(hop, trustedProxies)) {
                return hop;
            }
        }
        return normalizeIp(hops[0]);
    }

    private boolean isTrustedProxy(String ip, List<String> trustedProxies) {
        for (String entry : trustedProxies) {
            if (matchesIpOrCidr(ip, entry)) {
                return true;
            }
        }
        return false;
    }

    private boolean matchesIpOrCidr(String candidateIp, String rule) {
        try {
            if (!rule.contains("/")) {
                return InetAddress.getByName(candidateIp).equals(InetAddress.getByName(rule));
            }
            String[] parts = rule.split("/", 2);
            byte[] targetBytes = InetAddress.getByName(candidateIp).getAddress();
            byte[] networkBytes = InetAddress.getByName(parts[0]).getAddress();
            if (targetBytes.length != networkBytes.length) {
                return false;
            }
            int prefixLength = Integer.parseInt(parts[1]);
            int fullBytes = prefixLength / 8;
            int remainingBits = prefixLength % 8;

            for (int i = 0; i < fullBytes; i++) {
                if (targetBytes[i] != networkBytes[i]) {
                    return false;
                }
            }
            if (remainingBits > 0) {
                int mask = (0xFF << (8 - remainingBits)) & 0xFF;
                return (targetBytes[fullBytes] & mask) == (networkBytes[fullBytes] & mask);
            }
            return true;
        } catch (UnknownHostException | NumberFormatException ex) {
            return false;
        }
    }

    private String normalizeIp(String raw) {
        return raw == null ? "0.0.0.0" : raw.trim();
    }
}
