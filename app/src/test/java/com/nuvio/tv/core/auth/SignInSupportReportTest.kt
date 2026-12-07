package com.nuvio.tv.core.auth

import com.nuvio.tv.core.auth.diagnostics.needsSignInSupportReport
import org.junit.Assert.*
import org.junit.Test

class SignInSupportReportTest {
    @Test fun onlyInteractiveFailuresGenerateASupportReport() {
        for (flow in listOf("qr_login", "signup", "password_login")) {
            assertTrue(needsSignInSupportReport(flow, "failed"))
            for (status in listOf("success", "cancelled", "expired", "used"))
                assertFalse(needsSignInSupportReport(flow, status))
        }
        assertFalse(needsSignInSupportReport("refresh_token", "failed"))
        assertFalse(needsSignInSupportReport("startup_auth", "failed"))
    }
}
