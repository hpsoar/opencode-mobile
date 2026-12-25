package ai.opencode.feature.settings

import ai.opencode.core.sharing.SharedStore
import ai.opencode.core.store.TestStore
import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.feature.voice.VoiceSharedKeys
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Settings › Voice › Bluetooth Audio: off by default, so calls stay on the phone's own devices. */
class VoiceCallAudioSettingsTests {
    @get:Rule val isolation = TestIsolationRule()

    @Test fun bluetoothAudioIsOffUntilTheToggleTurnsItOn() = runTest {
        val shared = SettingsTestShared()
        shared.set(VoiceSharedKeys.bluetoothCallAudio, false)
        val store = TestStore(VoiceSettingsFeature.State(), VoiceSettingsFeature(), this) {
            this[SharedStore] = shared.store
        }

        store.withDependencies { assertFalse(store.state.bluetoothCallAudio) }
        store.send(VoiceSettingsFeature.Action.BluetoothCallAudioChanged(true))
        assertTrue(shared.get(VoiceSharedKeys.bluetoothCallAudio))
        store.withDependencies { assertTrue(store.state.bluetoothCallAudio) }

        store.send(VoiceSettingsFeature.Action.BluetoothCallAudioChanged(false))
        assertFalse(shared.get(VoiceSharedKeys.bluetoothCallAudio))
    }
}
