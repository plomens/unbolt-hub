// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.core;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class RepoRulesTest {

    @Test public void httpsIsAcceptedAndTrailingSlashStripped() {
        RepoRules.Verdict v = RepoRules.check("https://repo.example.com/index.json/",
                Collections.<String>emptyList());
        assertTrue(v.ok());
        assertEquals("https://repo.example.com/index.json", v.normalised);
    }

    @Test public void httpIsRefused() {
        RepoRules.Verdict v = RepoRules.check("http://repo.example.com/x.json",
                Collections.<String>emptyList());
        assertEquals(RepoRules.Problem.NOT_HTTPS, v.problem);
        assertEquals("Only HTTPS repositories are accepted.", v.message());
    }

    @Test public void emptyIsRefused() {
        assertEquals(RepoRules.Problem.EMPTY, RepoRules.check("   ", null).problem);
        assertEquals(RepoRules.Problem.EMPTY, RepoRules.check(null, null).problem);
    }

    @Test public void malformedIsRefused() {
        assertEquals(RepoRules.Problem.MALFORMED, RepoRules.check("https://", null).problem);
        assertEquals(RepoRules.Problem.MALFORMED, RepoRules.check("https:// spaced", null).problem);
    }

    @Test public void duplicatesAreCaughtIgnoringCaseAndSlash() {
        RepoRules.Verdict v = RepoRules.check("https://Repo.Example.com/x.json",
                Arrays.asList("https://repo.example.com/x.json"));
        assertEquals(RepoRules.Problem.DUPLICATE, v.problem);
        assertEquals("That repository is already added.", v.message());
    }

    @Test public void distinctUrlsPass() {
        assertTrue(RepoRules.check("https://other.example.com/x.json",
                Arrays.asList("https://repo.example.com/x.json")).ok());
    }
}
