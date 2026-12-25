package io.legado.app.feature.reader.core.scroll

import org.junit.Assert.assertEquals
import org.junit.Test

class ReaderScrollSettlePolicyTest {
    @Test
    fun longWindowWaitsLongerBeforeHostCommit() {
        assertEquals(32L, ReaderScrollSettlePolicy.idleDelayMillis(longWindow = false))
        assertEquals(150L, ReaderScrollSettlePolicy.idleDelayMillis(longWindow = true))
    }
}
