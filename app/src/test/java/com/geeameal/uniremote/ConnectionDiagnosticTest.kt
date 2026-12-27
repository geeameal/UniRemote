package com.geeameal.uniremote

import org.junit.Assert.*
import org.junit.Test
import javax.net.ssl.SSLHandshakeException
import java.security.cert.CertificateException

class ConnectionDiagnosticTest {
    @Test fun certificateReasonIsSpecificAndDoesNotLeakRawMessage() {
        val error = SSLHandshakeException("handshake failed").apply {
            initCause(CertificateException("TV certificate key too small: raw data must not be copied"))
        }
        val report = connectionDiagnostic("Pairing TLS (6467)", error)
        assertTrue(report.contains("TV RSA certificate below minimum key size"))
        assertFalse(report.contains("raw data"))
        assertTrue(report.contains("SSLHandshakeException"))
    }
    @Test fun unknownMessageIsNotExposed() {
        val report = connectionDiagnostic("Remote TLS (6466)", SSLHandshakeException("secret text"))
        assertTrue(report.contains("TLS handshake failed"))
        assertFalse(report.contains("secret text"))
    }
}
