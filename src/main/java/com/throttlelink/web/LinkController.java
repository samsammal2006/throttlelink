package com.throttlelink.web;

import java.util.Map;

import com.throttlelink.config.ThrottleLinkProperties;
import com.throttlelink.link.Link;
import com.throttlelink.link.LinkExceptions.InvalidUrlException;
import com.throttlelink.link.LinkService;
import com.throttlelink.link.LinkStats;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
public class LinkController {

    private final LinkService links;
    private final ThrottleLinkProperties props;

    public LinkController(LinkService links, ThrottleLinkProperties props) {
        this.links = links;
        this.props = props;
    }

    @PostMapping("/api/shorten")
    public ResponseEntity<ShortenResponse> shorten(@RequestBody ShortenRequest body, HttpServletRequest request) {
        if (body == null || body.url() == null) {
            throw new InvalidUrlException("url is required");
        }
        Link link = links.create(body.url(), body.customAlias(), body.expiresInSeconds());
        String shortUrl = origin(request) + "/" + link.code();
        ShortenResponse response = new ShortenResponse(
                link.code(), shortUrl, link.url(), link.createdAt(), link.expiresAt());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{code:" + Routes.CODE_PATTERN + "}")
    public ResponseEntity<Void> redirect(@PathVariable String code, HttpServletRequest request) {
        Link link = links.resolve(code);
        if (!"HEAD".equals(request.getMethod())) {
            links.recordClick(code);
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, link.url())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .build();
    }

    @GetMapping("/api/stats/{code:" + Routes.CODE_PATTERN + "}")
    public LinkStats stats(@PathVariable String code) {
        return links.stats(code);
    }

    @GetMapping("/api/health")
    public Map<String, String> health() {
        return Map.of("status", "UP");
    }

    private String origin(HttpServletRequest request) {
        String configured = props.getBaseUrl();
        if (configured != null && !configured.isBlank()) {
            return configured.endsWith("/") ? configured.substring(0, configured.length() - 1) : configured;
        }
        return ServletUriComponentsBuilder.fromContextPath(request).build().toUriString();
    }
}
