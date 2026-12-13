package local.seransate;

/** Last observation of playback capture for the current screen-sharing session. */
final class AudioCapability {
    enum Observation { UNCHECKED, SIGNAL, NO_SIGNAL, RECORDER_ERROR }

    static final class Status {
        final String state;
        final String reason;

        Status(String state, String reason) {
            this.state = state;
            this.reason = reason;
        }
    }

    private AudioCapability() {}

    static Status evaluate(boolean accessAllowed, boolean modelAudio, boolean sharingActive,
            boolean recordingGranted, boolean checking, boolean microphoneEnabled, Observation observation) {
        if (!accessAllowed) return new Status("unavailable", "access");
        if (!modelAudio) return new Status("unavailable", "model");
        if (!sharingActive) return new Status("unavailable", "projection");
        if (!recordingGranted) return new Status("unavailable", "permission");
        if (checking) return new Status("checking", "");
        switch (observation) {
            case SIGNAL: return new Status("available", "");
            case NO_SIGNAL: return new Status("degraded", "no_signal");
            case RECORDER_ERROR: return new Status(microphoneEnabled ? "degraded" : "unavailable", "recorder");
            default: return new Status("unchecked", "");
        }
    }

    static boolean canOfferMicrophone(boolean enabled, boolean foreground, boolean canRecord,
            Observation currentResult) {
        return enabled && foreground && canRecord
                && (currentResult == Observation.NO_SIGNAL || currentResult == Observation.RECORDER_ERROR);
    }
}
