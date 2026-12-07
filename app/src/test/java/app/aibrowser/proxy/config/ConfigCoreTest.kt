package app.aibrowser.proxy.config

import app.aibrowser.model.RouteMode
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ConfigCoreTest {
    /** The host harness deploys only generated test credentials and loopback listeners. */
    @Test fun bothModesWithPinnedNativeCore() {
        val xray = System.getenv("AIBROWSER_XRAY")
        assumeTrue("Set AIBROWSER_XRAY to the 26.10.31 host executable", !xray.isNullOrBlank())
        val app = listOf(File("app"), File(".")).first { File(it,"src/main/assets/routing/custom_routing_white").exists() }.canonicalFile
        val harness = File(app,"src/test/java/app/aibrowser/proxy/config/core-fixture.mjs")
        val p = ProcessBuilder("node",harness.path,xray,listOf(File(app,"src/main/assets"), File(app,"src/main/assets/routing")).first { File(it,"geoip.dat").exists() }.path)
            .redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            val reader = p.inputStream.bufferedReader()
            val init = ConfigJson.read(reader.readLine()).asJsonObject
            val cert = init.get("cert").asString
            val key = init.get("key").asString
            val peer = init.get("peer").asInt
            val direct = init.get("direct").asInt
            val ordinary = "socks5://127.0.0.1:$peer"
            val custom = """{"outbounds":[{"tag":"proxy","protocol":"socks","settings":{"address":"127.0.0.1","port":$peer}},{"tag":"direct","protocol":"freedom"},{"tag":"block","protocol":"blackhole"}],"routing":{"domainStrategy":"AsIs","rules":[{"type":"field","domain":["full:blocked.invalid"],"outboundTag":"block"},{"type":"field","domain":["full:proxied.invalid"],"outboundTag":"proxy"},{"type":"field","port":"$direct","outboundTag":"direct"}]}}"""
            p.outputStream.bufferedWriter().use { output ->
                for (source in (listOf(custom,ordinary) + ConfigTest().shareCases().map { it.first })) for (mode in RouteMode.entries) {
                    val port = init.get(mode.name).asInt
                    val binding = ModeBinding(port,mode.name,"secret-$mode",cert,key)
                    val result = ConfigCompiler.compileMode(source,null,mode,binding)
                    assertTrue(result.toString(), result is CompileResult.Success)
                    output.appendLine((result as CompileResult.Success).json.decodeToString())
                }
            }
            assertTrue("Timed out in real-core fixture",p.waitFor(45,TimeUnit.SECONDS))
            assertEquals(0,p.exitValue())
        } finally {
            p.destroyForcibly()
        }
    }
}
