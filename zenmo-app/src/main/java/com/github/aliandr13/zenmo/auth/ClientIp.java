package com.github.aliandr13.zenmo.auth;

import jakarta.servlet.http.HttpServletRequest;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.HexFormat;

/**
 * The client's IP address.
 *
 * @param address  the address, for logs
 * @param limitKey what rate limits count by: the IPv4 address, or the /64 network of an IPv6 address, since one
 *                 client usually has a whole /64 to pick addresses from
 */
record ClientIp(String address, String limitKey) {

    /**
     * Set by Caddy to the address of its own peer, replacing any value the client sent. Jetty's forwarded-header
     * support is not used instead, because it prefers the {@code Forwarded} header, which Caddy passes through from
     * the client unchanged.
     */
    static final String HEADER = "X-Real-IP";

    private static final int NETWORK_BYTES = 8;

    /**
     * Reads the client's IP: {@link #HEADER} when the request comes from a private or loopback address (the reverse
     * proxy), otherwise, or when the header isn't an IP address, the address of the peer.
     */
    static ClientIp of(HttpServletRequest request) {
        InetAddress peer = parse(request.getRemoteAddr());
        if (peer == null) {
            String raw = String.valueOf(request.getRemoteAddr());
            return new ClientIp(raw, raw);
        }
        InetAddress forwarded = isPrivate(peer) ? parse(request.getHeader(HEADER)) : null;
        return of(forwarded == null ? peer : forwarded);
    }

    private static ClientIp of(InetAddress ip) {
        String address = ip.getHostAddress();
        if (ip instanceof Inet6Address) {
            return new ClientIp(address, HexFormat.of().formatHex(ip.getAddress(), 0, NETWORK_BYTES) + "/64");
        }
        return new ClientIp(address, address);
    }

    /** Parses an IP literal (never a DNS lookup); null when it isn't one. */
    private static InetAddress parse(String value) {
        if (value == null) {
            return null;
        }
        String literal = value.trim();
        if (literal.startsWith("[") && literal.endsWith("]")) {
            literal = literal.substring(1, literal.length() - 1);
        }
        try {
            return InetAddress.ofLiteral(literal);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isPrivate(InetAddress ip) {
        // isSiteLocalAddress doesn't know the IPv6 unique local addresses (fc00::/7), which Docker networks use
        boolean uniqueLocal = ip instanceof Inet6Address && (ip.getAddress()[0] & 0xfe) == 0xfc;
        return ip.isLoopbackAddress() || ip.isSiteLocalAddress() || uniqueLocal;
    }
}
