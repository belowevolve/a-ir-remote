package belowevolve.tvhome

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayCadenceTest {
    private fun sample(interval: (Int) -> Long) =
        DisplayCadence.classify(LongArray(DisplayCadence.SAMPLE_SIZE, interval))

    @Test fun recognizesFilmAndBroadcastCadences() {
        for (ns in listOf(41_708_333L, 41_666_667L, 40_000_000L, 20_833_333L, 20_000_000L)) {
            assertEquals(DisplayCadence.RETAINED, sample { ns })
        }
    }

    @Test fun ignoresDroppedFramesAt60Hz() {
        assertEquals(DisplayCadence.NORMAL, sample { 16_666_667L * (1 + it % 3) })
    }

    @Test fun ignoresASettledTransitionAndRechecksALateSlowdown() {
        assertEquals(DisplayCadence.NORMAL, sample { if (it < 16) 20_000_000L else 16_666_667L })
        assertEquals(DisplayCadence.RECHECK, sample { if (it < 16) 16_666_667L else 41_666_667L })
    }
}
