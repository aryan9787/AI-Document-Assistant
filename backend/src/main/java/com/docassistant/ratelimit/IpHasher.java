package com.docassistant.ratelimit;

import com.docassistant.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * Produces a salted HMAC-SHA256 hash of a client IP so raw IP addresses are never stored.
 */
@Component
public class IpHasher {

    private final AppProperties properties;

    public IpHasher(AppProperties properties) {
        this.properties = properties;
    }

    public String hashIp(String rawIp) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            byte[] keyBytes = properties.getSecurity().getIpHashSalt().getBytes(StandardCharsets.UTF_8);
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(rawIp.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute IP hash", ex);
        }
    }
}
