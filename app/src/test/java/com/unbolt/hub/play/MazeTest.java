// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MazeTest {

    @Test
    public void everyShippedMazeIsSolvable() {
        for (int i = 0; i < Maze.count(); i++) {
            Maze maze = Maze.level(i);
            assertTrue("maze " + i + " must be solvable", maze.solvable());
            assertFalse("start must be open", maze.isWall(maze.startX, maze.startY));
            assertFalse("goal must be open", maze.isWall(maze.goalX, maze.goalY));
        }
    }

    @Test
    public void levelWrapsAround() {
        Maze first = Maze.level(0);
        Maze wrapped = Maze.level(Maze.count());
        assertTrue(first.solvable());
        assertTrue(wrapped.solvable());
    }
}
