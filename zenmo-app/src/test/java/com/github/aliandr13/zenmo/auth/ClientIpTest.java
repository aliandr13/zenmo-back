package com.github.aliandr13.zenmo.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;

class ClientIpTest {

    private static final String CLIENT = "203.0.113.7";

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "172.18.0.4", "10.0.0.1", "192.168.1.1", "::1", "[::1]", "fd00::4", "fc00::4"})
    void trustsTheHeaderFromAPrivatePeer(String peer) {
        assertThat(clientIp(peer, CLIENT)).isEqualTo(new ClientIp(CLIENT, CLIENT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"198.51.100.1", "252.0.0.1", "2001:db8::1"})
    void ignoresTheHeaderFromAPublicPeer(String peer) {
        assertThat(clientIp(peer, CLIENT).address()).isNotEqualTo(CLIENT);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "localhost", "example.com", "203.0.113.7, 10.0.0.1", "[", "1.2.3.4\nfake log line"})
    void usesThePeerWhenTheHeaderIsNotAnIp(String header) {
        assertThat(clientIp("172.18.0.4", header)).isEqualTo(new ClientIp("172.18.0.4", "172.18.0.4"));
    }

    @Test
    void ignoresOtherForwardedHeaders() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("172.18.0.4");
        request.addHeader("Forwarded", "for=" + CLIENT);
        request.addHeader("X-Forwarded-For", CLIENT);

        assertThat(ClientIp.of(request).address()).isEqualTo("172.18.0.4");
    }

    @Test
    void countsIpv6ByNetwork() {
        ClientIp first = clientIp("127.0.0.1", "2001:db8:1:2::1");
        ClientIp sameNetwork = clientIp("127.0.0.1", "2001:db8:1:2:ffff::9");
        ClientIp otherNetwork = clientIp("127.0.0.1", "2001:db8:1:3::1");

        assertThat(first).isEqualTo(new ClientIp("2001:db8:1:2:0:0:0:1", "20010db800010002/64"));
        assertThat(sameNetwork.limitKey()).isEqualTo(first.limitKey());
        assertThat(otherNetwork.limitKey()).isNotEqualTo(first.limitKey());
    }

    @Test
    void keepsAnUnparsablePeerAsIs() {
        assertThat(clientIp("unknown", CLIENT)).isEqualTo(new ClientIp("unknown", "unknown"));
    }

    private static ClientIp clientIp(String peer, String header) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(peer);
        if (header != null) {
            request.addHeader(ClientIp.HEADER, header);
        }
        return ClientIp.of(request);
    }
}
