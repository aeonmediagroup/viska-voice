package se.idealvision.viska.voice.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch

class RecordingGateTest {
    @Test fun onlyOneOwnerAndOnlyOwnerCanRelease() {
        val first = Any(); val second = Any()
        assertTrue(RecordingGate.tryAcquire(first))
        assertFalse(RecordingGate.tryAcquire(second))
        RecordingGate.release(second)
        assertFalse(RecordingGate.tryAcquire(second))
        RecordingGate.release(first)
        assertTrue(RecordingGate.tryAcquire(second))
        RecordingGate.release(second)
    }

    @Test fun concurrentAcquisitionHasExactlyOneWinner() {
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val owners = listOf(Any(), Any())
        val won = BooleanArray(2)
        owners.forEachIndexed { i, owner ->
            Thread { start.await(); won[i] = RecordingGate.tryAcquire(owner); done.countDown() }.start()
        }
        start.countDown(); done.await()
        assertTrue(won.count { it } == 1)
        owners.forEach(RecordingGate::release)
    }
}
