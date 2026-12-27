package com.geeameal.uniremote

import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLProtocolException
import org.junit.Assert.*
import org.junit.Test

class TvTlsCompatibilityTest {
    @Test fun retryHandshakeAndProtocolAlerts() {
        assertTrue(canRetryTvTls(SSLHandshakeException("alert")))
        assertTrue(canRetryTvTls(SSLProtocolException("alert")))
    }

    @Test fun neverRetryFailedCertificateValidation() {
        val failure = SSLHandshakeException("certificate validation failed")
        failure.initCause(CertificateException("TV identity changed"))
        assertFalse(canRetryTvTls(failure))
    }

    @Test fun reportBothTlsAttempts() {
        val failure = TvTlsCompatibilityException(
            SSLHandshakeException("alert"),
            SSLProtocolException("HANDSHAKE_FAILURE"))
        val diagnostic = connectionDiagnostic("Pairing TLS (6467)", failure)
        assertTrue(diagnostic.contains("TLS 1.2 only"))
        assertTrue(diagnostic.contains("TLS handshake failure"))
    }
}
