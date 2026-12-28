package com.docassistant.api;

import com.docassistant.config.ApiRequestFilter;
import com.docassistant.ratelimit.RateLimitService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/limits")
@Tag(name = "Limits", description = "Remaining request quotas and UTC reset times")
public class LimitsController {

    private final RateLimitService rateLimitService;

    public LimitsController(RateLimitService rateLimitService) {
        this.rateLimitService = rateLimitService;
    }

    @GetMapping
    @Operation(summary = "Get remaining question, upload, and page quotas plus UTC reset times")
    public RateLimitService.LimitsSnapshot getLimits(HttpServletRequest request) {
        String ipHash = (String) request.getAttribute(ApiRequestFilter.IP_HASH_ATTR);
        return rateLimitService.getSnapshot(ipHash);
    }
}
