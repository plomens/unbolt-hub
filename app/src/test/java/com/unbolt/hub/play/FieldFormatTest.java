// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Guards the cheap fixed-point formatter that replaced String.format in the
 * magnetometer draw path (String.format ran three times per frame).
 */
public class FieldFormatTest {

    @Test
    public void formatsOneDecimalPlace() {
        assertEquals("0.0", FieldView.decimal(0f, false, 1));
        assertEquals("48.3", FieldView.decimal(48.34f, false, 1));
        assertEquals("48.4", FieldView.decimal(48.36f, false, 1));
        assertEquals("120.0", FieldView.decimal(120f, false, 1));
    }

    @Test
    public void formatsSignedDeltas() {
        assertEquals("+12.5", FieldView.decimal(12.5f, true, 1));
        assertEquals("-3.2", FieldView.decimal(-3.24f, true, 1));
        assertEquals("+0.0", FieldView.decimal(0.01f, true, 1));
    }

    @Test
    public void formatsTwoDecimalsForFutureUse() {
        assertEquals("9.05", FieldView.decimal(9.049f, false, 2));
        assertEquals("9.50", FieldView.decimal(9.5f, false, 2));
    }
}
