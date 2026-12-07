package app.aibrowser.proxy.config

import app.aibrowser.model.RouteMode
import com.google.gson.JsonObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class ConfigTest {
    private val bind = ModeBinding(13821, "u", "p", "test certificate", "test key")
    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray())
    private val id = "aaaa0000-bbbb-4ccc-8ddd-eeeeeeeeeeee"
    private fun json(s: String, mode: RouteMode, tag: String? = null): JsonObject {
        val result = ConfigCompiler.compileMode(s, tag, mode, bind)
        assertTrue(result.toString(), result is CompileResult.Success)
        return ConfigJson.read((result as CompileResult.Success).json.decodeToString()).asJsonObject
    }
    private val proxy = """{"tag":"remote","protocol":"socks","settings":{"servers":[{"address":"127.0.0.1","port":9080}]}}"""
    private val direct = """{"tag":"direct","protocol":"freedom","settings":{}}"""
    private val blocked = """{"tag":"block","protocol":"blackhole"}"""
    private val custom = """{"inbounds":[{"tag":"old","protocol":"socks"}],"outbounds":[$direct,$proxy,$blocked],"routing":{"rules":[{"type":"field","inboundTag":["old"],"domain":["full:example.invalid"],"outboundTag":"block"}]}}"""

    internal fun shareCases(): List<Pair<String,String>> {
        val keyA = b64("A".repeat(32))
        val keyB = b64("B".repeat(32))
        return listOf(
            "vmess://" + b64("""{"v":"2","ps":"Demo","add":"127.0.0.1","port":"443","id":"$id","net":"ws","path":"/ws","tls":"tls","sni":"example.test"}""") to "vmess",
            "ss://" + b64("aes-128-gcm:demo") + "@127.0.0.1:8388" to "shadowsocks",
            "ss://" + b64("aes-128-gcm:demo@127.0.0.1:8388") to "shadowsocks",
            "socks5://demo:example@127.0.0.1:1080" to "socks",
            "socks4://127.0.0.1:1080" to "socks",
            "vless://$id@127.0.0.1:443?type=ws&security=tls&sni=example.test&path=%2Fsocket" to "vless",
            "trojan://demo@127.0.0.1:443?security=tls&type=grpc&serviceName=test" to "trojan",
            "hy2://demo@127.0.0.1:443?sni=example.test" to "hysteria",
            "wireguard://$keyA@127.0.0.1:1234?publickey=$keyB" to "wireguard",
            "[Interface]\nAddress=172.16.0.2/32\nPrivateKey=$keyA\n[Peer]\nPublicKey=$keyB\nEndpoint=[::1]:1234" to "wireguard",
            "v2rayn://" + b64("""{"IndexId":"http","ConfigType":10,"Address":"127.0.0.1","Port":8888,"Network":"tcp","Remarks":"saved HTTP"}""") to "http",
        )
    }

    @Test fun shareFormatsAndTransport() {
        val cases = shareCases()
        for ((text, protocol) in cases) {
            val parsed = ConfigImporter.parse(text)
            assertEquals(protocol, 1, parsed.nodes.size)
            for (mode in RouteMode.entries) {
                val out = json(parsed.nodes.single().original, mode).getAsJsonArray("outbounds")[0].asJsonObject
                assertEquals(protocol, out.string("protocol"))
            }
        }
        val stream = json(cases[5].first, RouteMode.FULL).getAsJsonArray("outbounds")[0].asJsonObject.getAsJsonObject("streamSettings")
        assertEquals("/socket", stream.getAsJsonObject("wsSettings").string("path"))
        assertEquals("example.test", stream.getAsJsonObject("tlsSettings").string("serverName"))
    }

    @Test fun batchOrderingFailuresAndFingerprint() {
        val first = "socks5://127.0.0.1:1080#one"
        val second = "socks5://127.0.0.1:1080#two"
        val text = listOf(first, "broken", second, "https://sub.example.test/KEY", "http://public.example.test/list").joinToString("\n")
        val parsed = ConfigImporter.parse(b64(text))
        assertEquals(listOf("one","two"), parsed.nodes.map { it.label })
        assertEquals(parsed.nodes.first().semantic, parsed.nodes.last().semantic)
        assertEquals(listOf(2,5), parsed.issues.map { it.row })
        assertEquals(1, parsed.subscriptionUrls.size)
        val multi = ConfigImporter.parse("[$custom,null,$custom]")
        assertEquals(listOf(2), multi.issues.map { it.row })
        assertEquals(2, multi.nodes.size)
        val exact = """{ "remarks": "brackets [], quoted \" }", "outbounds": [$proxy] }"""
        assertEquals(exact, ConfigImporter.parse("[$exact, $custom]").nodes.first().original)
        assertEquals(" \n$custom\n", ConfigImporter.parse(" \n$custom\n").nodes.single().original)
    }

    @Test fun byteAndRecordLimits() {
        val bytes = "socks://127.0.0.1:1080".padEnd(ConfigImporter.MAX_BYTES).toByteArray()
        assertEquals(1, ConfigImporter.parse(ByteArrayInputStream(bytes)).nodes.size)
        assertEquals("IMPORT_LIMIT", ConfigImporter.parse(ByteArrayInputStream(bytes + 32.toByte())).issues.single().code)
        assertEquals("INVALID_INPUT",ConfigImporter.parse(ByteArrayInputStream(byteArrayOf(-1))).issues.single().code)
        assertEquals("IMPORT_LIMIT", ConfigImporter.parse("bad\n".repeat(10_001)).issues.single().code)
        val maximum = ConfigImporter.parse((1..10_000).joinToString("\n") { "socks://127.0.0.1:$it" })
        assertEquals(10_000, maximum.nodes.size)
        assertTrue(maximum.issues.isEmpty())
        assertTrue(ConfigImporter.parse("").nodes.isEmpty())
        assertTrue(ConfigImporter.parse("""{"outbounds":[],"OutBounds":[]}""").nodes.isEmpty())
    }

    @Test fun customPreservesRulesAndIndependentFailures() {
        val full = json(custom, RouteMode.FULL)
        assertFalse(full.has("routing"))
        assertEquals(listOf("remote"), full.getAsJsonArray("outbounds").map { it.asJsonObject.string("tag") })
        val rules = json(custom, RouteMode.RULES)
        assertEquals("direct", rules.getAsJsonArray("outbounds")[0].asJsonObject.string("tag"))
        val rule = rules.getAsJsonObject("routing").getAsJsonArray("rules").single().asJsonObject
        assertEquals("browser",rule.getAsJsonArray("inboundTag").single().asString)
        val unmapped = custom.replace("""["old"]""","""["missing"]""")
        assertEquals("$.routing.rules[0].inboundTag",(ConfigCompiler.compileMode(unmapped,null,RouteMode.RULES,bind) as CompileResult.Failure).path)
        json(unmapped,RouteMode.FULL)
        assertEquals("NO_PROXY_EGRESS",(ConfigCompiler.compileMode(custom,"retired",RouteMode.FULL,bind) as CompileResult.Failure).code)
        json(custom,RouteMode.RULES)
    }

    @Test fun fullChecksGraphAndAllowsTransportOnlyFreedom() {
        val prefix = proxy.dropLast(1)
        val hop = ""","streamSettings":{"sockopt":{"dialerProxy":"direct"}}}"""
        val chain = """{"outbounds":[$prefix$hop,$direct,$blocked]}"""
        assertEquals(2,json(chain, RouteMode.FULL).getAsJsonArray("outbounds").size())
        for (bad in listOf(chain.replace("""{"dialerProxy":"direct"}""","""{"dialerProxy":"remote"}"""),
                chain.replace("dialerProxy","DIALERPROXY"), chain.replace("""{"dialerProxy":"direct"}""","""{"dialerProxy":"absent"}"""),
                chain.replace("""{"servers":""","""{"Reverse":{},"servers":"""), chain.replace("""{"sockopt":""","""{"address":"example.test","sockopt":"""))) {
            assertTrue(ConfigCompiler.compileMode(bad,null,RouteMode.FULL,bind) is CompileResult.Failure)
        }
        val two = """{"outbounds":[$proxy,${proxy.replace("remote","next")},$direct]}"""
        assertEquals(listOf("remote","next"), ConfigCompiler.fullOutboundCandidates(two))
        assertTrue(ConfigCompiler.compileMode(two,null,RouteMode.FULL,bind) is CompileResult.Failure)
        assertEquals("next", json(two,RouteMode.FULL,"next").getAsJsonArray("outbounds").single().asJsonObject.string("tag"))
    }

    @Test fun v2rayNChainsResolveExplicitMembersInUpstreamOrder() {
        fun share(raw: String) = "v2rayn://" + b64(raw)
        fun member(index: String, port: Int) = share("""{"IndexId":"$index","ConfigType":4,"Remarks":"$index","Address":"127.0.0.1","Port":$port,"Network":"tcp"}""")
        val a = member("A",10001)
        val b = member("B",10002)
        val chain = share("""{"IndexId":"chain","ConfigType":102,"Network":"tcp","ProtoExtraObj":{"ChildItems":"A,B"}}""")
        val group = share("""{"IndexId":"group","ConfigType":101,"Network":"tcp","ProtoExtraObj":{"ChildItems":"A,B"}}""")
        val imported = ConfigImporter.parse(listOf(chain,group,a,b).joinToString("\n"))
        assertTrue(imported.issues.isEmpty())
        val chainRaw = imported.nodes[0].original
        for (mode in RouteMode.entries) {
            val out = json(chainRaw, mode).getAsJsonArray("outbounds")
            assertEquals(10002,out[0].asJsonObject.getAsJsonObject("settings").get("port").asInt)
            assertEquals("proxy-proxy-1",out[0].asJsonObject.getAsJsonObject("streamSettings").getAsJsonObject("sockopt").string("dialerProxy"))
            assertEquals(10001,out[1].asJsonObject.getAsJsonObject("settings").get("port").asInt)
        }
        assertEquals(listOf("proxy"),ConfigCompiler.fullOutboundCandidates(chainRaw))
        val groupRaw=imported.nodes[1].original
        assertEquals(listOf("proxy-proxy-1-A","proxy-proxy-2-B"),ConfigCompiler.fullOutboundCandidates(groupRaw))
        assertEquals(10002,json(groupRaw,RouteMode.FULL,"proxy-proxy-2-B").getAsJsonArray("outbounds")[0].asJsonObject.getAsJsonObject("settings").get("port").asInt)
        assertTrue(ConfigCompiler.compileMode(groupRaw,null,RouteMode.RULES,bind) is CompileResult.Failure)
        assertTrue(ConfigCompiler.compileMode(chain,null,RouteMode.FULL,bind) is CompileResult.Failure)
    }

    @Test fun whiteMatchesPackagedAsset() {
        val dir = listOf(File("src/main/assets/routing"), File("app/src/main/assets/routing")).first(File::isDirectory)
        val template = ConfigJson.read(File(dir,"custom_routing_white").readText()).asJsonArray
        template.forEach { it.asJsonObject.apply { remove("remarks"); addProperty("type","field") } }
        val cfg = json("socks5://127.0.0.1:1080",RouteMode.RULES)
        assertEquals(template,cfg.getAsJsonObject("routing").getAsJsonArray("rules"))
        assertEquals("AsIs",cfg.getAsJsonObject("routing").string("domainStrategy"))
        assertEquals("proxy",cfg.getAsJsonArray("outbounds").first().asJsonObject.string("tag"))
    }
}
