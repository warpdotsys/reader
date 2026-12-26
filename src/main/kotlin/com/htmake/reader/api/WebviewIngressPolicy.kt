package com.htmake.reader.api

import com.htmake.reader.license.LicensePayload
import com.htmake.reader.license.LicenseService
import io.vertx.core.net.SocketAddress

/**
 * Client IP gate for `/api/webview/live`.
 *
 * Only the direct socket peer is inspected, matching the HTTP `/reader3/...`
 * middleware. Forwarded-For style headers are deliberately not trusted here
 * because deployments have no explicit trusted-proxy configuration.
 */
internal object WebviewIngressPolicy {
    fun ipAllowed(policy: LicensePayload, remoteAddress: SocketAddress?): Boolean =
        LicenseService.ipAllowed(policy, remoteAddress?.host())

    fun transportAllowed(policy: LicensePayload, secureTransport: Boolean): Boolean =
        !policy.requireHttps || secureTransport
}
