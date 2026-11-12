package se.idealvision.viska.voice.session

import se.idealvision.viska.voice.R
import se.idealvision.viska.voice.ui.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import se.idealvision.viska.voice.net.DictationResult

class DictationCoordinatorTest {
    private class FakeFallback : FallbackOutput {
        val copied = ArrayList<String>()
        var copiedNotified = 0
        var nothingNotified = 0
        override fun copyToClipboard(text: String) { copied += text }
        override fun notifyCopied() { copiedNotified++ }
        override fun notifyNothingHeard() { nothingNotified++ }
    }

    private class FakeSink(var field: FieldTarget?, var visible: Boolean = false, var commitOk: Boolean = true) : ResultSink {
        val committed = ArrayList<String>()
        var switched = 0
        override fun currentField() = field
        override fun commit(text: String, result: DictationResult): Boolean { if (commitOk) committed += text; return commitOk }
        override fun isPanelVisible() = visible
        override fun switchBack() { switched++ }
    }

    private val state = MutableStateFlow<SessionState>(SessionState.Idle)
    private val fb = FakeFallback()
    private val co = DictationCoordinator(state, fb)
    private val fieldA = FieldTarget("com.app", 7)
    private val fieldB = FieldTarget("com.app", 8)
    private fun result(t: String) = DictationResult(t, t, true, null, 1000, null)

    @Test fun sameFieldCommitsAndSwitchesBack() {
        val sink = FakeSink(fieldA); co.sink = sink
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.COMMITTED, co.deliver(result(" hej ")))
        assertEquals(listOf("hej"), sink.committed)
        assertEquals(1, sink.switched)
        assertTrue(fb.copied.isEmpty())
    }

    @Test fun otherFieldGoesToClipboardWithNotification() {
        val sink = FakeSink(fieldB); co.sink = sink
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(listOf("hej"), fb.copied)
        assertEquals(1, fb.copiedNotified)
        assertTrue(sink.committed.isEmpty())
        assertEquals(0, sink.switched) // panel is hidden: nothing to switch away from
    }

    @Test fun otherPackageWithSameFieldIdIsAnotherField() {
        co.sink = FakeSink(FieldTarget("com.other", 7))
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("x")))
    }

    @Test fun placeholderIdWithDifferentEditorMetadataGoesToClipboard() {
        val first = FieldTarget("com.app", 0, 1, 6, "Meddelande")
        val changed = first.copy(hintText = "Sök")
        val sink = FakeSink(changed); co.sink = sink
        co.onPanelShown(first) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(1, fb.copiedNotified)
        assertTrue(sink.committed.isEmpty())
    }

    @Test fun placeholderIdWithoutDisambiguatingMetadataGoesToClipboard() {
        val field = FieldTarget("com.app", -1, 1, 0, null)
        val sink = FakeSink(field); co.sink = sink
        co.onPanelShown(field) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(1, fb.copiedNotified)
    }

    @Test fun placeholderIdWithMatchingMetadataCommits() {
        val field = FieldTarget("com.app", 0, 1, 6, "Meddelande")
        val sink = FakeSink(field); co.sink = sink
        co.onPanelShown(field) {}
        assertEquals(Delivery.COMMITTED, co.deliver(result("hej")))
    }

    @Test fun reusedValidIdWithChangedEditorMetadataGoesToClipboard() {
        val sink = FakeSink(fieldA.copy(inputType = 2)); co.sink = sink
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
    }

    @Test fun clipboardWhilePanelVisibleSwitchesBack() {
        val sink = FakeSink(fieldB, visible = true); co.sink = sink
        co.onPanelShown(fieldA) {}
        co.deliver(result("hej"))
        assertEquals(1, sink.switched)
    }

    @Test fun noImeAtAllGoesToClipboard() {
        co.sink = null
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(listOf("hej"), fb.copied)
    }

    @Test fun noInputConnectionGoesToClipboard() {
        co.sink = FakeSink(null)
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
    }

    @Test fun failedCommitNeverLosesText() {
        val sink = FakeSink(fieldA, commitOk = false); co.sink = sink
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(listOf("hej"), fb.copied)
    }

    @Test fun throwingSinkNeverLosesText() {
        co.sink = object : ResultSink {
            override fun currentField() = fieldA
            override fun commit(text: String, result: DictationResult): Boolean = throw IllegalStateException("dead")
            override fun isPanelVisible() = false
            override fun switchBack() {}
        }
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.CLIPBOARD, co.deliver(result("hej")))
        assertEquals(listOf("hej"), fb.copied)
    }

    @Test fun emptyResultCopiesNothing() {
        co.sink = FakeSink(fieldA)
        co.onPanelShown(fieldA) {}
        assertEquals(Delivery.EMPTY, co.deliver(result("  ")))
        assertTrue(fb.copied.isEmpty())
        assertEquals(1, fb.nothingNotified)
    }

    @Test fun reshowingPanelDoesNotRestartActiveSession() {
        var starts = 0
        assertTrue(co.onPanelShown(fieldA) { starts++ })
        state.value = SessionState.Recording
        // tap elsewhere -> window hidden -> tap again / screen on: onStartInputView again, even in another field
        assertFalse(co.onPanelShown(fieldA) { starts++ })
        assertFalse(co.onPanelShown(fieldB) { starts++ })
        assertEquals(1, starts)
        assertEquals(fieldA, co.target) // target stays the field of the running dictation
        state.value = SessionState.Transcribing
        assertFalse(co.onPanelShown(fieldB) { starts++ })
        assertEquals(1, starts)
    }

    @Test fun startPendingCountsAsActiveUntilHandled() {
        var starts = 0
        co.onPanelShown(fieldA) { starts++ } // service not up yet, session still Idle
        assertTrue(co.isActive())
        assertFalse(co.onPanelShown(fieldA) { starts++ })
        co.startHandled()
        assertFalse(co.isActive())
        assertEquals(1, starts)
    }

    @Test fun newDictationStartsAfterFinishOrFatalError() {
        var starts = 0
        state.value = SessionState.Done(result("x"))
        assertFalse(co.onPanelShown(fieldA) { starts++ }) // not yet delivered
        state.value = SessionState.Idle
        assertTrue(co.onPanelShown(fieldA) { starts++ })
        co.startHandled()
        state.value = SessionState.Error(UiText.Res(R.string.invalid_response), retryable = false)
        assertTrue(co.onPanelShown(fieldA) { starts++ })
        co.startHandled()
        assertEquals(2, starts)
    }

    @Test fun retryableErrorIsKeptWhenPanelIsReshown() {
        state.value = SessionState.Error(UiText.Res(R.string.update_network_error), retryable = true)
        assertFalse(co.onPanelShown(fieldA) {})
    }
}
