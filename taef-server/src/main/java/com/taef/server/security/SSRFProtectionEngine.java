package com.taef.server.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;

/**
 * Defense-in-depth Server-Side Request Forgery (SSRF) Protection Engine.
 * <p>
 * Validates external participant URLs to prevent TAEF from being leveraged as an SSRF proxy to probe
 * internal networks, access cloud instance metadata (AWS/GCP/Azure IMDS), or attack local daemon ports.
 */
@Component
public class SSRFProtectionEngine {

    private static final Logger log = LoggerFactory.getLogger(SSRFProtectionEngine.class);

    private static final Set<String> BLOCKED_HOSTNAMES = Set.of(
            "localhost",
            "metadata.google.internal",
            "instance-data"
    );

    private static final Set<String> BLOCKED_IP_LITERALS = Set.of(
            "169.254.169.254",   // AWS/GCP/Azure/DigitalOcean Instance Metadata Service (IMDS)
            "100.100.100.200",   // Alibaba Cloud IMDS
            "fd00:ec2::254"      // AWS IMDS IPv6
    );

    private final boolean allowLoopback;
    private final boolean requireHttps;

    public SSRFProtectionEngine(
            @Value("${taef.ssrf.allow-loopback:false}") boolean allowLoopback,
            @Value("${taef.ssrf.require-https:false}") boolean requireHttps) {
        this.allowLoopback = allowLoopback;
        this.requireHttps = requireHttps;
    }

    /**
     * Validates that the provided URL does not target loopback, private networks, cloud metadata,
     * or unsupported protocols.
     *
     * @param urlString the candidate URL to validate
     * @throws SsrfProtectionException if the URL violates SSRF safety rules
     */
    public void validateUrl(String urlString) throws SsrfProtectionException {
        if (urlString == null || urlString.isBlank()) {
            throw new SsrfProtectionException("URL must not be null or blank");
        }

        URI uri;
        try {
            uri = URI.create(urlString.trim());
        } catch (IllegalArgumentException ex) {
            throw new SsrfProtectionException("Malformed URL: " + ex.getMessage(), ex);
        }

        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new SsrfProtectionException("URL scheme is required (e.g., https:// or http://)");
        }

        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new SsrfProtectionException("Unsupported URL protocol scheme: " + scheme + ". Only HTTP and HTTPS are permitted.");
        }

        if (requireHttps && !"https".equals(scheme)) {
            throw new SsrfProtectionException("HTTPS is strictly required for participant endpoints in this environment.");
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new SsrfProtectionException("URL host is missing or invalid");
        }

        String normalizedHost = host.toLowerCase(Locale.ROOT).trim();

        // 1. Check known dangerous hostnames
        if (BLOCKED_HOSTNAMES.contains(normalizedHost) || normalizedHost.endsWith(".localhost") || normalizedHost.endsWith(".internal")) {
            if (!allowLoopback || !normalizedHost.contains("localhost")) {
                throw new SsrfProtectionException("Access to internal/metadata hostname is forbidden: " + host);
            }
        }

        // 2. Check known cloud metadata IP literals
        if (BLOCKED_IP_LITERALS.contains(normalizedHost)) {
            throw new SsrfProtectionException("Access to cloud metadata IP is strictly forbidden: " + host);
        }

        // 3. DNS Resolution & IP validation (guards against DNS rebinding attacks)
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(normalizedHost);
        } catch (UnknownHostException ex) {
            throw new SsrfProtectionException("Unable to resolve host: " + normalizedHost, ex);
        }

        if (addresses == null || addresses.length == 0) {
            throw new SsrfProtectionException("No IP addresses resolved for host: " + normalizedHost);
        }

        for (InetAddress addr : addresses) {
            validateAddress(addr, normalizedHost);
        }
    }

    /**
     * Checks if a URL is safe without throwing an exception.
     */
    public boolean isSafe(String urlString) {
        try {
            validateUrl(urlString);
            return true;
        } catch (SsrfProtectionException ex) {
            log.debug("SSRF validation failed for URL '{}': {}", urlString, ex.getMessage());
            return false;
        }
    }

    private void validateAddress(InetAddress addr, String host) {
        // 1. Direct Loopback check (catches 127.0.0.0/8 and IPv6 ::1)
        if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()) {
            if (!allowLoopback) {
                throw new SsrfProtectionException("Access to loopback/local address is forbidden: " + host + " (" + addr.getHostAddress() + ")");
            }
            return;
        }

        // 2. Handle IPv6-mapped IPv4 addresses (e.g. ::ffff:127.0.0.1 or ::ffff:169.254.169.254)
        if (addr instanceof Inet6Address) {
            byte[] rawBytes = addr.getAddress();
            if (rawBytes.length == 16 && isIpv4Mapped(rawBytes)) {
                try {
                    byte[] ip4Bytes = Arrays.copyOfRange(rawBytes, 12, 16);
                    addr = InetAddress.getByAddress(ip4Bytes);

                    if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()) {
                        if (!allowLoopback) {
                            throw new SsrfProtectionException("Access to loopback address is forbidden: " + host + " (" + addr.getHostAddress() + ")");
                        }
                        return;
                    }
                } catch (UnknownHostException ignored) {
                }
            }
        }

        // Link-Local (169.254.0.0/16, fe80::/10 - includes AWS/cloud metadata subnets)
        if (addr.isLinkLocalAddress()) {
            throw new SsrfProtectionException("Access to link-local address is forbidden: " + host + " (" + addr.getHostAddress() + ")");
        }

        // Site-Local / RFC 1918 Private Ranges (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16)
        if (addr.isSiteLocalAddress()) {
            throw new SsrfProtectionException("Access to private internal network is forbidden: " + host + " (" + addr.getHostAddress() + ")");
        }

        // Multicast
        if (addr.isMulticastAddress()) {
            throw new SsrfProtectionException("Access to multicast address is forbidden: " + host + " (" + addr.getHostAddress() + ")");
        }

        // Explicit Cloud Metadata IP check
        String ipString = addr.getHostAddress();
        if (BLOCKED_IP_LITERALS.contains(ipString)) {
            throw new SsrfProtectionException("Access to cloud metadata IP is forbidden: " + host + " (" + ipString + ")");
        }
    }

    private boolean isIpv4Mapped(byte[] bytes) {
        if (bytes == null || bytes.length != 16) {
            return false;
        }
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) return false;
        }
        return (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF;
    }

    public boolean isAllowLoopback() {
        return allowLoopback;
    }

    public boolean isRequireHttps() {
        return requireHttps;
    }
}
