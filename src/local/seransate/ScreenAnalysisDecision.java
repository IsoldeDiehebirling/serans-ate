package local.seransate;

import java.util.Locale;

final class ScreenAnalysisDecision {
    enum Source {
        IMAGE_STRUCTURE(R.string.analysis_image_structure),
        IMAGE_ONLY(R.string.analysis_image_only),
        STRUCTURE_ONLY(R.string.analysis_structure_only);

        final int label;

        Source(int label) {
            this.label = label;
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum Reason {
        NONE(0),
        DISABLED(R.string.analysis_structure_disabled),
        EMPTY(R.string.ui_tree_empty),
        TIMEOUT(R.string.ui_tree_timeout),
        READ_FAILED(R.string.analysis_structure_read_failed),
        CAPTURE_FAILED(R.string.analysis_capture_failed),
        BLOCKED(R.string.analysis_capture_blocked);

        final int label;

        Reason(int label) {
            this.label = label;
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    final Source source;
    final Reason imageReason;
    final Reason structureReason;

    private ScreenAnalysisDecision(Source source, Reason imageReason, Reason structureReason) {
        this.source = source;
        this.imageReason = imageReason;
        this.structureReason = structureReason;
    }

    static ScreenAnalysisDecision choose(boolean imageOk, boolean structureOk, boolean structureRequested,
            boolean nearBlack, Reason imageFailure, Reason structureFailure) {
        boolean useStructure = structureRequested && structureOk;
        Reason imageReason = Reason.NONE;
        if (!imageOk) {
            imageReason = imageFailure == Reason.BLOCKED ? Reason.BLOCKED : Reason.CAPTURE_FAILED;
        } else if (nearBlack && useStructure) {
            imageReason = Reason.BLOCKED;
        }

        Reason structureReason = structureFailure;
        if (!structureRequested) structureReason = Reason.DISABLED;
        else if (structureOk) structureReason = Reason.NONE;

        Source source = null;
        if (imageReason == Reason.NONE) source = useStructure ? Source.IMAGE_STRUCTURE : Source.IMAGE_ONLY;
        else if (useStructure) source = Source.STRUCTURE_ONLY;
        return new ScreenAnalysisDecision(source, imageReason, structureReason);
    }

    Reason reason() {
        return imageReason == Reason.NONE ? structureReason : imageReason;
    }

    String imageStatus() {
        switch (imageReason) {
            case NONE: return "ok";
            case BLOCKED: return "blocked";
            default: return "failed";
        }
    }
}
