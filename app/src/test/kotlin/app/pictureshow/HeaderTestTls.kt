/* SPDX-License-Identifier: MPL-2.0
 * Copyright (c) Legitimate LLC.
 */
package app.pictureshow

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

internal class HeaderTestTls {
    private val certificate = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
    private val server = HandshakeCertificates.Builder().heldCertificate(certificate).build()
    private val client = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()

    fun secure(mock: MockWebServer) = mock.useHttps(server.sslSocketFactory(), false)

    fun okHttp(): OkHttpClient.Builder = OkHttpClient.Builder().sslSocketFactory(client.sslSocketFactory(), client.trustManager)

    fun api(lookup: ServerHeadersLookup): HttpClient = HttpClient(OkHttp) {
        configureApiHttpClient()
        engine {
            config { sslSocketFactory(client.sslSocketFactory(), client.trustManager) }
            addNetworkInterceptor(ServerHeadersInterceptor(lookup))
        }
    }
}
