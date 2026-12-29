// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026, Unbolt Inc.

package com.unbolt.hub.play;

import java.util.ArrayDeque;
import java.util.Queue;

/** Small, hand-checked mazes. Kept as text so they are easy to audit and tweak. */
public final class Maze {

    private static final String[][] LAYOUTS = {
            {
                    "#########",
                    "#S#.....#",
                    "#.###.###",
                    "#.......#",
                    "###.#...#",
                    "#...#.#.#",
                    "#.#.##..#",
                    "#.#.....#",
                    "#.#####.#",
                    "#.....#.#",
                    "#..####.#",
                    "#......G#",
                    "#########"
            },
            {
                    "#########",
                    "#S......#",
                    "#######.#",
                    "#.......#",
                    "#.#.#.#.#",
                    "#.#.#.#.#",
                    "#.#.#.#.#",
                    "#.#.#...#",
                    "#...##.##",
                    "#...#...#",
                    "#.#..##.#",
                    "#......G#",
                    "#########"
            },
            {
                    "#########",
                    "#S....#.#",
                    "#####.#.#",
                    "#...#...#",
                    "#.#..##.#",
                    "#.#.....#",
                    "#.####.##",
                    "#.......#",
                    "#######.#",
                    "#.......#",
                    "#.#.#####",
                    "#......G#",
                    "#########"
            }
    };

    public final int cols;
    public final int rows;
    public final boolean[][] walls;
    public final int startX;
    public final int startY;
    public final int goalX;
    public final int goalY;

    private Maze(String[] rows) {
        this.rows = rows.length;
        this.cols = rows[0].length();
        this.walls = new boolean[cols][this.rows];
        int sx = 1;
        int sy = 1;
        int gx = cols - 2;
        int gy = this.rows - 2;
        for (int y = 0; y < this.rows; y++) {
            String row = rows[y];
            if (row.length() != cols) {
                throw new IllegalArgumentException("Maze rows must be rectangular");
            }
            for (int x = 0; x < cols; x++) {
                char cell = row.charAt(x);
                walls[x][y] = cell == '#';
                if (cell == 'S') {
                    sx = x;
                    sy = y;
                } else if (cell == 'G') {
                    gx = x;
                    gy = y;
                }
            }
        }
        this.startX = sx;
        this.startY = sy;
        this.goalX = gx;
        this.goalY = gy;
    }

    public static int count() {
        return LAYOUTS.length;
    }

    public static Maze level(int index) {
        int safe = Math.floorMod(index, LAYOUTS.length);
        return new Maze(LAYOUTS[safe]);
    }

    public boolean isWall(int x, int y) {
        if (x < 0 || y < 0 || x >= cols || y >= rows) {
            return true;
        }
        return walls[x][y];
    }

    /** Used by the unit tests: every shipped maze must be reachable. */
    public boolean solvable() {
        boolean[][] seen = new boolean[cols][rows];
        Queue<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{startX, startY});
        seen[startX][startY] = true;
        while (!queue.isEmpty()) {
            int[] point = queue.remove();
            if (point[0] == goalX && point[1] == goalY) {
                return true;
            }
            int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] direction : directions) {
                int nx = point[0] + direction[0];
                int ny = point[1] + direction[1];
                if (nx < 0 || ny < 0 || nx >= cols || ny >= rows
                        || seen[nx][ny] || walls[nx][ny]) {
                    continue;
                }
                seen[nx][ny] = true;
                queue.add(new int[]{nx, ny});
            }
        }
        return false;
    }
}
