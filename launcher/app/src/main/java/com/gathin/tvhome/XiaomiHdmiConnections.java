package com.gathin.tvhome;

import java.util.HashMap;
import java.util.Map;

/** Tracks MiTV-ASTR0 HDMI inputs, including CEC-discovered sources on the same physical port. */
final class XiaomiHdmiConnections {
    private static final long DUPLICATE_SWITCH_WINDOW_MS = 2_000L;
    private final Map<String, Integer> states = new HashMap<>();
    private int lastSource;
    private long lastSourceAt;

    void remember(String inputId, int state) {
        if (source(inputId) != 0) states.put(inputId, state);
    }

    void remove(String inputId) {
        states.remove(inputId);
    }

    int added(String inputId, int state, boolean homeFocused, long now) {
        Integer previous = states.put(inputId, state);
        return trigger(inputId, previous, state, true, homeFocused, now);
    }

    int changed(String inputId, int state, boolean homeFocused, long now) {
        Integer previous = states.put(inputId, state);
        return trigger(inputId, previous, state, false, homeFocused, now);
    }

    private int trigger(String inputId, Integer previous, int state, boolean newInput,
                        boolean homeFocused, long now) {
        int source = source(inputId);
        if (source == 0) return 0;
        // INPUT_STATE_CONNECTED is 0. A newly added CEC source has no prior state. Seeding an
        // existing connection, repeated notifications and events in another app must not pull the
        // user away when they later press HOME.
        if (!homeFocused || state != 0 || (!newInput && previous == null)
                || (previous != null && previous == 0)) return 0;
        if (source == lastSource && now - lastSourceAt < DUPLICATE_SWITCH_WINDOW_MS) return 0;
        lastSource = source;
        lastSourceAt = now;
        return source;
    }

    static int source(String inputId) {
        // These are the native source IDs observed on MiTV-ASTR0. Newer firmware can expose the
        // same device only as a CEC child input while leaving the physical HW input disconnected.
        if ("com.droidlogic.tvinput/.services.Hdmi1InputService/HW5".equals(inputId)) return 23;
        if ("com.droidlogic.tvinput/.services.Hdmi2InputService/HW6".equals(inputId)) return 24;
        if (inputId.startsWith("com.droidlogic.tvinput/.services.Hdmi1InputService/HDMI")) return 23;
        if (inputId.startsWith("com.droidlogic.tvinput/.services.Hdmi2InputService/HDMI")) return 24;
        return 0;
    }
}
