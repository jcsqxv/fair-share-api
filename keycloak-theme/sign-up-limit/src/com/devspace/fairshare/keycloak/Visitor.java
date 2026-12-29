package com.devspace.fairshare.keycloak;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import org.keycloak.http.HttpRequest;
import org.keycloak.models.KeycloakSession;

final class Visitor {
    /** The header in which the proxy says who the visitor is. Without this setting, Keycloak's own address counts. */
    private static final String HEADER = System.getenv("VISITOR_ADDRESS_HEADER");

    /** Every request through the proxy without one usable address counts together. */
    static final String UNKNOWN = "unknown";

    private static final Pattern IPV4 = Pattern.compile("((25[0-5]|2[0-4]\\d|1?\\d?\\d)(\\.(?!$)|$)){4}");

    private Visitor() {}

    /** The network the visitor comes from. */
    static String network(KeycloakSession session) {
        HttpRequest request = session.getContext().getHttpRequest();
        // Keycloak decides about the proxy by the address of the connection itself, not by one from a header
        if (HEADER == null || HEADER.isBlank() || !request.isProxyTrusted())
            return networkOf(List.of(session.getContext().getConnection().getRemoteAddr()));
        return networkOf(request.getHttpHeaders().getRequestHeader(HEADER));
    }

    /** An IPv4 address, or the /64 of an IPv6 one, because one connection has all addresses of a /64. */
    static String networkOf(List<String> addresses) {
        if (addresses == null || addresses.size() != 1) return UNKNOWN;
        String address = addresses.getFirst().strip();
        if (IPV4.matcher(address).matches()) return address;
        // Only IPv6 has colons, and with them Java never asks a DNS server
        if (!address.contains(":")) return UNKNOWN;
        try {
            InetAddress parsed = InetAddress.getByName(address);
            // Java turns an IPv4 address written as IPv6 into an IPv4 one
            if (!(parsed instanceof Inet6Address)) return parsed.getHostAddress();
            return HexFormat.of().formatHex(Arrays.copyOf(parsed.getAddress(), 8)) + "/64";
        } catch (UnknownHostException notAnAddress) {
            return UNKNOWN;
        }
    }
}
