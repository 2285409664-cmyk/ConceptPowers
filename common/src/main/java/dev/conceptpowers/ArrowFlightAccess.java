package dev.conceptpowers;

/** Vanilla arrow state used to reconcile flight after momentum changes the terrain. */
public interface ArrowFlightAccess {
    boolean conceptpowers$isEmbedded();

    boolean conceptpowers$canResumeFlight();

    void conceptpowers$setEmbedded(boolean embedded);
}
