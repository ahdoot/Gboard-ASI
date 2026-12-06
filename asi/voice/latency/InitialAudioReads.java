package local.gboard.asi;

/** Short blocks during startup, then the usual 40 ms cadence. Capture runs at 16 kHz. */
final class InitialAudioReads {
    private int startupRemaining = 10240;  // 640 ms
    private int untilRouteCheck = 5120;    // 320 ms

    int nextSize() {
        return startupRemaining > 0 ? Math.min(160, startupRemaining) : 640;
    }

    boolean recorded(int samples) {
        startupRemaining = Math.max(0, startupRemaining - samples);
        untilRouteCheck -= samples;
        if (untilRouteCheck > 0) return false;
        untilRouteCheck += 5120;
        return true;
    }
}
