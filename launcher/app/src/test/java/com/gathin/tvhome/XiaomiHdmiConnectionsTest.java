package com.gathin.tvhome;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class XiaomiHdmiConnectionsTest {
    private static final String HDMI1 = "com.droidlogic.tvinput/.services.Hdmi1InputService/HW5";
    private static final String HDMI2 = "com.droidlogic.tvinput/.services.Hdmi2InputService/HW6";

    @Test public void ps5StandbyThenWakeSwitchesOnce() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        inputs.remember(HDMI1, 0);
        assertEquals(0, inputs.changed(HDMI1, 1, true, 1_000));
        assertEquals(23, inputs.changed(HDMI1, 0, true, 2_000));
        assertEquals(0, inputs.changed(HDMI1, 0, true, 3_000));
    }

    @Test public void returningHomeWithAnExistingConnectionDoesNotSwitch() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        assertEquals(0, inputs.changed(HDMI1, 0, true, 1_000));
        assertEquals(0, inputs.changed(HDMI1, 1, false, 2_000));
        assertEquals(0, inputs.changed(HDMI1, 0, false, 3_000));
        assertEquals(0, inputs.changed(HDMI1, 0, true, 4_000));
    }

    @Test public void hdmi2UsesItsOwnSource() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        inputs.remember(HDMI2, 1);
        assertEquals(24, inputs.changed(HDMI2, 0, true, 1_000));
    }

    @Test public void cecChildMapsToPhysicalHdmiSource() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        String cecChild = "com.droidlogic.tvinput/.services.Hdmi1InputService/HDMI100004";
        assertEquals(23, inputs.added(cecChild, 0, true, 1_000));
        assertEquals(0, inputs.changed(cecChild, 0, true, 2_000));
    }

    @Test public void hdmi2CecChildMapsToHdmi2Source() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        String cecChild = "com.droidlogic.tvinput/.services.Hdmi2InputService/HDMI200004";
        assertEquals(24, inputs.added(cecChild, 0, true, 1_000));
    }

    @Test public void physicalAndCecNotificationsSwitchOnlyOnce() {
        XiaomiHdmiConnections inputs = new XiaomiHdmiConnections();
        inputs.remember(HDMI1, 1);
        String cecChild = "com.droidlogic.tvinput/.services.Hdmi1InputService/HDMI100004";
        inputs.remember(cecChild, 1);
        assertEquals(23, inputs.changed(HDMI1, 0, true, 1_000));
        assertEquals(0, inputs.changed(cecChild, 0, true, 1_500));
    }
}
