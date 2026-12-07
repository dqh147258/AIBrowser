package app.aibrowser.proxy.config.upstream.extension

import java.net.URI

val URI.idnHost: String get() = host?.removeSurrounding("[", "]").orEmpty()
