package com.valor.workflow;

/** Public reference for a persisted service request. */
public final class ServiceRequestIds {
    private ServiceRequestIds() {}

    public static String forRequest(Long liftId, Long requestId) {
        if (requestId == null) throw new IllegalArgumentException("A saved request ID is required");
        return liftId == null ? "SR-NEW-" + requestId : "SR-LFT-" + liftId + "-" + sequenceSuffix(requestId);
    }

    /**
     * Formats the existing global request sequence without changing its numeric
     * database primary key. Each alphabetic block contains 9,999 identifiers.
     */
    public static String sequenceSuffix(long requestSequence) {
        if (requestSequence < 1) throw new IllegalArgumentException("Request sequence must be positive");
        long zeroBased = requestSequence - 1;
        long block = zeroBased / 9_999;
        int number = (int) (zeroBased % 9_999) + 1;
        return alpha(block) + "%04d".formatted(number);
    }

    private static String alpha(long zeroBasedBlock) {
        StringBuilder value = new StringBuilder();
        long n = zeroBasedBlock;
        do {
            value.append((char) ('A' + (n % 26)));
            n = n / 26 - 1;
        } while (n >= 0);
        return value.reverse().toString();
    }
}
