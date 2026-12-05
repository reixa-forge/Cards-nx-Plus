package dev.reixaforge.cardsnx.update

import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** HTTPS for MockWebServer: a self-signed localhost certificate the test client trusts. */
internal object Tls {
    private val localhost: HeldCertificate = HeldCertificate.Builder()
        .addSubjectAlternativeName("localhost")
        .addSubjectAlternativeName(InetAddress.getByName("localhost").canonicalHostName)
        .addSubjectAlternativeName("127.0.0.1")
        .build()
    private val server = HandshakeCertificates.Builder().heldCertificate(localhost).build()
    private val client = HandshakeCertificates.Builder().addTrustedCertificate(localhost.certificate).build()

    /** A started server answering over HTTPS. */
    fun server(): MockWebServer = MockWebServer().apply {
        useHttps(server.sslSocketFactory(), false)
        start()
    }

    /** A client trusting [server]'s certificate (redirects as OkHttp's defaults). */
    fun client(): OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(client.sslSocketFactory(), client.trustManager)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()
}
