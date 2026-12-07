package app.aibrowser.proxy.config

import org.junit.Assert.assertEquals
import org.junit.Test

class NodeEndpointsTest {
    @Test fun shareLinkShowsServerAndTransportWithoutCredentialsOrSni() {
        val uri = "vless://01234567-89ab-cdef-0123-456789abcdef@edge.example:8443" +
            "?type=ws&security=tls&sni=front.example&path=%2Fhidden#example"
        assertEquals(listOf(NodeEndpoint("edge.example:8443", "WebSocket · TLS")), NodeEndpoints.read(uri))
    }

    @Test fun multipleOutboundsOnlyExposeProxyPeers() {
        val config = """{"inbounds":[{"listen":"127.0.0.1","port":1234}],"outbounds":[
            {"protocol":"vless","settings":{"vnext":[{"address":"203.0.113.8","port":443,"users":[{"id":"secret"}]}]}},
            {"protocol":"socks","settings":{"servers":[{"address":"alt.example","port":"1080"}]}},
            {"protocol":"wireguard","settings":{"address":["10.0.0.1/32"],"peers":[{"endpoint":"[2001:db8::1]:51820"}]}},
            {"protocol":"freedom","settings":{"address":"other.example","port":80}},
            {"protocol":"http","settings":{"address":"user:password@example.com","port":80}},
            {"protocol":"trojan","settings":{"address":"edge.example","port":0}}
        ]}"""
        assertEquals(listOf("203.0.113.8:443", "alt.example:1080", "[2001:db8::1]:51820"),
            NodeEndpoints.read(config).map { it.address })
    }
}
