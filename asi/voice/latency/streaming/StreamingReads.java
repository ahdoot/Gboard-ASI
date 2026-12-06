package local.gboard.asi;

/** PCM sample counts at 16 kHz, tuned to the bundled 160 ms X-ASR encoder. */
final class StreamingReads {
    private static final int STEP = 2560;
    // Probed first ready at 308 ms and every 160 ms thereafter.
    private static final int READY_PHASE = 2368; // 148 ms into a step
    private static final int ROUTE_PERIOD = 5120;
    private int startupRemaining = 10240;
    private int inRoutePeriod;

    int nextSize() {
        if (startupRemaining > 0) return Math.min(160, startupRemaining);
        int untilDecode = READY_PHASE - inRoutePeriod % STEP;
        if (untilDecode <= 0) untilDecode += STEP;
        return Math.min(640, Math.min(untilDecode, ROUTE_PERIOD - inRoutePeriod));
    }

    boolean recorded(int samples) {
        startupRemaining = Math.max(0, startupRemaining - samples);
        inRoutePeriod += samples;
        if (inRoutePeriod < ROUTE_PERIOD) return false;
        inRoutePeriod -= ROUTE_PERIOD;
        return true;
    }
}
