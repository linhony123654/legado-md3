package io.legado.app.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebReadingAvailabilityTest {
    @Test
    fun pairingAloneDoesNotEnableReports() {
        val paired = WebShelfStatus(address = "https://reader.example/")
        assertNull(paired.sharedReadingAddress)
        assertNull(paired.copy(history = WebReadingHistoryStatus.Current).sharedReadingAddress)
        assertEquals(paired.address, paired.copy(supportsSharedReading = true).sharedReadingAddress)
        assertNull(WebShelfStatus(supportsSharedReading = true).sharedReadingAddress)
    }

    @Test
    fun unsupportedRoutesHaveDifferentFeedbackFromDeniedAccess() {
        assertEquals(WebReadingViewProblem.Unsupported, WebReadingViewProblem.fromHttpStatus(404))
        assertEquals(WebReadingViewProblem.PermissionRequired, WebReadingViewProblem.fromHttpStatus(403))
        assertEquals(WebReadingViewProblem.Unauthorized, WebReadingViewProblem.fromHttpStatus(401))
        assertEquals(WebReadingViewProblem.Unavailable, WebReadingViewProblem.fromHttpStatus(503))
    }
}
