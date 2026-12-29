// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SearchIndexTest {

    private List<SearchEntry> sample() {
        List<SearchEntry> entries = new ArrayList<>();
        entries.add(SearchEntry.screen("Home", "Device dashboard", 0, "Screen", 0xFF4C8DFF));
        entries.add(SearchEntry.screen("Tools", "Tool launcher", 1, "Screen", 0xFF4C8DFF));
        entries.add(SearchEntry.setting("Theme (system, light, dark)", "Theme"));
        entries.add(SearchEntry.tool("PolyQon", "Colour engine for One UI", "polyqon", 0xFF4C8DFF));
        return entries;
    }

    @Test
    public void emptyQueryReturnsEverything() {
        assertEquals(4, SearchIndex.filter(sample(), "").size());
        assertEquals(4, SearchIndex.filter(sample(), "   ").size());
    }

    @Test
    public void matchesTitleAndSubtitleCaseInsensitively() {
        assertEquals(1, SearchIndex.filter(sample(), "polyqon").size());
        assertEquals(1, SearchIndex.filter(sample(), "DASHBOARD").size());
        assertEquals(1, SearchIndex.filter(sample(), "one ui").size());
    }

    @Test
    public void titlePrefixesRankFirst() {
        List<SearchEntry> filtered = SearchIndex.filter(sample(), "to");
        assertTrue(filtered.size() >= 2);
        assertEquals("Tools", filtered.get(0).title);
    }

    @Test
    public void noMatchesReturnsEmpty() {
        assertTrue(SearchIndex.filter(sample(), "zzzz").isEmpty());
    }

    @Test
    public void filterDoesNotMutateInput() {
        List<SearchEntry> input = Arrays.asList(
                SearchEntry.screen("A", "a", 0, "Screen", 0),
                SearchEntry.screen("B", "b", 0, "Screen", 0));
        SearchIndex.filter(input, "a");
        assertEquals(2, input.size());
    }
}
