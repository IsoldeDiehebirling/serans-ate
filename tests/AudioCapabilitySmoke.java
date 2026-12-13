package local.seransate;

import static local.seransate.AudioCapability.Observation.NO_SIGNAL;
import static local.seransate.AudioCapability.Observation.RECORDER_ERROR;
import static local.seransate.AudioCapability.Observation.SIGNAL;
import static local.seransate.AudioCapability.Observation.UNCHECKED;

public final class AudioCapabilitySmoke {
    private static int assertions;

    public static void main(String[] args) {
        expect("unavailable", "access", false, true, true, true, false, true, SIGNAL);
        expect("unavailable", "model", true, false, true, true, false, true, SIGNAL);
        expect("unavailable", "projection", true, true, false, true, false, true, SIGNAL);
        expect("unavailable", "permission", true, true, true, false, false, true, SIGNAL);
        expect("unchecked", "", true, true, true, true, false, false, UNCHECKED);
        expect("checking", "", true, true, true, true, true, false, UNCHECKED);
        expect("available", "", true, true, true, true, false, false, SIGNAL);
        expect("degraded", "no_signal", true, true, true, true, false, false, NO_SIGNAL);
        expect("degraded", "no_signal", true, true, true, true, false, true, NO_SIGNAL);
        expect("unavailable", "recorder", true, true, true, true, false, false, RECORDER_ERROR);
        expect("degraded", "recorder", true, true, true, true, false, true, RECORDER_ERROR);

        require(!AudioCapability.canOfferMicrophone(false, true, true, NO_SIGNAL), "Opt-in is required");
        require(!AudioCapability.canOfferMicrophone(true, false, true, NO_SIGNAL), "Background never offers microphone");
        require(!AudioCapability.canOfferMicrophone(true, true, false, NO_SIGNAL), "Capture permission gates the offer");
        require(!AudioCapability.canOfferMicrophone(true, true, true, SIGNAL), "Working playback does not offer microphone");
        require(!AudioCapability.canOfferMicrophone(true, true, true, UNCHECKED), "No observation does not offer microphone");
        require(AudioCapability.canOfferMicrophone(true, true, true, NO_SIGNAL), "No signal may offer a manual retry");
        require(AudioCapability.canOfferMicrophone(true, true, true, RECORDER_ERROR), "Recorder failure may offer a manual retry");
        System.out.println("AudioCapability: " + assertions + " assertions passed.");
    }

    private static void expect(String state, String reason, boolean access, boolean model, boolean projection,
            boolean permission, boolean checking, boolean fallback, AudioCapability.Observation observation) {
        AudioCapability.Status status = AudioCapability.evaluate(
                access, model, projection, permission, checking, fallback, observation);
        require(state.equals(status.state) && reason.equals(status.reason),
                "Expected " + state + "/" + reason + " but received " + status.state + "/" + status.reason);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
