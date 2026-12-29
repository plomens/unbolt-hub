// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class DownloadVerifierTest {

    private static File tmp(String body) throws Exception {
        File f = File.createTempFile("download", ".apk");
        f.deleteOnExit();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    // sha256("abc") — known vector
    private static final String ABC =
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @Test public void matchingHashIsOk() throws Exception {
        assertEquals(DownloadVerifier.Result.OK, DownloadVerifier.verify(tmp("abc"), ABC));
    }

    @Test public void wrongHashIsMismatch() throws Exception {
        assertEquals(DownloadVerifier.Result.MISMATCH, DownloadVerifier.verify(tmp("abd"), ABC));
    }

    @Test public void missingExpectedIsReported() throws Exception {
        assertEquals(DownloadVerifier.Result.MISSING_EXPECTED, DownloadVerifier.verify(tmp("abc"), "  "));
    }

    @Test public void emptyOrMissingFileIsIoError() throws Exception {
        assertEquals(DownloadVerifier.Result.IO_ERROR, DownloadVerifier.verify(tmp(""), ABC));
        assertEquals(DownloadVerifier.Result.IO_ERROR,
                DownloadVerifier.verify(new File("/definitely/not/here.apk"), ABC));
    }

    @Test public void hashIsLowercaseHex64() throws Exception {
        String h = DownloadVerifier.sha256(tmp("abc"));
        assertEquals(64, h.length());
        assertEquals(ABC, h);
    }
}
