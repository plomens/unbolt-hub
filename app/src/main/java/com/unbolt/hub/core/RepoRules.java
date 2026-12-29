// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.
package com.unbolt.hub.core;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/** Validation for user-added repositories. Pure, so it is unit-tested directly. */
public final class RepoRules {

    public enum Problem { NONE, EMPTY, NOT_HTTPS, MALFORMED, DUPLICATE }

    public static final class Verdict {
        public final Problem problem;
        public final String normalised;

        Verdict(Problem problem, String normalised) {
            this.problem = problem;
            this.normalised = normalised;
        }

        public boolean ok() {
            return problem == Problem.NONE;
        }

        public String message() {
            switch (problem) {
                case EMPTY: return "Enter a repository URL.";
                case NOT_HTTPS: return "Only HTTPS repositories are accepted.";
                case MALFORMED: return "That does not look like a valid URL.";
                case DUPLICATE: return "That repository is already added.";
                default: return "";
            }
        }
    }

    /** Trims, requires https + a host, and strips a single trailing slash. */
    public static Verdict check(String raw, List<String> existing) {
        if (raw == null || raw.trim().isEmpty()) return new Verdict(Problem.EMPTY, "");
        String url = raw.trim();
        if (!url.toLowerCase(Locale.US).startsWith("https://")) {
            return new Verdict(Problem.NOT_HTTPS, url);
        }
        try {
            URI uri = new URI(url);
            if (uri.getHost() == null || uri.getHost().isEmpty()) {
                return new Verdict(Problem.MALFORMED, url);
            }
        } catch (Throwable t) {
            return new Verdict(Problem.MALFORMED, url);
        }
        if (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (existing != null) {
            for (String e : existing) {
                if (e != null && e.trim().equalsIgnoreCase(url)) {
                    return new Verdict(Problem.DUPLICATE, url);
                }
            }
        }
        return new Verdict(Problem.NONE, url);
    }

    private RepoRules() {
    }
}
